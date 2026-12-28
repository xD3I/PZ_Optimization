package pzopt;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.sprite.SpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;

/**
 * Dev census (devDrawCensus=N, 2026-12-26): how much of the frame's draw list repeats. Every Nth frame the finished list (world and UI) is
 * copied into plain arrays just before the hand-off and compared with the list of the very next frame, entry by entry in order (a missing or
 * extra entry re-synchronises within WINDOW entries). Categories = the GPU section open on the game thread when the entry was recorded.
 *
 * <p>A pair of matched entries lands in the first class it fits: SAME (every field equal), SCROLL (equal once the category's common shift of the
 * four corners is taken off: what a scroll uniform would give), DEPTH (also the depth values differ by the category's common depth step),
 * DEPTH_ANY (depth differs by its own amount), COLOUR (colours differ too), MOVED (its own movement), OTHER (any other field). An entry with no
 * counterpart in the other frame is NEW. Entries that carry a drawer object (models, bakes, batched passes) are listed apart: their content is
 * behind the object. Game thread only; the frames it compares are slower, nothing else changes.
 */
public final class DrawCensus {
   public static final int EVERY = Config.DEV_DRAW_CENSUS;
   public static final boolean ON = EVERY > 0;
   private static final int WINDOW = 400, F = 34, I = 26;
   private static final float POS_EPS = 0.02F, Z_EPS = 2.0E-6F;

   private DrawCensus() {
   }

   private static final String[] CLASSES = {"same", "scroll", "depth", "depthAny", "colour", "moved", "other", "new"};

   private static final class Snap {
      int n;
      float[] f = new float[8192 * F];
      int[] i = new int[8192 * I];
      long[] key = new long[8192]; // what the entry is: everything but position, depth and colour
      String[] cat = new String[8192];
      double offX, offY;
      float zoom;

      void grow(int m) {
         if (m > key.length) {
            int c = m * 3 / 2;
            f = new float[c * F];
            i = new int[c * I];
            key = new long[c];
            cat = new String[c];
         }
      }
   }

   // the open section, and where in the populating list it changed (game thread)
   private static final String[] stack = new String[64];
   private static int depth;
   private static int marks;
   private static int[] markAt = new int[4096];
   private static String[] markCat = new String[4096];
   private static int frame;
   private static Snap prev = new Snap(), cur = new Snap(), prevUi = new Snap(), curUi = new Snap();
   private static boolean have;
   private static Thread gameThread;

   private static final class Row {
      long entries, quads, ops, drawers;
      final long[] cls = new long[CLASSES.length];
      long frames, dx0;
      final HashMap<String, Integer> types = new HashMap<>();
      final HashMap<String, Integer> changedTypes = new HashMap<>();
   }

   private static final Map<String, Row> rows = new LinkedHashMap<>();
   private static long pairs, ns, lastLog;
   private static double shift;

   /** GpuSections.begin / end (game thread): a category opens or closes. */
   static void section(String name, boolean end) {
      if (gameThread == null || Thread.currentThread() != gameThread) {
         return;
      }
      if (end) {
         if (depth > 0) depth--;
      } else if (depth < stack.length) {
         stack[depth++] = name;
      }
      if (sampling()) {
         mark(depth == 0 ? "rest" : stack[depth - 1]);
      }
   }

   private static boolean sampling() {
      int m = frame % EVERY;
      return m == 0 || m == 1;
   }

   private static void mark(String c) {
      if (marks < markAt.length) {
         GenericSpriteRenderState s = zombie.core.SpriteRenderer.instance.states.getPopulating();
         markAt[marks] = s.numSprites;
         markCat[marks++] = c;
      }
   }

