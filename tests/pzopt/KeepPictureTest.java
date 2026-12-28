package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * keepPicture: a pass's rectangles never overlap and cover all that was put in, whatever is joined; the whole-pixel camera; its programs link with
 * the real driver, headless (/tmp/glslcheck, tools/hdr/glslcheck.c; skipped without it).
 */
public class KeepPictureTest {
   public static void main(String[] args) throws Exception {
      java.util.Random r = new java.util.Random(11);
      int n = 160;
      for (int round = 0; round < 3000; round++) {
         KeepPicture.rectN[1] = 0;
         boolean[] want = new boolean[n * n];
         int many = 1 + r.nextInt(30);
         for (int i = 0; i < many; i++) {
            int x = r.nextInt(n - 1), y = r.nextInt(n - 1), w1 = 1 + r.nextInt(Math.min(24, n - x)), h1 = 1 + r.nextInt(Math.min(24, n - y));
            KeepPicture.put(1, x, y, x + w1, y + h1);
            fill(want, null, n, x, y, x + w1, y + h1);
         }
         int max = 1 + r.nextInt(12);
         KeepPicture.limit(1, max);
         if (!(KeepPicture.rectN[1] <= max)) Check.check(false, "at most " + max + ": " + KeepPicture.rectN[1]);
         boolean[] got = new boolean[n * n];
         for (int i = 0; i < KeepPicture.rectN[1]; i++) {
            int[] q = KeepPicture.rects[1];
            fill(got, "overlap", n, q[i * 4], q[i * 4 + 1], q[i * 4 + 2], q[i * 4 + 3]);
         }
         for (int i = 0; i < want.length; i++) {
            Check.check(!want[i] || got[i], "covered");
         }
      }
      for (float zoom : new float[] {0.5F, 0.75F, 1F, 1.25F, 1.75F, 2.5F}) { // a place far out on the map keeps its whole step
         for (int i = 0; i < 1000; i++) {
            float v = (r.nextFloat() - 0.3F) * 900000F, w = DriveCamera.whole(v, zoom);
            if (!(Math.abs(w - v) <= zoom * 0.5F + 0.07F && Math.abs(w / (double)zoom - Math.rint(w / (double)zoom)) < 0.02)) Check.check(false, "whole " + v + " " + zoom + " " + w);
            if (!(DriveCamera.whole(w, zoom) == w)) Check.check(false, "stays " + w);
         }
      }
      int w = 50, h = 34;
      for (int g : new int[] {0, 3, 9}) { // the picture as an array of world places: after any walk the window shows its own
         KeepPicture.G = g;
         int pw = KeepPicture.PW = w + 2 * g, ph = KeepPicture.PH = h + 2 * g;
         KeepPicture.scrollX = KeepPicture.scrollY = 0;
         long[] tex = new long[pw * ph];
         int camX = 0, camY = 0;
         int[] v = KeepPicture.box;
         v[0] = v[1] = 0;
         v[2] = w;
         v[3] = h;
         KeepPicture.rectN[0] = 1;
         System.arraycopy(v, 0, KeepPicture.rects[0], 0, 4);
         paint(tex, pw, camX, camY);
         for (int step = 0; step < 6000; step++) {
            int sx = r.nextInt(9) - (step / 700 % 3) * 4, sy = r.nextInt(7) - 3;
            camX -= sx;
            camY -= sy;
            KeepPicture.scrollX = Math.floorMod(KeepPicture.scrollX - sx, pw);
            KeepPicture.scrollY = Math.floorMod(KeepPicture.scrollY - sy, ph);
            KeepPicture.rectN[0] = 0;
            KeepPicture.strips(v, sx, sy, w, h, g);
            Check.check(v[2] - v[0] <= pw && v[3] - v[1] <= ph && v[0] <= 0 && v[1] <= 0 && v[2] >= w && v[3] >= h, "the box holds the window and fits");
            paint(tex, pw, camX, camY);
            if (step % 11 == 0) { // a texture beside the window goes: its place is not trusted any more
               int x = r.nextInt(w + 40) - 20, y = r.nextInt(h + 40) - 20;
               if (KeepPicture.trim(v, x, y, x + 6, y + 6, w, h)) {
                  for (int i = 0; i < 36; i++) {
                     int px = x + i % 6, py = y + i / 6;
                     if (px >= -g && py >= -g && px < w + g && py < h + g) {
                        tex[Math.floorMod(py + KeepPicture.scrollY, ph) * pw + Math.floorMod(px + KeepPicture.scrollX, pw)] = -1L;
                     }
                  }
               }
            }
            for (int y = v[1]; y < v[3]; y++) {
               for (int x = v[0]; x < v[2]; x++) {
                  if (!(tex[Math.floorMod(y + KeepPicture.scrollY, ph) * pw + Math.floorMod(x + KeepPicture.scrollX, pw)] == place(x + camX, y + camY))) Check.check(false, "guard " + g + " step " + step + " at " + x + "," + y);
               }
            }
         }
      }
      walk();
      aside();
      Path check = Path.of(System.getenv().getOrDefault("GLSLCHECK", "/tmp/glslcheck"));
      if (!Files.isExecutable(check)) {
         System.out.println("KeepPictureTest ok (no /tmp/glslcheck: programs not linked)");
         return;
      }
      String[][] p = {{"draw", KeepDraw.VERT, KeepDraw.FRAG}, {"plantLayer", KeepPicture.COPY_VERT, PlantLayer.FRAG}, {"keepHold", KeepPicture.COPY_VERT, KeepHold.FRAG}, {"copy", KeepPicture.COPY_VERT, KeepPicture.COPY_FRAG},
         {"fxDraw", KeepFx.ATTR_VERT, KeepFx.attributeFragment()}, {"fxResolve", KeepPicture.COPY_VERT, KeepFx.resolveFragment()}}; // (keepEffects)
      for (String[] q : p) {
         String[] cmd = {check.toString(), Files.writeString(Path.of("/tmp/pzkeep_" + q[0] + ".vert"), q[1]).toString(), Files.writeString(Path.of("/tmp/pzkeep_" + q[0] + ".frag"), q[2]).toString()};
         Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
         String out = new String(pr.getInputStream().readAllBytes());
         pr.waitFor();
         if (!(out.contains("link ok"))) Check.check(false, q[0] + " links with the driver:\n" + out);
         Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
         if (Files.exists(mesa) && !q[0].startsWith("fx")) { // the AMD handheld's compiler
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
            pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
            Process pm = pb.start();
            String om = new String(pm.getInputStream().readAllBytes());
            pm.waitFor();
            if (!(om.contains("link ok"))) Check.check(false, q[0] + " links with Mesa (llvmpipe):\n" + om);
         }
      }
      Check.check(KeepHold.near(5 - 5110, 5120) == 15 && KeepHold.near(5110 - 5, 5120) == -15 && KeepHold.near(0, 5120) == 0, "keepHold: the scroll's short way round");
      System.out.println("KeepPictureTest ok");
   }

