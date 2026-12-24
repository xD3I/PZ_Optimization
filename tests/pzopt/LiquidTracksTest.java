package pzopt;

/** liquidTracks: what the game's side says of steps and wheels: where they are, whose, in which order. */
public class LiquidTracksTest {
   private static float f(int i, int w) {
      return Float.intBitsToFloat(LiquidTracks.open.a[i * LiquidTracksGlsl.MARK + w]);
   }

   private static int n(int i, int w) {
      return LiquidTracks.open.a[i * LiquidTracksGlsl.MARK + w];
   }

   private static boolean near(double a, double b) {
      return Math.abs(a - b) < 1e-3;
   }

   public static void main(String[] args) {
      Check.check(!LiquidTracks.wanted, "nobody is asked before there is blood");
      LiquidTracks.frame(true, 100F, 200F, 0);
      Check.check(LiquidTracks.wanted, "asked");
      int a = LiquidTracks.walk(0, false, 100.1F, 200.5F, 100.52F, 200.5F, 0F, 1F, 0F, 1F, 1F, 1);
      Check.check(a != 0 && LiquidTracks.open.n == 1, "a step");
      Check.check(n(0, 4) == 100 && n(0, 5) == 200 && near(f(0, 0), 0.52) && near(f(0, 1), 0.59), "on the ground track's own place: 0.09 to the side");
      Check.check((n(0, 10) & LiquidTracks.HEAD) != 0 && (n(0, 10) & LiquidTracks.LEFT) != 0 && near(f(0, 14), 1.0), "the first of its foot, a left one, one footfall");
      Check.check(LiquidTracks.walk(a, false, 100.52F, 200.5F, 100.94F, 200.5F, 0F, 1F, 0F, -1F, 1F, 1) == a, "the same carrier");
      Check.check((n(1, 10) & LiquidTracks.HEAD) != 0 && (n(1, 10) & LiquidTracks.LEFT) == 0 && n(0, 13) == -1 && n(1, 7) != n(0, 7), "the other foot carries its own");
      LiquidTracks.walk(a, false, 100.94F, 200.5F, 101.36F, 200.5F, 0F, 1F, 0F, 1F, 1F, 1);
      Check.check((n(2, 10) & LiquidTracks.HEAD) == 0 && n(0, 13) == 2 && n(2, 7) == n(0, 7), "a foot's next step hangs on its last");
      int m = LiquidTracks.open.n;
      LiquidTracks.walk(a, false, 101.36F, 200.5F, 103.04F, 200.5F, 0F, 1F, 0F, 1F, 1F, 4); // groundTracksFeetPct=25
      Check.check(LiquidTracks.open.n == m + 4 && near(f(m + 3, 0), 0.04) && near(f(m, 0), 0.78) && (n(m + 3, 10) & LiquidTracks.LEFT) != 0 && (n(m, 10) & LiquidTracks.LEFT) == 0, "all footfalls between two footprints");
      m = LiquidTracks.open.n;
      int v = LiquidTracks.roll(0, 1, 100F, 201.5F, 101F, 201.5F, 0F, 0.1F, 0F);
      Check.check(v != a && LiquidTracks.open.n == m + 3 && near(f(m, 8) * 6, 1.0) && near(n(m, 4) + f(m, 0) - f(m, 8), 100.0) && near(n(m + 2, 4) + f(m + 2, 0) + f(m + 2, 8), 101.0), "a wheel's way without a gap");
      m = LiquidTracks.open.n;
      LiquidTracks.walk(a, false, 150F, 200F, 150.4F, 200F, 0F, 1F, 0F, 1F, 1F, 1);
      LiquidTracks.walk(a, false, 100F, 200F, 100.4F, 200F, 0.5F, 1F, 0F, 1F, 1F, 1);
      Check.check(LiquidTracks.open.n == m, "not far away, not on stairs");
      Check.check(LiquidTracks.walk(a, false, 100F, 200F, 100.4F, 200F, 1F, 1F, 0F, 1F, 1F, 1) == a && n(m, 6) == 1, "a floor above");
      int other = LiquidTracks.walk(0, false, 100F, 200F, 100.4F, 200F, 0F, 1F, 0F, 1F, 1F, 1);
      Check.check(other != a && n(m + 1, 7) != n(0, 7), "somebody new starts clean");
      for (int i = 0; i < LiquidTracks.MOST + 5; i++) {
         LiquidTracks.walk(a, false, 100F, 200F, 100.4F, 200F, 0F, 1F, 0F, 1F, 1F, 1);
      }
      Check.check(LiquidTracks.open.n == LiquidTracks.MOST && LiquidTracks.lost > 0, "a full batch leaves the rest out");
      LiquidTracks.frame(true, 100F, 200F, 0);
      LiquidTracks.walk(a, false, 100F, 200F, 100.4F, 200F, 0F, 1F, 0F, 1F, 1F, 1);
      Check.check(LiquidTracks.open.n == 1 && (n(0, 10) & LiquidTracks.HEAD) != 0, "the next batch");
      LiquidTracks.frame(false, 100F, 200F, 0);
      Check.check(!LiquidTracks.wanted && LiquidTracks.open.n == 0, "off");
      System.out.println("LiquidTracksTest ok");
   }
}
