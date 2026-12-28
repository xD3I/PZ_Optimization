/*
 * Copyright (c) 2014, 2017, Oracle and/or its affiliates. All rights reserved.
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
package pzgc.graal; // changed by the PZ Optimization project, 2026: see README.md

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.graalvm.nativeimage.ImageSingletons;
import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.impl.PinnedObjectSupport;

import com.oracle.svm.core.GCRelatedMXBeans;
import com.oracle.svm.core.SubstrateGCOptions;
import com.oracle.svm.core.SubstrateOptions;
import com.oracle.svm.core.config.ObjectLayout;
import com.oracle.svm.core.feature.InternalFeature;
import com.oracle.svm.hosted.HostedConfiguration;
import com.oracle.svm.hosted.config.HybridLayoutSupport;
import jdk.graal.compiler.core.common.CompressEncoding;
import jdk.vm.ci.meta.JavaKind;
import pzgc.AddressRangeCommittedMemoryProvider;
import pzgc.ChunkedImageHeapLayouter;
import pzgc.GenScavengeMemoryPoolMXBeans;
import pzgc.HeapImpl;
import pzgc.HeapVerifier;
import pzgc.ImageHeapInfo;
import pzgc.PinnedObjectSupportImpl;
import pzgc.SerialGCOptions;
import pzgc.TlabOptionCache;
import pzgc.UseSerialOrEpsilonGC;
import pzgc.jvmstat.EpsilonGCPerfData;
import pzgc.jvmstat.SerialGCPerfData;
import pzgc.remset.CardTableBasedRememberedSet;
import pzgc.remset.NoRememberedSet;
import pzgc.remset.RememberedSet;
import com.oracle.svm.core.graal.meta.RuntimeConfiguration;
import com.oracle.svm.core.graal.meta.SubstrateForeignCallsProvider;
import com.oracle.svm.core.graal.snippets.GCAllocationSupport;
import com.oracle.svm.core.graal.snippets.NodeLoweringProvider;
import com.oracle.svm.core.graal.snippets.SubstrateAllocationSnippets;
import com.oracle.svm.core.heap.AllocationFeature;
import com.oracle.svm.core.heap.BarrierSetProvider;
import com.oracle.svm.core.heap.Heap;
import com.oracle.svm.core.image.ImageHeapLayouter;
import com.oracle.svm.core.imagelayer.ImageLayerBuildingSupport;
import com.oracle.svm.core.jdk.RuntimeSupportFeature;
import com.oracle.svm.core.jdk.SystemPropertiesSupport;
import com.oracle.svm.core.jvmstat.PerfDataFeature;
import com.oracle.svm.core.jvmstat.PerfDataHolder;
import com.oracle.svm.core.jvmstat.PerfManager;
import com.oracle.svm.core.layeredimagesingleton.LayeredImageSingletonSupport;
import com.oracle.svm.core.os.CommittedMemoryProvider;
import com.oracle.svm.core.os.OSCommittedMemoryProvider;

import jdk.graal.compiler.graph.Node;
import jdk.graal.compiler.options.OptionValues;
import jdk.graal.compiler.phases.util.Providers;

public class GenScavengeGCFeature implements InternalFeature {
    @Override
    public boolean isInConfiguration(IsInConfigurationAccess access) {
        return new pzgc.UseSerialOrEpsilonGC().getAsBoolean();
    }

    @Override
    public List<Class<? extends Feature>> getRequiredFeatures() {
        return Arrays.asList(RuntimeSupportFeature.class, PerfDataFeature.class, AllocationFeature.class, pzgc.JfrGCEventFeature.class, com.oracle.svm.hosted.classinitialization.ClassInitializationFeature.class);
    }

    @Override
    public void afterRegistration(AfterRegistrationAccess access) {
        /*
         * A builder with compressed references chooses the object layout by the collectors it knows. Without
         * compressed references HostedConfiguration.setDefaultIfEmpty() does it later.
         */
        if (ImageSingletons.contains(CompressEncoding.class) && !ImageSingletons.contains(ObjectLayout.class)) {
            ImageSingletons.add(ObjectLayout.class, HostedConfiguration.createObjectLayout(JavaKind.Int, ObjectLayout.IdentityHashMode.OPTIONAL));
            if (!ImageSingletons.contains(HybridLayoutSupport.class)) {
                ImageSingletons.add(HybridLayoutSupport.class, new HybridLayoutSupport());
            }
        }
        if (ImageSingletons.contains(CompressEncoding.class) && !ImageSingletons.contains(CommittedMemoryProvider.class)) {
            /* With compressed references everything lives in one address range: our provider, not the builder's own copy. */
            ImageSingletons.add(CommittedMemoryProvider.class, new pzgc.AddressRangeCommittedMemoryProvider());
        }

        RememberedSet rememberedSet = createRememberedSet();
        ImageSingletons.add(RememberedSet.class, rememberedSet);
        ImageSingletons.add(BarrierSetProvider.class, rememberedSet);

        GenScavengeMemoryPoolMXBeans memoryPoolMXBeans = new GenScavengeMemoryPoolMXBeans();
        ImageSingletons.add(GenScavengeMemoryPoolMXBeans.class, memoryPoolMXBeans);
        ImageSingletons.add(GCRelatedMXBeans.class, new GenScavengeRelatedMXBeans(memoryPoolMXBeans));
    }

    @Override
    public void duringSetup(DuringSetupAccess access) {
        ImageSingletons.add(Heap.class, new HeapImpl());
        ImageSingletons.add(ImageHeapInfo.class, new ImageHeapInfo());
        ImageSingletons.add(GCAllocationSupport.class, new GenScavengeAllocationSupport());
        if (!ImageSingletons.contains(pzgc.FrameThreads.class)) {
            ImageSingletons.add(pzgc.FrameThreads.class, pzgc.FrameThreadsImpl.create());
        }
        ImageSingletons.add(TlabOptionCache.class, new TlabOptionCache());
        if (ImageLayerBuildingSupport.firstImageBuild()) {
            ImageSingletons.add(PinnedObjectSupport.class, new PinnedObjectSupportImpl());
        }

        if (ImageSingletons.contains(PerfManager.class)) {
            ImageSingletons.lookup(PerfManager.class).register(createPerfData());
        }

        com.oracle.svm.core.jdk.RuntimeSupport.getRuntimeSupport().addStartupHook(new pzgc.FrameMemory());
        com.oracle.svm.core.jdk.RuntimeSupport.getRuntimeSupport().addStartupHook(new pzgc.FrameWorkerPlaces());
        com.oracle.svm.core.jdk.RuntimeSupport.getRuntimeSupport().addStartupHook(new pzgc.FrameArms());

        if (SubstrateGCOptions.VerifyHeap.getValue()) {
            ImageSingletons.add(HeapVerifier.class, new HeapVerifier());
        }
    }

    @Override
    public void registerInvocationPlugins(Providers providers, jdk.graal.compiler.nodes.graphbuilderconf.GraphBuilderConfiguration.Plugins plugins, com.oracle.svm.core.ParsingReason reason) {
        pzgc.FramePrefetch.register(plugins);
    }

    @Override
    public void registerGraphBuilderPlugins(Providers providers, jdk.graal.compiler.nodes.graphbuilderconf.GraphBuilderConfiguration.Plugins plugins, com.oracle.svm.core.ParsingReason reason) {
        plugins.appendNodePlugin(new pzgc.FrameHint.Plugin());
    }

    @Override
    public void registerLowerings(RuntimeConfiguration runtimeConfig, OptionValues options, Providers providers,
                    Map<Class<? extends Node>, NodeLoweringProvider<?>> lowerings, boolean hosted) {
        if (SerialGCOptions.useRememberedSet()) {
            BarrierSnippets barrierSnippets = new BarrierSnippets(options, providers);
            barrierSnippets.registerLowerings(providers.getMetaAccess(), lowerings);
        }

        SubstrateAllocationSnippets allocationSnippets = ImageSingletons.lookup(SubstrateAllocationSnippets.class);
        SubstrateAllocationSnippets.Templates templates = new SubstrateAllocationSnippets.Templates(options, providers, allocationSnippets);
        templates.registerLowering(lowerings);

        GenScavengeAllocationSnippets.Templates genScavengeTemplates = new GenScavengeAllocationSnippets.Templates(options, providers, templates);
        genScavengeTemplates.registerLowering(lowerings);

        if (pzgc.FrameGCOptions.FrameClassTable.getValue()) {
            new ClassCheckSnippets(options, providers, lowerings); /* after the original's, see getRequiredFeatures() */
        }
        if (fetchesAhead()) {
            new FetchAheadSnippets(options, providers, lowerings);
        }
    }

    private static boolean fetchesAhead() {
        return pzgc.FrameGCOptions.FrameFetchLoops.getValue() != 0 && org.graalvm.nativeimage.Platform.includedIn(org.graalvm.nativeimage.Platform.AMD64.class);
    }

    @Override
    public void registerGraalPhases(Providers providers, jdk.graal.compiler.phases.tiers.Suites suites, boolean hosted) {
        if (hosted && fetchesAhead()) {
            var place = suites.getHighTier().findPhase(jdk.graal.compiler.phases.common.HighTierLoweringPhase.class);
            if (place == null) {
                throw new IllegalStateException("frame GC: no lowering in the high tier");
            }
            place.previous();
            place.add(new FetchAheadPhase());
        }
    }

    @Override
    public void afterCompilation(AfterCompilationAccess access) {
        if (fetchesAhead()) {
            System.out.println("frame GC: " + FetchAheadPhase.PLACES + " loops fetch ahead, " + FetchAheadPhase.BEHIND + " fetch behind a field");
        }
    }

    @Override
    public void beforeAnalysis(BeforeAnalysisAccess access) {
        if (!ImageSingletons.contains(CommittedMemoryProvider.class)) {
            ImageSingletons.add(CommittedMemoryProvider.class, createCommittedMemoryProvider());
        }

        // If building libgraal, set system property showing gc algorithm
        SystemPropertiesSupport.singleton().setLibGraalRuntimeProperty("gc", Heap.getHeap().getGC().getName());

        if (Boolean.getBoolean("pzgc.c")) { /* the inner loop of a pause in C: native/make.sh, -H:CLibraryPath=<its directory> */
            com.oracle.svm.hosted.c.NativeLibraries.singleton().addStaticNonJniLibrary("fgpause");
        }
        if (pzgc.FrameGCOptions.FrameClassTable.getValue()) {
            var impl = (com.oracle.svm.hosted.FeatureImpl.BeforeAnalysisAccessImpl) access;
            impl.getBigBang().addRootMethod((com.oracle.graal.pointsto.meta.AnalysisMethod) ClassCheckSnippets.SLOW_PATH.findMethod(impl.getMetaAccess()), true, "class check of the frame GC");
        }

        // Needed for the barrier set.
        access.registerAsUsed(Object[].class);

        TlabOptionCache.registerOptionValidations();
    }

    private static ImageHeapInfo getCurrentLayerImageHeapInfo() {
        return LayeredImageSingletonSupport.singleton().lookup(ImageHeapInfo.class, false, true);
    }

    @Override
    public void afterAnalysis(AfterAnalysisAccess access) {
        ImageHeapLayouter heapLayouter = new ChunkedImageHeapLayouter(getCurrentLayerImageHeapInfo(), Heap.getHeap().getImageHeapOffsetInAddressSpace());
        ImageSingletons.add(ImageHeapLayouter.class, heapLayouter);
    }

    @Override
    public void beforeCompilation(BeforeCompilationAccess access) {
        access.registerAsImmutable(getCurrentLayerImageHeapInfo());
    }

    @Override
    public void registerForeignCalls(SubstrateForeignCallsProvider foreignCalls) {
        BarrierSnippets.registerForeignCalls(foreignCalls);
        GenScavengeAllocationSupport.registerForeignCalls(foreignCalls);
        if (pzgc.FrameGCOptions.FrameClassTable.getValue()) {
            foreignCalls.register(ClassCheckSnippets.SLOW_PATH);
        }
    }

    private static RememberedSet createRememberedSet() {
        if (SerialGCOptions.useRememberedSet()) {
            return new CardTableBasedRememberedSet();
        }
        return new NoRememberedSet();
    }

    private static PerfDataHolder createPerfData() {
        if (UseSerialOrEpsilonGC.active()) {
            return new SerialGCPerfData();
        }

        assert false;
        return new EpsilonGCPerfData();
    }

    private static CommittedMemoryProvider createCommittedMemoryProvider() {
        if (SubstrateOptions.SpawnIsolates.getValue()) {
            return new AddressRangeCommittedMemoryProvider();
        }
        return new OSCommittedMemoryProvider();
    }
}