   /** keepEffects steps aside where nearly everything changes, comes back where little does, and never flaps. */
   private static void aside() {
      java.util.Random r = new java.util.Random(9);
      long[] t = {5_000_000_000L}, last = {0L};
      KeepPicture.asides = 0;
      Check.check(run(r, t, last, 600, 0.02F, 0.05F, 0.02F) == 0, "a drive stays");
      Check.check(run(r, t, last, 600, 0.1F, 0.8F, 0.2F) == 0, "the handheld's town drive, a fifth of its frames whole, stays");
      Check.check(run(r, t, last, 12, 1F, 1F, 1F) == 0, "a flash of a few frames stays");
      Check.check(run(r, t, last, 300, 0.02F, 0.05F, 0F) == 0, "and is forgotten");
      Check.check(run(r, t, last, 600, 0.3F, 1F, 0.89F) == 1 && KeepPicture.aside, "the windy forest steps aside once");
      Check.check(run(r, t, last, 12, 0F, 0F, 0F) == 0, "a pause of a few frames does not bring it back");
      Check.check(run(r, t, last, 600, 0.02F, 0.05F, 0F) == 1 && !KeepPicture.aside, "the open road does, once");
      int some = 0;
      for (int k = 0; k < 40; k++) { // whatever comes: at most one change of side a second (run() checks it)
         some += run(r, t, last, 20 + r.nextInt(200), r.nextFloat(), 1F, r.nextFloat());
      }
      Check.check(some < 40, "changes " + some);
      if (KeepPicture.aside) {
         KeepPicture.aside(false, t[0]);
      }
   }

