package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Body shapes in the snow (pzopt.SnowBodies, 2026-12-28): the capsules of a lying pose, a limb that is off, a standing pose that must press nothing but its
 * feet, and the pressed shape itself: a body on its back with an arm and a leg out is stamped through the shipped compute source (the driver and Mesa, by
 * gsrun as in GroundCommonTest) and read back. The print must be the body's (deep along trunk and limbs, untouched snow between arm and trunk, a rim outside),
 * whole over a chunk border, no deeper when pressed twice, and nothing on grass.
 */
public class SnowBodiesTest {
   private static final float X = 1000F, Y = 2000.5F; // the hips on a chunk border (x 1000 = 125 * 8)
   private static final float DEPTH = 0.3F; // full snow

   /** SnowBodies.BONES' order, a body along +x on its back: head at x 0.62, left arm straight out (-y), right one at its side, left leg spread. */
   private static float[] lying(float up) {
      return new float[] {0, 0, 0.12F + up, 0.22F, 0, 0.12F + up, 0.45F, 0, 0.12F + up, 0.55F, 0, 0.12F + up,
         -0.05F, -0.08F, 0.1F + up, -0.42F, -0.32F, 0.08F + up, -0.8F, -0.5F, 0.06F + up, -0.84F, -0.52F, 0.14F + up,
         -0.05F, 0.08F, 0.1F + up, -0.47F, 0.1F, 0.08F + up, -0.88F, 0.12F, 0.06F + up, -0.92F, 0.12F, 0.14F + up,
         0.4F, -0.17F, 0.1F + up, 0.42F, -0.46F, 0.07F + up, 0.45F, -0.72F, 0.05F + up,
         0.4F, 0.17F, 0.1F + up, 0.12F, 0.24F, 0.07F + up, -0.12F, 0.26F, 0.05F + up};
   }

   public static void main(String[] args) throws Exception {
      float[] caps = new float[SnowBodies.MAX_CAPS * SnowBodies.CAP];
      int n = SnowBodies.shape(lying(0F), 0, X, Y, 0F, caps);
      Check.check(n == 15 && SnowBodies.lying(caps, false), "a lying body: " + n + " capsules");
      Check.check(Math.abs(caps[0] - X) < 1e-3F && Math.abs(caps[1] - Y) < 1e-3F, "the hips are where the character is");
      float[] cut = new float[caps.length];
      Check.check(SnowBodies.shape(lying(0F), 1 << 3, X, Y, 0F, cut) == 12, "a leg off at the hip takes shin and foot with it");
      Check.check(SnowBodies.shape(lying(0F), 1 << 8, X, Y, 0F, cut) == 14, "a forearm off leaves the upper arm");
      SnowBodies.shape(lying(0.8F), 0, X, Y, 0F, cut);
      Check.check(!SnowBodies.lying(cut, false), "a body in the air does not lie");
      Check.check(Math.abs(SnowBodies.moved(caps, cut, n) - 0.8F) < 1e-3F, "moved " + SnowBodies.moved(caps, cut, n));
      Check.check(SnowBodies.posed(lying(0F)) && !SnowBodies.posed(new float[54]), "bones all in one point are no pose");
      SnowBodies.shape(lying(0.15F), 0, X, Y, 0F, cut);
      SnowBodies.settle(cut, n);
      float low = 9F;
      for (int i = 0; i < n * SnowBodies.CAP; i += 4) {
         low = Math.min(low, cut[i + 2] - cut[i + 3]);
      }
      Check.check(Math.abs(low) < 1e-4F, "a dragged body's lowest limb is on the ground: " + low);
      SnowBodies.shape(lying(0.8F), 0, X, Y, 0F, cut);
      for (float d = 0.06F; d <= 0.3F; d += 0.02F) {
         Check.check(SnowBodies.sink(d) > 0.3F * d && SnowBodies.sink(d) < 0.8F * d, "the snow gives " + SnowBodies.sink(d) + " of " + d);
      }
      GroundState.testSurface = (x, y) -> GroundTiles.SURF_SNOW;
      GroundState.testForgetSurfaces();
      int[] sent = new int[4];
      GroundState.testFrame(X, Y, () -> sent[0] = SnowBodies.press(null, cut, n, DEPTH));
      Check.check(sent[0] == 0, "a body in the air presses nothing: " + sent[0]);
      GroundState.Frame once = GroundState.testFrame(X, Y, () -> sent[1] = SnowBodies.press(null, caps, n, DEPTH));
      Check.check(sent[1] == 15 && once.nPrims == 15, "one press, one primitive a limb: " + sent[1]);
      float[] slid = caps.clone();
      for (int i = 0; i < n * SnowBodies.CAP; i += 4) {
         slid[i + 1] += 0.4F;
      }
      GroundState.Frame slide = GroundState.testFrame(X, Y, () -> sent[2] = SnowBodies.press(caps, slid, n, DEPTH));
      Check.check(sent[2] == 60 && slide.nPrims == 60, "a slide of 0.4 squares is pressed along the way: " + sent[2]);
      GroundState.Frame twice = GroundState.testFrame(X, Y, () -> {
         SnowBodies.press(null, caps, n, DEPTH);
         SnowBodies.press(null, caps, n, DEPTH);
      });
      GroundState.testSurface = (x, y) -> GroundTiles.SURF_GRASS;
      GroundState.testForgetSurfaces();
      GroundState.Frame grass = GroundState.testFrame(X, Y, () -> SnowBodies.press(null, caps, n, DEPTH));
      GroundState.testSurface = null;
      GroundState.testForgetSurfaces();
      int runs = 0;
      Path bin = Path.of("build/gsrun").toAbsolutePath(), mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      for (boolean m : new boolean[] {false, true}) {
         if (!Files.isExecutable(bin) || m && !Files.exists(mesa)) {
            continue;
         }
         byte[] a = run(bin, m ? mesa : null, once, "once"), b = a == null ? null : run(bin, m ? mesa : null, twice, "twice");
         byte[] s = a == null ? null : run(bin, m ? mesa : null, slide, "slide"), g = a == null ? null : run(bin, m ? mesa : null, grass, "grass");
         if (a == null) {
            continue;
         }
         String t = m ? " (Mesa)" : " (driver)";
         float trunk = h(a, X + 0.2F, Y), hips = h(a, X, Y), left = h(a, X + 0.43F, Y - 0.5F), leg = h(a, X - 0.45F, Y - 0.33F), head = h(a, X + 0.6F, Y);
         float open = h(a, X + 0.05F, Y - 0.6F), between = h(a, X - 0.7F, Y - 0.17F), far = h(a, X + 1.3F, Y + 0.9F);
         String all = " trunk " + trunk + " hips " + hips + " arm " + left + " leg " + leg + " head " + head + " beside the trunk " + open + " between the legs " + between;
         Check.check(trunk < -0.06F && hips < -0.06F && head < -0.05F, "trunk and head are pressed in" + t + all);
         Check.check(left < -0.03F && leg < -0.03F, "arm and leg are in the print" + t + all);
         Check.check(open > -0.015F && between > -0.015F && Math.abs(far) < 0.004F, "the snow between the limbs stands" + t + all);
         Check.check(Math.abs(h(a, X - 0.04F, Y) - h(a, X + 0.04F, Y)) < 0.04F, "whole over the chunk border" + t);
         float rim = 0F;
         for (int i = 0; i < a.length; i += 4) {
            rim = Math.max(rim, ((a[i] & 255) - 192) / 510F);
         }
         Check.check(rim > 0.003F && rim < 0.06F, "a low rim here and there: " + rim + t);
         float worst = 0F;
         for (int i = 0; i < a.length; i += 4) {
            worst = Math.max(worst, Math.abs((a[i] & 255) - (b[i] & 255)));
         }
         Check.check(worst / 510F < 0.05F, "pressed twice is hardly deeper: " + worst / 510F + t);
         Check.check(h(s, X + 0.2F, Y + 0.2F) < -0.05F && h(s, X + 0.2F, Y + 0.4F) < -0.05F, "a slide leaves a trough" + t);
         for (int i = 0; i < g.length; i += 4) {
            Check.check((g[i] & 255) == 192 && g[i + 1] == 0, "nothing on grass" + t);
         }
         runs++;
         if (!m || runs == 1) {
            picture(a, s, Path.of("build/clips/snowbodies-shape.png"));
         }
      }
      System.out.println("SnowBodiesTest ok, " + runs + " GPU runs");
   }

