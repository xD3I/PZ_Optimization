/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.SLOW_PATH_PROBABILITY;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.probability;

import java.lang.ref.Reference;

import com.oracle.svm.core.AlwaysInline;
import com.oracle.svm.core.NeverInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.UnmanagedMemoryUtil;
import com.oracle.svm.core.c.InitializeReservedRegistersPrologue;
import com.oracle.svm.core.c.function.CEntryPointOptions;
import com.oracle.svm.core.heap.ReferenceAccess;
import com.oracle.svm.core.heap.ReferenceInternals;
import com.oracle.svm.core.heap.UninterruptibleObjectReferenceVisitor;
import com.oracle.svm.core.hub.DynamicHub;
import com.oracle.svm.core.hub.HubType;
import com.oracle.svm.core.hub.InteriorObjRefWalker;
import com.oracle.svm.core.hub.LayoutEncoding;
import com.oracle.svm.core.locks.VMCondition;
import com.oracle.svm.core.locks.VMMutex;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.os.ChunkBasedCommittedMemoryProvider;
import com.oracle.svm.core.snippets.KnownIntrinsics;
import com.oracle.svm.core.util.VMError;

import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.word.Word;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.function.CEntryPointLiteral;
import org.graalvm.nativeimage.c.function.CFunctionPointer;
import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.UnalignedHeapChunk.UnalignedHeader;
import pzgc.remset.AlignedChunkRememberedSet;

/**
 * The old generation is marked and swept by a thread of its own while the game runs; objects do not move.
 *
 * Marking never holds up a pause, not even when the operating system has taken the processor away from the marker: the
 * marker finds out by the address alone (a table with one byte for each 512 KB of address space) whether a reference
 * leads to an old object, so it never touches memory that a pause may give back. Every pause while the marking goes on
 * marks what the roots, the live young objects and the cards written since the last pause refer to, and hands that
 * over. When the marker had nothing left as a pause began, the pause follows the few new marks itself: nothing left
 * after that means that everything alive has been found.
 *
 * After that the marker sweeps: chunks without a live object go back to the free chunks (in a later pause), and gaps of
 * a few cards are listed as holes, which the workers fill with the objects they promote. Until a chunk is swept, the
 * mark bits say which of its objects may be looked at.
 */
public final class FrameMark implements UninterruptibleObjectReferenceVisitor {
    private static final int OFF = 0;
    private static final int PREPARE = 1; /* marker: clear the mark bits */
    private static final int READY = 2; /* the next pause starts the marking */
    private static final int MARKING = 3;
    private static final int SWEEPING = 4;
    private static final int SWEPT = 5; /* chunks may still wait for a pause that frees them */

    /* What the table says about 512 KB of address space. */
    private static final int REGION_SHIFT = 19;
    private static final byte OTHER = 0;
    private static final byte OLD = 1;
    private static final byte OLD_NEW = 2; /* promoted since the marking began: alive */
    private static final byte OLD_LARGE = 3;
    private static final byte BORN = 4; /* new, but it will become old where it is */

    /* Offsets in the shared block. */
    private static final int HANDOVER = 0; /* list of segments, or IDLE when the marker sleeps */
    private static final int FREE = 128;
    private static final int HOLE_NEXT = 256;
    private static final int HOLE_COUNT = 384;
    private static final int DEAD_COUNT = 512;
    private static final int ABORT = 640;
    private static final int TRACE_OFF = 768;
    private static final int RETURNS = 896; /* chunks to give back to the operating system: aligned, large */
    private static final int HOLE_LIMIT = 776; /* holes that this pause may fill */
    private static final long IDLE = 1;

    /* A segment: next, count, capacity, entries. */
    private static final int SEGMENT_NEXT = 0;
    private static final int SEGMENT_COUNT = 8;
    private static final int SEGMENT_CAPACITY = 16;
    static final int SEGMENT_ENTRIES = 24;
    private static final int SEGMENT_SIZE = 4096;

    private static final int MAX_HOLES = 256 * 1024;
    static final int MIN_HOLE = 2048;
    private static final int MAX_DEAD = 128 * 1024;
    private static final int DEAD_PER_PAUSE = 96;
    private static final long DEAD_BYTES_PER_PAUSE = 32L << 20;

    static final FrameMark MARKER = new FrameMark();
    private static final LongList STACK = new LongList();
    private static final LongList WEAK = new LongList();
    private static final LongList DEFERRED = new LongList();
    private static final VMMutex WAKE_MUTEX = new VMMutex("frameMarkWake");
    private static final VMCondition WAKE = new VMCondition(WAKE_MUTEX);
    private static final CEntryPointLiteral<CFunctionPointer> THREAD_MAIN = CEntryPointLiteral.create(FrameMark.class, "threadMain", IsolateThread.class);

    private static Pointer block;
    private static Pointer regions;
    private static long regionCount;
    private static long firstRegion;
    private static long lastRegion;
    private static Pointer rootRegions;
    private static Pointer holes;
    private static Pointer dead;
    private static long deadNext;
    private static long holesMade; /* the marker's own count, ahead of HOLE_COUNT within a chunk */
    private static boolean quit;