   private static int run(java.util.Random r, long[] t, long[] last, int frames, float low, float high, float whole) {
      int before = KeepPicture.asides;
      for (int i = 0; i < frames; i++) {
         t[0] += 10_000_000L;
         float share = r.nextFloat() < whole ? 1F : low + r.nextFloat() * (high - low) * 0.7F;
         if (KeepPicture.worth(share, t[0]) != KeepPicture.aside) {
            if (!(t[0] - last[0] >= KeepPicture.STAY_NS)) Check.check(false, "a change of side after " + (t[0] - last[0]) / 1_000_000L + " ms");
            last[0] = t[0];
            KeepPicture.aside(!KeepPicture.aside, t[0]);
         }
      }
      return KeepPicture.asides - before;
   }

   /**
    * The whole decision without GL: a made-up world of overlapping textures that change, hide, come back and are handed to other places, a walking
    * camera, the picture as an array; after every frame the window holds what a full composite holds. Every fourth round as with keepEffects: no guard,
    * and the picture filled from the one list of rectangles its light is blended into, where no place may come twice.
    */
   private static void walk() {
      int w = 90, h = 60, many = 120;
      java.util.Random r = new java.util.Random(5);
      long frames = 0, fxFrames = 0;
      for (int round = 0; round < 40; round++) {
         boolean fx = KeepPicture.fx = round % 4 > 1 && round % 3 == 0 || round % 8 == 5;
         int g = fx ? 0 : new int[] {0, 5, 16}[round % 3], pw = w + 2 * g, ph = h + 2 * g, camX = 0, camY = 0;
         KeepPicture.W = w;
         KeepPicture.H = h;
         KeepPicture.G = g;
         KeepPicture.PW = pw;
         KeepPicture.PH = ph;
         KeepPicture.refresh = round % 2 == 0 ? 0 : 50;
         KeepPicture.valid = false;
         KeepPicture.frame += 5;
         long[] pic = new long[pw * ph];
         int[] x = new int[many], y = new int[many], tw = new int[many], th = new int[many];
         boolean[] off = new boolean[many];
         for (int i = 0; i < many; i++) {
            x[i] = r.nextInt(300) - 100;
            y[i] = r.nextInt(240) - 90;
            tw[i] = 10 + r.nextInt(24);
            th[i] = 10 + r.nextInt(40);
         }
         int[] index = new int[many];
         float[] recs = new float[many * GlModern.REC_FLOATS];
         byte[] filter = new byte[many];
         boolean[] seen = new boolean[w * h];
         int dirX = r.nextInt(7) - 3, dirY = r.nextInt(7) - 3, spoiled = -1000;
         for (int step = 0; step < 1200; step++, frames++) {
            if (r.nextInt(60) == 0) {
               dirX = r.nextInt(7) - 3;
               dirY = r.nextInt(7) - 3;
            }
            int sx = -dirX + (r.nextInt(5) == 0 ? r.nextInt(5) - 2 : 0), sy = -dirY;
            if (step > 0) {
               camX -= sx;
               camY -= sy;
            }
            int storm = r.nextInt(40) == 0 ? 60 : r.nextInt(3);
            for (int k = 0; k < storm; k++) { // drawn into, recorded or not
               KeepPicture.version[r.nextInt(many)]++;
            }
            for (int i = 0; i < many; i++) {
               off[i] = off[i] ? r.nextInt(4) != 0 : r.nextInt(300) == 0; // a hidden level
               if (x[i] - camX > w + 60 || x[i] - camX + tw[i] < -60 || y[i] - camY > h + 60 || y[i] - camY + th[i] < -60) { // far away: handed to a new place around
                  x[i] = camX - 50 + r.nextInt(w + 100);
                  y[i] = camY - 50 + r.nextInt(h + 100);
                  if (r.nextInt(4) != 0) { // mostly baked at once
                     KeepPicture.version[i]++;
                  }
               }
            }
            int n = 0, slack = (r.nextInt(4) - 1) * 4; // the game may leave one out that still reaches a little into the window, or keep one beside it
            for (int i = 0; i < many; i++) {
               int a = x[i] - camX, b = y[i] - camY;
               if (off[i] || a >= w + slack || a + tw[i] <= -slack || b >= h + slack || b + th[i] <= -slack) {
                  continue;
               }
               index[n] = i;
               KeepPicture.texId[n] = KeepPicture.depId[n] = i + 1;
               KeepPicture.win[n * 4] = a;
               KeepPicture.win[n * 4 + 1] = b;
               KeepPicture.win[n * 4 + 2] = a + tw[i];
               KeepPicture.win[n * 4 + 3] = b + th[i];
               n++;
            }
            KeepPicture.frame++;
            boolean whole = KeepPicture.plan(n, index, recs, filter, 0, step == 0 ? 0 : sx, step == 0 ? 0 : sy);
            if (fx) {
               Check.check(KeepPicture.rectN[0] + KeepPicture.rectN[1] <= 8 && KeepPicture.rectN[2] == 0, "effects: at most eight rectangles");
               KeepPicture.worldRects(whole);
               java.util.Arrays.fill(seen, false);
               for (int k = 0; k < KeepPicture.worldN; k++) {
                  int[] q = KeepPicture.worldRect;
                  fill(seen, "effects: a place twice, step " + step, w, q[k * 4], q[k * 4 + 1], q[k * 4 + 2], q[k * 4 + 3]);
               }
               for (int pass = 0; pass < 2; pass++) {
                  for (int k = 0; k < KeepPicture.rectN[pass]; k++) {
                     int[] q = KeepPicture.rects[pass];
                     for (int py = q[k * 4 + 1]; py < q[k * 4 + 3]; py++) {
                        for (int px = q[k * 4]; px < q[k * 4 + 2]; px++) {
                           if (!(seen[py * w + px])) Check.check(false, "effects: a place left out, step " + step);
                        }
                     }
                  }
               }
               System.arraycopy(KeepPicture.worldRect, 0, KeepPicture.rects[2], 0, KeepPicture.worldN * 4); // as KeepPicture.store
               KeepPicture.rectN[0] = KeepPicture.rectN[1] = 0;
               KeepPicture.rectN[2] = KeepPicture.worldN;
               fxFrames++;
            }
            for (int pass = 0; pass < KeepPicture.rectN.length; pass++) {
               int c = KeepPicture.cut(pass);
               for (int k = 0; k < c; k++) {
                  int[] p = KeepPicture.piece;
                  int q = k * 6;
                  for (int py = p[q + 1]; py < p[q + 3]; py++) {
                     for (int px = p[q]; px < p[q + 2]; px++) {
                        pic[(py + p[q + 5]) * pw + px + p[q + 4]] = stack(n, index, px, py);
                     }
                  }
               }
            }
            if (KeepPicture.refresh > 0 && step % 100 == 0) { // spoiled for no reason the bookkeeping knows
               spoiled = step;
               for (int k = 0; k < 40; k++) {
                  pic[r.nextInt(pic.length)] = -5L;
               }
            }
            for (int py = 0; py < h && step - spoiled >= KeepPicture.refresh * (fx ? 2 : 1); py++) { // healed once the band has been round
               for (int px = 0; px < w; px++) {
                  if (pic[Math.floorMod(py + KeepPicture.scrollY, ph) * pw + Math.floorMod(px + KeepPicture.scrollX, pw)] != stack(n, index, px, py)) {
                     if (!(false)) Check.check(false, "walk: guard " + g + " round " + round + " step " + step + " window " + px + "," + py);
                  }
               }
            }
         }
      }
      KeepPicture.valid = KeepPicture.fx = false;
      System.out.println("KeepPictureTest: " + frames + " made-up frames, " + fxFrames + " as with keepEffects");
   }

