/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import com.oracle.svm.core.hub.DynamicHub;
import com.oracle.svm.core.snippets.SubstrateForeignCallTarget;

import jdk.internal.misc.Unsafe;

/**
 * "Has this class been initialized?" is asked in front of most uses of static fields and methods of the program. The
 * original reads a flag in an object of its own for each class. Here all flags lie side by side in one table: a method
 * needs one address for all of them, and the flags that are asked for all the time share a few cache lines.
 */
public final class FrameClassChecks {
    public static final int SIZE = 32768;
    /** 1: go to the slow path, that is until the class has been initialized completely. */
    public static final byte[] FLAGS = all();

    private FrameClassChecks() {
    }

    private static byte[] all() {
        byte[] flags = new byte[SIZE];
        java.util.Arrays.fill(flags, (byte) 1);
        return flags;
    }

    /** Initializes the class as always, or waits for the thread that does; then the table says so. */
    @SubstrateForeignCallTarget(stubCallingConvention = true)
    public static void slowPath(DynamicHub hub, int index) {
        hub.ensureInitialized();
        if (!hub.getClassInitializationInfo().requiresSlowPath()) { /* a class may use itself during its initialization */
            Unsafe.getUnsafe().storeFence(); /* what the initialization wrote is visible before the flag */
            FLAGS[index] = 0;
        }
    }
}
