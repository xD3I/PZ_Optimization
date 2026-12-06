package pzopt;

import java.util.List;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoMovingObject;
import zombie.network.GameClient;
import zombie.network.GameServer;

/**
 * Zombie fidelity under a time budget (gtw-ladder, 2026-12-04). Behaviour changes, off by default, single player only.
 *
 * <p>Stock's update tiers ({@code MovingObjectUpdateScheduler}: full, 1/2, 1/4, 1/8, 1/16 of the frames, the skipped time
 * given back through {@code GameTime.perObjectMultiplier}) keep every drawn 3D zombie at the full tier while the average
 * frame rate is above 55 fps; a zombie that is not drawn, or drawn as the flat sprite past the 510 nearest
 * ({@code isSceneCulled}), drops to its minimum level (usually 1/16). Two modes lower the drawn 3D zombies' tier:
 *
 * <ul>
 * <li>{@code zombieLadder}: a controller (the zombieLodDynamic one: per 250 ms window the median game-thread frame step
 * against the budget cuts, the 90th percentile under 85 % of it climbs, no climb for 2 s after a cut) moves a level from 1
 * (stock) to 0. The first {@code maxDrop} segments of the level drop drawn 3D zombies outside {@code zombieLadderNear} one
 * tier, then a second, occluded zombies first, then the farthest; the last segment lowers the 3D-model cap (through
 * pzopt.ZombieLod, with its hysteresis and crossfade) towards {@code zombieLodMin3d}: a zombie that loses its model also
 * falls to its minimum tier, as in stock.</li>
 * <li>{@code zombieRateFloor}: the same zombies take as many tiers (at most {@code maxDrop}) as keep their own update rate at
 * or above {@code zombieRateFloorHz}: at 170 fps every 2nd frame, at 240 every 4th. Each such update is one a 60 fps
 * machine computes for that zombie in stock. With zombieLadder on too, the floor bounds the ladder's drops.</li>
 * </ul>
 *
 * <p>Never below the zombie's own minimum level ({@code getMinimumSimulationLevel}: falling, ragdoll, dead = full; attack,
 * lunge, stagger = half; climbing = quarter). A drop takes effect only on a frame where it keeps the zombie's time exact
 * ({@link #latch}): stock switches tiers at once, and a step to a coarser tier on a frame the zombie was not due gives it
 * more time than elapsed (the speed-up class of bug fixed in 42.11.0). {@code devLadderCensus} measures that per tier.
 *
 * <p>Threads: {@link #adjust} runs on the frame workers (schedulerClassifyParallel) and only reads fields the game thread
 * wrote in the previous frame ({@link #fill}, {@link #cull}) and the per-frame flags set in {@link #frame}.
 */
public final class ZombieLadder {
   private ZombieLadder() {
   }

   static final int FULL = 4; // UpdateSchedulerSimulationLevel.FULL.ordinal()
   static final long DECIDE_NS = 250_000_000L;
   static final long LOG_NS = 5_000_000_000L;
   static final long CLIMB_HOLD_NS = 2_000_000_000L;
   /** rate floor: the share of the floor a deeper drop needs and the share that keeps the current one (frame-time noise: a
    * 240 fps cap measures 239.x; the gap between the two stops the drop flapping at the boundary) */
   static final double FLOOR_DEEPER = 0.98, FLOOR_KEEP = 0.95;

   private static volatile boolean ladderFrame;
   private static volatile boolean floorFrame;
   private static volatile boolean tiersFrame = true;
   private static volatile boolean offFrame;
   private static volatile boolean unseenFrame; // zombieUnseenMin (mc-entcull): the on-screen unseen zombies take zombieUnseenTier this frame
   private static volatile boolean latchFrame;
   /** adjust() has work this frame: a mode or the latch */
   private static volatile boolean anyFrame;
   private static volatile boolean forceFrame; // devLadderForceTier (mechanism rig)
   private static volatile boolean sepFrame; // zombieSeparateScale
   private static volatile boolean groupFrame; // zombieGroupTick
   private static volatile int groupTicks; // ZombieGroupManager's tick-0 frames so far
   private static volatile int groupTickFrame = Integer.MIN_VALUE / 2; // FrameTick.frame() of the latest one
   private static volatile int offPermille;
   // the tuning keys as this frame took them (live since 2026-12-06, GtwLive): every worker's adjust() and the cull of one
   // frame read one value even when the player changes the key meanwhile
   private static volatile int nearFrame = Config.ZOMBIE_LADDER_NEAR;
   private static volatile int offTierFrame = Config.ZOMBIE_OFFSCREEN_TIER;
   private static volatile int maxDropFrame = Config.ZOMBIE_LADDER_MAX_DROP;
   // the previous frame's modes (live switch-over, see liveEdges)
   private static boolean wasActive;
   private static boolean wasLadder;
   private static boolean wasLod;
   /** fill() records: a mode or the census is on this frame */
   private static boolean track;
   private static volatile int floorDrop;
   private static volatile long cullStamp = -1L; // no pass yet: matches no zombie's stamp (0)
   private static long cullCount;

   private static float level = 1.0F;
   private static final long[] steps = new long[512];
   private static int stepCount;
   private static final long[] intervals = new long[512];
   private static int intervalCount;
   private static final long[] recent = new long[8];
   private static int recentN;
   private static long lastFrameNs;
   private static long lastDecideNs;
   private static long climbAfterNs;
   private static long lastLogNs;
   private static double lastP50;
   private static double lastFps;
   private static int lastTarget;
   private static int lastEligible;
   private static int lastDrop1;
   private static int lastDrop2;
   private static boolean announced;

