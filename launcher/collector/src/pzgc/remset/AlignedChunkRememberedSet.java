/*
 * Copyright (c) 2021, 2021, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */
package pzgc.remset; // changed by the PZ Optimization project, 2026: see README.md

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.SLOW_PATH_PROBABILITY;
import static jdk.graal.compiler.nodes.extended.BranchProbabilityNode.probability;

import java.util.List;

import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;
import org.graalvm.nativeimage.c.struct.SizeOf;
import org.graalvm.word.LocationIdentity;
import com.oracle.svm.core.UnmanagedMemoryUtil;
import org.graalvm.word.Pointer;
import org.graalvm.word.UnsignedWord;

import com.oracle.svm.core.AlwaysInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.config.ConfigurationValues;
import pzgc.AlignedHeapChunk;
import pzgc.FrameMark;
import pzgc.FrameWorkers;
import pzgc.AlignedHeapChunk.AlignedHeader;
import pzgc.HeapChunk;
import pzgc.HeapParameters;
import pzgc.ObjectHeaderImpl;
import pzgc.SerialGCOptions;
import pzgc.compacting.ObjectMoveInfo;
import pzgc.graal.ForcedSerialPostWriteBarrier;
import com.oracle.svm.core.heap.UninterruptibleObjectVisitor;
import com.oracle.svm.core.hub.LayoutEncoding;
import com.oracle.svm.core.image.ImageHeapObject;
import com.oracle.svm.core.util.HostedByteBufferPointer;
import com.oracle.svm.core.util.PointerUtils;
import com.oracle.svm.core.util.UnsignedUtils;

import jdk.graal.compiler.api.replacements.Fold;
import jdk.graal.compiler.nodes.memory.address.OffsetAddressNode;
import jdk.graal.compiler.replacements.nodes.AssertionNode;
import jdk.graal.compiler.word.Word;

public final class AlignedChunkRememberedSet {
    private AlignedChunkRememberedSet() {
    }

    @Fold
    public static int wordSize() {
        return ConfigurationValues.getTarget().wordSize;
    }

    @Fold
    static UnsignedWord getHeaderSize() {
        UnsignedWord headerSize = getMarkBitsStartOffset().add(getMarkBitsSize());
        if (SerialGCOptions.useCompactingOldGen()) {
            // Compaction needs room for a ObjectMoveInfo structure before the first object.
            headerSize = headerSize.add(ObjectMoveInfo.getSize());
        }
        UnsignedWord alignment = Word.unsigned(ConfigurationValues.getObjectLayout().getAlignment());
        return UnsignedUtils.roundUp(headerSize, alignment);
    }

