/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.nativeimage.c.function.CFunction;
import org.graalvm.word.Pointer;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.config.ConfigurationValues;
import com.oracle.svm.core.graal.meta.DynamicHubOffsets;
import com.oracle.svm.core.hub.DynamicHub;
import com.oracle.svm.core.hub.DynamicHubSupport;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.snippets.KnownIntrinsics;

import jdk.graal.compiler.word.Word;
import pzgc.remset.AlignedChunkRememberedSet;
import pzgc.remset.CardTable;

/**
 * The inner loop of a plain pause in C (native/fgpause.c), an experiment: a build option (-J-Dpzgc.c=true and -H:CLibraryPath=...)
 * and in such an image a run-time option (FrameInC). The numbers are the places in its struct ctx.
 */
final class FrameC {
    static final boolean BUILT = Boolean.getBoolean("pzgc.c");

    static final int HEAP = 0;
    static final int YOUNG = 8;
    static final int FORWARD = 16;
    static final int HOLE_TOP = 24;
    static final int HOLE_END = 32;
    static final int TOP = 40;
    static final int END = 48;
    static final int HOLES = 56;
    static final int STACK = 64;
    static final int STACK_SIZE = 72;
    static final int STACK_CAPACITY = 80;
    static final int SLOW = 88;
    static final int SLOW_COUNT = 96;
    static final int COPIED = 104;
    static final int IDLE = 112;
    static final int SHARE_ABOVE = 120;
    static final int REST = 128;
    static final int REST_END = 136;
    static final int MAPS = 144;
    static final int OFFSET_LAYOUT = 152;
    static final int OFFSET_TYPE = 160;
    static final int OFFSET_MAP = 168;
    static final int OFFSET_HASH = 176;
    static final int CHUNK = 184;
    static final int LIMIT = 192;
    static final int KEPT = 200;
    static final int RUNS = 208;
    static final int RUN = 216;
    static final int WALKED = 240;
    static final int RING = 256;
    static final int AHEAD = 264;
    static final int FLAGS = 272;
    static final int RING_AT = 288;
    static final int SIZE = 296;

    static final int DONE = 0;
    static final int SHARE = 2;
    static final int GROW = 3;

    private static long layout;
    private static long type;
    private static long map;
    private static long hash;
    private static boolean told;
    private static int usable; /* 0: not known yet, 1: yes, 2: no */

    private FrameC() {
    }

    @CFunction(value = "fg_run", transition = CFunction.Transition.NO_TRANSITION)
    static native int run(Pointer ctx);

    @CFunction(value = "fg_cards", transition = CFunction.Transition.NO_TRANSITION)
    static native int cards(Pointer ctx);

    @CFunction(value = "fg_constant", transition = CFunction.Transition.NO_TRANSITION)
    private static native long constant(long i);

    /** Is the layout the C code was compiled for the one of this image? On the collecting thread. */
    static boolean isUsable() {
        if (!BUILT) {
            return false;
        }
        if (usable == 0) {
            DynamicHubOffsets at = DynamicHubOffsets.singleton();
            layout = at.getLayoutEncodingOffset();
            type = at.getHubTypeOffset();
            map = at.getReferenceMapIndexOffset();
            hash = at.getIdentityHashOffsetOffset();
            usable = constant(0) == CardTable.BYTES_COVERED_BY_ENTRY && constant(1) == HeapParameters.getAlignedHeapChunkSize().rawValue() && constant(2) == AlignedChunkRememberedSet.cardTableOffset() &&
                            constant(3) == AlignedChunkRememberedSet.firstObjectTableOffset() && constant(4) == AlignedHeapChunk.getObjectsStartOffset().rawValue() &&
                            constant(6) == FrameMark.MIN_HOLE && (constant(8) == -1 || constant(8) == layout && constant(9) == type && constant(10) == map) && FrameTuning.canBePlain() && ConfigurationValues.getObjectLayout().getArrayLengthOffset() == 4 &&
                            ConfigurationValues.getObjectLayout().getAlignment() == 8 && ConfigurationValues.getObjectLayout().isIdentityHashFieldOptional() ? 1 : 2;
        }
        if (usable == 2 && !told) {
            told = true;
            com.oracle.svm.core.log.Log.log().string("FrameInC: made for another layout, not used: ").signed(layout).string(" ").signed(type).string(" ").signed(map).string(" ").signed(constant(8)).string(" ")
                            .signed(constant(9)).string(" ").signed(constant(10)).string(" objects ").signed(AlignedHeapChunk.getObjectsStartOffset()).string(" ").signed(constant(4)).newline();
        }
        return usable == 1;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static Pointer newContext() {
        Pointer c = UntrackedNullableNativeMemory.calloc(Word.unsigned(SIZE + 128));
        if (c.isNull()) {
            return c;
        }
        c = c.add(63).and(~63);
        Pointer slow = UntrackedNullableNativeMemory.malloc(Word.unsigned(65536 * 8));
        Pointer runs = UntrackedNullableNativeMemory.malloc(Word.unsigned(4200 * 16));
        Pointer ring = UntrackedNullableNativeMemory.calloc(Word.unsigned(64 * 8));
        if (slow.isNull() || runs.isNull() || ring.isNull()) {
            return Word.nullPointer();
        }
        DynamicHub hub = DynamicHub.fromClass(Object.class);
        c.writeWord(HEAP, KnownIntrinsics.heapBase());
        c.writeWord(SLOW, slow);
        c.writeWord(RUNS, runs);
        c.writeWord(RING_AT, ring);
        c.writeWord(MAPS, ((Pointer) DynamicHubSupport.getInstanceReferenceMap(hub)).subtract(Word.signed(hub.getReferenceMapIndex())));
        c.writeLong(FORWARD, ObjectHeaderImpl.getObjectHeaderImpl().getForwardHeader(hub).rawValue() & 0xffffffffL);
        c.writeWord(IDLE, FrameWorkers.idleCount());
        return c;
    }

    /** Before each pause that uses it. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void begin(Pointer c, int young) {
        c.writeLong(YOUNG, young & 0xffffffffL);
        c.writeLong(SHARE_ABOVE, FrameTuning.shareAbove);
        c.writeLong(RING, FrameTuning.queueMask > 63 ? 63 : FrameTuning.queueMask);
        c.writeLong(AHEAD, FrameTuning.copyAhead);
        c.writeLong(FLAGS, FrameTuning.cFlags);
        c.writeLong(OFFSET_LAYOUT, layout);
        c.writeLong(OFFSET_TYPE, type);
        c.writeLong(OFFSET_MAP, map);
        c.writeLong(OFFSET_HASH, hash);
    }
}
