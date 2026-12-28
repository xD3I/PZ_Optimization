package pzopt;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL20;
import zombie.core.skinnedmodel.model.VehicleModelInstance;

/**
 * Rain on glass, a vehicle's part: its windows as four flat panes in the chassis frame G (windscreen, rear window, the windows of either side), from the
 * triangles pzopt.CarGlass finds for a skin. A pane leans as such windows do; the few degrees a car differs by stretch the drops by a few percent.
 */
final class LiquidGlassCars {
   private LiquidGlassCars() {
   }

   private static final int TW = LiquidGlassGlsl.TW, TH = LiquidGlassGlsl.TH;
   private static final float DENSE = 128F; // texels a metre at most

   static final class Side {
      final float[] n = new float[3], u = new float[3], v = new float[3]; // out of the glass, along it, down it
      float u0, v0, lenU, lenV;
      byte[] mask; // TW x TH, x down the pane, y along it
   }

   static final class Info {
      final Side[] side = new Side[4];
   }

   /** Which pane a triangle or a pixel that looks this way belongs to: LiquidGlassGlsl.CAR has the same. */
   static int sideOf(float nx, float nz) {
      return Math.abs(nx) > 0.62F ? nx > 0F ? 2 : 3 : nz >= 0F ? 0 : 1;
   }

   /** tri: x, y, z, u, v of every corner; cls: CarGlass' map of the skin. */
   static Info build(float[] tri, byte[] cls, int w, int h, Matrix4f toG) {
      int n = tri.length / 15;
      float[] g = new float[n * 9];
      int[] of = new int[n];
      Vector3f p = new Vector3f(), a = new Vector3f(), b = new Vector3f();
      float mid = 0F, midZ = 0F;
      for (int i = 0; i < n * 3; i++) {
         toG.transformPosition(p.set(tri[i * 5], tri[i * 5 + 1], tri[i * 5 + 2]));
         g[i * 3] = p.x;
         g[i * 3 + 1] = p.y;
         g[i * 3 + 2] = p.z;
         mid += p.x / (n * 3);
         midZ += p.z / (n * 3);
      }
      Info info = new Info();
      for (int k = 0; k < 4; k++) {
         Side s = new Side();
         float[][] f = k == 0 ? new float[][] {{0F, 0.62F, 0.785F}, {1F, 0F, 0F}, {0F, -0.785F, 0.62F}} : k == 1 ? new float[][] {{0F, 0.5F, -0.866F}, {1F, 0F, 0F}, {0F, -0.866F, -0.5F}}
            : new float[][] {{k == 2 ? 0.95F : -0.95F, 0.31F, 0F}, {0F, 0F, 1F}, {k == 2 ? 0.31F : -0.31F, -0.95F, 0F}};
         System.arraycopy(f[0], 0, s.n, 0, 3);
         System.arraycopy(f[1], 0, s.u, 0, 3);
         System.arraycopy(f[2], 0, s.v, 0, 3);
         float lu = 1e9F, hu = -1e9F, lv = 1e9F, hv = -1e9F;
         int own = 0;
         for (int t = 0; t < n; t++) {
            int o = t * 9;
            a.set(g[o + 3] - g[o], g[o + 4] - g[o + 1], g[o + 5] - g[o + 2]);
            b.set(g[o + 6] - g[o], g[o + 7] - g[o + 1], g[o + 8] - g[o + 2]);
            a.cross(b);
            if (a.lengthSquared() < 1e-12F) {
               of[t] = -1;
               continue;
            }
            a.normalize();
            // (whichever way round its corners go: out is away from the middle)
            float cx = (g[o] + g[o + 3] + g[o + 6]) / 3F - mid, cz = (g[o + 2] + g[o + 5] + g[o + 8]) / 3F - midZ;
            boolean side = Math.abs(a.x) > 0.62F;
            of[t] = side ? cx > 0F ? 2 : 3 : Math.abs(a.y) < 0.2F ? cz > 0F ? 0 : 1 : a.y * a.z > 0F ? 0 : a.y * a.z < 0F ? 1 : cz > 0F ? 0 : 1;
            if (of[t] != k) {
               continue;
            }
            own++;
            for (int c = 0; c < 3; c++) {
               float x = g[o + c * 3], y = g[o + c * 3 + 1], z = g[o + c * 3 + 2], u = x * s.u[0] + y * s.u[1] + z * s.u[2], v = x * s.v[0] + y * s.v[1] + z * s.v[2];
               lu = Math.min(lu, u);
               hu = Math.max(hu, u);
               lv = Math.min(lv, v);
               hv = Math.max(hv, v);
            }
         }
         if (own == 0) {
            continue;
         }
         int full = 0;
         for (int pass = 0; pass < 2; pass++) { // (the triangles go on past the glass: once to see where it is, then as close as it fits)
            s.u0 = lu - 0.02F;
            s.v0 = lv - 0.02F;
            s.lenU = Math.max(hu - lu + 0.04F, TH / DENSE);
            s.lenV = Math.max(hv - lv + 0.04F, TW / DENSE);
            s.mask = new byte[TW * TH];
            full = 0;
            for (int t = 0; t < n; t++) {
               if (of[t] == k) {
                  full += fill(s, g, t * 9, tri, t * 15, cls, w, h);
               }
            }
            if (pass == 0) {
               lu = lv = 1e9F;
               hu = hv = -1e9F;
               for (int i = 0; i < TW * TH; i++) {
                  if (s.mask[i] != 0) {
                     float v = s.v0 + (i % TW + 0.5F) * s.lenV / TW, u = s.u0 + (i / TW + 0.5F) * s.lenU / TH;
                     lu = Math.min(lu, u - s.lenU / TH);
                     hu = Math.max(hu, u + s.lenU / TH);
                     lv = Math.min(lv, v - s.lenV / TW);
                     hv = Math.max(hv, v + s.lenV / TW);
                  }
               }
               if (hu < lu) {
                  break;
               }
            }
         }
         if (full > 60) {
            info.side[k] = s;
         }
      }
      return info;
   }

