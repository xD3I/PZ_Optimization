/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import java.util.Map;

import org.graalvm.word.LocationIdentity;

import com.oracle.svm.core.config.ConfigurationValues;
import com.oracle.svm.core.graal.snippets.NodeLoweringProvider;
import com.oracle.svm.core.graal.snippets.SubstrateTemplates;

import jdk.graal.compiler.api.replacements.Snippet;
import jdk.graal.compiler.api.replacements.Snippet.ConstantParameter;
import jdk.graal.compiler.graph.Node;
import jdk.graal.compiler.graph.Node.ConstantNodeParameter;
import jdk.graal.compiler.graph.Node.NodeIntrinsic;
import jdk.graal.compiler.nodes.NamedLocationIdentity;
import jdk.graal.compiler.nodes.PiNode;
import jdk.graal.compiler.nodes.SnippetAnchorNode;
import com.oracle.svm.core.graal.snippets.SubstrateIntrinsics;
import jdk.graal.compiler.nodes.extended.BranchProbabilityNode;
import jdk.graal.compiler.nodes.memory.address.AddressNode.Address;
import jdk.graal.compiler.nodes.memory.address.OffsetAddressNode;
import jdk.graal.compiler.nodes.spi.LoweringTool;
import jdk.graal.compiler.options.OptionValues;
import jdk.graal.compiler.phases.util.Providers;
import jdk.graal.compiler.replacements.SnippetTemplate;
import jdk.graal.compiler.replacements.SnippetTemplate.Arguments;
import jdk.graal.compiler.replacements.SnippetTemplate.SnippetInfo;
import jdk.graal.compiler.replacements.Snippets;
import jdk.graal.compiler.word.ObjectAccess;
import jdk.graal.compiler.word.Word;
import jdk.vm.ci.meta.JavaKind;
import pzgc.FrameFetch;
import pzgc.FrameGCOptions;

/** What {@link FetchAheadNode} does. */
final class FetchAheadSnippets extends SubstrateTemplates implements Snippets {
    private static final LocationIdentity FLAG = NamedLocationIdentity.mutable("FrameFetchFlag");
    private static final LocationIdentity ELEMENTS = NamedLocationIdentity.getArrayLocation(JavaKind.Object);
    private final SnippetInfo ahead;
    private final SnippetInfo behind;

    FetchAheadSnippets(OptionValues options, Providers providers, Map<Class<? extends Node>, NodeLoweringProvider<?>> lowerings) {
        super(options, providers);
        ahead = snippet(providers, FetchAheadSnippets.class, "aheadSnippet", FLAG);
        lowerings.put(FetchAheadNode.class, new Lowering());
        behind = snippet(providers, FetchAheadSnippets.class, "behindSnippet", FLAG);
        lowerings.put(FetchBehindNode.class, new BehindLowering());
    }

    @Snippet
    private static void aheadSnippet(@Snippet.NonNullParameter Object array, int index, @ConstantParameter int distance, @ConstantParameter int first, @ConstantParameter int second, @ConstantParameter int third,
                    @ConstantParameter boolean asks, @ConstantParameter int flag, @ConstantParameter int length, @ConstantParameter int base, @ConstantParameter int scale) {
        if (asks && ObjectAccess.readByte(FrameFetch.OFF, flag, FLAG) != 0) {
            return;
        }
        int j = index + distance;
        if (BranchProbabilityNode.probability(BranchProbabilityNode.FREQUENT_PROBABILITY, jdk.graal.compiler.core.common.calc.UnsignedMath.belowThan(j, ObjectAccess.readInt(array, length, NamedLocationIdentity.ARRAY_LENGTH_LOCATION)))) {
            Object o = ObjectAccess.readObject(array, Word.unsigned(j).multiply(scale).add(base), ELEMENTS);
            if (first >= 0) {
                fetch(OffsetAddressNode.address(o, first), 1);
            }
            if (second >= 0) {
                fetch(OffsetAddressNode.address(o, second), 1);
            }
            if (third >= 0) {
                fetch(OffsetAddressNode.address(o, third), 1);
            }
        }
    }

