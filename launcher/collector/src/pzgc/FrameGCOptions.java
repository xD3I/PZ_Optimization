/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.word.UnsignedWord;
import org.graalvm.collections.EconomicMap;

import com.oracle.svm.core.SubstrateOptions;
import com.oracle.svm.core.option.APIOption;
import com.oracle.svm.core.option.HostedOptionKey;
import com.oracle.svm.core.option.RuntimeOptionKey;
import com.oracle.svm.core.jdk.Jvm;
import com.oracle.svm.core.util.UserError;
import com.oracle.svm.core.option.ReplacingLocatableMultiOptionValue;

import jdk.graal.compiler.options.Option;
import jdk.graal.compiler.options.OptionKey;
import jdk.graal.compiler.options.OptionType;

/** What makes "frame" a value of {@code --gc}: the builder accepts every collector that has an API option in its group. */
public final class FrameGCOptions {
    @APIOption(name = "frame", group = SubstrateOptions.GCGroup.class, customHelp = "Frame garbage collector: short parallel pauses, old objects marked while the program runs")//
    @Option(help = "Use the frame GC")//
    public static final HostedOptionKey<Boolean> UseFrameGC = new HostedOptionKey<>(false) {
        @Override
        protected void onValueUpdate(EconomicMap<OptionKey<?>, Object> values, Boolean oldValue, Boolean newValue) {
            if (newValue) {
                SubstrateOptions.SupportedGCs.update(values, ReplacingLocatableMultiOptionValue.DelimitedString.buildWithCommaDelimiter("frame"));
            }
        }
    };

