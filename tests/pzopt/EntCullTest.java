package pzopt;

import static pzopt.Check.check;

/**
 * mc-entcull (2026-12-05): the unseen-characters keys' within-run A/B names share GtAb bit 47, unknown names map to nothing,
 * every key is off by default (no cull-pass hook, no walk filter, no bone skip), and the census buckets are as documented.
 */
public class EntCullTest {
   public static void main(String[] args) {
      check(EntCullAb.bit("entCullNoop") == 1L << 47, "entNoop shares GtAb bit 47");
      check(EntCullAb.bit("unseenNoDraw") == 1L << 47, "unseenNoDraw shares GtAb bit 47");
      check(EntCullAb.bit("unseenNoBones") == 1L << 47, "unseenNoBones shares GtAb bit 47");
      check(EntCullAb.bit("zombieUnseenMin") == 1L << 47, "zombieUnseenMin shares GtAb bit 47");
      check(EntCullAb.bit("zombieOffscreenMin") == 0L, "another pass's name is not this pass's");
      check(EntCullAb.bit("") == 0L, "an empty name maps to nothing");
      check(EntCullAb.on(EntCullAb.NO_DRAW) && EntCullAb.on(EntCullAb.NO_BONES) && EntCullAb.on(EntCullAb.UNSEEN_MIN) && EntCullAb.on(EntCullAb.NOOP), "no alternation: every key reads its Config value");
      check(!EntCull.TRACK && !EntCull.CENSUS && !EntCull.TIMING && !EntCull.MARK, "the cull-pass hook is off by default");
      check(!EntCull.NO_DRAW && !EntCull.NO_DRAW_CHECK && !EntCull.NO_BONES, "unseenNoDraw, its check and unseenNoBones are off by default");
      check(!Config.ZOMBIE_UNSEEN_MIN && Config.ZOMBIE_UNSEEN_TIER == 2 && !Config.DEV_OFFSCREEN_NOT_UNSEEN, "zombieUnseenMin is off by default, its tier is 1/4");
      check(!EntCull.unseenTierFrame(), "no unseen tier without the key");
      check(!EntCull.noDrawFrame(false, false), "no walk filter without the key");
      check(EntCull.stamp() != 0L, "the current cull stamp never equals an unmarked zombie's 0");
      check(EntCull.durBucket(0L) == 0 && EntCull.durBucket(99L) == 0 && EntCull.durBucket(100L) == 1 && EntCull.durBucket(999L) == 2 && EntCull.durBucket(1000L) == 3
         && EntCull.durBucket(9999L) == 4 && EntCull.durBucket(10000L) == 5, "stretch buckets: under 100 ms, 300 ms, 1 s, 3 s, 10 s, more");
      check(EntCull.staleBucket(0L) == 0 && EntCull.staleBucket(1L) == 1 && EntCull.staleBucket(3L) == 2 && EntCull.staleBucket(4L) == 3 && EntCull.staleBucket(15L) == 4
         && EntCull.staleBucket(16L) == 5, "update-age buckets: 0, 1, 2-3, 4-7, 8-15, 16+ frames");
      check(EntCull.describe().startsWith("unseenNoDraw=false"), "the summary line names the keys");
      check(!ZombieLadder.active(), "the ladder stays inactive with every key off");
      System.out.println("EntCullTest ok");
   }
}
