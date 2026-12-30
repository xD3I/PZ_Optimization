/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.nativeimage.CurrentIsolate;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.word.Pointer;

import com.oracle.svm.core.NeverInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.snippets.KnownIntrinsics;
import com.oracle.svm.core.thread.VMThreads;
import com.oracle.svm.core.threadlocal.VMThreadLocalSupport;

import jdk.graal.compiler.word.Word;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.UnalignedHeapChunk.UnalignedHeader;

/** The scan phase of a pause, with all workers: roots, then everything reachable from them in the collected spaces. */
final class FrameScan {
    static int lastWorkers;
    /* For the log: when the parts of the last scan began, and what was in it. */
    private static long began;
    private static long opened;
    private static long stacked;
    private static long worked;
    private static long ended;
    private static long copied;
    private static long promoted;
    /* Chunks that became old in place in this pause. */
    static int bornChunks;

    static void log(Log log) {
        long roots = 0;
        long cards = 0;
        long image = 0;
        long young = 0;
        long arrived = 0;
        long rootTime = 0;
        long idle = 0;
        int took = 0;
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            Worker worker = FrameWorkers.worker(i);
            roots = Math.max(roots, worker.rootsDone);
            cards += worker.scannedCards;
            if (worker.arrived != 0) {
                arrived = Math.max(arrived, worker.arrived);
                rootTime += worker.rootsDone - worker.arrived;
                idle += worker.idle;
                took++;
            }
            image += worker.imageCards;
            young += worker.youngCards;
        }
        log.string("  us: begin ").signed((opened - began) / 1000).string(" stacks ").signed((stacked - opened) / 1000).string(" roots until ").signed((roots - opened) / 1000)
                        .string(" all until ").signed((worked - opened) / 1000).string(" end ").signed((ended - worked) / 1000).string(" | KB: copied ").signed(copied >> 10)
                        .string(" promoted ").signed(promoted >> 10).string(" eden ").signed(FramePolicy.edenSize().rawValue() >> 20).string(" MB | cards ").signed(cards).string(" image ").signed(image).string(" with young ").signed(young)
                        .string(" | ").signed(took).string(" threads, last came ").signed((arrived - opened) / 1000).string(" sum of roots ").signed(rootTime / 1000).string(" idle ").signed(idle / 1000);
        log.string(" born ").signed(bornChunks).string(" chunks");
        log.string(" holes ").signed(FrameMark.holesFound()).string(" of ").signed(FrameMark.holeBytes() >> 10).string(" KB");
        if (FrameGCOptions.FrameLargeCache.getValue() > 0) {
            log.string(" | large arrays: kept memory ").signed(FrameLargeCache.hits()).string(" fresh ").signed(FrameLargeCache.misses()).string(" in store ").signed(FrameLargeCache.bytes() >> 20).string(" MB");
        }
        FrameStops.log(log);
        log.string(" | stopping ").signed(FramePolicy.microsToStop()).string(" before ").signed(FramePolicy.microsUntil(began)).string(" after ").signed(FramePolicy.microsSince(ended));
        if (FrameArms.isOn()) {
            log.string(" | arm ").signed(FrameArms.last());
        }
        FrameBorn.log(log);
        log.newline();
        FrameCensusTable.log(log);
    }

    private FrameScan() {
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void scan(boolean complete) {
        began = System.nanoTime();
        HeapImpl heap = HeapImpl.getHeapImpl();
        CopyingOldGeneration old = (CopyingOldGeneration) heap.getOldGeneration();
        old.beginPromotion(!complete);
        Space destination = old.getPromotionSpace();
        int age = GCImpl.getPolicy().getTenuringAge();
        FrameMark.beginPause(complete);
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            FrameWorkers.worker(i).begin(complete, destination, age);
        }

        /* Before the pinned chunks: those that move to the old generation now are scanned completely, not by card. */
        if (complete) {
            FrameWorkers.setRoots(2, Word.nullPointer(), Word.nullPointer());
            FrameWorkers.setRoots(3, Word.nullPointer(), Word.nullPointer());
        } else {
            FrameWorkers.setRoots(2, destination.getFirstAlignedHeapChunk(), destination.getLastAlignedHeapChunk());
            FrameWorkers.setRoots(3, destination.getFirstUnalignedHeapChunk(), destination.getLastUnalignedHeapChunk());
        }
        long regions = 0;
        if (!complete && FrameTuning.rootTable && FrameWorkers.worker(0).isPlain()) {
            regions = FrameMark.copyRegions();
            if (regions != 0) {
                FrameWorkers.setRoots(2, Word.nullPointer(), Word.nullPointer());
                FrameWorkers.setRoots(3, Word.nullPointer(), Word.nullPointer());
            }
        }
        FrameWorkers.setRegions(regions);
        ImageHeapInfo image = HeapImpl.getImageHeapInfos()[0];
        FrameWorkers.setRoots(0, image.getFirstWritableAlignedChunk(), Word.nullPointer());
        FrameWorkers.setRoots(1, image.getFirstWritableUnalignedChunk(), image.getLastWritableUnalignedChunk());

        FrameWorkers.clearPinnedChunks();
        bornChunks = 0;
        YoungGeneration young = heap.getYoungGeneration();
        promotePinned(young.getEden(), complete, age);
        for (int i = 0; i < young.getMaxSurvivorSpaces(); i++) {
            promotePinned(young.getSurvivorFromSpaceAt(i), complete, age);
        }
        if (complete) {
            promotePinned(old.getFromSpace(), true, age);
        }

        for (int i = 0; i < FrameWorkers.workers(); i++) {
            FrameWorkers.worker(i).bornHere = bornChunks != 0;
        }
        FrameMark.pushDeferred(FrameWorkers.worker(0));
        opened = System.nanoTime();
        boolean parallel = FrameTuning.parallelStacks;
        FrameWorkers.setThreads(parallel ? VMThreads.firstThread() : Word.nullPointer(), CurrentIsolate.getCurrentThread());
        FrameWorkers.open();
        Worker self = FrameWorkers.worker(0);
        if (parallel) {
            scanOwnStack(self);
        } else {
            scanStacks(self);
            for (IsolateThread thread = VMThreads.firstThread(); thread.isNonNull(); thread = VMThreads.nextThread(thread)) {
                VMThreadLocalSupport.singleton().walk(thread, self);
            }
        }
        stacked = System.nanoTime();
        self.work();
        lastWorkers = FrameWorkers.awaitWorkers();
        worked = System.nanoTime();
        boolean marked = FrameMark.endWork();
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            FrameWorkers.worker(i).end(marked);
        }
        copied = 0;
        promoted = 0;
        for (int i = 0; i < FrameWorkers.workers(); i++) {
            copied += FrameWorkers.worker(i).copiedBytes;
            promoted += FrameWorkers.worker(i).promotedBytes;
        }
        ended = System.nanoTime();
    }

    @NeverInline("Starting a stack walk in the caller frame, see GCImpl.blackenStackRoots")
    @Uninterruptible(reason = "Required by called JavaStackWalker methods.")
    private static void scanStacks(Worker self) {
        Pointer sp = KnownIntrinsics.readCallerStackPointer();
        GCImpl.walkStackRoots(self, sp, true);
    }

    @NeverInline("Starting a stack walk in the caller frame, see GCImpl.blackenStackRoots")
    @Uninterruptible(reason = "Required by called JavaStackWalker methods.")
    private static void scanOwnStack(Worker self) {
        GCImpl.walkStackOf(CurrentIsolate.getCurrentThread(), KnownIntrinsics.readCallerStackPointer(), self);
    }

    /** A chunk with a pinned object changes the space as a whole, and everything in it lives on. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static void promotePinned(Space space, boolean complete, int tenuringAge) {
        HeapImpl heap = HeapImpl.getHeapImpl();
        boolean toYoung = !complete && space.getNextAgeForPromotion() < tenuringAge;
        AlignedHeader aligned = space.getFirstAlignedHeapChunk();
        while (aligned.isNonNull()) {
            AlignedHeader next = HeapChunk.getNext(aligned);
            if (!complete && FrameMark.isBorn(aligned)) {
                ((CopyingOldGeneration) heap.getOldGeneration()).getPromotionSpace().promoteBornChunk(aligned, space);
                FrameWorkers.addPinnedChunk((AlignedHeader) HeapChunk.asPointer(aligned).add(1));
                bornChunks++;
            } else if (aligned.getPinnedObjectCount() > 0) {
                if (!toYoung || !heap.getYoungGeneration().promotePinnedObject(null, aligned, true, space)) {
                    heap.getOldGeneration().promotePinnedObject(null, aligned, true, space);
                }
                FrameWorkers.addPinnedChunk(aligned);
            }
            aligned = next;
        }
        UnalignedHeader unaligned = space.getFirstUnalignedHeapChunk();
        while (unaligned.isNonNull()) {
            UnalignedHeader next = HeapChunk.getNext(unaligned);
            if (unaligned.getPinnedObjectCount() > 0) {
                if (!toYoung || !heap.getYoungGeneration().promotePinnedObject(null, unaligned, false, space)) {
                    heap.getOldGeneration().promotePinnedObject(null, unaligned, false, space);
                }
                FrameWorkers.worker(0).addRoot(UnalignedHeapChunk.getObjectStart(unaligned));
            }
            unaligned = next;
        }
    }
}