    @Option(help = "Threads that collect in a pause (0: by the number of processors).", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameGCThreads = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Milliseconds that a young collection should take at most: the eden is made smaller or larger for it (0, or a size set by hand: it stays).", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FramePauseGoal = new RuntimeOptionKey<>(5, FrameGCOptions::validate);

    @Option(help = "Percent of the time that young collections may take for the sake of short pauses.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FramePauseShare = new RuntimeOptionKey<>(8, FrameGCOptions::validate);

    @Option(help = "Objects that survive so many young collections are old. 1: at once; a game's survivors nearly all live on, a second copy is wasted.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameTenure = new RuntimeOptionKey<>(1, FrameGCOptions::validate);

    @Option(help = "Bytes allocated between two young collections (-Xmn sets the same; 0: found by FramePauseGoal).", type = OptionType.User)//
    public static final RuntimeOptionKey<Long> FrameEdenSize = new RuntimeOptionKey<>(0L, FrameGCOptions::validate);

    @Option(help = "Survivors up to this size (at most 2048 bytes) fill the holes of the old generation, larger ones go to fresh chunks. 0: no holes are filled.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameHoleObjects = new RuntimeOptionKey<>(2048, FrameGCOptions::validate);

    @Option(help = "The old generation is collected when it has grown by this share of what was live after the last time.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameOldGrowthPercent = new RuntimeOptionKey<>(50, FrameGCOptions::validate);

    @Option(help = "The old generation grows by at least this many bytes before it is collected.", type = OptionType.User)//
    public static final RuntimeOptionKey<Long> FrameOldGrowthMin = new RuntimeOptionKey<>(256L * 1024 * 1024, FrameGCOptions::validate);

    @Option(help = "In an image built with -H:+VerifyHeap: check the heap at every n-th collection only (0: never).", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Integer> FrameVerifyInterval = new RuntimeOptionKey<>(1, FrameGCOptions::validate);

    @Option(help = "So many blocks of 2 MB of the heap are moved into huge pages after each pause, beside the program (0: none; Linux only).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameHugeBlocks = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "The write barrier marks cards only for references to new objects.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameBarrierFilter = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "Fresh heap memory comes in blocks of 2 MB, so that Linux can use huge pages.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameBlocks = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "Loops over lists of objects ask for the objects some places ahead (x86). 0: no, 1: yes, 2: yes, and FrameFetchAhead switches it at run time.", type = OptionType.Expert)//
    public static final HostedOptionKey<Integer> FrameFetchLoops = new HostedOptionKey<>(0);

    @Option(help = "With FrameFetchLoops: 2: also the objects behind the fields of the elements, at half the distance.", type = OptionType.Expert)//
    public static final HostedOptionKey<Integer> FrameFetchDepth = new HostedOptionKey<>(1);

    @Option(help = "With an image built with FrameFetchLoops=2 and FrameFetchDepth=2: also the objects behind the fields.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameFetchBehind = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "With an image built with FrameFetchLoops=2: fetch ahead.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameFetchAhead = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "The questions whether a class has been initialized read one common table instead of an object for each class.", type = OptionType.Expert)//
    public static final HostedOptionKey<Boolean> FrameClassTable = new HostedOptionKey<>(false);

    @Option(help = "The write barrier looks at the stored reference before it reads the header of the changed object.", type = OptionType.Expert)//
    public static final HostedOptionKey<Boolean> FrameBarrierValueFirst = new HostedOptionKey<>(false);

    @Option(help = "Megabytes of memory of dead large arrays that are wiped in the background and kept for the next ones (0: none).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameLargeCache = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Linux: the program code in huge pages from the start.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameHugeCode = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "Linux: the image heap in huge pages from the start.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameHugeImageHeap = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "Bring the program into memory before main(): 1 its code, 2 the image heap, 4 private copies of the pages that can be written; the sum of them.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FramePrefault = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Ask the system to keep the program code and the image heap in memory (mlock).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameLockImage = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "Linux (glibc): how many MB of memory freed by the graphics driver and other native code stay with the program instead of going back to the system and being asked for again; 0 as glibc does.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameKeepNative = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "One line in the log for every picture of the game that took at least this many ms: what its two threads did in it, with the collector's pauses (0: off).", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Integer> FrameLongPictures = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "At the end of a picture: collect when the eden is used by this many percent (0: only when it is full).", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameHintPercent = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "With FrameHintPercent: percent of the eden that may be used before a collection starts in the middle of a picture.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameEdenStretch = new RuntimeOptionKey<>(150, FrameGCOptions::validate);

    @Option(help = "The marker rests while the game is in a picture that takes much longer than usual.", type = OptionType.User)//
    public static final RuntimeOptionKey<Boolean> FrameMarkerRests = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "The marker runs only on processors that nobody else wants (0: lower priority, 1: batch, 2: idle).", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameMarkerClass = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "After a pause all threads are woken at once instead of one after the other.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameStopBroadcast = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "The threads that make the frames do not sleep in a pause.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameStopSpin = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "Threads whose objects nearly all live on (beginnings of their names, separated by commas): their objects are born in the old generation and never copied.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<String> FrameBornOld = new RuntimeOptionKey<>("", FrameGCOptions::validate);

    @Option(help = "For the log: how much of what each group of threads allocated has survived.", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Boolean> FrameThreadCensus = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "A thread that makes the frames and starts a pause does not copy: its core's caches stay as they are (0: it helps, 1: only it rests, 2: the pause's thread always rests).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameOwnerRests = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Counts what is copied and what is looked at in dirty cards, by class; printed after every n-th young collection (0: off).", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Integer> FrameCensus = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Shorter code for the pauses that are neither complete nor part of a marking.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FramePlainPath = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "Bytes ahead of the copies for which the processor fetches the destination's cache lines (0: none).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameCopyAhead = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "New objects a worker waits for at the same time, a power of two (0: none).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameQueue = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Dirty cards a worker waits for at the same time, a power of two (0: none).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameCardQueue = new RuntimeOptionKey<>(8, FrameGCOptions::validate);

    @Option(help = "The stacks of the threads are roots for all workers, not only for the first.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameParallelStacks = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "A thread that waits for work in a pause leaves its processor for 20 microseconds and more at a time.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameNaps = new RuntimeOptionKey<>(true, FrameGCOptions::validate);

    @Option(help = "The workers are woken when a collection is asked for and wait for its start on their processors, at most so many microseconds (0: woken at the start).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameWakeSpin = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Holes of the old generation that a worker takes at once.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameHoleBatch = new RuntimeOptionKey<>(1, FrameGCOptions::validate);

    @Option(help = "A worker looks after so many objects whether another one has nothing to do.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameShareEvery = new RuntimeOptionKey<>(16, FrameGCOptions::validate);

    @Option(help = "A worker gives work away when more than so many objects are waiting.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameShareAbove = new RuntimeOptionKey<>(8, FrameGCOptions::validate);

    @Option(help = "At most so many chunks of 512 KB are kept ready for promoted objects: asked for and touched beside the program, not in the pause (0: none).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameReserveChunks = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "The old chunks whose dirty cards are roots come from a table, not from the linked list of the chunks.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameRootTable = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "Linux: each worker of a pause keeps to a processor core of its own.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameWorkerCores = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "Linux: short sleeps of the workers are not made longer by the usual 50 us that the system allows itself.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameTimerSlack = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "So many objects get their new place before the first of them is copied, at most 32 (0: one by one).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameClaimBatch = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Free places in the old chunks are filled again from this size on, in bytes, at least 2048.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameMinHole = new RuntimeOptionKey<>(2048, FrameGCOptions::validate);

    @Option(help = "For measurements: every so many milliseconds the options of FrameAbOptions change to and fro (0: off).", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Integer> FrameAb = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Name=value,... of the second side; more sides are separated by a slash.", type = OptionType.Debug)//
    public static final RuntimeOptionKey<String> FrameAbOptions = new RuntimeOptionKey<>("", FrameGCOptions::validate);

    @Option(help = "Linux: 1: the game thread has a processor core for itself, 2: the drawing thread, too.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameCores = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "The old generation is marked in quiet seconds: not started while the pictures take longer than usual, unless it has grown twice as much as it should.", type = OptionType.User)//
    public static final RuntimeOptionKey<Boolean> FrameMarkQuiet = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "What the loop in C (FrameInC) fetches ahead beside FrameQueue and FrameCopyAhead: 1 the objects a dirty card points to, 2 all lines of a card.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameCFetch = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "The inner loop of a pause without marking in C (only in an image built with it: -J-Dpzgc.c=true).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Boolean> FrameInC = new RuntimeOptionKey<>(false, FrameGCOptions::validate);

    @Option(help = "At most so many threads take part in a pause (0: all that there are, see FrameGCThreads).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameMostWorkers = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "For measurements: the options of a pause change from one pause to the next: Name=value,... and more sets behind slashes.", type = OptionType.Debug)//
    public static final RuntimeOptionKey<String> FramePauseArms = new RuntimeOptionKey<>("", FrameGCOptions::validate);

    @Option(help = "Objects of at least this many bytes are copied to the beginning of a cache line (0: where there is room).", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameAlignObjects = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Once, so many seconds after the first collection: copy the whole old generation, so that what belongs together lies together and without gaps (0: never). One long pause.", type = OptionType.Expert)//
    public static final RuntimeOptionKey<Integer> FrameCompactAt = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    @Option(help = "Megabytes allocated between two young collections while the game starts or loads a world, until its first picture of the world (0: as always).", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FrameLoadEden = new RuntimeOptionKey<>(0, FrameGCOptions::validate);

    private static void validate(RuntimeOptionKey<?> option) {
        if (option.hasBeenSet() && !UseSerialOrEpsilonGC.active()) {
            throw UserError.abort("The option '" + option.getName() + "' needs the frame garbage collector.");
        }
    }

    static boolean verifies(UnsignedWord epoch) {
        int interval = FrameVerifyInterval.getValue();
        return interval != 0 && epoch.unsignedRemainder(interval).equal(0);
    }

    static int threads() {
        int threads = FrameGCThreads.getValue();
        if (threads == 0) {
            int processors = Jvm.JVM_ActiveProcessorCount();
            threads = processors <= 4 ? processors : Math.min(8, processors * 5 / 8);
        }
        return Math.max(1, Math.min(threads, FrameWorkers.MAX_WORKERS));
    }

    private FrameGCOptions() {
    }
}
