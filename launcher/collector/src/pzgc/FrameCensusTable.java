/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import static com.oracle.svm.core.Uninterruptible.CALLED_FROM_UNINTERRUPTIBLE_CODE;

import org.graalvm.word.Pointer;

import com.oracle.svm.core.NeverInline;
import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.hub.DynamicHub;
import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.memory.UntrackedNullableNativeMemory;

import jdk.graal.compiler.word.Word;

/** Which classes the work of the pauses comes from: a table of its own for each worker, {@code -XX:FrameCensus=n}. */
final class FrameCensusTable {
    static final int COPIED = 0;
    static final int LOOKED_AT = 1;
    private static final int KINDS = 2;
    private static final int SLOTS = 8192;
    private static final int ENTRY = 32; /* hub, count, bytes, - */

    private static boolean on;
    private static Pointer tables;
    private static int pauses;

    private FrameCensusTable() {
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    static boolean isOn() {
        return on;
    }

    /** Before a pause, where options may be read. */
    static void begin() {
        on = FrameGCOptions.FrameCensus.getValue() > 0;
        if (on && tables.isNull()) {
            tables = UntrackedNullableNativeMemory.calloc(Word.unsigned((long) FrameWorkers.MAX_WORKERS * KINDS * SLOTS * ENTRY));
            on = tables.isNonNull();
        }
    }

    @Uninterruptible(reason = CALLED_FROM_UNINTERRUPTIBLE_CODE, mayBeInlined = true)
    private static Pointer table(int worker, int kind) {
        return tables.add(Word.unsigned((long) (worker * KINDS + kind) * SLOTS * ENTRY));
    }

    @NeverInline("Only for the census")
    @Uninterruptible(reason = "Runs in a pause, also on threads that are not attached.")
    static void count(int worker, int kind, DynamicHub hub, long bytes) {
        Pointer table = table(worker, kind);
        long key = Word.objectToUntrackedPointer(hub).rawValue();
        long i = (key >>> 3) * 0x9e3779b97f4a7c15L >>> 40;
        for (int n = 0; n < SLOTS; n++) {
            Pointer entry = table.add(Word.unsigned((i + n & (SLOTS - 1)) * ENTRY));
            long there = entry.readLong(0);
            if (there == 0) {
                entry.writeLong(0, key);
                there = key;
            }
            if (there == key) {
                entry.writeLong(8, entry.readLong(8) + 1);
                entry.writeLong(16, entry.readLong(16) + bytes);
                return;
            }
        }
    }

    /** After a pause, with the log. */
    static void log(Log log) {
        if (!on || ++pauses % FrameGCOptions.FrameCensus.getValue() != 0) {
            return;
        }
        for (int kind = 0; kind < KINDS; kind++) {
            Pointer sum = table(0, kind);
            for (int w = 1; w < FrameWorkers.workers(); w++) {
                Pointer from = table(w, kind);
                for (int i = 0; i < SLOTS; i++) {
                    Pointer e = from.add(i * ENTRY);
                    if (e.readLong(0) != 0) {
                        add(sum, e);
                    }
                }
            }
            long count = 0;
            long bytes = 0;
            for (int i = 0; i < SLOTS; i++) {
                count += sum.readLong(i * ENTRY + 8);
                bytes += sum.readLong(i * ENTRY + 16);
            }
            log.string(kind == COPIED ? "census copied " : "census in cards ").signed(count).string(" objects, KB ").signed(bytes >> 10).string(" in pauses ").signed(FrameGCOptions.FrameCensus.getValue()).newline();
            for (int n = 0; n < 60; n++) {
                Pointer best = Word.nullPointer();
                for (int i = 0; i < SLOTS; i++) {
                    Pointer e = sum.add(i * ENTRY);
                    if (e.readLong(0) != 0 && (best.isNull() || e.readLong(8) > best.readLong(8))) {
                        best = e;
                    }
                }
                if (best.isNull() || best.readLong(8) == 0) {
                    break;
                }
                DynamicHub hub = (DynamicHub) best.<Pointer> readWord(0).toObjectNonNull();
                log.string("census   ").signed(best.readLong(8)).string(" ").signed(best.readLong(16) >> 10).string(" ").string(hub.getName()).newline();
                best.writeLong(8, 0);
                best.writeLong(16, 0);
            }
            for (int w = 0; w < FrameWorkers.workers(); w++) {
                Pointer t = table(w, kind);
                for (int i = 0; i < SLOTS * ENTRY; i += 8) {
                    t.writeLong(i, 0);
                }
            }
        }
    }

    private static void add(Pointer table, Pointer e) {
        long key = e.readLong(0);
        long i = (key >>> 3) * 0x9e3779b97f4a7c15L >>> 40;
        for (int n = 0; n < SLOTS; n++) {
            Pointer entry = table.add(Word.unsigned((i + n & (SLOTS - 1)) * ENTRY));
            long there = entry.readLong(0);
            if (there == 0) {
                entry.writeLong(0, key);
                there = key;
            }
            if (there == key) {
                entry.writeLong(8, entry.readLong(8) + e.readLong(8));
                entry.writeLong(16, entry.readLong(16) + e.readLong(16));
                return;
            }
        }
    }
}
