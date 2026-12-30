/*
 * Copyright (c) 2022, 2022, Oracle and/or its affiliates. All rights reserved.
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
package pzgc; // changed by the PZ Optimization project, 2026: see README.md

import org.graalvm.collections.EconomicMap;
import org.graalvm.collections.UnmodifiableEconomicMap;

import com.oracle.svm.core.SubstrateOptions;
import pzgc.compacting.ObjectMoveInfo;
import com.oracle.svm.core.option.HostedOptionKey;
import com.oracle.svm.core.option.RuntimeOptionKey;
import com.oracle.svm.core.option.SubstrateOptionsParser;
import com.oracle.svm.core.util.UserError;

import jdk.graal.compiler.api.replacements.Fold;
import jdk.graal.compiler.options.Option;
import jdk.graal.compiler.options.OptionKey;
import jdk.graal.compiler.options.OptionType;
import jdk.graal.compiler.options.OptionValues;

/** Options that are only valid for the serial GC (and not for the epsilon GC). */
public final class SerialGCOptions {
    @Option(help = "The garbage collection policy, either Adaptive (default) or BySpaceAndTime. Frame GC only.", type = OptionType.User)//
    public static final HostedOptionKey<String> FrameInitialCollectionPolicy = new HostedOptionKey<>("Frame", SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Percentage of total collection time that should be spent on young generation collections. Serial GC with collection policy 'BySpaceAndTime' only.", type = OptionType.User)//
    public static final RuntimeOptionKey<Integer> FramePercentTimeInIncrementalCollection = new RuntimeOptionKey<>(50, SerialGCOptions::validateSerialRuntimeOption);

    @Option(help = "The maximum free bytes reserved for allocations, in bytes (0 for automatic according to GC policy). Frame GC only.", type = OptionType.User)//
    public static final RuntimeOptionKey<Long> FrameMaxHeapFree = new RuntimeOptionKey<>(0L, SerialGCOptions::validateSerialRuntimeOption);

    @Option(help = "Maximum number of survivor spaces. Frame GC only.", type = OptionType.Expert) //
    public static final HostedOptionKey<Integer> FrameMaxSurvivorSpaces = new HostedOptionKey<>(null, SerialGCOptions::validateSerialHostedOption) {
        @Override
        public Integer getValueOrDefault(UnmodifiableEconomicMap<OptionKey<?>, Object> values) {
            Integer value = (Integer) values.get(this);
            UserError.guarantee(value == null || value >= 0, "%s value must be greater than or equal to 0", getName());
            return CollectionPolicy.getMaxSurvivorSpaces(value);
        }

        @Override
        public Integer getValue(OptionValues values) {
            assert checkDescriptorExists();
            return getValueOrDefault(values.getMap());
        }
    };

    @Option(help = "Determines if a full GC collects the young generation separately or together with the old generation. Frame GC only.", type = OptionType.Expert) //
    public static final RuntimeOptionKey<Boolean> FrameCollectYoungGenerationSeparately = new RuntimeOptionKey<>(null, SerialGCOptions::validateSerialRuntimeOption);

    @Option(help = "Enables card marking for image heap objects, which arranges them in chunks. Automatically enabled when supported. Frame GC only.", type = OptionType.Expert) //
    public static final HostedOptionKey<Boolean> FrameImageHeapCardMarking = new HostedOptionKey<>(null, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "This number of milliseconds multiplied by the free heap memory in MByte is the time span " +
                    "for which a soft reference will keep its referent alive after its last access. Frame GC only.", type = OptionType.Expert) //
    public static final HostedOptionKey<Integer> FrameSoftRefLRUPolicyMSPerMB = new HostedOptionKey<>(1000, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Print summary GC information after application main method returns. Frame GC only.", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Boolean> FramePrintGCSummary = new RuntimeOptionKey<>(false, SerialGCOptions::validateSerialRuntimeOption);

    @Option(help = "Print the time for each of the phases of each collection, if +VerboseGC. Frame GC only.", type = OptionType.Debug)//
    public static final RuntimeOptionKey<Boolean> FramePrintGCTimes = new RuntimeOptionKey<>(false, SerialGCOptions::validateSerialRuntimeOption);

    @Option(help = "Verify the heap before doing a garbage collection if VerifyHeap is enabled. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyBeforeGC = new HostedOptionKey<>(true, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Verify the heap during a garbage collection if VerifyHeap is enabled. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyDuringGC = new HostedOptionKey<>(true, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Verify the heap after doing a garbage collection if VerifyHeap is enabled. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyAfterGC = new HostedOptionKey<>(true, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Verify the remembered set if VerifyHeap is enabled. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyRememberedSet = new HostedOptionKey<>(true, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Verify all object references if VerifyHeap is enabled. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyReferences = new HostedOptionKey<>(true, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Verify that object references point into valid heap chunks if VerifyHeap is enabled. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyReferencesPointIntoValidChunk = new HostedOptionKey<>(false, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Verify write barriers. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameVerifyWriteBarriers = new HostedOptionKey<>(false, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Trace heap chunks during collections, if +VerboseGC. Frame GC only.", type = OptionType.Debug) //
    public static final RuntimeOptionKey<Boolean> FrameTraceHeapChunks = new RuntimeOptionKey<>(false, SerialGCOptions::validateSerialRuntimeOption);

    @Option(help = "Develop demographics of the object references visited. Frame GC only.", type = OptionType.Debug)//
    public static final HostedOptionKey<Boolean> FrameGreyToBlackObjRefDemographics = new HostedOptionKey<>(false, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Ignore the maximum heap size while in VM-internal code. Frame GC only.", type = OptionType.Expert)//
    public static final HostedOptionKey<Boolean> FrameIgnoreMaxHeapSizeWhileInVMInternalCode = new HostedOptionKey<>(false, SerialGCOptions::validateSerialHostedOption);

    @Option(help = "Determines whether to outline write barrier code to a separate function, " +
                    "trading reduced image size for (potentially) worse performance. Frame GC only.", type = OptionType.Expert) //
    public static final HostedOptionKey<OutlineWriteBarriers> FrameWriteBarrierOutlining = new HostedOptionKey<>(OutlineWriteBarriers.Auto, SerialGCOptions::validateSerialHostedOption);

    public enum OutlineWriteBarriers {
        Auto,
        Always,
        YoungOnly,
        Never
    }

    /** Query these options only through an appropriate method. */
    public static class ConcealedOptions {
        @Option(help = "Collect old generation by compacting in-place instead of copying. Frame GC only.", type = OptionType.Expert) //
        public static final HostedOptionKey<Boolean> FrameCompactingOldGen = new HostedOptionKey<>(false, SerialGCOptions::validateCompactingOldGen);

        @Option(help = "Determines if a remembered set is used, which is necessary for collecting the young and old generation independently. Frame GC only.", type = OptionType.Expert) //
        public static final HostedOptionKey<Boolean> FrameUseRememberedSet = new HostedOptionKey<>(true, SerialGCOptions::validateSerialHostedOption);
    }


    private SerialGCOptions() {
    }

    private static void validateSerialHostedOption(HostedOptionKey<?> optionKey) {
        if (optionKey.hasBeenSet() && !UseSerialOrEpsilonGC.active()) {
            throw UserError.abort("The option '" + optionKey.getName() + "' can only be used together with the frame garbage collector ('-H:SupportedGCs=frame').");
        }
    }

    private static void validateSerialRuntimeOption(RuntimeOptionKey<?> optionKey) {
        if (optionKey.hasBeenSet() && !UseSerialOrEpsilonGC.active()) {
            throw UserError.abort("The option '" + optionKey.getName() + "' can only be used together with the frame garbage collector ('-H:SupportedGCs=frame').");
        }
    }

    private static void validateCompactingOldGen(HostedOptionKey<Boolean> compactingOldGen) {
        if (!compactingOldGen.getValue()) {
            return;
        }
        validateSerialHostedOption(compactingOldGen);
        if (!useRememberedSet()) {
            throw UserError.abort("%s requires %s.", SubstrateOptionsParser.commandArgument(ConcealedOptions.FrameCompactingOldGen, "+"),
                            SubstrateOptionsParser.commandArgument(ConcealedOptions.FrameUseRememberedSet, "+"));
        }
        if (SerialAndEpsilonGCOptions.FrameAlignedHeapChunkSize.getValue() > ObjectMoveInfo.MAX_CHUNK_SIZE) {
            throw UserError.abort("%s requires %s.", SubstrateOptionsParser.commandArgument(ConcealedOptions.FrameCompactingOldGen, "+"),
                            SubstrateOptionsParser.commandArgument(SerialAndEpsilonGCOptions.FrameAlignedHeapChunkSize, "<value below or equal to " + ObjectMoveInfo.MAX_CHUNK_SIZE + ">"));
        }
    }

    @Fold
    public static boolean useRememberedSet() {
        return ConcealedOptions.FrameUseRememberedSet.getValue();
    }

    @Fold
    public static boolean useCompactingOldGen() {
        return ConcealedOptions.FrameCompactingOldGen.getValue();
    }
}