   private static int fill(Side s, float[] g, int o, float[] tri, int q, byte[] cls, int w, int h) {
      float[] x = new float[3], y = new float[3];
      for (int c = 0; c < 3; c++) {
         float a = g[o + c * 3], b = g[o + c * 3 + 1], d = g[o + c * 3 + 2];
         x[c] = (a * s.v[0] + b * s.v[1] + d * s.v[2] - s.v0) * TW / s.lenV;
         y[c] = (a * s.u[0] + b * s.u[1] + d * s.u[2] - s.u0) * TH / s.lenU;
      }
      float area = (x[1] - x[0]) * (y[2] - y[0]) - (x[2] - x[0]) * (y[1] - y[0]);
      if (Math.abs(area) < 1e-6F) {
         return 0;
      }
      int x0 = Math.max(0, (int)Math.min(x[0], Math.min(x[1], x[2]))), x1 = Math.min(TW - 1, (int)Math.max(x[0], Math.max(x[1], x[2])));
      int y0 = Math.max(0, (int)Math.min(y[0], Math.min(y[1], y[2]))), y1 = Math.min(TH - 1, (int)Math.max(y[0], Math.max(y[1], y[2]))), n = 0;
      for (int j = y0; j <= y1; j++) {
         for (int i = x0; i <= x1; i++) {
            float px = i + 0.5F, py = j + 0.5F, b = ((px - x[0]) * (y[2] - y[0]) - (x[2] - x[0]) * (py - y[0])) / area, c = ((x[1] - x[0]) * (py - y[0]) - (px - x[0]) * (y[1] - y[0])) / area, a = 1F - b - c;
            if (a < -0.002F || b < -0.002F || c < -0.002F) {
               continue;
            }
            float u = a * tri[q + 3] + b * tri[q + 8] + c * tri[q + 13], v = a * tri[q + 4] + b * tri[q + 9] + c * tri[q + 14];
            u -= (float)Math.floor(u);
            v -= (float)Math.floor(v);
            int z = cls[Math.min(h - 1, (int)(v * h)) * w + Math.min(w - 1, (int)(u * w))];
            if (z > 0 && z < CarGlass.CLS_MIRROR) {
               s.mask[j * TW + i] = (byte)255;
               n++;
            }
         }
      }
      return n;
   }

   // --------------------------------------------------------------------------------------------------------- render thread

   private static final java.util.HashMap<String, Info> KNOWN = new java.util.HashMap<>();
   private static final java.util.HashSet<String> ASKED = new java.util.HashSet<>();

