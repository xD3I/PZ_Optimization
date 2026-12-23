package pzopt;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.zip.CRC32;
import zombie.core.skinnedmodel.model.VertexBufferObject;

/** realHair: every style of the shipped pack reads, belongs to a hair model of the game and has sound meshes; the game's model programs link with the hair branch. */
public class RealHairTest {
   public static void main(String[] args) throws Exception {
      Path game = Path.of(System.getenv().getOrDefault("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid"), "media");
      int links = link(game);
      byte[] all = Files.readAllBytes(Path.of("src/media/ui/pzopt/hair/hair.bin"));
      HashMap<String, RealHair.Style> styles = new HashMap<>();
      RealHair.read(all, styles);
      Check.check(styles.size() > 60, "styles " + styles.size());
      HashMap<String, Integer> bones = new HashMap<>() {
         @Override
         public Integer get(Object k) { // (the game's skeleton is not loaded here)
            return computeIfAbsent((String)k, n -> size() + 1);
         }
      };
      HashMap<String, Path> files = new HashMap<>();
      if (Files.isDirectory(game)) {
         for (String dir : new String[] {"hair", "beards"}) {
            for (Path d : new Path[] {game.resolve("models_X/Skinned/" + (dir.equals("hair") ? "Hair" : "Beards"))}) {
               try (var s = Files.list(d)) {
                  s.forEach(f -> files.put("skinned/" + dir + "/" + f.getFileName().toString().toLowerCase().replaceFirst("\\.x$", ""), f));
               }
            }
         }
      }
      int most = 0;
      for (RealHair.Style s : styles.values()) {
         byte[] raw = RealHair.inflate(Arrays.copyOfRange(all, (int)s.offset, (int)s.offset + s.packed), s.size);
         RealHair.Mesh[] m = RealHair.meshes(raw, bones, s.place);
         Check.check(m.length == 2, s.name + ": two levels");
         for (int l = 0; l < 2; l++) {
            int n = m[l].vertices().numVertices, stride = m[l].vertices().buffer.capacity() / Math.max(1, m[l].vertices().numVertices);
            ByteBuffer b = m[l].vertices().buffer;
            Check.check(stride == 64 && m[l].elements().length % 3 == 0, s.name + ": layout");
            for (int e : m[l].elements()) {
               Check.check(e >= 0 && e < n, s.name + ": index " + e + " of " + n);
            }
            for (int i = 0; i < n; i++) {
               float x = b.getFloat(i * 64), y = b.getFloat(i * 64 + 4), z = b.getFloat(i * 64 + 8);
               float w = b.getFloat(i * 64 + 24) + b.getFloat(i * 64 + 28) + b.getFloat(i * 64 + 32);
               Check.check(Math.abs(x) < 0.4F && y > 0.2F && y < 1.2F && Math.abs(z) < 0.4F, s.name + ": a vertex at " + x + "," + y + "," + z);
               Check.check(Math.abs(w - 1F) < 1e-4F, s.name + ": weights " + w);
               int hu = (int)Math.floor(b.getFloat(i * 64 + 56)) / 16, hv = (int)Math.floor(b.getFloat(i * 64 + 60)) / 4; float fv = b.getFloat(i * 64 + 60) % 1F;
               Check.check(hu + hv * 8 == s.place && s.place < styles.size() && fv < 0.5F, s.name + ": its lock map " + s.place + " in the texture coordinates, " + hu + "," + hv);
            }
            most = Math.max(most, m[l].elements().length / 3);
         }
         Check.check(m[1].elements().length < m[0].elements().length * 0.85F, s.name + ": the second level is lighter: " + m[1].elements().length / 3 + " of " + m[0].elements().length / 3);
         if (!files.isEmpty()) {
            Path f = files.get(s.name);
            Check.check(f != null, s.name + ": a hair model of the game");
            CRC32 c = new CRC32();
            c.update(Files.readAllBytes(f));
            Check.check((int)c.getValue() == s.crc, s.name + ": made from this version of the game's model");
         }
      }
      Check.check(most <= 4000, "triangles at most " + most);
      System.out.println("RealHairTest ok (" + styles.size() + " styles, at most " + most + " triangles, " + links + " links)");
   }

