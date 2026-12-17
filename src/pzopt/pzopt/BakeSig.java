package pzopt;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.TreeMap;
import zombie.core.Core;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * devBakeSig (2026-12-11), the dirty-square and unchanged-bake counter. It answers two questions about chunk bakes: how many
 * of the chunk's squares were dirty when a level re-baked for light, and how much of what the bake drew differs from the bake
 * it replaces (nothing at all = the re-bake was not needed; a few entries = what a partial re-bake would have to draw).
 *
 * <p>Each level's draw-list entries are copied when its bake has recorded them and compared, in order, with the copy of the
 * same texture and level's previous bake. Positions and depths carry a tolerance: a bake's depths are differences against
 * the camera chunk's depth and round differently when that chunk changes. What a custom drawer draws (item models, the AO
 * job) is not in the entry, so only its class is compared; those entries are counted ("drawers"). LightingJNI reports every
 * square whose light change invalidated its level, with the kind of change; a bake's line of the table is the union of the
 * kinds since the level's last bake. Under pixelLight the only kind is the visibility bits, and the table is per transition.
 *
 * <p>Dev only: a few hundred entries are copied a bake. Nothing is drawn differently.
 */
public final class BakeSig {
   private BakeSig() {
   }

   public static final boolean ON = Config.DEV_BAKE_SIG;

   /** Kinds of light change (bit set). */
   public static final int VERT = 1, INFO = 2, DARK = 4, DARK_TARGET = 8, LEVEL = 16, VIS = 32;

   static final int F = 18, I = 7; // floats, ints an entry

   /** One level's bake: its entries, and which texture region they cover. */
   static final class Sig {
      int n;
      float[] f = new float[0];
      int[] i = new int[0];
      int wx, wy;

      void grow(int want) {
         if (this.f.length < want * F) {
            this.f = new float[want * F];
            this.i = new int[want * I];
         }
         this.n = want;
      }
   }

   /** The comparison of two bakes. */
   static final class Diff {
      int changed; // entries that differ (position by position; a different count of entries: all from the first difference on)
      boolean reordered; // the entry counts differ
      float area; // the changed entries' bounding box over all entries' bounding box, 0..1
   }

   static Diff compare(Sig a, Sig b) {
      Diff d = new Diff();
      float[] all = box(), part = box();
      int n = Math.min(a.n, b.n);
      boolean tail = a.n != b.n;
      d.reordered = tail;
      boolean from = false;
      for (int k = 0; k < Math.max(a.n, b.n); k++) {
         boolean same = k < n && !(tail && from) && same(a, b, k);
         if (!same) {
            from = true;
            d.changed++;
            if (k < a.n) add(part, a, k);
            if (k < b.n) add(part, b, k);
         }
         if (k < a.n) add(all, a, k);
         if (k < b.n) add(all, b, k);
      }
      float whole = size(all);
      d.area = d.changed == 0 || whole <= 0.0F ? 0.0F : size(part) / whole;
      return d;
   }

   private static boolean same(Sig a, Sig b, int k) {
      for (int j = k * I; j < (k + 1) * I; j++) {
         if (a.i[j] != b.i[j]) return false;
      }
      for (int j = 0; j < F; j++) {
         float x = a.f[k * F + j], y = b.f[k * F + j];
         if (x != y && !(Math.abs(x - y) <= (j < 8 ? 0.01F : 2.0E-6F))) return false;
      }
      return true;
   }

