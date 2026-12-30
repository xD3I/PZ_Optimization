/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import static jdk.graal.compiler.core.common.spi.ForeignCallDescriptor.CallSideEffect.HAS_SIDE_EFFECT;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.graalvm.word.LocationIdentity;

import com.oracle.svm.core.classinitialization.EnsureClassInitializedNode;
import com.oracle.svm.core.config.ConfigurationValues;
import com.oracle.svm.core.graal.snippets.NodeLoweringProvider;
import com.oracle.svm.core.graal.snippets.SubstrateTemplates;
import com.oracle.svm.core.hub.DynamicHub;
import com.oracle.svm.core.snippets.SnippetRuntime;
import com.oracle.svm.core.snippets.SnippetRuntime.SubstrateForeignCallDescriptor;

import jdk.graal.compiler.api.replacements.Snippet;
import jdk.graal.compiler.api.replacements.Snippet.ConstantParameter;
import jdk.graal.compiler.core.common.spi.ForeignCallDescriptor;
import jdk.graal.compiler.graph.Node;
import jdk.graal.compiler.graph.Node.ConstantNodeParameter;
import jdk.graal.compiler.graph.Node.NodeIntrinsic;
import jdk.graal.compiler.nodes.NamedLocationIdentity;
import jdk.graal.compiler.nodes.extended.BranchProbabilityNode;
import jdk.graal.compiler.nodes.extended.ForeignCallWithExceptionNode;
import jdk.graal.compiler.nodes.spi.LoweringTool;
import jdk.graal.compiler.options.OptionValues;
import jdk.graal.compiler.phases.util.Providers;
import jdk.graal.compiler.replacements.SnippetTemplate;
import jdk.graal.compiler.replacements.SnippetTemplate.Arguments;
import jdk.graal.compiler.replacements.SnippetTemplate.SnippetInfo;
import jdk.graal.compiler.replacements.Snippets;
import jdk.graal.compiler.word.ObjectAccess;
import jdk.vm.ci.meta.JavaKind;
import jdk.vm.ci.meta.ResolvedJavaType;
import pzgc.FrameClassChecks;

/** The check in front of a use of a class, with the flags of {@link FrameClassChecks}. */
final class ClassCheckSnippets extends SubstrateTemplates implements Snippets {
    private static final LocationIdentity FLAG = NamedLocationIdentity.mutable("FrameClassFlag");
    static final SubstrateForeignCallDescriptor SLOW_PATH = SnippetRuntime.findForeignCall(FrameClassChecks.class, "slowPath", HAS_SIDE_EFFECT, LocationIdentity.any());

    private final SnippetInfo check;
    private final NodeLoweringProvider<EnsureClassInitializedNode> original;
    private final ConcurrentHashMap<ResolvedJavaType, Integer> places = new ConcurrentHashMap<>();
    private final AtomicInteger used = new AtomicInteger();

    @SuppressWarnings("unchecked")
    ClassCheckSnippets(OptionValues options, Providers providers, Map<Class<? extends Node>, NodeLoweringProvider<?>> lowerings) {
        super(options, providers);
        check = snippet(providers, ClassCheckSnippets.class, "checkSnippet", LocationIdentity.any());
        original = (NodeLoweringProvider<EnsureClassInitializedNode>) lowerings.get(EnsureClassInitializedNode.class);
        if (original == null) {
            throw new IllegalStateException("frame GC: the lowering of class checks is not registered yet");
        }
        lowerings.put(EnsureClassInitializedNode.class, new Lowering());
    }

    @Snippet
    private static void checkSnippet(@Snippet.NonNullParameter DynamicHub hub, @ConstantParameter int offset, @ConstantParameter int index) {
        if (BranchProbabilityNode.probability(BranchProbabilityNode.EXTREMELY_SLOW_PATH_PROBABILITY, ObjectAccess.readByte(FrameClassChecks.FLAGS, offset, FLAG) != 0)) {
            callSlowPath(SLOW_PATH, DynamicHub.toClass(hub), index);
        }
    }

    @NodeIntrinsic(value = ForeignCallWithExceptionNode.class)
    private static native void callSlowPath(@ConstantNodeParameter ForeignCallDescriptor descriptor, Class<?> clazz, int index);

    private final class Lowering implements NodeLoweringProvider<EnsureClassInitializedNode> {
        @Override
        public void lower(EnsureClassInitializedNode node, LoweringTool tool) {
            ResolvedJavaType type = node.constantTypeOrNull(tool.getConstantReflection());
            Integer place = type == null ? null : places.computeIfAbsent(type, t -> used.getAndIncrement());
            if (place == null || place >= FrameClassChecks.SIZE) {
                original.lower(node, tool);
                return;
            }
            Arguments args = new Arguments(check, node.graph().getGuardsStage(), tool.getLoweringStage());
            args.add("hub", node.getHub());
            args.add("offset", ConfigurationValues.getObjectLayout().getArrayBaseOffset(JavaKind.Byte) + place);
            args.add("index", place);
            template(tool, node, args).instantiate(tool.getMetaAccess(), node, SnippetTemplate.DEFAULT_REPLACER, args);
        }
    }
}
