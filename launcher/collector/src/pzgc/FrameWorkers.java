/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.nativeimage.CurrentIsolate;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.function.CEntryPointLiteral;
import org.graalvm.nativeimage.c.function.CFunctionPointer;
import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.PointerBase;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.c.InitializeReservedRegistersPrologue;
import com.oracle.svm.core.c.function.CEntryPointOptions;
import com.oracle.svm.core.locks.VMCondition;
import com.oracle.svm.core.locks.VMMutex;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.thread.PlatformThreads;
import com.oracle.svm.core.thread.VMThreads.OSThreadHandle;
import com.oracle.svm.core.thread.VMThreads;
import com.oracle.svm.core.threadlocal.FastThreadLocalFactory;
import com.oracle.svm.core.threadlocal.FastThreadLocalInt;
import com.oracle.svm.core.threadlocal.VMThreadLocalSupport;
import com.oracle.svm.core.util.VMError;

import jdk.graal.compiler.api.replacements.Fold;
import jdk.graal.compiler.nodes.PauseNode;
import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.word.Word;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.UnalignedHeapChunk.UnalignedHeader;

/**
 * The threads behind {@link Worker} and what they share: who takes part in the current pause, which root chunks are
 * left, and the lock for the (rare) operations on spaces.
 *
 * The state word decides who takes part: a thread that the operating system wakes too late finds it closed and goes
 * back to sleep, so a pause never waits for a thread that is not running.
 */
public final class FrameWorkers {
    static final int MAX_WORKERS = 16;
    private static final int LISTS = 4; /* image heap aligned, unaligned, old aligned, unaligned */
    private static final int MAX_PINNED = 4096;

    private static final long JOINED = 1L;
    private static final long IDLE = 1L << 16;
    private static final long CLOSED = 1L << 32;

    /* Offsets into the shared native block, one cache line each. */
    private static final int STATE = 0;
    private static final int LEFT = 128;
    private static final int PINNED_NEXT = 256;
    private static final int CURSOR = 384;
    private static final int LAST = CURSOR + LISTS * 128;
    private static final int THREAD_NEXT = LAST + 128;
    private static final int NUMBER = THREAD_NEXT + 128; /* of the pause: changes when one opens */
    private static final int REGION_NEXT = NUMBER + 128;
    private static final int REGIONS = REGION_NEXT + 8;
    private static final int PINNED = REGION_NEXT + 128;

    private static final Worker[] WORKERS = createWorkers();
    private static final VMMutex WAKE_MUTEX = new VMMutex("frameGcWake");
    private static final VMCondition WAKE = new VMCondition(WAKE_MUTEX);
    private static final VMMutex SPACES_MUTEX = new VMMutex("frameGcSpaces");

    private static final FastThreadLocalInt workerIndexTL = FastThreadLocalFactory.createInt("FrameWorkers.workerIndex");
    private static final CEntryPointLiteral<CFunctionPointer> THREAD_MAIN = CEntryPointLiteral.create(FrameWorkers.class, "threadMain", IsolateThread.class);

    private static Pointer block;
    private static Pointer handles;
    private static int workers = 1;
    /** Under the lock: how often the workers were called, and how many sleep. */
    private static long calls;
    private static long sleepers;
    private static boolean quit;
    private static long pinnedChunks;

    private FrameWorkers() {
    }

    private static Worker[] createWorkers() {
        Worker[] result = new Worker[MAX_WORKERS];
        for (int i = 0; i < result.length; i++) {
            result[i] = new Worker(i);
        }
        return result;
    }

    // ------------------------------------------------------------------ threads

