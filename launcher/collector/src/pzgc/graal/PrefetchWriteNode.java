/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import static jdk.graal.compiler.nodeinfo.InputType.Association;
import static jdk.graal.compiler.nodeinfo.NodeCycles.CYCLES_2;
import static jdk.graal.compiler.nodeinfo.NodeSize.SIZE_2;

import jdk.graal.compiler.core.common.type.StampFactory;
import jdk.graal.compiler.graph.NodeClass;
import jdk.graal.compiler.lir.amd64.AMD64AddressValue;
import jdk.graal.compiler.lir.amd64.AMD64PrefetchOp;
import jdk.graal.compiler.nodeinfo.NodeInfo;
import jdk.graal.compiler.nodes.FixedWithNextNode;
import jdk.graal.compiler.nodes.ValueNode;
import jdk.graal.compiler.nodes.memory.address.AddressNode;
import jdk.graal.compiler.nodes.spi.LIRLowerable;
import jdk.graal.compiler.nodes.spi.NodeLIRBuilderTool;

/** A cache line that will be written soon: fetched with the right to write, on processors of the x86 family. */
@NodeInfo(cycles = CYCLES_2, size = SIZE_2)
public final class PrefetchWriteNode extends FixedWithNextNode implements LIRLowerable {
    public static final NodeClass<PrefetchWriteNode> TYPE = NodeClass.create(PrefetchWriteNode.class);
    /** As in AMD64PrefetchOp: 0 nta, 1 t0, 2 t2, 3 w. */
    private final int kind;
    @Input(Association) AddressNode address;

    public PrefetchWriteNode(ValueNode address, int kind) {
        super(TYPE, StampFactory.forVoid());
        this.address = (AddressNode) address;
        this.kind = kind;
    }

    @Override
    public void generate(NodeLIRBuilderTool gen) {
        gen.getLIRGeneratorTool().append(new AMD64PrefetchOp((AMD64AddressValue) gen.operand(address), kind));
    }
}
