/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import org.graalvm.nativeimage.ImageSingletons;
import org.graalvm.nativeimage.Platform;
import org.graalvm.word.Pointer;

import jdk.graal.compiler.nodes.ConstantNode;
import jdk.graal.compiler.nodes.FixedWithNextNode;
import jdk.graal.compiler.nodes.ValueNode;
import jdk.graal.compiler.nodes.PrefetchAllocateNode;
import jdk.graal.compiler.nodes.memory.address.OffsetAddressNode;
import jdk.graal.compiler.nodes.graphbuilderconf.GraphBuilderConfiguration.Plugins;
import jdk.graal.compiler.nodes.graphbuilderconf.GraphBuilderContext;
import jdk.graal.compiler.nodes.graphbuilderconf.InvocationPlugin;
import jdk.graal.compiler.nodes.graphbuilderconf.InvocationPlugins.Registration;
import jdk.vm.ci.meta.ResolvedJavaMethod;
import pzgc.graal.PrefetchWriteNode;

/** Asks the processor for a cache line that will be needed soon. */
public final class FramePrefetch {
    private FramePrefetch() {
    }

    /** An instruction, not a call: see {@link #register}. A line that will be read and then written. */
    public static native void prefetch(Pointer address);

    /** The same, for a line that will only be read. */
    public static native void prefetchRead(Pointer address);

    public static void register(Plugins plugins) {
        Registration r = new Registration(plugins.getInvocationPlugins(), FramePrefetch.class);
        r.register(plugin("prefetch", 3));
        r.register(plugin("prefetchRead", 1));
    }

    private static InvocationPlugin.RequiredInlineOnlyInvocationPlugin plugin(String name, int kind) {
        return new InvocationPlugin.RequiredInlineOnlyInvocationPlugin(name, Pointer.class) {
            @Override
            public boolean apply(GraphBuilderContext b, ResolvedJavaMethod targetMethod, Receiver receiver, ValueNode address) {
                ValueNode at = b.add(new OffsetAddressNode(address, b.add(ConstantNode.forLong(0))));
                b.add(isX86() ? new PrefetchWriteNode(at, kind) : new PrefetchAllocateNode(at));
                return true;
            }
        };
    }

    private static boolean isX86() {
        return ImageSingletons.lookup(Platform.class) instanceof Platform.AMD64;
    }
}
