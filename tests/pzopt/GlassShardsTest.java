package pzopt;

/**
 * glassShatter's maths (pzopt.GlassShards): a pattern covers the pane once, every shard's flight is continuous, stays above
 * the floor and on its side of the walls, ends lying flat on a floor, within the pieces and the number the GPU buffers hold.
 */
public class GlassShardsTest {
   /** A room: the window's square (0, 0), walls at x = -2, x = 3 and y = 4, a counter (height 0.9) on (1, 0); y < 0 is outside, two levels up over the ground when {@code upper}. */
   static final class Room implements GlassShards.World {
      final boolean upper;

      Room(boolean upper) {
         this.upper = upper;
      }

      @Override
      public float floor(int x, int y, float h) {
         if (y < 0) {
            return this.upper ? -GlassShards.LEVEL : 0F;
         }
         return x == 1 && y == 0 && h > 0.88F ? 0.9F : 0F;
      }

      @Override
      public boolean wall(int x, int y, int nx, int ny, float h) {
         if (y + ny == -1 && y != ny) {
            return true;
         }
         if (nx < -2 || nx > 2 || ny > 3) {
            return true;
         }
         return nx == 1 && ny == 0 && h < 0.9F;
      }
   }

   public static void main(String[] args) {
      patterns();
      flights();
      doors();
      System.out.println("GlassShardsTest ok");
   }

   static void patterns() {
      GlassShards.Rng r = new GlassShards.Rng(5);
      for (int k = 0; k < 60; k++) {
         float ix = r.range(0.1F, 0.9F), iy = r.range(0.1F, 0.9F), aspect = r.range(0.3F, 2F);
         int want = 30 + (int)(r.f() * 51);
         GlassShards.Pattern p = GlassShards.pattern(ix, iy, aspect, want, k * 31L + 1);
         if (!(p.cells.length >= 28 && p.cells.length <= GlassShards.MAX_SHARDS)) Check.check(false, "pattern " + k + ": " + p.cells.length + " pieces for " + want);
         double sum = 0;
         int corners = 0;
         for (float[] c : p.cells) {
            float a = GlassShards.area(c);
            Check.check(a > 0F, "counter-clockwise, not empty");
            sum += a;
            corners += c.length / 2;
            for (float v : c) {
               Check.check(v >= -1e-5F && v <= 1F + 1e-5F, "inside the pane");
            }
         }
         if (!(Math.abs(sum - 1.0) < 1e-3)) Check.check(false, "the pieces' areas add up to the pane: " + sum);
         if (!(corners * 3 <= GlassShatter.SLOT_VERTS)) Check.check(false, corners * 3 + " vertices fit a window's slot");
         // any point lies in exactly one piece (none: a gap; two: an overlap)
         for (int i = 0; i < 400; i++) {
            float x = r.f(), y = r.f();
            int in = 0, close = 0;
            for (float[] c : p.cells) {
               double d = inside(c, x, y);
               in += d > 1e-4 ? 1 : 0;
               close += Math.abs(d) <= 1e-4 ? 1 : 0;
            }
            if (!(in == 1 || in == 0 && close > 0)) Check.check(false, "point " + x + "," + y + " lies in " + in + " pieces");
         }
         // small at the hit, larger to the frame
         double nearA = 0, farA = 0;
         int nearN = 0, farN = 0;
         float[] c = new float[2];
         for (float[] cell : p.cells) {
            GlassShards.centre(cell, c);
            double d = Math.hypot((c[0] - ix) * aspect, c[1] - iy);
            if (d < 0.18 * Math.max(1, aspect)) {
               nearA += GlassShards.area(cell);
               nearN++;
            } else if (d > 0.45 * Math.max(1, aspect)) {
               farA += GlassShards.area(cell);
               farN++;
            }
         }
         Check.check(nearN > 0 && (farN == 0 || farA / farN > 1.3 * nearA / nearN), "pieces grow away from the hit");
      }
   }