   /** Game thread, SpriteRenderer.pushFrameDown: the frame's list is complete. */
   public static void frame(SpriteRenderState s) {
      gameThread = Thread.currentThread();
      int m = frame % EVERY;
      if (m <= 1 && s.numSprites > 0) {
         long t = System.nanoTime();
         Snap a = cur, b = curUi;
         take(a, s.sprite, s.style, s.numSprites, false);
         take(b, s.stateUi.sprite, s.stateUi.style, s.stateUi.numSprites, true);
         a.offX = IsoCamera.frameState.offX;
         a.offY = IsoCamera.frameState.offY;
         a.zoom = IsoCamera.frameState.zoom;
         if (m == 1 && have) {
            compare(prev, a);
            compare(prevUi, b);
            pairs++;
            shift += Math.hypot(a.offX - prev.offX, a.offY - prev.offY);
         }
         have = true;
         cur = prev;
         prev = a;
         curUi = prevUi;
         prevUi = b;
         ns += System.nanoTime() - t;
         if (System.nanoTime() - lastLog > 5_000_000_000L) {
            log();
         }
      }
      frame++;
      marks = 0;
      depth = 0;
      if (m == EVERY - 1 || EVERY == 1) have = false;
      if (sampling()) { // the next list starts empty (the populating state still holds an old one until prePopulating)
         markAt[0] = 0;
         markCat[0] = "rest";
         marks = 1;
      }
   }

