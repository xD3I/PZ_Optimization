/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.jdk.RuntimeSupport;

/**
 * For measurements: the options of {@link FrameTuning} change from pause to pause, so that a single run compares them on the
 * same heap, the same work and the same machine. -XX:FramePauseArms=FrameCopyAhead=0/FrameClaimBatch=8,FrameQueue=32: arm 0 is
 * the command line, 1 and 2 are the sets. The line of a pause ends in its arm. In random order, each arm once in a round.
 */
public final class FrameArms implements RuntimeSupport.Hook {
    private static long[][] arms;
    private static int[] order;
    private static int next;
    private static long seed = 88172645463325252L;
    private static int arm;
    private static int last;

    @Platforms(Platform.HOSTED_ONLY.class)
    public FrameArms() {
    }

    static boolean isOn() {
        return arms != null;
    }

    /** The arm of the pause that has just ended. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    static int last() {
        return last;
    }

    @Override
    public void execute(boolean isFirstIsolate) {
        String text = FrameGCOptions.FramePauseArms.getValue();
        if (!isFirstIsolate || text == null || text.isEmpty()) {
            return;
        }
        String[] sets = text.split("/");
        long[][] all = new long[sets.length + 1][];
        FrameTuning.read();
        all[0] = FrameTuning.save();
        int[] numbers = new int[all.length];
        for (int i = 0; i < sets.length; i++) {
            Object[] before = FrameAb.change(sets[i]);
            FrameTuning.read();
            all[i + 1] = FrameTuning.save();
            FrameAb.restore(sets[i], before);
            numbers[i + 1] = i + 1;
        }
        int reserve = 0;
        for (long[] a : all) {
            reserve = Math.max(reserve, (int) a[FrameTuning.RESERVE]);
        }
        FrameTuning.load(all[0]);
        FrameTuning.reserveWanted = reserve;
        order = numbers;
        next = order.length;
        arms = all;
    }

    /** At the end of a pause, for the next one: its workers may be woken before it begins. */
    static void change() {
        if (arms == null) {
            return;
        }
        last = arm;
        if (next == order.length) {
            for (int i = order.length - 1; i > 0; i--) {
                seed ^= seed << 13;
                seed ^= seed >>> 7;
                seed ^= seed << 17;
                int j = (int) ((seed >>> 33) % (i + 1));
                int t = order[i];
                order[i] = order[j];
                order[j] = t;
            }
            next = 0;
        }
        arm = order[next++];
        FrameTuning.load(arms[arm]);
    }
}