   public static boolean active() {
      return (Config.ZOMBIE_LADDER || Config.ZOMBIE_RATE_FLOOR || Config.ZOMBIE_OFFSCREEN_MIN || Config.ZOMBIE_UNSEEN_MIN || Config.ZOMBIE_TIER_LATCH || Config.DEV_LADDER_FORCE_TIER >= 0 || Config.ZOMBIE_SEPARATE_SCALE || Config.ZOMBIE_GROUP_TICK) && Overrides.enabled() && !GameServer.server && !GameClient.client;
   }

   /** pzopt.ZombieLod: zombieLadder drives the 3D-model cap (its last segment) instead of zombieLodDynamic's controller. */
   public static boolean drivesModels() {
      return Config.ZOMBIE_LADDER && Overrides.enabled() && !GameServer.server && !GameClient.client;
   }

   /** IsoWorld.sceneCullZombies: run {@link #cull} (the on-screen stamps, the ladder's drops). */
   public static boolean cullNeeded() {
      return track;
   }

   /** The classifier: stock's tiers this frame (the "zombieTiers" alternation turns them off in its off half). */
   public static boolean tiersOn() {
      return tiersFrame;
   }

   // ---- the pure parts (tests/pzopt/ZombieLadderTest) ----

   /**
    * The ladder's segments: the pressure p = (1 - level) * (maxDrop + 2) fills them in order. Segment 0: the share of the
    * off-screen zombies outside the exclusion radius that drop to their minimum tier ({@link #offShare}); segments 1..maxDrop:
    * how many of the eligible on-screen 3D zombies take at least j tiers of drop (index j); the last segment: the model cap
    * ({@link #modelLevel}).
    */
   static int[] dropCounts(float level, int eligible, int maxDrop) {
      int[] n = new int[maxDrop + 1];
      n[0] = eligible;
      float p = pressure(level, maxDrop);
      for (int j = 1; j <= maxDrop; j++) {
         float share = Math.max(0.0F, Math.min(1.0F, p - j));
         n[j] = Math.round(share * eligible);
      }
      return n;
   }

   static float pressure(float level, int maxDrop) {
      return (1.0F - Math.max(0.0F, Math.min(1.0F, level))) * (maxDrop + 2);
   }

   /** The share (0..1) of the off-screen zombies the ladder drops to their minimum tier at {@code level}. */
   static float offShare(float level, int maxDrop) {
      return Math.max(0.0F, Math.min(1.0F, pressure(level, maxDrop)));
   }

   /** The 3D-model level (pzopt.ZombieLod's 0..1) at controller level {@code level}: 1 until the drop segments are full. */
   static float modelLevel(float level, int maxDrop) {
      return Math.max(0.0F, Math.min(1.0F, 1.0F - (pressure(level, maxDrop) - (maxDrop + 1))));
   }

   /** An off-screen zombie is in the dropped share {@code permille} (0..1000): a fixed spread by id, so the set grows without churn. */
   static boolean offPicked(int id, int permille) {
      return Math.floorMod(id * 0x9E3779B1, 1000) < permille;
   }

   /**
    * Rate floor: the tiers a drawn zombie may drop at {@code fps} (the window's slow frames) and still update at least
    * {@code hz} times a second (within {@link #FLOOR_DEEPER} / {@link #FLOOR_KEEP}).
    */
   static int floorDropFor(double fps, int hz, int current, int maxDrop) {
      for (int k = maxDrop; k > 0; k--) {
         double need = hz * (k > current ? FLOOR_DEEPER : FLOOR_KEEP);
         if (fps / (1 << k) >= need) {
            return k;
         }
      }
      return 0;
   }

   /**
    * The tier (ordinal, 4 = full) the zombie gets this frame when the modes want {@code target} and it was filed under
    * {@code prev} (-1: not filed last frame). A coarser tier is taken only on the frame after an update that is also aligned
    * with the coarser tier's slot ((frame - 1) = id mod m): its next update then comes exactly m frames after the last and is
    * credited m. A finer tier is taken at once (stock does the same: the frames since the zombie's last coarse update are
    * never credited, up to m - 1 of them) unless {@code exactUp} and the zombie's minimum tier does not ask for it
    * ({@code minLv <= prev}): then on the frame after its next coarse update, so no frame is lost either.
    */
   static int latch(int prev, int target, int minLv, boolean exactUp, long frame, int id) {
      if (prev < 0 || target == prev) {
         return target;
      }
      if (target > prev) {
         if (!exactUp || minLv > prev) {
            return target;
         }
         int mp = 1 << (FULL - prev);
         return Math.floorMod(frame - 1L, (long)mp) == Math.floorMod(id, mp) ? target : prev;
      }
      int m = 1 << (FULL - target);
      return Math.floorMod(frame - 1L, (long)m) == Math.floorMod(id, m) ? target : prev;
   }

   // ---- the classifier (frame workers or the game thread) ----

   private static final UpdateSchedulerSimulationLevel[] LEVELS = UpdateSchedulerSimulationLevel.values();