   private static int link(Path game) throws Exception {
      Path check = Path.of("/tmp/glslcheck");
      EntityShadowShaderTest.dir = game.resolve("shaders");
      if (!Files.isExecutable(check) || !Files.isDirectory(EntityShadowShaderTest.dir)) {
         System.out.println("RealHairTest: no /tmp/glslcheck or game shaders, the programs not linked");
         return 0;
      }
      RealHair.noCompileCheck = true;
      LiquidBody.noCompileCheck = true;
      EntityShadow.noCompileCheck = true;
      EntityShadow.testGl43 = true;
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      int n = 0;
      Path built = Path.of("build/classes/media/shaders");
      if (Files.exists(built.resolve("pzopt_horde.frag"))) {
         EntityShadowShaderTest.modDir = built;
         for (String[] pr : new String[][] {{"pzopt_horde.vert", "pzopt_horde.frag"}, {"pzopt_horde_static.vert", "pzopt_horde.frag"}, {"pzopt_hordeu.vert", "pzopt_hordeu.frag"}}) {
            for (int wet = 0; wet < 2; wet++) {
               List<String> fu = new ArrayList<>();
               EntityShadowShaderTest.UNIT_NAMES.clear();
               String v = EntityShadowShaderTest.resolve(pr[0], new ArrayList<>()), f = EntityShadowShaderTest.resolve(pr[1], fu);
               if (wet == 1) {
                  v = LiquidBody.patchShader(pr[0], v);
                  f = LiquidBody.patchShader(pr[1], f);
               }
               v = RealHair.patchShader(pr[0], v);
               f = RealHair.patchShader(pr[1], f);
               Check.check(v.contains("pzHp = ") && f.contains("pzHair = float(pzoptDraws[pzoptDraw].ibase.z)") && !f.contains("uniform float pzHair"), pr[1] + ": hair from the draw's record");
               n += link(check, mesa, pr[0] + (wet == 1 ? " + wet" : ""), v, pr[1], f, fu);
            }
         }
         EntityShadowShaderTest.modDir = null;
      }
      for (int with = 0; with < 4; with++) {
         for (String[] pr : new String[][] {{"basicEffect.vert", "basicEffect.frag"}, {"basicEffect_static.vert", "basicEffect.frag"}}) {
            List<String> vu = new ArrayList<>(), fu = new ArrayList<>();
            EntityShadowShaderTest.UNIT_NAMES.clear();
            String v = EntityShadowShaderTest.resolve(pr[0], vu), f = EntityShadowShaderTest.resolve(pr[1], fu);
            if ((with & 1) != 0) {
               v = EntityShadow.patchShader("media/shaders/" + pr[0], v);
               f = EntityShadow.patchShader("media/shaders/" + pr[1], f);
            }
            if ((with & 2) != 0) {
               v = LiquidBody.patchShader("media/shaders/" + pr[0], v);
               f = LiquidBody.patchShader("media/shaders/" + pr[1], f);
            }
            v = RealHair.patchShader("media/shaders/" + pr[0], v);
            f = RealHair.patchShader("media/shaders/" + pr[1], f);
            Check.check(v.contains("pzHp = ") && f.contains("pzHairSurface(texSample") && f.contains("col = pzHairColour("), pr[0] + ": patched");
            n += link(check, mesa, pr[0] + ((with & 1) != 0 ? " + shadows" : "") + ((with & 2) != 0 ? " + wet" : ""), v, pr[1], f, fu);
         }
      }
      String animal = Files.readString(EntityShadowShaderTest.dir.resolve("animalEffect.frag"));
      Check.check(RealHair.patchShader("media/shaders/animalEffect.frag", animal).equals(animal), "animals stay");
      return n;
   }

   private static int link(Path check, Path mesa, String name, String v, String fragment, String f, List<String> units) throws Exception {
      List<String> files = new ArrayList<>(List.of(check.toString(), Files.writeString(Path.of("/tmp/pzrh.vert"), v).toString(), Files.writeString(Path.of("/tmp/pzrh_" + fragment), f).toString()));
      for (int i = 0; i < units.size(); i++) {
         files.add(Files.writeString(Path.of("/tmp/pzrh_inc" + i + "_" + fragment), units.get(i)).toString());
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

}
