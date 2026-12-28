/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import com.oracle.svm.core.Uninterruptible;
import com.oracle.svm.core.heap.GCCause;

import jdk.graal.compiler.nodes.CallTargetNode.InvokeKind;
import jdk.graal.compiler.nodes.ValueNode;
import jdk.graal.compiler.nodes.graphbuilderconf.GraphBuilderContext;
import jdk.graal.compiler.nodes.graphbuilderconf.NodePlugin;
import jdk.vm.ci.meta.ResolvedJavaMethod;
import org.graalvm.nativeimage.Platform;
import org.graalvm.nativeimage.Platforms;

/**
 * The game's frames as the collector sees them: the builder puts a call of {@link #frameEnd} before every call of the
 * method that hands a finished picture to the drawing thread. The game thread has done its work for the picture then
 * and often waits for the drawing thread anyway, so a collection is cheaper there than in the middle of a frame, and
 * it can keep away from frames that are long already.
 */
public final class FrameHint {
    private static final String CLASS = "Lzombie/core/SpriteRenderer;";
    private static final String METHOD = "pushFrameDown";
    private static final String WORLD = "Lzombie/iso/IsoWorld;";
    private static final String DRAWING = "acquireStateForRendering"; /* on the drawing thread, once per picture */

    /** End of the last frame; 0: no frames (yet, or another program). */
    private static volatile long last;
    /** Length of a usual frame in ns; long ones count little. */
    private static long usual;
    private static boolean calm = true;
    /** The same over some ten seconds, and when the last long picture was. */
    private static long ordinary;
    private static long lastLong;
    private static long frames;
    static long hinted;

    /** The game starts or loads a world: nobody sees single pictures. */
    static volatile boolean loading = true;

    private FrameHint() {
    }

    /** Loading with a large eden: single pictures do not matter, so no collection is placed between them. */
    private static boolean loadsLarge() {
        return loading && FrameGCOptions.FrameLoadEden.getValue() > 0;
    }

    /** On the thread that loads, before the game makes a world. */
    static void worldLoads() {
        loading = true;
    }

    /** On the game thread, before every picture of the world. */
    static void worldPicture() {
        if (loading) {
            loading = false;
            if (FrameGCOptions.FrameLoadEden.getValue() > 0) {
                FramePolicy.loadingEnds();
                GCImpl.getGCImpl().collectOnHint();
            }
        }
    }

    /** On the game thread, once per picture. */
    static void frameEnd() {
        long now = System.nanoTime();
        int ab = FrameGCOptions.FrameAb.getValue();
        if (ab != 0) {
            FrameAb.frameEnd(now, ab);
            FrameFetch.read();
        }
        int longer = FrameGCOptions.FrameLongPictures.getValue();
        if (longer != 0) {
            FrameLong.game(longer);
        }
        pzgc.FrameCores.frameEnd(now, FrameGCOptions.FrameCores.getValue());
        long before = last;
        last = now;
        if (before == 0) {
            usual = 8_000_000;
            ordinary = usual;
            return;
        }
        long length = now - before;
        if (length > 1_000_000_000L) {
            return; /* loading */
        }
        calm = length <= usual + (usual >> 1);
        usual += (Math.min(length, usual * 2) - usual) >> 5;
        ordinary += (Math.min(length, ordinary * 2) - ordinary) >> 10;
        if (length > ordinary * 2) {
            lastLong = now;
        }
        frames++;
        int percent = FrameGCOptions.FrameHintPercent.getValue();
        if (percent == 0 || loadsLarge()) {
            return;
        }
        long used = HeapImpl.getAccounting().getEdenUsedBytes().rawValue();
        long eden = FramePolicy.edenSize().rawValue();
        /* In a row of long frames: later, but never so late that the allocation itself asks for it. */
        if (used >= eden / 100 * (calm ? percent : Math.max(percent, (100 + FrameGCOptions.FrameEdenStretch.getValue()) / 2))) {
            hinted++;
            GCImpl.getGCImpl().collectOnHint();
        }
    }

    /** Percent of the eden that may be used before the allocation asks for a collection. */
    static int stretch() {
        return FrameGCOptions.FrameHintPercent.getValue() != 0 && !loadsLarge() && System.nanoTime() - last < 200_000_000L ? FrameGCOptions.FrameEdenStretch.getValue() : 100;
    }

    /** No heavy second right now (also when there are no pictures at all). */
    static boolean quiet() {
        long now = System.nanoTime();
        return last == 0 || now - last > 1_000_000_000L || usual < ordinary + (ordinary >> 2) && now - lastLong > 500_000_000L;
    }

    /** For the marker: the game is in a frame that takes much longer than usual. */
    @Uninterruptible(reason = "Not attached to the isolate.")
    static boolean inLongFrame() {
        long t = last;
        if (t == 0) {
            return false;
        }
        long since = System.nanoTime() - t;
        return since < 200_000_000L && (!calm || since > usual + (usual >> 1));
    }

    static boolean isHint(GCCause cause) {
        return cause == GCCause.HintedGC;
    }

    @Platforms(Platform.HOSTED_ONLY.class)
    public static final class Plugin implements NodePlugin {
        private ResolvedJavaMethod target;
        private ResolvedJavaMethod drawing;
        private ResolvedJavaMethod loads;
        private ResolvedJavaMethod picture;

        @Override
        public boolean handleInvoke(GraphBuilderContext b, ResolvedJavaMethod method, ValueNode[] args) {
            if (method.getDeclaringClass().getName().equals(WORLD)) {
                if (method.getName().equals("init")) {
                    loads = loads == null ? find(b, FrameHint.class, "worldLoads") : loads;
                    b.handleReplacedInvoke(InvokeKind.Static, loads, new ValueNode[0], false);
                } else if (method.getName().equals("render")) {
                    picture = picture == null ? find(b, FrameHint.class, "worldPicture") : picture;
                    b.handleReplacedInvoke(InvokeKind.Static, picture, new ValueNode[0], false);
                }
                return false;
            }
            if (!method.getDeclaringClass().getName().equals(CLASS)) {
                return false;
            }
            if (method.getName().equals(METHOD)) {
                target = target == null ? find(b, FrameHint.class, "frameEnd") : target;
                b.handleReplacedInvoke(InvokeKind.Static, target, new ValueNode[0], false);
            } else if (method.getName().equals(DRAWING)) {
                drawing = drawing == null ? find(b, FrameCores.class, "drawingThread") : drawing;
                b.handleReplacedInvoke(InvokeKind.Static, drawing, new ValueNode[0], false);
            }
            return false;
        }

        private static ResolvedJavaMethod find(GraphBuilderContext b, Class<?> in, String name) {
            for (ResolvedJavaMethod m : b.getMetaAccess().lookupJavaType(in).getDeclaredMethods(false)) {
                if (m.getName().equals(name)) {
                    return m;
                }
            }
            throw new IllegalStateException(name);
        }
    }
}