   /**
    * MovingObjectUpdateScheduler.getUpdateSchedulerSimulationLevelForObject, both branches: {@code sim} is stock's answer
    * (already at least minSim); {@code drawn} the branch of a zombie that is rendered and not scene-culled, with
    * {@code distance} the nearest player's distance (stock's 42.23 rule keeps those at full above 55 fps, the off-screen
    * ones that never had a model included: their doRender stays true). The culled branch only goes through the latch
    * ({@code zombieTierLatch}).
    */
   public static UpdateSchedulerSimulationLevel adjust(IsoMovingObject o, UpdateSchedulerSimulationLevel sim, UpdateSchedulerSimulationLevel minSim, boolean drawn, float distance, long frame) {
      if (!anyFrame || !(o instanceof IsoZombie z)) {
         return sim;
      }
      int target = sim.ordinal();
      if (forceFrame) { // devLadderForceTier: every zombie at the forced tier (its minimum tier wins), through the exact latch
         target = Math.max(minSim.ordinal(), Config.DEV_LADDER_FORCE_TIER);
         int prevF = z.pzoptLadderFrame == frame - 1L ? z.pzoptLadderPrev : -1;
         return LEVELS[latch(prevF, target, minSim.ordinal(), true, frame, z.getID())];
      }
      int offTier = offTierFrame;
      if (drawn && target == FULL && distance > nearFrame && (ladderFrame || floorFrame || offFrame || unseenFrame)) {
         if (z.pzoptLadderSeen == cullStamp) { // on screen in the last cull pass: a drawn 3D zombie
            int drop = 0;
            if (ladderFrame && z.pzoptLadderStamp == cullStamp) {
               drop = z.pzoptLadderDrop;
            }
            if (floorFrame) {
               drop = ladderFrame ? Math.min(drop, floorDrop) : floorDrop;
            }
            target = Math.max(minSim.ordinal(), FULL - drop);
         } else if (unseenFrame && z.pzoptEcUnseen == EntCull.stamp()) { // zombieUnseenMin (mc-entcull): inside the screen rectangle, left without a model by the last cull pass (out of sight)
            target = Math.max(minSim.ordinal(), Config.ZOMBIE_UNSEEN_TIER);
         } else if (Config.DEV_OFFSCREEN_NOT_UNSEEN && z.pzoptEcUnseen == EntCull.stamp()) { // dev (mc-entcull): the off-screen rung without its on-screen unseen part
         } else if (offFrame || ladderFrame && offPicked(z.getID(), offPermille)) { // off screen
            target = Math.max(minSim.ordinal(), offTier);
         }
      } else if (!drawn && ladderFrame && z.pzoptLadderSeen == cullStamp && target < offTier) {
         // on screen but drawn as a flat sprite (past the 3D cap, which the ladder's last segment lowers): stock gives it its
         // minimum tier, where on 42.23 it covers about half the ground; the ladder gives it zombieOffscreenTier
         target = offTier;
      } else if (!latchFrame) {
         return sim;
      }
      int prev = z.pzoptLadderFrame == frame - 1L ? z.pzoptLadderPrev : -1;
      return LEVELS[latch(prev, target, minSim.ordinal(), latchFrame, frame, z.getID())];
   }

   // ---- the game thread ----

   /** MovingObjectUpdateScheduler.startFrame, after the frame counter moved: the controllers, the census row. */
   public static void frame(long frameCounter) {
      long now = System.nanoTime();
      long dt = lastFrameNs == 0L ? 0L : now - lastFrameNs;
      lastFrameNs = now;
      if (Config.DEV_LADDER_CENSUS) {
         row(dt);
      }
      tiersFrame = LadderAb.on(LadderAb.TIERS);
      boolean on = active();
      boolean warmup = liveEdges(now, on);
      if (!on) {
         ladderFrame = false;
         floorFrame = false;
         offFrame = false;
         unseenFrame = false;
         latchFrame = false;
         forceFrame = false;
         sepFrame = false;
         groupFrame = false;
         anyFrame = false;
         track = Config.DEV_LADDER_CENSUS;
         return;
      }
      if (!announced) {
         announced = true;
         Log.info("zombie ladder: zombieLadder=" + Config.ZOMBIE_LADDER + " targetFps=" + Config.ZOMBIE_LADDER_TARGET_FPS + " near=" + Config.ZOMBIE_LADDER_NEAR
               + " maxDrop=" + Config.ZOMBIE_LADDER_MAX_DROP + " zombieOffscreenMin=" + Config.ZOMBIE_OFFSCREEN_MIN + " offscreenTier=" + Config.ZOMBIE_OFFSCREEN_TIER + " zombieTierLatch=" + Config.ZOMBIE_TIER_LATCH + " zombieRateFloor=" + Config.ZOMBIE_RATE_FLOOR + " floorHz=" + Config.ZOMBIE_RATE_FLOOR_HZ + " min3d=" + Config.ZOMBIE_LOD_MIN_3D);
      }
      track = true;
      if (dt > 0L && dt < 1_000_000_000L) {
         if (intervalCount < intervals.length) {
            intervals[intervalCount++] = dt;
         }
         recent[recentN++ & 7] = dt;
      }
      long step = FrameCap.lastStepNs;
      if (step > 0L && stepCount < steps.length) {
         steps[stepCount++] = step;
      }
      // the floor's quick guard: the last 8 frames say a dropped zombie's update interval is past the floor by a quarter
      int fd = floorDrop;
      if (fd > 0 && recentN >= 8) {
         long sum = 0L;
         for (long r : recent) {
            sum += r;
         }
         double interval = sum / 8.0 * (1 << fd);
         if (interval > 1.25e9 / Config.ZOMBIE_RATE_FLOOR_HZ) {
            floorDrop = fd - 1;
         }
      }
      if (now - lastDecideNs >= DECIDE_NS) {
         lastDecideNs = now;
         decide(now);
      }
      ladderFrame = Config.ZOMBIE_LADDER && LadderAb.on(LadderAb.LADDER);
      floorFrame = Config.ZOMBIE_RATE_FLOOR && LadderAb.on(LadderAb.FLOOR);
      offFrame = Config.ZOMBIE_OFFSCREEN_MIN && LadderAb.on(LadderAb.OFFSCREEN);
      latchFrame = Config.ZOMBIE_TIER_LATCH && LadderAb.on(LadderAb.LATCH);
      nearFrame = Config.ZOMBIE_LADDER_NEAR;
      offTierFrame = Config.ZOMBIE_OFFSCREEN_TIER;
      maxDropFrame = Config.ZOMBIE_LADDER_MAX_DROP;
      offPermille = Math.round(offShare(level, maxDropFrame) * 1000.0F);
      forceFrame = Config.DEV_LADDER_FORCE_TIER >= 0 && LadderAb.on(LadderAb.FORCE);
      sepFrame = Config.ZOMBIE_SEPARATE_SCALE && LadderAb.on(LadderAb.SEPARATE);
      groupFrame = Config.ZOMBIE_GROUP_TICK && LadderAb.on(LadderAb.GROUP);
      unseenFrame = EntCull.unseenTierFrame();
      if (warmup) { // the first frame after the modes were all off: no tier change until a cull pass and a fill have run
         ladderFrame = floorFrame = offFrame = unseenFrame = latchFrame = forceFrame = false;
      }
      anyFrame = ladderFrame || floorFrame || offFrame || unseenFrame || latchFrame || forceFrame;
      if (now - lastLogNs >= LOG_NS) {
         lastLogNs = now;
         Log.info(describe());
      }
   }