   private static float h(byte[] px, float x, float y) {
      int o = ((int)Math.floor(y * 16) - 1996 * 16) * 256 + (int)Math.floor(x * 16) - 992 * 16;
      return ((px[o * 4] & 255) - 192) / 510F;
   }

   private static byte[] run(Path bin, Path mesa, GroundState.Frame f, String name) throws Exception {
      Path dir = Files.createTempDirectory("pzsb"), out = dir.resolve("out.rgba");
      Path src = Files.writeString(dir.resolve("cs.comp"), GroundState.computeSource(GroundTracks.RULES));
      String job = "src " + src + "\ntn " + GroundState.TN + "\nrelax " + (GroundTracks.RULES.relax() ? 1 : 0) + "\ncells " + GroundCommonTest.ints(dir.resolve("cells"), f.cells, f.nCells * 4) + ' ' + f.nCells + "\nprims "
         + GroundCommonTest.floats(dir.resolve("prims"), f.prims, f.nPrims * 12) + ' ' + f.nPrims + "\nindex " + GroundCommonTest.ints(dir.resolve("index"), f.index, f.nIndex) + ' ' + f.nIndex + "\npack "
         + Files.writeString(dir.resolve("pack.comp"), GroundState.GLSL_PACK) + "\npixels 0\nreadback " + (992 * 16 & GroundState.TN - 1) + ' ' + (1996 * 16 & GroundState.TN - 1) + " 256 256 " + out + '\n';
      ProcessBuilder pb = new ProcessBuilder(bin.toString(), Files.writeString(dir.resolve("job.txt"), job).toString());
      if (mesa != null) {
         pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
         pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
      }
      Process p = pb.redirectErrorStream(true).start();
      String o = new String(p.getInputStream().readAllBytes());
      p.waitFor();
      if (o.contains("no context")) {
         return null;
      }
      Check.check(o.contains("ran ok"), name + ": " + o);
      return Files.readAllBytes(out);
   }

   /** The two prints as a shaded relief, to look at. */
   private static void picture(byte[] a, byte[] s, Path to) throws Exception {
      Files.createDirectories(to.getParent());
      var im = new java.awt.image.BufferedImage(1024, 512, java.awt.image.BufferedImage.TYPE_INT_RGB);
      for (int y = 0; y < 512; y++) {
         for (int x = 0; x < 1024; x++) {
            byte[] p = x < 512 ? a : s;
            float wx = X - 2F + (x & 511) / 128F, wy = Y - 2F + y / 128F, e = 1 / 16F;
            float l = 0.6F + 3F * (h(p, wx + e, wy) - h(p, wx - e, wy) + h(p, wx, wy + e) - h(p, wx, wy - e)) + 0.8F * h(p, wx, wy);
            int g = Math.max(0, Math.min(255, (int)(l * 255)));
            im.setRGB(x, y, g << 16 | g << 8 | g);
         }
      }
      javax.imageio.ImageIO.write(im, "png", to.toFile());
   }
}