    @Platforms(Platform.HOSTED_ONLY.class)
    static void enableRememberedSet(HostedByteBufferPointer chunk, int chunkPosition, List<ImageHeapObject> objects) {
        // Completely clean the card table and the first object table.
        CardTable.cleanTable(getCardTableStart(chunk), getCardTableSize());
        FirstObjectTable.initializeTable(getFirstObjectTableStart(chunk), getFirstObjectTableSize());

        Pointer fotStart = getFirstObjectTableStart(chunk);
        UnsignedWord objectsStartOffset = AlignedHeapChunk.getObjectsStartOffset();
        for (ImageHeapObject obj : objects) {
            long offsetWithinChunk = obj.getOffset() - chunkPosition;
            assert offsetWithinChunk > 0 && Word.unsigned(offsetWithinChunk).aboveOrEqual(objectsStartOffset);

            UnsignedWord startOffset = Word.unsigned(offsetWithinChunk).subtract(objectsStartOffset);
            UnsignedWord endOffset = startOffset.add(Word.unsigned(obj.getSize()));
            FirstObjectTable.setTableForObject(fotStart, startOffset, endOffset);
            // The remembered set bit in the header will be set by the code that writes the objects.
        }
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    static void enableRememberedSetForObject(AlignedHeader chunk, Object obj, UnsignedWord objSize) {
        Pointer fotStart = getFirstObjectTableStart(chunk);
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);

        Word objPtr = Word.objectToUntrackedPointer(obj);
        UnsignedWord startOffset = objPtr.subtract(objectsStart);
        UnsignedWord endOffset = startOffset.add(objSize);

        FirstObjectTable.setTableForObject(fotStart, startOffset, endOffset);
        ObjectHeaderImpl.setRememberedSetBit(obj);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void setFirstObjectTableForObject(AlignedHeader chunk, Object obj, UnsignedWord objSize) {
        UnsignedWord startOffset = Word.objectToUntrackedPointer(obj).subtract(AlignedHeapChunk.getObjectsStart(chunk));
        FirstObjectTable.setTableForObject(getFirstObjectTableStart(chunk), startOffset, startOffset.add(objSize));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    static void enableRememberedSet(AlignedHeader chunk) {
        // Completely clean the card table and the first object table as further objects may be
        // added later on to this chunk.
        CardTable.cleanTable(getCardTableStart(chunk), getCardTableSize());
        FirstObjectTable.initializeTable(getFirstObjectTableStart(chunk), getFirstObjectTableSize());

        Pointer offset = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer top = HeapChunk.getTopPointer(chunk);
        while (offset.belowThan(top)) {
            Object obj = offset.toObjectNonNull();
            UnsignedWord objSize = LayoutEncoding.getSizeFromObjectInGC(obj);
            enableRememberedSetForObject(chunk, obj, objSize);
            offset = offset.add(objSize);
        }
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void initializeForBorn(AlignedHeader chunk) {
        CardTable.cleanTable(getCardTableStart(chunk), getCardTableSize());
        FirstObjectTable.initializeTable(getFirstObjectTableStart(chunk), getFirstObjectTableSize());
    }

    /** The cards of a new chunk are not in use: the census writes there whose memory it is. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static Pointer cardAddress(AlignedHeader chunk, Pointer p) {
        return getCardTableStart(chunk).add(CardTable.memoryOffsetToIndex(p.subtract(AlignedHeapChunk.getObjectsStart(chunk))));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    static void clearRememberedSet(AlignedHeader chunk) {
        CardTable.cleanTable(getCardTableStart(chunk), getCardTableSize());
    }

    /**
     * Dirty the card corresponding to the given Object. This has to be fast, because it is used by
     * the post-write barrier.
     */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void dirtyCardForObject(Object object, boolean verifyOnly) {
        Pointer objectPointer = Word.objectToUntrackedPointer(object);
        AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(objectPointer);
        Pointer cardTableStart = getCardTableStart(chunk);
        UnsignedWord index = getObjectIndex(chunk, objectPointer);
        if (verifyOnly) {
            AssertionNode.assertion(false, CardTable.isDirty(cardTableStart, index), "card must be dirty", "", "", 0L, 0L);
        } else {
            CardTable.setDirty(cardTableStart, index);
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static void dirtyAllReferencesOf(Object obj) {
        ForcedSerialPostWriteBarrier.force(OffsetAddressNode.address(obj, 0), false);
    }

    /** Bytes of heap for each card. */
    public static final int CARD = CardTable.BYTES_COVERED_BY_ENTRY;

    /**
     * Visits the objects of the cards that do not have all bits of the mask, and sets the bits of {@code set} there.
     * Cards are read from the top, so that new objects at the end of the chunk do not matter; cards of a hole that a
     * worker is filling in this pause are left out.
     */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    public static long walkCards(AlignedHeader chunk, UninterruptibleObjectVisitor visitor, int mask, int set, boolean old) {
        boolean unswept = old && FrameMark.isUnswept(chunk);
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer objectsLimit = HeapChunk.getTopPointer(chunk);
        Pointer cardTableStart = getCardTableStart(chunk);
        Pointer cardTableLimit = cardTableStart.add(CardTable.tableSizeForMemorySize(objectsLimit.subtract(objectsStart)));
        long maskWord = CardTable.wordOf(mask);

        long walked = 0;
        Pointer dirtyHeapStart = objectsLimit;
        Pointer dirtyHeapEnd = objectsLimit;
        Pointer lastCard = cardTableLimit.subtract(1);
        Pointer cardPos = lastCard;
        Pointer heapPos = CardTable.cardToHeapAddress(cardTableStart, cardPos, objectsStart);
        while (cardPos.aboveOrEqual(cardTableStart)) {
            byte card = cardPos.readByte(0);
            if ((card & mask) != mask && (card & CardTable.FRESH) == 0) {
                /* The last card may also cover objects that a worker is adding to the chunk right now. */
                if (set != 0 && !(cardPos.equal(lastCard) && FrameWorkers.isKept(chunk))) {
                    cardPos.writeByte(0, (byte) (card | set));
                }
                dirtyHeapStart = heapPos;
            } else {
                if (dirtyHeapStart.belowThan(dirtyHeapEnd)) {
                    walked += dirtyHeapEnd.subtract(dirtyHeapStart).rawValue();
                    walkObjects(chunk, dirtyHeapStart, dirtyHeapEnd, visitor, unswept);
                }
                if (PointerUtils.isAMultiple(cardPos, Word.unsigned(wordSize()))) {
                    /* Fast forward through a range of clean cards. */
                    cardPos = cardPos.subtract(wordSize());
                    while (cardPos.aboveOrEqual(cardTableStart) && (cardPos.readLong(0) & maskWord) == maskWord) {
                        cardPos = cardPos.subtract(wordSize());
                    }
                    cardPos = cardPos.add(wordSize());
                    heapPos = CardTable.cardToHeapAddress(cardTableStart, cardPos, objectsStart);
                }
                dirtyHeapEnd = heapPos;
                dirtyHeapStart = heapPos;
            }
            cardPos = cardPos.subtract(1);
            heapPos = heapPos.subtract(CardTable.BYTES_COVERED_BY_ENTRY);
        }
        if (dirtyHeapStart.belowThan(dirtyHeapEnd)) {
            walked += dirtyHeapEnd.subtract(dirtyHeapStart).rawValue();
            walkObjects(chunk, dirtyHeapStart, dirtyHeapEnd, visitor, unswept);
        }
        return walked;
    }

    /** The header and the cards of a chunk that will be looked at soon. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void prefetchCards(Pointer chunk) {
        pzgc.FramePrefetch.prefetchRead(chunk);
        long at = getCardTableStartOffset().rawValue();
        long end = at + getCardTableSize().rawValue();
        for (; at < end; at += 64) {
            pzgc.FramePrefetch.prefetchRead(chunk.add(Word.unsigned(at)));
        }
    }

    @Fold
    public static long cardTableOffset() {
        return getCardTableStartOffset().rawValue();
    }

    @Fold
    public static long firstObjectTableOffset() {
        return getFirstObjectTableStartOffset().rawValue();
    }

    /** The object that covers the first byte of a card. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static Pointer firstObjectOf(AlignedHeader chunk, Pointer card) {
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        return FirstObjectTable.getFirstObject(getFirstObjectTableStart(chunk), objectsStart, CardTable.memoryOffsetToIndex(card.subtract(objectsStart)));
    }

    /** The same as {@link #walkCards} for old objects, but the worker looks at the objects some cards later: they are on their way from the memory meanwhile. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    public static long walkCardsAhead(AlignedHeader chunk, pzgc.Worker worker, int mask) {
        if (FrameMark.isUnswept(chunk)) {
            return walkCards(chunk, worker, mask, mask, true);
        }
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer objectsLimit = HeapChunk.getTopPointer(chunk);
        Pointer table = getCardTableStart(chunk);
        long cards = CardTable.tableSizeForMemorySize(objectsLimit.subtract(objectsStart)).rawValue();
        long maskWord = CardTable.wordOf(mask);
        long walked = 0;
        long i = 0;
        while (i < cards) {
            /* 8 cards at once. Beyond the last card there are clean ones or, in the last word, the first object table. */
            if ((i & 7) == 0) {
                long word = table.readLong(Word.unsigned(i));
                long clean = (word & maskWord) ^ maskWord;
                if (clean == 0) {
                    i += 8;
                    continue;
                }
                i += Long.numberOfTrailingZeros(clean) >>> 3;
                if (i >= cards) {
                    break;
                }
            }
            byte card = table.readByte(Word.unsigned(i));
            if ((card & mask) == mask || (card & CardTable.FRESH) != 0) {
                i++;
                continue;
            }
            long from = i;
            do {
                if (!(i == cards - 1 && FrameWorkers.isKept(chunk))) {
                    table.writeByte(Word.unsigned(i), (byte) (card | mask));
                }
                i++;
                if (i >= cards) {
                    break;
                }
                card = table.readByte(Word.unsigned(i));
            } while ((card & mask) != mask && (card & CardTable.FRESH) == 0);
            Pointer start = objectsStart.add(Word.unsigned(from * CARD));
            Pointer end = objectsStart.add(Word.unsigned(i * CARD));
            if (end.aboveThan(objectsLimit)) {
                end = objectsLimit;
            }
            walked += (i - from) * CARD;
            worker.addCards(chunk, start, end);
        }
        return walked;
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Forced inlining (StoredContinuation objects must not move).", callerMustBe = true)
    private static void walkObjects(AlignedHeader chunk, Pointer start, Pointer end, UninterruptibleObjectVisitor visitor, boolean unswept) {
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer from = start;
        if (probability(SLOW_PATH_PROBABILITY, unswept)) {
            /* The marker may be writing over dead objects at this moment: only the marked ones may be touched. */
            Pointer limit = chunk.getMarkLimit();
            if (from.belowThan(limit)) {
                Pointer markedEnd = end.belowThan(limit) ? end : limit;
                Pointer p = nextMarked(chunk, from, markedEnd);
                while (p.belowThan(markedEnd)) {
                    visitor.visitObject(p.toObjectNonNull());
                    p = nextMarked(chunk, p.add(8), markedEnd);
                }
                from = limit;
                Pointer q = from;
                while (q.belowThan(end)) {
                    Object obj = q.toObjectNonNull();
                    visitor.visitObject(obj);
                    q = LayoutEncoding.getObjectEndInlineInGC(obj);
                }
                return;
            }
        }
        UnsignedWord index = CardTable.memoryOffsetToIndex(from.subtract(objectsStart));
        Pointer ptr = FirstObjectTable.getFirstObjectImprecise(getFirstObjectTableStart(chunk), objectsStart, index);
        Pointer first = ptr;
        while (ptr.belowThan(end)) {
            if (com.oracle.svm.core.SubstrateGCOptions.VerifyHeap.getValue() && !com.oracle.svm.core.heap.Heap.getHeap().getObjectHeader().pointsToObjectHeader(ptr)) {
                FrameMark.report(chunk, start, end, first, ptr);
            }
            Object obj = ptr.toObjectNonNull();
            visitor.visitObject(obj);
            ptr = LayoutEncoding.getObjectEndInlineInGC(obj);
        }
    }

    /** Before a worker fills a hole: nobody else looks at its cards in this pause. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void setFresh(AlignedHeader chunk, Pointer start, Pointer end) {
        UnsignedWord index = CardTable.memoryOffsetToIndex(start.subtract(AlignedHeapChunk.getObjectsStart(chunk)));
        UnmanagedMemoryUtil.fill(getCardTableStart(chunk).add(index), CardTable.memoryOffsetToIndex(end.subtract(start)), (byte) (CardTable.CLEAN_ENTRY | CardTable.FRESH));
    }

    /** After the pause: the cards count like all others. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void clearFresh(AlignedHeader chunk, Pointer start, Pointer end) {
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer card = getCardTableStart(chunk).add(CardTable.memoryOffsetToIndex(start.subtract(objectsStart)));
        Pointer last = getCardTableStart(chunk).add(CardTable.memoryOffsetToIndex(end.subtract(1).subtract(objectsStart)));
        while (card.belowOrEqual(last)) {
            card.writeByte(0, (byte) (card.readByte(0) & CardTable.CLEAN_ENTRY));
            card = card.add(1);
        }
    }

    /** The next card boundary at or after a position. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static Pointer cardUp(AlignedHeader chunk, Pointer p) {
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        return objectsStart.add(Word.unsigned((p.subtract(objectsStart).rawValue() + CARD - 1) / CARD * CARD));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static Pointer cardDown(AlignedHeader chunk, Pointer p) {
        Pointer objectsStart = AlignedHeapChunk.getObjectsStart(chunk);
        return objectsStart.add(Word.unsigned(p.subtract(objectsStart).rawValue() / CARD * CARD));
    }

    /** A worker found a reference to a young object: the card must be looked at in the next pause. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static boolean rememberYoung(Object object) {
        return clearCardBit(object, CardTable.NO_YOUNG);
    }

    /** For objects in the image heap: there is a reference to an object of the old generation. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void rememberOld(Object object) {
        clearCardBit(object, CardTable.SEEN);
    }

    /** Marks a free range (whole cards) as clean. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void cleanCards(AlignedHeader chunk, Pointer start, UnsignedWord size) {
        UnsignedWord index = CardTable.memoryOffsetToIndex(start.subtract(AlignedHeapChunk.getObjectsStart(chunk)));
        CardTable.cleanTable(getCardTableStart(chunk).add(index), CardTable.memoryOffsetToIndex(size));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static boolean clearCardBit(Object object, int bit) {
        Pointer objectPointer = Word.objectToUntrackedPointer(object);
        AlignedHeader chunk = AlignedHeapChunk.getEnclosingChunkFromObjectPointer(objectPointer);
        return CardTable.clearBit(getCardTableStart(chunk), getObjectIndex(chunk, objectPointer), bit);
    }

    // ------------------------------------------------------------------ mark bits: one for every 8 bytes of the chunk

    @Fold
    static UnsignedWord getMarkBitsStartOffset() {
        return UnsignedUtils.roundUp(getFirstObjectTableLimitOffset(), Word.unsigned(64));
    }

    @Fold
    static UnsignedWord getMarkBitsSize() {
        return HeapParameters.getAlignedHeapChunkSize().unsignedDivide(64);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    private static Pointer markWord(AlignedHeader chunk, Pointer object) {
        UnsignedWord offset = object.subtract(HeapChunk.asPointer(chunk));
        return HeapChunk.asPointer(chunk).add(getMarkBitsStartOffset()).add(offset.unsignedShiftRight(9).shiftLeft(3));
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    private static long markBit(AlignedHeader chunk, Pointer object) {
        return 1L << (object.subtract(HeapChunk.asPointer(chunk)).rawValue() >>> 3 & 63);
    }

    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static boolean isMarked(AlignedHeader chunk, Pointer object) {
        return (markWord(chunk, object).readLong(0) & markBit(chunk, object)) != 0;
    }

    /** True when this call set the bit. */
    @AlwaysInline("GC performance")
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static boolean mark(AlignedHeader chunk, Pointer object, boolean parallel) {
        Pointer word = markWord(chunk, object);
        long bit = markBit(chunk, object);
        while (true) {
            long old = word.readLong(0, LocationIdentity.ANY_LOCATION);
            if ((old & bit) != 0) {
                return false;
            }
            if (!parallel) {
                word.writeLong(0, old | bit, LocationIdentity.ANY_LOCATION);
                return true;
            }
            if (word.logicCompareAndSwapLong(0, old, old | bit, LocationIdentity.ANY_LOCATION)) {
                return true;
            }
        }
    }

    /** The first marked object at or after a position, or the limit. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static Pointer nextMarked(AlignedHeader chunk, Pointer from, Pointer limit) {
        Pointer base = HeapChunk.asPointer(chunk);
        long index = from.subtract(base).rawValue() >>> 3;
        long end = limit.subtract(base).rawValue() >>> 3;
        Pointer bits = base.add(getMarkBitsStartOffset());
        while (index < end) {
            long word = bits.readLong(Word.unsigned(index >>> 6 << 3)) >>> (index & 63);
            if (word != 0) {
                index += Long.numberOfTrailingZeros(word);
                return index < end ? base.add(Word.unsigned(index << 3)) : limit;
            }
            index = (index | 63) + 1;
        }
        return limit;
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static void clearMarks(AlignedHeader chunk) {
        UnmanagedMemoryUtil.fill(HeapChunk.asPointer(chunk).add(getMarkBitsStartOffset()), getMarkBitsSize(), (byte) 0);
    }

    @Uninterruptible(reason = "Only for checks: the process ends after this.", calleeMustBe = false)
    public static void dumpCards(com.oracle.svm.core.log.Log log, AlignedHeader chunk, Pointer from, Pointer to) {
        Pointer start = AlignedHeapChunk.getObjectsStart(chunk);
        for (Pointer p = from; p.belowThan(to); p = p.add(CARD)) {
            if (p.aboveOrEqual(start) && p.belowThan(HeapChunk.getEndPointer(chunk))) {
                UnsignedWord index = CardTable.memoryOffsetToIndex(p.subtract(start));
                log.string("  card ").zhex(p).string(" ").signed(getCardTableStart(chunk).readByte(index)).string(" first object ").signed(getFirstObjectTableStart(chunk).readByte(index)).newline();
            }
        }
    }

    /** For a failed check: every object around the first wrong entry. */
    private static void describe(AlignedHeader chunk) {
        Pointer start = AlignedHeapChunk.getObjectsStart(chunk);
        Pointer top = HeapChunk.getTopPointer(chunk);
        com.oracle.svm.core.log.Log log = com.oracle.svm.core.log.Log.log();
        log.string("chunk ").zhex(HeapChunk.asPointer(chunk)).string(" state ").signed(FrameMark.state(chunk)).string(" limit ").zhex(chunk.getMarkLimit()).string(" swept ").signed(chunk.getSweptCycle())
                        .string(" cycle ").signed(FrameMark.cycle()).string(" top ").zhex(top).newline();
        Pointer p = start;
        int wrong = -1;
        int n = 0;
        while (p.belowThan(top)) {
            Pointer end = LayoutEncoding.getObjectEndInGC(p.toObjectNonNull());
            Pointer card = cardUp(chunk, p);
            if (card.belowThan(end)) {
                UnsignedWord index = CardTable.memoryOffsetToIndex(card.subtract(start));
                if (FirstObjectTable.getFirstObject(getFirstObjectTableStart(chunk), start, index).notEqual(p) && wrong < 0) {
                    wrong = n;
                }
            }
            p = end;
            n++;
        }
        p = start;
        n = 0;
        while (p.belowThan(top)) {
            Pointer end = LayoutEncoding.getObjectEndInGC(p.toObjectNonNull());
            if (n > wrong - 8 && n < wrong + 8) {
                UnsignedWord index = CardTable.memoryOffsetToIndex(cardUp(chunk, p).subtract(start));
                log.string("  ").zhex(p).string(" size ").unsigned(end.subtract(p)).string(isMarked(chunk, p) ? " marked " : " ").string(p.toObjectNonNull().getClass().getName())
                                .string(" entry ").signed(getFirstObjectTableStart(chunk).add(index).readByte(0)).string(n == wrong ? " <--" : "").newline();
            }
            p = end;
            n++;
        }
    }

    static boolean verify(AlignedHeader chunk) {
        if (HeapChunk.getSpace(chunk) != null && FrameMark.isUnswept(chunk)) {
            return true; /* nothing alive, waiting to be freed */
        }
        boolean success = true;
        success &= CardTable.verify(getCardTableStart(chunk), getCardTableEnd(chunk), AlignedHeapChunk.getObjectsStart(chunk), HeapChunk.getTopPointer(chunk));
        if (!FirstObjectTable.verify(getFirstObjectTableStart(chunk), AlignedHeapChunk.getObjectsStart(chunk), HeapChunk.getTopPointer(chunk))) {
            success = false;
            describe(chunk);
        }
        return success;
    }

    static boolean usePreciseCardMarking() {
        return false;
    }

    /** Return the index of an object within the tables of a chunk. */
    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    private static UnsignedWord getObjectIndex(AlignedHeader chunk, Pointer objectPointer) {
        UnsignedWord offset = AlignedHeapChunk.getObjectOffset(chunk, objectPointer);
        return CardTable.memoryOffsetToIndex(offset);
    }

    @Fold
    static UnsignedWord getStructSize() {
        return Word.unsigned(SizeOf.get(AlignedHeader.class));
    }

    @Fold
    static UnsignedWord getCardTableSize() {
        // We conservatively compute the size as a fraction of the size of the entire chunk.
        UnsignedWord structSize = getStructSize();
        UnsignedWord available = HeapParameters.getAlignedHeapChunkSize().subtract(structSize);
        UnsignedWord requiredSize = CardTable.tableSizeForMemorySize(available);
        UnsignedWord alignment = Word.unsigned(ConfigurationValues.getObjectLayout().getAlignment());
        return UnsignedUtils.roundUp(requiredSize, alignment);
    }

    @Fold
    public static UnsignedWord getFirstObjectTableSize() {
        return getCardTableSize();
    }

    @Fold
    static UnsignedWord getFirstObjectTableStartOffset() {
        UnsignedWord cardTableLimit = getCardTableLimitOffset();
        UnsignedWord alignment = Word.unsigned(ConfigurationValues.getObjectLayout().getAlignment());
        return UnsignedUtils.roundUp(cardTableLimit, alignment);
    }

    @Fold
    static UnsignedWord getFirstObjectTableLimitOffset() {
        UnsignedWord fotStart = getFirstObjectTableStartOffset();
        UnsignedWord fotSize = getFirstObjectTableSize();
        UnsignedWord fotLimit = fotStart.add(fotSize);
        UnsignedWord alignment = Word.unsigned(ConfigurationValues.getObjectLayout().getAlignment());
        return UnsignedUtils.roundUp(fotLimit, alignment);
    }

    @Fold
    static UnsignedWord getCardTableStartOffset() {
        UnsignedWord structSize = getStructSize();
        UnsignedWord alignment = Word.unsigned(ConfigurationValues.getObjectLayout().getAlignment());
        return UnsignedUtils.roundUp(structSize, alignment);
    }

    @Fold
    static UnsignedWord getCardTableLimitOffset() {
        UnsignedWord tableStart = getCardTableStartOffset();
        UnsignedWord tableSize = getCardTableSize();
        UnsignedWord tableLimit = tableStart.add(tableSize);
        UnsignedWord alignment = Word.unsigned(ConfigurationValues.getObjectLayout().getAlignment());
        return UnsignedUtils.roundUp(tableLimit, alignment);
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    static Pointer getCardTableStart(AlignedHeader chunk) {
        return getCardTableStart(HeapChunk.asPointer(chunk));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    private static Pointer getCardTableStart(Pointer chunk) {
        return chunk.add(getCardTableStartOffset());
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    private static Pointer getCardTableEnd(AlignedHeader chunk) {
        return getCardTableStart(chunk).add(getCardTableSize());
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    public static Pointer getFirstObjectTableStart(AlignedHeader chunk) {
        return getFirstObjectTableStart(HeapChunk.asPointer(chunk));
    }

    @Uninterruptible(reason = "Called from uninterruptible code.", mayBeInlined = true)
    private static Pointer getFirstObjectTableStart(Pointer chunk) {
        return chunk.add(getFirstObjectTableStartOffset());
    }
}