    private static int phase;
    private static int cycle;
    /* The chunks that the marker prepares or sweeps. */
    private static AlignedHeader firstChunk;
    private static AlignedHeader lastChunk;
    private static UnalignedHeader firstLarge;
    private static UnalignedHeader lastLarge;
    private static long holeBytes;
    private static long promotedBytes;

    /* The current pause. */
    private static boolean wasIdle;
    private static boolean starting;
    private static boolean tracing;
    private static boolean finished;

    /* For the log. */
    static int cycles;
    static long clearedWeak;

    @Platforms(Platform.HOSTED_ONLY.class)
    private FrameMark() {
    }

    // ------------------------------------------------------------------ the table of regions

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void initialize(UnsignedWord addressSpace, boolean mayRest, int threadClass) {
        if (block.isNonNull()) {
            return;
        }
        rests = mayRest;
        markerClass = threadClass;
        regionCount = (addressSpace.rawValue() >>> REGION_SHIFT) + 2;
        regions = UntrackedNullableNativeMemory.calloc(Word.unsigned(regionCount));
        rootRegions = UntrackedNullableNativeMemory.calloc(Word.unsigned(regionCount));
        FrameReserve.initialize();
        holes = UntrackedNullableNativeMemory.calloc(Word.unsigned(MAX_HOLES * 16L));
        dead = UntrackedNullableNativeMemory.calloc(Word.unsigned(MAX_DEAD * 8L));
        Pointer memory = UntrackedNullableNativeMemory.calloc(Word.unsigned(1024 + 128));
        VMError.guarantee(rootRegions.isNonNull() && regions.isNonNull() && holes.isNonNull() && dead.isNonNull() && memory.isNonNull(), "frame GC: no memory for the marker");
        block = memory.add(127).and(~127);
        block.writeLong(HANDOVER, IDLE);
        if (!FrameWorkers.startThread(THREAD_MAIN.getFunctionPointer(), FrameWorkers.MAX_WORKERS)) {
            phase = -1; /* no concurrent marking: complete pauses do it all */
        }
    }

