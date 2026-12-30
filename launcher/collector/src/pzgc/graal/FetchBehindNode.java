/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import static jdk.graal.compiler.nodeinfo.NodeCycles.CYCLES_8;
import static jdk.graal.compiler.nodeinfo.NodeSize.SIZE_32;

import jdk.graal.compiler.core.common.type.StampFactory;
import jdk.graal.compiler.graph.NodeClass;
import jdk.graal.compiler.nodeinfo.NodeInfo;
import jdk.graal.compiler.nodes.FixedWithNextNode;
import jdk.graal.compiler.nodes.ValueNode;
import jdk.graal.compiler.nodes.spi.Lowerable;

/** Asks for the object behind a field of the object that lies some places ahead in an array. */
@NodeInfo(cycles = CYCLES_8, size = SIZE_32)
public final class FetchBehindNode extends FixedWithNextNode implements Lowerable {
    public static final NodeClass<FetchBehindNode> TYPE = NodeClass.create(FetchBehindNode.class);
    @Input ValueNode array;
    @Input ValueNode index;
    /** The element of this pass: only an element of the same class certainly has the field. */
    @Input ValueNode current;
    final int distance;
    /** Where the field lies. */
    final int field;
    /** Where the object behind it is read, -1: no second place. */
    final int first;
    final int second;

    public FetchBehindNode(ValueNode array, ValueNode index, ValueNode current, int distance, int field, int first, int second) {
        super(TYPE, StampFactory.forVoid());
        this.array = array;
        this.index = index;
        this.current = current;
        this.distance = distance;
        this.field = field;
        this.first = first;
        this.second = second;
    }
}
