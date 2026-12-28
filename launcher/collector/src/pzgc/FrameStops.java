/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;

import com.oracle.svm.core.NeverInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.annotate.Alias;
import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import com.oracle.svm.core.locks.VMMutex;
import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.nodes.CFunctionEpilogueNode;
import com.oracle.svm.core.nodes.CFunctionPrologueNode;
import com.oracle.svm.core.thread.PlatformThreads;
import com.oracle.svm.core.thread.ThreadSuspendSupport;
import com.oracle.svm.core.thread.VMThreads;
import com.oracle.svm.core.thread.VMThreads.StatusSupport;
import com.oracle.svm.core.threadlocal.FastThreadLocalFactory;
import com.oracle.svm.core.threadlocal.FastThreadLocalInt;
import com.oracle.svm.core.util.VMError;

import jdk.graal.compiler.nodes.PauseNode;
import jdk.graal.compiler.word.Word;

/**
 * Stop and return of the program's threads. SubstrateVM lets every stopped thread wait in pthread_mutex_lock of one mutex, so
 * they come back one after the other: each has to be woken by the one before. Here they wait for a word that is set back for
 * all of them at once, and take the mutex (held for some nanoseconds each) behind a gate where they spin.
 */
public final class FrameStops {
    private static final int STOPPED = 0; /* what the threads wait for: the lower 32 bits */
    private static final int WAITING = 64;
    private static final int GATE = 128;
    private static final int RELEASED = 192; /* only written while all are stopped, read by all */

    /** 1: draws and simulates the frames, its return comes first. */
    static final FastThreadLocalInt roleTL = FastThreadLocalFactory.createInt("FrameStops.role");

    private static Pointer block;
    private static boolean broadcast;
    private static boolean spin;
    private static int rests;

    /* For the log. */
    private static long asked;
    private static long reached;
    static long lastReturn;
    static long lastEagerReturn;
    static int returned;
    private static long loggedReturn;
    private static long loggedEagerReturn;
    private static int loggedReturned;

    private FrameStops() {
    }

    static void start() {
        if (block.isNull()) {
            Pointer memory = UntrackedNullableNativeMemory.calloc(Word.unsigned(512));
            if (memory.isNonNull()) {
                block = memory.add(127).and(~127);
            }
        }
        broadcast = FrameGCOptions.FrameStopBroadcast.getValue() && block.isNonNull() && FrameThreads.singleton().canWait();
        rests = FrameGCOptions.FrameOwnerRests.getValue();
        spin = FrameGCOptions.FrameStopSpin.getValue();
    }

    /** Before the threads are asked to stop; the thread mutex is held. */
    static void prepare() {
        asked = System.nanoTime();
        if (block.isNonNull()) {
            loggedReturn = lastReturn;
            loggedEagerReturn = lastEagerReturn;
            loggedReturned = returned;
            lastReturn = 0;
            lastEagerReturn = 0;
            returned = 0;
            if (broadcast) {
                write(STOPPED, 1);
            }
        }
    }

    static void allStopped() {
        reached = System.nanoTime();
    }

    /** The mutex is free again and all states are set back. */
    static void release() {
        if (block.isNull()) {
            return;
        }
        block.writeLong(RELEASED, System.nanoTime());
        if (broadcast) {
            write(STOPPED, 0);
            if (read(WAITING) != 0) {
                FrameThreads.singleton().wakeAll(block.add(STOPPED));
            }
        }
    }

    /** Should the thread that runs this pause leave the copying to the others? */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean ownerRests() {
        return rests == 2 || rests == 1 && roleTL.get() == 1;
    }

    static void log(Log log) {
        log.string(" | us: stop ").signed((reached - asked) / 1000).string(" back after the stop before: last ").signed(loggedReturn / 1000).string(" of ").signed(loggedReturned)
                        .string(" threads, frame threads ").signed(loggedEagerReturn / 1000);
    }

    /** What the threads are, by their names: at a pause, on the collecting thread. */
    static void classify() {
        for (IsolateThread thread = VMThreads.firstThread(); thread.isNonNull(); thread = VMThreads.nextThread(thread)) {
            Thread t = PlatformThreads.fromVMThread(thread);
            String name = t == null ? null : t.getName();
            roleTL.set(thread, name != null && (FrameBorn.same(name, "main") || FrameBorn.same(name, "MainThread")) ? 1 : 0);
            FrameBorn.classify(thread, name);
        }
    }