   /** The panes of this car, or null while they are being worked out. */
   static Info of(VehicleModelInstance vmi, Object mesh, String script, Matrix4f toG) {
      if (!(mesh instanceof zombie.core.skinnedmodel.model.ModelMesh m)) {
         return null;
      }
      CarGlass.GlassMap map = CarGlass.glassMap(vmi);
      int[] tris = map == null ? null : CarGlass.windowTriangles(m, map);
      float[] c = tris == null ? null : CarGlass.WINDOW_CORNERS.get(tris);
      if (c == null) {
         return null;
      }
      String key = script + '#' + System.identityHashCode(tris);
      synchronized (KNOWN) {
         Info got = KNOWN.get(key);
         if (got != null || !ASKED.add(key)) {
            return got;
         }
      }
      final Matrix4f t = new Matrix4f(toG);
      final byte[] cls = map.cls;
      final int w = map.w, h = map.h;
      java.util.concurrent.CompletableFuture.runAsync(() -> {
         Info i;
         try {
            i = build(c, cls, w, h, t);
         } catch (Throwable e) {
            Log.warn("rain on glass: the windows of " + script + ": " + e);
            i = new Info();
         }
         synchronized (KNOWN) {
            KNOWN.put(key, i);
         }
         StringBuilder o = new StringBuilder();
         for (int k = 0; k < 4; k++) {
            Side s = i.side[k];
            o.append(k == 0 ? "front " : k == 1 ? ", rear " : k == 2 ? ", side " : ", side ").append(s == null ? "none" : String.format(java.util.Locale.ROOT, "%.2f x %.2f m", s.lenU, s.lenV));
         }
         Log.info("rain on glass: " + script + ": " + o);
      });
      return null;
   }

   private static final float[] DATA = new float[4 * 3 * 4];
   private static final int[] AT = {9, 13, 2, 6, 10, 14}; // (CarGlass: where the game keeps a window's flags)

   /** A car's four panes as the programs want them, twelve vectors from `at` on; false: none has a tile. */
   private static boolean panes(LiquidCars.Shot s, float[] to, int at) {
      LiquidGlassCars.Info info = s.info;
      boolean any = false;
      for (int k = 0; k < 4; k++) {
         Side d = info == null ? null : info.side[k];
         int o = at + k * 12, t = s.glass[k];
         to[o + 8] = -1F;
         if (d == null || t < 0) {
            continue;
         }
         any = true;
         System.arraycopy(d.u, 0, to, o, 3);
         to[o + 3] = d.u0;
         System.arraycopy(d.v, 0, to, o + 4, 3);
         to[o + 7] = d.v0;
         to[o + 8] = t % LiquidGlassGlsl.COLS * TW;
         to[o + 9] = t / LiquidGlassGlsl.COLS * TH;
         to[o + 10] = TW / d.lenV;
         to[o + 11] = TH / d.lenU;
      }
      return any;
   }

   private static final float[] ALL = new float[LiquidCarsGlsl.SLOTS * 4 * 3 * 4];

   /** The panes of the cars in a film's step, for LiquidGlassGlsl.CAR_WASH; false: no water on any. */
   static boolean collect(LiquidCars.Shot[] list, int n) {
      if (LiquidGlassGpu.map == 0 || LiquidGlassGpu.failed) {
         return false;
      }
      boolean any = false;
      for (int i = 0; i < n; i++) {
         any |= panes(list[i], ALL, i * 48);
      }
      return any;
   }

   static void wash() {
      GL20.glUniform4fv(LiquidGpu.loc("uGp"), ALL);
   }

   /** Into the wet car's program: the tiles of its panes. */
   static void uniforms(LiquidCars.Shot s, VehicleModelInstance vmi, boolean windows) {
      boolean any = windows && s.info != null && LiquidGlassGpu.map != 0 && !LiquidGlassGpu.failed && panes(s, DATA, 0);
      int gone = 0;
      for (int k = 0; vmi != null && k < 6; k++) {
         float[] m = vmi.textureUninstall1;
         gone |= m != null && AT[k] < m.length && m[AT[k]] >= 0.5F ? 1 << k : 0;
      }
      LiquidGpu.u4("uGlI", any ? 1F : 0F, gone, Config.DEV_LIQUID_VIEW == 12 ? 1F : 0F, 0F);
      if (any) {
         GL20.glUniform4fv(LiquidGpu.loc("uGl"), DATA);
         LiquidGlassGpu.textures(true);
      }
   }

   /** The car's glass has this water on it: carGlass' own drops stay away. */
   static boolean has(LiquidCars.Shot s) {
      if (s == null || s.info == null) {
         return false;
      }
      for (int t : s.glass) {
         if (t >= 0) {
            return true;
         }
      }
      return false;
   }
}
