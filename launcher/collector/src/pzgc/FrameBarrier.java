/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.heap.ReferenceAccess;
import com.oracle.svm.core.snippets.KnownIntrinsics;

import jdk.graal.compiler.core.common.calc.UnsignedMath;
import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.word.Word;

/**
 * What the write barrier has to know. New objects live in the upper part of the heap's address range, so one comparison
 * tells whether a stored reference leads to a new object. Only then the card of the changed object must be looked at in
 * the next pause. Cards are also marked for every other reference
 * <ul>
 * <li>while the old generation is being marked: the marker must learn of all changes (limit 0),</li>
 * <li>in objects of the image heap: the start of a marking looks for all references from there to the heap.</li>
 * </ul>
 */
public final class FrameBarrier {
    /** Stored references (compressed, unsigned) below this one need no card. 0: all references need one. */
    static int limit;
    /** The first compressed reference of the range for new objects, 0 without such a range. */
    static int youngStart;
    /** Objects from here on are not in the image heap. */
    static long heapStart;
    /** The address where the range for new objects starts, 0 without such a range. */
    static long youngAddress;
    private static boolean gaveUp;

    private FrameBarrier() {
    }

    /** Does a stored reference lead to no new object (and does no marking want to know of it)? */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public static boolean isHarmless(int reference) {
        return UnsignedMath.belowThan(reference, limit);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public static boolean isBehindImageHeap(Pointer holder) {
        return holder.aboveOrEqual(Word.pointer(heapStart));
    }

    /** The address range is known: from {@code young} on there are only new objects (and old ones that could not be moved). */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void initialize(Pointer collectedHeapBegin, Pointer young) {
        heapStart = collectedHeapBegin.rawValue();
        youngAddress = young.rawValue();
    }

    /** The options are known. Until then all references need a card. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void start() {
        if (!gaveUp && youngAddress != 0 && ReferenceAccess.singleton().haveCompressedReferences()) {
            UnsignedWord offset = Word.<Pointer> pointer(youngAddress).subtract((UnsignedWord) KnownIntrinsics.heapBase());
            youngStart = (int) offset.unsignedShiftRight(ReferenceAccess.singleton().getCompressionShift()).rawValue();
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isInYoungRange(Pointer p) {
        return youngAddress != 0 && p.aboveOrEqual(Word.pointer(youngAddress));
    }

    /** Below this address there are no new objects (0: not known). */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static long endOfOld() {
        return gaveUp ? 0 : youngAddress;
    }

    /** A new object had to be placed outside the range (more than half of the address space is in use): no filter any more. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void giveUp() {
        gaveUp = true;
        youngStart = 0;
        limit = 0;
        MembarNode.memoryBarrier(MembarNode.FenceKind.FULL);
    }

    /** At the end of each pause. */
    static void afterPause() {
        limit = FrameMark.isMarking() || !FrameGCOptions.FrameBarrierFilter.getValue() ? 0 : youngStart;
    }
}
