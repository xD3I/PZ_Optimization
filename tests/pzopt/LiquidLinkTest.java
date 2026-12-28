package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The liquid's draw programs (pzopt.LiquidGpu) link with the real driver and with Mesa (llvmpipe), headless through
 * /tmp/glslcheck (tools/hdr/glslcheck.c); the ground water also with the reflections' lookup in front (pzopt.Ssr). Skipped
 * without the checker.
 */
public class LiquidLinkTest {
   public static void main(String[] args) throws Exception {
      Path check = Path.of("/tmp/glslcheck");
      if (!Files.isExecutable(check)) {
         System.out.println("LiquidLinkTest skipped (no /tmp/glslcheck)");
         return;
      }
      CarGlass.noCompileCheck = true;
      String fit = LiquidDrawGlsl.FILM_F.replaceFirst("#version 430\n", "#version 430\n#define FIT\n");
      String[][] all = {{"film", LiquidDrawGlsl.FILM_V, LiquidDrawGlsl.FILM_F}, {"film on doors", LiquidDrawGlsl.FILM_V, fit},
         {"drops", LiquidDrawGlsl.DROP_V, LiquidDrawGlsl.DROP_F}, {"splat", LiquidDrawGlsl.SPLAT_V, LiquidDrawGlsl.SPLAT_F},
         {"surface", LiquidDrawGlsl.SURF_V, LiquidDrawGlsl.SURF_F}, {"surfaceTiles", LiquidDrawGlsl.SURF_V.replaceFirst("#version 430\n", "#version 430\n#define TILES\n"), LiquidDrawGlsl.SURF_F}, {"march", LiquidDrawGlsl.MARCH_V, LiquidDrawGlsl.MARCH_F},
         {"ground", LiquidGroundGlsl.DRAW_V, LiquidGroundGlsl.DRAW_F}, {"ground with reflections", LiquidGroundGlsl.DRAW_V, LiquidGroundGlsl.drawF(true)},
         {"mark", LiquidDrawGlsl.MARK_V, LiquidDrawGlsl.MARK_F}, {"rain", LiquidRainGlsl.FALL_V, LiquidRainGlsl.FALL_F}, {"crown", LiquidRainGlsl.CROWN_V, LiquidRainGlsl.CROWN_F}, {"rain on glass", LiquidGlassGlsl.DRAW_V, LiquidGlassGlsl.DRAW_F}, {"glass drips", LiquidGlassGlsl.DRIP_V, LiquidRainGlsl.CROWN_F}, {"car drips", LiquidCarsGlsl.DRIP_V, LiquidRainGlsl.CROWN_F}, {"leaves' drops", LiquidPlantsGlsl.DRIP_V, LiquidPlantsGlsl.DRIP_F},
         {"tree with blood", RealTrees.withBlood(RealTrees.vertexSource()), RealTrees.withBlood(RealTrees.fragmentSource())}, {"crop with blood", RealTrees.withBlood(RealTrees.cropVertexSource()), RealTrees.withBlood(RealTrees.cropFragmentSource())}};
      Path media = Path.of(System.getProperty("pzopt.shaders", "/games/steamapps/common/ProjectZomboid/projectzomboid/media/shaders"));
      if (Files.exists(media.resolve("water.frag"))) { // the game's own water programs with the field in them
         all = java.util.Arrays.copyOf(all, all.length + 2);
         for (int i = 0; i < 2; i++) {
            String name = i == 0 ? "water" : "water_hq", f = LiquidWatersGlsl.patchText(Files.readString(media.resolve(name + ".frag")));
            Check.check(f != null, name + ".frag has changed: LiquidWatersGlsl.EDITS");
            all[all.length - 2 + i] = new String[] {name, Files.readString(media.resolve(name + ".vert")), f};
         }
      }
      for (String name : new String[] {"vehicle", "vehicle_multiuv", "vehicle_norandom_multiuv", "vehicle_noreflect", "vehicle_multiuv_noreflect", "vehicle_norandom_multiuv_noreflect"}) { // the program over a wet or bloody car
         for (String st : new String[] {"", "_static"}) {
            if (Files.exists(media.resolve(name + st + ".vert"))) {
               all = java.util.Arrays.copyOf(all, all.length + 1);
               all[all.length - 1] = new String[] {"wet " + name + st, LiquidCarsGpu.patchVert(name, CarGlass.patchVert(name, Files.readString(media.resolve(name + st + ".vert")))), LiquidCarsGlsl.BODY_F};
            }
         }
      }
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      int n = 0;
      for (String[] p : all) {
         Path v = Files.writeString(Files.createTempFile("pzliq", ".vert"), p[1]), f = Files.writeString(Files.createTempFile("pzliq", ".frag"), p[2]);
         for (int k = 0; k < (Files.exists(mesa) ? 2 : 1); k++) {
            ProcessBuilder pb = new ProcessBuilder(check.toString(), v.toString(), f.toString());
            if (k == 1) {
               pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
               pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
            }
            String out = RipplesLinkTest.run(pb);
            Check.check(out.contains("link ok"), p[0] + (k == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
            n++;
         }
         Files.delete(v);
         Files.delete(f);
      }
      String[][] physics = {{"emit", LiquidGlsl.EMIT}, {"fly", LiquidGlsl.BALLISTIC}, {"predict", LiquidGlsl.PREDICT}, {"writeback", LiquidGlsl.WRITEBACK}, {"pbf", LiquidGlsl.PBF},
         {"sph", LiquidGlsl.SPH}, {"mpm", LiquidGlsl.MPM}, {"flip", LiquidGlsl.FLIP}, {"aniso", LiquidGlsl.ANISO}, {"deposit", LiquidFilmGlsl.DEPOSIT}, {"list", LiquidFilmGlsl.LIST}, {"car list", LiquidCarsGlsl.LIST}, {"car film", LiquidCarsGlsl.STEP}, {"car copy", LiquidCarsGlsl.COPY}, {"car clear", LiquidCarsGlsl.CLEAR},
         {"film step", LiquidFilmGlsl.STEP}, {"film copy", LiquidFilmGlsl.COPY}, {"plant list", LiquidPlantsGlsl.LIST}, {"plant step", LiquidPlantsGlsl.STEP}, {"take", LiquidFilmGlsl.TAKE}, {"give", LiquidFilmGlsl.GIVE}, {"drop", LiquidFilmGlsl.DROP}, {"tracks lift", LiquidTracksGlsl.LIFT}, {"tracks press", LiquidTracksGlsl.PRESS}, {"ground bed", LiquidGroundGlsl.BEDS}, {"waters bed", LiquidWatersGlsl.BED}, {"waters surface", LiquidWatersGlsl.SURFACE}, {"waters sum", LiquidWatersGlsl.SUM}, {"ground rings", LiquidGroundGlsl.RINGS}, {"ground step", LiquidGroundGlsl.STEP}, {"glass step", LiquidGlassGlsl.STEP}, {"glass dries", LiquidGlassGlsl.AGE}, {"glass mask", LiquidGlassGlsl.MASK}, {"blood off the glass", LiquidGlassGlsl.HOUSE_WASH}};
      java.util.List<String> bad = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
      java.util.Arrays.stream(physics).parallel().forEach(p -> {
         try {
            Path c = Files.writeString(Files.createTempFile("pzliq", ".comp"), p[1]);
            for (int k = 0; k < (Files.exists(mesa) ? 2 : 1); k++) {
               ProcessBuilder pb = new ProcessBuilder(check.toString(), c.toString());
               if (k == 1) {
                  pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
                  pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
               }
               String out = RipplesLinkTest.run(pb);
               if (!out.contains("link ok")) {
                  bad.add(p[0] + (k == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
               }
            }
            Files.delete(c);
         } catch (Exception e) {
            bad.add(p[0] + ": " + e);
         }
      });
      Check.check(bad.isEmpty(), String.join("\n", bad));
      n += physics.length * (Files.exists(mesa) ? 2 : 1);
      System.out.println("LiquidLinkTest ok (" + n + " programs)");
   }
}
