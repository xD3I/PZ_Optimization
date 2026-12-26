package pzopt;

import java.util.Random;

/**
 * lightEngine=java works out again only what changed. A small world whose walls, floors, lamps and player keep changing must end up lit exactly as
 * the same world handed over at once. (That the values are the lighting library's is checked by harness/lighting/replay.sh and lightEngine=check.)
 */
public class JavaLightTest {
   static final int W = 7, WX = 100, WY = 200, Z = 32, LEVELS = 3;

   static void begin(int p) { JavaLight.stateBeginUpdate(p, WX, WY, W, W); }

   static void end(float x, float y, float z, boolean lampsChanged) {
      JavaLight.playerSet(x, y, z, 0.6f, 0.8f, false, false, false, false, 2f, 20f, -0.2f);
      JavaLight.stateEndFrame(0.5f, 0.5f, 0.5f, 0.3f, 0.2f, 20f, 20f, false, lampsChanged ? 100f : 0f, 0x404040);
      JavaLight.stateEndUpdate();
      JavaLight.DoLightingUpdateNew(0L, false);
   }

   static void push(int cx, int cy, int[][][] open) {
      JavaLight.chunkBeginUpdate(WX + cx, WY + cy, Z, Z + LEVELS - 1);
      for (int z = 0; z < LEVELS; z++) {
         JavaLight.chunkLevelBeginUpdate(Z + z);
         for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
               int o = open[z][cy * 8 + y][cx * 8 + x];
               if (o < 0) { JavaLight.squareSetNull(x, y, Z + z); continue; }
               JavaLight.squareBeginUpdate(x, y, Z + z);
               JavaLight.squareSet(o & 255, (o & 256) != 0, (o & 512) != 0, false, 0, -1L, -1L, 0, (o & 1024) != 0);
               JavaLight.squareEndUpdate();
            }
         }
         JavaLight.chunkLevelEndUpdate();
      }
      JavaLight.chunkEndUpdate();
   }

   static int square(Random r) { return r.nextInt(12) == 0 ? -1 : r.nextInt(3) == 0 ? r.nextInt(2048) : 255 | r.nextInt(4) << 9; }

   public static void main(String[] args) {
      int squares = 0, lit = 0, inSight = 0;
      for (int seed = 1; seed <= 6; seed++) {
         JavaLight.destroy();
         Random r = new Random(seed);
         int[][][] open = new int[LEVELS][W * 8][W * 8];
         for (int[][] a : open) for (int[] b : a) for (int k = 0; k < b.length; k++) b[k] = square(r);
         open[0][28][28] = 255;
         begin(0);
         for (int c = 0; c < W * W; c++) push(c % W, c / W, open);
         float x = WX * 8 + 28.5f, y = WY * 8 + 28.5f, z = Z;
         end(x, y, z, false);
         for (int step = 0; step < 40; step++) {
            begin(0);
            boolean lamps = r.nextInt(4) == 0;
            if (lamps) JavaLight.addLight(step + 1, WX * 8 + 8 + r.nextInt(40), WY * 8 + 8 + r.nextInt(40), Z + r.nextInt(LEVELS), 4 + r.nextInt(8), r.nextFloat(), r.nextFloat(), r.nextFloat(), -1, true);
            for (int n = r.nextInt(3); n > 0; n--) {
               int cx = r.nextInt(W), cy = r.nextInt(W);
               for (int k = 0; k < 10; k++) open[r.nextInt(LEVELS)][cy * 8 + r.nextInt(8)][cx * 8 + r.nextInt(8)] = square(r);
               open[0][28][28] = 255;
               push(cx, cy, open);
            }
            end(x, y, z, lamps);
         }
         begin(1);
         for (int c = 0; c < W * W; c++) push(c % W, c / W, open);
         end(x, y, z, true);
         for (int p = 0; p < 2; p++) for (int k = 0; k < 80; k++) { begin(p); end(x, y, z, false); } // until the fades have ended
         int[] a = new int[49], b = new int[49];
         for (int l = 0; l < LEVELS; l++) for (int sy = 0; sy < W * 8; sy++) for (int sx = 0; sx < W * 8; sx++) {
            boolean ga = JavaLight.getSquareLighting(0, WX * 8 + sx, WY * 8 + sy, Z + l, a), gb = JavaLight.getSquareLighting(1, WX * 8 + sx, WY * 8 + sy, Z + l, b);
            if (ga != gb) throw new AssertionError("seed " + seed + ": square " + sx + "," + sy + "," + l + " lit for one only");
            if (!ga || !JavaLight.exists(0, WX * 8 + sx, WY * 8 + sy, Z + l)) continue;
            squares++;
            if (a[13] > 0) lit++;
            if ((a[0] & 2) != 0) inSight++;
            // seen (bit 0) is remembered, so it depends on what was open before; everything else must not
            for (int k = 0; k < 14 + 6 * a[13]; k++) if (k == 0 ? (a[0] & 6) != (b[0] & 6) : a[k] != b[k])
               throw new AssertionError("seed " + seed + ": square " + sx + "," + sy + "," + l + " value " + k + ": " + Integer.toHexString(a[k]) + " after changes, " + Integer.toHexString(b[k]) + " at once");
         }
      }
      if (lit < 1000) throw new AssertionError("only " + lit + " squares with lamps");
      if (inSight < 300) throw new AssertionError("only " + inSight + " squares in sight");
      int swapped = lampSwap();
      JavaLight.destroy();
      System.out.println("JavaLightTest: " + squares + " squares, " + lit + " with lamps, " + inSight + " in sight, same light step by step and at once; " + swapped + " squares flagged for another lamp with the same light");
   }

   /** One lamp put in the place of another just like it: no colour changes, but the game must read the squares again, characters are lit from the list. */
   static int lampSwap() {
      JavaLight.destroy();
      int[][][] open = new int[LEVELS][W * 8][W * 8];
      for (int[][] a : open) for (int[] b : a) java.util.Arrays.fill(b, 255);
      begin(0);
      for (int c = 0; c < W * W; c++) push(c % W, c / W, open);
      int lx = WX * 8 + 30, ly = WY * 8 + 30;
      JavaLight.addLight(7, lx, ly, Z, 6, 1f, 0.5f, 0.25f, -1, true);
      float x = WX * 8 + 28.5f, y = WY * 8 + 28.5f;
      end(x, y, Z, true);
      for (int k = 0; k < 80; k++) { begin(0); end(x, y, Z, false); }
      int[] was = new int[49], is = new int[49];
      for (int sy = 0; sy < W * 8; sy++) for (int sx = 0; sx < W * 8; sx++) JavaLight.getSquareLighting(0, WX * 8 + sx, WY * 8 + sy, Z, was); // clears the flags
      JavaLight.getSquareLighting(0, lx + 1, ly, Z, was);
      if (was[13] != 1 || was[14] != 7) throw new AssertionError("lamp 7 should light its neighbour, list of " + was[13]);
      if (JavaLight.getSquareDirty(0, lx + 1, ly, Z)) throw new AssertionError("still flagged after the read");
      begin(0);
      JavaLight.removeLight(7);
      JavaLight.addLight(8, lx, ly, Z, 6, 1f, 0.5f, 0.25f, -1, true);
      end(x, y, Z, true);
      begin(0);
      end(x, y, Z, false); // the results of an update can be read after the next one begins
      int n = 0;
      for (int sy = -8; sy <= 8; sy++) for (int sx = -8; sx <= 8; sx++) {
         boolean flagged = JavaLight.getSquareDirty(0, lx + sx, ly + sy, Z);
         JavaLight.getSquareLighting(0, lx + sx, ly + sy, Z, is);
         if (is[13] == 0) continue;
         if (is[14] != 8) throw new AssertionError("lamp " + is[14] + " at " + sx + "," + sy + ", not the new one");
         if (!flagged) throw new AssertionError("square " + sx + "," + sy + " has another lamp but no changed flag");
         n++;
      }
      JavaLight.getSquareLighting(0, lx + 1, ly, Z, is);
      for (int k = 0; k < 13; k++) if (is[k] != was[k]) throw new AssertionError("value " + k + " changed, the test needs two lamps that light alike");
      if (n < 50) throw new AssertionError("only " + n + " squares with the lamp");
      return n;
   }
}
