/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc.graal;

import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import com.oracle.svm.core.meta.SharedField;
import com.oracle.svm.core.meta.SharedMethod;

import jdk.graal.compiler.core.common.cfg.CFGLoop;
import jdk.graal.compiler.graph.Node;
import jdk.graal.compiler.nodes.GraphState;
import jdk.graal.compiler.nodes.LoopBeginNode;
import jdk.graal.compiler.nodes.PiNode;
import jdk.graal.compiler.nodes.StructuredGraph;
import jdk.graal.compiler.nodes.ValueNode;
import jdk.graal.compiler.nodes.cfg.HIRBlock;
import jdk.graal.compiler.nodes.extended.LoadHubNode;
import jdk.graal.compiler.nodes.java.InstanceOfNode;
import jdk.graal.compiler.nodes.java.LoadFieldNode;
import jdk.graal.compiler.nodes.java.LoadIndexedNode;
import jdk.graal.compiler.nodes.java.MethodCallTargetNode;
import jdk.graal.compiler.nodes.java.StoreFieldNode;
import jdk.graal.compiler.nodes.loop.InductionVariable;
import jdk.graal.compiler.nodes.loop.Loop;
import jdk.graal.compiler.nodes.loop.LoopsData;
import jdk.graal.compiler.phases.BasePhase;
import jdk.graal.compiler.phases.tiers.HighTierContext;
import jdk.vm.ci.meta.JavaKind;
import pzgc.FrameGCOptions;

/**
 * for (i...) { o = array[i]; ... o.field ... }: the objects of a list lie anywhere in the heap, the processor cannot
 * guess the next one. After the load of array[i] the program asks for the cache lines of array[i + n] that this loop
 * reads. It changes nothing but the caches.
 */
final class FetchAheadPhase extends BasePhase<HighTierContext> {
    static final AtomicInteger PLACES = new AtomicInteger();
    static final AtomicInteger BEHIND = new AtomicInteger();
    private static final int LINE = 64;

    @Override
    public Optional<NotApplicable> notApplicableTo(GraphState graphState) {
        return ALWAYS_APPLICABLE;
    }

    @Override
    protected void run(StructuredGraph graph, HighTierContext context) {
        if (!graph.hasNode(LoopBeginNode.TYPE) || graph.method() instanceof SharedMethod m && m.isUninterruptible()) {
            return;
        }
        LoopsData data = null;
        for (LoadIndexedNode load : graph.getNodes().filter(LoadIndexedNode.class).snapshot()) {
            if (load.elementKind() != JavaKind.Object) {
                continue;
            }
            TreeSet<Integer> read = new TreeSet<>();
            placesRead(load, read, 0);
            if (read.isEmpty()) {
                continue;
            }
            if (data == null) {
                data = context.getLoopsDataProvider().getLoopsData(graph);
            }
            HIRBlock block = data.getCFG().blockFor(load);
            CFGLoop<HIRBlock> inner = block == null ? null : block.getLoop();
            if (inner == null) {
                continue;
            }
            Loop loop = data.loop(inner);
            ValueNode index = load.index();
            while (index instanceof PiNode pi) {
                index = pi.object();
            }
            InductionVariable iv = loop.getInductionVariables().get(index);
            if (iv == null || !iv.isConstantStride() || Math.abs(iv.constantStride()) > 4 || iv.constantStride() == 0 || loop.localLoopFrequency() < 3) {
                continue;
            }
            int[] at = {-1, -1, -1};
            int n = 0;
            int last = -LINE;
            for (int offset : read) { /* the start of the object within its line is not known: nearly a line apart is another line */
                if (n < at.length && offset - last >= LINE - 16) {
                    at[n++] = offset;
                    last = offset;
                }
            }
            int size = loop.size();
            int ahead = size < 100 ? 8 : size < 400 ? 4 : 2;
            graph.addAfterFixed(load, graph.add(new FetchAheadNode(load.array(), load.index(), (int) iv.constantStride() * ahead, at[0], at[1], at[2])));
            PLACES.incrementAndGet();
            if (FrameGCOptions.FrameFetchDepth.getValue() > 1) {
                fetchBehind(graph, data, loop, load, load, (int) iv.constantStride() * (ahead / 2), new int[]{0});
            }
        }
    }

    /** The objects behind the fields of the element, when the same loop looks at them. */
    private static void fetchBehind(StructuredGraph graph, LoopsData data, Loop loop, LoadIndexedNode load, ValueNode value, int distance, int[] made) {
        for (Node use : value.usages().snapshot()) {
            if (use instanceof PiNode pi && pi.object() == value) {
                fetchBehind(graph, data, loop, load, pi, distance, made);
            } else if (use instanceof LoadFieldNode f && f.object() == value && f.getStackKind() == JavaKind.Object && made[0] < 4) {
                HIRBlock block = data.getCFG().getNodeToBlock().isNew(f) ? null : data.getCFG().blockFor(f);
                TreeSet<Integer> read = new TreeSet<>();
                placesRead(f, read, 0);
                if (block == null || block.getLoop() != loop.getCFGLoop() || read.isEmpty()) {
                    continue;
                }
                int first = read.first();
                Integer second = read.ceiling(first + LINE - 16);
                graph.addAfterFixed(f, graph.add(new FetchBehindNode(load.array(), load.index(), f.object(), distance, ((SharedField) f.field()).getLocation(), first, second == null ? -1 : second)));
                made[0]++;
                BEHIND.incrementAndGet();
            }
        }
    }

    /** Offsets in the object that are read or written through this value. */
    private static void placesRead(ValueNode value, TreeSet<Integer> read, int depth) {
        for (Node use : value.usages()) {
            if (use instanceof LoadFieldNode f && f.object() == value) {
                read.add(((SharedField) f.field()).getLocation());
            } else if (use instanceof StoreFieldNode f && f.object() == value) {
                read.add(((SharedField) f.field()).getLocation());
            } else if (use instanceof LoadHubNode || use instanceof InstanceOfNode || use instanceof MethodCallTargetNode c && !c.isStatic() && c.receiver() == value) {
                read.add(0);
            } else if (use instanceof PiNode pi && pi.object() == value && depth < 8) {
                placesRead(pi, read, depth + 1);
            }
        }
    }
}
