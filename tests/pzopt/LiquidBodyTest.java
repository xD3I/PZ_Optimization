package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.util.vector.Matrix4f;

/** liquidBodies: a place on a body goes to the rest pose and back, and the game's model programs link with the wet look, with and without the shadows' patch in front. */
public class LiquidBodyTest {
   public static void main(String[] args) throws Exception {
      java.util.Random r = new java.util.Random(7);
      float[] w = new float[3], m = new float[3], skin = new float[12], rest = new float[3];
      for (int i = 0; i < 2000; i++) {
         float ang = r.nextFloat() * 6.3F, sc = 0.4F + r.nextFloat(), x = r.nextFloat() - 0.5F, y = r.nextFloat() - 0.5F, z = r.nextFloat() - 0.5F;
         LiquidBody.toWorld(ang, sc, x, y, z, w, 0);
         LiquidBody.toModel(ang, sc, w[0], w[1], w[2], m);
         Check.check(near(m[0], x) && near(m[1], y) && near(m[2], z), "model -> world -> model " + x + " " + y + " " + z + " -> " + m[0] + " " + m[1] + " " + m[2]);
         Check.check(near(w[2], y * 1.5F * sc), "the model's y is the height");
         // a bone turned about two axes and moved, a rest offset
         Matrix4f a = new Matrix4f(), b = new Matrix4f();
         double p = r.nextFloat() * 6, q = r.nextFloat() * 6;
         a.m00 = (float)Math.cos(p);
         a.m01 = -(float)Math.sin(p);
         a.m10 = (float)Math.sin(p);
         a.m11 = (float)Math.cos(p);
         a.m03 = r.nextFloat();
         a.m13 = r.nextFloat();
         b.m11 = (float)Math.cos(q);
         b.m12 = -(float)Math.sin(q);
         b.m21 = (float)Math.sin(q);
         b.m22 = (float)Math.cos(q);
         b.m23 = r.nextFloat();
         LiquidBody.mul(a, b, skin);
         float[] v = {x, y, z};
         Check.check(LiquidBody.solve(skin, v, rest), "a turned bone has an inverse");
         for (int k = 0; k < 3; k++) {
            float back = skin[k * 4] * rest[0] + skin[k * 4 + 1] * rest[1] + skin[k * 4 + 2] * rest[2] + skin[k * 4 + 3];
            Check.check(near(back, v[k]), "rest pose -> model " + back + " " + v[k]);
         }
         // the game multiplies offset · bone in LWJGL's order (AnimationPlayer): the same matrix
         Matrix4f g = Matrix4f.mul(b, a, new Matrix4f());
         Check.check(near(g.m00, skin[0]) && near(g.m01, skin[1]) && near(g.m12, skin[6]) && near(g.m23, skin[11]) && near(g.m03, skin[3]), "the game's palette matrix");
      }
      Path check = Path.of("/tmp/glslcheck");
      EntityShadowShaderTest.dir = Path.of(System.getenv().getOrDefault("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid"), "media", "shaders");
      if (!Files.isExecutable(check) || !Files.isDirectory(EntityShadowShaderTest.dir)) {
         System.out.println("LiquidBodyTest ok (no /tmp/glslcheck or game shaders: the programs not linked)");
         return;
      }
      LiquidBody.noCompileCheck = true;
      EntityShadow.noCompileCheck = true;
      EntityShadow.testGl43 = true;
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      int n = 0;
      Path built = Path.of("build/classes/media/shaders"), game = EntityShadowShaderTest.dir;
      if (Files.exists(built.resolve("pzopt_horde.frag"))) { // the horde batch's programs, the rain alone
         EntityShadowShaderTest.modDir = built;
         for (String[] pr : new String[][] {{"pzopt_horde.vert", "pzopt_horde.frag"}, {"pzopt_horde_static.vert", "pzopt_horde.frag"}, {"pzopt_hordeu.vert", "pzopt_hordeu.frag"}}) {
            List<String> fu = new ArrayList<>();
            EntityShadowShaderTest.UNIT_NAMES.clear();
            String v = LiquidBody.patchShader(pr[0], EntityShadowShaderTest.resolve(pr[0], new ArrayList<>())), f = LiquidBody.patchShader(pr[1], EntityShadowShaderTest.resolve(pr[1], fu));
            Check.check(f.contains("pzWetR = vec4(pzoptDraws") && !f.contains("uniform vec4 pzWet"), pr[1] + ": the wet comes from the record");
            n += link(check, mesa, pr[0], v, pr[1], f, fu);
         }
         EntityShadowShaderTest.modDir = null;
      }
      for (int es = 0; es < 2; es++) {
         for (String[] pr : new String[][] {{"basicEffect.vert", "basicEffect.frag"}, {"basicEffect_static.vert", "basicEffect.frag"}, {"animalEffect.vert", "animalEffect.frag"}}) {
            List<String> vu = new ArrayList<>(), fu = new ArrayList<>();
            EntityShadowShaderTest.UNIT_NAMES.clear();
            String v = EntityShadowShaderTest.resolve(pr[0], vu), f = EntityShadowShaderTest.resolve(pr[1], fu);
            if (es == 1) {
               v = EntityShadow.patchShader("media/shaders/" + pr[0], v);
               f = EntityShadow.patchShader("media/shaders/" + pr[1], f);
            }
            v = LiquidBody.patchShader("media/shaders/" + pr[0], v);
            f = LiquidBody.patchShader("media/shaders/" + pr[1], f);
            Check.check(v.contains("pzWp = vertex.xyz") && f.contains("pzWetAlbedo(col, normal)") && f.contains("col += pzWetGloss("), pr[0] + ": patched");
            n += link(check, mesa, pr[0] + (es == 1 ? " + shadows" : ""), v, pr[1], f, fu);
         }
      }
      System.out.println("LiquidBodyTest ok (" + n + " links)");
   }

   private static int link(Path check, Path mesa, String name, String v, String fragment, String f, List<String> units) throws Exception {
      List<String> files = new ArrayList<>(List.of(check.toString(), Files.writeString(Path.of("/tmp/pzlb.vert"), v).toString(), Files.writeString(Path.of("/tmp/pzlb_" + fragment), f).toString()));
      for (int i = 0; i < units.size(); i++) {
         files.add(Files.writeString(Path.of("/tmp/pzlb_inc" + i + "_" + fragment), units.get(i)).toString());
      }
      int n = 0;
      for (int k = 0; k < (Files.exists(mesa) ? 2 : 1); k++) {
         ProcessBuilder pb = new ProcessBuilder(files);
         if (k == 1) {
            pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
            pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
         }
         String out = RipplesLinkTest.run(pb);
         Check.check(out.contains("link ok"), name + (k == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
         n++;
      }
      return n;
   }

   private static boolean near(float a, float b) {
      return Math.abs(a - b) < 2e-3F;
   }
}