   private static float[] box() {
      return new float[]{Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
   }

   private static void add(float[] b, Sig s, int k) {
      if (s.i[k * I + 2] == 0) return; // no texture: a state change has no place
      for (int j = 0; j < 4; j++) {
         float x = s.f[k * F + j], y = s.f[k * F + 4 + j];
         b[0] = Math.min(b[0], x);
         b[1] = Math.min(b[1], y);
         b[2] = Math.max(b[2], x);
         b[3] = Math.max(b[3], y);
      }
   }

   private static float size(float[] b) {
      return b[2] <= b[0] || b[3] <= b[1] ? 0.0F : (b[2] - b[0]) * (b[3] - b[1]);
   }

   static int typeOf(TextureDraw t) {
      return t.type == null ? -1 : t.type.ordinal();
   }

   /** Every type of entry fills its own fields of the pooled TextureDraw; the others hold an earlier use's values. */
   private static int args(TextureDraw t) {
      return switch (t.type) {
         case glDepthFunc, glEnable, glDisable, glStencilMask, glBlendEquation, glDepthMask, glClear, StartShader -> t.a;
         case glBlendFunc -> 31 * t.a + t.b;
         case glStencilFunc, glStencilOp -> 31 * (31 * t.a + t.b) + t.c;
         case glBlendFuncSeparate, glViewport -> 31 * (31 * (31 * t.a + t.b) + t.c) + t.d;
         case glAlphaFunc -> 31 * t.a + Float.floatToIntBits(t.f1);
         default -> 0;
      };
   }

   /** An entry whose picture is a drawer's, unseen here. */
   static boolean custom(TextureDraw t) {
      return t.drawer != null && t.type != TextureDraw.Type.StartShader && t.type != TextureDraw.Type.glDraw;
   }

   /**
    * A start's uniform values (ShaderUniformSetter.pzoptDescribe: "Uniform2f@3=f1,f2,f3,f4/i1,i2 " a setter), rounded to
    * 1/1000: depths move by less when the camera crosses a chunk. A pooled setter holds an earlier use's values in the fields
    * its type does not set, so only the type's own count.
    */
   static int uniforms(String text) {
      int h = 0;
      for (String e : text.split(" ")) {
         int at = e.indexOf('@'), eq = e.indexOf('='), slash = e.indexOf('/');
         if (at < 2 || eq < at || slash < eq) continue;
         h = 31 * h + e.substring(0, eq).hashCode();
         int n = e.charAt(at - 2) - '0';
         boolean ints = e.charAt(at - 1) == 'i';
         if (n < 1 || n > 4) continue; // sets nothing
         String[] v = (ints ? e.substring(slash + 1) : e.substring(eq + 1, slash)).split(",");
         for (int k = 0; k < Math.min(n, v.length); k++) {
            h = 31 * h + (ints ? v[k].hashCode() : Math.round(Float.parseFloat(v[k]) * 1000.0F));
         }
      }
      return h;
   }

   /** Copies one entry. A custom drawer counts by its class; a GL state entry by its type and its small ints. */
   static void copy(Sig s, int k, TextureDraw t) {
      int i = k * I, f = k * F;
      boolean sprite = t.type == TextureDraw.Type.glDraw;
      s.i[i] = typeOf(t);
      s.i[i + 1] = t.type == null ? 0 : args(t);
      s.i[i + 2] = sprite && t.tex != null ? System.identityHashCode(t.tex) | 1 : 0;
      s.i[i + 3] = sprite ? t.col0 : 0;
      s.i[i + 4] = sprite ? t.singleCol ? t.col0 : 31 * (31 * t.col1 + t.col2) + t.col3 : 0;
      s.i[i + 5] = sprite ? (t.tex1 == null ? 0 : System.identityHashCode(t.tex1) | 1) + 31 * t.useAttribArray : 0;
      s.i[i + 6] = custom(t) ? t.drawer.getClass().hashCode() : t.type == TextureDraw.Type.StartShader && t.drawer instanceof ShaderUniformSetter u ? uniforms(u.pzoptDescribe()) : 0;
      if (!sprite) {
         Arrays.fill(s.f, f, f + F, 0.0F);
         return;
      }
      s.f[f] = t.x0;
      s.f[f + 1] = t.x1;
      s.f[f + 2] = t.x2;
      s.f[f + 3] = t.x3;
      s.f[f + 4] = t.y0;
      s.f[f + 5] = t.y1;
      s.f[f + 6] = t.y2;
      s.f[f + 7] = t.y3;
      s.f[f + 8] = t.u0;
      s.f[f + 9] = t.u1;
      s.f[f + 10] = t.u2;
      s.f[f + 11] = t.u3;
      s.f[f + 12] = t.v0;
      s.f[f + 13] = t.v1;
      s.f[f + 14] = t.v2;
      s.f[f + 15] = t.v3;
      s.f[f + 16] = t.z;
      s.f[f + 17] = t.chunkDepth;
   }

   // ---- the light changes of a chunk's levels ----
   private static final class Light {
      final long[] squares = new long[64]; // per level: the changed squares of the 8 x 8
      final int[] causes = new int[64];
      final long[] vis = new long[64]; // per level: visibility transitions seen (bit was * 8 + now)
   }

   private static final IdentityHashMap<IsoChunk, Light> lights = new IdentityHashMap<>();

   /** LightingJNI, any thread: a square's light change invalidated its level. */
   public static void square(IsoGridSquare sq, int causes, int was, int now) {
      IsoChunk c = sq.chunk;
      int li = sq.z + 32;
      if (c == null || li < 0 || li >= 64 || causes == 0) return;
      synchronized (lights) {
         Light l = lights.get(c);
         if (l == null) {
            if (lights.size() > 4096) lights.clear();
            lights.put(c, l = new Light());
         }
         l.squares[li] |= 1L << ((sq.y & 7) * 8 + (sq.x & 7));
         l.causes[li] |= causes;
         if ((causes & VIS) != 0) l.vis[li] |= 1L << ((was & 7) * 8 + (now & 7));
      }
   }

   // ---- one bake ----
   private static final String[] KINDS = {"create", "object", "cutaway", "trees", "redraw", "lighting", "other"};
   private static final IdentityHashMap<FBORenderChunk, Sig[]> sigs = new IdentityHashMap<>();
   private static int kind = -1, start;
   private static Sig scratch = new Sig();
   private static long bytesNs;

   /** Before beginRenderChunkLevel clears the flags: why this level bakes. */
   public static void why(FBORenderLevels levels, int level, float zoom) {
      kind = !levels.isDirty(level, zoom) ? 6
         : levels.isDirty(level, 512L, zoom) ? 0
         : levels.isDirty(level, 1L | 2L | 4L | 8L | 16L | 64L | 128L | 256L, zoom) ? 1
         : levels.isDirty(level, 2048L | 8192L | 16384L, zoom) ? 2
         : levels.isDirty(level, 4096L, zoom) ? 3
         : levels.isDirty(level, 1024L, zoom) ? 4
         : levels.isDirty(level, 32L, zoom) ? 5 : 6;
   }

   /** The level's draws start here. */
   public static void begin() {
      start = DrawRecorder.real().numSprites;
   }

   /** The level's draws are recorded. */
   public static void end(FBORenderChunk rc, IsoChunk c, int level) {
      if (rc == null || kind < 0) return;
      long t0 = System.nanoTime();
      GenericSpriteRenderState real = DrawRecorder.real();
      int n = real.numSprites - start;
      int li = level + 32;
      if (n < 0 || li < 0 || li >= 64) return;
      Sig s = scratch;
      s.grow(n);
      int drawers = 0;
      for (int k = 0; k < n; k++) {
         TextureDraw t = real.sprite[start + k];
         copy(s, k, t);
         if (custom(t)) drawers++;
      }
      s.wx = c.wx;
      s.wy = c.wy;
      Sig[] slots = sigs.get(rc);
      if (slots == null) {
         if (sigs.size() > 3000) sigs.clear();
         sigs.put(rc, slots = new Sig[64]);
      }
      Sig old = slots[li];
      slots[li] = s;
      scratch = old == null ? new Sig() : old;
      int causes = 0, squares = 0;
      long vis = 0L;
      synchronized (lights) {
         Light l = lights.get(c);
         if (l != null) {
            causes = l.causes[li];
            squares = Long.bitCount(l.squares[li]);
            vis = l.vis[li];
            l.causes[li] = 0;
            l.squares[li] = 0L;
            l.vis[li] = 0L;
         }
      }
      Diff d = old == null || old.wx != s.wx || old.wy != s.wy ? null : compare(old, s);
      tally(kind, d, n, drawers, squares, causes, vis);
      bytesNs += System.nanoTime() - t0;
      log();
   }

   // ---- the tables ----
   /** One row: bakes compared, bakes that drew the same, entries, entries changed, dirty squares, and how the changed area spreads. */
   static final class Row {
      long bakes, first, same, few, entries, changed, drawers, squares, recount;
      double area;

      void add(Diff d, int n, int drawerCount, int dirty) {
         this.entries += n;
         this.drawers += drawerCount;
         this.squares += dirty;
         if (d == null) {
            this.first++;
            return;
         }
         this.bakes++;
         if (d.changed == 0) {
            this.same++;
         } else if (d.area <= 0.25F) {
            this.few++;
         }
         this.changed += d.changed;
         this.area += d.area;
         if (d.reordered) this.recount++;
      }

      String text() {
         long all = this.bakes + this.first;
         if (all == 0L) return "none";
         return String.format(java.util.Locale.ROOT,
            "bakes=%d first=%d same=%d (%.1f %%) within a quarter=%d (%.1f %%) entries=%.0f changed=%.1f area=%.2f dirtySquares=%.1f drawers=%.1f recount=%d",
            this.bakes, this.first, this.same, pct(this.same, this.bakes), this.few, pct(this.few, this.bakes), (double)this.entries / all,
            this.bakes == 0 ? 0.0 : (double)this.changed / this.bakes, this.bakes == 0 ? 0.0 : this.area / this.bakes,
            (double)this.squares / all, (double)this.drawers / all, this.recount);
      }

      private static double pct(long a, long b) {
         return b == 0L ? 0.0 : 100.0 * a / b;
      }
   }

   static final Row[] byKind = new Row[KINDS.length];
   static final TreeMap<String, Row> byCause = new TreeMap<>(); // lighting-only bakes
   private static long logAt;

   static void tally(int kind, Diff d, int n, int drawers, int squares, int causes, long vis) {
      Row r = byKind[kind];
      if (r == null) r = byKind[kind] = new Row();
      r.add(d, n, drawers, squares);
      if (kind == 5) {
         byCause.computeIfAbsent(causeName(causes, vis), k -> new Row()).add(d, n, drawers, squares);
      }
   }

   /** "vert+dark", or under pixelLight "vis 2>6" (one transition), "vis seen-state" (any from or to 0), "vis mixed". */
   static String causeName(int causes, long vis) {
      if (causes == 0) return "unknown";
      if (causes == VIS) {
         if (Long.bitCount(vis) == 1) {
            int b = Long.numberOfTrailingZeros(vis);
            return "vis " + (b >> 3) + ">" + (b & 7);
         }
         for (int b = 0; b < 64; b++) {
            if ((vis >>> b & 1L) != 0L && ((b >> 3) == 0 || (b & 7) == 0)) return "vis seen-state";
         }
         return "vis mixed";
      }
      StringBuilder s = new StringBuilder();
      String[] names = {"vert", "info", "dark", "darkTarget", "level", "vis"};
      for (int b = 0; b < names.length; b++) {
         if ((causes >> b & 1) != 0) s.append(s.length() == 0 ? "" : "+").append(names[b]);
      }
      return s.toString();
   }

   private static void log() {
      long now = System.currentTimeMillis();
      if (now < logAt) return;
      boolean first = logAt == 0L;
      logAt = now + 5000L;
      if (first) return;
      StringBuilder s = new StringBuilder("bake sig (zoom ").append(Core.getInstance().getZoom(0)).append(", counter ").append(bytesNs / 1000000L).append(" ms so far)");
      for (int k = 0; k < KINDS.length; k++) {
         if (byKind[k] != null) s.append(" | ").append(KINDS[k]).append(": ").append(byKind[k].text());
      }
      Log.info(s.toString());
      for (java.util.Map.Entry<String, Row> e : byCause.entrySet()) {
         Log.info("bake sig lighting [" + e.getKey() + "]: " + e.getValue().text());
      }
   }
}