   /**
    * The keys are live since 2026-12-06 (GtwLive): this frame's modes against the last frame's, on the game thread at
    * MovingObjectUpdateScheduler.startFrame, before any zombie is filed for the frame (the switch-over point). Returns true
    * for a warm-up frame.
    * <ul>
    * <li>every mode off -> one on: the controllers start as at boot (level 1, empty windows, no floor drop, a full decision
    * window before the first decision) and the frame is a warm-up: the cull stamps and the latch's per-zombie record were not
    * kept while everything was off, so this frame files every zombie at stock's tier while the cull and the fill record;</li>
    * <li>zombieLadder off (or on): its level goes back to 1, so its drops and its model cap end (or start) at stock;</li>
    * <li>pzopt.ZombieLod stops being active (the ladder drove it and zombieLodDynamic is off): every zombie's crossfade is
    * dropped (model alpha 1, no sprite under it), since nothing advances or ends a fade once the cull loop is stock.</li>
    * </ul>
    * One that only turns off goes back to stock at once: the frame's flags are false and adjust() returns stock's tier.
    */
   static boolean liveEdges(long now, boolean on) {
      boolean ladder = on && Config.ZOMBIE_LADDER;
      boolean warmup = false;
      if (on && !wasActive) {
         level = 1.0F;
         climbAfterNs = 0L;
         stepCount = 0;
         intervalCount = 0;
         recentN = 0;
         floorDrop = 0;
         lastDecideNs = now;
         warmup = !track; // the cull kept running while everything was off only with devLadderCensus
      } else if (ladder != wasLadder) {
         level = 1.0F;
         climbAfterNs = 0L;
         stepCount = 0;
      }
      if (on != wasActive || ladder != wasLadder) {
         announced = false; // the next active frame logs the settings
      }
      wasActive = on;
      wasLadder = ladder;
      boolean lod = ZombieLod.active();
      if (wasLod && !lod) {
         ZombieLod.dropFades();
      }
      wasLod = lod;
      return warmup;
   }

   /** tests/pzopt/GtwLiveTest: the controller state liveEdges resets ("level floorDrop steps intervals recent"). */
   static String stateForTest() {
      return level + " " + floorDrop + " " + stepCount + " " + intervalCount + " " + recentN;
   }

   /** tests/pzopt/GtwLiveTest: a controller mid-run (a lowered level, a floor drop, samples in the windows). */
   static void setStateForTest(float lv, int fd, boolean track) {
      level = lv;
      floorDrop = fd;
      stepCount = 3;
      intervalCount = 3;
      recentN = 3;
      ZombieLadder.track = track;
   }

   /** A ladder key changed while the game runs (GtwLive): the next frame logs the settings line again. */
   static void keyChanged() {
      announced = false;
   }

   private static void decide(long now) {
      if (Config.ZOMBIE_LADDER) {
         int target = FrameCap.uncappedNow() ? Config.ZOMBIE_LADDER_TARGET_FPS : FrameCap.lockNow();
         lastTarget = target;
         double p50 = 0.0;
         double p90 = 0.0;
         if (stepCount > 0) {
            java.util.Arrays.sort(steps, 0, stepCount);
            p50 = steps[(stepCount - 1) / 2];
            p90 = steps[Math.min(stepCount - 1, (int)(stepCount * 0.9))];
         }
         lastP50 = p50;
         float before = level;
         level = ZombieLod.next(level, p50, p90, target, now >= climbAfterNs);
         if (level < before) {
            climbAfterNs = now + CLIMB_HOLD_NS;
         }
      }
      stepCount = 0;
      if (intervalCount > 0) {
         java.util.Arrays.sort(intervals, 0, intervalCount);
         double slow = intervals[Math.min(intervalCount - 1, (int)(intervalCount * 0.75))]; // the window's slower frames
         lastFps = 1.0e9 / slow;
         floorDrop = floorDropFor(lastFps, Config.ZOMBIE_RATE_FLOOR_HZ, floorDrop, maxDropFrame);
      }
      intervalCount = 0;
   }

   /** pzopt.ZombieLod.update while zombieLadder drives the models: its level. */
   public static float modelLevel() {
      return modelLevel(level, maxDropFrame);
   }

   private static IsoZombie[] occ = new IsoZombie[1024];
   private static IsoZombie[] vis = new IsoZombie[1024];

