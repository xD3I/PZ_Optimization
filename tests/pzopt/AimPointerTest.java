package pzopt;

/** The cursor while aiming under simRateHz (pzopt.AimPointer) and its rig's pointer path (pzopt.AimRig). */
public class AimPointerTest {
   static int failures;

   static void check(String what, boolean ok) {
      if (!ok) {
         failures++;
         System.out.println("FAIL " + what);
      }
   }

   public static void main(String[] a) {
      check("nothing blended: the last poll", AimPointer.blend(100, 200, 200, -1F) == 200);
      check("the step's own frame starts at the poll before", AimPointer.blend(100, 200, 200, 0F) == 100);
      check("half way", AimPointer.blend(100, 200, 200, 0.5F) == 150);
      check("at the last poll", AimPointer.blend(100, 200, 200, 1F) == 200);
      check("never past it", AimPointer.blend(100, 200, 200, 1.4F) == 200);
      check("moved since the poll: where it is", AimPointer.blend(100, 200, 260, 0.5F) == 260);
      long s = 1_000_000_000L;
      check("sweep start", AimRig.at(5 * s, 5 * s, 1000F, 100, 1100) == 100.0);
      check("sweep right", AimRig.at(5 * s + s / 2, 5 * s, 1000F, 100, 1100) == 600.0);
      check("sweep back", AimRig.at(5 * s + s * 3 / 2, 5 * s, 1000F, 100, 1100) == 600.0);
      check("sweep again", AimRig.at(7 * s + s / 4, 5 * s, 1000F, 100, 1100) == 350.0);
      zombie.core.textures.TextureDraw t = new zombie.core.textures.TextureDraw();
      t.x0 = t.x3 = 100F;
      t.x1 = t.x2 = 140F;
      t.y0 = t.y1 = 50F;
      t.y2 = t.y3 = 70F;
      t.tex1U0 = t.tex1U3 = 0.1F; // 1000 px wide, 500 px high, y up
      t.tex1U1 = t.tex1U2 = 0.14F;
      t.tex1V0 = t.tex1V1 = 0.9F;
      t.tex1V2 = t.tex1V3 = 0.86F;
      AimPointer.move(t, 10F, 5F, false);
      check("sprite moved", t.x0 == 110F && t.x2 == 150F && t.y0 == 55F && t.y3 == 75F && t.tex1U0 == 0.1F && t.tex1V0 == 0.9F);
      AimPointer.move(t, 10F, 5F, true);
      check("the world behind it moves along", Math.abs(t.tex1U0 - 0.11F) < 1e-6 && Math.abs(t.tex1U2 - 0.15F) < 1e-6 && Math.abs(t.tex1V0 - 0.89F) < 1e-6 && Math.abs(t.tex1V3 - 0.85F) < 1e-6);
      System.out.println(failures == 0 ? "AimPointerTest OK" : failures + " failures");
      if (failures > 0) {
         System.exit(1);
      }
   }
}
