/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import java.nio.file.Files;
import java.nio.file.Path;

import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.jdk.RuntimeSupport;

/** Linux: which processors belong to one core, read once before main(), for {@link FrameGCOptions#FrameWorkerCores}. */
public final class FrameWorkerPlaces implements RuntimeSupport.Hook {
    private static final long[] MASKS = new long[64];
    private static int cores;
    private static boolean slack;

    @Platforms(Platform.HOSTED_ONLY.class)
    public FrameWorkerPlaces() {
    }

    /** The processors of the core for this worker, 0: no matter. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static long mask(int worker) {
        return cores == 0 ? 0 : MASKS[worker % cores];
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static boolean shortSleeps() {
        return slack;
    }

    @Override
    public void execute(boolean isFirstIsolate) {
        if (!isFirstIsolate || !Platform.includedIn(Platform.LINUX.class)) {
            return;
        }
        slack = FrameGCOptions.FrameTimerSlack.getValue();
        if (!FrameGCOptions.FrameWorkerCores.getValue()) {
            return;
        }
        try {
            long allowed = 0;
            for (String line : Files.readString(Path.of("/proc/self/status")).split("\n")) {
                if (line.startsWith("Cpus_allowed_list:")) {
                    allowed = parse(line.substring(line.indexOf(':') + 1));
                }
            }
            long seen = 0;
            int n = 0;
            for (int cpu = 0; cpu < 64 && allowed != 0; cpu++) {
                if ((allowed >>> cpu & 1) == 0 || (seen >>> cpu & 1) != 0) {
                    continue;
                }
                long core = parse(Files.readString(Path.of("/sys/devices/system/cpu/cpu" + cpu + "/topology/thread_siblings_list"))) & allowed;
                MASKS[n++] = core;
                seen |= core | 1L << cpu;
            }
            cores = n;
        } catch (Exception e) {
            cores = 0; /* the system decides */
        }
    }

    /** "0-3,8" as bits; 0 when there is a processor that has no bit. */
    private static long parse(String list) {
        long mask = 0;
        for (String part : list.trim().split(",")) {
            int dash = part.indexOf('-');
            int from = Integer.parseInt(dash < 0 ? part : part.substring(0, dash));
            int to = dash < 0 ? from : Integer.parseInt(part.substring(dash + 1));
            if (to > 63) {
                return 0;
            }
            for (int i = from; i <= to; i++) {
                mask |= 1L << i;
            }
        }
        return mask;
    }
}