   /**
    * IsoWorld.sceneCullZombies, after its loops: every zombie of the list (on screen for some player) is stamped as seen;
    * with the ladder on, the drops of this pass's drawn 3D zombies outside the exclusion radius, the list nearest first. Occluded ones (alpha and target alpha under stock's 0.25 for every player) drop first, the
    * farthest of them first, then the visible ones, farthest first.
    */
   public static void cull(List<IsoZombie> withModel) {
      long stamp = ++cullCount;
      int nOcc = 0;
      int nVis = 0;
      int n = withModel.size();
      if (occ.length < n) {
         occ = new IsoZombie[n + 256];
         vis = new IsoZombie[n + 256];
      }
      float near = nearFrame;
      for (int i = 0; i < n; i++) {
         IsoZombie z = withModel.get(i);
         z.pzoptLadderSeen = stamp;
         if (!ladderFrame || z.isSceneCulled() || z.ghost) {
            continue;
         }
         float dist = 1.0E8F;
         float alpha = 0.0F;
         float targetAlpha = 0.0F;
         for (int p = 0; p < IsoPlayer.numPlayers; p++) {
            IsoPlayer pl = IsoPlayer.players[p];
            if (pl != null) {
               dist = Math.min(dist, z.DistTo(pl));
               alpha = Math.max(alpha, z.getAlpha(p));
               targetAlpha = Math.max(targetAlpha, z.getTargetAlpha(p));
            }
         }
         z.pzoptLadderDrop = 0;
         z.pzoptLadderStamp = stamp;
         if (dist <= near) {
            continue;
         }
         if (alpha < 0.25F && targetAlpha < 0.25F) {
            occ[nOcc++] = z;
         } else {
            vis[nVis++] = z;
         }
      }
      int eligible = nOcc + nVis;
      if (!ladderFrame) {
         cullStamp = stamp;
         return;
      }
      int[] counts = dropCounts(level, eligible, maxDropFrame);
      int r = 0;
      for (int i = nOcc - 1; i >= 0; i--, r++) {
         occ[i].pzoptLadderDrop = dropAt(r, counts);
         occ[i] = null;
      }
      for (int i = nVis - 1; i >= 0; i--, r++) {
         vis[i].pzoptLadderDrop = dropAt(r, counts);
         vis[i] = null;
      }
      lastEligible = eligible;
      lastDrop1 = counts.length > 1 ? counts[1] : 0;
      lastDrop2 = counts.length > 2 ? counts[2] : 0;
      cullStamp = stamp;
   }

   static byte dropAt(int rank, int[] counts) {
      int d = 0;
      for (int j = 1; j < counts.length; j++) {
         if (rank < counts[j]) {
            d = j;
         }
      }
      return (byte)d;
   }

   // ---- the census (devLadderCensus) and the record the latch reads ----

   static final int CLASSES = 4;
   private static final long[] CNT = new long[CLASSES * 5]; // class * 5 + tier ordinal: zombies filed (class 0 on screen 3D, 1 on screen sprite = scene-culled, 2 off screen not culled, 3 off screen culled)
   private static final long[] UPD = new long[CLASSES * 5]; // of those, due this frame
   private static final long[] UPD_NS = new long[5]; // the bucket's update loop, by tier ordinal
   private static final long[] POST_NS = new long[5]; // the bucket's postupdate loop
   private static final long[] CREDIT = new long[5]; // frames credited (the frame mod) at updates with a known previous update
   private static final long[] ELAPSED = new long[5]; // frames elapsed since that previous update
   private static final long[] FAST = new long[5]; // updates credited more than elapsed
   private static final long[] SLOW = new long[5]; // updates credited less than elapsed
   // speed over ground: the movement between two updates of a zombie (the later one's position less the earlier one's, read
   // at the fills: what the earlier update moved) and the wall time between them, credited to the alternation phase, class
   // and tier of the EARLIER update (key phase * 20 + class * 5 + tier, phase = group 1 on + 2 * group 2 on); a step over 3 tiles is a teleport, left out
   private static final double[] SPD_D = new double[80];
   private static final long[] SPD_T = new long[80];
   // the same over the samples where the zombie moved faster than 0.15 tiles a second: its walking speed, apart from how
   // much of the time it walks
   private static final double[] SPD_DM = new double[80];
   // per state: [phase4 * 40 + state * 5 + tier], state = idle, walktoward, pathfind, lunge, attack, turnalerted, thump, other
   private static final double[] ST_D = new double[160];
   private static final long[] ST_T = new long[160];
   // PathFindBehavior2 (frame workers too): steps cut at a path node, the remainder lost, all path steps, their distance; by tier
   private static final java.util.concurrent.atomic.AtomicLongArray CUT = new java.util.concurrent.atomic.AtomicLongArray(20);
   // the same per-state table over steady windows only (tier unchanged from 32 frames before the window to its end)
   private static final double[] STS_D = new double[160];
   private static final long[] STS_T = new long[160];
   // separation (IsoMovingObject.separate), by the tier of the zombie stepping out: pushes, push distance (milli-tiles)
   private static final java.util.concurrent.atomic.AtomicLongArray SEP = new java.util.concurrent.atomic.AtomicLongArray(10);
   // ZombieGroupManager.update: gate passes by tier, and of them zombieGroupTick's catch-ups
   private static final java.util.concurrent.atomic.AtomicLongArray GRP = new java.util.concurrent.atomic.AtomicLongArray(10);
   private static final StringBuilder TR = new StringBuilder();
   private static java.io.Writer trOut;
   private static final zombie.iso.Vector2 TR_V = new zombie.iso.Vector2();
   private static final long[] SPD_TM = new long[80];
   private static long frameStartNs;
   /** the update interval of on-screen 3D zombies (wall time since their previous update), counts at most 8.3, 12.5, 16.7, 20, 25, 33.3 ms and above */
   static final long[] IV_EDGES_US = {8_333L, 12_500L, 16_667L, 20_000L, 25_000L, 33_333L};
   private static final long[] IV = new long[7];
   private static int curPhase;
   private static long teleports;
   private static int lastPhase;

