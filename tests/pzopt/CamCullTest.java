package pzopt;

import static pzopt.Check.check;

import zombie.iso.IsoUtils;

/**
 * zombieCameraCull (2026-12-11, pzopt.CamCull): off by default with its dev check; the depth key arithmetic matches the
 * chunk textures' depth (IsoDepthHelper.calculateDepth) and the model's (one level = 2 key units, the model bias); the
 * cover test hides a body only when every cell its box touches is covered by a nearer texel, never by a farther one, an
 * empty cell, a missing cell, or a cover that sits between the body's feet and its head; the A/B name shares GtAb bit 47.
 */
public class CamCullTest {
   private static final float BIG = 1.0E9F;

   public static void main(String[] args) {
      check(!Config.ZOMBIE_CAMERA_CULL && !CamCull.ON && !CamCull.CHECK && !Config.DEV_ZOMBIE_CAMERA_CULL_CHECK, "zombieCameraCull and its check are off by default");
      check(Config.ZOMBIE_CAMERA_CULL_BUDGET == 4 && Config.ZOMBIE_CAMERA_CULL_MARGIN_PX == 12, "budget 4 textures a frame, margin 12 px");
      check(CamCull.walk(false, false) == null, "no snapshot without the key");
      check(CamCull.describe().equals("zombieCameraCull=false"), "the summary line says off");
      check(EntCullAb.bit("zombieCameraCull") == 1L << 47 && EntCullAb.on(EntCullAb.CAM_CULL), "the A/B name shares GtAb bit 47, on without alternation");

      // texel depth -> key: IsoDepthHelper.calculateDepth(x, y, z) of a square of chunk (wx, wy) in a texture from minLevel
      int wx = 1250, wy = 840, min = 2;
      for (int xm = 0; xm < 8; xm += 3) {
         for (int ym = 0; ym < 8; ym += 5) {
            for (int z = min; z <= min + 1; z++) {
               float d = ((8 - xm) + (8 - ym)) / 16.0F * 0.023093667F + (2 - (z - min)) * 0.0028867084F;
               float key = CamCull.cellKey(CamCull.keyBase(wx, wy, min), d);
               float want = wx * 8 + xm + wy * 8 + ym + 2 * z;
               check(Math.abs(key - want) < 0.01F, "texel key " + key + " = x + y + 2z " + want);
            }
         }
      }
      check(CamCull.cellKey(100.0F, 1.0F) == CamCull.NO_COVER, "a cleared texel is no cover");
      check(Math.abs(CamCull.MODEL_BIAS_KEY - 0.0693F) < 0.001F, "the model bias is 0.069 key units");
      check(IsoUtils.YToScreen(1.0F, 0.0F, 0.0F, 0) == 32.0F && IsoUtils.XToScreen(1.0F, 0.0F, 0.0F, 0) == 64.0F && IsoUtils.YToScreen(0.0F, 0.0F, 1.0F, 0) == -192.0F,
         "the screen lattice: 64 px per x - y, 32 per x + y, 192 per level");

      // a zombie at (100.5, 200.5, 0); its screen box
      float zx = 100.5F, zy = 200.5F, zz = 0.0F;
      float sx = IsoUtils.XToScreen(zx, zy, zz, 0), sy = IsoUtils.YToScreen(zx, zy, zz, 0);
      int c0 = (int)Math.floor((sx - 400) / CamCull.CELL), r0 = (int)Math.floor((sy - 600) / CamCull.CELL);
      int cols = 26, rows = 40; // 832 x 1280 px round it
      float zKey = zx + zy + 2 * zz;
      CamCull.Grid[] used = new CamCull.Grid[CamCull.MAX_OCC];

      CamCull.Grid near = grid(c0, r0, cols, rows, zKey + 10.0F);
      check(cover(zx, zy, zz, near) == 1 && used(near), "a roof 10 key units nearer everywhere hides it");
      check(cover(zx, zy, zz, grid(c0, r0, cols, rows, zKey + 5.0F)) == 1, "5 units nearer hides it too");
      check(cover(zx, zy, zz, grid(c0, r0, cols, rows, zKey + 1.0F)) == 0, "a cover 1 unit nearer does not (the body reaches S + 2H = 3.6 nearer)");
      check(cover(zx, zy, zz, grid(c0, r0, cols, rows, zKey - 3.0F)) == 0, "a farther surface never hides it");
      CamCull.Grid holed = grid(c0, r0, cols, rows, zKey + 10.0F);
      int hr = (int)Math.floor(sy / CamCull.CELL) - r0, hc = (int)Math.floor(sx / CamCull.CELL) - c0;
      holed.key[hr * cols + hc] = CamCull.NO_COVER;
      check(cover(zx, zy, zz, holed) == 0, "one empty cell under its feet shows it");
      CamCull.Grid head = grid(c0, r0, cols, rows, zKey + 10.0F);
      int headRow = (int)Math.floor((sy - 150) / CamCull.CELL) - r0;
      head.key[headRow * cols + hc] = CamCull.NO_COVER;
      check(cover(zx, zy, zz, head) == 0, "one empty cell at its head shows it");
      CamCull.Grid far = grid(c0, r0, cols, rows, zKey + 10.0F);
      int farRow = (int)Math.floor((sy - 600 + 32 * 3) / CamCull.CELL) - r0; // well above the box: never read
      far.key[farRow * cols + hc] = CamCull.NO_COVER;
      check(cover(zx, zy, zz, far) == 1, "a hole outside its box changes nothing");
      CamCull.Grid small = grid((int)Math.floor(sx / CamCull.CELL), (int)Math.floor(sy / CamCull.CELL), 2, 2, zKey + 10.0F);
      check(cover(zx, zy, zz, small) == 0, "a grid that misses part of the box does not hide it");

      // the per-row bound: rows below the feet only see the near half of the body (1.333 S - r / 96)
      float S = CamCull.UPRIGHT_R * 1.4142135F;
      CamCull.Grid rowed = grid(c0, r0, cols, rows, BIG);
      for (int r = 0; r < rows; r++) {
         float rowTop = (r0 + r) * CamCull.CELL - Config.ZOMBIE_CAMERA_CULL_MARGIN_PX - sy;
         float h = Math.min(CamCull.UPRIGHT_H, (32.0F * S - rowTop) / 192.0F);
         for (int c = 0; c < cols; c++) {
            rowed.key[r * cols + c] = zKey + S + 2 * h + CamCull.MODEL_BIAS_KEY + CamCull.KEY_MARGIN + 0.01F;
         }
      }
      check(cover(zx, zy, zz, rowed) == 1, "a cover just past the per-row bound hides it");
      int footRow = (int)Math.floor(sy / CamCull.CELL) - r0;
      rowed.key[footRow * cols + hc] -= 0.05F;
      check(cover(zx, zy, zz, rowed) == 0, "a cover just short of the bound at the feet shows it");

      // the same body one level up needs a cover two key units nearer
      check(cover(zx, zy, 1.0F, grid(c0, r0 - 6, cols, rows, zKey + 2 + 5.0F)) == 1, "one level up: covered 5 units past its own key");
      check(cover(zx, zy, 1.0F, grid(c0, r0 - 6, cols, rows, zKey + 2 + 1.0F)) == 0, "one level up: 1 unit is not enough");

      // two grids side by side (columns split): both used; more than MAX_OCC grids: no cull
      CamCull.Grid left = grid(c0, r0, 13, rows, zKey + 10.0F), right = grid(c0 + 13, r0, 13, rows, zKey + 10.0F);
      CamCull.Snapshot two = new CamCull.Snapshot(new CamCull.Grid[] {left, right}, 2, 1);
      check(CamCull.covered(zx, zy, zz, CamCull.UPRIGHT_R, CamCull.UPRIGHT_H, CamCull.BELOW_H, Config.ZOMBIE_CAMERA_CULL_MARGIN_PX, two, used) == 2,
         "two textures share the cover");
      CamCull.Grid[] strips = new CamCull.Grid[cols];
      for (int c = 0; c < cols; c++) {
         strips[c] = grid(c0 + c, r0, 1, rows, zKey + 10.0F);
      }
      check(CamCull.covered(zx, zy, zz, CamCull.FLOOR_R, CamCull.FLOOR_H, CamCull.BELOW_H, Config.ZOMBIE_CAMERA_CULL_MARGIN_PX,
         new CamCull.Snapshot(strips, cols, 1), used) == -1, "a cover of more than " + CamCull.MAX_OCC + " textures is not used");
      // a nearer grid behind a farther one in the list: the cover still found
      CamCull.Snapshot mixed = new CamCull.Snapshot(new CamCull.Grid[] {grid(c0, r0, cols, rows, zKey - 3.0F), near}, 2, 1);
      check(CamCull.covered(zx, zy, zz, CamCull.UPRIGHT_R, CamCull.UPRIGHT_H, CamCull.BELOW_H, Config.ZOMBIE_CAMERA_CULL_MARGIN_PX, mixed, used) == 1 && used[0] == near,
         "a farther texture in front of it in the list is skipped");
      // on the floor: a wider box
      CamCull.Grid narrow = grid(c0 + 8, r0, cols - 16, rows, zKey + 10.0F);
      check(CamCull.covered(zx, zy, zz, CamCull.UPRIGHT_R, CamCull.UPRIGHT_H, CamCull.BELOW_H, 0, new CamCull.Snapshot(new CamCull.Grid[] {narrow}, 1, 1), used) == 1
         && CamCull.covered(zx, zy, zz, CamCull.FLOOR_R * 3, CamCull.FLOOR_H, CamCull.BELOW_H, 0, new CamCull.Snapshot(new CamCull.Grid[] {narrow}, 1, 1), used) == 0,
         "a wider body needs a wider cover");
      System.out.println("CamCullTest ok");
   }

   private static CamCull.Grid lastUsed;

   private static int cover(float x, float y, float z, CamCull.Grid g) {
      CamCull.Grid[] used = new CamCull.Grid[CamCull.MAX_OCC];
      int n = CamCull.covered(x, y, z, CamCull.UPRIGHT_R, CamCull.UPRIGHT_H, CamCull.BELOW_H, Config.ZOMBIE_CAMERA_CULL_MARGIN_PX,
         new CamCull.Snapshot(new CamCull.Grid[] {g}, 1, 1), used);
      lastUsed = n > 0 ? used[0] : null;
      return n;
   }

   private static boolean used(CamCull.Grid g) {
      return lastUsed == g;
   }

   private static CamCull.Grid grid(int cx0, int cy0, int cols, int rows, float key) {
      float[] k = new float[cols * rows];
      java.util.Arrays.fill(k, key);
      return new CamCull.Grid(cx0, cy0, cols, rows, k);
   }
}
