/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.LIKELY_PROBABILITY;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.SLOW_PATH_PROBABILITY;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.probability;

import java.lang.ref.Reference;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;
import org.graalvm.word.LocationIdentity;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.AlwaysInline;
import com.oracle.svm.core.NeverInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.UnmanagedMemoryUtil;
import com.oracle.svm.core.config.ConfigurationValues;
import com.oracle.svm.core.heap.ObjectHeader;
import com.oracle.svm.core.heap.PodReferenceMapDecoder;
import com.oracle.svm.core.heap.ReferenceAccess;
import com.oracle.svm.core.heap.ReferenceInternals;
import com.oracle.svm.core.heap.UninterruptibleObjectReferenceVisitor;
import com.oracle.svm.core.heap.UninterruptibleObjectVisitor;
import com.oracle.svm.core.hub.DynamicHub;
import com.oracle.svm.core.hub.DynamicHubSupport;
import com.oracle.svm.core.hub.HubType;
import com.oracle.svm.core.hub.InteriorObjRefWalker;
import com.oracle.svm.core.hub.LayoutEncoding;
import com.oracle.svm.core.identityhashcode.IdentityHashCodeSupport;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;
import com.oracle.svm.core.snippets.KnownIntrinsics;
import com.oracle.svm.core.threadlocal.VMThreadLocalSupport;
import com.oracle.svm.core.util.VMError;

import jdk.graal.compiler.api.replacements.Fold;
import jdk.graal.compiler.core.common.calc.UnsignedMath;
import jdk.graal.compiler.nodes.extended.MembarNode;
import jdk.graal.compiler.nodes.java.ArrayLengthNode;
import jdk.graal.compiler.word.ObjectAccess;
import jdk.graal.compiler.nodes.PauseNode;
import jdk.graal.compiler.word.Word;
import jdk.internal.vm.annotation.Contended;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.UnalignedHeapChunk.UnalignedHeader;
import pzgc.remset.AlignedChunkRememberedSet;
import pzgc.remset.CardTable;
import pzgc.remset.RememberedSet;
import pzgc.remset.UnalignedChunkRememberedSet;

/**
 * One of the threads that copy live objects in a pause. A worker allocates copies in chunks of its own, claims an
 * object by swapping the forwarding pointer into its header (8 bytes, one compare-and-swap), and keeps the copies it
 * still has to scan on a stack of its own, from which it hands a batch to idle workers.
 *
 * Contended: padding fields that nobody reads are thrown away by the analysis, and the workers would share cache lines.
 *
 * Runs on threads that are not attached to the isolate: only uninterruptible code, no allocation, no safepoints.
 */
@Contended
public final class Worker implements UninterruptibleObjectReferenceVisitor, UninterruptibleObjectVisitor {
    /** Destinations: 0 = old generation, n = survivors of age n. */
    private static final int MAX_DESTINATIONS = 16;
    private static final int PAD = 16;

    /** Larger survivors do not go to holes. */
    static int holeObjects = FrameMark.MIN_HOLE;

    /** An object array is scanned in slices of this many elements. */
    private static final int SLICE = 1024;
    private static final int SLICE_SHIFT = 40;

    /** Old objects that a worker follows in a pause to finish the marking, before it leaves the rest to the marker. */
    private static final int TRACE_LIMIT = 20000;

    private static final int PUBLIC_MAX = 512;
    private static final int PUBLIC_LOCK = 0;
    private static final int PUBLIC_COUNT = 8;
    private static final int PUBLIC_ENTRIES = 64;

    final int index;

    private final long[] tops = new long[MAX_DESTINATIONS + 2 * PAD];
    private final long[] ends = new long[MAX_DESTINATIONS + 2 * PAD];

    private boolean complete;
    private int tenuringAge;
    /** What lies below is of no interest in this pause: null, the image heap and old objects. 0 when they are. */
    private long oldEnd;
    /** Some objects are old and their headers do not say so yet. */
    /** There are chunks that become old where they are: known before the stacks are scanned. */
    boolean bornHere;
    private Space oldSpace;

    private Pointer stack;
    private long stackSize;
    private long stackCapacity;
    private Pointer shared;
    private Pointer scratch;

    static final int QUEUE = 64;
    static final int CARD_QUEUE = 32;
    static final int CLAIMS = 32;
    private Pointer queue;
    private Pointer cardQueue;
    private long cardQueueStart;
    private long cardQueueEnd;

    /** No marking, not complete, all survivors old: references to new objects are all that counts. */
    private boolean plain;
    private UnsignedWord alignFrom;
    /** The compressed reference (unsigned) where new objects begin. */
    private int youngFirst;
    private long copyAhead;
    private long queueMask;
    /** Objects that are ours and have their new place, but are not copied yet: from, to, header, size. */
    private Pointer claimed;
    /** What the loop in C works with, see FrameC. */
    private Pointer context;
    private boolean inC;
    private int claims;
    private int claimBatch;

    private long queueStart;
    private long queueEnd;

    /** The old chunk that was only partly full before this pause: others may be reading its cards up to the old top. */
    private Pointer keptChunk;
    private Pointer keptTop;

    private Pointer discovered;

    /* The marking of the old generation, see FrameMark. */
    private boolean marking;
    private boolean fullImage;
    private boolean tracing;
    private long traced;
    private Pointer segment;
    final LongList weakOld = new LongList();
    final LongList weakYoung = new LongList();

    /* The hole that small promoted objects go to, and the parts of holes filled in this pause. */
    private long holeTop;
    private long holeEnd;
    /** More holes that belong to this worker, by their numbers. */
    private long holeNext;
    private long holeLast;
    private boolean holesUsable;
    private boolean inHole;
    private final LongList filled = new LongList();
    private long filledFrom;

    long copiedBytes;
    long promotedBytes;
    long scannedCards;
    long imageCards;
    long youngCards;
    long rootsDone;
    long arrived;
    long idle;

