package pzopt;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * brightHue (pzopt.HueKeep): the hue of a colour over the limit stays, everything else comes out as before; the grade's
 * tables hold the same step. Then the game's own screen.frag with the step in it, on the driver and on Mesa (llvmpipe),
 * headless through tools/hdr/glslcheck.c (compiled here; skipped without cc): it links with the grade and the HDR expansion
 * behind it, also in the macOS translation (GLSL 330 core), and computes what GradeMath.stockTail + keepHue compute.
 */
public class HueKeepTest {
   public static void main(String[] args) throws Exception {
      // the snow of a winter afternoon (0.857, 0.785, 0.935) from the dim side of the view cone's edge to a strong lamp
      float hue = -1F;
      for (float k = 0.9F; k <= 1.06F; k += 0.02F) {
         float[] c = {0.857F * k, 0.785F * k, 0.935F * k};
         float[] cut = tail(c, false), kept = tail(c, true);
         float h = (kept[2] - kept[1]) / kept[2];
         Check.check(kept[2] > kept[0] && kept[0] > kept[1], "snow stays lilac at " + k);
         Check.check(hue < 0F || Math.abs(h - hue) < 0.03F, "its colour does not jump at " + k + " (" + hue + " -> " + h + ")");
         Check.check(kept[2] == cut[2], "the largest channel is where the cut put it");
         hue = h;
      }
      float[] pink = tail(new float[] {0.857F * 1.075F, 0.785F * 1.075F, 1F}, false);
      Check.check(pink[0] == 1F && pink[2] == 1F && pink[1] < 0.95F, "the game's own cut turns it pink (the fault)");

      java.util.Random rnd = new java.util.Random(7);
      int over = 0;
      float dimmer = 0F;
      for (int i = 0; i < 50000; i++) {
         float[] c = {rnd.nextInt(256) / 255F, rnd.nextInt(256) / 255F, rnd.nextInt(256) / 255F};
         float[] raw = c.clone();
         GradeMath.stockTail(raw);
         float[] cut = tail(c, false), kept = tail(c, true);
         float m = Math.max(raw[0], Math.max(raw[1], raw[2]));
         over += m > 1F ? 1 : 0;
         for (int ch = 0; ch < 3; ch++) {
            Check.check(kept[ch] <= cut[ch] + 1e-6F, "never brighter than the cut");
            Check.check(m > 1F || kept[ch] == cut[ch], "under the limit nothing changes");
            dimmer = Math.max(dimmer, cut[ch] - kept[ch]);
         }
      }
      // evening snow under the dusk look: the view cone's edge no longer shows, and the snow is as pale as outside the cone today
      GradeMath.Look dusk = Grade.defaultLooks()[2];
      int[] cutTable = GradeMath.bakeFusedPacked(dusk, null, null, false), keptTable = GradeMath.bakeFusedPacked(dusk, null, null, true);
      float[] inside = new float[3], bright = new float[3], outside = new float[3];
      GradeMath.lookupFused(cutTable, 0.857F, 0.785F, 0.935F, outside);
      GradeMath.lookupFused(keptTable, 0.857F, 0.785F, 0.935F, inside);
      GradeMath.lookupFused(keptTable, 0.857F * 1.075F, 0.785F * 1.075F, 1F, bright);
      String all = " (as today, dim side " + java.util.Arrays.toString(outside) + "; kept " + java.util.Arrays.toString(inside) + ", brighter " + java.util.Arrays.toString(bright) + ")";
      for (int ch = 0; ch < 3; ch++) {
         Check.check(Math.abs(inside[ch] - bright[ch]) < 3F / 255F, "dusk look: the view cone's edge is gone" + all);
         Check.check(Math.abs(inside[ch] - outside[ch]) < 12F / 255F, "dusk look: the snow is about as pale as today" + all);
      }

      Check.check(over > 1000, "the sample reaches the limit");
      Check.check(dimmer < 0.11F, "a channel gives up a tenth at most (" + dimmer + ")");
      for (int v = 0; v < 256; v++) {
         float[] a = tail(new float[] {v / 255F, v / 255F, v / 255F}, false), b = tail(new float[] {v / 255F, v / 255F, v / 255F}, true);
         Check.check(Math.abs(a[0] - b[0]) < 1e-6F && Math.abs(a[1] - b[1]) < 1e-6F && Math.abs(a[2] - b[2]) < 1e-6F, "greys and white unchanged");
      }

      // the grade's fused table: neutral (divided after the lookup, as the shader does) and a warm look (divided in the bake)
      float neutral = tableError(GradeMath.neutral(), true, rnd);
      Check.check(neutral < 0.5F, "neutral fused table + the step = the stock tail + the step (" + neutral + " steps)");
      GradeMath.Look[] looks = Grade.defaultLooks();
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < looks.length; i++) {
         float cutErr = tableError(looks[i], false, rnd), keptErr = tableError(looks[i], true, rnd);
         sb.append(' ').append(Grade.CONDITIONS[i]).append(' ').append(String.format(java.util.Locale.ROOT, "%.2f/%.2f", cutErr, keptErr));
         Check.check(keptErr < Math.max(2.5F, cutErr * 1.5F), Grade.CONDITIONS[i] + ": table within reach of the direct calculation (" + cutErr + " / " + keptErr + " steps)");
      }
      System.out.println("HueKeepTest formula ok; fused table's largest error in 8-bit steps: neutral " + neutral + ", cut/kept" + sb);

