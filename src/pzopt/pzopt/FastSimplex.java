package pzopt;

/**
 * mc-gen T4 (noise kernels): {@code zombie.iso.weather.SimplexNoise.noise(double, double, double)} with the same
 * arithmetic in the same order, the gradient table as three double arrays and the permutation tables as ints instead
 * of a Grad object per corner and short arrays. Bit-identical by construction (every double operation is the stock
 * one; the gradient components are the stock doubles); tests/pzopt/FastSimplexTest compares a dense grid bit for bit.
 */
public final class FastSimplex {
   private FastSimplex() {
   }

   private static final int[] PERM = new int[512];
   private static final int[] PERM_MOD12 = new int[512];
   private static final double[] GX = new double[12];
   private static final double[] GY = new double[12];
   private static final double[] GZ = new double[12];
   private static final boolean READY;

   static {
      boolean ok = false;
      try {
         int[] t = SimplexTables.ints();
         System.arraycopy(t, 0, PERM, 0, 512);
         System.arraycopy(t, 512, PERM_MOD12, 0, 512);
         for (int g = 0; g < 12; g++) {
            GX[g] = t[1024 + g * 3];
            GY[g] = t[1024 + g * 3 + 1];
            GZ[g] = t[1024 + g * 3 + 2];
         }
         ok = true;
      } catch (Throwable e) {
         Log.info("FastSimplex: tables unavailable, stock noise used: " + e);
      }
      READY = ok;
   }

   public static boolean ready() {
      return READY;
   }

   private static int fastfloor(double x) {
      int xi = (int)x;
      return x < (double)xi ? xi - 1 : xi;
   }

   public static double noise(double xin, double yin, double zin) {
      double s = (xin + yin + zin) * 0.3333333333333333;
      int i = fastfloor(xin + s);
      int j = fastfloor(yin + s);
      int k = fastfloor(zin + s);
      double t = (double)(i + j + k) * 0.16666666666666666;
      double x0 = xin - ((double)i - t);
      double y0 = yin - ((double)j - t);
      double z0 = zin - ((double)k - t);
      int i1, j1, k1, i2, j2, k2;
      if (x0 >= y0) {
         if (y0 >= z0) {
            i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
         } else if (x0 >= z0) {
            i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 0; k2 = 1;
         } else {
            i1 = 0; j1 = 0; k1 = 1; i2 = 1; j2 = 0; k2 = 1;
         }
      } else if (y0 < z0) {
         i1 = 0; j1 = 0; k1 = 1; i2 = 0; j2 = 1; k2 = 1;
      } else if (x0 < z0) {
         i1 = 0; j1 = 1; k1 = 0; i2 = 0; j2 = 1; k2 = 1;
      } else {
         i1 = 0; j1 = 1; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
      }
      double x1 = x0 - (double)i1 + 0.16666666666666666;
      double y1 = y0 - (double)j1 + 0.16666666666666666;
      double z1 = z0 - (double)k1 + 0.16666666666666666;
      double x2 = x0 - (double)i2 + 0.3333333333333333;
      double y2 = y0 - (double)j2 + 0.3333333333333333;
      double z2 = z0 - (double)k2 + 0.3333333333333333;
      double x3 = x0 - 1.0 + 0.5;
      double y3 = y0 - 1.0 + 0.5;
      double z3 = z0 - 1.0 + 0.5;
      int ii = i & 0xFF;
      int jj = j & 0xFF;
      int kk = k & 0xFF;
      int[] perm = PERM;
      int gi0 = PERM_MOD12[ii + perm[jj + perm[kk]]];
      int gi1 = PERM_MOD12[ii + i1 + perm[jj + j1 + perm[kk + k1]]];
      int gi2 = PERM_MOD12[ii + i2 + perm[jj + j2 + perm[kk + k2]]];
      int gi3 = PERM_MOD12[ii + 1 + perm[jj + 1 + perm[kk + 1]]];
      double n0, n1, n2, n3;
      double t0 = 0.6 - x0 * x0 - y0 * y0 - z0 * z0;
      if (t0 < 0.0) {
         n0 = 0.0;
      } else {
         t0 *= t0;
         n0 = t0 * t0 * (GX[gi0] * x0 + GY[gi0] * y0 + GZ[gi0] * z0);
      }
      double t1 = 0.6 - x1 * x1 - y1 * y1 - z1 * z1;
      if (t1 < 0.0) {
         n1 = 0.0;
      } else {
         t1 *= t1;
         n1 = t1 * t1 * (GX[gi1] * x1 + GY[gi1] * y1 + GZ[gi1] * z1);
      }
      double t2 = 0.6 - x2 * x2 - y2 * y2 - z2 * z2;
      if (t2 < 0.0) {
         n2 = 0.0;
      } else {
         t2 *= t2;
         n2 = t2 * t2 * (GX[gi2] * x2 + GY[gi2] * y2 + GZ[gi2] * z2);
      }
      double t3 = 0.6 - x3 * x3 - y3 * y3 - z3 * z3;
      if (t3 < 0.0) {
         n3 = 0.0;
      } else {
         t3 *= t3;
         n3 = t3 * t3 * (GX[gi3] * x3 + GY[gi3] * y3 + GZ[gi3] * z3);
      }
      return 32.0 * (n0 + n1 + n2 + n3);
   }
}
