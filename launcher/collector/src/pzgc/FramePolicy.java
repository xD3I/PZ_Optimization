/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.SubstrateGCOptions;
import com.oracle.svm.core.heap.GCCause;
import com.oracle.svm.core.util.UnsignedUtils;

import jdk.graal.compiler.word.Word;

/**
 * Sizes for a program that draws frames: a young generation of a fixed size (its live part is small whenever a frame
 * ends), short aging, and an old generation that is collected when it has grown by a share of what was live last time.
 */
public final class FramePolicy extends BasicCollectionPolicies.BasicPolicy {
    @Override
    public String getName() {
        return "frame";
    }

    private static final long LEAST = 16L << 20;
    private static final long MOST = 128L << 20;
    private static final long START = 64L << 20;

    /** The size found for this scene on this machine, 0 before the first pause. */
    private static long adapted;
    private static int tenure = 1;
    /** The eden while the game loads (FrameLoadEden), 0 before the first pause. */
    private static long loadSize;
    /** The next pause ends the loading. */
    private static boolean loadingEnds;
    private static long pauseBegan;
    private static long pauseEnded;
    /** When the last pause was asked for: the threads had to stop then. */
    private static long asked;

    static long microsToStop() {
        return (pauseBegan - asked) / 1000;
    }

    static long microsUntil(long moment) {
        return (moment - pauseBegan) / 1000;
    }

    static long microsSince(long moment) {
        return (pauseEnded - moment) / 1000;
    }

    /** The share of the time that the last pauses took. */
    private static double share;

    @Override
    public void onCollectionBegin(boolean completeCollection, long requestingNanoTime) {
        pauseBegan = System.nanoTime();
        asked = requestingNanoTime;
        if (firstPause == 0) {
            firstPause = pauseBegan;
        }
        Worker.holeObjects = Math.min(FrameGCOptions.FrameHoleObjects.getValue(), FrameMark.MIN_HOLE);
        FrameCensusTable.begin();
        if (!FrameArms.isOn()) {
            FrameTuning.read();
            FrameFetch.read();
        }
        tenure = Math.max(1, Math.min(FrameGCOptions.FrameTenure.getValue(), HeapParameters.getMaxSurvivorSpaces() + 1));
    }

    /** Smaller while the pauses are too long, unless they take too much of the time altogether; larger when there is room. */
    @Override
    public void onCollectionEnd(boolean completeCollection, GCCause cause) {
        FrameReserve.plan(completeCollection, GCImpl.getChunkBytes());
        FrameArms.change();
        long now = System.nanoTime();
        long before = pauseBegan - pauseEnded;
        long pause = now - pauseBegan;
        pauseEnded = now;
        long wantedForLoading = (long) FrameGCOptions.FrameLoadEden.getValue() << 20;
        if (wantedForLoading > 0) {
            if (FrameHint.loading) {
                /* What lives and its copies need room, too. */
                long max = getMaximumHeapSize().rawValue();
                long room = max - HeapImpl.getHeapImpl().getOldGeneration().getChunkBytes().rawValue();
                loadSize = Math.max(START, Math.min(wantedForLoading, Math.min(max / 8, room / 4)));
                return; /* nothing to learn for the game itself */
            }
            if (loadingEnds) {
                loadingEnds = false;
                return;
            }
        }
        long goal = FrameGCOptions.FramePauseGoal.getValue() * 1_000_000L;
        if (completeCollection || goal == 0 || FrameGCOptions.FrameEdenSize.getValue() != 0 || SubstrateGCOptions.MaxNewSize.getValue() != 0 || cause != GenScavengeGCCause.OnAllocation && !FrameHint.isHint(cause) || before <= 0) {
            return;
        }
        share += (100.0 * pause / (pause + before) - share) * 0.25;
        double most = FrameGCOptions.FramePauseShare.getValue();
        double factor = 1;
        if (share > most) {
            factor = pause > goal ? 1 : 1.1; /* never longer pauses: survivors grow with the size */
        } else if (pause > goal) {
            factor = share > most * 0.85 ? 1 : Math.max(0.85, (double) goal / pause);
        } else if (pause < goal * 0.7) {
            factor = 1.05;
        }
        long size = (long) (edenSize().rawValue() * factor);
        adapted = Math.max(LEAST, Math.min(size, Math.min(MOST, getMaximumHeapSize().rawValue() / 16)));
    }