   /** The scheduler's fill (game thread, every object, in the set's order): what the latch reads next frame, the census. */
   public static void fill(IsoMovingObject o, UpdateSchedulerSimulationLevel sim, long frame) {
      if (EntCull.CENSUS && o instanceof IsoZombie ecZombie) { // devEntCullCensus (mc-entcull): the tier and the update frame
         EntCull.filed(ecZombie, sim.ordinal(), frame);
      }
      if (!track || !(o instanceof IsoZombie z)) {
         return;
      }
      int lv = sim.ordinal();
      long oldTierFrame = z.pzoptLadderTierFrame;
      if (z.pzoptLadderPrev != lv || z.pzoptLadderFrame != frame - 1L) {
         z.pzoptLadderTierFrame = frame; // census: the frame this zombie's tier last changed (or it was first filed)
      }
      z.pzoptLadderPrev = (byte)lv;
      z.pzoptLadderFrame = frame;
      if (!Config.DEV_LADDER_CENSUS) {
         return;
      }
      int m = 1 << (FULL - lv);
      boolean due = Math.floorMod(z.getID(), m) == (int)(frame % m);
      int cls = (z.pzoptLadderSeen == cullStamp ? 0 : 2) + (z.isSceneCulled() ? 1 : 0);
      CNT[cls * 5 + lv]++;
      if (due) {
         UPD[cls * 5 + lv]++;
         long last = z.pzoptLadderLastUpd;
         if (last > 0L && frame - last <= 64L) {
            long gap = frame - last;
            CREDIT[lv] += m;
            ELAPSED[lv] += gap;
            if (m > gap) {
               FAST[lv]++;
            } else if (m < gap) {
               SLOW[lv]++;
            }
            long t = frameStartNs - z.pzoptLadderLastNs;
            if (cls == 0 && t > 0L && t < 1_000_000_000L) {
               int b = 0;
               while (b < IV_EDGES_US.length && t > IV_EDGES_US[b] * 1000L) {
                  b++;
               }
               IV[b]++;
            }
         }
         if (Config.DEV_LADDER_TRACE_MOD > 0 && Math.floorMod(z.getID(), Config.DEV_LADDER_TRACE_MOD) == 0) {
            trace(z, frame, m);
         }
         z.pzoptLadderLastNs = frameStartNs;
         z.pzoptLadderLastUpd = frame;
      }
      // speed over ground: every zombie sampled at the same cadence, its 1/16 slot (every 16th frame), whatever its tier, so
      // a full-rate zombie's per-frame jitter is smoothed exactly like a 1/16 one's; the movement between two samples is
      // credited to the phase, class and tier the zombie had at the first
      if (Math.floorMod(z.getID(), 16) == (int)(frame % 16L)) {
         float x = z.getX();
         float y = z.getY();
         long t = frameStartNs - z.pzoptLadderSampleNs;
         if (z.pzoptLadderSampleNs > 0L && t > 0L && t < 1_000_000_000L) {
            float dx = x - z.pzoptLadderX;
            float dy = y - z.pzoptLadderY;
            double d = Math.sqrt(dx * dx + dy * dy);
            if (d > 3.0) {
               teleports++;
            } else {
               int k = z.pzoptLadderLastKey;
               SPD_D[k] += d;
               SPD_T[k] += t;
               int sk = (k / 20) * 40 + z.pzoptLadderState * 5 + (k % 5);
               ST_D[sk] += d;
               ST_T[sk] += t;
               if (z.pzoptLadderSteady && oldTierFrame <= z.pzoptLadderSampleFrame) { // the tier held from 32 frames before the window to its end
                  STS_D[sk] += d;
                  STS_T[sk] += t;
               }
               if (d * 1.0e9 > 0.15 * t) {
                  SPD_DM[k] += d;
                  SPD_TM[k] += t;
               }
            }
         }
         z.pzoptLadderSampleNs = frameStartNs;
         z.pzoptLadderSampleFrame = frame;
         z.pzoptLadderSteady = frame - z.pzoptLadderTierFrame >= 32L;
         z.pzoptLadderState = (byte)stateIndex(z);
         z.pzoptLadderLastKey = (byte)(curPhase * 20 + cls * 5 + lv);
         z.pzoptLadderX = x;
         z.pzoptLadderY = y;
      }
   }

   /** The scheduler's bucket loops: a timer start (0 without the census). */
   public static long t0() {
      return Config.DEV_LADDER_CENSUS ? System.nanoTime() : 0L;
   }

   /** The scheduler's bucket loops: bucket {@code order} (its update order index, 0 = full) took the time since t. */
   public static void bucketDone(boolean post, int order, long t) {
      if (t != 0L && order >= 0 && order < 5) {
         (post ? POST_NS : UPD_NS)[FULL - order] += System.nanoTime() - t;
      }
   }

   private static java.io.Writer out;
   private static final StringBuilder SB = new StringBuilder(1 << 16);
   private static long lastFlushMs;

