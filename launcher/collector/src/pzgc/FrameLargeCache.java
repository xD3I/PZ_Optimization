/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.UnmanagedMemoryUtil;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.util.UnsignedUtils;

import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.word.Word;

/**
 * Memory of large arrays that died, wiped by the marker's thread and kept for the next large array: that one then costs the
 * frame no system call, no page faults and no wiping. Such memory always takes whole units of 512 KB of address space, so
 * a list for each number of units is enough. Nobody waits for the lock: without it the operating system is asked.
 */
final class FrameLargeCache {
    private static final int UNITS = 64;
    private static final int LOCK = 0;
    private static final int BYTES = 128;
    private static final int LISTS = 256;
    private static final int HITS = 192;
    private static final int MISSES = 200;

    private static Pointer block;
    private static long limit;
    /** Known at the first collection only: arrays before that get whole units in any case. */
    private static boolean off;

    private FrameLargeCache() {
    }

    static void initialize() {
        if (FrameGCOptions.FrameLargeCache.getValue() > 0 && block.isNull()) {
            Pointer memory = UntrackedNullableNativeMemory.calloc(Word.unsigned(LISTS + (UNITS + 1) * 8 + 128));
            if (memory.isNonNull()) {
                limit = (long) FrameGCOptions.FrameLargeCache.getValue() << 20;
                block = memory.add(127).and(~127);
            }
        }
        off = block.isNull();
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static UnsignedWord mapped(UnsignedWord size) {
        return UnsignedUtils.roundUp(size, HeapParameters.getAlignedHeapChunkAlignment());
    }

    /** Whole units, so that the next array of the same number of units fits, too. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static UnsignedWord sizeToMap(UnsignedWord size) {
        return off ? size : mapped(size);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static long units(UnsignedWord size) {
        return mapped(size).unsignedDivide(HeapParameters.getAlignedHeapChunkAlignment()).rawValue();
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static boolean tryLock() {
        return block.logicCompareAndSwapLong(LOCK, 0, 1, LocationIdentity.ANY_LOCATION);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void unlock() {
        MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
        block.writeWordVolatile(LOCK, Word.zero());
    }

    /** Wiped memory for a chunk of this size, or null. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static Pointer take(UnsignedWord size) {
        if (block.isNull()) {
            return Word.nullPointer();
        }
        long units = units(size);
        if (units > UNITS || block.readLong(Word.unsigned(LISTS + (units << 3)), LocationIdentity.ANY_LOCATION) == 0 || !tryLock()) {
            block.writeLong(MISSES, block.readLong(MISSES, LocationIdentity.ANY_LOCATION) + 1, LocationIdentity.ANY_LOCATION);
            return Word.nullPointer();
        }
        Pointer list = block.add(Word.unsigned(LISTS + (units << 3)));
        Pointer result = list.readWord(0, LocationIdentity.ANY_LOCATION);
        if (result.isNonNull()) {
            list.writeWord(0, result.readWord(0, LocationIdentity.ANY_LOCATION), LocationIdentity.ANY_LOCATION);
            block.writeLong(BYTES, block.readLong(BYTES, LocationIdentity.ANY_LOCATION) - mapped(size).rawValue(), LocationIdentity.ANY_LOCATION);
            block.writeLong(HITS, block.readLong(HITS, LocationIdentity.ANY_LOCATION) + 1, LocationIdentity.ANY_LOCATION);
        }
        unlock();
        if (result.isNonNull()) {
            result.writeLong(0, 0, LocationIdentity.ANY_LOCATION);
        }
        return result;
    }

    /** The marker's thread: true when the memory is kept. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    static boolean keep(Pointer chunk, UnsignedWord size) {
        if (block.isNull()) {
            return false;
        }
        long units = units(size);
        long most = limit;
        if (units > UNITS || block.readLong(BYTES, LocationIdentity.ANY_LOCATION) + mapped(size).rawValue() > most) {
            return false;
        }
        UnmanagedMemoryUtil.fill(chunk, size, (byte) 0);
        if (!tryLock()) {
            return false;
        }
        Pointer list = block.add(Word.unsigned(LISTS + (units << 3)));
        chunk.writeWord(0, list.readWord(0, LocationIdentity.ANY_LOCATION), LocationIdentity.ANY_LOCATION);
        list.writeWord(0, chunk, LocationIdentity.ANY_LOCATION);
        block.writeLong(BYTES, block.readLong(BYTES, LocationIdentity.ANY_LOCATION) + mapped(size).rawValue(), LocationIdentity.ANY_LOCATION);
        unlock();
        return true;
    }

    static long hits() {
        return block.isNull() ? 0 : block.readLong(HITS, LocationIdentity.ANY_LOCATION);
    }

    static long misses() {
        return block.isNull() ? 0 : block.readLong(MISSES, LocationIdentity.ANY_LOCATION);
    }

    static long bytes() {
        return block.isNull() ? 0 : block.readLong(BYTES, LocationIdentity.ANY_LOCATION);
    }
}
