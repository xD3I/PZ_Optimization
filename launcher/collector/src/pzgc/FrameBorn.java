/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.UnmanagedMemoryUtil;
import com.oracle.svm.core.jdk.UninterruptibleUtils;
import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.threadlocal.FastThreadLocalFactory;
import com.oracle.svm.core.threadlocal.FastThreadLocalInt;

import jdk.graal.compiler.word.Word;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.remset.AlignedChunkRememberedSet;

/**
 * Threads that load parts of the world make objects that live as long as that part. Their chunks come from the address range
 * of the old generation; the next pause makes them old as they are: every object is looked at once and none is copied. The
 * objects stay together in the order in which they were made.
 * And a census: which threads make the objects that survive.
 */
final class FrameBorn {
    private static final FastThreadLocalInt loaderTL = FastThreadLocalFactory.createInt("FrameBorn.loader");
    private static final FastThreadLocalInt groupTL = FastThreadLocalFactory.createInt("FrameBorn.group");
    private static final int GROUPS = 126;

    static boolean census;
    private static Pointer survived; /* bytes by group */
    private static final String[] NAMES = new String[GROUPS];
    private static int groups = 1;

    private FrameBorn() {
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isLoader() {
        return loaderTL.get() != 0;
    }

    /** In a pause: what kind of thread is this? */
    static void classify(IsolateThread thread, String name) {
        loaderTL.set(thread, name != null && FrameMark.hasRegions() && FrameBarrier.endOfOld() != 0 && matches(name, FrameGCOptions.FrameBornOld.getValue()) ? 1 : 0);
        if (FrameGCOptions.FrameThreadCensus.getValue()) {
            if (survived.isNull()) {
                survived = UntrackedNullableNativeMemory.calloc(Word.unsigned(GROUPS * 8));
            }
            census = survived.isNonNull();
            int g = 0;
            if (name != null) {
                for (g = 1; g < groups; g++) {
                    if (sameGroup(NAMES[g], name)) {
                        break;
                    }
                }
                if (g == groups) {
                    if (groups < GROUPS) {
                        NAMES[g] = name;
                        groups++;
                    } else {
                        g = 0;
                    }
                }
            }
            groupTL.set(thread, g);
        }
    }

    /** The original's checks can allocate an exception. */
    static char charAt(String s, int i) {
        return UninterruptibleUtils.String.charAt(s, i);
    }

    static boolean same(String a, String b) {
        int n = a.length();
        if (n != b.length()) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            if (charAt(a, i) != charAt(b, i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(String name, String list) {
        int from = 0;
        while (from < list.length()) {
            int to = from;
            while (to < list.length() && charAt(list, to) != ',') {
                to++;
            }
            if (to > from && name.length() >= to - from) {
                int i = 0;
                while (i < to - from && charAt(name, i) == charAt(list, from + i)) {
                    i++;
                }
                if (i == to - from) {
                    return true;
                }
            }
            from = to + 1;
        }
        return false;
    }

    /** The same up to the first digit. */
    private static boolean sameGroup(String a, String b) {
        for (int i = 0;; i++) {
            boolean endA = i == a.length() || charAt(a, i) >= '0' && charAt(a, i) <= '9';
            boolean endB = i == b.length() || charAt(b, i) >= '0' && charAt(b, i) <= '9';
            if (endA || endB) {
                return endA && endB;
            }
            if (charAt(a, i) != charAt(b, i)) {
                return false;
            }
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void noteTlab(Pointer start, UnsignedWord size) {
        if (census) {
            AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(start);
            Pointer from = AlignedChunkRememberedSet.cardAddress(chunk, start);
            Pointer to = AlignedChunkRememberedSet.cardAddress(chunk, start.add(size).subtract(1));
            UnmanagedMemoryUtil.fill(from, to.subtract(from).add(1), (byte) groupTL.get());
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void noteSurvivor(AlignedHeader chunk, Pointer p, long size) {
        int g = AlignedChunkRememberedSet.cardAddress(chunk, p).readByte(0) & 0xff;
        if (g < GROUPS) {
            Pointer slot = survived.add(g * 8);
            long old;
            do {
                old = slot.readLong(0, LocationIdentity.ANY_LOCATION);
            } while (!slot.logicCompareAndSwapLong(0, old, old + size, LocationIdentity.ANY_LOCATION));
        }
    }

    static void log(Log log) {
        if (!census) {
            return;
        }
        log.string(" | survivors KB");
        for (int g = 0; g < groups; g++) {
            long n = survived.readLong(g * 8);
            survived.writeLong(g * 8, 0);
            if (n >= 100 << 10) {
                log.string(" ").string(NAMES[g] == null ? "other" : NAMES[g]).string("=").signed(n >> 10);
            }
        }
    }
}