   private static void row(long dt) {
      long now = System.currentTimeMillis();
      if (dt > 0L && zombie.iso.IsoWorld.instance != null && zombie.iso.IsoWorld.instance.currentCell != null) {
         SB.append(now).append(' ').append(lastPhase).append(' ').append(dt).append(' ').append(FrameCap.lastStepNs).append(' ')
               .append(Math.round(level * 1000.0F)).append(' ').append(floorDrop);
         for (long v : CNT) {
            SB.append(' ').append(v);
         }
         for (long v : UPD) {
            SB.append(' ').append(v);
         }
         for (long v : UPD_NS) {
            SB.append(' ').append(v);
         }
         for (long v : POST_NS) {
            SB.append(' ').append(v);
         }
         for (long v : CREDIT) {
            SB.append(' ').append(v);
         }
         for (long v : ELAPSED) {
            SB.append(' ').append(v);
         }
         for (long v : FAST) {
            SB.append(' ').append(v);
         }
         for (long v : SLOW) {
            SB.append(' ').append(v);
         }
         for (double v : SPD_D) {
            SB.append(' ').append(Math.round(v * 1000.0));
         }
         for (long v : SPD_T) {
            SB.append(' ').append(v / 1000L);
         }
         for (long v : IV) {
            SB.append(' ').append(v);
         }
         SB.append(' ').append(teleports);
         for (double v : SPD_DM) {
            SB.append(' ').append(Math.round(v * 1000.0));
         }
         for (long v : SPD_TM) {
            SB.append(' ').append(v / 1000L);
         }
         for (double v : ST_D) {
            SB.append(' ').append(Math.round(v * 1000.0));
         }
         for (long v : ST_T) {
            SB.append(' ').append(v / 1000L);
         }
         for (int i = 0; i < 20; i++) {
            SB.append(' ').append(CUT.getAndSet(i, 0L));
         }
         for (double v : STS_D) {
            SB.append(' ').append(Math.round(v * 1000.0));
         }
         for (long v : STS_T) {
            SB.append(' ').append(v / 1000L);
         }
         for (int i = 0; i < 10; i++) {
            SB.append(' ').append(SEP.getAndSet(i, 0L));
         }
         for (int i = 0; i < 10; i++) {
            SB.append(' ').append(GRP.getAndSet(i, 0L));
         }
         SB.append('\n');
         if (now - lastFlushMs > 2000L || SB.length() > 60000) {
            lastFlushMs = now;
            flush();
         }
      }
      java.util.Arrays.fill(CNT, 0L);
      java.util.Arrays.fill(UPD, 0L);
      java.util.Arrays.fill(UPD_NS, 0L);
      java.util.Arrays.fill(POST_NS, 0L);
      java.util.Arrays.fill(CREDIT, 0L);
      java.util.Arrays.fill(ELAPSED, 0L);
      java.util.Arrays.fill(FAST, 0L);
      java.util.Arrays.fill(SLOW, 0L);
      java.util.Arrays.fill(SPD_D, 0.0);
      java.util.Arrays.fill(SPD_T, 0L);
      java.util.Arrays.fill(SPD_DM, 0.0);
      java.util.Arrays.fill(SPD_TM, 0L);
      java.util.Arrays.fill(ST_D, 0.0);
      java.util.Arrays.fill(ST_T, 0L);
      java.util.Arrays.fill(STS_D, 0.0);
      java.util.Arrays.fill(STS_T, 0L);
      java.util.Arrays.fill(IV, 0L);
      teleports = 0L;
      lastPhase = (GtAb.offPhase1() ? 0 : 1) + (GtAb.offPhase2() ? 0 : 2);
      curPhase = (GtAb.offPhase1() ? 0 : 1) + (GtAb.offPhase2() ? 0 : 2);
      frameStartNs = System.nanoTime();
   }

   private static void flush() {
      try {
         if (out == null) {
            java.io.File f = new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-ladder.out");
            out = new java.io.BufferedWriter(new java.io.FileWriter(f));
            out.write("# epoch_ms phase dt_ns step_ns level_milli floor_drop cnt[class*5+tier] x20 upd x20 upd_ns[tier] x5 post_ns x5 credit x5 elapsed x5 fast x5 slow x5 speed_dist_milli[(phase1 + 2 * phase2)*20+class*5+tier] x80 speed_time_us x80 interval_hist_onscreen3d x7 (<=8.3 12.5 16.7 20 25 33.3 >33.3 ms) teleports moving_dist_milli x80 moving_time_us x80 (samples faster than 0.15 tiles/s) state_dist_milli[phase4*40+state*5+tier] x160 state_time_us x160 pathcut[cuts x5, lost_milli x5, steps x5, step_milli x5] steady_state_dist_milli x160 steady_state_time_us x160 separate[pushes x5, push_milli x5] group[gate passes x5, of them catch-ups x5]"
                  + " (class 0 on screen 3D, 1 on screen sprite (scene-culled), 2 off screen, 3 off screen scene-culled; tier 0 = 1/16 .. 4 = full; keys " + Config.DEV_GT_ALTERNATE_KEYS + " every " + Config.DEV_GT_ALTERNATE + " ms)\n");
         }
         out.write(SB.toString());
         out.flush();
         if (TR.length() > 0) {
            if (trOut == null) {
               trOut = new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-ladder-trace.out")));
               trOut.write("# epoch_ms frame id gap m m_prev state moved_prev deferred_prev path_ask_prev path_cut_prev sep_prev deferred_now x y (one line per update of a traced zombie, read before it; *_prev = its previous update: moved = position change over it, deferred = the animation movement it consumed, path_ask / path_cut = PathFindBehavior2's step and what a path node cut off, sep = its separation push)\n");
            }
            trOut.write(TR.toString());
            trOut.flush();
            TR.setLength(0);
         }
      } catch (java.io.IOException e) {
         Log.warn("zombie ladder: " + e);
      }
      SB.setLength(0);
   }

   public static String describe() {
      return String.format(java.util.Locale.ROOT,
            "zombie ladder: level %.2f (median step %.2f ms, target %d fps), off-screen share %.2f, eligible on screen %d, 1+ tier down %d, 2 tiers down %d, model level %.2f; rate floor drop %d (slow-frame fps %.0f, floor %d Hz)",
            level, lastP50 / 1.0e6, lastTarget, offPermille / 1000.0F, lastEligible, lastDrop1, lastDrop2, modelLevel(), floorDrop, lastFps, Config.ZOMBIE_RATE_FLOOR_HZ);
   }

   private static int stateIndex(IsoZombie z) {
      zombie.ai.State st = z.getCurrentState();
      if (st == zombie.ai.states.ZombieIdleState.instance()) {
         return 0;
      }
      if (st == zombie.ai.states.WalkTowardState.instance()) {
         return 1;
      }
      if (st == zombie.ai.states.PathFindState.instance()) {
         return 2;
      }
      if (st == zombie.ai.states.LungeState.instance()) {
         return 3;
      }
      if (st == zombie.ai.states.AttackState.instance()) {
         return 4;
      }
      if (st == zombie.ai.states.ZombieTurnAlerted.instance()) {
         return 5;
      }
      if (st == zombie.ai.states.ThumpState.instance()) {
         return 6;
      }
      return 7;
   }