    /** Creates the threads. On the collecting thread, before the first pause. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void start(int count) {
        if (block.isNonNull()) {
            return;
        }
        Pointer memory = UntrackedNullableNativeMemory.calloc(Word.unsigned(PINNED + MAX_PINNED * 8 + 128));
        handles = UntrackedNullableNativeMemory.calloc(Word.unsigned((MAX_WORKERS + 1) * 8));
        VMError.guarantee(memory.isNonNull() && handles.isNonNull(), "frame GC: no memory for the workers");
        block = memory.add(127).and(~127);
        block.writeLong(STATE, CLOSED);
        WORKERS[0].allocateMemory();
        int n = 1;
        while (n < count && n < MAX_WORKERS) {
            WORKERS[n].allocateMemory();
            if (!startThread(THREAD_MAIN.getFunctionPointer(), n)) {
                break;
            }
            n++;
        }
        workers = n;
    }

    /** A thread that is not attached to the isolate. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean startThread(CFunctionPointer main, int index) {
        /* A block of thread locals of its own, so that code that looks at "the current thread" finds valid memory. */
        Pointer locals = UntrackedNullableNativeMemory.calloc(Word.unsigned(VMThreadLocalSupport.singleton().vmThreadSize + 128));
        if (locals.isNull()) {
            return false;
        }
        IsolateThread thread = (IsolateThread) locals.add(63).and(~63);
        VMThreads.IsolateTL.set(thread, CurrentIsolate.getIsolate());
        workerIndexTL.set(thread, index);
        OSThreadHandle handle = PlatformThreads.singleton().startThreadUnmanaged(main, (PointerBase) thread, 1024 * 1024);
        if (handle.isNull()) {
            return false;
        }
        handles.writeWord(index * 8, handle);
        return true;
    }

    @Uninterruptible(reason = "Tear-down in progress.")
    static void stop() {
        if (block.isNull()) {
            return;
        }
        WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
        quit = true;
        WAKE.broadcast();
        WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
        for (int i = 1; i < workers; i++) {
            PlatformThreads.singleton().joinThreadUnmanaged(handles.readWord(i * 8), Word.nullPointer());
        }
        if (handles.readLong(MAX_WORKERS * 8) != 0) {
            PlatformThreads.singleton().joinThreadUnmanaged(handles.readWord(MAX_WORKERS * 8), Word.nullPointer());
        }
        workers = 1;
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    @CEntryPoint(include = UseSerialOrEpsilonGC.class, publishAs = CEntryPoint.Publish.NotPublished)
    @CEntryPointOptions(prologue = InitializeReservedRegistersPrologue.class, epilogue = CEntryPointOptions.NoEpilogue.class)
    @SuppressWarnings("unused")
    private static void threadMain(IsolateThread self) {
        Worker worker = WORKERS[workerIndexTL.get()];
        FrameThreads.singleton().prepareWorker(workerIndexTL.get());
        long seen = 0;
        while (true) {
            if (!awaitPause(seen)) {
                return;
            }
            seen = volatileRead(NUMBER);
            if (join()) {
                worker.work();
                add(LEFT, 1);
            }
        }
    }

    /**
     * Sleeps until a pause opens. The call that a collection is coming wakes the workers before the threads of the program have
     * stopped; they keep their processors for a short time then and are there when the pause opens. False at the end.
     */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static boolean awaitPause(long seen) {
        while (volatileRead(NUMBER) == seen) {
            WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
            sleepers++;
            MembarNode.memoryBarrier(MembarNode.FenceKind.FULL);
            long call = calls;
            while (volatileRead(NUMBER) == seen && calls == call && !quit) {
                WAKE.blockNoTransitionUnspecifiedOwner();
            }
            sleepers--;
            boolean stop = quit;
            WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
            if (stop) {
                return false;
            }
            if (volatileRead(NUMBER) != seen) {
                return true;
            }
            long until = System.nanoTime() + FrameTuning.spinNanos;
            int step = 0;
            while (volatileRead(NUMBER) == seen && ((step & 31) != 0 || System.nanoTime() < until)) {
                step++;
                if (step < 2000) {
                    PauseNode.pause();
                } else {
                    FrameThreads.singleton().yieldProcessor();
                }
            }
        }
        return true;
    }

    /** A collection has been asked for: on the thread that asks. */
    @Uninterruptible(reason = "Holds a lock that threads of the collector take.")
    static void call() {
        if (block.isNull() || !FrameTuning.wakesEarly) {
            return;
        }
        WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
        calls++;
        if (sleepers > 0) {
            WAKE.broadcast();
        }
        WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
    }

    /** On a thread of the collector or the collecting thread, which is number 0. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static int currentWorker() {
        return workerIndexTL.get();
    }

    @Fold
    static Worker[] all() {
        return WORKERS;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static int workers() {
        return workers;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static Worker worker(int i) {
        return WORKERS[i];
    }

    // ------------------------------------------------------------------ a pause

    /** Lets the other threads in. The collecting thread is worker 0 and has work until it goes idle. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void open() {
        block.writeLong(LEFT, 0);
        block.writeLong(PINNED_NEXT, 0);
        block.writeWordVolatile(STATE, Word.unsigned(JOINED));
        block.writeWordVolatile(NUMBER, Word.unsigned(volatileRead(NUMBER) + 1));
        MembarNode.memoryBarrier(MembarNode.FenceKind.FULL);
        if (sleepers > 0) { /* a worker counts itself before it looks at the number */
            WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
            WAKE.broadcast();
            WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
        }
    }

    /** Has another worker come? It has the roots then, and all work is done before it goes idle. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean othersHaveCome() {
        return (state() & 0xffff) > 1;
    }

    /** After worker 0 found the work done: wait until the threads that took part have let go of the heap. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static int awaitWorkers() {
        long others = (state() & 0xffff) - 1;
        int step = 0;
        while (volatileRead(LEFT) != others) {
            FrameThreads.await(step++);
        }
        return (int) others + 1;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static long volatileRead(int offset) {
        return block.readWordVolatile(offset, LocationIdentity.ANY_LOCATION).rawValue();
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static long state() {
        return volatileRead(STATE);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static boolean swapState(long expected, long value) {
        return block.logicCompareAndSwapLong(STATE, expected, value, LocationIdentity.ANY_LOCATION);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static long add(int offset, long delta) {
        long old;
        do {
            old = volatileRead(offset);
        } while (!block.logicCompareAndSwapLong(offset, old, old + delta, LocationIdentity.ANY_LOCATION));
        return old;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static boolean join() {
        while (true) {
            long s = state();
            if ((s & CLOSED) != 0 || FrameTuning.mostWorkers != 0 && (s & 0xffff) >= FrameTuning.mostWorkers) {
                return false;
            }
            if (swapState(s, s + JOINED)) {
                return true;
            }
        }
    }

    /** Where the number of idle workers stands (16 bits), for the loop in C. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static Pointer idleCount() {
        return block.add(STATE + 2);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean someoneIsIdle() {
        return (block.readLong(STATE, LocationIdentity.ANY_LOCATION) >>> 16 & 0xffff) != 0;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void enterIdle() {
        add(STATE, IDLE);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean leaveIdle() {
        while (true) {
            long s = state();
            if ((s & CLOSED) != 0) {
                return false;
            }
            if (swapState(s, s - IDLE)) {
                return true;
            }
        }
    }

    /** Only a worker that is not idle can have or create work, so all idle means done. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean closeIfAllIdle() {
        long s = state();
        if ((s & CLOSED) != 0) {
            return true;
        }
        return (s & 0xffff) == (s >>> 16 & 0xffff) && swapState(s, s | CLOSED);
    }

    // ------------------------------------------------------------------ roots

    @Fold
    static int lists() {
        return LISTS;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isAlignedList(int list) {
        return (list & 1) == 0;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isOldList(int list) {
        return list >= 2;
    }

    /** The chunks whose dirty cards are roots: from first up to and including last. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void setRoots(int list, HeapChunk.Header<?> first, HeapChunk.Header<?> last) {
        block.writeWord(CURSOR + list * 128, first);
        block.writeWord(LAST + list * 8, last);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static PointerBase claimChunk(int list) {
        int offset = CURSOR + list * 128;
        while (true) {
            Pointer chunk = block.readWordVolatile(offset, LocationIdentity.ANY_LOCATION);
            if (chunk.isNull()) {
                return chunk;
            }
            Pointer last = block.readWord(LAST + list * 8);
            Pointer next = Word.nullPointer();
            if (chunk.notEqual(last)) {
                next = isAlignedList(list) ? HeapChunk.asPointer(HeapChunk.getNext((AlignedHeader) chunk)) : HeapChunk.asPointer(HeapChunk.getNext((UnalignedHeader) chunk));
            }
            if (block.logicCompareAndSwapWord(offset, chunk, next, LocationIdentity.ANY_LOCATION)) {
                return chunk;
            }
        }
    }

    static final long REGIONS_AT_ONCE = 32;

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void setRegions(long count) {
        block.writeLong(REGION_NEXT, 0);
        block.writeLong(REGIONS, count);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static long regions() {
        return block.readLong(REGIONS);
    }

    /** The first of the next {@link #REGIONS_AT_ONCE} entries in FrameMark's table for one worker; beyond the end when all are taken. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static long claimRegions() {
        return volatileRead(REGION_NEXT) >= regions() ? regions() : add(REGION_NEXT, REGIONS_AT_ONCE);
    }

    /** The threads whose stacks are roots, and the collecting one, whose stack starts elsewhere. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void setThreads(IsolateThread first, IsolateThread self) {
        block.writeWord(THREAD_NEXT, first);
        block.writeWord(THREAD_NEXT + 8, self);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static IsolateThread claimThread() {
        while (true) {
            IsolateThread thread = block.readWordVolatile(THREAD_NEXT, LocationIdentity.ANY_LOCATION);
            if (thread.isNull() || block.logicCompareAndSwapWord(THREAD_NEXT, thread, VMThreads.nextThread(thread), LocationIdentity.ANY_LOCATION)) {
                return thread;
            }
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static IsolateThread collectingThread() {
        return block.readWord(THREAD_NEXT + 8);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void clearPinnedChunks() {
        pinnedChunks = 0;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void addPinnedChunk(AlignedHeader chunk) {
        VMError.guarantee(pinnedChunks < MAX_PINNED, "frame GC: too many chunks with pinned objects");
        block.writeWord((int) (PINNED + pinnedChunks * 8), chunk);
        pinnedChunks++;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static AlignedHeader claimPinnedChunk() {
        if (pinnedChunks == 0) {
            return Word.nullPointer();
        }
        long i = add(PINNED_NEXT, 1);
        return i < pinnedChunks ? (AlignedHeader) block.<Pointer> readWord((int) (PINNED + i * 8)) : Word.nullPointer();
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public static boolean isKept(AlignedHeader chunk) {
        for (int i = 0; i < workers; i++) {
            if (WORKERS[i].keeps(chunk)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ spaces

    /** A chunk for copies: null when the survivors have reached their limit. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static AlignedHeader requestChunk(int destination, Space oldSpace) {
        SPACES_MUTEX.lockNoTransitionUnspecifiedOwner();
        HeapImpl heap = HeapImpl.getHeapImpl();
        AlignedHeader chunk;
        if (destination == 0) {
            chunk = heap.getOldGeneration().requestAlignedChunk();
            oldSpace.appendAlignedInParallel(chunk);
        } else {
            chunk = heap.getYoungGeneration().requestAlignedSurvivorChunk();
            if (chunk.isNonNull()) {
                heap.getYoungGeneration().getSurvivorToSpaceAt(destination - 1).appendAlignedInParallel(chunk);
            }
        }
        SPACES_MUTEX.unlockNoTransitionUnspecifiedOwner();
        return chunk;
    }

    /** Moves the chunk of a large object to its new space; false when another worker has done it. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean moveUnaligned(UnalignedHeader chunk, boolean complete, int tenuringAge, Space oldSpace) {
        SPACES_MUTEX.lockNoTransitionUnspecifiedOwner();
        boolean moved = false;
        Space space = HeapChunk.getSpace(chunk);
        if (!space.isToSpace() && (complete || !space.isOldSpace())) {
            YoungGeneration young = HeapImpl.getHeapImpl().getYoungGeneration();
            int age = space.getNextAgeForPromotion();
            Space destination = oldSpace;
            if (!complete && age < tenuringAge && young.unalignedChunkFitsInSurvivors(chunk)) {
                destination = young.getSurvivorToSpaceAt(age - 1);
            }
            destination.moveUnalignedInParallel(chunk, space);
            moved = true;
        }
        SPACES_MUTEX.unlockNoTransitionUnspecifiedOwner();
        return moved;
    }
}
