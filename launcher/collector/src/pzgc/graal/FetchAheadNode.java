/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import static jdk.graal.compiler.nodeinfo.NodeCycles.CYCLES_4;
import static jdk.graal.compiler.nodeinfo.NodeSize.SIZE_16;

import jdk.graal.compiler.core.common.type.StampFactory;
import jdk.graal.compiler.graph.NodeClass;
import jdk.graal.compiler.nodeinfo.NodeInfo;
import jdk.graal.compiler.nodes.FixedWithNextNode;
import jdk.graal.compiler.nodes.ValueNode;
import jdk.graal.compiler.nodes.spi.Lowerable;

/** Asks for the object that lies some places ahead in an array: only cache lines, no result. */
@NodeInfo(cycles = CYCLES_4, size = SIZE_16)
public final class FetchAheadNode extends FixedWithNextNode implements Lowerable {
    public static final NodeClass<FetchAheadNode> TYPE = NodeClass.create(FetchAheadNode.class);
    @Input ValueNode array;
    @Input ValueNode index;
    /** Places ahead, negative in a loop that counts down. */
    final int distance;
    /** Where in the object the loop reads, at most three different places, -1: none. */
    final int first;
    final int second;
    final int third;

    public FetchAheadNode(ValueNode array, ValueNode index, int distance, int first, int second, int third) {
        super(TYPE, StampFactory.forVoid());
        this.array = array;
        this.index = index;
        this.distance = distance;
        this.first = first;
        this.second = second;
        this.third = third;
    }
}
