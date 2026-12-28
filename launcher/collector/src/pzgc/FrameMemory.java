/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;
import org.graalvm.nativeimage.c.function.CFunction;
import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.PointerBase;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Isolates;
import com.oracle.svm.core.NeverInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.SubstrateGCOptions;
import com.oracle.svm.core.UnmanagedMemoryUtil;
import com.oracle.svm.core.code.CodeInfo;
import com.oracle.svm.core.code.CodeInfoAccess;
import com.oracle.svm.core.code.CodeInfoTable;
import com.oracle.svm.core.heap.Heap;
import com.oracle.svm.core.heap.VMOperationInfos;
import com.oracle.svm.core.jdk.RuntimeSupport;
import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.snippets.KnownIntrinsics;
import com.oracle.svm.core.thread.JavaVMOperation;

import jdk.graal.compiler.word.Word;

/**
 * The program's own memory: its code and the image heap come from a file, page by page, when something is touched for the
 * first time. A game does many things for the first time in the middle of play (the first shot, the first fall), and such a
 * frame then waits for hundreds of pages. Before main() starts all of it is brought in, on Linux in huge pages if wanted.
 */
public final class FrameMemory implements RuntimeSupport.Hook {
    private static final long HUGE = 2L << 20;
    private static final long PAGE = 4096;

    @Platforms(Platform.HOSTED_ONLY.class)
    public FrameMemory() {
    }

    @Override
    public void execute(boolean isFirstIsolate) {
        int keep = FrameGCOptions.FrameKeepNative.getValue();
        if (isFirstIsolate && keep > 0 && Platform.includedIn(Platform.LINUX.class)) {
            boolean ok = Linux.keepNative(keep);
            if (SubstrateGCOptions.VerboseGC.getValue()) {
                Log.log().string("native memory: ").signed(keep).string(" MB stay with the program").string(ok ? "" : ", refused").newline();
            }
        }
        int prefault = FrameGCOptions.FramePrefault.getValue();
        boolean code = FrameGCOptions.FrameHugeCode.getValue();
        boolean heap = FrameGCOptions.FrameHugeImageHeap.getValue();
        boolean lock = FrameGCOptions.FrameLockImage.getValue();
        if (!isFirstIsolate || prefault == 0 && !code && !heap && !lock) {
            return;
        }
        long begin = System.nanoTime();
        CodeInfo info = CodeInfoTable.getFirstImageCodeInfo();
        Pointer codeStart = (Pointer) CodeInfoAccess.getCodeStart(info);
        Pointer codeEnd = codeStart.add(CodeInfoAccess.getCodeSize(info));
        Pointer heapStart = ((Pointer) KnownIntrinsics.heapBase()).add(Heap.getHeap().getImageHeapOffsetInAddressSpace());
        Pointer heapEnd = heapStart.add(Isolates.IMAGE_HEAP_END.get().subtract(Isolates.IMAGE_HEAP_BEGIN.get()));
        long codeMoved = 0;
        long heapMoved = 0;
        int locked = 0;
        if (Platform.includedIn(Platform.LINUX.class)) {
            if (code) {
                codeMoved = Linux.replace(codeStart, codeEnd, Linux.PROT_READ | Linux.PROT_EXEC);
            }
            if (heap) {
                Replace operation = new Replace(heapStart, heapEnd);
                operation.enqueue();
                heapMoved = operation.moved;
            }
        }
        long moved = System.nanoTime();
        if ((prefault & 1) != 0) {
            touch(codeStart, codeEnd, false);
        }
        if ((prefault & 2) != 0) {
            touch(heapStart, heapEnd, false);
        }
        if ((prefault & 4) != 0) {
            /* Pages that the program will write to: its private copies now instead of at the first write. */
            Pointer origin = (Pointer) Isolates.IMAGE_HEAP_BEGIN.get();
            touch(heapStart.add(((Pointer) Isolates.IMAGE_HEAP_WRITABLE_BEGIN.get()).subtract(origin)), heapStart.add(((Pointer) Isolates.IMAGE_HEAP_WRITABLE_END.get()).subtract(origin)), true);
        }
        if (lock && !Platform.includedIn(Platform.WINDOWS.class)) {
            locked = Posix.mlock(codeStart, codeEnd.subtract(codeStart)) | Posix.mlock(heapStart, heapEnd.subtract(heapStart)) << 1;
        }
        if (com.oracle.svm.core.SubstrateGCOptions.VerboseGC.getValue()) {
            Log.log().string("frame memory: code ").signed(codeEnd.subtract(codeStart).rawValue() >> 20).string(" MB, ").signed(codeMoved >> 20).string(" in huge pages; image heap ").signed(heapEnd.subtract(heapStart).rawValue() >> 20)
                            .string(" MB, ").signed(heapMoved >> 20).string(" in huge pages; ").signed((moved - begin) / 1000).string(" us; prefault ").signed(prefault).string(" ").signed((System.nanoTime() - moved) / 1000).string(" us")
                            .string(code || heap ? ((codeMoved | heapMoved) & 1) == 0 ? ", all of them" : ", not all: no free blocks" : "")
                            .string(lock ? locked == 0 ? "; locked" : "; lock refused by the system" : "").newline();
        }
    }

    /** One access for each page. */
    @NeverInline("The reads must stay")
    @Uninterruptible(reason = "Image heap addresses.")
    private static void touch(Pointer start, Pointer end, boolean write) {
        for (Pointer p = start.add((int) PAGE - 1).and(Word.unsigned(PAGE - 1).not()); p.belowThan(end); p = p.add((int) PAGE)) {
            long value = p.readLong(0, LocationIdentity.ANY_LOCATION);
            if (write) {
                p.logicCompareAndSwapLong(0, value, value, LocationIdentity.ANY_LOCATION);
            } else {
                sink = value;
            }
        }
    }

