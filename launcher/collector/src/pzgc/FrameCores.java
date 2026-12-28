/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import com.oracle.svm.core.log.Log;

import jdk.graal.compiler.word.Word;
import org.graalvm.nativeimage.StackValue;
import org.graalvm.word.Pointer;

/**
 * Linux: the game thread (and the drawing thread) get a processor core for themselves, all other threads of the program
 * stay away from both of its hyperthreads. Only on machines with cores to spare. Masks of threads that somebody else has
 * placed are overwritten, and all of them come back when the option goes off.
 */
final class FrameCores {
    private static final int WORDS = 16; /* 1024 processors */
    private static final int LEAST_CORES = 6;

    static volatile int drawing;
    private static int knownDrawing;
    private static int game;
    private static int mode;
    private static long nextLook;
    private static long[] base;
    private static long[] gameMask;
    private static long[] drawMask;
    private static boolean impossible;
    private static final java.util.HashSet<String> PLACED = new java.util.HashSet<>();

    private FrameCores() {
    }

    /** On the drawing thread. */
    static void drawingThread() {
        FrameLong.drawing();
        if (drawing == 0) {
            drawing = FrameThreads.singleton().threadId();
        }
    }

    /** On the game thread at the end of a picture. */
    static void frameEnd(long now, int wanted) {
        if (wanted == mode && (mode == 0 || now < nextLook) || impossible) {
            return;
        }
        FrameThreads os = FrameThreads.singleton();
        if (base == null) {
            game = os.threadId();
            impossible = game == 0 || !read(os);
            if (impossible) {
                Log.log().string("FrameCores: not on this machine").newline();
                return;
            }
        }
        if (wanted != mode || knownDrawing != drawing) {
            PLACED.clear(); /* a drawing thread that shows up later was among the others until now */
        }
        mode = wanted;
        knownDrawing = drawing;
        nextLook = now + 250_000_000L;
        long[] others = base.clone();
        for (int i = 0; i < WORDS && mode != 0; i++) {
            others[i] &= ~gameMask[i] & (mode == 2 && drawing != 0 ? ~drawMask[i] : -1L);
        }
        String[] tasks = new File("/proc/self/task").list();
        if (tasks == null) {
            return;
        }
        for (String t : tasks) {
            if (PLACED.add(t)) {
                int id = Integer.parseInt(t);
                long[] mask = mode == 0 ? base : id == game ? gameMask : mode == 2 && id == drawing ? drawMask : others;
                set(os, id, mask);
                if (mode != 0 && (id == game || id == drawing)) {
                    Log.log().string("FrameCores: ").string(id == game ? "game" : "drawing").string(" thread ").signed(id).string(has(os, id, mask) ? " placed" : " NOT placed").newline();
                }
            }
        }
    }

    /** What the system says, not what was asked for. */
    private static boolean has(FrameThreads os, int thread, long[] mask) {
        Pointer p = StackValue.get(WORDS * 8);
        for (int i = 0; i < WORDS; i++) {
            p.writeLong(i * 8, 0);
        }
        if (os.getAffinity(thread, WORDS * 8, p) < 0) {
            return false;
        }
        for (int i = 0; i < WORDS; i++) {
            if (p.readLong(i * 8) != mask[i]) {
                return false;
            }
        }
        return true;
    }

    private static void set(FrameThreads os, int thread, long[] mask) {
        Pointer p = StackValue.get(WORDS * 8);
        for (int i = 0; i < WORDS; i++) {
            p.writeLong(i * 8, mask[i]);
        }
        os.setAffinity(thread, WORDS * 8, p);
    }

    private static boolean read(FrameThreads os) {
        Pointer p = StackValue.get(WORDS * 8);
        for (int i = 0; i < WORDS; i++) {
            p.writeLong(Word.unsigned(i * 8), 0);
        }
        if (os.getAffinity(0, WORDS * 8, p) < 0) {
            return false;
        }
        long[] all = new long[WORDS];
        for (int i = 0; i < WORDS; i++) {
            all[i] = p.readLong(Word.unsigned(i * 8));
        }
        /* The fastest cores that are not the first: the system's own work and interrupts like processor 0. */
        int cores = 0;
        long[][] found = new long[2][];
        long[] seen = new long[WORDS];
        long[] speed = {-1, -1};
        try {
            for (int cpu = 0; cpu < WORDS * 64; cpu++) {
                if ((all[cpu >> 6] >>> cpu & 1) == 0 || (seen[cpu >> 6] >>> cpu & 1) != 0) {
                    continue;
                }
                long[] siblings = new long[WORDS];
                String dir = "/sys/devices/system/cpu/cpu" + cpu;
                for (String part : Files.readString(Path.of(dir + "/topology/thread_siblings_list")).trim().split(",")) {
                    int dash = part.indexOf('-');
                    int from = Integer.parseInt(dash < 0 ? part : part.substring(0, dash));
                    int to = dash < 0 ? from : Integer.parseInt(part.substring(dash + 1));
                    for (int c = from; c <= to; c++) {
                        siblings[c >> 6] |= 1L << c;
                    }
                }
                for (int i = 0; i < WORDS; i++) {
                    seen[i] |= siblings[i];
                    siblings[i] &= all[i];
                }
                cores++;
                long mhz = 0;
                try {
                    mhz = Long.parseLong(Files.readString(Path.of(dir + "/cpufreq/cpuinfo_max_freq")).trim());
                } catch (Exception e) {
                    /* all the same then */
                }
                if (cores == 1) {
                    mhz--; /* the first core only when it is faster than the others */
                }
                if (mhz > speed[0]) {
                    speed[1] = speed[0];
                    found[1] = found[0];
                    speed[0] = mhz;
                    found[0] = siblings;
                } else if (mhz > speed[1]) {
                    speed[1] = mhz;
                    found[1] = siblings;
                }
            }
        } catch (Exception e) {
            return false;
        }
        if (cores < LEAST_CORES || found[1] == null) {
            return false;
        }
        gameMask = found[0];
        drawMask = found[1];
        base = all;
        return true;
    }
}
