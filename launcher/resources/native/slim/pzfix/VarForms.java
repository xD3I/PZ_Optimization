package pzfix;

import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.graalvm.nativeimage.hosted.Feature;

/**
 * For every native image build, with any collector: --features=pzfix.VarForms -J--add-opens=java.base/java.lang.invoke=ALL-UNNAMED.
 *
 * All VarHandles of one kind (say: a long field of an object, read and written) share one java.lang.invoke.VarForm with a table of
 * their access methods, which the JDK fills on first use. The image builder fills it when it meets a VarHandle (VarHandleFeature),
 * but it reads the elements of an array only once: if it reaches the VarForm through the static field FORM first, it keeps an empty
 * table, and every VarHandle of that kind in the whole image goes through MethodHandle.linkToStatic, with an allocation a call.
 * (It needs nothing but the public Feature interface and the opened package; nothing of GraalVM is changed. On a JDK that looks
 * different inside it says so and lets the build go on.)
 * Which comes first depends on the threads of the analysis. Here all tables are filled before the builder looks at anything.
 */
public final class VarForms implements Feature {
    @Override
    public String getDescription() {
        return "Fills the tables of all VarForms before the analysis";
    }

    @Override
    public void afterRegistration(AfterRegistrationAccess access) {
        int forms = 0, methods = 0;
        try {
            Class<?> form = Class.forName("java.lang.invoke.VarForm");
            Method name = form.getDeclaredMethod("getMemberNameOrNull", int.class), type = form.getDeclaredMethod("getMethodType_V", int.class);
            Field table = form.getDeclaredField("memberName_table");
            name.setAccessible(true);
            type.setAccessible(true);
            table.setAccessible(true);
            for (Class<?> c : handles()) {
                for (Field f : c.getDeclaredFields()) {
                    if (f.getType() != form || !Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    f.setAccessible(true);
                    Object v = f.get(null); // initializes the class, which the table needs
                    if (v == null) {
                        continue;
                    }
                    type.invoke(v, 0);
                    if (table.get(v) != null) {
                        for (VarHandle.AccessMode m : VarHandle.AccessMode.values()) {
                            methods += name.invoke(v, m.ordinal()) != null ? 1 : 0;
                        }
                    }
                    forms++;
                }
            }
        } catch (Throwable e) { // another JDK: the build is as good or as bad as without this
            System.out.println("VarForms: off after " + forms + " tables, " + e);
            return;
        }
        System.out.println("VarForms: " + forms + " tables filled, " + methods + " methods");
    }

    private static List<Class<?>> handles() throws java.io.IOException, ClassNotFoundException {
        List<Class<?>> l = new ArrayList<>();
        try (var s = Files.list(FileSystems.getFileSystem(URI.create("jrt:/")).getPath("/modules/java.base/java/lang/invoke"))) {
            for (Path p : s.sorted().toList()) {
                String n = p.getFileName().toString();
                if (n.startsWith("VarHandle") && n.endsWith(".class")) {
                    l.add(Class.forName("java.lang.invoke." + n.substring(0, n.length() - 6), false, null));
                }
            }
        }
        return l;
    }
}
