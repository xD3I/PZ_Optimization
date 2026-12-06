package pzopt;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;
import zombie.MovingObjectUpdateScheduler;
import zombie.ai.states.FakeDeadZombieState;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.LightingJNI;
import zombie.iso.fboRenderChunk.FBORenderShadows;
import zombie.iso.objects.IsoDeadBody;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.vehicles.BaseVehicle;

/**
 * Characters that are on screen but out of the player's sight (mc-entcull, 2026-12-05; the EntityCulling mod's idea
 * applied to the game). Everything here is off by default.
 *
 * <p>What stock already does: {@code IsoWorld.sceneCullZombies} gives a zombie a 3D model only when it is inside the
 * screen rectangle and (its alpha is not 0, or its square could be seen, or its head's square could be). A zombie without
 * a model runs the non-visual animation update (no bone math), is drawn as nothing (alpha 0) and casts no shadow. What is
 * left for an unseen zombie on screen: its full update tier (42.23 keeps a never-modelled zombie at the full tier above
 * 55 fps), its visit by the moving-objects draw loop, and, for the ones that keep a model while unseen (in a square that
 * could be seen, behind the player's back), the bone math.
 *
 * <ul>
 * <li>{@code unseenNoDraw}: {@code CharDraw}'s walk leaves a zombie whose draw is a no-op (alpha and target alpha 0, not
 * fake dead, no corpse texture to drop) out of the on-screen list, so the per-object loop never visits it.
 * {@code devUnseenNoDrawCheck} runs the stock per-object path for every left-out zombie after the loop and counts the
 * ones that write a sprite-list entry, add a shadow or change their alpha (0 = exact).</li>
 * <li>{@code unseenNoBones}: a zombie that keeps its model while every player's alpha and target alpha for it are 0 takes
 * the non-visual animation update (track tick, angles, deferred movement: what stock runs for a zombie without a model)
 * instead of the full bone math; the frame its target alpha rises the full update runs again. Bone readers of a player
 * left stale are counted ({@link #staleRead}).</li>
 * <li>{@code zombieUnseenMin}: an on-screen zombie the cull pass left without a model (out of sight) and farther than
 * {@code zombieLadderNear} from every player updates at {@code zombieUnseenTier} (1/4 by default) through
 * {@code ZombieLadder}'s exact latch: the on-screen part of gtw-ladder's off-screen rung, as its own key. A behaviour
 * change.</li>
 * <li>{@code devEntCullCensus}: per cull pass the zombies by class (seen / kept but alpha 0 / unseen on screen / off
 * screen) with model, tier, distance; how long an unseen stretch lasts; how old a zombie's last update is when it comes
 * into sight; the on-screen vehicles and animals by alpha; corpse shadows by alpha; the per-frame translucent squares and
 * world-item squares by sight. Rows in {@code pzopt-entcull.out}, a summary in {@code ent_cull=} of pzopt-bench.out.</li>
 * </ul>
 */
public final class EntCull {
   private EntCull() {
   }

   public static final boolean CENSUS = Config.DEV_ENT_CULL_CENSUS;
   /** IsoWorld.sceneCullZombies calls the per-zombie hook (a static final: folded away when every key is off). */
   public static final boolean TIMING = Config.DEV_ENT_CULL_TIMING;
   /** The pass marks the on-screen unseen zombies (zombieUnseenMin, its split measurement, the census). */
   static final boolean MARK = CENSUS || Config.ZOMBIE_UNSEEN_MIN || Config.DEV_OFFSCREEN_NOT_UNSEEN;
   public static final boolean TRACK = MARK || TIMING;
   public static final boolean NO_DRAW = Config.UNSEEN_NO_DRAW;
   public static final boolean NO_DRAW_CHECK = Config.UNSEEN_NO_DRAW && Config.DEV_UNSEEN_NO_DRAW_CHECK;
   public static final boolean NO_BONES = Config.UNSEEN_NO_BONES;

   // ---- the cull pass (game thread) ----

   private static volatile long stamp = 1L; // 0 = a zombie never marked

