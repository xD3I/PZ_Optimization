/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.c.CGlobalData;
import com.oracle.svm.core.c.CGlobalDataFactory;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;
import org.graalvm.nativeimage.c.function.CFunction;
import org.graalvm.word.Pointer;
import org.graalvm.word.PointerBase;
import org.graalvm.word.UnsignedWord;

import jdk.graal.compiler.word.Word;

/**
 * How the collector's threads run on each system. The workers finish a pause that the game waits for; the marker runs
 * beside the game and must not take a processor from it.
 */
public final class FrameThreadsImpl {
    private FrameThreadsImpl() {
    }

    /** A thread takes the name of the one that created it, the game's thread: tools and placement rules would mix them up. */
    private static final CGlobalData<CCharPointer> WORKER_NAME = CGlobalDataFactory.createCString("gc worker");
    private static final CGlobalData<CCharPointer> MARKER_NAME = CGlobalDataFactory.createCString("gc marker");

    @Platforms(Platform.HOSTED_ONLY.class)
    public static FrameThreads create() {
        if (Platform.includedIn(Platform.DARWIN.class)) {
            return new Darwin();
        } else if (Platform.includedIn(Platform.LINUX.class)) {
            return new Linux();
        } else if (Platform.includedIn(Platform.WINDOWS.class)) {
            return new Windows();
        }
        return new FrameThreads();
    }

