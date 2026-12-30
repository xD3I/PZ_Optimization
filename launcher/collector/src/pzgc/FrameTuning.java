/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.heap.ReferenceAccess;
import com.oracle.svm.core.util.UnsignedUtils;

import jdk.graal.compiler.api.replacements.Fold;
import jdk.graal.compiler.word.Word;

/** The options of the pause as plain numbers: read once before each pause, where options may be read. */
final class FrameTuning {
    static boolean plainPath;
    static long copyAhead;
    static long queueMask;
    static int cardQueue;
    static boolean parallelStacks;
    static boolean naps = true;
    static int reserve;
    static boolean rootTable;
    static long spinNanos;
    static boolean wakesEarly;
    static int holeBatch = 1;
    static int claimBatch;
    static boolean inC;
    static int cFlags;
    static int minHole = FrameMark.MIN_HOLE;
    static int shareMask = 15;
    static int shareAbove = 8;

    /** Workers that may take part in a pause, 0: all. */
    static int mostWorkers;
    /** What the marker makes ready; the same as reserve except when the arms differ. */
    static int reserveWanted;
    static final int RESERVE = 6;

    static long[] save() {
        return new long[]{plainPath ? 1 : 0, copyAhead, queueMask, cardQueue, parallelStacks ? 1 : 0, naps ? 1 : 0, reserve, rootTable ? 1 : 0, spinNanos, holeBatch, claimBatch, shareMask, shareAbove, mostWorkers, inC ? 1 : 0, cFlags};
    }

    static void load(long[] v) {
        plainPath = v[0] != 0;
        copyAhead = v[1];
        queueMask = v[2];
        cardQueue = (int) v[3];
        parallelStacks = v[4] != 0;
        naps = v[5] != 0;
        reserve = (int) v[RESERVE];
        rootTable = v[7] != 0;
        spinNanos = v[8];
        wakesEarly = spinNanos > 0;
        holeBatch = (int) v[9];
        claimBatch = (int) v[10];
        shareMask = (int) v[11];
        shareAbove = (int) v[12];
        mostWorkers = (int) v[13];
        inC = v[14] != 0;
        cFlags = (int) v[15];
    }

    static UnsignedWord alignFrom;

    private FrameTuning() {
    }

    static void read() {
        int align = FrameGCOptions.FrameAlignObjects.getValue();
        alignFrom = align > 0 ? Word.unsigned(align) : UnsignedUtils.MAX_VALUE;
        plainPath = FrameGCOptions.FramePlainPath.getValue() && canBePlain();
        copyAhead = Math.max(0, Math.min(4096, FrameGCOptions.FrameCopyAhead.getValue()));
        int queue = Math.max(0, Math.min(Worker.QUEUE, FrameGCOptions.FrameQueue.getValue()));
        queueMask = queue == 0 ? -1 : Integer.highestOneBit(queue) - 1;
        parallelStacks = FrameGCOptions.FrameParallelStacks.getValue();
        reserve = Math.max(0, FrameGCOptions.FrameReserveChunks.getValue());
        rootTable = FrameGCOptions.FrameRootTable.getValue();
        reserveWanted = reserve;
        inC = FrameGCOptions.FrameInC.getValue() && FrameC.isUsable();
        cFlags = FrameGCOptions.FrameCFetch.getValue();
        mostWorkers = Math.max(0, FrameGCOptions.FrameMostWorkers.getValue());
        naps = FrameGCOptions.FrameNaps.getValue();
        spinNanos = FrameGCOptions.FrameWakeSpin.getValue() * 1000L;
        wakesEarly = spinNanos > 0;
        holeBatch = Math.max(1, Math.min(64, FrameGCOptions.FrameHoleBatch.getValue()));
        claimBatch = Math.max(0, Math.min(Worker.CLAIMS, FrameGCOptions.FrameClaimBatch.getValue()));
        minHole = Math.max(FrameMark.MIN_HOLE, FrameGCOptions.FrameMinHole.getValue());
        shareMask = Integer.highestOneBit(Math.max(1, Math.min(1024, FrameGCOptions.FrameShareEvery.getValue()))) - 1;
        shareAbove = Math.max(1, FrameGCOptions.FrameShareAbove.getValue());
        cardQueue = Math.max(0, Math.min(Worker.CARD_QUEUE, FrameGCOptions.FrameCardQueue.getValue()));
        if (cardQueue != 0) {
            cardQueue = Integer.highestOneBit(cardQueue);
        }
    }

    /** References of 4 bytes, the forwarding reference beside the header. */
    @Fold
    static boolean canBePlain() {
        return ReferenceAccess.singleton().haveCompressedReferences() && Worker.referenceSize() == 4 && ObjectHeaderImpl.hasShift();
    }
}