    private static volatile long sink;

    /** The image heap is copied while nobody writes to it. */
    private static final class Replace extends JavaVMOperation {
        private final long start;
        private final long end;
        private long moved;

        Replace(Pointer start, Pointer end) {
            super(VMOperationInfos.get(Replace.class, "Image heap to huge pages", SystemEffect.SAFEPOINT));
            this.start = start.rawValue();
            this.end = end.rawValue();
        }

        @Override
        protected void operate() {
            moved = Linux.replace(Word.pointer(start), Word.pointer(end), Linux.PROT_READ | Linux.PROT_WRITE);
        }
    }

    static final class Posix {
        @CFunction(value = "mlock", transition = CFunction.Transition.NO_TRANSITION)
        static native int mlock(PointerBase address, UnsignedWord size);
    }

    static final class Linux {
        static final int PROT_READ = 1;
        static final int PROT_WRITE = 2;
        static final int PROT_EXEC = 4;
        private static final int MAP_PRIVATE_ANONYMOUS = 0x22;
        private static final int MADV_HUGEPAGE = 14;
        private static final int MADV_COLLAPSE = 25;
        private static final int MREMAP_MAYMOVE_FIXED = 3;

        /**
         * The driver asks for a buffer of 4 MB per texture it is given and frees it at once. glibc hands such a block back to the
         * system each time, up to eight times in one picture, and the next one costs a thousand page faults again.
         */
        static boolean keepNative(int megabytes) {
            boolean ok = mallopt(M_TRIM_THRESHOLD, (int) Math.min((long) megabytes << 20, Integer.MAX_VALUE)) == 1;
            ok &= mallopt(M_MMAP_THRESHOLD, 32 << 20) == 1; /* the largest that glibc accepts */
            return ok & mallopt(M_TOP_PAD, 64 << 20) == 1; /* the size of a thread's arena: an empty one is not given back either */
        }

        private static final int M_TRIM_THRESHOLD = -1;
        private static final int M_TOP_PAD = -2;
        private static final int M_MMAP_THRESHOLD = -3;

        @CFunction(value = "mallopt", transition = CFunction.Transition.NO_TRANSITION)
        private static native int mallopt(int parameter, int value);

        /** A copy of the memory in huge pages takes the place of the original; the number of bytes replaced, odd when the kernel had not enough huge pages. */
        @NeverInline("Works on the code itself")
        @Uninterruptible(reason = "Nothing may write to the memory between the copy and the swap.")
        static long replace(Pointer start, Pointer end, int protection) {
            Pointer from = start.add((int) HUGE - 1).and(Word.unsigned(HUGE - 1).not());
            Pointer to = end.and(Word.unsigned(HUGE - 1).not());
            if (to.belowOrEqual(from)) {
                return 0;
            }
            UnsignedWord size = to.subtract(from);
            Pointer memory = mmap(Word.nullPointer(), size.add(Word.unsigned(HUGE)), PROT_READ | PROT_WRITE, MAP_PRIVATE_ANONYMOUS, -1, 0);
            if (memory.equal(Word.pointer(-1L))) {
                return 0;
            }
            Pointer copy = memory.add((int) HUGE - 1).and(Word.unsigned(HUGE - 1).not());
            madvise(copy, size, MADV_HUGEPAGE);
            for (UnsignedWord i = Word.zero(); i.belowThan(size); i = i.add(Word.unsigned(HUGE))) {
                copy.add(i).writeLong(0, 0); /* the huge page, before the copy */
            }
            UnmanagedMemoryUtil.copyLongsForward(from, copy, size);
            /* Where no free block of 2 MB was left: the kernel makes one now, while nobody waits for a frame. */
            boolean all = madvise(copy, size, MADV_COLLAPSE) == 0;
            if (protection != (PROT_READ | PROT_WRITE) && mprotect(copy, size, protection) != 0) {
                munmap(memory, size.add(Word.unsigned(HUGE)));
                return 0;
            }
            Pointer result = mremap(copy, size, size, MREMAP_MAYMOVE_FIXED, from);
            boolean ok = result.equal(from);
            /* What the alignment left over before and after the copy. */
            if (copy.aboveThan(memory)) {
                munmap(memory, copy.subtract(memory));
            }
            UnsignedWord rest = memory.add(size).add(Word.unsigned(HUGE)).subtract(copy.add(size));
            if (rest.aboveThan(0)) {
                munmap(copy.add(size), rest);
            }
            return ok ? size.rawValue() + (all ? 0 : 1) : 0;
        }

        @CFunction(value = "mmap", transition = CFunction.Transition.NO_TRANSITION)
        private static native Pointer mmap(PointerBase address, UnsignedWord size, int protection, int flags, int file, long offset);

        @CFunction(value = "munmap", transition = CFunction.Transition.NO_TRANSITION)
        private static native int munmap(PointerBase address, UnsignedWord size);

        @CFunction(value = "mprotect", transition = CFunction.Transition.NO_TRANSITION)
        private static native int mprotect(PointerBase address, UnsignedWord size, int protection);

        @CFunction(value = "madvise", transition = CFunction.Transition.NO_TRANSITION)
        static native int madvise(PointerBase address, UnsignedWord size, int advice);

        @CFunction(value = "mremap", transition = CFunction.Transition.NO_TRANSITION)
        private static native Pointer mremap(PointerBase address, UnsignedWord size, UnsignedWord newSize, int flags, PointerBase newAddress);
    }
}