   /** The cull pass whose marks are current ({@code IsoZombie.pzoptEcUnseen} equal to it: on screen and out of sight in that pass). */
   public static long stamp() {
      return stamp;
   }

   /** IsoWorld.sceneCullZombies, before its first loop. */
   public static void cullBegin() {
      if (!Overrides.enabled()) {
         return;
      }
      stamp++;
      if (TIMING) {
         cullT0 = System.nanoTime();
      }
      if (CENSUS) {
         passNs = System.nanoTime();
         schedFrame = MovingObjectUpdateScheduler.instance.getFrameCounter();
      }
   }

   /** The screen rectangle test of sceneCullZombies (100 px of margin), for any player. */
   static boolean inRect(IsoZombie z) {
      if (z.getCurrentSquare() == null) {
         return false;
      }
      for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
         if (IsoPlayer.players[pn] == null) {
            continue;
         }
         float sx = z.getScreenProperX(pn);
         float sy = z.getScreenProperY(pn);
         if (!(sx < -100.0F) && !(sy < -100.0F) && !(sx > Core.getInstance().getOffscreenWidth(pn) + 100) && !(sy > Core.getInstance().getOffscreenHeight(pn) + 100)) {
            return true;
         }
      }
      return false;
   }

   static boolean alphaZeroAll(IsoMovingObject o) {
      for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
         if (IsoPlayer.players[pn] != null && !o.isAlphaAndTargetZero(pn)) {
            return false;
         }
      }
      return true;
   }

   /** IsoWorld.sceneCullZombies, per zombie, with the pass's decision (in the model list or not). */
   public static void culled(IsoZombie z, boolean withModel) {
      if (!MARK || !Overrides.enabled()) {
         return;
      }
      boolean rect = false;
      if (!withModel) {
         rect = inRect(z) && z.getCurrentState() != FakeDeadZombieState.instance(); // a fake-dead zombie loses its model whether seen or not
         if (rect) {
            z.pzoptEcUnseen = stamp;
         }
      }
      if (CENSUS) {
         census(z, withModel, rect);
      }
   }

   private static long cullT0, cullT1, cullLoopNs, cullPassNs, cullTimed;
   private static final LongAdder boneNs = new LongAdder(), boneN = new LongAdder();

   /** AnimationPlayer.pzoptRunDeferred (devEntCullTiming, a frame worker): one character's deferred bone math took ns. */
   public static void boneNs(long ns) {
      boneNs.add(ns);
      boneN.increment();
   }

   /** IsoWorld.sceneCullZombies, after the per-zombie loop (before the sort): devEntCullTiming. */
   public static void loopEnd() {
      if (TIMING && cullT0 != 0L) {
         cullT1 = System.nanoTime();
      }
   }

   /** IsoWorld.sceneCullZombies, after its loops. */
   public static void cullEnd() {
      if (TIMING && cullT0 != 0L && cullT1 != 0L) {
         long now = System.nanoTime();
         cullLoopNs += cullT1 - cullT0;
         cullPassNs += now - cullT0;
         cullTimed++;
         cullT0 = 0L;
         cullT1 = 0L;
      }
      if (CENSUS && Overrides.enabled()) {
         passes++;
         rowPasses++;
         if (rowPasses >= 30) {
            row();
         }
      }
   }

   // ---- zombieUnseenMin (pzopt.ZombieLadder.adjust, frame workers) ----

   /** This frame the on-screen unseen zombies take zombieUnseenTier (latched by ZombieLadder.frame). */
   static boolean unseenTierFrame() {
      return Config.ZOMBIE_UNSEEN_MIN && EntCullAb.on(EntCullAb.UNSEEN_MIN);
   }

   // ---- unseenNoDraw (pzopt.CharDraw) ----

   /** Game thread, CharDraw.walk: this pass's walk may leave the no-op zombies out. */
   static boolean noDrawFrame(boolean stockOnly, boolean alphaForced) {
      return NO_DRAW && !stockOnly && !alphaForced && EntCullAb.on(EntCullAb.NO_DRAW) && !Config.SSR && !Config.SUN_SHADOWS && !ExtractCheck.armed()
         && !GameServer.server;
   }

   public static final LongAdder walkZombies = new LongAdder(), walkLeftOut = new LongAdder();
   private static long checkFrames, checked, checkDiffs, checkEntryDiffs, checkShadowDiffs, checkAlphaDiffs;
   private static int checkE0, checkS0;
   private static float checkA0, checkT0;

   /** FBORenderCell.renderMovingObjects (devUnseenNoDrawCheck): before the stock per-object path of a left-out zombie. */
   public static void checkBefore(IsoZombie z) {
      checkE0 = SpriteRenderer.instance.states.getPopulatingActiveState().numSprites;
      checkS0 = FBORenderShadows.getInstance().pzoptCount();
      int pn = IsoCamera.frameState.playerIndex;
      checkA0 = z.getAlpha(pn);
      checkT0 = z.getTargetAlpha(pn);
   }

   /** ... and after it: anything it wrote is a difference. */
   public static void checkAfter(IsoZombie z) {
      checked++;
      int pn = IsoCamera.frameState.playerIndex;
      boolean e = SpriteRenderer.instance.states.getPopulatingActiveState().numSprites != checkE0;
      boolean s = FBORenderShadows.getInstance().pzoptCount() != checkS0;
      boolean a = z.getAlpha(pn) != checkA0 || z.getTargetAlpha(pn) != checkT0;
      if (e || s || a) {
         checkDiffs++;
         if (e) {
            checkEntryDiffs++;
         }
         if (s) {
            checkShadowDiffs++;
         }
         if (a) {
            checkAlphaDiffs++;
         }
         if (checkDiffs <= 12) {
            Log.info("unseenNoDraw check: a left-out zombie drew: entries " + e + " shadow " + s + " alpha " + checkA0 + "/" + checkT0 + " -> " + z.getAlpha(pn) + "/" + z.getTargetAlpha(pn)
               + " state " + z.getCurrentState() + " model " + z.hasActiveModel() + " culled " + z.isSceneCulled());
         }
      }
   }

   public static void checkFrame() {
      checkFrames++;
   }

   // ---- unseenNoBones (IsoGameCharacter's model update, game thread or a frame worker) ----

   public static final LongAdder bonesSkipped = new LongAdder(), bonesRun = new LongAdder(), staleReads = new LongAdder();
   private static final java.util.concurrent.atomic.AtomicInteger staleLogged = new java.util.concurrent.atomic.AtomicInteger();

   /**
    * True when this character's model update may take the non-visual path this frame: a zombie no player sees (alpha and
    * target alpha 0 for every player, the camera on the player so nothing forces the alpha at the draw) whose bone math
    * {@code AnimBatch} would have batched (no ragdoll, no recorder, no parent player) and that nothing grapples.
    */
   public static boolean noBones(IsoGameCharacter chr, AnimationPlayer player) {
      if (!NO_BONES || chr.getClass() != IsoZombie.class) {
         return false;
      }
      if (!EntCullAb.on(EntCullAb.NO_BONES) || !Overrides.enabled() || GameServer.server || GameClient.client) {
         return false;
      }
      IsoZombie z = (IsoZombie)chr;
      if (!alphaZeroAll(z) || IsoCamera.getCameraCharacter() != IsoPlayer.getInstance() || !player.pzoptBatchable() || z.isBeingGrappled() || z.isGrappling()
         || z.getReanimatedPlayer() != null || z.getCurrentState() == FakeDeadZombieState.instance()) {
         bonesRun.increment();
         return false;
      }
      bonesSkipped.increment();
      return true;
   }

   /** Skipped model updates: the first of an unseen stretch, and the ones after it. Refreshes: by a bone reader (draw / other), before a full update. */
   public static final LongAdder skipStarts = new LongAdder(), skipRun = new LongAdder(), readsDraw = new LongAdder(), readsOther = new LongAdder();

   /**
    * AnimationPlayer's bone readers: this player's bones were left stale by unseenNoBones and something reads them. The
    * player computes the pose of its tracks as they stand now (AnimationPlayer.pzoptEcRefresh), so the reader gets what the
    * skipped update would have written. Reads are counted by thread: the draw preparation (pzopt-chardraw, the game thread's
    * render phase is not told apart) and any other; the first twelve stacks of each kind are logged.
    */
   public static void staleRead(AnimationPlayer player) {
      if (player.pzoptEcRefreshing()) {
         return; // the refresh's own reads
      }
      IsoGameCharacter chr = player.getIsoGameCharacter();
      if (chr == null || !chr.hasActiveModel()) {
         return; // without a model the bones are stale in stock too
      }
      staleReads.increment();
      boolean draw = Thread.currentThread().getName().startsWith("pzopt-chardraw");
      (draw ? readsDraw : readsOther).increment();
      if ((draw ? staleLogged : staleLoggedOther).getAndIncrement() < 12) {
         Log.info("unseenNoBones: a stale bone read on " + Thread.currentThread().getName() + " alpha " + chr.getAlpha(0) + "/" + chr.getTargetAlpha(0) + " from "
            + java.util.Arrays.toString(java.util.Arrays.copyOfRange(Thread.currentThread().getStackTrace(), 2, 12)));
      }
      player.pzoptEcRefresh();
   }

   private static final java.util.concurrent.atomic.AtomicInteger staleLoggedOther = new java.util.concurrent.atomic.AtomicInteger();

   // ---- the census (devEntCullCensus) ----

   static final int SEEN = 0, BLIND = 1, UNSEEN = 2, OFF = 3, CLASSES = 4;
   private static final String[] CLASS_NAMES = {"seen", "kept-alpha0", "unseen-on-screen", "off-screen"};
   // per class: zombies, with a model, scene-culled, within zombieLadderNear, alpha and target 0, tier 1/16 .. full, tier unknown
   static final int F_N = 0, F_MODEL = 1, F_CULLED = 2, F_NEAR = 3, F_A0 = 4, F_TIER = 5, F_TIER_UNKNOWN = 10, FIELDS = 11;
   private static final long[] CNT = new long[CLASSES * FIELDS]; // the current row
   private static final long[] TOT = new long[CLASSES * FIELDS]; // the run
   static final long[] DUR_EDGES_MS = {100L, 300L, 1000L, 3000L, 10000L};
   // an unseen stretch that ended (alpha or target above 0 again), by the class the zombie had in the pass before and its length
   private static final long[] UNSEEN_DUR = new long[CLASSES * 6];
   private static final long[] SEEN_DUR = new long[6]; // a seen stretch that ended, by length
   // coming into sight: scheduler frames since the zombie's last update (0, 1, 2-3, 4-7, 8-15, 16+), by the class before
   private static final long[] STALE = new long[CLASSES * 6];
   private static final long[] STALE_TIER = new long[CLASSES * 6]; // ... and the tier it was filed under (0 = 1/16 .. 4 = full, 5 unknown)
   private static long passes, rowPasses, passNs, schedFrame, firstSights;
   // on-screen list of the draw walk (CharDraw), per render pass
   private static long listPasses, listZombies, listZombiesA0, listVehicles, listVehiclesA0, listAnimals, listAnimalsA0, listOther;
   // corpse shadows per frame
   private static long corpseShadows, corpseShadowsZero;
   // per-frame translucent squares and world-item squares by sight (bit 1 can see, bit 2 could see, bit 0 seen): index 0 can see, 1 could see, 2 seen before, 3 never
   private static final AtomicLongArray SQ = new AtomicLongArray(8);

   static int durBucket(long ms) {
      int b = 0;
      while (b < DUR_EDGES_MS.length && ms >= DUR_EDGES_MS[b]) {
         b++;
      }
      return b;
   }

   static int staleBucket(long frames) {
      return frames <= 0L ? 0 : frames == 1L ? 1 : frames <= 3L ? 2 : frames <= 7L ? 3 : frames <= 15L ? 4 : 5;
   }

   /** pzopt.ZombieLadder.fill (game thread, every zombie the scheduler files): the tier and, when due, the update frame. */
   public static void filed(IsoZombie z, int tier, long frame) {
      z.pzoptEcTier = (byte)tier;
      z.pzoptEcTierFrame = frame;
      int m = 1 << (4 - tier);
      if (Math.floorMod(z.getID(), m) == (int)(frame % m)) {
         z.pzoptEcLastUpd = frame;
      }
   }

   private static void census(IsoZombie z, boolean withModel, boolean rect) {
      boolean a0 = alphaZeroAll(z);
      int cls = withModel ? (a0 ? BLIND : SEEN) : rect ? UNSEEN : OFF;
      int base = cls * FIELDS;
      CNT[base + F_N]++;
      if (z.hasActiveModel()) {
         CNT[base + F_MODEL]++;
      }
      if (z.isSceneCulled()) {
         CNT[base + F_CULLED]++;
      }
      if (a0) {
         CNT[base + F_A0]++;
      }
      float dist = 1.0E8F;
      for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
         IsoPlayer p = IsoPlayer.players[pn];
         if (p != null) {
            dist = Math.min(dist, z.DistTo(p));
         }
      }
      if (dist <= Config.ZOMBIE_LADDER_NEAR) {
         CNT[base + F_NEAR]++;
      }
      boolean tierKnown = z.pzoptEcTierFrame == schedFrame;
      CNT[base + (tierKnown ? F_TIER + z.pzoptEcTier : F_TIER_UNKNOWN)]++;
      // the stretches: a0 flips
      if (z.pzoptEcSinceNs != 0L && a0 != z.pzoptEcA0) {
         long ms = (passNs - z.pzoptEcSinceNs) / 1_000_000L;
         if (z.pzoptEcA0) { // an unseen stretch ends: the zombie comes into sight
            int before = z.pzoptEcCls & 3;
            UNSEEN_DUR[before * 6 + durBucket(ms)]++;
            long stale = z.pzoptEcLastUpd == 0L ? 16L : schedFrame - z.pzoptEcLastUpd;
            STALE[before * 6 + staleBucket(stale)]++;
            STALE_TIER[before * 6 + (tierKnown ? z.pzoptEcTier : 5)]++;
            firstSights++;
         } else {
            SEEN_DUR[durBucket(ms)]++;
         }
      }
      if (z.pzoptEcSinceNs == 0L || a0 != z.pzoptEcA0) {
         z.pzoptEcSinceNs = passNs;
         z.pzoptEcA0 = a0;
      }
      z.pzoptEcCls = (byte)cls;
   }

   /** CharDraw.start (game thread): the walk's on-screen list, before anything is left out of it. */
   static void listCensus(ArrayList<IsoMovingObject> onScreen, ArrayList<IsoZombie> leftOut) {
      listPasses++;
      int pn = IsoCamera.frameState.playerIndex;
      for (int i = 0; i < onScreen.size(); i++) {
         IsoMovingObject o = onScreen.get(i);
         boolean a0 = o.isAlphaAndTargetZero(pn);
         if (o.getClass() == IsoZombie.class) {
            listZombies++;
            if (a0) {
               listZombiesA0++;
            }
         } else if (o instanceof BaseVehicle) {
            listVehicles++;
            if (a0) {
               listVehiclesA0++;
            }
         } else if (o instanceof IsoAnimal) {
            listAnimals++;
            if (a0) {
               listAnimalsA0++;
            }
         } else {
            listOther++;
         }
      }
      if (leftOut != null) {
         listZombies += leftOut.size();
         listZombiesA0 += leftOut.size();
      }
   }

   /** FBORenderCell.renderCorpseShadows (game thread): one corpse about to add its shadow. */
   public static void corpseShadow(IsoDeadBody body, IsoGridSquare square) {
      corpseShadows++;
      int pn = IsoCamera.frameState.playerIndex;
      zombie.core.textures.ColorInfo light = square.lighting[pn].lightInfo();
      if (body.getAlpha(pn) <= 0.0F) {
         corpseShadowsZero++; // FBORenderShadows.addShadow drops it (a <= 0): only the per-corpse math runs
      } else if (light.r + light.g + light.b <= 0.0F) {
         corpseShadowsDark++; // drawn, in black
      }
   }

   private static long corpseShadowsDark, corpsePassNs;

   /** FBORenderCell (devEntCullCensus): the corpse shadow pass's time this frame. */
   public static void corpsePassNs(long ns) {
      corpsePassNs += ns;
   }

   /** FBORenderCell's per-frame translucent pass (game thread or a recording worker): a square it draws; kind 0 = the square, 1 = its world items. */
   public static void square(IsoGridSquare square, int playerIndex, int kind) {
      int vis = 0;
      if (square.lighting[playerIndex] instanceof LightingJNI.JNILighting l) {
         vis = l.pzoptVis(); // the cached bits: no JNI refresh from a worker
      }
      int c = (vis & 2) != 0 ? 0 : (vis & 4) != 0 ? 1 : (vis & 1) != 0 ? 2 : 3;
      SQ.incrementAndGet(kind * 4 + c);
   }

   private static java.io.Writer out;
   private static final StringBuilder SB = new StringBuilder(1 << 14);
   private static long lastFlushMs;

   private static void row() {
      long now = System.currentTimeMillis();
      SB.append(now).append(' ').append((GtAb.offPhase1() ? 0 : 1) + (GtAb.offPhase2() ? 0 : 2)).append(' ').append(rowPasses);
      for (int i = 0; i < CNT.length; i++) {
         SB.append(' ').append(CNT[i]);
         TOT[i] += CNT[i];
         CNT[i] = 0L;
      }
      SB.append(' ').append(firstSights).append(' ').append(walkZombies.sum()).append(' ').append(walkLeftOut.sum()).append(' ').append(bonesSkipped.sum()).append(' ').append(bonesRun.sum()).append('\n');
      rowPasses = 0L;
      if (now - lastFlushMs > 2000L || SB.length() > 12000) {
         lastFlushMs = now;
         try {
            if (out == null) {
               out = new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-entcull.out")));
               out.write("# epoch_ms phase(on1 + 2 * on2) cull_passes then per class (seen, kept-alpha0, unseen-on-screen, off-screen) x 11: zombies with_model scene_culled near alpha0 tier[1/16 1/8 1/4 1/2 full] tier_unknown;"
                  + " then cumulative: first_sights walk_zombies walk_left_out bones_skipped bones_run\n");
            }
            out.write(SB.toString());
            out.flush();
         } catch (java.io.IOException e) {
            Log.warn("entcull census: " + e);
         }
         SB.setLength(0);
      }
   }

   private static String per(long n, long d) {
      return String.format(java.util.Locale.ROOT, "%.1f", (double)n / Math.max(1L, d));
   }

   private static void hist(StringBuilder sb, long[] a, int from) {
      for (int i = 0; i < 6; i++) {
         sb.append(i == 0 ? "" : "/").append(a[from + i]);
      }
   }

   /** One line for pzopt-bench.out ({@code ent_cull=}). */
   public static String describe() {
      StringBuilder sb = new StringBuilder();
      sb.append("unseenNoDraw=").append(NO_DRAW).append(" walk zombies=").append(walkZombies.sum()).append(" left out=").append(walkLeftOut.sum());
      if (NO_DRAW_CHECK) {
         sb.append(" check frames=").append(checkFrames).append(" checked=").append(checked).append(" diffs=").append(checkDiffs).append(" (entries ").append(checkEntryDiffs)
            .append(" shadows ").append(checkShadowDiffs).append(" alpha ").append(checkAlphaDiffs).append(')');
      }
      sb.append(" | unseenNoBones=").append(NO_BONES).append(" skipped=").append(bonesSkipped.sum()).append(" run=").append(bonesRun.sum()).append(" stale reads=").append(staleReads.sum()).append(" (draw ").append(readsDraw.sum())
         .append(" other ").append(readsOther.sum()).append(") stretches=").append(skipStarts.sum()).append(" skipped after the first=").append(skipRun.sum());
      sb.append(" | zombieUnseenMin=").append(Config.ZOMBIE_UNSEEN_MIN).append(" tier=").append(Config.ZOMBIE_UNSEEN_TIER);
      if (TIMING) {
         long n = Math.max(1L, cullTimed);
         sb.append(" | deferred bone math n=").append(boneN.sum()).append(" us each=").append(String.format(java.util.Locale.ROOT, "%.2f", boneNs.sum() / 1000.0 / Math.max(1L, boneN.sum())))
            .append(" ms/pass=").append(String.format(java.util.Locale.ROOT, "%.3f", boneNs.sum() / 1.0e6 / Math.max(1L, cullTimed)));
         sb.append(" | cull timing passes=").append(cullTimed).append(" zombie loop us/pass=").append(per(cullLoopNs / 1000L, n)).append(" whole zombie pass us/pass=").append(per(cullPassNs / 1000L, n));
      }
      if (CENSUS) {
         if (rowPasses > 0) {
            row();
         }
         long p = Math.max(1L, passes);
         sb.append(" | census passes=").append(passes);
         for (int c = 0; c < CLASSES; c++) {
            int b = c * FIELDS;
            sb.append(" | ").append(CLASS_NAMES[c]).append("/pass=").append(per(TOT[b + F_N], p)).append(" model=").append(per(TOT[b + F_MODEL], p)).append(" culled=").append(per(TOT[b + F_CULLED], p))
               .append(" near=").append(per(TOT[b + F_NEAR], p)).append(" alpha0=").append(per(TOT[b + F_A0], p)).append(" tiers(1/16..full,?)=");
            for (int t = 0; t < 6; t++) {
               sb.append(t == 0 ? "" : "/").append(per(TOT[b + F_TIER + t], p));
            }
         }
         sb.append(" | first sights=").append(firstSights).append(" unseen stretch ms(<100/<300/<1k/<3k/<10k/more) by class before:");
         for (int c = 1; c < CLASSES; c++) {
            sb.append(' ').append(CLASS_NAMES[c]).append('=');
            hist(sb, UNSEEN_DUR, c * 6);
         }
         sb.append(" seen stretch=");
         hist(sb, SEEN_DUR, 0);
         sb.append(" | frames since the last update at first sight (0/1/2-3/4-7/8-15/16+):");
         for (int c = 1; c < CLASSES; c++) {
            sb.append(' ').append(CLASS_NAMES[c]).append('=');
            hist(sb, STALE, c * 6);
         }
         sb.append(" tier then (1/16..full/?):");
         for (int c = 1; c < CLASSES; c++) {
            sb.append(' ').append(CLASS_NAMES[c]).append('=');
            hist(sb, STALE_TIER, c * 6);
         }
         long lp = Math.max(1L, listPasses);
         sb.append(" | draw list/pass: zombies=").append(per(listZombies, lp)).append(" (alpha0 ").append(per(listZombiesA0, lp)).append(") vehicles=").append(per(listVehicles, lp)).append(" (alpha0 ")
            .append(per(listVehiclesA0, lp)).append(") animals=").append(per(listAnimals, lp)).append(" (alpha0 ").append(per(listAnimalsA0, lp)).append(") other=").append(per(listOther, lp));
         sb.append(" | corpse shadows/pass=").append(per(corpseShadows, lp)).append(" (zero alpha ").append(per(corpseShadowsZero, lp)).append(", dark ").append(per(corpseShadowsDark, lp))
            .append(") corpse shadow pass us/pass=").append(per(corpsePassNs / 1000L, lp));
         sb.append(" | per-frame squares/pass (can see/could see/seen before/never): translucent=");
         for (int i = 0; i < 4; i++) {
            sb.append(i == 0 ? "" : "/").append(per(SQ.get(i), lp));
         }
         sb.append(" item squares=");
         for (int i = 0; i < 4; i++) {
            sb.append(i == 0 ? "" : "/").append(per(SQ.get(4 + i), lp));
         }
      }
      return sb.toString();
   }
}