    @Snippet
    private static void behindSnippet(@Snippet.NonNullParameter Object array, int index, @Snippet.NonNullParameter Object current, @ConstantParameter int distance, @ConstantParameter int field, @ConstantParameter int first,
                    @ConstantParameter int second, @ConstantParameter boolean asks, @ConstantParameter int flag, @ConstantParameter int length, @ConstantParameter int base, @ConstantParameter int scale) {
        if (asks && ObjectAccess.readByte(FrameFetch.OFF, flag, FLAG) != 0) {
            return;
        }
        int j = index + distance;
        if (BranchProbabilityNode.probability(BranchProbabilityNode.FREQUENT_PROBABILITY, jdk.graal.compiler.core.common.calc.UnsignedMath.belowThan(j, ObjectAccess.readInt(array, length, NamedLocationIdentity.ARRAY_LENGTH_LOCATION)))) {
            Object o = ObjectAccess.readObject(array, Word.unsigned(j).multiply(scale).add(base), ELEMENTS);
            if (BranchProbabilityNode.probability(BranchProbabilityNode.FREQUENT_PROBABILITY, o != null)) {
                Object there = PiNode.piCastNonNull(o, SnippetAnchorNode.anchor());
                if (BranchProbabilityNode.probability(BranchProbabilityNode.FREQUENT_PROBABILITY, SubstrateIntrinsics.loadHub(there) == SubstrateIntrinsics.loadHub(current))) {
                    Object target = ObjectAccess.readObject(there, field, LocationIdentity.any());
                    fetch(OffsetAddressNode.address(target, first), 1);
                    if (second >= 0) {
                        fetch(OffsetAddressNode.address(target, second), 1);
                    }
                }
            }
        }
    }

    @NodeIntrinsic(PrefetchWriteNode.class)
    private static native void fetch(Address address, @ConstantNodeParameter int kind);

    private final class BehindLowering implements NodeLoweringProvider<FetchBehindNode> {
        @Override
        public void lower(FetchBehindNode node, LoweringTool tool) {
            var layout = ConfigurationValues.getObjectLayout();
            Arguments args = new Arguments(behind, node.graph().getGuardsStage(), tool.getLoweringStage());
            args.add("array", node.array);
            args.add("index", node.index);
            args.add("current", node.current);
            args.add("distance", node.distance);
            args.add("field", node.field);
            args.add("first", node.first);
            args.add("second", node.second);
            args.add("asks", FrameGCOptions.FrameFetchLoops.getValue() == 2);
            args.add("flag", layout.getArrayBaseOffset(JavaKind.Byte) + FrameFetch.PLACE + 1);
            args.add("length", layout.getArrayLengthOffset());
            args.add("base", layout.getArrayBaseOffset(JavaKind.Object));
            args.add("scale", layout.getReferenceSize());
            template(tool, node, args).instantiate(tool.getMetaAccess(), node, SnippetTemplate.DEFAULT_REPLACER, args);
        }
    }

    private final class Lowering implements NodeLoweringProvider<FetchAheadNode> {
        @Override
        public void lower(FetchAheadNode node, LoweringTool tool) {
            var layout = ConfigurationValues.getObjectLayout();
            Arguments args = new Arguments(ahead, node.graph().getGuardsStage(), tool.getLoweringStage());
            args.add("array", node.array);
            args.add("index", node.index);
            args.add("distance", node.distance);
            args.add("first", node.first);
            args.add("second", node.second);
            args.add("third", node.third);
            args.add("asks", FrameGCOptions.FrameFetchLoops.getValue() == 2);
            args.add("flag", layout.getArrayBaseOffset(JavaKind.Byte) + FrameFetch.PLACE);
            args.add("length", layout.getArrayLengthOffset());
            args.add("base", layout.getArrayBaseOffset(JavaKind.Object));
            args.add("scale", layout.getReferenceSize());
            template(tool, node, args).instantiate(tool.getMetaAccess(), node, SnippetTemplate.DEFAULT_REPLACER, args);
        }
    }
}
