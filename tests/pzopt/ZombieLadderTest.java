package pzopt;

/** pzopt.ZombieLadder: the level-to-drops mapping, the rate floor, the time-exact latch of a tier change. */
public class ZombieLadderTest {
   public static void main(String[] args) {
      // level -> rungs (maxDrop 2: four segments: off-screen share, one tier, two tiers, model cap)
      Check.check(ZombieLadder.offShare(1.0F, 2) == 0.0F, "level 1 = stock: no off-screen drops");
      int[] n = ZombieLadder.dropCounts(1.0F, 300, 2);
      Check.check(n[1] == 0 && n[2] == 0, "level 1 = stock: no drops");
      Check.check(ZombieLadder.modelLevel(1.0F, 2) == 1.0F, "level 1 = stock model count");
      Check.check(Math.abs(ZombieLadder.offShare(0.875F, 2) - 0.5F) < 1.0e-5F, "the off-screen zombies go first");
      n = ZombieLadder.dropCounts(0.875F, 300, 2);
      Check.check(n[1] == 0, "on-screen zombies untouched while off-screen ones can still drop");
      n = ZombieLadder.dropCounts(0.625F, 300, 2);
      Check.check(ZombieLadder.offShare(0.625F, 2) == 1.0F && n[1] == 150 && n[2] == 0, "then half the eligible on-screen zombies one tier down");
      n = ZombieLadder.dropCounts(0.5F, 300, 2);
      Check.check(n[1] == 300 && n[2] == 0, "one-tier segment full");
      Check.check(ZombieLadder.modelLevel(0.5F, 2) == 1.0F, "models untouched while tiers can still drop");
      n = ZombieLadder.dropCounts(0.375F, 300, 2);
      Check.check(n[1] == 300 && n[2] == 150, "two-tier segment half");
      Check.check(Math.abs(ZombieLadder.modelLevel(0.125F, 2) - 0.5F) < 1.0e-5F, "last segment half: model level 0.5");
      Check.check(ZombieLadder.modelLevel(0.0F, 2) == 0.0F, "level 0: the model floor");
      n = ZombieLadder.dropCounts(0.0F, 300, 2);
      Check.check(n[1] == 300 && n[2] == 300, "level 0: all eligible two tiers down");
      n = ZombieLadder.dropCounts(0.5F, 300, 0);
      Check.check(n.length == 1, "maxDrop 0: no tier drops");
      Check.check(Math.abs(ZombieLadder.modelLevel(0.25F, 0) - 0.5F) < 1.0e-5F, "maxDrop 0: off-screen half, then the model level");
      int picked = 0;
      int stable = 0;
      for (int id = 0; id < 10000; id++) {
         if (ZombieLadder.offPicked(id, 300)) {
            picked++;
            if (ZombieLadder.offPicked(id, 600)) {
               stable++;
            }
         }
      }
      Check.check(picked > 2800 && picked < 3200, "the off-screen pick takes about the share asked (" + picked + ")");
      Check.check(stable == picked, "a larger share keeps every zombie a smaller one picked");
      Check.check(ZombieLadder.dropAt(0, new int[] {10, 6, 3}) == 2 && ZombieLadder.dropAt(3, new int[] {10, 6, 3}) == 1
            && ZombieLadder.dropAt(6, new int[] {10, 6, 3}) == 0, "drop order: the first ranks take the most");

      // rate floor: fps / 2^k >= 60 (a deeper drop at 98 % of it, the current one kept down to 95 %)
      Check.check(ZombieLadder.floorDropFor(240.0, 60, 0, 2) == 2, "240 fps: every 4th frame (60 Hz)");
      Check.check(ZombieLadder.floorDropFor(239.0, 60, 0, 2) == 2, "a 240 cap measured at 239: still every 4th frame");
      Check.check(ZombieLadder.floorDropFor(230.0, 60, 0, 2) == 1, "230 fps from 0: 57.5 Hz is too low for 4th, every 2nd");
      Check.check(ZombieLadder.floorDropFor(230.0, 60, 2, 2) == 2, "230 fps holding every 4th: kept (57.5 Hz >= 57)");
      Check.check(ZombieLadder.floorDropFor(220.0, 60, 2, 2) == 1, "220 fps: back to every 2nd");
      Check.check(ZombieLadder.floorDropFor(170.0, 60, 0, 2) == 1, "170 fps: every 2nd frame (85 Hz)");
      Check.check(ZombieLadder.floorDropFor(110.0, 60, 1, 2) == 0, "110 fps: back to full");
      Check.check(ZombieLadder.floorDropFor(116.0, 60, 0, 2) == 0, "116 fps from full: 58 Hz is below 98 %");
      Check.check(ZombieLadder.floorDropFor(116.0, 60, 1, 2) == 1, "116 fps holding every 2nd: kept");
      Check.check(ZombieLadder.floorDropFor(1000.0, 60, 0, 1) == 1, "maxDrop bounds the floor");

      // latch: simulate a zombie through tier changes and check every update is credited exactly the frames elapsed
      for (int id = 0; id < 16; id++) {
         int[] wants = {4, 4, 2, 2, 2, 2, 2, 3, 3, 2, 2, 2, 4, 2, 3, 3, 3, 2, 2, 2, 2, 2, 2, 2, 4, 4, 2, 2, 2, 2};
         int prev = -1;
         long last = -1;
         long fastUpdates = 0;
         long downSteps = 0;
         for (long f = 1; f < 600; f++) {
            int want = wants[(int)((f / 5) % wants.length)];
            int lv = ZombieLadder.latch(prev, want, 0, false, f, id);
            Check.check(lv >= want || lv == prev, "the latch never goes coarser than asked");
            if (prev >= 0 && lv < prev) {
               downSteps++;
            }
            int m = 1 << (4 - lv);
            if (Math.floorMod(id, m) == (int)(f % m)) {
               if (last >= 0 && m > f - last) {
                  fastUpdates++;
               }
               last = f;
            }
            prev = lv;
         }
         Check.check(fastUpdates == 0, "no update is credited more frames than elapsed (id " + id + ")");
         Check.check(downSteps > 0, "coarser tiers are reached (id " + id + ")");
      }
      // stock's immediate switch, for contrast: a coarser tier on a frame the zombie was not due over-credits it
      long fast = 0;
      for (int id = 0; id < 16; id++) {
         long last = -1;
         for (long f = 1; f < 200; f++) {
            int lv = (f / 3) % 2 == 0 ? 4 : 2;
            int m = 1 << (4 - lv);
            if (Math.floorMod(id, m) == (int)(f % m)) {
               if (last >= 0 && m > f - last) {
                  fast++;
               }
               last = f;
            }
         }
      }
      Check.check(fast > 0, "the unlatched switch does over-credit (the check can see the bug)");
      Check.check(ZombieLadder.latch(-1, 2, 0, false, 7, 3) == 2, "not filed last frame: the target at once");
      Check.check(ZombieLadder.latch(2, 4, 0, false, 7, 3) == 4, "a finer tier at once");
      Check.check(ZombieLadder.latch(0, 4, 0, true, 7, 3) == 0, "exactUp: a finer tier waits for the coarse update");
      Check.check(ZombieLadder.latch(0, 4, 4, true, 7, 3) == 4, "exactUp: a finer minimum tier (fight, ragdoll) at once");
      // exactUp: both directions exact, every frame credited once (no frame lost, none counted twice)
      for (int id = 0; id < 16; id++) {
         int[] wants = {4, 4, 0, 0, 0, 4, 2, 0, 0, 0, 0, 4, 4, 3, 0, 0, 1, 0, 4, 4};
         int prev = -1;
         long last = -1;
         long first = -1;
         long credited = 0;
         long lastF = 0;
         int ups = 0;
         for (long f = 1; f < 2000; f++) {
            int want = wants[(int)((f / 7) % wants.length)];
            int lv = ZombieLadder.latch(prev, want, 0, true, f, id);
            if (prev >= 0 && lv > prev) {
               ups++;
            }
            int m = 1 << (4 - lv);
            if (Math.floorMod(id, m) == (int)(f % m)) {
               if (last >= 0) {
                  Check.check(m == f - last, "exactUp: each update credited exactly the frames since the last (id " + id + ", f " + f + ")");
                  credited += m;
               } else {
                  first = f;
               }
               last = f;
               lastF = f;
            }
            prev = lv;
         }
         Check.check(credited == lastF - first && ups > 0, "exactUp: no frame lost over the run (id " + id + ")");
      }
      // zombieSeparateScale: one full-rate step is stock's 1/8 exactly; m steps of 1/8 of what is left equal one step of the share
      Check.check(ZombieLadder.separateShare(1.0F) == 0.125F, "one full-rate separation step = stock's 1/8");
      for (int m : new int[] {2, 4, 8, 16}) {
         double left = 1.0;
         for (int i = 0; i < m; i++) {
            left -= left * 0.125;
         }
         Check.check(Math.abs(ZombieLadder.separateShare(m) - (1.0 - left)) < 1.0e-6, "separation share at 1/" + m);
      }
      System.out.println("ZombieLadderTest ok");
   }
}