   private static void take(Snap p, TextureDraw[] list, zombie.core.Styles.Style[] style, int n, boolean ui) {
      p.grow(n);
      p.n = n;
      int mk = 0;
      String cat = ui ? "ui" : "rest";
      for (int k = 0; k < n; k++) {
         while (!ui && mk < marks && markAt[mk] <= k) cat = markCat[mk++];
         TextureDraw d = list[k];
         int fo = k * F, io = k * I;
         float[] f = p.f;
         int[] in = p.i;
         f[fo] = d.x0; f[fo + 1] = d.y0; f[fo + 2] = d.x1; f[fo + 3] = d.y1; f[fo + 4] = d.x2; f[fo + 5] = d.y2; f[fo + 6] = d.x3; f[fo + 7] = d.y3;
         f[fo + 8] = d.z; f[fo + 9] = d.chunkDepth; f[fo + 10] = d.pzoptVD ? d.pzoptVDFront : 0; f[fo + 11] = d.pzoptVD ? d.pzoptVDFar : 0;
         boolean quad = d.type == TextureDraw.Type.glDraw;
         if (!quad) java.util.Arrays.fill(f, fo + 8, fo + 12, 0.0F);
         int u = fo + 12;
         if (quad) {
            f[u] = d.u0; f[u + 1] = d.v0; f[u + 2] = d.u1; f[u + 3] = d.v1; f[u + 4] = d.u2; f[u + 5] = d.v2; f[u + 6] = d.u3; f[u + 7] = d.v3;
            boolean t1 = d.tex1 != null;
            f[u + 8] = t1 ? d.tex1U0 : 0; f[u + 9] = t1 ? d.tex1V0 : 0; f[u + 10] = t1 ? d.tex1U1 : 0; f[u + 11] = t1 ? d.tex1V1 : 0;
            f[u + 12] = t1 ? d.tex1U2 : 0; f[u + 13] = t1 ? d.tex1V2 : 0; f[u + 14] = t1 ? d.tex1U3 : 0; f[u + 15] = t1 ? d.tex1V3 : 0;
            boolean t2 = d.tex2 != null;
            f[u + 16] = t2 ? d.tex2U0 : 0; f[u + 17] = t2 ? d.tex2V0 : 0; f[u + 18] = t2 ? d.tex2U2 : 0; f[u + 19] = t2 ? d.tex2V2 : 0;
         } else {
            java.util.Arrays.fill(f, u, fo + F, 0.0F);
            java.util.Arrays.fill(f, fo, fo + 8, 0.0F);
         }
         in[io] = d.type.ordinal();
         in[io + 1] = style[k] == null ? 0 : System.identityHashCode(style[k]);
         in[io + 2] = System.identityHashCode(quad ? d.tex : null); in[io + 3] = System.identityHashCode(quad ? d.tex1 : null); in[io + 4] = System.identityHashCode(quad ? d.tex2 : null);
         in[io + 5] = quad ? d.useAttribArray : 0;
         in[io + 6] = quad ? d.col0 : 0; in[io + 7] = quad ? d.getColor(1) : 0; in[io + 8] = quad ? d.getColor(2) : 0; in[io + 9] = quad ? d.getColor(3) : 0;
         boolean v = quad && d.useAttribArray != -1;
         in[io + 10] = v ? d.tex1Col0 : 0; in[io + 11] = v ? d.tex1Col1 : 0; in[io + 12] = v ? d.tex1Col2 : 0; in[io + 13] = v ? d.tex1Col3 : 0;
         // a TextureDraw is reused: every command type sets only its own fields, the others are stale
         int na = 0;
         switch (d.type) {
            case glDepthFunc, glEnable, glDisable, glStencilMask, glBlendEquation, glDepthMask, glBind, glClear, glGenerateMipMaps, StartShader, glIgnoreStyles, glBuffer, glDoStartFrame, glDoStartFrameFx, FBORenderChunkStart -> na = 1;
            case glBlendFunc, BindActiveTexture, glBindFramebuffer -> na = 2;
            case glStencilFunc, glStencilOp -> na = 3;
            case glBlendFuncSeparate, glColorMask, glViewport, ShaderUpdate, DrawWater, DrawPuddles, DrawModel -> na = 4;
            case glAlphaFunc -> na = 5;
            default -> { }
         }
         in[io + 14] = na >= 1 ? d.a : 0; in[io + 15] = na >= 2 && na < 5 ? d.b : 0; in[io + 16] = na >= 3 && na < 5 ? d.c : 0; in[io + 17] = na == 4 ? d.d : 0; in[io + 18] = na == 5 ? Float.floatToRawIntBits(d.f1) : 0;
         int uni = 0, uniN = 0;
         if (d.type == TextureDraw.Type.StartShader && d.drawer instanceof ShaderUniformSetter s) {
            long h = uniforms(s);
            uni = (int)h;
            uniN = (int)(h >>> 32);
         }
         in[io + 19] = uni; // values: classed "other" on their own
         in[io + 20] = uniN; // how many
         in[io + 21] = !quad && d.drawer != null && !(d.drawer instanceof ShaderUniformSetter) ? d.drawer.getClass().hashCode() : 0;
         long h = 17;
         h = h * 1000003L + in[io];
         h = h * 1000003L + in[io + 2]; h = h * 1000003L + in[io + 3]; h = h * 1000003L + in[io + 5];
         h = h * 1000003L + in[io + 14]; h = h * 1000003L + in[io + 21];
         if (quad) for (int q = 0; q < 8; q++) h = h * 1000003L + Float.floatToRawIntBits(f[u + q]);
         p.key[k] = h;
         p.cat[k] = cat;
      }
   }

   private static Field uType, uLoc, uNext;
   private static Field[] uf, ui4;

   private static long uniforms(ShaderUniformSetter s) {
      try {
         if (uType == null) {
            uf = new Field[4];
            ui4 = new Field[4];
            for (int k = 0; k < 4; k++) {
               (uf[k] = ShaderUniformSetter.class.getDeclaredField("f" + (k + 1))).setAccessible(true);
               (ui4[k] = ShaderUniformSetter.class.getDeclaredField("i" + (k + 1))).setAccessible(true);
            }
            (uLoc = ShaderUniformSetter.class.getDeclaredField("location")).setAccessible(true);
            (uNext = ShaderUniformSetter.class.getDeclaredField("next")).setAccessible(true);
            (uType = ShaderUniformSetter.class.getDeclaredField("type")).setAccessible(true);
         }
         int h = 1, n = 0;
         for (ShaderUniformSetter e = s; e != null; e = (ShaderUniformSetter)uNext.get(e)) {
            int ty = ((Enum<?>)uType.get(e)).ordinal();
            h = h * 31 + ty;
            h = h * 31 + uLoc.getInt(e);
            int c = ty >= 1 && ty <= 4 ? ty : 0;
            for (int k = 0; k < c; k++) h = h * 31 + Float.floatToRawIntBits(uf[k].getFloat(e));
            if (c == 0) h = h * 31 + ui4[0].getInt(e);
            n++;
         }
         return (long)n << 32 | h & 0xFFFFFFFFL;
      } catch (ReflectiveOperationException e) {
         return -1L;
      }
   }

