/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.util.VMError;

import jdk.graal.compiler.word.Word;
import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;
import org.graalvm.word.Pointer;

/** A growing array of longs in native memory, for one thread at a time. */
final class LongList {
    private Pointer memory;
    private long capacity;
    private long size;

    @Platforms(Platform.HOSTED_ONLY.class)
    LongList() {
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    long size() {
        return size;
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    void truncate(long newSize) {
        size = newSize;
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    long get(long i) {
        return memory.readLong(Word.unsigned(i << 3));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    void set(long i, long value) {
        memory.writeLong(Word.unsigned(i << 3), value);
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    long pop() {
        size--;
        return memory.readLong(Word.unsigned(size << 3));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    void add(long value) {
        if (size == capacity) {
            grow(size + 1);
        }
        memory.writeLong(Word.unsigned(size << 3), value);
        size++;
    }

    /** Room for more entries, which the caller writes at the returned position. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    Pointer append(long count) {
        if (size + count > capacity) {
            grow(size + count);
        }
        Pointer result = memory.add(Word.unsigned(size << 3));
        size += count;
        return result;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void grow(long least) {
        long newCapacity = capacity == 0 ? 8192 : capacity;
        while (newCapacity < least) {
            newCapacity *= 2;
        }
        memory = UntrackedNullableNativeMemory.realloc(memory, Word.unsigned(newCapacity << 3));
        VMError.guarantee(memory.isNonNull(), "frame GC: no memory for a list");
        capacity = newCapacity;
    }
}