    @Uninterruptible(reason = "Tear-down in progress.")
    static void stop() {
        if (block.isNull() || phase == -1) {
            return;
        }
        writeVolatile(ABORT, 1);
        WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
        quit = true;
        WAKE.broadcast();
        WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static UnsignedWord region(Pointer p) {
        return p.subtract((UnsignedWord) KnownIntrinsics.heapBase()).unsignedShiftRight(REGION_SHIFT);
    }

    /** A chunk joins the old generation: everything in it is alive as far as a marking under way is concerned. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void noteOld(AlignedHeader chunk) {
        chunk.setMarkLimit(AlignedHeapChunk.getObjectsStart(chunk));
        chunk.setSweptCycle(cycle);
        /* The mark bits stay as they are: nobody reads them above the limit, and prepare() clears them before it raises it. */
        long region = region(HeapChunk.asPointer(chunk)).rawValue();
        regions.writeByte(Word.unsigned(region), OLD_NEW);
        noteRegion(region);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void noteOld(UnalignedHeader chunk) {
        chunk.setMarkCycle(cycle);
        promotedBytes += HeapChunk.getEndOffset(chunk).rawValue();
        long region = region(UnalignedHeapChunk.getObjectStart(chunk)).rawValue();
        regions.writeByte(Word.unsigned(region), OLD_LARGE);
        noteRegion(region);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void noteRegion(long region) {
        firstRegion = firstRegion == 0 || region < firstRegion ? region : firstRegion;
        lastRegion = region > lastRegion ? region : lastRegion;
    }

    /**
     * The old chunks as they are now, for the workers: they need not follow a list through the headers of all chunks, each of
     * which is a wait for the memory that only one of them can make at a time. Returns how many entries there are.
     */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static long copyRegions() {
        if (lastRegion == 0) {
            return 0;
        }
        long count = lastRegion - firstRegion + 1;
        UnmanagedMemoryUtil.copyForward(regions.add(Word.unsigned(firstRegion)), rootRegions, Word.unsigned(count));
        return count;
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static Pointer rootChunk(long i) {
        return ((Pointer) KnownIntrinsics.heapBase()).add(Word.unsigned(firstRegion + i << REGION_SHIFT));
    }

    /** 0: no old chunk begins here, 1: one with many objects, 2: one with a large object. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static int rootKind(long i) {
        byte kind = rootRegions.readByte(Word.unsigned(i));
        return kind == OTHER || kind == BORN ? 0 : kind == OLD_LARGE ? 2 : 1; /* chunks that were born old are scanned as a whole, not by their cards */
    }

    /** By the thread that allocates. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void noteBorn(AlignedHeader chunk) {
        regions.writeByte(region(HeapChunk.asPointer(chunk)), BORN);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public static boolean isBorn(AlignedHeader chunk) {
        return regions.isNonNull() && regions.readByte(region(HeapChunk.asPointer(chunk))) == BORN;
    }

    /** Is the object in a chunk of the old generation, also when its header does not say so yet? */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isInOldRegion(Pointer p) {
        return regions.readByte(region(p)) != OTHER;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean hasRegions() {
        return regions.isNonNull();
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void noteFree(AlignedHeader chunk) {
        if (regions.isNonNull()) {
            regions.writeByte(region(HeapChunk.asPointer(chunk)), OTHER);
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void noteFree(UnalignedHeader chunk) {
        if (regions.isNonNull()) {
            regions.writeByte(region(UnalignedHeapChunk.getObjectStart(chunk)), OTHER);
        }
    }

    // ------------------------------------------------------------------ what a pause asks

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isMarking() {
        return phase == MARKING;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isStarting() {
        return starting;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isTracing() {
        return tracing;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean mayTrace() {
        return block.readLong(TRACE_OFF, LocationIdentity.ANY_LOCATION) == 0;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void stopTracing() {
        block.writeLong(TRACE_OFF, 1, LocationIdentity.ANY_LOCATION);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public static int cycle() {
        return cycle;
    }

    /** Dead objects of the chunk have not been replaced: their references may lead nowhere, the mark bits tell. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public static boolean isUnswept(AlignedHeader chunk) {
        if (phase < SWEEPING) {
            return false;
        }
        boolean result = chunk.getSweptCycle() != cycle;
        MembarNode.memoryBarrier(MembarNode.FenceKind.LOAD_ACQUIRE);
        return result;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public static boolean isDead(UnalignedHeader chunk) {
        return phase >= SWEEPING && chunk.getMarkCycle() != cycle;
    }

    private static AlignedHeader brokenChunk;
    private static Pointer brokenStart;
    private static Pointer brokenEnd;
    private static Pointer brokenFirst;
    private static Pointer brokenAt;
    private static int brokenBy;
    private static boolean broken;

    /** Only for checks. A card walk ran into something that is no object: only the collecting thread can print. */
    @NeverInline("Only for checks")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public static void report(AlignedHeader chunk, Pointer start, Pointer end, Pointer first, Pointer at) {
        int by = FrameWorkers.currentWorker();
        if (!broken) {
            brokenChunk = chunk;
            brokenStart = start;
            brokenEnd = end;
            brokenFirst = first;
            brokenAt = at;
            brokenBy = by;
            MembarNode.memoryBarrier(MembarNode.FenceKind.FULL);
            broken = true;
        }
        while (true) {
            if (by == 0) {
                checkBroken();
            }
            FrameThreads.await(1000);
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void checkBroken() {
        if (broken) {
            dump(brokenChunk, brokenStart, brokenEnd, brokenFirst, brokenAt);
        }
    }

    /** A card walk ran into something that is no object. */
    @NeverInline("Only for checks")
    @Uninterruptible(reason = "Only for checks: the process ends after this.", calleeMustBe = false)
    private static void dump(AlignedHeader chunk, Pointer start, Pointer end, Pointer first, Pointer at) {
        com.oracle.svm.core.log.Log log = com.oracle.svm.core.log.Log.log();
        log.string("worker ").signed(brokenBy).string(" found no object at ").zhex(at).string(", walk of ").zhex(start).string(" - ").zhex(end).string(" from ").zhex(first).string(" chunk ").zhex(HeapChunk.asPointer(chunk)).string(" phase ").signed(phase)
                        .string(" swept ").signed(chunk.getSweptCycle()).string(" cycle ").signed(cycle).string(" limit ").zhex(chunk.getMarkLimit()).string(" top ").zhex(HeapChunk.getTopPointer(chunk)).newline();
        Pointer p = first;
        while (p.belowThan(at)) {
            Pointer next = com.oracle.svm.core.hub.LayoutEncoding.getObjectEndInGC(p.toObjectNonNull());
            log.string("  ").zhex(p).string(" size ").signed(next.subtract(p).rawValue()).string(" header ").zhex(p.readLong(0)).newline();
            p = next;
        }
        for (int i = -4; i < 24; i++) {
            log.string("  ").zhex(at.add(i * 8)).string(": ").zhex(at.add(i * 8).readLong(0)).newline();
        }
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            FrameWorkers.worker(i).dump(log);
        }
        AlignedChunkRememberedSet.dumpCards(log, chunk, start.subtract(2048), end.add(2048));
        VMError.shouldNotReachHere("frame GC: heap is broken");
    }

    /** For the log: the phase * 10 + the kind of the chunk's region. */
    public static int state(AlignedHeader chunk) {
        return phase * 10 + regions.readByte(region(HeapChunk.asPointer(chunk)));
    }

    /** While marking: is this old object known to be alive? */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isLive(Pointer p) {
        byte kind = regions.readByte(region(p));
        if (kind == OLD) {
            AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(p);
            return p.aboveOrEqual(chunk.getMarkLimit()) || AlignedChunkRememberedSet.isMarked(chunk, p);
        } else if (kind == OLD_LARGE) {
            return UnalignedHeapChunk.getEnclosingChunkFromObjectPointer(p).getMarkCycle() == cycle;
        }
        return true;
    }

    /**
     * In the pause that ends a marking: an old object that nothing refers to. A reference object of that kind is found
     * when its card is dirty, but nobody waits for it any more, and in a queue it would outlive its memory.
     */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isGarbage(Object obj) {
        return finished && !HeapImpl.getHeapImpl().isInImageHeap(obj) && !isLive(Word.objectToUntrackedPointer(obj));
    }

    /** True when this call marked the old object. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean mark(Pointer p) {
        byte kind = regions.readByte(region(p));
        if (kind == OLD) {
            AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(p);
            return p.belowThan(chunk.getMarkLimit()) && AlignedChunkRememberedSet.mark(chunk, p, true);
        } else if (kind == OLD_LARGE) {
            Pointer field = UnalignedHeapChunk.getEnclosingChunkFromObjectPointer(p).addressOfMarkCycle();
            int old = field.readInt(0, LocationIdentity.ANY_LOCATION);
            return old != cycle && field.logicCompareAndSwapInt(0, old, cycle, LocationIdentity.ANY_LOCATION);
        }
        return false;
    }

    // ------------------------------------------------------------------ pauses

    /** Before anything else in a pause. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void beginPause(boolean complete) {
        completePause = complete;
        starting = false;
        tracing = false;
        finished = false;
        if (phase == -1) {
            return;
        }
        wasIdle = handover() == IDLE;
        /*
         * A chunk swept in the middle of this pause may be in the hands of a worker that still goes by its mark bits and
         * writes to its cards: nobody fills its holes before the next pause.
         */
        block.writeLong(HOLE_LIMIT, block.readWordVolatile(HOLE_COUNT, LocationIdentity.ANY_LOCATION).rawValue());
        MembarNode.memoryBarrier(MembarNode.FenceKind.LOAD_ACQUIRE);
        if (complete) {
            if (!wasIdle) {
                writeVolatile(ABORT, 1);
                int step = 0;
                while (handover() != IDLE) {
                    FrameThreads.await(step++);
                }
                writeVolatile(ABORT, 0);
            }
            wasIdle = true;
            phase = OFF;
            forget();
            return;
        }
        if (!wasIdle) {
            return;
        }
        MembarNode.memoryBarrier(MembarNode.FenceKind.LOAD_ACQUIRE);
        if (phase == READY) {
            /* What was promoted since the marker has prepared the chunks. */
            AlignedHeader chunk = lastChunk.isNonNull() ? HeapChunk.getNext(lastChunk) : oldSpace().getFirstAlignedHeapChunk();
            while (chunk.isNonNull()) {
                prepare(chunk);
                chunk = HeapChunk.getNext(chunk);
            }
            cycle++;
            cycles++;
            phase = MARKING;
            starting = true;
            WEAK.truncate(0);
            DEFERRED.truncate(0);
        } else if (phase == MARKING) {
            tracing = true;
            block.writeLong(TRACE_OFF, 0);
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static void forget() {
        block.writeLong(HOLE_COUNT, 0);
        block.writeLong(HOLE_NEXT, 0);
        block.writeLong(HOLE_LIMIT, 0);
        holesMade = 0;
        block.writeLong(DEAD_COUNT, 0);
        deadNext = 0;
        holeBytes = 0;
        STACK.truncate(0);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static Space oldSpace() {
        return ((CopyingOldGeneration) HeapImpl.getHeapImpl().getOldGeneration()).getFromSpace();
    }

    /** Objects that only a pause may look into. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void pushDeferred(Worker worker) {
        if (tracing) {
            while (DEFERRED.size() > 0) {
                worker.addRoot(Word.pointer(DEFERRED.pop()));
            }
        }
    }

    /** After the pause's work: has everything alive been marked? */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean endWork() {
        if (tracing && mayTrace()) {
            finished = true;
            for (int i = 0; i < FrameWorkers.workers(); i++) {
                if (FrameWorkers.worker(i).markedForMarker() != 0) {
                    finished = false;
                }
            }
        }
        return finished;
    }

    private static boolean completePause;

    /** In a pause: the marker will give this chunk back. False when the caller has to do it now. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean returnLater(HeapChunk.Header<?> chunk, boolean aligned) {
        if (phase == -1 || completePause) {
            return false;
        }
        int list = RETURNS + (aligned ? 0 : 8);
        Pointer c = HeapChunk.asPointer(chunk);
        Pointer first;
        do {
            first = block.readWordVolatile(list, LocationIdentity.ANY_LOCATION);
            HeapChunk.setNext((AlignedHeader) c, (AlignedHeader) first); /* the links are the same in both kinds */
        } while (!block.logicCompareAndSwapWord(list, first, c, LocationIdentity.ANY_LOCATION));
        return true;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static boolean hasReturns() {
        return block.readWordVolatile(RETURNS, LocationIdentity.ANY_LOCATION).rawValue() != 0 || block.readWordVolatile(RETURNS + 8, LocationIdentity.ANY_LOCATION).rawValue() != 0;
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void doReturns(boolean aligned) {
        int list = RETURNS + (aligned ? 0 : 8);
        Pointer c;
        do {
            c = block.readWordVolatile(list, LocationIdentity.ANY_LOCATION);
            if (c.isNull()) {
                return;
            }
        } while (!block.logicCompareAndSwapWord(list, c, Word.nullPointer(), LocationIdentity.ANY_LOCATION));
        while (c.isNonNull()) {
            if (rests) {
                rest(); /* giving memory back stops every processor of the program for a moment */
            }
            HeapChunk.Header<?> chunk = (HeapChunk.Header<?>) c;
            Pointer next = HeapChunk.asPointer(HeapChunk.getNext((AlignedHeader) c));
            if (aligned) {
                ChunkBasedCommittedMemoryProvider.get().freeAlignedChunk(c, HeapParameters.getAlignedHeapChunkSize(), HeapParameters.getAlignedHeapChunkAlignment());
            } else {
                UnsignedWord size = HeapChunk.getEndOffset(chunk); /* read once: keep() wipes the header, also when it says no afterwards */
                if (!FrameLargeCache.keep(c, size)) {
                    ChunkBasedCommittedMemoryProvider.get().freeUnalignedChunk(c, size);
                }
            }
            c = next;
        }
    }

    /** Chunks that the marker found empty go back; a few in each pause. */
    static void releaseDead(GCImpl.ChunkReleaser releaser) {
        if (phase < SWEEPING) {
            return;
        }
        boolean idle = handover() == IDLE;
        long count = block.readWordVolatile(DEAD_COUNT, LocationIdentity.ANY_LOCATION).rawValue();
        MembarNode.memoryBarrier(MembarNode.FenceKind.LOAD_ACQUIRE);
        Space old = oldSpace();
        int n = 0;
        long bytes = 0;
        while (deadNext < count && n < DEAD_PER_PAUSE && bytes < DEAD_BYTES_PER_PAUSE) {
            long entry = dead.readLong(Word.unsigned(deadNext << 3));
            if ((entry & 1) == 0) {
                AlignedHeader chunk = Word.pointer(entry);
                old.extractAlignedHeapChunk(chunk);
                noteFree(chunk);
                releaser.add(chunk);
            } else {
                UnalignedHeader chunk = Word.pointer(entry - 1);
                bytes += HeapChunk.getEndOffset(chunk).rawValue();
                old.extractUnalignedHeapChunk(chunk);
                noteFree(chunk);
                releaser.add(chunk);
            }
            deadNext++;
            n++;
        }
        if (idle && phase == SWEPT && deadNext == count) {
            phase = OFF;
            block.writeLong(DEAD_COUNT, 0);
            deadNext = 0;
        }
    }

    /** At the end of a marking: references to objects that only they refer to are cleared. */
    static Reference<?> processWeak(Reference<?> pending) {
        if (!finished) {
            return pending;
        }
        clearedWeak = 0;
        Reference<?> head = processWeak(WEAK, pending);
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            Worker worker = FrameWorkers.worker(i);
            head = processWeak(worker.weakOld, head);
            head = processWeak(worker.weakYoung, head);
        }
        return head;
    }

    private static Reference<?> processWeak(LongList list, Reference<?> pending) {
        Reference<?> head = pending;
        for (long i = 0; i < list.size(); i++) {
            Reference<?> dr = (Reference<?>) Word.<Pointer> pointer(list.get(i)).toObjectNonNull();
            Pointer referent = ReferenceInternals.getReferentPointer(dr);
            if (referent.isNull() || HeapImpl.getHeapImpl().isInImageHeap(referent) || isLive(referent)) {
                continue;
            }
            if (isGarbage(dr)) {
                continue; /* seen in a dirty card, but nothing refers to it: in a queue it would outlive its memory */
            }
            ReferenceInternals.setReferent(dr, null);
            clearedWeak++;
            if (ReferenceInternals.hasQueue(dr) && ReferenceInternals.getDiscoveredPointer(dr).isNull()) {
                ReferenceInternals.setNextDiscovered(dr, head);
                head = dr;
            }
        }
        list.truncate(0);
        return head;
    }

    /** Last in a pause: the marker gets its work. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void endPause(boolean complete, boolean startCycle) {
        if (phase == -1) {
            return;
        }
        boolean wake = hasReturns() || FrameReserve.isShort();
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            Worker worker = FrameWorkers.worker(i);
            promotedBytes += worker.promotedBytes;
            worker.promotedBytes = 0;
        }
        if (complete) {
            promotedBytes = 0;
        }
        if (phase == MARKING) {
            if (finished) {
                phase = SWEEPING;
                promotedBytes = 0;
                holeBytes = 0;
                captureChunks();
                writeVolatile(HANDOVER, 0);
                wake = true;
            } else {
                for (int i = 0; i < FrameWorkers.workers(); i++) {
                    Pointer segment = FrameWorkers.worker(i).takeSegment();
                    if (segment.isNonNull()) {
                        wake |= pushSegment(segment);
                    }
                }
            }
        } else if (phase == OFF && startCycle) {
            for (int i = 0; i < FrameWorkers.workers(); i++) {
                FrameWorkers.worker(i).leaveChunks(); /* no chunk that the marker prepares gets new objects */
            }
            forget();
            captureChunks();
            phase = PREPARE;
            writeVolatile(HANDOVER, 0);
            wake = true;
        }
        FrameHuge.afterPause();
        if (wake || FrameHuge.hasWork()) {
            WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
            WAKE.signal();
            WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static void captureChunks() {
        Space old = oldSpace();
        firstChunk = old.getFirstAlignedHeapChunk();
        lastChunk = old.getLastAlignedHeapChunk();
        firstLarge = old.getFirstUnalignedHeapChunk();
        lastLarge = old.getLastUnalignedHeapChunk();
    }

    static long promotedSinceCycle() {
        return promotedBytes;
    }

    /** Of the last sweep. */
    static long holesFound() {
        return holesMade;
    }

    /** Bytes in holes, which count as free in the old generation. */
    static long holeBytes() {
        return phase >= SWEEPING || phase == OFF ? holeBytes : 0;
    }

    static boolean isOff() {
        return phase == OFF;
    }

    /** For checks of the whole heap. */
    static void awaitIdle() {
        int step = 0;
        while (phase != -1 && block.isNonNull() && handover() != IDLE) {
            FrameThreads.await(step++);
        }
    }

    static String describe() {
        if (starting) {
            return " mark start";
        } else if (finished) {
            return " mark end";
        } else if (tracing) {
            return " mark retry";
        }
        return switch (phase) {
            case PREPARE, READY -> " prepare";
            case MARKING -> " marking";
            case SWEEPING -> " sweeping";
            case SWEPT -> " swept";
            default -> "";
        };
    }

    // ------------------------------------------------------------------ handing over

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static long handover() {
        return block.readWordVolatile(HANDOVER, LocationIdentity.ANY_LOCATION).rawValue();
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void writeVolatile(int offset, long value) {
        block.writeWordVolatile(offset, Word.unsigned(value));
    }

    /** True when the marker was asleep. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static boolean pushSegment(Pointer segment) {
        while (true) {
            long old = handover();
            segment.writeLong(SEGMENT_NEXT, old == IDLE ? 0 : old);
            if (block.logicCompareAndSwapLong(HANDOVER, old, segment.rawValue(), LocationIdentity.ANY_LOCATION)) {
                return old == IDLE;
            }
        }
    }

    /** Only on the collecting thread: segments come back from the marker alone. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static Pointer newSegment() {
        while (true) {
            Pointer segment = block.readWordVolatile(FREE, LocationIdentity.ANY_LOCATION);
            if (segment.isNull()) {
                break;
            }
            if (block.logicCompareAndSwapWord(FREE, segment, segment.readWord(SEGMENT_NEXT), LocationIdentity.ANY_LOCATION)) {
                segment.writeLong(SEGMENT_COUNT, 0);
                return segment;
            }
        }
        Pointer segment = UntrackedNullableNativeMemory.malloc(Word.unsigned(SEGMENT_ENTRIES + SEGMENT_SIZE * 8));
        VMError.guarantee(segment.isNonNull(), "frame GC: no memory for a segment");
        segment.writeLong(SEGMENT_COUNT, 0);
        segment.writeLong(SEGMENT_CAPACITY, SEGMENT_SIZE);
        return segment;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static long segmentCount(Pointer segment) {
        return segment.readLong(SEGMENT_COUNT);
    }

    /** Adds an entry and returns the segment, which may have moved. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static Pointer addToSegment(Pointer segment, long entry) {
        Pointer result = segment;
        long count = result.readLong(SEGMENT_COUNT);
        long capacity = result.readLong(SEGMENT_CAPACITY);
        if (count == capacity) {
            result = UntrackedNullableNativeMemory.realloc(result, Word.unsigned(SEGMENT_ENTRIES + capacity * 16));
            VMError.guarantee(result.isNonNull(), "frame GC: no memory for a segment");
            result.writeLong(SEGMENT_CAPACITY, capacity * 2);
        }
        result.writeLong(Word.unsigned(SEGMENT_ENTRIES + (count << 3)), entry);
        result.writeLong(SEGMENT_COUNT, count + 1);
        return result;
    }

    // ------------------------------------------------------------------ the marker

    @Uninterruptible(reason = "Not attached to the isolate.")
    @CEntryPoint(include = UseSerialOrEpsilonGC.class, publishAs = CEntryPoint.Publish.NotPublished)
    @CEntryPointOptions(prologue = InitializeReservedRegistersPrologue.class, epilogue = CEntryPointOptions.NoEpilogue.class)
    @SuppressWarnings("unused")
    private static void threadMain(IsolateThread self) {
        FrameThreads.singleton().prepareMarker();
        FrameThreads.singleton().prepareMarkerClass(markerClass);
        while (true) {
            WAKE_MUTEX.lockNoTransitionUnspecifiedOwner();
            while (handover() == IDLE && !quit && !hasReturns() && !FrameReserve.isShort() && !FrameHuge.hasWork()) {
                WAKE.blockNoTransitionUnspecifiedOwner();
            }
            boolean stop = quit;
            WAKE_MUTEX.unlockNoTransitionUnspecifiedOwner();
            if (stop) {
                return;
            }
            FrameReserve.fill();
            doReturns(true);
            doReturns(false);
            if (handover() != IDLE) {
                work();
            } else if (FrameHuge.hasWork()) {
                FrameHuge.work();
            }
        }
    }

    /** Something waits for the marker thread that is more urgent than huge pages. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isWanted() {
        return quit || handover() != IDLE || hasReturns();
    }

    static boolean rests;
    static int markerClass;
    static long rested;

    /** Leaves the caches and the processor to a long picture, but not for ever: a cycle has to end. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void rest() {
        int naps = 0;
        while (naps < 400 && FrameHint.inLongFrame() && !aborted()) {
            FrameThreads.singleton().nap();
            naps++;
        }
        rested += naps;
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void work() {
        while (true) {
            int current = phase;
            if (current == PREPARE) {
                prepareChunks();
            } else if (current == MARKING) {
                markAll();
            } else if (current == SWEEPING) {
                sweep();
            }
            if (aborted()) {
                takeSegments();
                STACK.truncate(0);
                writeVolatile(HANDOVER, IDLE);
                return;
            }
            if (block.logicCompareAndSwapLong(HANDOVER, 0, IDLE, LocationIdentity.ANY_LOCATION)) {
                return;
            }
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static boolean aborted() {
        if (block.readWordVolatile(ABORT, LocationIdentity.ANY_LOCATION).rawValue() != 0) {
            return true;
        }
        if (FrameReserve.isShort()) { /* this is called every now and then in all long work of the marker */
            FrameReserve.fill();
        }
        return false;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static void prepare(AlignedHeader chunk) {
        AlignedChunkRememberedSet.clearMarks(chunk);
        chunk.setMarkLimit(HeapChunk.getTopPointer(chunk));
        regions.writeByte(region(HeapChunk.asPointer(chunk)), OLD);
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void prepareChunks() {
        AlignedHeader chunk = firstChunk;
        while (chunk.isNonNull()) {
            prepare(chunk);
            if (chunk.equal(lastChunk) || aborted()) {
                break;
            }
            chunk = HeapChunk.getNext(chunk);
        }
        phase = READY;
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void takeSegments() {
        long first;
        do {
            first = handover();
            if (first == 0) {
                return;
            }
        } while (!block.logicCompareAndSwapLong(HANDOVER, first, 0, LocationIdentity.ANY_LOCATION));
        Pointer segment = Word.pointer(first);
        while (segment.isNonNull()) {
            Pointer next = segment.readWord(SEGMENT_NEXT);
            long count = segment.readLong(SEGMENT_COUNT);
            UnmanagedMemoryUtil.copyLongsForward(segment.add(SEGMENT_ENTRIES), STACK.append(count), Word.unsigned(count << 3));
            Pointer free;
            do {
                free = block.readWordVolatile(FREE, LocationIdentity.ANY_LOCATION);
                segment.writeWord(SEGMENT_NEXT, free);
            } while (!block.logicCompareAndSwapWord(FREE, free, segment, LocationIdentity.ANY_LOCATION));
            segment = next;
        }
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void markAll() {
        while (true) {
            takeSegments();
            if (STACK.size() == 0) {
                break;
            }
            long n = 0;
            while (STACK.size() > 0) {
                if (rests && (++n & 255) == 0) {
                    rest();
                }
                scan(Word.<Pointer> pointer(STACK.pop()).toObjectNonNull());
                if (aborted()) {
                    return;
                }
            }
        }
        /* Fewer references for the pause to check. */
        long kept = 0;
        for (long i = 0; i < WEAK.size(); i++) {
            Reference<?> dr = (Reference<?>) Word.<Pointer> pointer(WEAK.get(i)).toObjectNonNull();
            Pointer referent = ReferenceInternals.getReferentPointer(dr);
            if (referent.isNonNull() && !isLive(referent)) {
                WEAK.set(kept, WEAK.get(i));
                kept++;
            }
        }
        WEAK.truncate(kept);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    private static void scan(Object obj) {
        DynamicHub hub = KnownIntrinsics.readHub(obj);
        int hubType = hub.getHubType();
        if (hubType == HubType.PRIMITIVE_ARRAY) {
            return;
        }
        if (probability(SLOW_PATH_PROBABILITY, hubType == HubType.STORED_CONTINUATION_INSTANCE)) {
            DEFERRED.add(Word.objectToUntrackedPointer(obj).rawValue());
            return;
        }
        if (probability(SLOW_PATH_PROBABILITY, hub.isReferenceInstanceClass())) {
            discover((Reference<?>) obj);
        }
        InteriorObjRefWalker.walkObjectInline(obj, MARKER);
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void discover(Reference<?> dr) {
        Pointer referent = ReferenceInternals.getReferentPointer(dr);
        if (referent.isNull() || isLive(referent)) {
            return; /* also when it is young: pauses take care of that */
        }
        if (ReferenceObjectProcessing.keepsSoftReferent(dr)) {
            if (mark(referent)) {
                STACK.add(referent.rawValue());
            }
        } else {
            WEAK.add(Word.objectToUntrackedPointer(dr).rawValue());
        }
    }

    @Override
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public void visitObjectReferences(Pointer firstObjRef, boolean compressed, int referenceSize, Object holderObject, int count) {
        Pointer pos = firstObjRef;
        Pointer end = firstObjRef.add(Word.unsigned(count).multiply(referenceSize));
        while (pos.belowThan(end)) {
            Pointer p = ReferenceAccess.singleton().readObjectAsUntrackedPointer(pos, compressed);
            if (p.isNonNull() && mark(p)) {
                STACK.add(p.rawValue());
            }
            pos = pos.add(referenceSize);
        }
    }

    // ------------------------------------------------------------------ sweeping

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void sweep() {
        AlignedHeader chunk = firstChunk;
        while (chunk.isNonNull()) {
            AlignedHeader next = chunk.equal(lastChunk) ? Word.nullPointer() : HeapChunk.getNext(chunk);
            sweep(chunk);
            if (rests) {
                rest();
            }
            if (aborted()) {
                return;
            }
            chunk = next;
        }
        UnalignedHeader large = firstLarge;
        while (large.isNonNull()) {
            UnalignedHeader next = large.equal(lastLarge) ? Word.nullPointer() : HeapChunk.getNext(large);
            if (large.getMarkCycle() != cycle && large.getPinnedObjectCount() == 0) {
                addDead(HeapChunk.asPointer(large).rawValue() | 1);
            }
            large = next;
        }
        phase = SWEPT;
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void addDead(long entry) {
        long count = block.readLong(DEAD_COUNT);
        VMError.guarantee(count < MAX_DEAD, "frame GC: too many dead chunks");
        dead.writeLong(Word.unsigned(count << 3), entry);
        MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
        writeVolatile(DEAD_COUNT, count + 1);
    }

    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void sweep(AlignedHeader chunk) {
        Pointer start = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer limit = chunk.getMarkLimit();
        Pointer top = HeapChunk.getTopPointer(chunk);
        Pointer end = HeapChunk.getEndPointer(chunk);
        Pointer live = AlignedChunkRememberedSet.nextMarked(chunk, start, limit);
        if (live.equal(limit) && limit.equal(top) && chunk.getPinnedObjectCount() == 0) {
            addDead(HeapChunk.asPointer(chunk).rawValue());
            return;
        }
        Pointer gap = start;
        while (true) {
            if (gap.belowThan(live)) {
                fill(chunk, gap, live);
            }
            if (live.equal(limit)) {
                break;
            }
            gap = LayoutEncoding.getObjectEndInGC(live.toObjectNonNull());
            live = AlignedChunkRememberedSet.nextMarked(chunk, gap, limit);
        }
        if (top.belowThan(end)) {
            fill(chunk, top, end);
            MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
            HeapChunk.setTopPointer(chunk, end);
        }
        MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
        chunk.setSweptCycle(cycle);
        /* Only now: new objects have no mark bits, they are found only in a chunk that counts as swept. */
        MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
        writeVolatile(HOLE_COUNT, holesMade);
    }

    /** Makes a gap parseable, and offers its whole cards when there are enough of them. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    private static void fill(AlignedHeader chunk, Pointer from, Pointer to) {
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        long card = AlignedChunkRememberedSet.CARD;
        Pointer a = objectsStart.add(Word.unsigned((from.subtract(objectsStart).rawValue() + card - 1) / card * card));
        Pointer b = objectsStart.add(Word.unsigned(to.subtract(objectsStart).rawValue() / card * card));
        if (b.belowThan(a.add(FrameTuning.minHole))) { /* a may be behind b */
            fillRange(chunk, from, to);
            return;
        }
        fillRange(chunk, from, a);
        fillRange(chunk, a, b);
        fillRange(chunk, b, to);
        AlignedChunkRememberedSet.cleanCards(chunk, a, b.subtract(a));
        long count = holesMade;
        if (count < MAX_HOLES) {
            holes.writeWord(Word.unsigned(count << 4), a);
            holes.writeWord(Word.unsigned((count << 4) + 8), b);
            holeBytes += b.subtract(a).rawValue();
            holesMade = count + 1;
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void fillRange(AlignedHeader chunk, Pointer from, Pointer to) {
        if (from.belowThan(to)) {
            UnsignedWord size = to.subtract(from);
            FillerObjectUtil.writeFillerObjectAt(from, size, true);
            AlignedChunkRememberedSet.setFirstObjectTableForObject(chunk, from.toObjectNonNull(), size);
        }
    }

    /** The next hole for a worker: its start and end at the given place; false when there is none. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean takeHole(Pointer result) {
        long first = claimHoles(1);
        if (first < 0) {
            return false;
        }
        readHole(first, result);
        return true;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void readHole(long index, Pointer result) {
        result.writeLong(0, holes.readLong(Word.unsigned(index << 4)));
        result.writeLong(8, holes.readLong(Word.unsigned((index << 4) + 8)));
    }

    /** Neighbouring holes for one worker: they mostly lie in the same chunk. The index of the first, or -1. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static long claimHoles(long many) {
        if (phase != SWEEPING && phase != SWEPT && phase != OFF) {
            return -1;
        }
        while (true) {
            long next = block.readWordVolatile(HOLE_NEXT, LocationIdentity.ANY_LOCATION).rawValue();
            long count = block.readLong(HOLE_LIMIT, LocationIdentity.ANY_LOCATION);
            if (next + many > count) {
                return -1; /* a few are left over until the marker makes more */
            }
            if (block.logicCompareAndSwapLong(HOLE_NEXT, next, next + many, LocationIdentity.ANY_LOCATION)) {
                MembarNode.memoryBarrier(MembarNode.FenceKind.LOAD_ACQUIRE);
                return next;
            }
        }
    }
}