    /** On a stopped thread, in native state: returns with the gate held when the threads run again (false: no gate). */
    @Uninterruptible(reason = "Must not contain safepoint checks.")
    static boolean awaitRelease() {
        if (!broadcast) {
            return false;
        }
        int step = 0;
        while (true) {
            if (read(STOPPED) != 0) {
                if (spin && roleTL.get() == 1) {
                    PauseNode.pause();
                    continue;
                }
                add(WAITING, 1);
                FrameThreads.singleton().waitWhile(block.add(STOPPED), 1);
                add(WAITING, -1);
                continue;
            }
            if (block.logicCompareAndSwapLong(GATE, 0, 1, LocationIdentity.ANY_LOCATION)) {
                return true;
            }
            if (++step < 1000) {
                PauseNode.pause();
            } else {
                FrameThreads.singleton().nap();
            }
        }
    }

    @Uninterruptible(reason = "Must not contain safepoint checks.")
    static void leaveGate() {
        write(GATE, 0);
    }

    /** With the thread mutex held, just before the thread runs on. */
    @Uninterruptible(reason = "Must not contain safepoint checks.")
    static void noteReturn() {
        if (block.isNonNull()) {
            long d = System.nanoTime() - block.readLong(RELEASED);
            if (d > lastReturn && d < 1_000_000_000L) {
                lastReturn = d;
            }
            if (roleTL.get() == 1 && d > lastEagerReturn && d < 1_000_000_000L) {
                lastEagerReturn = d;
            }
            returned++;
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static long read(int offset) {
        return block.readWordVolatile(offset, LocationIdentity.ANY_LOCATION).rawValue();
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void write(int offset, long value) {
        block.writeWordVolatile(offset, Word.unsigned(value));
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void add(int offset, long delta) {
        long old;
        do {
            old = read(offset);
        } while (!block.logicCompareAndSwapLong(offset, old, old + delta, LocationIdentity.ANY_LOCATION));
    }
}

@TargetClass(value = VMThreads.class, onlyWith = UseSerialOrEpsilonGC.class)
final class Target_VMThreads_ForStops {
    @Alias //
    static VMMutex THREAD_MUTEX;
}

@TargetClass(className = "com.oracle.svm.core.thread.SafepointSlowpath", onlyWith = UseSerialOrEpsilonGC.class)
final class Target_SafepointSlowpath {
    /** The original with another way to wait and to line up, see FrameStops. */
    @Substitute
    @NeverInline("Must not be inlined in a caller that has an exception handler: We only support InvokeNode and not InvokeWithExceptionNode between a CFunctionPrologueNode and CFunctionEpilogueNode")
    @Uninterruptible(reason = "Must not contain safepoint checks.")
    private static void freezeAtSafepoint(int newStatus, boolean callerHasJavaFrameAnchor) {
        if (StatusSupport.isStatusJava()) {
            CFunctionPrologueNode.cFunctionPrologue(StatusSupport.STATUS_IN_NATIVE);
            notInlinedLockNoTransition();
            CFunctionEpilogueNode.cFunctionEpilogue(StatusSupport.STATUS_IN_NATIVE);
        } else {
            VMError.guarantee(callerHasJavaFrameAnchor);
            notInlinedLockNoTransition();
            boolean result = StatusSupport.compareAndSetNativeToNewStatus(newStatus);
            if (!result) {
                throw VMError.shouldNotReachHere("Transition to the new thread status failed.");
            }
        }
        FrameStops.noteReturn();
        boolean gate = FrameStopsGate.heldTL.get() != 0;
        FrameStopsGate.heldTL.set(0);
        Target_VMThreads_ForStops.THREAD_MUTEX.unlock();
        if (gate) {
            FrameStops.leaveGate();
        }
    }

    @Substitute
    @NeverInline("CFunctionPrologue and CFunctionEpilogue are placed around call to this function")
    @Uninterruptible(reason = "Must not contain safepoint checks.")
    private static void notInlinedLockNoTransition() {
        FrameStopsGate.heldTL.set(FrameStops.awaitRelease() ? 1 : 0);
        Target_VMThreads_ForStops.THREAD_MUTEX.lockNoTransition();
        if (ThreadSuspendSupport.isCurrentThreadSuspended() && FrameStopsGate.heldTL.get() != 0) {
            FrameStopsGate.heldTL.set(0); /* it waits in here for long */
            FrameStops.leaveGate();
        }
        ThreadSuspendSupport.blockCurrentThreadIfSuspended();
    }
}

@TargetClass(className = "com.oracle.svm.core.thread.Safepoint", onlyWith = UseSerialOrEpsilonGC.class)
final class Target_Safepoint {
    /** While the threads come to a stop. The original sleeps for whole milliseconds when one takes long. */
    @Substitute
    private static void yieldOrSleepOrPause(long nanosSinceStart) {
        if (nanosSinceStart < 20_000) {
            PauseNode.pause();
        } else if (nanosSinceStart < 1_000_000) {
            FrameThreads.singleton().yieldProcessor();
        } else {
            FrameThreads.singleton().nap();
        }
    }
}

final class FrameStopsGate {
    static final FastThreadLocalInt heldTL = FastThreadLocalFactory.createInt("FrameStops.gate");
}
