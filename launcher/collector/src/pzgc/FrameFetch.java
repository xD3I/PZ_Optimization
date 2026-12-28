/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

/**
 * Loops over lists of objects ask the processor for the objects some places ahead ({@link pzgc.graal.FetchAheadPhase}).
 * The flag lies alone on its cache lines: with FrameFetchLoops=2 every such place reads it, for comparisons in one run.
 */
public final class FrameFetch {
    /** The element in the middle: 0 = fetch ahead, 1 = do not; the next one: the same for the objects behind the fields. */
    public static final byte[] OFF = new byte[256];
    public static final int PLACE = 128;

    private FrameFetch() {
    }

    static void read() {
        byte off = (byte) (FrameGCOptions.FrameFetchAhead.getValue() ? 0 : 1);
        if (OFF[PLACE] != off) {
            OFF[PLACE] = off;
        }
        off = (byte) (off == 0 && FrameGCOptions.FrameFetchBehind.getValue() ? 0 : 1);
        if (OFF[PLACE + 1] != off) {
            OFF[PLACE + 1] = off;
        }
    }
}
