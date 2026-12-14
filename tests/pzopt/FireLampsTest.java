package pzopt;

import java.util.ArrayList;
import java.util.Random;

/**
 * fireLampShare: the lamps of burning characters, shared, against stock's one each. N = 1 lights exactly what stock's lamps
 * light (the engine keeps the largest value per channel); N = 2..4 stays inside (N - 1) squares' worth of light. With
 * arguments (any) it also prints the lamp and chunk re-bake counts of a burning horde (the offline census of the pass).
 */
public class FireLampsTest {
   static final int R = 8, GRID = 128, CHUNK = 8;

   /** One frame's light over the grid: per square the largest 1 - d / 8 of the lamps (xy pairs). */
   static void field(float[] f, int[] xy, int n) {
      java.util.Arrays.fill(f, 0F);
      for (int i = 0; i < n; i++) {
         int lx = xy[2 * i], ly = xy[2 * i + 1];
         for (int y = Math.max(0, ly - R); y <= Math.min(GRID - 1, ly + R); y++) {
            for (int x = Math.max(0, lx - R); x <= Math.min(GRID - 1, lx + R); x++) {
               float v = 1F - (float)Math.sqrt((x - lx) * (x - lx) + (y - ly) * (y - ly)) / R;
               if (v > f[y * GRID + x]) {
                  f[y * GRID + x] = v;
               }
            }
         }
      }
   }

   record Result(double addsPerS, double meanLamps, double dirtyPerS, double bakesPerFrame, double maxErr) {
   }

   /** share 0 = stock. Burning zombies start in a knot and walk the same way; fps frames a second. */
   static Result run(int share, int zombies, float knot, float speed, double seconds, int fps, long seed, boolean light) {
      FireLamps.held().clear();
      Random rnd = new Random(seed);
      float[] zx = new float[zombies], zy = new float[zombies], vx = new float[zombies], vy = new float[zombies];
      for (int i = 0; i < zombies; i++) {
         double a = rnd.nextDouble() * Math.PI * 2, d = Math.sqrt(rnd.nextDouble()) * knot;
         zx[i] = GRID / 2F + (float)(Math.cos(a) * d) - speed * (float)seconds / 3F;
         zy[i] = GRID / 2F + (float)(Math.sin(a) * d) - speed * (float)seconds / 3F;
         double dir = Math.PI / 4 + (rnd.nextDouble() - 0.5) * 0.5;
         double sp = speed * (0.85 + 0.3 * rnd.nextDouble());
         vx[i] = (float)(Math.cos(dir) * sp);
         vy[i] = (float)(Math.sin(dir) * sp);
      }
      FireLamps.Lamp[] own = new FireLamps.Lamp[zombies];
      int[] sx = new int[zombies], sy = new int[zombies];
      java.util.Arrays.fill(sx, -1);
      float[] prev = new float[GRID * GRID], now = new float[GRID * GRID], stock = new float[GRID * GRID];
      int[] xy = new int[2 * zombies], sxy = new int[2 * zombies];
      boolean[] dirty = new boolean[(GRID / CHUNK) * (GRID / CHUNK)];
      long adds = 0, dirtied = 0, bakes = 0, lampSum = 0;
      double maxErr = 0;
      int frames = (int)(seconds * fps);
      for (int f = 0; f < frames; f++) {
         boolean moved = false;
         for (int i = 0; i < zombies; i++) {
            zx[i] += vx[i] / fps;
            zy[i] += vy[i] / fps;
            int x = (int)Math.floor(zx[i]), y = (int)Math.floor(zy[i]);
            if (x != sx[i] || y != sy[i]) {
               sx[i] = x;
               sy[i] = y;
               moved = true;
               if (share == 0) {
                  adds++;
               }
            }
            if (share > 0) {
               long b = FireLamps.added;
               own[i] = FireLamps.hold(own[i], null, x, y, 0, share - 1);
               adds += FireLamps.added - b;
            }
            sxy[2 * i] = x;
            sxy[2 * i + 1] = y;
         }
         int n = zombies;
         if (share > 0) {
            ArrayList<FireLamps.Lamp> l = FireLamps.held();
            n = l.size();
            for (int i = 0; i < n; i++) {
               xy[2 * i] = l.get(i).x;
               xy[2 * i + 1] = l.get(i).y;
            }
         } else {
            System.arraycopy(sxy, 0, xy, 0, 2 * zombies);
         }
         lampSum += n;
         if (!light) {
            continue;
         }
         if (moved) {
            field(now, xy, n);
            if (share > 0) {
               field(stock, sxy, zombies);
               for (int i = 0; i < now.length; i++) {
                  maxErr = Math.max(maxErr, Math.abs(now[i] - stock[i]));
               }
            }
            for (int cy = 0; cy < GRID / CHUNK; cy++) {
               for (int cx = 0; cx < GRID / CHUNK; cx++) {
                  boolean hit = false;
                  for (int y = cy * CHUNK; y < (cy + 1) * CHUNK && !hit; y++) {
                     for (int x = cx * CHUNK; x < (cx + 1) * CHUNK && !hit; x++) {
                        hit = Math.abs(now[y * GRID + x] - prev[y * GRID + x]) * 255F >= 6F; // lightingStrongDelta
                     }
                  }
                  if (hit) {
                     dirtied++;
                     dirty[cy * (GRID / CHUNK) + cx] = true;
                  }
               }
            }
            float[] t = prev;
            prev = now;
            now = t;
         }
         int left = 8; // lightingStrongBudget
         for (int k = 0; k < dirty.length && left > 0; k++) {
            int i = (k + f * 7) % dirty.length;
            if (dirty[i]) {
               dirty[i] = false;
               bakes++;
               left--;
            }
         }
      }
      return new Result(adds / seconds, lampSum / (double)frames, dirtied / seconds, bakes / (double)frames, maxErr);
   }

