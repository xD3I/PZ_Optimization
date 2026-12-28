package pzopt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which squares have blood on them, read off the GPU without waiting for it ({@link LiquidGpu.Errand}): in multiplayer, or without
 * liquidPersist, no store tells ({@link LiquidKeep}), and the player still has to be offered what he sees to be cleaned. The rig
 * {@link LiquidCleanRig} holds what the game says against one of its own.
 */
final class LiquidLook implements LiquidGpu.Keeper {
   /** What lies on a page: the most on one texel (mm of blood and stain), all of it (ml). */
   record Page(int x, int y, int level, int face, float most, float ml, int chg) {
   }

   private static final int AGAIN = 480; // steps after which a page known to be bloody is read again (it may be washed)

   private final boolean all; // each look reads every page that changed
   final Map<Long, Page> pages = new ConcurrentHashMap<>();
   private final Map<Long, Long> wiped = new ConcurrentHashMap<>(); // cleaned: what was asked for before that no longer holds
   private volatile int out;
   private volatile long seq;
   volatile int looks;
   private double at = -9.0;

   LiquidLook(boolean all) {
      this.all = all;
   }

   /** Game thread. */
   void look() {
      if (this.out == 0) {
         this.out = 1;
         LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.TABLE);
         e.seq = this.seq;
         LiquidGpu.errands.add(e);
      }
   }

   /** Once a second while something may have changed; now: seconds that run on. */
   void frame(double now) {
      if (LiquidGpu.stepped && now - this.at > 1.0) {
         this.at = now;
         this.look();
      }
   }

   /** Blood to be seen on one of these faces, a bit each? */
   boolean seen(int x, int y, int level, int faces) {
      for (int f = 0; f < 9 && !this.pages.isEmpty(); f++) {
         Page p = (faces >> f & 1) == 0 ? null : this.pages.get(LiquidPage.key(x, y, level, f));
         if (p != null && p.most >= LiquidPage.SEEN) {
            return true;
         }
      }
      return false;
   }

   /** Cleaned: faces, a bit each. Whatever is on them goes. */
   void wipe(int x, int y, int level, int faces) {
      LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.DROP);
      e.drops = new int[Integer.bitCount(faces) * 4];
      this.seq++;
      for (int f = 0, n = 0; f < 9; f++) {
         if ((faces >> f & 1) != 0) {
            long k = LiquidPage.key(x, y, level, f);
            this.wiped.put(k, this.seq);
            this.pages.remove(k);
            e.drops[n++] = x & 0xFFFF | y << 16;
            e.drops[n++] = level + 64 << 4 | f;
            e.drops[n++] = -1;
            e.drops[n++] = 0;
         }
      }
      LiquidGpu.errands.add(e);
   }

   // ---- render thread

   private static long key(int[] t, int o) {
      return LiquidPage.key(t[o] & 0xFFFF, t[o] >>> 16, (t[o + 1] >>> 4) - 64, t[o + 1] & 15);
   }

   @Override
   public void table(int[] t, int film, int order, long seq) {
      int k = LiquidFilmGlsl.PAGE;
      HashSet<Long> there = new HashSet<>();
      ArrayList<Integer> slots = new ArrayList<>();
      for (int i = 0; i < t.length / k; i++) {
         int o = i * k;
         if (t[o + 6] == 0 || (t[o + 12] | t[o + 13]) == 0) {
            continue;
         }
         long key = key(t, o);
         there.add(key);
         Page p = this.pages.get(key);
         if (p == null || p.chg != t[o + 22] && (this.all || p.most < LiquidPage.SEEN || film - p.chg > AGAIN)) {
            slots.add(i);
         }
      }
      this.pages.keySet().retainAll(there);
      this.wiped.values().removeIf(w -> w <= seq);
      int n = Math.min(this.all ? 1024 : 128, slots.size());
      this.out = (n + LiquidGpu.TAKEN - 1) / LiquidGpu.TAKEN;
      for (int i = 0; i < n; i += LiquidGpu.TAKEN) {
         LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.TAKE);
         e.slots = slots.subList(i, Math.min(n, i + LiquidGpu.TAKEN)).stream().mapToInt(Integer::intValue).toArray();
         e.seq = seq;
         LiquidGpu.errands.add(e);
      }
      if (n == 0) {
         this.looks++;
      }
   }

   @Override
   public void taken(int[] t, short[][] texels, int order, long seq) {
      for (int i = 0; i < texels.length; i++) {
         int o = i * LiquidFilmGlsl.PAGE;
         Long w = this.wiped.get(key(t, o));
         if (t[o + 6] == 0 || t[o + 5] != 0 || w != null && w > seq) {
            continue;
         }
         float most = 0F;
         double sum = 0.0;
         short[] s = texels[i];
         for (int j = 0; j < s.length; j += 4) {
            float v = Float.float16ToFloat(s[j + 1]) + Float.float16ToFloat(s[j + 2]);
            if (v > 0F && v < 1e4F) {
               most = Math.max(most, v);
               sum += v;
            }
         }
         int face = t[o + 1] & 15;
         this.pages.put(key(t, o), new Page(t[o] & 0xFFFF, t[o] >>> 16, (t[o + 1] >>> 4) - 64, face, most, (float)(sum * LiquidPage.ml(face)), t[o + 22]));
      }
      if (--this.out == 0) {
         this.looks++;
      }
   }

   @Override
   public void given(LiquidGpu.Errand e, int order) {
   }
}