    /** Before the first picture of the world: the small eden again, and what loading left in the large one is collected now. */
    static void loadingEnds() {
        if (adapted == 0) {
            adapted = Math.min(MOST, GCImpl.getPolicy().getMaximumHeapSize().rawValue() / 16); /* where the pauses of loading lead without the option */
        }
        loadingEnds = true;
    }

    static UnsignedWord edenSize() {
        long size = SubstrateGCOptions.MaxNewSize.getValue();
        if (size == 0) {
            size = FrameGCOptions.FrameEdenSize.getValue(); /* before the size found: FrameAb changes it while the program runs */
        }
        if (size == 0 && FrameHint.loading && FrameGCOptions.FrameLoadEden.getValue() > 0) {
            size = loadSize;
        }
        if (size == 0) {
            size = adapted;
        }
        if (size == 0) {
            size = START;
        }
        return UnsignedUtils.max(Word.unsigned(size), HeapParameters.getAlignedHeapChunkSize().multiply(4));
    }

    @Override
    public boolean shouldCollectOnAllocation() {
        UnsignedWord used = HeapImpl.getAccounting().getEdenUsedBytes();
        return used.aboveOrEqual(edenSize()) && used.aboveOrEqual(edenSize().unsignedDivide(100).multiply(FrameHint.stretch()));
    }

    @Override
    public boolean shouldCollectCompletely(boolean followingIncrementalCollection) {
        if (!followingIncrementalCollection) {
            return false; /* a young collection first: it needs far less memory for its copies */
        }
        return HeapImpl.getHeapImpl().getOldGeneration().getChunkBytes().aboveThan(oldLimit()) || compactsNow();
    }

    private static long firstPause;
    private static boolean compacted;

    /** The heap that loading has left behind, put in order once. */
    private static boolean compactsNow() {
        int seconds = FrameGCOptions.FrameCompactAt.getValue();
        if (compacted || seconds <= 0 || System.nanoTime() - firstPause < seconds * 1_000_000_000L) {
            return false;
        }
        compacted = true;
        return true;
    }

    /**
     * The size at which a pause collects the old generation. Only when the marking in the background has not kept up:
     * the copies of that pause need memory, too.
     */
    UnsignedWord oldLimit() {
        return getMaximumHeapSize().subtract(edenSize().multiply(2));
    }

    /** Is it time to mark the old generation in the background? */
    boolean startsMarking() {
        if (!FrameMark.isOff()) {
            return false;
        }
        UnsignedWord bytes = HeapImpl.getHeapImpl().getOldGeneration().getChunkBytes();
        long live = bytes.rawValue() - FrameMark.holeBytes();
        long growth = Math.max(live / 100 * FrameGCOptions.FrameOldGrowthPercent.getValue(), FrameGCOptions.FrameOldGrowthMin.getValue());
        /* Earlier when the heap fills up. */
        long room = getMaximumHeapSize().rawValue() - edenSize().rawValue() * 2 - bytes.rawValue();
        long limit = Math.min(growth, Math.max(room / 2, 16L << 20));
        if (FrameGCOptions.FrameMarkQuiet.getValue()) {
            /* A little early when the game has time, late when it has not. */
            limit = FrameHint.quiet() ? limit / 4 * 3 : Math.min(limit * 2, Math.max(room / 2, 16L << 20));
        }
        return FrameMark.promotedSinceCycle() > limit;
    }

    /** Free chunks to keep: the next eden and the copies of a pause come from them, not from the operating system. */
    @Override
    public UnsignedWord getMaximumFreeAlignedChunksSize() {
        if (FrameHint.loading && FrameGCOptions.FrameLoadEden.getValue() > 0) {
            return UnsignedUtils.max(edenSize(), Word.unsigned(64L << 20)).unsignedDivide(2).multiply(3); /* three quarters of it for the eden */
        }
        /* Not less for a small eden: it will grow again. */
        return UnsignedUtils.max(edenSize(), Word.unsigned(64L << 20)).multiply(2);
    }

    @Override
    public UnsignedWord getInitialEdenSize() {
        return edenSize();
    }

    @Override
    public UnsignedWord getMaximumEdenSize() {
        return edenSize();
    }

    @Override
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public UnsignedWord getSurvivorSpacesCapacity() {
        return UnsignedUtils.MAX_VALUE; /* survivors that do not fit would be made old too early */
    }

    @Override
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public int getTenuringAge() {
        return tenure;
    }
}