   public static void main(String[] args) {
      for (float speed : new float[] {0.7F, 1.5F}) {
         Result one = run(1, 60, 5F, speed, 4, 60, 7, true);
         Check.check(one.maxErr == 0.0, "one lamp per square lights exactly what one lamp each lights");
         Result stock = run(0, 60, 5F, speed, 4, 60, 7, true);
         Check.check(one.addsPerS <= stock.addsPerS && one.meanLamps <= stock.meanLamps, "fewer lamps and changes than stock");
         for (int n = 2; n <= 4; n++) {
            Result r = run(n, 60, 5F, speed, 4, 60, 7, true);
            Check.check(r.maxErr <= (n - 1) * Math.sqrt(2) / R + 1e-5, "share " + n + ": the light is at most " + (n - 1) + " squares off, " + r.maxErr);
            Check.check(r.addsPerS < one.addsPerS, "share " + n + " moves fewer lamps");
         }
      }
      // the users of a lamp: the last one out takes it away, another floor never shares
      FireLamps.held().clear();
      FireLamps.Lamp a = FireLamps.hold(null, null, 10, 10, 0, 1), b = FireLamps.hold(null, null, 11, 11, 0, 1);
      Check.check(a == b && FireLamps.held().size() == 1, "two within reach share");
      Check.check(FireLamps.hold(null, null, 10, 10, 1, 1) != a, "not across floors");
      FireLamps.release(a);
      Check.check(FireLamps.held().contains(a), "still held by the second");
      Check.check(FireLamps.hold(b, null, 20, 20, 0, 1) != a && !FireLamps.held().contains(a), "the last one's move takes it away");
      a = FireLamps.hold(null, null, 40, 40, 0, 0);
      a.life = 0; // the lighting dropped it (out of bounds)
      Check.check(FireLamps.hold(a, null, 40, 40, 0, 0) == a, "a dropped lamp is kept until the next move, as stock's");
      Check.check(FireLamps.hold(null, null, 40, 40, 0, 0) != a, "but nobody else joins it");
      if (args.length > 0) {
         System.out.println("zombies knot speed share | lamp adds/s  lamps  chunk-dirties/s  strong re-bakes/frame (100 fps)  max light error");
         for (int z : new int[] {10, 30, 100}) {
            for (float sp : new float[] {0.7F, 1.5F}) {
               float knot = (float)Math.sqrt(z) * 0.6F;
               for (int n = 0; n <= 4; n++) {
                  Result r = run(n, z, knot, sp, 20, 100, 11, true);
                  System.out.printf(java.util.Locale.ROOT, "%3d %4.1f %.1f  %d | %6.1f %6.1f %7.1f %6.2f %6.3f%n", z, knot, sp, n, r.addsPerS, r.meanLamps, r.dirtyPerS, r.bakesPerFrame, r.maxErr);
               }
            }
         }
         // the cost of hold() itself: 100 characters, spread and in a knot
         for (float knot : new float[] {6F, 30F}) {
            for (int rep = 0; rep < 4; rep++) {
               long t = System.nanoTime();
               run(3, 100, knot, 1F, 200, 100, 3, false);
               System.out.printf(java.util.Locale.ROOT, "hold (with the walk): knot %.0f: %.2f us a frame for 100 characters%n", knot, (System.nanoTime() - t) / 1e3 / 20000);
            }
         }
      }
      System.out.println("FireLampsTest ok");
   }
}
