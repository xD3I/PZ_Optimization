package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Entity shadows: every model program the patch touches (character, animal, vehicle, wheel; skinned and static vertex
 * units) compiles, links and validates with the real driver, headless (/tmp/glslcheck, tools/hdr/glslcheck.c), the
 * includes resolved as ShaderUnit does (the .h inline, each .glsl a unit of its own), with and without the HDR glint patch
 * of the vehicle fragments on top. Skipped when the checker or the game shaders are missing.
 */
public class EntityShadowShaderTest {
   static Path dir;
   /** A mod's shader folder searched before the game's (the mod programs of issue #157), null for the stock programs. */
   static Path modDir;

   public static void main(String[] args) throws Exception {
      Path check = Path.of("/tmp/glslcheck");
      dir = Path.of(System.getenv().getOrDefault("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid"), "media", "shaders");
      if (!Files.isExecutable(check) || !Files.isDirectory(dir)) {
         System.out.println("EntityShadowShaderTest skipped (no /tmp/glslcheck or game shaders)");
         return;
      }
      EntityShadow.noCompileCheck = true;
      EntityShadow.testBindless = Boolean.getBoolean("es.bindless");
      EntityShadow.testGl43 = Boolean.getBoolean("es.gl43");
      String[][] programs = {{"basicEffect.vert", "basicEffect.frag"}, {"basicEffect_static.vert", "basicEffect.frag"}, {"animalEffect.vert", "animalEffect.frag"},
         {"vehicle.vert", "vehicle.frag"}, {"vehicle_static.vert", "vehicle.frag"}, {"vehicle_multiuv_static.vert", "vehicle_multiuv.frag"},
         {"vehicle_norandom_multiuv_static.vert", "vehicle_norandom_multiuv.frag"}, {"vehicle_multiuv_noreflect_static.vert", "vehicle_multiuv_noreflect.frag"},
         {"vehicle_norandom_multiuv_noreflect_static.vert", "vehicle_norandom_multiuv_noreflect.frag"}, {"vehicle_noreflect.vert", "vehicle_noreflect.frag"},
         {"vehicle_noreflect_static.vert", "vehicle_noreflect.frag"}, {"vehiclewheel.vert", "vehiclewheel.frag"}, {"vehiclewheel_static.vert", "vehiclewheel.frag"}};
      int n = 0;
      for (String[] pr : programs) {
         if (!Files.exists(dir.resolve(pr[0])) || !Files.exists(dir.resolve(pr[1]))) {
            continue;
         }
         List<String> vUnits = new ArrayList<>(), fUnits = new ArrayList<>();
         UNIT_NAMES.clear();
         String v = EntityShadow.patchShader("media/shaders/" + pr[0], resolve(pr[0], vUnits));
         String f = EntityShadow.patchShader("media/shaders/" + pr[1], resolve(pr[1], fUnits));
         Check.check(v.contains("pzEsW = (pzEsClipToWorld"), pr[0] + ": the vertex unit was patched");
         // the game's ShaderBufferData (every program on GL 4.3) builds a parameter per active uniform and has no entry for
         // the shadow samplers: one made the game fail at start (es-self1, 2026-10-07)
         for (String bad : new String[] {"sampler2DShadow", "samplerCubeShadow", "sampler2DArrayShadow", "sampler1DShadow"}) {
            Check.check(!v.contains(bad) && !f.contains(bad), pr[1] + ": no " + bad + " (ShaderBufferData has no entry for it)");
         }
         // the game validates the program right after the link, its sampler2Ds on unit 0: a sampler of another type without its
         // own unit, or a bindless sampler uniform (0 = unit 0 until its handle is set), fails AMD / Windows' validation and the
         // game deletes the program (every character, car and item invisible, eceb5cf2); NVIDIA and Mesa pass it, so check the text
         for (String src : new String[] {v, f}) {
            Check.check(!src.contains("bindless_sampler"), pr[0] + " / " + pr[1] + ": no layout(bindless_sampler) uniform (handles as uvec2)");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(layout\\s*\\(([^)]*)\\)\\s*)?uniform\\s+([iu]?sampler\\w+)\\s+(\\w+)").matcher(src);
            while (m.find()) {
               boolean ok = m.group(3).equals("sampler2D") || m.group(2) != null && m.group(2).contains("binding");
               Check.check(ok, pr[0] + " / " + pr[1] + ": " + m.group(3) + " " + m.group(4) + " has no unit of its own (layout(binding))");
            }
            // the game's ShaderBufferData (every program on GL 4.3) builds an entry per active uniform and knows only these
            // types: any other (uint, uvec2, ivec2, mat2...) is a null entry and the game fails at start (uvec2 handles, 2026-10-08)
            java.util.regex.Matcher u = java.util.regex.Pattern.compile("(?m)^\\s*(?:layout\\s*\\([^)]*\\)\\s*)?uniform\\s+(\\w+)\\s").matcher(src);
            while (u.find()) {
               Check.check(u.group(1).matches("bool|int|float|vec[234]|mat[34]|[iu]?sampler\\w+"), pr[0] + " / " + pr[1] + ": uniform type " + u.group(1) + " is unknown to the game's ShaderBufferData");
            }
         }
         Check.check(f.contains("pzEsAmbient(AmbientColour)") && (f.startsWith("#version 330 compatibility") || f.startsWith("#version 420 compatibility") || f.startsWith("#version 430 compatibility")), pr[1] + ": the fragment unit was patched");
         if (pr[1].startsWith("basicEffect") || pr[1].startsWith("animalEffect")) {
            Check.check(f.contains("lighting *= pzEsTorchShade();"), pr[1] + ": the torch shadows on the clamped lighting");
            Check.check(f.contains("pzEsAmbient(AmbientColour) * pzEsAoAt()"), pr[1] + ": the capsule occlusion on the ambient");
         }
         for (int hdr = 0; hdr < 2; hdr++) {
            String ff = f;
            if (hdr == 1) {
               String h = Hdr.patchVehicle(f);
               if (h == null) {
                  continue;
               }
               ff = h;
            }
            List<String> files = new ArrayList<>();
            files.add(check.toString());
            files.add(Files.writeString(Path.of("/tmp/pzes_" + pr[0]), v).toString());
            files.add(Files.writeString(Path.of("/tmp/pzes_" + hdr + "_" + pr[1]), ff).toString());
            for (int i = 0; i < fUnits.size(); i++) {
               files.add(Files.writeString(Path.of("/tmp/pzes_inc" + i + "_" + pr[1]), fUnits.get(i)).toString());
            }
            Process p = new ProcessBuilder(files).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes());
            p.waitFor();
            Check.check(out.contains("link ok") && out.contains("validate ok"), pr[0] + " + " + pr[1] + (hdr == 1 ? " (+ HDR glint)" : "") + " link with the driver:\n" + out);
            n++;
         }
      }
      Check.check(n >= 13, "programs linked: " + n);
      int m = modPrograms(check);
      System.out.println("EntityShadowShaderTest ok (" + n + " programs, " + m + " mod programs)");
   }

   /**
    * Issue #157: car mods with their own model program (Filibuster Rhymes' Certified Used Cars, KI5's damnlib, Vanilla Vehicles Animated, PFHD
    * trailer cargo, from the Workshop folder when installed) stood lit in the sun shadows: the name rule left them stock.
    * Their units now patch through modTarget and link with the driver; a stock-named unit outside the rule (door) and a
    * game file stay untouched.
    */
   static int modPrograms(Path check) throws Exception {
      Path ws = Path.of(System.getenv().getOrDefault("PZ_WORKSHOP", "/games/steamapps/workshop/content/108600"));
      String[][] programs = {
         {"3171167894/mods/damnlib/common/media/shaders", "damn_vehicle_shader.vert", "damn_vehicle_shader.frag"},
         {"3171167894/mods/damnlib/common/media/shaders", "damn_vehicle_shader_static.vert", "damn_vehicle_shader.frag"},
         {"3171167894/mods/damnlib/common/media/shaders", "damn_vehicle_noreflect_shader_static.vert", "damn_vehicle_noreflect_shader.frag"},
         {"3171167894/mods/damnlib/common/media/shaders", "damn_wheel_shader_static.vert", "damn_wheel_shader.frag"},
         {"3281755175/mods/VanillaVehiclesAnimated/42/media/shaders", "vva_fixetex_static.vert", "vva_fixetex.frag"},
         {"3281755175/mods/VanillaVehiclesAnimated/42/media/shaders", "vva_armor_static.vert", "vva_armor.frag"},
         {"3806955469/mods/PFHDTrueCargo/common/media/shaders", "trailercargo_car_black_static.vert", "trailercargo_car_black.frag"},
         // the reporter's mod: Filibuster Rhymes' Certified Used Cars (B42.22), vehicle_multiuv + a paint fix under fr_* names
         {"3683878228/mods/B42FRUsedCarsAnimAlpha/42/media/shaders", "fr_vehicle_multiuv_static.vert", "fr_vehicle_multiuv.frag"},
         {"3683878228/mods/B42FRUsedCarsAnimAlpha/42/media/shaders", "fr_vehicle_multiuv.vert", "fr_vehicle_multiuv.frag"},
         {"3683878228/mods/B42FRUsedCarsAnimAlpha/42/media/shaders", "fr_vehicle_multiuv_noreflect_static.vert", "fr_vehicle_multiuv_noreflect.frag"},
         {"3683878228/mods/B42FRUsedCarsAnimAlpha/42/media/shaders", "fr_vehiclewheel_static.vert", "fr_vehiclewheel.frag"}};
      int n = 0;
      try {
         for (String[] pr : programs) {
            modDir = ws.resolve(pr[0]);
            if (!Files.exists(modDir.resolve(pr[1])) || !Files.exists(modDir.resolve(pr[2]))) {
               continue;
            }
            Check.check(!EntityShadow.target(pr[1]) && !EntityShadow.target(pr[2]), pr[1] + ": outside the name rule (the issue)");
            EntityShadow.MOD_FILE = f -> true;
            EntityShadow.SOURCE = f -> {
               try {
                  return Files.readString(find(f.substring(f.lastIndexOf('/') + 1)));
               } catch (Exception e) {
                  return null;
               }
            };
            List<String> vUnits = new ArrayList<>(), fUnits = new ArrayList<>();
            UNIT_NAMES.clear();
            String v = EntityShadow.patchShader("media/shaders/" + pr[1], resolve(pr[1], vUnits));
            String f = EntityShadow.patchShader("media/shaders/" + pr[2], resolve(pr[2], fUnits));
            Check.check(v.contains("pzEsW = (pzEsClipToWorld"), pr[1] + ": the mod's vertex unit was patched");
            Check.check(f.contains("pzEsAmbient(AmbientColour)"), pr[2] + ": the mod's fragment unit was patched");
            // the same file served from the game folder stays stock
            EntityShadow.MOD_FILE = x -> false;
            String raw = resolve(pr[2], new ArrayList<>());
            Check.check(EntityShadow.patchShader("media/shaders/" + pr[2], raw).equals(raw), pr[2] + ": not a mod file, not patched");
            List<String> files = new ArrayList<>();
            files.add(check.toString());
            files.add(Files.writeString(Path.of("/tmp/pzes_mod_" + pr[1]), v).toString());
            files.add(Files.writeString(Path.of("/tmp/pzes_mod_" + pr[2]), f).toString());
            for (int i = 0; i < fUnits.size(); i++) {
               files.add(Files.writeString(Path.of("/tmp/pzes_modinc" + i + "_" + pr[2]), fUnits.get(i)).toString());
            }
            String out = run(files);
            Check.check(out.contains("link ok") && out.contains("validate ok"), pr[1] + " + " + pr[2] + " (mod) link with the driver:\n" + out);
            n++;
         }
         // a stock unit of the model shape outside the name rule (the 3D door) stays stock even from a mod folder's view
         modDir = null;
         EntityShadow.MOD_FILE = x -> false;
         if (Files.exists(dir.resolve("door.frag"))) {
            String door = resolve("door.frag", new ArrayList<>());
            Check.check(EntityShadow.patchShader("media/shaders/door.frag", door).equals(door), "door.frag: a game file, not patched");
         }
      } finally {
         modDir = null;
      }
      return n;
   }

   private static String run(List<String> files) throws Exception {
      Process p = new ProcessBuilder(files).redirectErrorStream(true).start();
      String out = new String(p.getInputStream().readAllBytes());
      p.waitFor();
      return out;
   }

   /** ShaderUnit's preprocessing: #include "x" -> x.h inline (once), x.glsl as a unit of its own (into units, resolved too). */
   static final List<String> UNIT_NAMES = new ArrayList<>();

   static String resolve(String name, List<String> units) throws Exception {
      return resolve(name, units, new ArrayList<>());
   }

   private static String resolve(String name, List<String> units, List<String> seen) throws Exception {
      String code = Files.readString(find(name));
      StringBuilder out = new StringBuilder();
      for (String line : code.split("\n", -1)) {
         String t = line.trim();
         if (t.startsWith("#include ")) {
            String inc = t.substring(9).trim().replace("\"", "").toLowerCase(java.util.Locale.ROOT);
            int slash = name.lastIndexOf('/');
            if (slash >= 0) {
               inc = name.substring(0, slash + 1).toLowerCase(java.util.Locale.ROOT) + inc; // relative to the including file's folder
            }
            if (!seen.contains(inc)) {
               seen.add(inc);
               out.append(resolve(inc + ".h", units, seen)).append('\n');
               Path g = findOrNull(inc + ".glsl");
               if (g != null && !UNIT_NAMES.contains(inc)) {
                  UNIT_NAMES.add(inc); // a program holds each .glsl unit once
                  units.add(resolve(inc + ".glsl", units, new ArrayList<>()));
               }
            }
            continue;
         }
         out.append(line).append('\n');
      }
      return out.toString();
   }

   private static Path find(String name) throws Exception {
      Path p = findOrNull(name);
      if (p == null) {
         throw new IllegalStateException("no shader file " + name);
      }
      return p;
   }

   /** Case-insensitive, as the game's media lookup. */
   private static Path findOrNull(String name) throws Exception {
      if (modDir != null) {
         Path q = findIn(modDir, name);
         if (q != null) {
            return q;
         }
      }
      return findIn(dir, name);
   }

   private static Path findIn(Path dir, String name) throws Exception {
      Path p = dir.resolve(name);
      if (Files.exists(p)) {
         return p;
      }
      Path parent = dir.resolve(name).getParent();
      String leaf = dir.resolve(name).getFileName().toString();
      if (!Files.isDirectory(parent)) {
         return null;
      }
      try (Stream<Path> s = Files.list(parent)) {
         return s.filter(q -> q.getFileName().toString().equalsIgnoreCase(leaf)).findFirst().orElse(null);
      }
   }
}
