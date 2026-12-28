/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import static jdk.graal.compiler.nodeinfo.NodeCycles.CYCLES_8;
import static jdk.graal.compiler.nodeinfo.NodeSize.SIZE_4;

import jdk.graal.compiler.graph.NodeClass;
import jdk.graal.compiler.nodeinfo.NodeInfo;
import jdk.graal.compiler.nodes.gc.SerialWriteBarrierNode;
import jdk.graal.compiler.nodes.memory.address.AddressNode;

/** A barrier for several references at once (or for an object as a whole): there is no single value at the address to go by. */
@NodeInfo(cycles = CYCLES_8, size = SIZE_4)
public final class UnfilteredWriteBarrierNode extends SerialWriteBarrierNode {
    public static final NodeClass<UnfilteredWriteBarrierNode> TYPE = NodeClass.create(UnfilteredWriteBarrierNode.class);

    public UnfilteredWriteBarrierNode(AddressNode address, boolean precise) {
        super(TYPE, address, precise);
    }
}