    @Platforms(Platform.HOSTED_ONLY.class)
    Worker(int index) {
        this.index = index;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    void allocateMemory() {
        if (stack.isNonNull()) {
            return;
        }
        stackCapacity = 64 * 1024;
        stack = UntrackedNullableNativeMemory.malloc(Word.unsigned(stackCapacity * 8));
        shared = UntrackedNullableNativeMemory.calloc(Word.unsigned(PUBLIC_ENTRIES + PUBLIC_MAX * 8 + 128));
        scratch = UntrackedNullableNativeMemory.calloc(Word.unsigned(256));
        queue = UntrackedNullableNativeMemory.calloc(Word.unsigned(QUEUE * 16 + 128));
        cardQueue = UntrackedNullableNativeMemory.calloc(Word.unsigned(CARD_QUEUE * 32 + 128));
        claimed = UntrackedNullableNativeMemory.calloc(Word.unsigned(CLAIMS * 32 + 128));
        VMError.guarantee(claimed.isNonNull() && cardQueue.isNonNull() && stack.isNonNull() && shared.isNonNull() && scratch.isNonNull() && queue.isNonNull(), "frame GC: no memory for a worker");
        if (FrameC.BUILT) {
            context = FrameC.newContext();
            VMError.guarantee(context.isNonNull(), "frame GC: no memory for a worker");
        }
        shared = shared.add(63).and(~63);
        scratch = scratch.add(127).and(~63);
        queue = queue.add(63).and(~63);
        cardQueue = cardQueue.add(63).and(~63);
        claimed = claimed.add(63).and(~63);
    }

    /** Before the pause's work starts, on the collecting thread. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    void begin(boolean completeCollection, Space destination, int age) {
        complete = completeCollection;
        oldSpace = destination;
        tenuringAge = age;
        discovered = Word.nullPointer();
        copiedBytes = 0;
        promotedBytes = 0;
        scannedCards = 0;
        imageCards = 0;
        youngCards = 0;
        rootsDone = 0;
        marking = !completeCollection && FrameMark.isMarking();
        fullImage = completeCollection || FrameMark.isStarting();
        tracing = marking && FrameMark.isTracing();
        oldEnd = completeCollection || marking || fullImage ? 0 : FrameBarrier.endOfOld();
        plain = FrameTuning.plainPath && oldEnd != 0 && age == 1;
        alignFrom = FrameTuning.alignFrom;
        youngFirst = FrameBarrier.youngStart;
        copyAhead = FrameTuning.copyAhead;
        queueMask = FrameTuning.queueMask;
        claimBatch = FrameTuning.claimBatch;
        inC = FrameC.BUILT && plain && FrameTuning.inC && !FrameCensusTable.isOn() && !FrameBorn.census && holeObjects == FrameMark.MIN_HOLE && alignFrom.aboveThan(Word.unsigned(1L << 40));
        if (inC) {
            queueMask = -1;
            claimBatch = 0;
            FrameC.begin(context, youngFirst);
        }
        arrived = 0;
        idle = 0;
        traced = 0;
        weakYoung.truncate(0);
        if (completeCollection || FrameMark.isStarting()) {
            weakOld.truncate(0);
        }
        if (marking && segment.isNull()) {
            segment = FrameMark.newSegment();
        }
        holesUsable = !completeCollection && !marking;
        if (completeCollection && holeTop != 0) {
            leaveHole(); /* a chunk with a pinned object stays as it is, with its cards */
        }
        filledFrom = holeTop;
        if (completeCollection) {
            holeNext = 0;
            holeLast = 0;
            /* The kept chunk is evacuated like every other one. */
            tops[PAD] = 0;
            ends[PAD] = 0;
        }
        keptChunk = Word.nullPointer();
        if (tops[PAD] != 0) {
            Pointer top = Word.pointer(tops[PAD]);
            AlignedHeader chunk = chunkOfBuffer(top);
            keptChunk = HeapChunk.asPointer(chunk);
            keptTop = top;
        }
    }

    @Uninterruptible(reason = "Only for checks: the process ends after this.", calleeMustBe = false)
    void dump(com.oracle.svm.core.log.Log log) {
        log.string("  worker ").signed(index).string(" hole ").zhex(holeTop).string(" - ").zhex(holeEnd).string(" filled from ").zhex(filledFrom).string(" filled ").signed(filled.size())
                        .string(" old ").zhex(tops[PAD]).string(" - ").zhex(ends[PAD]).string(" kept ").zhex(keptChunk.rawValue()).string(" copied ").signed(copiedBytes).newline();
        for (long i = 0; i + 1 < filled.size(); i += 2) {
            log.string("    filled ").zhex(filled.get(i)).string(" - ").zhex(filled.get(i + 1)).newline();
        }
    }

    /** After the pause's work, on the collecting thread: make the chunks parseable. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    void end(boolean retire) {
        endHoles();
        if (keptChunk.isNonNull()) {
            HeapChunk.setTopPointer((AlignedHeader) keptChunk, keptTop);
            keptChunk = Word.nullPointer();
        }
        for (int i = PAD; i < PAD + MAX_DESTINATIONS; i++) {
            if (tops[i] != 0) {
                Pointer top = Word.pointer(tops[i]);
                HeapChunk.setTopPointer(chunkOfBuffer(top), top);
                if (i != PAD || retire) {
                    tops[i] = 0;
                    ends[i] = 0;
                }
            }
        }
    }

    // ------------------------------------------------------------------ holes in the old generation

    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private boolean nextHole() {
        finishHole();
        if (holeNext == holeLast) {
            holeNext = FrameMark.claimHoles(FrameTuning.holeBatch);
            if (holeNext < 0) {
                holeNext = 0;
                holeLast = 0;
                holesUsable = false;
                return false;
            }
            holeLast = holeNext + FrameTuning.holeBatch;
        }
        FrameMark.readHole(holeNext, scratch.add(32));
        holeNext++;
        holeTop = scratch.readLong(32);
        holeEnd = scratch.readLong(40);
        filledFrom = holeTop;
        warmStart(holeTop, holeEnd);
        Pointer start = Word.pointer(holeTop);
        AlignedChunkRememberedSet.setFresh(AlignedHeapChunk.getEnclosingChunkFromObjectPointer(start), start, Word.pointer(holeEnd));
        return true;
    }

    /** Leaves the hole: the rest becomes a filler. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void finishHole() {
        if (holeTop == 0) {
            return;
        }
        if (holeTop < holeEnd) {
            FrameMark.fillRange(AlignedHeapChunk.getEnclosingChunkFromObjectPointer(Word.pointer(holeTop)), Word.pointer(holeTop), Word.pointer(holeEnd));
        }
        filled.add(filledFrom);
        filled.add(holeEnd);
        holeTop = 0;
        holeEnd = 0;
    }

    /** End of a pause: the filled parts are ordinary parts of their chunks, the rest starts at a card of its own. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void endHoles() {
        if (holeTop != 0) { /* also when nothing has been added: a copy that came too late may have been there */
            AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(Word.pointer(filledFrom));
            Pointer top = Word.pointer(holeTop);
            Pointer up = AlignedChunkRememberedSet.cardUp(chunk, top);
            Pointer end = Word.pointer(holeEnd);
            if (up.aboveOrEqual(end)) {
                finishHole();
            } else {
                FrameMark.fillRange(chunk, top, up);
                FrameMark.fillRange(chunk, up, end);
                filled.add(filledFrom);
                filled.add(up.rawValue());
                holeTop = up.rawValue();
            }
        }
        while (filled.size() > 0) {
            Pointer to = Word.pointer(filled.pop());
            Pointer from = Word.pointer(filled.pop());
            if (from.belowThan(to)) {
                AlignedChunkRememberedSet.clearFresh(AlignedHeapChunk.getEnclosingChunkFromObjectPointer(from), from, to);
            }
        }
    }

    /** After a pause, before a marking: neither the hole (its rest is a filler already) nor the kept chunk is used again. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    void leaveChunks() {
        tops[PAD] = 0;
        ends[PAD] = 0;
        holeNext = 0;
        holeLast = 0;
        leaveHole();
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void leaveHole() {
        if (holeTop != 0) {
            Pointer from = Word.pointer(holeTop);
            AlignedChunkRememberedSet.clearFresh(AlignedHeapChunk.getEnclosingChunkFromObjectPointer(from), from, Word.pointer(holeEnd));
        }
        holeTop = 0;
        holeEnd = 0;
    }

    // ------------------------------------------------------------------ marking old objects

    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void markOld(Pointer p) {
        if (!FrameMark.mark(p) || !mayContainReferences(p.toObjectNonNull())) {
            return;
        }
        if (tracing && FrameMark.mayTrace()) {
            push(p.rawValue());
            traced++;
            if (traced == TRACE_LIMIT) {
                FrameMark.stopTracing();
            }
        } else {
            segment = FrameMark.addToSegment(segment, p.rawValue());
        }
    }

    /** How many marked objects are waiting for the marker. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    long markedForMarker() {
        return segment.isNull() ? 0 : FrameMark.segmentCount(segment);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    Pointer takeSegment() {
        if (markedForMarker() == 0) {
            return Word.nullPointer();
        }
        Pointer result = segment;
        segment = Word.nullPointer();
        return result;
    }

    /** The chunk of an allocation position; the position may be the chunk's end. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static AlignedHeader chunkOfBuffer(Pointer top) {
        return AlignedHeapChunk.getEnclosingChunkFromObjectPointer(top.subtract(1));
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    boolean keeps(AlignedHeader chunk) {
        return HeapChunk.asPointer(chunk).equal(keptChunk);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    Pointer discoveredReferences() {
        return discovered;
    }

    // ------------------------------------------------------------------ references

    @Override
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    public void visitObjectReferences(Pointer firstObjRef, boolean compressed, int referenceSize, Object holderObject, int count) {
        Pointer pos = firstObjRef;
        Pointer end = firstObjRef.add(Word.unsigned(count).multiply(referenceSize));
        while (pos.belowThan(end)) {
            visitReference(pos, compressed, holderObject);
            pos = pos.add(referenceSize);
        }
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void visitReference(Pointer objRef, boolean compressed, Object holder) {
        Pointer p = ReferenceAccess.singleton().readObjectAsUntrackedPointer(objRef, compressed);
        if (p.belowThan(Word.unsigned(oldEnd)) || p.isNull() || HeapImpl.getHeapImpl().isInImageHeap(p)) {
            return; /* most are old: seen by the address, without a cache miss for the header */
        }
        if (oldEnd != 0 && compressed && holder != null) {
            if (plain) {
                enqueuePlain(objRef, p);
            } else {
                enqueue(p, objRef, holder);
            }
            return;
        }
        visitTarget(p, objRef, compressed, holder);
    }

    /**
     * Most of a pause would be spent waiting for the first cache line of the next new object. So its address goes to a short
     * queue, the processor starts to fetch it, and meanwhile the object that has waited longest is copied.
     */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void enqueue(Pointer p, Pointer objRef, Object holder) {
        if (queueMask < 0) {
            visitTarget(p, objRef, true, holder);
            return;
        }
        FramePrefetch.prefetch(p);
        long slot = queueEnd++ & queueMask;
        if (queueEnd - queueStart > queueMask + 1) { /* full: the slot holds the oldest */
            queueStart++;
            Pointer oldRef = queue.readWord(Word.unsigned(slot << 4));
            Pointer oldHolder = queue.readWord(Word.unsigned((slot << 4) + 8));
            queue.writeWord(Word.unsigned(slot << 4), objRef);
            queue.writeWord(Word.unsigned((slot << 4) + 8), Word.objectToUntrackedPointer(holder));
            visitQueued(oldRef, oldHolder.toObjectNonNull());
            return;
        }
        queue.writeWord(Word.unsigned(slot << 4), objRef);
        queue.writeWord(Word.unsigned((slot << 4) + 8), Word.objectToUntrackedPointer(holder));
    }

    @NeverInline("One copy of the big part")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void visitQueued(Pointer objRef, Object holder) {
        visitTarget(ReferenceAccess.singleton().readObjectAsUntrackedPointer(objRef, true), objRef, true, holder);
    }

    /** Copying makes new entries, so this ends with an empty queue but maybe not with an empty stack. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void emptyQueue() {
        while (queueStart != queueEnd) {
            long slot = queueStart++ & queueMask;
            Pointer ref = queue.readWord(Word.unsigned(slot << 4));
            Pointer holder = queue.readWord(Word.unsigned((slot << 4) + 8));
            if (plain) {
                visitPlain(holder, ref); /* here the second word is the object */
            } else {
                visitQueued(ref, holder.toObjectNonNull());
            }
        }
    }

    // ------------------------------------------------------------------ the plain pause

    /**
     * Most pauses: no marking, everything that survives becomes old at once. Then a reference matters only when it leads into
     * the range of the new objects, which its 4 bytes tell, and nothing has to be remembered about its holder.
     */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void plainReferences(Pointer first, int count) {
        Pointer pos = first;
        Pointer end = first.add(count << 2);
        int limit = youngFirst;
        while (pos.belowThan(end)) {
            int r = pos.readInt(0);
            if (probability(LIKELY_PROBABILITY, UnsignedMath.belowThan(r, limit))) {
                pos = pos.add(4);
                continue;
            }
            enqueuePlain(pos, ReferenceAccess.singleton().uncompressReference(Word.unsigned(r & 0xffffffffL)));
            pos = pos.add(4);
        }
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void enqueuePlain(Pointer slot, Object object) {
        enqueuePlain(slot, Word.objectToUntrackedPointer(object));
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void enqueuePlain(Pointer slot, Pointer p) {
        long mask = queueMask;
        if (mask < 0) {
            visitPlain(p, slot);
            return;
        }
        FramePrefetch.prefetch(p);
        long end = queueEnd;
        queueEnd = end + 1;
        Pointer entry = queue.add(Word.unsigned((end & mask) << 4));
        if (end - queueStart > mask) { /* full: the entry holds the oldest */
            queueStart++;
            Pointer oldSlot = entry.readWord(0);
            Pointer oldP = entry.readWord(8);
            entry.writeWord(0, slot);
            entry.writeWord(8, p);
            visitPlain(oldP, oldSlot);
            return;
        }
        entry.writeWord(0, slot);
        entry.writeWord(8, p);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    boolean isPlain() {
        return plain;
    }

    /** The dirty cards of the old generation in a plain pause, by the table of the chunks. */
    @NeverInline("A phase of its own")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void scanRegions() {
        long count = FrameWorkers.regions();
        long i = FrameWorkers.claimRegions();
        while (i < count) {
            long end = i + FrameWorkers.REGIONS_AT_ONCE;
            if (end > count) {
                end = count;
            }
            for (long k = i; k < i + 3 && k < end; k++) {
                if (FrameMark.rootKind(k) != 0) {
                    AlignedChunkRememberedSet.prefetchCards(FrameMark.rootChunk(k));
                }
            }
            for (; i < end; i++) {
                if (i + 3 < end && FrameMark.rootKind(i + 3) != 0) {
                    AlignedChunkRememberedSet.prefetchCards(FrameMark.rootChunk(i + 3));
                }
                int kind = FrameMark.rootKind(i);
                if (kind == 1) {
                    AlignedHeader chunk = (AlignedHeader) FrameMark.rootChunk(i);
                    long walked = FrameC.BUILT && inC && !FrameMark.isUnswept(chunk) ? cardsInC(chunk) : FrameTuning.cardQueue != 0 ? AlignedChunkRememberedSet.walkCardsAhead(chunk, this, CardTable.NO_YOUNG)
                                    : AlignedChunkRememberedSet.walkCards(chunk, this, CardTable.NO_YOUNG, CardTable.NO_YOUNG, true);
                    scannedCards += walked / AlignedChunkRememberedSet.CARD;
                    drain();
                } else if (kind == 2) {
                    UnalignedHeader chunk = (UnalignedHeader) FrameMark.rootChunk(i);
                    if (!FrameMark.isDead(chunk)) {
                        UnalignedChunkRememberedSet.walkCards(chunk, this, CardTable.NO_YOUNG, CardTable.NO_YOUNG);
                        drain();
                    }
                }
            }
            i = FrameWorkers.claimRegions();
        }
        emptyCardQueue();
        drain();
    }

    @Fold
    static int headerBits() {
        return ObjectHeaderImpl.getObjectHeaderImpl().getReservedHubBitsMask();
    }

    @Fold
    static int arrayLengthOffset() {
        return ConfigurationValues.getObjectLayout().getArrayLengthOffset();
    }

    /** Copies the object to the old generation if nobody has, and changes the reference in the slot. */
    @NeverInline("One copy of the big part")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void visitPlain(Pointer p, Pointer slot) {
        long word = p.readLong(0, LocationIdentity.ANY_LOCATION);
        if ((word & headerBits()) != 0) {
            Word header = headerOf(word);
            if (probability(LIKELY_PROBABILITY, ObjectHeaderImpl.isForwardedHeader(header))) {
                slot.writeInt(0, (int) (word >>> 32));
            } else { /* large, pinned, or with an identity hash code */
                visitTarget(p, slot, true, null);
            }
            return;
        }
        DynamicHub hub = (DynamicHub) ObjectHeaderImpl.getObjectHeaderImpl().extractPotentialDynamicHubFromHeader(headerOf(word)).toObjectNonNull();
        int encoding = hub.getLayoutEncoding();
        UnsignedWord size;
        if (LayoutEncoding.isArrayLike(encoding)) {
            size = LayoutEncoding.getArrayAllocationSize(encoding, arrayLengthOffset() == 4 ? (int) (word >>> 32) : p.readInt(arrayLengthOffset()));
        } else {
            size = LayoutEncoding.getPureInstanceAllocationSize(encoding);
        }

        Pointer memory = allocate(0, size);
        if (claimBatch != 0) {
            claim(p, slot, memory, word, size);
            return;
        }
        memory.writeLong(0, word | ObjectHeaderImpl.rememberedSetBit());
        copyRest(p, memory, size.rawValue());
        long forward = ObjectHeaderImpl.getObjectHeaderImpl().getForwardHeader(memory.toObjectNonNull()).rawValue();
        if (probability(SLOW_PATH_PROBABILITY, !p.logicCompareAndSwapLong(0, word, forward, LocationIdentity.ANY_LOCATION))) {
            if (inHole) { /* take the memory back */
                holeTop = memory.rawValue();
            } else {
                tops[PAD] = memory.rawValue();
            }
            slot.writeInt(0, (int) (p.readLong(0, LocationIdentity.ANY_LOCATION) >>> 32));
            return;
        }
        slot.writeInt(0, (int) (forward >>> 32));

        finishCopy(p, memory, size, hub);
    }

    /**
     * The locked swap waits until all earlier writes have reached the cache, and the copies go to memory that is in no cache. So
     * the swaps of several objects come first, one after the other, and then the copies, for which nothing has to wait. The others
     * need only the address of a copy; its contents belong to this worker until the end of the pause.
     */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void claim(Pointer p, Pointer slot, Pointer memory, long word, UnsignedWord size) {
        long forward = ObjectHeaderImpl.getObjectHeaderImpl().getForwardHeader(memory.toObjectNonNull()).rawValue();
        if (probability(SLOW_PATH_PROBABILITY, !p.logicCompareAndSwapLong(0, word, forward, LocationIdentity.ANY_LOCATION))) {
            if (inHole) { /* take the memory back */
                holeTop = memory.rawValue();
            } else {
                tops[PAD] = memory.rawValue();
            }
            slot.writeInt(0, (int) (p.readLong(0, LocationIdentity.ANY_LOCATION) >>> 32));
            return;
        }
        slot.writeInt(0, (int) (forward >>> 32));
        Pointer entry = claimed.add(claims << 5);
        entry.writeWord(0, p);
        entry.writeWord(8, memory);
        entry.writeLong(16, word);
        entry.writeWord(24, size);
        claims++;
        if (claims >= claimBatch) {
            copyClaimed();
        }
    }

    @NeverInline("Two callers")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void copyClaimed() {
        int n = claims;
        claims = 0;
        for (int i = 0; i < n; i++) {
            Pointer entry = claimed.add(i << 5);
            Pointer memory = entry.readWord(8);
            long word = entry.readLong(16);
            UnsignedWord size = entry.readWord(24);
            memory.writeLong(0, word | ObjectHeaderImpl.rememberedSetBit());
            copyRest(entry.readWord(0), memory, size.rawValue());
            finishCopy(entry.readWord(0), memory, size, (DynamicHub) ObjectHeaderImpl.getObjectHeaderImpl().extractPotentialDynamicHubFromHeader(headerOf(word)).toObjectNonNull());
        }
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void finishCopy(Pointer p, Pointer memory, UnsignedWord size, DynamicHub hub) {
        AlignedChunkRememberedSet.setFirstObjectTableForObject(chunkOfBuffer(memory.add(1)), memory.toObjectNonNull(), size);
        promotedBytes += size.rawValue();
        copiedBytes += size.rawValue();
        if (probability(SLOW_PATH_PROBABILITY, FrameCensusTable.isOn())) {
            FrameCensusTable.count(index, FrameCensusTable.COPIED, hub, size.rawValue());
        }
        if (probability(SLOW_PATH_PROBABILITY, FrameBorn.census)) {
            FrameBorn.noteSurvivor(AlignedHeapChunk.getEnclosingChunkFromObjectPointer(p), p, size.rawValue());
        }
        int type = hub.getHubType();
        if (type == HubType.PRIMITIVE_ARRAY || type == HubType.INSTANCE && DynamicHubSupport.hasEmptyReferenceMap(hub)) {
            return;
        }
        push(memory.rawValue());
    }

    /** Everything after the first 8 bytes. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void copyRest(Pointer from, Pointer to, long size) {
        long at = 8;
        while (at + 16 <= size) {
            long a = from.readLong(Word.unsigned(at));
            long b = from.readLong(Word.unsigned(at + 8));
            to.writeLong(Word.unsigned(at), a);
            to.writeLong(Word.unsigned(at + 8), b);
            at += 16;
        }
        if (at < size) {
            to.writeLong(Word.unsigned(at), from.readLong(Word.unsigned(at)));
        }
    }

    /** Visits the references of an object in a plain pause. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    private void scanPlain(Object obj) {
        DynamicHub hub = KnownIntrinsics.readHub(obj);
        int type = hub.getHubType();
        Pointer p = Word.objectToUntrackedPointer(obj);
        if (type == HubType.INSTANCE) {
            Pointer map = (Pointer) DynamicHubSupport.getInstanceReferenceMap(hub);
            int entries = map.readInt(0);
            Pointer at = map.add(4);
            for (; entries > 0; entries--) {
                plainReferences(p.add(at.readInt(0)), at.readInt(4));
                at = at.add(8);
            }
        } else if (type == HubType.OBJECT_ARRAY) {
            int length = ArrayLengthNode.arrayLength(obj);
            if (length > SLICE) {
                scanSlice(obj, 0);
            } else {
                plainReferences(p.add(LayoutEncoding.getArrayElementOffset(hub.getLayoutEncoding(), 0)), length);
            }
        } else if (type != HubType.PRIMITIVE_ARRAY) {
            visitOther(obj);
        }
    }

    @NeverInline("Rare")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void visitOther(Object obj) {
        visitParts(obj);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void visitTarget(Pointer p, Pointer objRef, boolean compressed, Object holder) {
        long word = p.readLong(0);
        Word header = headerOf(word);
        if (!complete && (ObjectHeaderImpl.hasRememberedSet(header) || bornHere && FrameMark.isInOldRegion(p))) {
            /* Old, and this is a young collection. */
            if (probability(SLOW_PATH_PROBABILITY, marking)) {
                markOld(p);
                if (fullImage) {
                    rememberFromImage(holder, objRef);
                }
            }
            return;
        }
        Object target = evacuate(p, word, header);
        if (Word.objectToUntrackedPointer(target).notEqual(p)) {
            ReferenceAccess.singleton().writeObjectAt(objRef, target, compressed);
        }
        remember(holder, objRef, target);
    }

    /** The part of the first 8 bytes that is the header: all of it, or the lower half with compressed references. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static Word headerOf(long word) {
        return referenceSize() == 4 ? Word.unsigned(word & 0xffffffffL) : Word.unsigned(word);
    }

    @Fold
    static int referenceSize() {
        return ConfigurationValues.getObjectLayout().getReferenceSize();
    }

    @Fold
    static boolean lengthInFirstWord() {
        return ConfigurationValues.getObjectLayout().getArrayLengthOffset() < 8;
    }

    /** Dirties the card of a holder in the old generation (or the image heap) that points to a young object. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void remember(Object holder, Pointer objRef, Object target) {
        if (holder == null) {
            return;
        }
        ObjectHeader oh = ObjectHeaderImpl.getObjectHeaderImpl();
        UnsignedWord holderHeader = oh.readHeaderFromObject(holder);
        if (!ObjectHeaderImpl.hasRememberedSet(holderHeader)) {
            return;
        }
        boolean image = HeapImpl.getHeapImpl().isInImageHeap(holder);
        if (complete || ObjectHeaderImpl.hasRememberedSet(oh.readHeaderFromObject(target))) {
            if (image && fullImage) {
                rememberFromImage(holder, objRef);
            }
            return;
        }
        if (ObjectHeaderImpl.isAlignedHeader(holderHeader)) {
            if (image) {
                AlignedChunkRememberedSet.dirtyCardForObject(holder, false);
            } else {
                if (AlignedChunkRememberedSet.rememberYoung(holder)) {
                    youngCards++;
                }
            }
        } else if (image) {
            UnalignedChunkRememberedSet.dirtyCardForObject(holder, objRef, false);
        } else {
            UnalignedChunkRememberedSet.clearCardBit(holder, objRef, CardTable.NO_YOUNG);
        }
    }

    /** An object of the image heap refers to an old object: complete collections and markings start there. */
    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static void rememberFromImage(Object holder, Pointer objRef) {
        if (holder == null || !HeapImpl.getHeapImpl().isInImageHeap(holder) || !HeapImpl.usesImageHeapCardMarking()) {
            return;
        }
        UnsignedWord header = ObjectHeaderImpl.getObjectHeaderImpl().readHeaderFromObject(holder);
        if (!ObjectHeaderImpl.hasRememberedSet(header)) {
            return;
        }
        if (ObjectHeaderImpl.isAlignedHeader(header)) {
            AlignedChunkRememberedSet.rememberOld(holder);
        } else {
            UnalignedChunkRememberedSet.clearCardBit(holder, objRef, CardTable.SEEN);
        }
    }

    // ------------------------------------------------------------------ copying

    /** Where the object lives after this pause: copied by us, by another worker, or left in place. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private Object evacuate(Pointer p, long word, Word header) {
        if (ObjectHeaderImpl.isForwardedHeader(header)) {
            return ObjectHeaderImpl.getObjectHeaderImpl().getForwardedObject(p, header);
        }
        return copy(p, word, header);
    }

    @NeverInline("One copy of the big part")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private Object copy(Pointer p, long word, Word header) {
        if (probability(SLOW_PATH_PROBABILITY, ObjectHeaderImpl.isUnalignedHeader(header))) {
            return claimUnaligned(p);
        }
        AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(p);
        Space space = HeapChunk.getSpace(chunk);
        if (probability(SLOW_PATH_PROBABILITY, space.isToSpace())) {
            return p.toObjectNonNull(); /* a chunk with a pinned object, moved as a whole */
        }

        /* Another worker may overwrite the header at any time: take hub (and array length) from what we have read. */
        scratch.writeLong(0, word);
        if (!lengthInFirstWord()) {
            scratch.writeLong(8, p.readLong(8));
        }
        Object shape = scratch.toObjectNonNull();
        UnsignedWord size = LayoutEncoding.getSizeFromObjectInlineInGC(shape, false);
        UnsignedWord copySize = size;
        boolean addHash = false;
        if (ConfigurationValues.getObjectLayout().isIdentityHashFieldOptional()) {
            if (probability(SLOW_PATH_PROBABILITY, ObjectHeaderImpl.hasIdentityHashFromAddressInline(header))) {
                addHash = true;
                copySize = LayoutEncoding.getSizeFromObjectInlineInGC(shape, true);
            }
        }

        int destination = space.getNextAgeForPromotion();
        if (complete || destination >= tenuringAge) {
            destination = 0;
        }
        Pointer memory = allocate(destination, copySize);
        if (probability(SLOW_PATH_PROBABILITY, memory.isNull())) {
            destination = 0; /* the survivors are full */
            memory = allocate(0, copySize);
        }

        UnmanagedMemoryUtil.copyLongsForward(p, memory, size);
        memory.writeLong(0, word);
        Object copy = memory.toObjectNonNull();
        if (probability(SLOW_PATH_PROBABILITY, addHash)) {
            int value = IdentityHashCodeSupport.computeHashCodeFromAddress(p.toObjectNonNull());
            int offset = LayoutEncoding.getIdentityHashOffset(copy);
            ObjectAccess.writeInt(copy, offset, value, IdentityHashCodeSupport.IDENTITY_HASHCODE_LOCATION);
            ObjectHeaderImpl.getObjectHeaderImpl().setIdentityHashInField(copy);
        }
        if (destination == 0) {
            ObjectHeaderImpl.setRememberedSetBit(copy);
        }

        long forward = ObjectHeaderImpl.getObjectHeaderImpl().getForwardHeader(copy).rawValue();
        if (probability(SLOW_PATH_PROBABILITY, !p.logicCompareAndSwapLong(0, word, forward, LocationIdentity.ANY_LOCATION))) {
            if (inHole) { /* take the memory back */
                holeTop = memory.rawValue();
            } else {
                tops[PAD + destination] = memory.rawValue();
            }
            return ObjectHeaderImpl.getObjectHeaderImpl().getForwardedObject(p);
        }

        if (destination == 0) {
            AlignedChunkRememberedSet.setFirstObjectTableForObject(chunkOfBuffer(memory.add(1)), copy, copySize);
            promotedBytes += copySize.rawValue();
        }
        copiedBytes += copySize.rawValue();
        if (probability(SLOW_PATH_PROBABILITY, FrameBorn.census)) {
            FrameBorn.noteSurvivor(chunk, p, copySize.rawValue());
        }
        if (probability(SLOW_PATH_PROBABILITY, FrameCensusTable.isOn())) {
            FrameCensusTable.count(index, FrameCensusTable.COPIED, KnownIntrinsics.readHub(copy), copySize.rawValue());
        }
        if (mayContainReferences(copy)) {
            push(memory.rawValue());
        }
        return copy;
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private Pointer allocate(int destination, UnsignedWord size) {
        inHole = false;
        if (destination == 0 && size.aboveOrEqual(alignFrom)) {
            align(size);
        }
        if (destination == 0 && holesUsable && size.belowOrEqual(holeObjects)) {
            if (holeTop + size.rawValue() <= holeEnd || nextHole()) {
                Pointer result = Word.pointer(holeTop);
                holeTop += size.rawValue();
                inHole = true;
                warm(result.rawValue(), holeTop, holeEnd);
                return result;
            }
        }
        int i = PAD + destination;
        long top = tops[i];
        long newTop = top + size.rawValue();
        if (probability(SLOW_PATH_PROBABILITY, newTop > ends[i])) {
            return allocateInNewChunk(destination, size);
        }
        tops[i] = newTop;
        warm(top, newTop, ends[i]);
        return Word.pointer(top);
    }

    /** The next object starts at a cache line: the fields that are used most are its first (tools/FieldOrder), and lie in as few lines as possible. */
    @NeverInline("A few objects")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void align(UnsignedWord size) {
        boolean hole = holesUsable && size.belowOrEqual(FrameMark.MIN_HOLE) && holeTop != 0;
        long top = hole ? holeTop : tops[PAD];
        long line = top + 63 & -64;
        if (line == top || line + size.rawValue() > (hole ? holeEnd : ends[PAD])) {
            return;
        }
        Pointer from = Word.pointer(top);
        FrameMark.fillRange(hole ? AlignedHeapChunk.getEnclosingChunkFromObjectPointer(from) : chunkOfBuffer(from.add(1)), from, Word.pointer(line));
        if (hole) {
            holeTop = line;
        } else {
            tops[PAD] = line;
        }
    }

    /**
     * The swap of the forwarding reference waits until all earlier writes have reached the cache, and the copies go to
     * memory that is in no cache: without this every object would wait for the memory.
     */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void warm(long top, long newTop, long end) {
        long ahead = copyAhead;
        if (ahead == 0) {
            return;
        }
        long line = (top + ahead & -64) + 64;
        long last = newTop + ahead;
        if (last > end) {
            last = end;
        }
        while (line <= last) {
            FramePrefetch.prefetch(Word.pointer(line));
            line += 64;
        }
    }

    /** The beginning of a new range for copies. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void warmStart(long top, long end) {
        long last = top + copyAhead;
        if (last > end) {
            last = end;
        }
        for (long line = top; line < last; line += 64) {
            FramePrefetch.prefetch(Word.pointer(line));
        }
    }

    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private Pointer allocateInNewChunk(int destination, UnsignedWord size) {
        int i = PAD + destination;
        if (tops[i] != 0) {
            Pointer top = Word.pointer(tops[i]);
            AlignedHeader full = chunkOfBuffer(top);
            if (destination == 0 && HeapChunk.asPointer(full).equal(keptChunk)) {
                keptTop = top; /* published at the end of the pause */
            } else {
                HeapChunk.setTopPointer(full, top);
            }
            tops[i] = 0;
            ends[i] = 0;
        }
        AlignedHeader chunk = FrameWorkers.requestChunk(destination, oldSpace);
        if (chunk.isNull()) {
            return Word.nullPointer();
        }
        Pointer start = AlignedHeapChunk.getObjectsStart(chunk);
        tops[i] = start.add(size).rawValue();
        ends[i] = HeapChunk.getEndPointer(chunk).rawValue();
        warmStart(start.rawValue(), ends[i]);
        return start;
    }

    /** An object with a chunk of its own is not copied: its chunk changes the space. */
    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private Object claimUnaligned(Pointer p) {
        Object obj = p.toObjectNonNull();
        UnalignedHeader chunk = UnalignedHeapChunk.getEnclosingChunk(obj);
        Space space = HeapChunk.getSpace(chunk); /* null for a moment while another worker moves it */
        if (space != null && space.isToSpace()) {
            return obj;
        }
        if (FrameWorkers.moveUnaligned(chunk, complete, tenuringAge, oldSpace) && mayContainReferences(obj)) {
            push(p.rawValue());
        }
        return obj;
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static boolean mayContainReferences(Object obj) {
        DynamicHub hub = KnownIntrinsics.readHub(obj);
        int hubType = hub.getHubType();
        return switch (hubType) {
            case HubType.PRIMITIVE_ARRAY -> false;
            case HubType.INSTANCE -> !DynamicHubSupport.hasEmptyReferenceMap(hub);
            case HubType.OBJECT_ARRAY -> ArrayLengthNode.arrayLength(obj) > 0;
            case HubType.POD_INSTANCE -> !DynamicHubSupport.hasEmptyReferenceMap(hub) || !PodReferenceMapDecoder.hasEmptyReferenceMap(obj);
            default -> true;
        };
    }

    // ------------------------------------------------------------------ scanning

    /** A root object: in a dirty card, or in a chunk with a pinned object. */
    @Override
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    public void visitObject(Object obj) {
        if (probability(SLOW_PATH_PROBABILITY, FrameCensusTable.isOn())) {
            FrameCensusTable.count(index, FrameCensusTable.LOOKED_AT, KnownIntrinsics.readHub(obj), LayoutEncoding.getSizeFromObjectInlineInGC(obj).rawValue());
        }
        if (plain) {
            scanPlain(obj);
            return;
        }
        visitParts(obj);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    private void visitParts(Object obj) {
        DynamicHub hub = KnownIntrinsics.readHub(obj);
        if (probability(SLOW_PATH_PROBABILITY, hub.isReferenceInstanceClass())) {
            discover(obj);
        }
        InteriorObjRefWalker.walkObjectInline(obj, this);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    private void scan(long task) {
        if (probability(SLOW_PATH_PROBABILITY, (task & 1) != 0)) {
            Pointer p = KnownIntrinsics.heapBase().add(Word.unsigned((task & ((1L << SLICE_SHIFT) - 1)) >>> 1 << 3));
            scanSlice(p.toObjectNonNull(), (int) (task >>> SLICE_SHIFT));
            return;
        }
        Object obj = Word.<Pointer> pointer(task).toObjectNonNull();
        if (plain) {
            scanPlain(obj);
            return;
        }
        if (KnownIntrinsics.readHub(obj).getHubType() == HubType.OBJECT_ARRAY && ArrayLengthNode.arrayLength(obj) > SLICE) {
            scanSlice(obj, 0);
        } else {
            visitParts(obj);
        }
    }

    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void scanSlice(Object array, int slice) {
        int length = ArrayLengthNode.arrayLength(array);
        int from = slice * SLICE;
        int count = length - from;
        Pointer p = Word.objectToUntrackedPointer(array);
        if (count > SLICE) {
            count = SLICE;
            long offset = p.subtract((UnsignedWord) KnownIntrinsics.heapBase()).rawValue();
            push(((long) (slice + 1) << SLICE_SHIFT) | (offset >>> 3 << 1) | 1);
        }
        DynamicHub hub = KnownIntrinsics.readHub(array);
        Pointer first = p.add(LayoutEncoding.getArrayElementOffset(hub.getLayoutEncoding(), from));
        visitObjectReferences(first, true, referenceSize(), array, count);
    }

    // ------------------------------------------------------------------ dirty cards, several at a time

    /** The objects of a range of dirty cards will be visited when some more ranges have been found. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    public void addCards(AlignedHeader chunk, Pointer start, Pointer end) {
        long mask = FrameTuning.cardQueue - 1;
        if (cardQueueEnd - cardQueueStart > mask) {
            visitOldestCards(mask);
        }
        Pointer first = AlignedChunkRememberedSet.firstObjectOf(chunk, start);
        FramePrefetch.prefetchRead(first);
        FramePrefetch.prefetchRead(start);
        FramePrefetch.prefetchRead(start.add(64));
        FramePrefetch.prefetchRead(start.add(128));
        Pointer entry = cardQueue.add(Word.unsigned((cardQueueEnd & mask) << 5));
        entry.writeWord(0, first);
        entry.writeWord(8, start);
        entry.writeWord(16, end);
        cardQueueEnd++;
    }

    @NeverInline("One copy of the big part")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void visitOldestCards(long mask) {
        Pointer entry = cardQueue.add(Word.unsigned((cardQueueStart & mask) << 5));
        cardQueueStart++;
        Pointer ptr = entry.readWord(0);
        Pointer start = entry.readWord(8);
        Pointer end = entry.readWord(16);
        if (ptr.belowThan(start)) {
            ptr = LayoutEncoding.getObjectEndInlineInGC(ptr.toObjectNonNull());
        }
        while (ptr.belowThan(end)) {
            Object obj = ptr.toObjectNonNull();
            visitObject(obj);
            ptr = LayoutEncoding.getObjectEndInlineInGC(obj);
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void emptyCardQueue() {
        long mask = FrameTuning.cardQueue - 1;
        while (cardQueueStart != cardQueueEnd) {
            visitOldestCards(mask);
        }
    }

    // ------------------------------------------------------------------ java.lang.ref

    /** Same rules as ReferenceObjectProcessing.discover, with a list per worker and a referent that may be moving. */
    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void discover(Object obj) {
        Reference<?> dr = (Reference<?>) obj;
        if (ReferenceInternals.getDiscoveredPointer(dr).isNonNull()) {
            return;
        }
        Pointer referent = ReferenceInternals.getReferentPointer(dr);
        if (referent.isNull() || HeapImpl.getHeapImpl().isInImageHeap(referent)) {
            return;
        }
        Word header = headerOf(referent.readLong(0));
        if (ObjectHeaderImpl.isForwardedHeader(header)) {
            Object target = ObjectHeaderImpl.getObjectHeaderImpl().getForwardedObject(referent, header);
            Pointer field = (Pointer) ReferenceInternals.getReferentFieldAddress(dr);
            ReferenceAccess.singleton().writeObjectAt(field, target, true);
            remember(dr, field, target);
            return;
        }
        Object target = referent.toObjectNonNull();
        if (!complete && (ObjectHeaderImpl.hasRememberedSet(header) || bornHere && FrameMark.isInOldRegion(referent))) {
            if (marking) {
                discoverOld(dr, referent);
            }
            return;
        }
        Space space = HeapChunk.getSpace(HeapChunk.getEnclosingHeapChunk(referent, header));
        if (space != null && space.isToSpace()) {
            remember(dr, (Pointer) ReferenceInternals.getReferentFieldAddress(dr), target);
            return;
        }
        if (ReferenceObjectProcessing.keepsSoftReferent(dr)) {
            visitReference((Pointer) ReferenceInternals.getReferentFieldAddress(dr), true, dr);
            return;
        }
        Reference<?> next = discovered.isNonNull() ? (Reference<?>) discovered.toObjectNonNull() : dr;
        /*
         * No write barrier here or above: it would also wipe the mark of a card in a hole that is being filled
         * (CardTable.FRESH), and others would walk into the hole. The end of the pause writes the field again.
         */
        Pointer link = Word.objectToUntrackedPointer(dr).add(Word.signed(ReferenceInternals.getNextDiscoveredFieldOffset()));
        ReferenceAccess.singleton().writeObjectAt(link, next, true);
        discovered = Word.objectToUntrackedPointer(dr);
    }

    /** While marking: a reference to an old object, which is cleared when nothing else refers to it at the end. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void discoverOld(Reference<?> dr, Pointer referent) {
        if (fullImage) {
            rememberFromImage(dr, (Pointer) ReferenceInternals.getReferentFieldAddress(dr));
        }
        if (FrameMark.isLive(referent)) {
            return;
        }
        if (ReferenceObjectProcessing.keepsSoftReferent(dr)) {
            markOld(referent);
            return;
        }
        boolean old = ObjectHeaderImpl.hasRememberedSet(ObjectHeaderImpl.getObjectHeaderImpl().readHeaderFromObject(dr));
        (old ? weakOld : weakYoung).add(Word.objectToUntrackedPointer(dr).rawValue());
    }

    // ------------------------------------------------------------------ work

    /** Everything a worker does in a pause: its share of the roots, then copies until nobody has any left. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    void work() {
        arrived = System.nanoTime();
        if (index == 0 && FrameStops.ownerRests() && !complete) {
            int step = 0;
            while (!FrameWorkers.othersHaveCome() && step < 5000) {
                step++;
                PauseNode.pause();
            }
            if (FrameWorkers.othersHaveCome()) {
                drain(); /* what the stacks led to */
                rootsDone = System.nanoTime();
                do {
                    drain();
                } while (takeFrom(this));
                FrameWorkers.enterIdle();
                step = 0;
                while (!FrameWorkers.closeIfAllIdle()) {
                    FrameThreads.await(step++);
                }
                return;
            }
        }
        scanClaimedRoots();
        rootsDone = System.nanoTime();
        while (true) {
            drain();
            if (takeFrom(this) || steal()) {
                continue;
            }
            long from = System.nanoTime();
            boolean done = idleUntilDone();
            idle += System.nanoTime() - from;
            if (done) {
                return;
            }
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void scanClaimedRoots() {
        IsolateThread thread = FrameWorkers.claimThread();
        while (thread.isNonNull()) {
            if (thread.notEqual(FrameWorkers.collectingThread())) {
                GCImpl.walkStackOf(thread, Word.nullPointer(), this);
            }
            VMThreadLocalSupport.singleton().walk(thread, this);
            drain();
            thread = FrameWorkers.claimThread();
        }
        AlignedHeader pinned = FrameWorkers.claimPinnedChunk();
        while (pinned.isNonNull()) {
            if ((HeapChunk.asPointer(pinned).rawValue() & 1) != 0) {
                scanBornChunk((AlignedHeader) HeapChunk.asPointer(pinned).subtract(1));
                drain();
                pinned = FrameWorkers.claimPinnedChunk();
                continue;
            }
            Pointer p = AlignedHeapChunk.getObjectsStart(pinned);
            Pointer top = HeapChunk.getTopPointer(pinned);
            while (p.belowThan(top)) {
                Object obj = p.toObjectNonNull();
                visitObject(obj);
                p = LayoutEncoding.getObjectEndInlineInGC(obj);
            }
            drain();
            pinned = FrameWorkers.claimPinnedChunk();
        }
        if (FrameWorkers.regions() != 0) {
            scanRegions();
        }
        for (int list = 0; list < FrameWorkers.lists(); list++) {
            boolean old = FrameWorkers.isOldList(list);
            /* Of the image heap, a complete collection and the start of a marking want every reference to the heap. */
            int mask = !old && fullImage ? CardTable.CLEAN_ENTRY : CardTable.NO_YOUNG;
            if (FrameWorkers.isAlignedList(list)) {
                AlignedHeader chunk = (AlignedHeader) FrameWorkers.claimChunk(list);
                while (chunk.isNonNull()) {
                    long walked = (FrameC.BUILT && inC && old && !FrameMark.isUnswept(chunk) ? cardsInC(chunk) : FrameTuning.cardQueue != 0 && old ? AlignedChunkRememberedSet.walkCardsAhead(chunk, this, mask) : AlignedChunkRememberedSet.walkCards(chunk, this, mask, mask, old)) /
                                    AlignedChunkRememberedSet.CARD;
                    if (old) {
                        scannedCards += walked;
                    } else {
                        imageCards += walked;
                    }
                    drain();
                    chunk = (AlignedHeader) FrameWorkers.claimChunk(list);
                }
                emptyCardQueue();
                drain();
            } else {
                UnalignedHeader chunk = (UnalignedHeader) FrameWorkers.claimChunk(list);
                while (chunk.isNonNull()) {
                    if (!old || !FrameMark.isDead(chunk)) {
                        UnalignedChunkRememberedSet.walkCards(chunk, this, mask, mask);
                        drain();
                    }
                    chunk = (UnalignedHeader) FrameWorkers.claimChunk(list);
                }
            }
        }
    }

    /** A chunk that became old where it is: its objects get what old objects have, and are roots. */
    @NeverInline("Rare")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void scanBornChunk(AlignedHeader chunk) {
        Pointer p = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer top = HeapChunk.getTopPointer(chunk);
        AlignedChunkRememberedSet.initializeForBorn(chunk);
        promotedBytes += top.subtract(p).rawValue();
        while (p.belowThan(top)) {
            Object obj = p.toObjectNonNull();
            UnsignedWord size = LayoutEncoding.getSizeFromObjectInlineInGC(obj);
            AlignedChunkRememberedSet.setFirstObjectTableForObject(chunk, obj, size);
            ObjectHeaderImpl.setRememberedSetBit(obj);
            FramePrefetch.prefetch(p.add(size).add(256));
            visitObject(obj);
            p = p.add(size);
        }
    }

    /** A large pinned object, before the others are let in. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    void addRoot(Pointer object) {
        if (mayContainReferences(object.toObjectNonNull())) {
            push(object.rawValue());
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void drain() {
        if (FrameC.BUILT && inC) {
            drainInC();
            return;
        }
        int n = 0;
        do {
            while (stackSize > 0) {
                stackSize--;
                scan(stack.readLong(Word.unsigned(stackSize << 3)));
                if ((++n & FrameTuning.shareMask) == 0 && stackSize > FrameTuning.shareAbove && FrameWorkers.someoneIsIdle()) {
                    publish();
                }
            }
            emptyQueue();
            if (claims != 0) {
                copyClaimed();
            }
        } while (stackSize > 0);
    }

    // ------------------------------------------------------------------ the loop in C

    @AlwaysInline("Two callers")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void toC() {
        Pointer c = context;
        c.writeLong(FrameC.HOLE_TOP, holeTop);
        c.writeLong(FrameC.HOLE_END, holeEnd);
        c.writeLong(FrameC.TOP, tops[PAD]);
        c.writeLong(FrameC.END, ends[PAD]);
        c.writeLong(FrameC.HOLES, holesUsable ? 1 : 0);
        c.writeWord(FrameC.STACK, stack);
        c.writeLong(FrameC.STACK_SIZE, stackSize);
        c.writeLong(FrameC.STACK_CAPACITY, stackCapacity);
        c.writeLong(FrameC.COPIED, 0);
    }

    /** What the C code has left to do here: slots whose object is rare or found no room, and objects with rules of their own. */
    @AlwaysInline("Two callers")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void fromC(int why) {
        Pointer c = context;
        holeTop = c.readLong(FrameC.HOLE_TOP);
        tops[PAD] = c.readLong(FrameC.TOP);
        stackSize = c.readLong(FrameC.STACK_SIZE);
        long bytes = c.readLong(FrameC.COPIED);
        copiedBytes += bytes;
        promotedBytes += bytes;
        long n = c.readLong(FrameC.SLOW_COUNT);
        c.writeLong(FrameC.SLOW_COUNT, 0);
        Pointer list = c.readWord(FrameC.SLOW);
        for (long i = 0; i < n; i++) {
            long entry = list.readLong(Word.unsigned(i << 3));
            if ((entry & 1) != 0) {
                visitOther(Word.<Pointer> pointer(entry - 1).toObjectNonNull());
            } else {
                plainReferences(Word.pointer(entry), 1);
            }
        }
        if (why == FrameC.SHARE) {
            publish();
        } else if (why == FrameC.GROW) {
            growStack();
        }
    }

    @NeverInline("A phase of its own")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void drainInC() {
        int why;
        do {
            toC();
            why = FrameC.run(context);
            fromC(why);
        } while (why != FrameC.DONE || stackSize > 0);
    }

    @NeverInline("A phase of its own")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private long cardsInC(AlignedHeader chunk) {
        Pointer c = context;
        c.writeWord(FrameC.CHUNK, HeapChunk.asPointer(chunk));
        c.writeWord(FrameC.LIMIT, HeapChunk.getTopPointer(chunk));
        c.writeLong(FrameC.KEPT, FrameWorkers.isKept(chunk) ? 1 : 0);
        c.writeLong(FrameC.RUN, -1);
        c.writeLong(FrameC.WALKED, 0);
        int why;
        do {
            toC();
            why = FrameC.cards(c);
            fromC(why);
        } while (why != FrameC.DONE);
        return c.readLong(FrameC.WALKED);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private void push(long task) {
        if (probability(SLOW_PATH_PROBABILITY, stackSize == stackCapacity)) {
            growStack();
        }
        stack.writeLong(Word.unsigned(stackSize << 3), task);
        stackSize++;
    }

    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void growStack() {
        stackCapacity *= 2;
        stack = UntrackedNullableNativeMemory.realloc(stack, Word.unsigned(stackCapacity * 8));
        VMError.guarantee(stack.isNonNull(), "frame GC: no memory for the stack of a worker");
    }

    /** The oldest half of the stack (the biggest pieces of work) where the others can take it. */
    @NeverInline("Slow path")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private void publish() {
        if (shared.readLong(PUBLIC_COUNT, LocationIdentity.ANY_LOCATION) != 0 || !tryLock(shared)) {
            return;
        }
        if (shared.readLong(PUBLIC_COUNT, LocationIdentity.ANY_LOCATION) == 0) {
            long n = stackSize / 2;
            if (n > PUBLIC_MAX) {
                n = PUBLIC_MAX;
            }
            UnsignedWord bytes = Word.unsigned(n << 3);
            UnmanagedMemoryUtil.copyLongsForward(stack, shared.add(PUBLIC_ENTRIES), bytes);
            /* Fill the gap from the top: the order does not matter. */
            long rest = stackSize - n;
            long move = rest < n ? rest : n;
            UnmanagedMemoryUtil.copyLongsForward(stack.add(Word.unsigned((stackSize - move) << 3)), stack, Word.unsigned(move << 3));
            stackSize = rest;
            shared.writeLong(PUBLIC_COUNT, n, LocationIdentity.ANY_LOCATION);
        }
        unlock(shared);
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private boolean takeFrom(Worker other) {
        Pointer from = other.shared;
        if (from.readLong(PUBLIC_COUNT, LocationIdentity.ANY_LOCATION) == 0) {
            return false;
        }
        if (!tryLock(from)) {
            return false;
        }
        long n = from.readLong(PUBLIC_COUNT, LocationIdentity.ANY_LOCATION);
        boolean some = n != 0;
        if (some) {
            long take = other == this ? n : (n + 1) / 2;
            long left = n - take;
            /* Our own stack is empty here and never smaller than the public part. */
            UnmanagedMemoryUtil.copyLongsForward(from.add(PUBLIC_ENTRIES).add(Word.unsigned(left << 3)), stack, Word.unsigned(take << 3));
            stackSize = take;
            from.writeLong(PUBLIC_COUNT, left, LocationIdentity.ANY_LOCATION);
        }
        unlock(from);
        return some;
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private boolean steal() {
        int n = FrameWorkers.workers();
        for (int i = 1; i < n; i++) {
            if (takeFrom(FrameWorkers.worker((index + i) % n))) {
                return true;
            }
        }
        return false;
    }

    /** True when the pause's work is done, false when there may be work again. */
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private boolean idleUntilDone() {
        FrameWorkers.enterIdle();
        int step = 0;
        while (true) {
            if (FrameWorkers.closeIfAllIdle()) {
                return true;
            }
            if (someoneOffersWork() && FrameWorkers.leaveIdle()) {
                return false;
            }
            if (com.oracle.svm.core.SubstrateGCOptions.VerifyHeap.getValue() && index == 0) {
                FrameMark.checkBroken();
            }
            FrameThreads.await(step++);
        }
    }

    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    private static boolean someoneOffersWork() {
        int n = FrameWorkers.workers();
        for (int i = 0; i < n; i++) {
            if (FrameWorkers.worker(i).shared.readLong(PUBLIC_COUNT, LocationIdentity.ANY_LOCATION) != 0) {
                return true;
            }
        }
        return false;
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static boolean tryLock(Pointer lock) {
        return lock.logicCompareAndSwapLong(PUBLIC_LOCK, 0, 1, LocationIdentity.ANY_LOCATION);
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static void unlock(Pointer lock) {
        MembarNode.memoryBarrier(MembarNode.FenceKind.STORE_RELEASE);
        lock.writeLong(PUBLIC_LOCK, 0, LocationIdentity.ANY_LOCATION);
    }
}