   /** The doors' own patterns and panes: they fit a slot, and every door the god rays know has its glass here, in the same place. */
   static void doors() {
      for (int i = 24; i < 48; i++) {
         GlassShards.Pattern p = GlassShatter.prepared(i);
         int corners = 0;
         double sum = 0;
         for (float[] c : p.cells) {
            corners += c.length / 2;
            sum += GlassShards.area(c);
         }
         Check.check(p.cells.length >= (i < 36 ? 12 : 60) && p.cells.length <= GlassShards.MAX_SHARDS && Math.abs(sum - 1.0) < 1e-3 && corners * 3 <= GlassShatter.SLOT_VERTS,
            "door pattern " + i + ": " + p.cells.length + " pieces, " + corners * 3 + " vertices, area " + sum);
      }
      int shut = 0;
      for (String n : DoorPanes.names()) {
         int[] d = DoorPanes.of(n);
         if (!(d.length >= 2 && d[0] >= 0 && d[0] <= 3)) Check.check(false, n + ": an edge and a pane");
         float u0 = 1F, u1 = 0F, h0 = 1F, h1 = 0F;
         for (int i = 1; i < d.length; i++) {
            float[] r = GlassShatter.unpack(d[i]);
            if (!(r[0] >= 0F && r[1] <= 1F && r[1] - r[0] >= 0.1F && r[2] >= 0.01F && r[3] <= 1F && r[3] - r[2] >= 0.04F)) Check.check(false, n + ": pane " + java.util.Arrays.toString(r));
            u0 = Math.min(u0, r[0]);
            u1 = Math.max(u1, r[1]);
            h0 = Math.min(h0, r[2]);
            h1 = Math.max(h1, r[3]);
         }
         int b = DoorGlass.band(n);
         if (b != -1) {
            shut++;
            Check.check(Math.abs(u0 - (b & 15) / 15F) < 0.08F && Math.abs(u1 - (b >> 4 & 15) / 15F) < 0.08F && Math.abs(h0 - (b >> 8 & 15) / 15F) < 0.08F && Math.abs(h1 - (b >> 12 & 15) / 15F) < 0.08F,
               n + ": as in DoorGlass, " + u0 + ".." + u1 + " " + h0 + ".." + h1);
         }
      }
      Check.check(shut == DoorGlass.size(), shut + " of DoorGlass' doors have panes here, not " + DoorGlass.size());
      Check.check(DoorPanes.of("fixtures_doors_01_0") == null && DoorPanes.of("fixtures_doors_01_110") == null && DoorPanes.of(null) == null, "a wooden door, a sliding door slid open, no sprite: no glass");
      Check.check(DoorPanes.of("fixtures_doors_02_46")[0] == DoorPanes.S && DoorPanes.of("fixtures_doors_02_47")[0] == DoorPanes.E && DoorPanes.of("fixtures_doors_01_46")[0] == DoorPanes.N, "open leaves on their edges");
      // a door's glass reaches down to the floor: released there it still ends lying flat on it
      GlassShards.Rng r = new GlassShards.Rng(99);
      GlassShards.Flight f = new GlassShards.Flight();
      float[] push = new float[5], p = new float[3], q = new float[4], n = new float[3];
      Room w = new Room(false);
      for (int k = 0; k < 24000; k++) {
         GlassShards.Cause c = GlassShards.Cause.values()[k % 6];
         float dir = k % 2 == 1 ? -1F : 1F, x = r.range(0.05F, 0.95F), z = r.range(0.16F, 2.3F);
         GlassShards.push(c, r.range(0F, 1.5F), r.range(-1F, 1F), r.range(-1F, 1F), r.range(-1.5F, 1.5F), r, push);
         GlassShards.fly(w, r, x, dir * 0.03F, z, push[3], push[0], dir * push[1], push[2], GlassShards.paneQuat(true), push[4], r.range(0.02F, 0.2F), f);
         for (float t = 0F; t < f.rest + 0.1F; t += 1F / 120F) {
            GlassShards.pose(f.seg, 0, f.n, t, p, q);
            float fl = w.floor((int)Math.floor(p[0]), (int)Math.floor(p[1]), p[2] + 0.02F);
            if (!(p[2] >= fl - 1e-3F && (dir < 0F ? p[1] < 0F : p[1] > 0F))) Check.check(false, c + " door #" + k + ": over the floor, on its side: " + p[1] + " " + p[2]);
         }
         GlassShards.apply(q, 0F, 0F, 1F, n);
         if (!(f.rest < 4F && Math.abs(n[2]) > 0.999)) Check.check(false, c + " door #" + k + ": at rest after " + f.rest + " s, normal " + n[2]);
      }
   }

   /** The smallest signed distance to the polygon's edges, positive inside. */
   static double inside(float[] c, double x, double y) {
      double best = 1e9;
      int n = c.length / 2;
      for (int i = 0; i < n; i++) {
         int j = (i + 1) % n;
         double ex = c[j * 2] - c[i * 2], ey = c[j * 2 + 1] - c[i * 2 + 1], l = Math.hypot(ex, ey);
         if (l > 1e-9) {
            best = Math.min(best, (ex * (y - c[i * 2 + 1]) - ey * (x - c[i * 2])) / l);
         }
      }
      return best;
   }

