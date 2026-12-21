// dev: writes the CompositeMesh / GlModern composite shader sources for glslangValidator (java -cp build/classes:<game jars>:. DumpShaders /tmp/gcsh)
public class DumpShaders {
   public static void main(String[] a) throws Exception {
      String dir = a[0];
      Class<?> cm = Class.forName("pzopt.CompositeMesh");
      for (String f : new String[]{"MESH_CS", "CMD_CS"}) {
         java.lang.reflect.Field fl = cm.getDeclaredField(f);
         fl.setAccessible(true);
         java.nio.file.Files.writeString(java.nio.file.Path.of(dir, f + ".comp"), (String)fl.get(null));
      }
      Class<?> g = Class.forName("pzopt.GlModern");
      Class<?> vc0 = Class.forName("pzopt.GlModern$Variant");
      java.lang.reflect.Method vs = g.getDeclaredMethod("vertexFor", vc0);
      vs.setAccessible(true);
      java.lang.reflect.Field vf = g.getDeclaredField("VARIANTS");
      vf.setAccessible(true);
      Object[] vars = (Object[])vf.get(null);
      Class<?> vc = Class.forName("pzopt.GlModern$Variant");
      java.lang.reflect.Method fs = g.getDeclaredMethod("fragmentSource", vc);
      fs.setAccessible(true);
      for (Object v : vars) {
         String name = (String)field(vc, v, "name");
         boolean mask = (Boolean)field(vc, v, "mask");
         int mesh = (Integer)field(vc, v, "mesh");
         int f = (Integer)field(vc, v, "fs");
         java.nio.file.Files.writeString(java.nio.file.Path.of(dir, name + ".vert"), (String)vs.invoke(null, v));
         java.nio.file.Files.writeString(java.nio.file.Path.of(dir, name + ".frag"), (String)fs.invoke(null, v));
      }
   }

   static Object field(Class<?> c, Object o, String n) throws Exception {
      java.lang.reflect.Field f = c.getDeclaredField(n);
      f.setAccessible(true);
      return f.get(o);
   }
}
