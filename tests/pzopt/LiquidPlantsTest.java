package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/** The 3D plants in the liquid: the words of what grows, a crown over its neighbours' squares, every model's shape, a jet's push, how long leaves drip. */
public class LiquidPlantsTest {
   public static void main(String[] args) throws Exception {
      word();
      reach();
      shapes();
      push();
      drips();
      System.out.println("LiquidPlantsTest ok");
   }

   private static void word() {
      int w = LiquidPlants.word(3.4F, 1.25F, 0.4F, 0.12F, 0.7F, LiquidPlants.CONE);
      Check.check((w & 127) == 34 && (w >> 7 & 63) == 25 && (w >> 13 & 31) == 12 && (w >> 18 & 31) == 12 && (w >> 23 & 7) == 2 && (w >> 26 & 3) == 1 && w < 0 && (w & LiquidPlants.REF) == 0, "word " + Integer.toHexString(w));
      w = LiquidPlants.word(40F, 9F, 2F, 1F, 99F, LiquidPlants.VINE);
      Check.check((w & 127) == 127 && (w >> 7 & 63) == 63 && (w >> 13 & 31) == 31 && (w >> 18 & 31) == 31 && (w >> 23 & 7) == 7 && w < 0 && (w & 7 << 28 & ~LiquidPlants.HERE) == 0, "word at its limits " + Integer.toHexString(w));
   }

   private static int at(int x, int y) {
      return LiquidPlantsGlsl.WORDS_AT + (x & 63 | (y & 63) << 6);
   }

   private static void reach() {
      int[] world = new int[LiquidGpu.WORLD];
      int tree = LiquidPlants.word(6F, 2F, 0.3F, 0.15F, 0.7F, 0), bush = LiquidPlants.word(1F, 0.4F, 0F, 0F, 2F, 0);
      world[at(10001, 9000)] = bush;
      world[at(10000, 9000)] = tree;
      Check.check(LiquidPlants.reach(10000, 9000, tree, world), "a crown reaches out");
      Check.check(!LiquidPlants.reach(10000, 9000, tree, world), "a second time nothing changes");
      Check.check(world[at(10001, 9000)] == bush, "what grows under it stays");
      int r = world[at(9998, 9001)];
      Check.check((r & (LiquidPlants.HERE | LiquidPlants.REF)) == LiquidPlants.REF && 9998 + (r & 15) - 8 == 10000 && 9001 + (r >> 4 & 15) - 8 == 9000, "the way back to it " + Integer.toHexString(r));
      Check.check(world[at(10004, 9000)] == 0 && world[at(10003, 9003)] == 0, "not farther than it is wide");
      world[at(9996, 9001)] = tree;
      LiquidPlants.reach(9996, 9001, tree, world);
      r = world[at(9997, 9001)];
      Check.check(9997 + (r & 15) - 8 == 9996, "the nearer tree's crown");
      r = world[at(9999, 9000)];
      Check.check(9999 + (r & 15) - 8 == 10000, "the nearer tree keeps its squares");
   }

   private static void shapes() throws Exception {
      for (RealTrees.Kind k : new RealTrees.Kind[] {RealTrees.TREES, RealTrees.BUSH, RealTrees.CROPS, RealTrees.PLANTS, RealTrees.GARDEN, RealTrees.FARM}) {
         Path d = Path.of("src/media/ui/pzopt/trees");
         RealTrees.Pack p = RealTrees.read(k, Files.readAllBytes(d.resolve(k.models)), k.art == null ? null : Files.readAllBytes(d.resolve(k.art)));
         float a = 1F, b = 0F, w0 = 9F, w1 = 0F, t0 = 9F, t1 = 0F;
         int cones = 0;
         for (RealTrees.Model m : p.models) {
            Check.check(m.wide > 0F && m.wide <= m.reach * 1.5F + 0.06F && m.from >= 0F && m.from < 0.8F, k.name + " " + m.species + "/" + m.stage + ": wide " + m.wide + " of " + m.reach + ", from " + m.from);
            Check.check(k == RealTrees.TREES ? m.trunk > 0.005F && m.trunk < 0.6F : m.trunk == 0F, k.name + " " + m.species + "/" + m.stage + ": trunk " + m.trunk);
            a = Math.min(a, m.from);
            b = Math.max(b, m.from);
            w0 = Math.min(w0, m.wide);
            w1 = Math.max(w1, m.wide);
            t0 = Math.min(t0, m.trunk);
            t1 = Math.max(t1, m.trunk);
            cones += m.cone < 0.5F ? 1 : 0;
            if (Boolean.getBoolean("shapes") && k == RealTrees.TREES) {
               System.out.printf("%d/%d high %.1f wide %.2f from %.2f trunk %.3f cone %.2f%n", m.species, m.stage, m.height, m.wide, m.from, m.trunk, m.cone);
            }
            for (int s = 0; s < 6; s++) {
               Check.check(RealTrees.word(m, s) < 0, "its word");
            }
         }
         System.out.printf(java.util.Locale.ROOT, "%s: wide %.2f..%.2f m, crowns from %.2f..%.2f, trunks %.3f..%.3f m, %d cones%n", k.name, w0, w1, a, b, t0, t1, cones);
         RealTrees.free(p);
      }
   }

   private static void push() {
      Check.check(LiquidPlants.hit(0F, 0F) == 1F && LiquidPlants.hit(-1F, 0F) == 0F && LiquidPlants.hit(3.5F, 0F) == 0F && LiquidPlants.hit(1F, 2F) == 0F, "a jet's reach");
      Check.check(LiquidPlants.hit(1F, 0.2F) > LiquidPlants.hit(2F, 0.2F) && LiquidPlants.hit(1F, 0.2F) > LiquidPlants.hit(1F, 0.5F), "less far off and aside");
   }

   private static void drips() {
      float d = 0F;
      for (int i = 0; i < 600; i++) {
         d = LiquidPlants.drip(d, 0.5F, 1F / 60F);
      }
      Check.check(d > 0.5F && d <= 0.8F, "after ten seconds of rain the leaves run: " + d);
      int n = 0;
      while (d > 0.01F && n < 100000) {
         d = LiquidPlants.drip(d, 0F, 1F / 60F);
         n++;
      }
      Check.check(n > 30 * 60 && n < 180 * 60, "they go on for a while after it: " + n / 60 + " s");
   }
}
