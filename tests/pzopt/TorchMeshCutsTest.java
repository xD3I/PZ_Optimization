package pzopt;

import java.util.Random;

/**
 * pplShadowCasters=mesh / hybrid (2026-12-21): TorchMeshCasters.emit cuts a quad at the planes through the torch (the
 * octahedral map's folds) and into pieces; no piece crosses a torch plane, the pieces cover the quad and its END_OVERLAP
 * margins without a gap, neighbours overlap by PIECE_OVERLAP except across a torch plane, none is longer than a piece.
 */
public class TorchMeshCutsTest {
   public static void main(String[] args) {
      Random rnd = new Random(7);
      float[] b = new float[512];
      boolean[] sp = new boolean[512];
      for (int it = 0; it < 20000; it++) {
         float a = rnd.nextFloat() * 40F - 20F, len = 0.05F + rnd.nextFloat() * (rnd.nextBoolean() ? 2F : 30F);
         float l = rnd.nextInt(4) == 0 ? a + rnd.nextInt(3) * len * 0.5F : rnd.nextFloat() * 40F - 20F; // sometimes the torch on an end or the middle
         float piece = rnd.nextBoolean() ? 1F : 0.25F + rnd.nextFloat();
         int n = TorchMeshCasters.cuts(a, a + len, l, piece, b, sp);
         Check.check(n >= 1, "cuts: a piece");
         float lo = a - TorchMeshCasters.END_OVERLAP, hi = a + len + TorchMeshCasters.END_OVERLAP;
         Check.check(b[0] == (a > l && lo < l ? l : lo), "cuts: first boundary " + b[0] + " a " + a + " l " + l);
         Check.check(b[n] == (a + len < l && hi > l ? l : hi), "cuts: last boundary");
         boolean inside = l > b[0] && l < b[n];
         int splits = 0;
         for (int i = 0; i < n; i++) {
            Check.check(b[i + 1] > b[i], "cuts: increasing");
            Check.check(b[i + 1] - b[i] <= piece * 1.0001F + 1e-5F, "cuts: at most a piece long (" + (b[i + 1] - b[i]) + " > " + piece + ")");
            Check.check(!(b[i] < l && b[i + 1] > l), "cuts: no piece across the torch plane");
         }
         for (int i = 0; i <= n; i++) {
            if (sp[i]) {
               Check.check(b[i] == l, "cuts: a split boundary is the torch plane");
               splits++;
            }
         }
         Check.check(!inside || splits == 1, "cuts: the torch plane is a boundary when inside");
      }
      // emit: the pieces of a wall on a torch's line (beam cull off) tile it, and none straddles a plane through the torch
      TorchShadowMap.Casters c = new TorchShadowMap.Casters();
      for (int it = 0; it < 2000; it++) {
         c.meshN = 0;
         c.lx = rnd.nextFloat() * 10F;
         c.ly = rnd.nextFloat() * 10F;
         c.lz = rnd.nextFloat() * 5F;
         int kind = rnd.nextInt(3);
         float x = rnd.nextFloat() * 10F - 2F, y = rnd.nextFloat() * 10F - 2F, z = rnd.nextInt(2) * GodRays.LEVEL;
         float eu = 0.2F + rnd.nextFloat() * 8F, ev = kind == OccMesh.K_FLOOR ? 0.2F + rnd.nextFloat() * 8F : GodRays.LEVEL * (1 + rnd.nextInt(2));
         TorchMeshCasters.emit(c, x, y, z, kind, eu, ev, 1F);
         double area = 0;
         for (int i = 0; i < c.meshN; i++) {
            float[] m = c.mesh;
            int k = i * 8;
            Check.check((int)m[k + 3] == kind, "emit: kind");
            float u0 = kind == OccMesh.K_W ? m[k + 1] : m[k], v0 = kind == OccMesh.K_FLOOR ? m[k + 1] : m[k + 2];
            float lu = kind == OccMesh.K_W ? c.ly : c.lx, lv = kind == OccMesh.K_FLOOR ? c.ly : c.lz;
            Check.check(!(u0 < lu && u0 + m[k + 4] > lu + 1e-4F), "emit: no piece across the torch's u plane");
            Check.check(!(v0 < lv && v0 + m[k + 5] > lv + 1e-4F), "emit: no piece across the torch's v plane");
            area += (double)m[k + 4] * m[k + 5];
         }
         double want = (eu + 2 * TorchMeshCasters.END_OVERLAP) * (ev + 2 * TorchMeshCasters.END_OVERLAP);
         Check.check(area >= want * 0.97, "emit: the pieces cover the quad (" + area + " vs " + want + ")");
      }
      System.out.println("TorchMeshCutsTest ok");
   }
}