   /** What lies over a pixel, in order, with what is in it. */
   private static long stack(int n, int[] index, int x, int y) {
      long v = 17;
      for (int i = 0; i < n; i++) {
         double[] q = KeepPicture.win;
         if (x + 0.5 > q[i * 4] && x + 0.5 < q[i * 4 + 2] && y + 0.5 > q[i * 4 + 1] && y + 0.5 < q[i * 4 + 3]) {
            v = v * 1000003L + index[i] * 65536L + KeepPicture.version[index[i]] + 1;
         }
      }
      return v;
   }

   private static long place(int x, int y) {
      return ((long)x << 32) + y;
   }

   private static void paint(long[] tex, int pw, int camX, int camY) {
      int n = KeepPicture.cut(0);
      for (int i = 0; i < n; i++) {
         int[] p = KeepPicture.piece;
         int q = i * 6;
         for (int y = p[q + 1]; y < p[q + 3]; y++) {
            for (int x = p[q]; x < p[q + 2]; x++) {
               tex[(y + p[q + 5]) * pw + x + p[q + 4]] = place(x + camX, y + camY);
            }
         }
      }
   }

   private static void fill(boolean[] m, String clash, int n, int x0, int y0, int x1, int y1) {
      for (int y = y0; y < y1; y++) {
         for (int x = x0; x < x1; x++) {
            Check.check(clash == null || !m[y * n + x], clash);
            m[y * n + x] = true;
         }
      }
   }
}
