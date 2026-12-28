/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;

import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.word.Word;

/**
 * Huge pages for the heap. A page fault gets one only while the system has a free block of 2 MB, and after some hours
 * it has none. So the marker thread asks for each block of the heap that has 4 KB pages to be moved into a huge page,
 * a few after each pause; the program goes on meanwhile. Where the system knows no such request nothing happens.
 */
final class FrameHuge {
    private static final int SHIFT = 21;
    private static final long BLOCK = 1L << SHIFT;
    private static final byte DONE = 1;
    /** Refused (a part is not in use, or there was no free memory): tried again after so many rounds. */
    private static final byte WAIT = 12;

    private static Pointer table;
    private static long blocks;
    private static long base;
    /** Where the memory ends that has ever been in use, below and in the range for new objects. */
    private static long lowEnd;
    private static long highEnd;
    private static long next;
    private static int perPause;
    private static volatile int budget;

    private static long made;
    private static long refused;
    private static long time;
    private static long longest;

    private FrameHuge() {
    }

    static boolean ready() {
        perPause = FrameGCOptions.FrameHugeBlocks.getValue();
        return table.isNonNull();
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void initialize(Pointer heapBase, UnsignedWord addressSpace) {
        long size = (addressSpace.rawValue() >>> SHIFT) + 2;
        base = heapBase.rawValue() & -BLOCK;
        table = UntrackedNullableNativeMemory.calloc(Word.unsigned(size));
        if (table.isNonNull()) {
            blocks = size;
        }
    }

    /** Memory joins or leaves the heap: what was known about its blocks does not hold any more. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void changed(Pointer begin, UnsignedWord size, boolean used) {
        long top = begin.rawValue() + size.rawValue();
        if (used) {
            if (FrameBarrier.isInYoungRange(begin)) {
                if (top > highEnd) {
                    highEnd = top;
                }
            } else {
                if (top > lowEnd) {
                    lowEnd = top;
                }
            }
        }
        if (table.isNull()) {
            return;
        }
        long end = top - base;
        for (long i = (begin.rawValue() - base) >>> SHIFT; i << SHIFT < end && i < blocks; i++) {
            table.writeByte(Word.unsigned(i), (byte) 0, LocationIdentity.ANY_LOCATION);
        }
    }

    /** At the end of a pause: the marker thread may move some blocks before the next one. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void afterPause() {
        budget = perPause;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean hasWork() {
        return budget > 0 && table.isNonNull();
    }

    /** On the marker thread, when it has nothing else to do. One round over the heap at most. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    static void work() {
        long young = FrameBarrier.youngAddress == 0 ? blocks : (FrameBarrier.youngAddress - base) >>> SHIFT;
        long low = lowEnd == 0 ? 0 : (lowEnd - base + BLOCK - 1) >>> SHIFT;
        long high = highEnd == 0 ? 0 : (highEnd - base + BLOCK - 1) >>> SHIFT;
        long steps = low + (high > young ? high - young : 0) + 1;
        while (steps-- > 0 && budget > 0 && !FrameMark.isWanted()) {
            if (next == low) {
                next = young;
            }
            if (next >= high && next >= low) {
                next = 0;
            }
            long i = next++;
            if (i >= blocks) {
                continue;
            }
            byte state = table.readByte(Word.unsigned(i), LocationIdentity.ANY_LOCATION);
            if (state == DONE) {
                continue;
            }
            if (state > DONE) {
                table.writeByte(Word.unsigned(i), (byte) (state == DONE + 1 ? 0 : state - 1), LocationIdentity.ANY_LOCATION);
                continue;
            }
            /* First the note, then the request: a chunk that is given back meanwhile clears the note again. */
            table.writeByte(Word.unsigned(i), DONE, LocationIdentity.ANY_LOCATION);
            MembarNode.memoryBarrier(MembarNode.FenceKind.FULL);
            long from = System.nanoTime();
            boolean huge = FrameThreads.singleton().makeHuge(Word.pointer(base + (i << SHIFT)), Word.unsigned(BLOCK));
            long took = System.nanoTime() - from;
            time += took;
            if (took > longest) {
                longest = took;
            }
            if (huge) {
                made++;
                budget--;
            } else {
                refused++;
                table.writeByte(Word.unsigned(i), WAIT, LocationIdentity.ANY_LOCATION);
                if (took > 50_000) {
                    budget -= 4; /* the system looked for free memory in vain */
                }
            }
        }
        budget = 0;
    }

    static void log(Log log) {
        if (FrameGCOptions.FrameHugeBlocks.getValue() > 0) {
            log.string("  huge pages: made ").signed(made).string(" refused ").signed(refused).string(" us ").signed(time / 1000).string(" longest ").signed(longest / 1000).newline();
        }
    }
}
