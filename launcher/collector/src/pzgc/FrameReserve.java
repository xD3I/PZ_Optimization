/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.os.ChunkBasedCommittedMemoryProvider;

import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.word.Word;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.remset.RememberedSet;

/**
 * Chunks for the next pause's old objects, made by the marker's thread while the program runs. Fresh memory costs far more
 * than the copy that goes there: the system has to be asked for it, and gives and clears each page when it is touched first.
 */
final class FrameReserve {
    private static final int MAX = 256; /* chunks, a power of two */
    private static final int MADE = 0;
    private static final int TAKEN = 128;
    private static final int ENTRIES = 256;
    private static final int BLOCK = 2 << 20;

    private static Pointer ring;
    /** Chunks that should be there when the next pause begins. */
    private static int wanted;
    private static int requested;
    private static boolean exhausted;

    private FrameReserve() {
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void initialize() {
        if (ring.isNull()) {
            Pointer memory = UntrackedNullableNativeMemory.calloc(Word.unsigned(ENTRIES + MAX * 8 + 128));
            if (memory.isNonNull()) {
                ring = memory.add(127).and(~127);
            }
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static long count(int which) {
        return ring.readWordVolatile(which, LocationIdentity.ANY_LOCATION).rawValue();
    }

    /** In a pause, by a worker that holds the lock of the spaces: a clean chunk or null. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static AlignedHeader take() {
        requested++;
        if (ring.isNull() || FrameTuning.reserve == 0) {
            return Word.nullPointer();
        }
        long taken = count(TAKEN);
        if (taken == count(MADE)) {
            return Word.nullPointer();
        }
        MembarNode.memoryBarrier(MembarNode.FenceKind.LOAD_ACQUIRE);
        AlignedHeader chunk = ring.readWord(Word.unsigned(ENTRIES + (taken & (MAX - 1)) * 8));
        ring.writeWordVolatile(TAKEN, Word.unsigned(taken + 1));
        return chunk;
    }

    /** At the end of a pause: as many as the last pauses needed and half as many more. */
    static void plan(boolean complete, UnsignedWord used) {
        if (FrameTuning.reserveWanted == 0 || complete) {
            wanted = 0;
        } else {
            int next = Math.max(requested + requested / 2 + 2, wanted - wanted / 16 - 1);
            long size = HeapParameters.getAlignedHeapChunkSize().rawValue();
            long room = (GCImpl.getPolicy().getMaximumHeapSize().rawValue() - used.rawValue()) / 4 / size;
            wanted = (int) Math.max(0, Math.min(Math.min(next, FrameTuning.reserveWanted), Math.min(room, MAX - 4)));
        }
        requested = 0;
        exhausted = false;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isShort() {
        return wanted != 0 && !exhausted && ring.isNonNull() && count(MADE) - count(TAKEN) < wanted;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static UnsignedWord bytes() {
        return ring.isNull() ? Word.unsigned(0) : HeapParameters.getAlignedHeapChunkSize().multiply(Word.unsigned(count(MADE) - count(TAKEN)));
    }

    /** On the marker's thread. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    static void fill() {
        UnsignedWord size = HeapParameters.getAlignedHeapChunkSize();
        while (isShort()) {
            Pointer block = ((AddressRangeCommittedMemoryProvider) ChunkBasedCommittedMemoryProvider.get()).allocateBlock(Word.unsigned(BLOCK), false);
            if (block.isNull()) {
                exhausted = true;
                return;
            }
            for (Pointer p = block; p.belowThan(block.add(BLOCK)); p = p.add(4096)) {
                p.writeLong(0, 0, LocationIdentity.ANY_LOCATION);
            }
            for (Pointer p = block; p.belowThan(block.add(BLOCK)); p = p.add(size)) {
                AlignedHeader chunk = (AlignedHeader) p;
                AlignedHeapChunk.initialize(chunk, size);
                RememberedSet.get().enableRememberedSetForChunk(chunk);
                long made = count(MADE);
                ring.writeWord(Word.unsigned(ENTRIES + (made & (MAX - 1)) * 8), chunk);
                MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
                ring.writeWordVolatile(MADE, Word.unsigned(made + 1));
            }
        }
    }
}
