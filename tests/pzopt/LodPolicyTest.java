package pzopt;

import static pzopt.Check.check;

/** pzopt.LodPolicy (mc-lod, 2026-12-05): the view's chunk range, the area counts, and the pass's A/B names. */
public class LodPolicyTest {
   public static void main(String[] args) {
      // the (u, v) range holds exactly the chunks whose ground-diamond box meets the view (brute force over a window)
      float[][] views = {
         {0.0F, 0.0F, 5120.0F, 2160.0F},
         {-3000.5F, 77777.25F, 12800.0F, 5400.0F}, // max zoom at 5120x2160
         {511.9F, 255.9F, 1.0F, 1.0F},
         {512.0F, 256.0F, 1280.0F, 540.0F}, // zoom 0.25
         {1.5e6F, 7.0e5F, 6400.0F, 2700.0F},
      };
      int[] r = new int[4];
      for (float[] v : views) {
         LodPolicy.viewRange(v[0], v[1], v[2], v[3], r);
         int cx = Math.round(v[0] / 512.0F), cy = Math.round(v[1] / 256.0F); // u, v near the view's corner
         int inRange = 0, brute = 0;
         for (int vv = cy - 60; vv <= cy + 60; vv++) {
            for (int u = cx - 60; u <= cx + 60; u++) {
               if ((u + vv & 1) != 0) {
                  continue;
               }
               int wx = (u + vv) >> 1, wy = (vv - u) >> 1;
               check(wx - wy == u && wx + wy == vv, "u, v back to chunk coordinates");
               boolean in = LodPolicy.inView(wx, wy, v[0], v[1], v[2], v[3]);
               boolean ranged = u >= r[0] && u <= r[1] && vv >= r[2] && vv <= r[3];
               check(in == ranged, "view " + v[0] + "," + v[1] + " chunk " + wx + "," + wy + ": inView " + in + " range " + ranged);
               if (in) {
                  brute++;
               }
               if (ranged) {
                  inRange++;
               }
               check(!LodPolicy.centreInView(wx, wy, v[0], v[1], v[2], v[3]) || in, "a centre in view is a chunk in view");
            }
         }
         check(brute == inRange && brute > 0, "counts agree: " + brute);
      }
      // the centres in view cover the view once: their area share is ~1 for a big view
      int centres = 0;
      float ox = 12345.0F, oy = 54321.0F, w = 12800.0F, h = 5400.0F;
      LodPolicy.viewRange(ox, oy, w, h, r);
      for (int vv = r[2]; vv <= r[3]; vv++) {
         for (int u = r[0]; u <= r[1]; u++) {
            if ((u + vv & 1) == 0 && LodPolicy.centreInView((u + vv) >> 1, (vv - u) >> 1, ox, oy, w, h)) {
               centres++;
            }
         }
      }
      float share = LodPolicy.share(centres, w, h);
      check(share > 0.9F && share < 1.1F, "the diamonds whose centre is in view tile it: share " + share + " (" + centres + " chunks)");
      check(LodPolicy.share(5, 0.0F, 10.0F) == 0.0F, "no view, no share");

      check(LodPolicy.texelsPerPixel(1.0F, 0) == 1.0F, "one texel a pixel at zoom 1");
      check(Math.abs(LodPolicy.texelsPerPixel(2.5F, 0) - 6.25F) < 1e-4F, "6.25 texels a pixel at the widest zoom");
      check(Math.abs(LodPolicy.texelsPerPixel(2.5F, 1) - 1.5625F) < 1e-4F, "1.56 with half-size textures");
      check(LodPolicy.texelsPerPixel(2.5F, 2) < 1.0F, "a quarter-size texture is under a texel a pixel at 2.5");

      check(LodPolicy.clipArea(0, 0, 10, 10, 5, 5, 10, 10) == 25.0F, "overlap");
      check(LodPolicy.clipArea(0, 0, 10, 10, 10, 0, 5, 5) == 0.0F, "touching is no overlap");
      check(LodPolicy.clipArea(-5, -5, 20, 20, 0, 0, 8, 4) == 32.0F, "the clip rectangle inside");

      check(LodAb.bit("lodNoop") == 1L << 47 && LodAb.bit("lodImpostors") == 1L << 47 && LodAb.bit("lodBeyond") == 1L << 47 && LodAb.bit("lodMerge") == 1L << 47,
         "the pass's names take GtAb bit 47");
      check(LodAb.bit("bakePrepParallel") == 0L && LodAb.bit("") == 0L, "other names map to nothing");
      check(LodAb.on(LodAb.IMPOSTORS) && LodAb.on(LodAb.BEYOND) && LodAb.on(LodAb.MERGE) && !LodAb.listed(LodAb.IMPOSTORS), "no alternation: every key reads its Config value");
      check(!LodCensus.ON && !FarLod.ON, "the census and farLod are off by default");
      System.out.println("LodPolicyTest ok");
   }
}
