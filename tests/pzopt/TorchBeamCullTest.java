package pzopt;

import java.util.Random;

/**
 * pplShadowBeamCull (pzopt.TorchShadowMap, 2026-12-17): what the beam test skips may never shade a lit spot. A caster
 * shades P only when it stands on the line from the torch to P, so nothing inside the beam (pplTorch: cos &gt; the torch's
 * dot + 0.025), and nothing within the 0.67 squares of the spill round the holder's feet, may be skipped; the sector must
 * hold still while the player turns inside a step (pplShadowMapCache).
 */
public class TorchBeamCullTest {
   static float beside(TorchShadowMap.Casters c, float x, float y) { // the compute cells' test (TorchShadowMap.cellComp)
      return Math.abs(x * c.coneY - y * c.coneX) * c.coneCos - (x * c.coneX + y * c.coneY) * c.coneSin;
   }

   static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }

   public static void main(String[] args) {
      Random r = new Random(7);
      TorchShadowMap.Casters c = new TorchShadowMap.Casters();
      float[] dots = {0.5F, 0.53F, 0.66F, 0.75F, 0.9F, 0.0F, -0.4F};
      int skipped = 0, chunks = 0, cells = 0, cellsSkipped = 0;
      for (int n = 0; n < 400000; n++) {
         float dot = dots[n % dots.length];
         double a = r.nextDouble() * 2.0 * Math.PI;
         float dx = (float)Math.cos(a), dy = (float)Math.sin(a);
         TorchShadowMap.beam(c, dx, dy, dot);
         check(c.coneSin > 0.0F, "a cone has a sector");
         double q = r.nextDouble() * 2.0 * Math.PI, d = r.nextDouble() * 26.0;
         float x = (float)(Math.cos(q) * d), y = (float)(Math.sin(q) * d);
         boolean lit = d < 0.67 || (x * dx + y * dy) / d > dot + 0.02;
         cells++;
         if (beside(c, x, y) > 0.75F) {
            cellsSkipped++;
            check(!lit, "a cell in the beam was skipped: dot " + dot + " at " + x + "," + y + " beam " + dx + "," + dy);
         }
         TorchShadowMap.extent(c, 26.0F);
         check(beside(c, x, y) > 0.75F || x - y >= c.aLo - 1e-3F && x - y <= c.aHi + 1e-3F && x + y >= c.sLo - 1e-3F && x + y <= c.sHi + 1e-3F,
            "a casting cell outside the scanned box: dot " + dot + " at " + x + "," + y + " beam " + dx + "," + dy);
         // the chunk holding the point (2 squares of overhang)
         float x0 = x - r.nextFloat() * 8.0F, y0 = y - r.nextFloat() * 8.0F;
         chunks++;
         if (TorchShadowMap.besideBeam(c, x0, y0)) {
            skipped++;
            float ox = x + (r.nextFloat() - 0.5F) * 2.8F, oy = y + (r.nextFloat() - 0.5F) * 2.8F; // something overhanging the chunk
            double od = Math.sqrt(ox * ox + oy * oy);
            check(!lit && !(od < 0.67 || (ox * dx + oy * dy) / od > dot + 0.02), "a chunk with something in the beam was skipped");
         }
      }
      check(skipped > chunks / 10 && cellsSkipped > cells / 3, "the test skips a share of both: " + skipped + " " + cellsSkipped);
      TorchShadowMap.beam(c, 1.0F, 0.0F, -2.0F);
      check(c.coneSin == 0.0F && beside(c, 5.0F, 5.0F) <= 0.75F && !TorchShadowMap.besideBeam(c, 20.0F, 20.0F), "a lantern takes every direction");
      TorchShadowMap.beam(c, 1.0F, 0.05F, 0.5F);
      float k = c.coneX, l = c.coneY;
      TorchShadowMap.beam(c, 1.0F, -0.1F, 0.5F);
      check(k == c.coneX && l == c.coneY, "turning a little keeps the sector");
      System.out.println("TorchBeamCullTest ok (" + skipped + " of " + chunks + " chunks, " + cellsSkipped + " of " + cells + " cells beside the beam)");
   }
}
