package pzopt;

import java.util.ArrayList;
import java.util.List;

/** Cleaning the liquid's blood: which faces a square has, when blood that still runs is known, and that nothing of a cleaned face comes back. A film of paper stands for the GPU's. */
public class LiquidCleanTest {
   private static final int X = 10007, Y = 9001, L = 0, WORD = 128 | 1 | 2 | 4; // floor, north wall, west wall
   private static final int NORTH = 2, ALL = 0x1FF;

   public static void main(String[] args) {
      faces();
      seen();
      keep();
      look();
      System.out.println("LiquidCleanTest ok");
   }

   private static void faces() {
      Check.check(LiquidKeep.faces(0, 0) == ALL, "a square the map does not know: all it may have");
      Check.check(LiquidKeep.faces(128 | 1, 0) == 1, "open floor: no wall's blood, whatever once hung there");
      Check.check(LiquidKeep.faces(128 | 1 | 2, 0) == 3 && LiquidKeep.faces(128 | 1 | 4, 0) == 5 && LiquidKeep.faces(WORD, 0) == 7, "a north wall, a west wall, a corner");
      Check.check(LiquidKeep.faces(128 | 8, 0) == 2 && LiquidKeep.faces(128 | 16, 0) == 4, "a wire fence");
      Check.check(LiquidKeep.faces(128 | 1 | 5 << 16, 0) == (1 | 8 | 16), "a fridge: both halves of its picture");
      Check.check(LiquidKeep.faces(WORD, 7 | 4096) == (7 | 32 | 64) && LiquidKeep.faces(WORD, 7 | 4096 | 2048) == (7 | 128 | 256), "a door: the faces of how it stands now");
   }

   private static short[] film(float mm, int texels) {
      short[] t = new short[LiquidPage.SHORTS];
      for (int i = 0; i < texels; i++) {
         t[i * 4 + 2] = Float.floatToFloat16(mm);
      }
      return t;
   }

   private static void seen() {
      LiquidPage p = new LiquidPage(X, Y, L, 1);
      p.encode(film(0.4F, 2), -1L);
      Check.check(p.ml < 0.5F && p.seen(), "one small drop on a wall is to be seen: " + p.ml + " ml");
      p.encode(film(0.01F, 4096), -1L);
      Check.check(p.ml > 5F && !p.seen(), "a breath of it all over the wall is not: " + p.ml + " ml");
      LiquidPage q = new LiquidPage(X, Y, L, 1);
      p.encode(film(0.4F, 2), -1L);
      q.m = p.m;
      q.data = p.data;
      Check.check(q.seen(), "the same from a save");
   }

   private static int k0() {
      return X & 0xFFFF | Y << 16;
   }

   /** The GPU's table: the wall's page, {@code still} steps since something moved on it. */
   private static int[] table(int film, int still, int chg, boolean there) {
      int[] t = new int[LiquidFilmGlsl.PAGE * 4];
      if (there) {
         t[0] = k0();
         t[1] = L + 64 << 4 | 1;
         t[3] = t[7] = film - still;
         t[6] = 1;
         t[12] = 1;
         t[22] = chg;
      }
      return t;
   }

   private static List<LiquidGpu.Errand> errands() {
      List<LiquidGpu.Errand> l = new ArrayList<>();
      for (LiquidGpu.Errand e; (e = LiquidGpu.errands.poll()) != null;) {
         l.add(e);
      }
      return l;
   }

   private static final class Film {
      boolean there = true;
      int film = 1000, order;
      final List<Runnable> late = new ArrayList<>(); // readings that have not come back yet
      boolean slow;

      void run() {
         for (LiquidGpu.Errand e : errands()) {
            this.order++;
            this.film += 15;
            int o = this.order, f = this.film;
            boolean has = this.there;
            Runnable r = switch (e.what) {
               case LiquidGpu.Errand.TABLE -> () -> e.keep.table(table(f, 0, f, has), f, o, e.seq);
               case LiquidGpu.Errand.TAKE -> () -> e.keep.taken(table(f, 0, f, has), new short[][] {film(1F, 50)}, o, e.seq);
               case LiquidGpu.Errand.DROP -> {
                  for (int i = 0; i < e.drops.length; i += 4) {
                     this.there &= e.drops[i] != k0() || e.drops[i + 1] != (L + 64 << 4 | 1);
                  }
                  yield null;
               }
               default -> throw new AssertionError("nothing is to be given back");
            };
            if (r != null && this.slow && e.what == LiquidGpu.Errand.TAKE) {
               this.late.add(r);
            } else if (r != null) {
               r.run();
            }
         }
      }
   }