    /** Without a class the system may put the threads on the efficiency cores, and a pause waits for the slowest. */
    static final class Darwin extends FrameThreads {
        private static final int USER_INTERACTIVE = 0x21;
        private static final int UTILITY = 0x11;

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void prepareWorker(int number) {
            setQosClass(USER_INTERACTIVE, 0);
            setName(WORKER_NAME.get());
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void prepareMarker() {
            setQosClass(UTILITY, 0);
            setName(MARKER_NAME.get());
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void yieldProcessor() {
            schedYield();
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void nap() {
            usleep(20);
        }

        /* What libc++ uses for std::atomic::wait: 1 = compare and wait, 0x100 = wake all, 0x1000000 = no errno. */
        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void waitWhile(Pointer word, int value) {
            ulockWait(1 | 0x1000000, word, value, 0);
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void wakeAll(Pointer word) {
            ulockWake(1 | 0x100 | 0x1000000, word, 0);
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public boolean canWait() {
            return true;
        }

        @CFunction(value = "__ulock_wait", transition = CFunction.Transition.NO_TRANSITION)
        private static native int ulockWait(int operation, Pointer word, long value, int microseconds);

        @CFunction(value = "__ulock_wake", transition = CFunction.Transition.NO_TRANSITION)
        private static native int ulockWake(int operation, Pointer word, long value);

        @CFunction(value = "sched_yield", transition = CFunction.Transition.NO_TRANSITION)
        private static native int schedYield();

        @CFunction(value = "usleep", transition = CFunction.Transition.NO_TRANSITION)
        private static native int usleep(int microseconds);

        @CFunction(value = "pthread_setname_np", transition = CFunction.Transition.NO_TRANSITION)
        private static native int setName(CCharPointer name);

        @CFunction(value = "pthread_set_qos_class_self_np", transition = CFunction.Transition.NO_TRANSITION)
        private static native int setQosClass(int qosClass, int relativePriority);
    }

    static final class Linux extends FrameThreads {
        private static final int SET_NAME = 15;
        private static final int TIMER_SLACK = 29;
        private static final int GETTID = Platform.includedIn(Platform.AMD64.class) ? 186 : 178;

        @Override
        public int threadId() {
            return (int) syscall(GETTID);
        }

        @Override
        public int getAffinity(int thread, long bytes, PointerBase mask) {
            return schedGetaffinity(thread, bytes, mask);
        }

        @Override
        public int setAffinity(int thread, long bytes, PointerBase mask) {
            return schedSetaffinity(thread, bytes, mask);
        }

        @CFunction(value = "syscall", transition = CFunction.Transition.NO_TRANSITION)
        private static native long syscall(long number);

        @CFunction(value = "sched_getaffinity", transition = CFunction.Transition.NO_TRANSITION)
        private static native int schedGetaffinity(int thread, long bytes, PointerBase mask);

        @CFunction(value = "sched_setaffinity", transition = CFunction.Transition.NO_TRANSITION)
        private static native int schedSetaffinity(int thread, long bytes, PointerBase mask);

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void prepareWorker(int number) {
            prctl(SET_NAME, WORKER_NAME.get(), 0, 0, 0);
            if (FrameWorkerPlaces.shortSleeps()) {
                prctl(TIMER_SLACK, Word.pointer(1), 0, 0, 0);
            }
            long mask = FrameWorkerPlaces.mask(number);
            if (mask != 0) {
                Pointer set = org.graalvm.nativeimage.StackValue.get(8);
                set.writeLong(0, mask);
                setAffinity(0, Word.unsigned(8), set);
            }
        }

        @CFunction(value = "sched_setaffinity", transition = CFunction.Transition.NO_TRANSITION)
        private static native int setAffinity(int thread, UnsignedWord size, PointerBase set);

        @CFunction(value = "prctl", transition = CFunction.Transition.NO_TRANSITION)
        private static native int prctl(int option, CCharPointer name, long a, long b, long c);

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void prepareMarker() {
            nice(10); /* of this thread only */
            prctl(SET_NAME, MARKER_NAME.get(), 0, 0, 0);
        }

        /** Since Linux 6.1, whatever the setting for page faults is; older ones refuse it. */
        private static final int MADV_COLLAPSE = 25;

        @Override
        @Uninterruptible(reason = "Not attached to the isolate.")
        public boolean makeHuge(Pointer block, UnsignedWord size) {
            return madvise(block, size, MADV_COLLAPSE) == 0;
        }

        @CFunction(value = "madvise", transition = CFunction.Transition.NO_TRANSITION)
        private static native int madvise(PointerBase start, UnsignedWord size, int advice);

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void prepareMarkerClass(int kind) {
            if (kind != 0) {
                Pointer parameter = org.graalvm.nativeimage.StackValue.get(8);
                parameter.writeLong(0, 0);
                setScheduler(0, kind == 1 ? 3 : 5, parameter); /* SCHED_BATCH, SCHED_IDLE */
            }
        }

        @CFunction(value = "sched_setscheduler", transition = CFunction.Transition.NO_TRANSITION)
        private static native int setScheduler(int thread, int policy, PointerBase parameter);

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void yieldProcessor() {
            schedYield();
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void nap() {
            usleep(20);
        }

        /* futex(2): 0 = wait, 1 = wake, 128 = private to the process. */
        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void waitWhile(Pointer word, int value) {
            syscall(FUTEX, word, 128, value, Word.nullPointer());
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void wakeAll(Pointer word) {
            syscall(FUTEX, word, 129, Integer.MAX_VALUE, Word.nullPointer());
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public boolean canWait() {
            return true;
        }

        private static final long FUTEX = Platform.includedIn(Platform.AARCH64.class) ? 98 : 202;

        @CFunction(value = "syscall", transition = CFunction.Transition.NO_TRANSITION)
        private static native long syscall(long number, Pointer word, long operation, long value, PointerBase timeout);

        @CFunction(value = "sched_yield", transition = CFunction.Transition.NO_TRANSITION)
        private static native int schedYield();

        @CFunction(value = "usleep", transition = CFunction.Transition.NO_TRANSITION)
        private static native int usleep(int microseconds);

        @CFunction(value = "nice", transition = CFunction.Transition.NO_TRANSITION)
        private static native int nice(int increment);
    }

    static final class Windows extends FrameThreads {
        private static final int BELOW_NORMAL = -1;

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void prepareMarker() {
            setThreadPriority(getCurrentThread(), BELOW_NORMAL);
        }

        @Override
        @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
        public void yieldProcessor() {
            switchToThread();
        }

        @CFunction(value = "SwitchToThread", transition = CFunction.Transition.NO_TRANSITION)
        private static native int switchToThread();

        @CFunction(value = "GetCurrentThread", transition = CFunction.Transition.NO_TRANSITION)
        private static native PointerBase getCurrentThread();

        @CFunction(value = "SetThreadPriority", transition = CFunction.Transition.NO_TRANSITION)
        private static native int setThreadPriority(PointerBase thread, int priority);
    }
}