   /**
    * PathFindBehavior2's path-following step (any thread): {@code step} the distance the animation's deferred movement
    * asked for, {@code lost} what was cut off at the next path node (0 when not cut); {@code m} the per-object multiplier.
    */
   public static void pathStep(IsoZombie z, float m, float step, float lost) {
      if (!Config.DEV_LADDER_CENSUS) {
         return;
      }
      z.pzoptLadderAsk += step;
      z.pzoptLadderCut += lost;
      int lv = m >= 15.5F ? 0 : m >= 7.5F ? 1 : m >= 3.5F ? 2 : m >= 1.5F ? 3 : 4;
      if (lost > 0.0F) {
         CUT.incrementAndGet(lv);
         CUT.addAndGet(5 + lv, Math.round(lost * 1000.0F));
      }
      CUT.incrementAndGet(10 + lv);
      CUT.addAndGet(15 + lv, Math.round(step * 1000.0F));
   }

   private static void trace(IsoZombie z, long frame, int m) {
      float x = z.getX();
      float y = z.getY();
      float moved = 0.0F;
      if (z.pzoptLadderTraceFrame > 0L) {
         float dx = x - z.pzoptLadderTx;
         float dy = y - z.pzoptLadderTy;
         moved = (float)Math.sqrt(dx * dx + dy * dy);
      }
      float def = z.getDeferredMovement(TR_V).getLength();
      if (TR.length() < 4_000_000) {
         TR.append(System.currentTimeMillis()).append(' ').append(frame).append(' ').append(z.getID()).append(' ')
               .append(z.pzoptLadderTraceFrame > 0L ? frame - z.pzoptLadderTraceFrame : 0L).append(' ').append(m).append(' ').append(z.pzoptLadderTraceM)
               .append(' ').append(stateIndex(z)).append(' ').append(moved).append(' ').append(z.pzoptLadderDefPrev).append(' ').append(z.pzoptLadderAsk)
               .append(' ').append(z.pzoptLadderCut).append(' ').append(z.pzoptLadderSep).append(' ').append(def).append(' ').append(x).append(' ').append(y).append('\n');
      }
      z.pzoptLadderTraceFrame = frame;
      z.pzoptLadderTraceM = (byte)m;
      z.pzoptLadderTx = x;
      z.pzoptLadderTy = y;
      z.pzoptLadderDefPrev = def;
      z.pzoptLadderAsk = 0.0F;
      z.pzoptLadderCut = 0.0F;
      z.pzoptLadderSep = 0.0F;
   }

   /**
    * {@code IsoMovingObject.separate} (any thread): how far a character steps out of an overlap of {@code overlap} (negative)
    * with another one. Stock: 1/8 of it per update. With zombieSeparateScale a zombie updated every m frames (its
    * per-object multiplier) takes 1-(7/8)^m, what m full-rate updates take of an overlap with a character that holds still;
    * single player only.
    */
   /** The share of an overlap with a character that holds still that m full-rate separation steps (1/8 each) remove. */
   static float separateShare(float m) {
      return (float)(1.0 - Math.pow(0.875, m));
   }

   public static float separatePush(zombie.iso.IsoMovingObject o, float overlap) {
      float f = 0.125F;
      if (o instanceof IsoZombie z) {
         float m = z.getCurrentSimulationLevel().getFrameMod(); // the tier it is updated at (separateParallel computes on the workers before the bucket loop, outside the bucket's multiplier)
         if (sepFrame && m > 1.0F && !GameServer.server && !GameClient.client) {
            f = separateShare(m);
         }
         if (Config.DEV_LADDER_CENSUS) {
            float push = Math.abs(overlap * f);
            int lv = m >= 15.5F ? 0 : m >= 7.5F ? 1 : m >= 3.5F ? 2 : m >= 1.5F ? 3 : 4;
            SEP.incrementAndGet(lv);
            SEP.addAndGet(5 + lv, Math.round(push * 1000.0F));
            z.pzoptLadderSep += push;
         }
      }
      return overlap * f;
   }

   /** ZombieGroupManager.preupdate (game thread): its once-a-second tick is 0 this frame. */
   public static void groupTick() {
      groupTickFrame = FrameTick.frame();
      groupTicks++;
   }

   /**
    * ZombieGroupManager.update (any thread), on a frame whose tick is not 0: with zombieGroupTick, true when this zombie,
    * updated every m frames, has not had the latest tick and it fell in the m frames this update covers (a full-rate
    * zombie would have been updated on it). Single player only.
    */
   public static boolean groupCatchUp(IsoZombie z) {
      if (!groupFrame || GameServer.server || GameClient.client) {
         return false;
      }
      int m = z.getCurrentSimulationLevel().getFrameMod();
      if (m <= 1 || z.pzoptGroupTick == groupTicks || FrameTick.frame() - groupTickFrame >= m) {
         return false;
      }
      if (Config.DEV_LADDER_CENSUS) {
         int lv = levelOf(m);
         GRP.incrementAndGet(5 + lv);
      }
      return true;
   }

   /** ZombieGroupManager.update (any thread): the zombie passed the tick gate. */
   public static void groupPassed(IsoZombie z) {
      z.pzoptGroupTick = groupTicks;
      if (Config.DEV_LADDER_CENSUS) {
         GRP.incrementAndGet(levelOf(z.getCurrentSimulationLevel().getFrameMod()));
      }
   }

   private static int levelOf(float m) {
      return m >= 15.5F ? 0 : m >= 7.5F ? 1 : m >= 3.5F ? 2 : m >= 1.5F ? 3 : 4;
   }
}