   private static void keep() {
      LiquidStore s = new LiquidStore(null);
      LiquidKeep k = new LiquidKeep(s, new LiquidKeep.World() {
         @Override
         public int word(int x, int y, int l) {
            return WORD;
         }

         @Override
         public int fit(int x, int y, int l) {
            return 0;
         }

         @Override
         public void bake(int cx, int cy) {
         }

         @Override
         public void came(LiquidPage p) {
         }
      });
      Film f = new Film();
      double now = 100.0, known = 0.0;
      for (; now < 110.0 && known == 0.0; now += 0.05) { // it runs down the wall all the time
         LiquidGpu.stepped = true;
         k.frame(X + 1, Y + 2, L, now, 50.0, 150.0, 120F, 54F, 0F);
         f.run();
         s.settle();
         known = k.seen(X, Y, L, NORTH) ? now : 0.0;
      }
      Check.check(known > 0.0 && known < 102.5, "blood that still runs down a wall is known after " + (known - 100.0) + " s");
      Check.check(!k.seen(X, Y, L, 4 | 1) && !k.seen(X, Y - 1, L, ALL) && !k.seen(X - 1, Y, L, ALL), "on that wall, not on the floor, the other wall or the squares behind");
      // cleaned while a reading of it is on its way
      f.slow = true;
      s.page(X, Y, L, 1).takenAt = 0.0;
      for (int i = 0; i < 200 && f.late.isEmpty(); i++, now += 0.05) { // (a page that has come to rest is read again)
         LiquidGpu.stepped = true;
         k.frame(X + 1, Y + 2, L, now, 50.0, 150.0, 120F, 54F, 0F);
         for (LiquidGpu.Errand e : errands()) {
            if (e.what == LiquidGpu.Errand.TABLE) {
               e.keep.table(table(f.film, 60, f.film - 60, true), f.film, ++f.order, e.seq);
            } else if (e.what == LiquidGpu.Errand.TAKE) {
               f.late.add(() -> e.keep.taken(table(f.film, 60, f.film - 60, true), new short[][] {film(1F, 50)}, f.order, e.seq));
            }
         }
         s.settle();
      }
      Check.check(!f.late.isEmpty(), "it is read again");
      f.slow = false;
      k.wipe(X, Y, L, ALL);
      Check.check(!k.seen(X, Y, L, ALL), "clean at once");
      f.late.forEach(Runnable::run);
      s.settle();
      for (int i = 0; i < 100; i++, now += 0.05) {
         LiquidGpu.stepped = true;
         k.frame(X + 1, Y + 2, L, now, 50.0, 150.0, 120F, 54F, 0F);
         f.run();
         s.settle();
         Check.check(!k.seen(X, Y, L, ALL), "and stays clean");
      }
      Check.check(!f.there, "the GPU's page went");
      s.close();
   }

   /** Multiplayer, or liquidPersist off. */
   private static void look() {
      LiquidLook l = new LiquidLook(false);
      Film f = new Film();
      errands();
      LiquidGpu.stepped = true;
      l.frame(5.0);
      f.run();
      Check.check(!l.seen(X, Y, L, NORTH), "its table says there is a page, not yet what is on it");
      f.run();
      Check.check(l.seen(X, Y, L, NORTH) && !l.seen(X, Y, L, 5) && !l.seen(X + 1, Y, L, ALL), "then that wall");
      l.look();
      LiquidGpu.Errand e = errands().get(0);
      l.wipe(X, Y, L, ALL);
      Check.check(!l.seen(X, Y, L, ALL), "clean at once");
      e.keep.table(table(f.film, 0, f.film, true), f.film, 1, e.seq); // (it was on its way)
      f.run();
      f.run();
      Check.check(!l.seen(X, Y, L, ALL) && !f.there, "a reading from before does not bring it back, and the page went");
      l.look();
      f.there = true;
      f.run();
      f.run();
      Check.check(l.seen(X, Y, L, NORTH), "new blood is there again");
   }
}