      gl();
   }

   private static float[] tail(float[] in, boolean keep) {
      float[] c = in.clone();
      GradeMath.stockTail(c);
      if (keep) {
         GradeMath.keepHue(c);
      }
      for (int i = 0; i < 3; i++) {
         c[i] = Math.max(0F, Math.min(1F, c[i]));
      }
      return c;
   }

   private static float tableError(GradeMath.Look look, boolean keep, java.util.Random rnd) {
      int[] t = GradeMath.bakeFusedPacked(look, null, null, keep);
      GradeMath.Prepared p = new GradeMath.Prepared(look);
      float err = 0F;
      float[] o = new float[3], ref = new float[3];
      for (int i = 0; i < 1500; i++) { // lookupFused unpacks the whole table every time
         float[] c = {(rnd.nextInt(128) + 128) / 255F, (rnd.nextInt(128) + 128) / 255F, (rnd.nextInt(128) + 128) / 255F};
         GradeMath.lookupFused(t, c[0], c[1], c[2], o);
         if (keep) { // as fusedPatch does
            GradeMath.keepHue(o);
         }
         float[] s = tail(c, keep);
         if (p.identity) {
            ref = s;
         } else {
            GradeMath.applyLinear(p, GradeMath.toLinearFast(s[0]), GradeMath.toLinearFast(s[1]), GradeMath.toLinearFast(s[2]), ref);
         }
         for (int ch = 0; ch < 3; ch++) {
            err = Math.max(err, Math.abs(Math.max(0F, Math.min(1F, o[ch])) - ref[ch]));
         }
      }
      return err * 255F;
   }

   // ---- the shaders ----

   private static void gl() throws Exception {
      Path repo = Path.of(System.getProperty("pzopt.repo", "."));
      Path dir = Files.createTempDirectory("pzhue");
      Path check = dir.resolve("glslcheck");
      try {
         Process cc = new ProcessBuilder("cc", "-O1", "-w", "-o", check.toString(), repo.resolve("tools/hdr/glslcheck.c").toString(), "-lEGL", "-lGL").inheritIO().start();
         if (cc.waitFor() != 0) {
            throw new java.io.IOException("cc failed");
         }
      } catch (java.io.IOException e) {
         System.out.println("HueKeepTest shaders skipped (" + e.getMessage() + ")");
         return;
      }
      File jar = new File(zombie.core.Core.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      Path shaders = jar.toPath().getParent().resolve("media/shaders");
      String stock = Files.readString(shaders.resolve("screen.frag")).replace("#include \"util/math\"", Files.readString(shaders.resolve("util/math.h")));
      stock = stock.lines().map(String::trim).collect(java.util.stream.Collectors.joining("\n", "", "\n")); // as ShaderUnit hands it over
      Check.check(HueKeep.patchShader("media/shaders/screen.frag", stock) == stock, "off: the text is handed on untouched");
      Check.check(HueKeep.fused(Grade.GLSL) == Grade.GLSL, "off: the grade's text is handed on untouched");
      String kept = HueKeep.patch(stock);
      Check.check(kept != null && kept.replace(HueKeep.LINE, "").equals(stock), "screen.frag takes the line and nothing else changes");
      String fused = HueKeep.fusedPatch(Grade.GLSL);
      Check.check(!fused.equals(Grade.GLSL), "the grade's fused path takes the line");
      Check.check(FinishPass.graded(fused, true).contains("c = pzGodRays(c, vUV.st, DIFFUSE);") && FinishPass.graded(fused, true).contains("? pzLeanWorld() :"), "screenLeanGraded: the fused path reads the world once, the god rays after the clouds");
      Path vert = shaders.resolve("screen.vert"), math = shaders.resolve("util/math.glsl");

      List<float[]> colours = new ArrayList<>();
      java.util.Random rnd = new java.util.Random(11);
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < 400; i++) {
         float[] c = i < 40 ? new float[] {0.857F * (0.8F + i * 0.01F), 0.785F * (0.8F + i * 0.01F), Math.min(1F, 0.935F * (0.8F + i * 0.01F))}
            : new float[] {rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat()};
         colours.add(c);
         sb.append(c[0]).append(' ').append(c[1]).append(' ').append(c[2]).append('\n');
      }
      Path list = Files.writeString(dir.resolve("colours.txt"), sb.toString());
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      int links = 0;
      float worst = 0F;
      for (int m = 0; m < (Files.exists(mesa) ? 2 : 1); m++) {
         String[][] programs = {
            {"stock", stock}, {"kept", kept}, {"kept + grade", Grade.append(kept, fused)}, {"kept + lean grade", Grade.append(kept, FinishPass.graded(fused, false))},
            {"kept + hdr", kept.replace("void main()", "void pzStockMain()") + Hdr.WORLD_GLSL},
            {"kept + grade + hdr", Grade.append(kept, fused).replace("void main()", "void pzStockMain()") + Hdr.WORLD_GLSL}};
         for (String[] p : programs) {
            String out = run(check, m == 1 ? mesa : null, list, vert, Files.writeString(dir.resolve("p.frag"), p[1]), math);
            Check.check(out.contains("link ok"), p[0] + (m == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
            links++;
            int i = 0;
            for (String line : out.split("\n")) {
               if (!line.startsWith("eval ")) {
                  continue;
               }
               String[] v = line.split(" ");
               float[] want = tail(colours.get(i++), !p[0].equals("stock"));
               for (int ch = 0; ch < 3; ch++) {
                  float d = Math.abs(Math.max(0F, Math.min(1F, Float.parseFloat(v[ch + 1]))) - want[ch]);
                  worst = Math.max(worst, d);
                  Check.check(d < 0.0035F, p[0] + ": " + java.util.Arrays.toString(colours.get(i - 1)) + " -> " + line + ", Java copy " + java.util.Arrays.toString(want));
               }
            }
            Check.check(i == colours.size(), p[0] + ": every colour came back (" + i + ")\n" + out.substring(0, Math.min(2000, out.length())));
         }
         // macOS: the translation the 4.1 core context compiles
         Set<String> exts = Set.of("GL_ARB_shading_language_420pack", "GL_ARB_texture_gather");
         String mv = CoreGlsl.translate(Files.readString(vert), true, exts, true).source;
         String mm = CoreGlsl.translate(Files.readString(math), false, exts, false).source;
         for (String src : new String[] {kept, Grade.append(kept, fused), Grade.append(kept, fused).replace("void main()", "void pzStockMain()") + Hdr.WORLD_GLSL}) {
            String out = run(check, m == 1 ? mesa : null, null, Files.writeString(dir.resolve("m.vert"), mv),
               Files.writeString(dir.resolve("m.frag"), CoreGlsl.translate(src, false, exts, true).source), Files.writeString(dir.resolve("mm.frag"), mm));
            Check.check(out.contains("link ok"), "macOS translation" + (m == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
            links++;
         }
         String[][] passes = {{Hdr.FULLSCREEN_VERT, HueKeep.hdr(Hdr.BRIGHT_FRAG)}, {Hdr.QUAD120_VERT, HueKeep.hdr(Hdr.GAIN_ALPHA_FRAG)}};
         for (String[] p : passes) {
            String out = run(check, m == 1 ? mesa : null, null, Files.writeString(dir.resolve("h.vert"), p[0]), Files.writeString(dir.resolve("h.frag"), p[1]));
            Check.check(out.contains("link ok"), "hdr pass" + (m == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
            links++;
         }
      }
      try (java.util.stream.Stream<Path> s = Files.list(dir)) {
         for (Path p : s.toList()) {
            Files.delete(p);
         }
      }
      Files.delete(dir);
      System.out.println("HueKeepTest OK (" + links + " links; shader against the Java copy: " + worst * 255F + " 8-bit steps at most, the grain included)");
   }

   private static String run(Path check, Path mesa, Path list, Path... units) throws Exception {
      List<String> cmd = new ArrayList<>(List.of(check.toString()));
      for (Path u : units) {
         cmd.add(u.toString());
      }
      ProcessBuilder pb = new ProcessBuilder(cmd);
      if (mesa != null) {
         pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
         pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
      }
      if (list != null) {
         pb.environment().put("GLSLCHECK_EVAL", list.toString());
      }
      return RipplesLinkTest.run(pb);
   }
}
