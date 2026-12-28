/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.StackValue;
import org.graalvm.nativeimage.c.function.CFunction;
import org.graalvm.word.Pointer;
import org.graalvm.word.PointerBase;

import com.oracle.svm.core.log.Log;

/**
 * -XX:FrameLongPictures=ms: one line for every picture that took longer, once for the game thread and once for the
 * drawing thread: how much of it the thread was on a processor and in the kernel, page faults, how often it waited and
 * how often it was put aside, the collector's pauses, the heap's growth. Says at once whether a long picture was work,
 * a wait in the graphics driver, memory or the collector, on machines without a tracer (macOS, Windows).
 */
final class FrameLong {
    private static final int GAME = 0;
    private static final int DRAWING = 1;
    private static final int VALUES = 8;
    private static final long[] BEFORE = new long[2 * VALUES];
    private static final long[] NOW = new long[2 * VALUES];

    private FrameLong() {
    }

    static void game(int limit) {
        picture(GAME, limit);
    }

    static void drawing() {
        int limit = FrameGCOptions.FrameLongPictures.getValue();
        if (limit != 0) {
            picture(DRAWING, limit);
        }
    }

    private static void picture(int who, int limit) {
        int at = who * VALUES;
        read(at);
        long length = NOW[at] - BEFORE[at];
        if (BEFORE[at] != 0 && length >= limit * 1_000_000L) {
            synchronized (BEFORE) { /* both threads often end a long picture in the same moment */
                Log log = Log.log();
                log.string("LONG ").signed(System.currentTimeMillis()).string(who == GAME ? " game " : " drawing ");
                tenths(log, length);
                log.string(" ms");
                if (!Platform.includedIn(Platform.WINDOWS.class)) {
                    tenths(log.string(", on a processor "), delta(at + 1));
                    tenths(log.string(" (kernel "), delta(at + 2));
                    log.string("), faults ").signed(delta(at + 3)).string(", waits ").signed(delta(at + 4)).string(", put aside ").signed(delta(at + 5));
                }
                tenths(log.string(", pauses "), delta(at + 6));
                log.string(", heap by ").signed(delta(at + 7) >> 20).string(" MB").newline();
            }
            read(at); /* the line itself belongs to no picture */
        }
        System.arraycopy(NOW, at, BEFORE, at, VALUES);
    }

    private static long delta(int i) {
        return NOW[i] - BEFORE[i];
    }

    private static void tenths(Log log, long nanos) {
        long t = (nanos + 50_000) / 100_000;
        log.signed(t / 10).string(".").signed(t % 10);
    }

    private static void read(int at) {
        NOW[at] = System.nanoTime();
        if (!Platform.includedIn(Platform.WINDOWS.class)) {
            usage(at);
        }
        GCAccounting a = GCImpl.getAccounting();
        NOW[at + 6] = a.getIncrementalCollectionTotalNanos() + a.getCompleteCollectionTotalNanos();
        NOW[at + 7] = HeapImpl.getAccounting().getCommittedBytes().rawValue();
    }

    /** struct rusage has the same places on Linux and macOS (64 bits). macOS counts for the whole program, there is no RUSAGE_THREAD. */
    private static void usage(int at) {
        Pointer r = StackValue.get(256);
        if (getrusage(Platform.includedIn(Platform.LINUX.class) ? 1 : 0, r) != 0) {
            return;
        }
        long user = r.readLong(0) * 1_000_000_000L + r.readInt(8) * 1000L;
        long kernel = r.readLong(16) * 1_000_000_000L + r.readInt(24) * 1000L;
        NOW[at + 1] = user + kernel;
        NOW[at + 2] = kernel;
        NOW[at + 3] = r.readLong(64);
        NOW[at + 4] = r.readLong(128);
        NOW[at + 5] = r.readLong(136);
        if (Platform.includedIn(Platform.DARWIN.class)) {
            NOW[at + 1] = clock_gettime_nsec_np(16); /* CLOCK_THREAD_CPUTIME_ID: this one is the thread's */
        }
    }

    @CFunction(value = "getrusage", transition = CFunction.Transition.NO_TRANSITION)
    private static native int getrusage(int who, PointerBase usage);

    @CFunction(value = "clock_gettime_nsec_np", transition = CFunction.Transition.NO_TRANSITION)
    private static native long clock_gettime_nsec_np(int clock);
}