   static void flights() {
      GlassShards.Flight f = new GlassShards.Flight();
      float[] push = new float[5], p = new float[3], q = new float[4], last = new float[3], lastQ = new float[4], n = new float[3];
      for (GlassShards.Cause cause : GlassShards.Cause.values()) {
         GlassShards.Rng r = new GlassShards.Rng(cause.ordinal() * 977L + 3);
         double far = 0, rest = 0;
         int under = 0;
         int count = 8000;
         for (int k = 0; k < count; k++) {
            boolean out = k % 2 == 1, upper = k % 4 == 3;
            Room w = new Room(upper);
            float dir = out ? -1F : 1F;
            float x = r.range(0.2F, 0.8F), z = r.range(0.9F, 1.9F), radius = r.range(0.01F, 0.12F);
            GlassShards.push(cause, r.range(0F, 0.7F), r.range(-1F, 1F), r.range(-1F, 1F), r.range(-1.5F, 1.5F), r, push);
            GlassShards.fly(w, r, x, dir * 0.03F, z, push[3], push[0], dir * push[1], push[2], GlassShards.paneQuat(true), push[4], radius, f);
            String who = cause + " #" + k;
            if (!(f.n >= 2 && f.n <= GlassShards.MAX_SEGS)) Check.check(false, who + ": " + f.n + " pieces of flight");
            if (!(f.rest > 0F && f.rest < 4F)) Check.check(false, who + ": at rest after " + f.rest + " s");
            float[] seg = f.seg;
            GlassShards.pose(seg, 0, f.n, 0F, last, lastQ);
            if (!(Math.abs(last[0] - x) < 1e-4 && Math.abs(last[2] - z) < 1e-4)) Check.check(false, who + ": starts in the pane");
            for (float t = 0F; t < f.rest + 0.3F; t += 1F / 240F) {
               GlassShards.pose(seg, 0, f.n, t, p, q);
               double moved = Math.sqrt((p[0] - last[0]) * (p[0] - last[0]) + (p[1] - last[1]) * (p[1] - last[1]) + (p[2] - last[2]) * (p[2] - last[2]));
               if (!(moved < 0.12)) Check.check(false, who + ": jumps " + moved + " squares at " + t);
               double dq = Math.abs(q[0] * lastQ[0] + q[1] * lastQ[1] + q[2] * lastQ[2] + q[3] * lastQ[3]);
               if (!(dq > 0.97)) Check.check(false, who + ": its turn jumps at " + t + " (" + dq + ")");
               int ix = (int)Math.floor(p[0]), iy = (int)Math.floor(p[1]);
               if (!(out ? p[1] < 0F : p[1] > 0F)) Check.check(false, who + ": went back through the window, y " + p[1]);
               if (!(ix >= -2 && ix <= 2 && iy <= 3)) Check.check(false, who + ": through a wall at " + p[0] + "," + p[1]);
               float fl = w.floor(ix, iy, p[2] + 0.02F);
               if (!(p[2] >= fl - 1e-3F)) Check.check(false, who + ": under the floor, " + p[2] + " < " + fl);
               System.arraycopy(p, 0, last, 0, 3);
               System.arraycopy(q, 0, lastQ, 0, 4);
            }
            float fl = w.floor((int)Math.floor(p[0]), (int)Math.floor(p[1]), p[2] + 0.02F);
            if (!(Math.abs(p[2] - fl - GlassShards.REST) < 2e-3)) Check.check(false, who + ": rests at " + p[2] + " over " + fl);
            if (!(!upper || Math.abs(p[2] + GlassShards.LEVEL - GlassShards.REST) < 2e-3)) Check.check(false, who + ": an upper window's glass reaches the ground");
            GlassShards.apply(q, 0F, 0F, 1F, n);
            if (!(Math.abs(n[2]) > 0.999)) Check.check(false, who + ": lies flat, normal " + n[2]);
            far += Math.abs(p[1]);
            under += Math.abs(p[1]) < 1F && p[0] >= 0F && p[0] < 1F ? 1 : 0;
            rest += f.rest;
         }
         System.out.printf("  %-9s lands %.2f squares off on average, still after %.2f s, %.0f %% under the window%n", cause, far / count, rest / count, 100.0 * under / count);
         // the game's broken-glass tile lies under the window: some of the glass has to come down there too
         if (!(under > count * (cause == GlassShards.Cause.EXPLOSION || cause == GlassShards.Cause.VEHICLE ? 0.08 : 0.3))) Check.check(false, cause + ": " + under + " of " + count + " under the window");
      }
   }
}
