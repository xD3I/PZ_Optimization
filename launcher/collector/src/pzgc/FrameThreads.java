/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.word.PointerBase;
import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.nativeimage.ImageSingletons;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.Uninterruptible;

import jdk.graal.compiler.api.replacements.Fold;
import jdk.graal.compiler.nodes.PauseNode;

/** What the operating system has to be told about a worker thread. */
public class FrameThreads {
    @Fold
    static FrameThreads singleton() {
        return ImageSingletons.lookup(FrameThreads.class);
    }

    /** On the new thread itself. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    @SuppressWarnings("unused")
    public void prepareWorker(int number) {
    }

    /** The thread that marks and sweeps while the game runs. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public void prepareMarker() {
    }

    /** The system's number of this thread, 0: not known here. */
    public int threadId() {
        return 0;
    }

    @SuppressWarnings("unused")
    public int getAffinity(int thread, long bytes, PointerBase mask) {
        return -1;
    }

    @SuppressWarnings("unused")
    public int setAffinity(int thread, long bytes, PointerBase mask) {
        return -1;
    }

    /** 1: batch, 2: only on processors that are idle. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    @SuppressWarnings("unused")
    public void prepareMarkerClass(int kind) {
    }

    /** Lets another thread run on this processor, when one waits for it. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public void yieldProcessor() {
    }

    /** Leaves the processor for a moment: whoever has the work may need it. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public void nap() {
        yieldProcessor();
    }

    /** Asks the system to move 2 MB of memory in use into one huge page. False when it did not. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    public boolean makeHuge(@SuppressWarnings("unused") Pointer block, @SuppressWarnings("unused") UnsignedWord size) {
        return false;
    }

    /** Can threads wait for a word in memory (futex and the like)? Else the stopped threads wait as in the original. */
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public boolean canWait() {
        return false;
    }

    /** Sleeps while the 32 bits at the address have this value; may return early. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public void waitWhile(Pointer word, int value) {
        nap();
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    public void wakeAll(Pointer word) {
    }

    /** One step of waiting for another thread; the caller counts them. Short waits never leave the processor. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void await(int step) {
        if (step < 200) {
            PauseNode.pause();
        } else if (step < 260 || !FrameTuning.naps && step < 20_000) {
            singleton().yieldProcessor();
        } else {
            singleton().nap();
        }
    }
}