   private static int[] pairOf = new int[0];

   private static void compare(Snap a, Snap b) {
      int n = b.n;
      if (pairOf.length < n) pairOf = new int[n * 3 / 2 + 16];
      int i = 0, j = 0;
      while (j < n) {
         if (i < a.n && a.key[i] == b.key[j]) {
            pairOf[j++] = i++;
            continue;
         }
         // nearest place where three entries in a row agree again
         int bi = -1, bj = -1;
         search:
         for (int d = 1; d <= WINDOW; d++) {
            for (int x = 0; x <= d; x++) {
               int p = i + x, q = j + d - x;
               if (agree(a, p, b, q)) {
                  bi = p;
                  bj = q;
                  break search;
               }
            }
         }
         if (bi < 0) {
            pairOf[j++] = -1;
            i++;
            continue;
         }
         while (j < bj) pairOf[j++] = -1;
         i = bi;
      }
      // per category: the common shift and depth step = the most frequent one of its matched quads
      HashMap<String, HashMap<Long, Integer>> sh = new HashMap<>(), zs = new HashMap<>();
      for (j = 0; j < n; j++) {
         int p = pairOf[j];
         if (p < 0 || b.i[j * I] != TextureDraw.Type.glDraw.ordinal()) continue;
         sh.computeIfAbsent(b.cat[j], c -> new HashMap<>()).merge(pack(b.f[j * F] - a.f[p * F], b.f[j * F + 1] - a.f[p * F + 1]), 1, Integer::sum);
         zs.computeIfAbsent(b.cat[j], c -> new HashMap<>()).merge((long)Math.round((zv(b, j) - zv(a, p)) * 1.0E6), 1, Integer::sum);
      }
      HashMap<String, float[]> common = new HashMap<>();
      for (String c : sh.keySet()) {
         long best = top(sh.get(c));
         common.put(c, new float[]{(int)(best >> 32) / 64.0F, (int)best / 64.0F, top(zs.get(c)) / 1.0E6F});
      }
      java.util.HashSet<String> seen = new java.util.HashSet<>();
      TextureDraw.Type[] T = TextureDraw.Type.values();
      for (j = 0; j < n; j++) {
         String c = b.cat[j];
         Row r = rows.computeIfAbsent(c, x -> new Row());
         if (seen.add(c)) r.frames++;
         r.entries++;
         TextureDraw.Type t = T[b.i[j * I]];
         boolean quad = t == TextureDraw.Type.glDraw;
         String tn = t.name();
         if (quad) r.quads++;
         else if (b.i[j * I + 21] != 0) {
            r.drawers++;
            r.types.merge(tn + "*", 1, Integer::sum);
            continue;
         } else r.ops++;
         r.types.merge(tn, 1, Integer::sum);
         int k = pairOf[j] < 0 ? 7 : classify(a, pairOf[j], b, j, common.get(c));
         r.cls[k]++;
         if (k >= 4) r.changedTypes.merge(tn + ":" + CLASSES[k], 1, Integer::sum);
      }
   }

   private static float zv(Snap s, int k) {
      float v = s.f[k * F + 10];
      return v != 0 ? v : s.f[k * F + 8];
   }

