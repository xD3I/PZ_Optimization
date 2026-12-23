package pzopt;

/** liquidBloodPct: a wound lets out the share of blood that was asked for, also below the least number of jets. */
public class LiquidAmountTest {
   private static double blood(float part, float much) {
      LiquidSource s = new LiquidSource();
      LiquidGpu.Params q = new LiquidGpu.Params();
      q.dt = 1F / 120F;
      for (int i = 0; i < 1500; i++) {
         s.wound(true, 0.010F, 0F, 0F, 1.2F, 0.6F, 0.8F, 1F, part, much);
         while (s.active() > 0) {
            s.emit(q);
         }
      }
      return s.emittedTotal / 1500.0;
   }

   public static void main(String[] args) {
      for (float part : new float[] {1F, 0.35F}) { // the first piece of a blow, a following one
         double full = blood(part, 1F), last = 0.0;
         StringBuilder line = new StringBuilder();
         for (int pct : new int[] {25, 50, 75, 100, 150, 200}) {
            double b = blood(part, pct / 200F), share = b / full;
            line.append(String.format(java.util.Locale.ROOT, " %d %%: %.0f (%.3f)", pct, b, share));
            Check.check(Math.abs(share - pct / 200.0) < 0.12 * pct / 200.0 + 0.01, "part " + part + ":" + line);
            Check.check(b > last, "more at every step:" + line);
            last = b;
         }
         Check.check(blood(part, 2F) > 1.2 * full, "400 % is more than 200 %");
         System.out.println("LiquidAmountTest part " + part + ":" + line);
      }
   }
}