   private static boolean agree(Snap a, int p, Snap b, int q) {
      if (p >= a.n || q >= b.n || a.key[p] != b.key[q]) return false;
      for (int k = 1; k < 3; k++) if (p + k < a.n && q + k < b.n && a.key[p + k] != b.key[q + k]) return false;
      return true;
   }

   private static long pack(float x, float y) {
      return (long)Math.round(x * 64) << 32 | Math.round(y * 64) & 0xFFFFFFFFL;
   }

   private static long top(HashMap<Long, Integer> m) {
      long best = 0;
      int n = -1;
      for (Map.Entry<Long, Integer> e : m.entrySet()) if (e.getValue() > n) {
         n = e.getValue();
         best = e.getKey();
      }
      return best;
   }

   private static int classify(Snap a, int p, Snap b, int q, float[] com) {
      int po = p * I, qo = q * I, pf = p * F, qf = q * F;
      for (int k = 0; k < I; k++) if ((k < 6 || k > 13) && a.i[po + k] != b.i[qo + k]) return 6;
      for (int k = 12; k < F; k++) if (Math.abs(a.f[pf + k] - b.f[qf + k]) > 1.0E-6F) return 6;
      boolean same = true;
      for (int k = 0; k < 12; k++) if (a.f[pf + k] != b.f[qf + k]) same = false;
      boolean col = false;
      for (int k = 6; k < 14; k++) if (a.i[po + k] != b.i[qo + k]) col = true;
      if (com == null) return same && !col ? 0 : 6;
      if (same && !col) return 0;
      for (int k = 0; k < 8; k++) if (Math.abs(b.f[qf + k] - a.f[pf + k] - com[k & 1]) > POS_EPS) return 5;
      if (col) return 4;
      boolean zs = true, zc = true;
      for (int k = 8; k < 12; k++) {
         float d = b.f[qf + k] - a.f[pf + k];
         if (Math.abs(d) > 0) zs = false;
         if (Math.abs(d - com[2]) > Z_EPS && Math.abs(d) > 0) zc = false;
      }
      return zs ? 1 : zc ? 2 : 3;
   }

   private static void log() {
      if (pairs > 0) {
         StringBuilder sb = new StringBuilder(String.format("draw census: %d frame pairs, camera %.2f px a frame, %.1f ms a sample\n", pairs, shift / pairs, ns / 2e6 / pairs));
         Row all = new Row();
         for (Map.Entry<String, Row> e : rows.entrySet()) {
            line(sb, e.getKey(), e.getValue());
            Row r = e.getValue();
            all.entries += r.entries; all.quads += r.quads; all.ops += r.ops; all.drawers += r.drawers;
            for (int k = 0; k < all.cls.length; k++) all.cls[k] += r.cls[k];
         }
         line(sb, "ALL", all);
         Log.info(sb.toString());
      }
      rows.clear();
      pairs = 0;
      ns = 0;
      shift = 0;
      lastLog = System.nanoTime();
   }

   private static void line(StringBuilder sb, String name, Row r) {
      double p = pairs;
      sb.append(String.format("dc %-22s n %.0f q %.0f op %.0f drw %.0f |", name.replace(' ', '_'), r.entries / p, r.quads / p, r.ops / p, r.drawers / p));
      long t = Math.max(1, r.quads + r.ops);
      for (int k = 0; k < CLASSES.length; k++) sb.append(String.format(" %s %.2f%%", CLASSES[k], 100.0 * r.cls[k] / t));
      if (!r.types.isEmpty()) {
         sb.append(" | ");
         topN(sb, r.types, 7, p);
         sb.append(" | chg ");
         topN(sb, r.changedTypes, 6, p);
      }
      sb.append('\n');
   }

   private static void topN(StringBuilder sb, HashMap<String, Integer> m, int n, double p) {
      m.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(n).forEach(e -> sb.append(String.format("%s=%.1f ", e.getKey(), e.getValue() / p)));
   }
}
