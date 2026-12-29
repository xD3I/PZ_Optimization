package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.IsoAnimal;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.iso.objects.IsoDeadBody;

/**
 * Bodies press their shape into the snow (2026-12-28, Config {@code groundTracksBodies}, with {@code groundTracks}): whoever goes down on snowed ground (a
 * ragdoll, a played fall, a death, a corpse that is dragged, an animal, the player) leaves the print of the body as it lies. The body is a dozen and a half
 * tapered capsules between its bones ({@link #SEGS}; an animal's from its own skeleton), each one primitive of kind 3 in {@link GroundState}'s map
 * (GroundTracksGlsl: the capsule's underside carved out of the snow), so saving, filling up, melting, chunk borders and the picture are the tracks' own.
 *
 * <p>Who is down is not searched for: the ground movers' worker names a character it sees on the floor ({@link #down}), a ragdoll names itself when it
 * starts, a death presses the last pose ({@link #corpse}). Each of them is looked at up to 30 times a second while it moves ({@link #MAX_VISITS} bodies a
 * turn) and rarely while it lies still, and pressed again only where it has moved; a fast one is pressed along its way, so that it leaves a trough and not
 * a row of stamps. A corpse whose pose is not known when it is made (it died unseen, standing) is pressed when the game first draws it
 * ({@link #picture}). On ground without snow the tracks keep their one flat oval.
 */
public final class SnowBodies {
   private SnowBodies() {
   }

   /** Snow lies about and the tracks take bodies: the only thing the hooks read while this is off. */
   public static volatile boolean wanted;

   static final float LEVEL = 2.4494897F; // squares of height a level
   /** A body whose furthest point went less than this since it was pressed is at rest (squares). */
   static final float REST = 0.03F;
   static final int MAX_VISITS = 12, MAX_CAPS = 20, CAP = 8;
   private static final long PERIOD_NS = 33_000_000L, GONE_NS = 250_000_000L;

   private static final String[] BONES = {"Bip01_Pelvis", "Bip01_Spine1", "Bip01_Neck", "Bip01_Head", "Bip01_L_Thigh", "Bip01_L_Calf", "Bip01_L_Foot", "Bip01_L_Toe0", "Bip01_R_Thigh", "Bip01_R_Calf",
      "Bip01_R_Foot", "Bip01_R_Toe0", "Bip01_L_UpperArm", "Bip01_L_Forearm", "Bip01_L_Hand", "Bip01_R_UpperArm", "Bip01_R_Forearm", "Bip01_R_Hand"};
   /** A capsule: bone a, bone b, radius there (squares), how far past b it goes (share of its length), the LimbCut part it goes with (0: the trunk). */
   private static final float[][] SEGS = {
      {0, 1, 0.185F, 0.18F, 0F, 0}, {1, 2, 0.19F, 0.13F, 0F, 0}, {12, 15, 0.105F, 0.105F, 0F, 0}, {4, 8, 0.14F, 0.14F, 0F, 0}, {2, 3, 0.085F, 0.125F, 0.55F, 2},
      {4, 5, 0.125F, 0.085F, 0F, 3}, {5, 6, 0.085F, 0.06F, 0F, 4}, {6, 7, 0.06F, 0.05F, 0.5F, 4}, {8, 9, 0.125F, 0.085F, 0F, 5}, {9, 10, 0.085F, 0.06F, 0F, 6}, {10, 11, 0.06F, 0.05F, 0.5F, 6},
      {12, 13, 0.08F, 0.065F, 0F, 7}, {13, 14, 0.065F, 0.05F, 0.45F, 8}, {15, 16, 0.08F, 0.065F, 0F, 9}, {16, 17, 0.065F, 0.05F, 0.45F, 10}};
   /** How much of the snow's give each capsule uses: the trunk carries the weight, the hands hardly any. */
   private static final float[] WEIGHT = {1F, 1F, 0.95F, 1F, 0.85F, 0.95F, 0.85F, 0.8F, 0.95F, 0.85F, 0.8F, 0.8F, 0.7F, 0.8F, 0.7F};

   /** One character that is down. */
   public static final class Body {
      IsoGameCharacter chr;
      /** The pose last looked at: n capsules of {@link #CAP} floats (a xyz r, b xyz r; world squares, z over the floor of level 0 in squares). */
      final float[] caps = new float[MAX_CAPS * CAP];
      int n, still;
      long downNs, nextNs;
      /** It was pressed at least once lying: its death needs no other source of the pose. */
      boolean pressed;
   }

   private static final ConcurrentLinkedQueue<IsoGameCharacter> NEW = new ConcurrentLinkedQueue<>();
   private static final ArrayList<Body> LIST = new ArrayList<>();
   private static final ArrayList<float[]> LATE = new ArrayList<>(); // last poses that found the turn full (many deaths at once): capsules, then their weights
   private static final ArrayList<IsoDeadBody> WAITING = new ArrayList<>(); // corpses without a known pose
   private static final float[] NOW = new float[MAX_CAPS * CAP], STEP = new float[MAX_CAPS * CAP], POINTS = new float[BONES.length * 3];
   private static final IdentityHashMap<Object, int[]> INDICES = new IdentityHashMap<>();
   private static int cursor;
   private static long lastNs;
   private static boolean failed;
   public static long bodies, presses, prims, visits, corpses, corpsesWaiting, corpsesDrawn, late, gameNs, frames;

   // ------------------------------------------------------------------------------------------------ who is down

   /** Any thread: {@code c} lies on the floor, falls as a ragdoll or is dragged (a crawler presses nothing: it has its drag mark). */
   public static void down(IsoGameCharacter c) {
      if (wanted && c != null && c.pzoptSnow == null && NEW.size() < 512) {
         NEW.add(c);
      }
   }

   /** The movers' worker: is this one of ours to look at? */
   static boolean lies(IsoGameCharacter c) {
      return (c.isOnFloor() || c.isDead()) && !c.isCrawling() || dragged(c); // (dead: still falling, so that the print is there when it lands)
   }

   /** A corpse somebody drags along: the game makes it a zombie for as long. */
   private static boolean dragged(IsoGameCharacter c) {
      return c instanceof zombie.characters.IsoZombie z && z.isReanimatedForGrappleOnly();
   }

   /** The game carries what trails behind a dragged corpse a hand above the floor: the pose lowered until its lowest limb lies on the ground. */
   static void settle(float[] caps, int n) {
      float low = 9F;
      for (int i = 0; i < n * CAP; i += 4) {
         low = Math.min(low, caps[i + 2] - caps[i + 3]);
      }
      if (low > 0F && low < 0.35F) {
         for (int i = 0; i < n * CAP; i += 4) {
            caps[i + 2] -= low;
         }
      }
   }

   private static boolean ragdoll(IsoGameCharacter c) {
      AnimationPlayer ap = c.hasAnimationPlayer() ? c.getAnimationPlayer() : null;
      return ap != null && ap.getRagdollController() != null;
   }

   /** Game thread: {@code died} becomes the corpse {@code b}; its bones are still those of its last frame. */
   public static void corpse(IsoDeadBody b, IsoGameCharacter died, boolean wasCorpseAlready) {
      if (!wanted || failed || died == null || died.getZ() >= 0.6F || died.getZ() < -0.3F) {
         return;
      }
      try {
         Body t = died.pzoptSnow;
         if (t == null && wasCorpseAlready) {
            return; // (the world's own dead: they lay there before the snow)
         }
         corpses++;
         int n = pose(died, died.hasAnimationPlayer() ? died.getAnimationPlayer() : null, died.getX(), died.getY(), died.getZ(), NOW);
         if (n > 0 && lying(NOW, died instanceof IsoAnimal)) {
            boolean seen = t != null && t.n == n;
            if (!seen || moved(t.caps, NOW, n) >= REST) {
               last(seen ? t.caps : null, n);
            }
         } else if (t == null || !t.pressed) {
            corpsesWaiting++;
            if (WAITING.size() < 64) {
               WAITING.add(b);
            }
         }
         if (t != null) {
            LIST.remove(t);
            died.pzoptSnow = null;
         }
      } catch (Throwable e) {
         fail(e);
      }
   }

   /** Game thread: the game draws the picture of a corpse at (x, y) with {@code ap}'s pose (DeadBodyAtlas). */
   public static void picture(float x, float y, AnimationPlayer ap) {
      if (WAITING.isEmpty() || !wanted || failed) {
         return;
      }
      for (int i = WAITING.size() - 1; i >= 0; i--) {
         IsoDeadBody b = WAITING.get(i);
         if (b.getSquare() == null) {
            WAITING.remove(i);
         } else if (Math.abs(b.getX() - x) < 0.01F && Math.abs(b.getY() - y) < 0.01F) {
            try {
               int n = b.isAnimal() ? animal(ap, b.getAnimalSize(), b.getX(), b.getY(), b.getZ(), NOW) : human(ap, b.getX(), b.getY(), b.getZ(), NOW);
               if (n > 0) {
                  WAITING.remove(i);
                  corpsesDrawn++;
                  last(null, n);
               }
            } catch (Throwable e) {
               fail(e);
            }
            return;
         }
      }
   }

   /** {@link #NOW} pressed as the last pose of a body: at once, or in one of the next turns when this one is full. */
   private static void last(float[] from, int n) {
      if (GroundState.room() >= n * 4) {
         press(from, NOW, n);
      } else if (LATE.size() < 512) {
         float[] l = java.util.Arrays.copyOf(NOW, n * CAP + n);
         System.arraycopy(WEIGHTS, 0, l, n * CAP, n);
         LATE.add(l);
         late++;
      }
   }

   // ------------------------------------------------------------------------------------------------ the frame

   /** GroundTracks.frameStart (game thread): is there anything to do, and the bodies' turn. */
   static void frameStart(boolean on, long nowNs) {
      boolean w = on && !failed && Config.GROUND_TRACKS_BODIES && snow() > 0F && !"nobodies".equals(Ground.variant());
      if (!w) {
         if (wanted || !LIST.isEmpty()) {
            wanted = false;
            for (Body b : LIST) {
               b.chr.pzoptSnow = null;
            }
            LIST.clear();
            WAITING.clear();
            LATE.clear();
            NEW.clear();
         }
         return;
      }
      wanted = true;
      frames++;
      if (NEW.isEmpty() && LIST.isEmpty() && LATE.isEmpty() || nowNs - lastNs < PERIOD_NS) {
         return;
      }
      lastNs = nowNs;
      long t0 = System.nanoTime();
      try {
         for (IsoGameCharacter c = NEW.poll(); c != null; c = NEW.poll()) {
            if (c.pzoptSnow == null && LIST.size() < 1024) {
               Body b = new Body();
               b.chr = c;
               b.downNs = nowNs;
               c.pzoptSnow = b;
               LIST.add(b);
               bodies++;
            }
         }
         while (!LATE.isEmpty() && GroundState.room() >= MAX_CAPS) {
            float[] l = LATE.remove(LATE.size() - 1);
            int n = l.length / (CAP + 1);
            System.arraycopy(l, n * CAP, WEIGHTS, 0, n);
            press(null, l, n);
         }
         int done = 0;
         for (int k = LIST.size(); k > 0 && done < MAX_VISITS && !LIST.isEmpty() && GroundState.room() >= MAX_CAPS * 4; k--) {
            if (cursor >= LIST.size()) {
               cursor = 0;
            }
            Body b = LIST.get(cursor);
            if (b.nextNs > nowNs) {
               cursor++;
               continue;
            }
            done++;
            if (visit(b, nowNs)) {
               cursor++;
            } else {
               b.chr.pzoptSnow = null;
               LIST.remove(cursor);
            }
         }
      } catch (Throwable e) {
         fail(e);
      }
      gameNs += System.nanoTime() - t0;
   }

   private static void fail(Throwable e) {
      failed = true;
      wanted = false;
      Log.warn("body shapes in the snow: failed, off: " + e);
   }

   /** One look at a body; false when it is none any more (up again, gone, crawling off). */
   private static boolean visit(Body b, long nowNs) {
      visits++;
      IsoGameCharacter c = b.chr;
      boolean rag = ragdoll(c), pulled = dragged(c);
      if (c.getCurrentSquare() == null || c.getVehicle() != null || c.isCrawling() && !rag && !pulled) {
         return false;
      }
      if (rag || pulled || c.isOnFloor() || c.isDead()) {
         b.downNs = nowNs;
      } else if (nowNs - b.downNs > GONE_NS) {
         return false;
      }
      float z = c.getZ();
      int n = z < -0.3F || z > 0.9F ? 0 : pose(c, c.hasAnimationPlayer() ? c.getAnimationPlayer() : null, c.getX(), c.getY(), z, NOW);
      if (n == 0) {
         b.n = 0;
         b.nextNs = nowNs + 80_000_000L;
         return true;
      }
      if (pulled) {
         settle(NOW, n);
      }
      float moved = n == b.n ? moved(b.caps, NOW, n) : 9F;
      if (moved < REST) { // (a body at rest: the simulation's and the idle clip's last millimetres)
         b.still++;
         b.nextNs = nowNs + Math.min(1000, 60 * b.still) * 1_000_000L;
         return true;
      }
      b.still = 0;
      if (press(b.n == n && moved < 2F ? b.caps : null, NOW, n) > 0 && lying(NOW, c instanceof IsoAnimal)) {
         b.pressed = true;
      }
      System.arraycopy(NOW, 0, b.caps, 0, n * CAP);
      b.n = n;
      return true;
   }

   /** The largest way any end of a capsule went (squares). */
   static float moved(float[] a, float[] b, int n) {
      float m = 0F;
      for (int i = 0; i < n * CAP; i += 4) {
         float x = a[i] - b[i], y = a[i + 1] - b[i + 1], z = a[i + 2] - b[i + 2];
         m = Math.max(m, x * x + y * y + z * z);
      }
      return (float)Math.sqrt(m);
   }

   // ------------------------------------------------------------------------------------------------ the shape

   private static int pose(IsoGameCharacter c, AnimationPlayer ap, float x, float y, float z, float[] out) {
      if (ap == null || !ap.isReady() || !ap.hasSkinningData()) {
         return 0;
      }
      return c instanceof IsoAnimal a ? animal(ap, a.getAnimalSize(), x, y, z, out) : human(ap, x, y, z, out);
   }

   private static int human(AnimationPlayer ap, float x, float y, float z, float[] out) {
      Object sd = ap.getSkinningData();
      int[] idx = sd == null ? null : INDICES.get(sd);
      if (idx == null) {
         if (sd == null) {
            return 0;
         }
         idx = new int[BONES.length];
         for (int i = 0; i < idx.length; i++) {
            idx[i] = ap.getSkinningBoneIndex(BONES[i], -1);
         }
         INDICES.put(sd, idx);
      }
      if (!ShadowPrep.capsulePoints(ap, idx, POINTS) || !posed(POINTS)) {
         return 0;
      }
      return shape(POINTS, ap.pzoptCut instanceof LimbCut.State s ? s.mask : 0, x, y, z * LEVEL, out);
   }

   /** The bones have a pose: a model just made has them all in one point (hips and head in the same place). */
   static boolean posed(float[] p) {
      float x = p[9] - p[0], y = p[10] - p[1], z = p[11] - p[2];
      return x * x + y * y + z * z > 0.04F;
   }

   /** The capsules of a human pose: {@code p} the bones' places from the character's (x, y in squares, z in squares of height), {@code cut} the limbs that are off. */
   static int shape(float[] p, int cut, float x, float y, float z, float[] out) {
      int n = 0;
      for (int s = 0; s < SEGS.length; s++) {
         float[] g = SEGS[s];
         int part = (int)g[5], o = n * CAP;
         if (part != 0 && (cut >> part & 1) != 0 || (part == 4 || part == 6 || part == 8 || part == 10) && (cut >> part - 1 & 1) != 0) {
            continue; // ragdollLimbs: a calf goes with its thigh, a forearm with its upper arm
         }
         if ((cut >> LimbCut.WAIST & 1) != 0 && (part == 0 ? s != 3 : part == LimbCut.HEAD || part > 6)) {
            continue; // ragdollHalves: only the hips and legs are left
         }
         int a = (int)g[0] * 3, b = (int)g[1] * 3;
         for (int k = 0; k < 3; k++) {
            float at = k == 0 ? x : k == 1 ? y : z;
            out[o + k] = at + p[a + k];
            out[o + 4 + k] = at + p[b + k] + (p[b + k] - p[a + k]) * g[4];
         }
         out[o + 3] = g[2];
         out[o + 7] = g[3];
         WEIGHTS[n++] = WEIGHT[s];
      }
      for (int i = n; i < MAX_CAPS; i++) {
         WEIGHTS[i] = 1F;
      }
      return n;
   }

   private static final float[] WEIGHTS = new float[MAX_CAPS];
   private static final float[] ANIMAL = new float[MAX_CAPS * 7];

   private static int animal(AnimationPlayer ap, float size, float x, float y, float z, float[] out) {
      int n = Math.min(MAX_CAPS, CapsuleShadow.animalShape(ap, size, x, y, z * LEVEL, ANIMAL));
      float far = 0F;
      for (int i = 0; i < n * 7; i++) {
         far = i % 7 == 6 ? far : Math.max(far, Math.abs(ANIMAL[i] - ANIMAL[i % 7 % 3]));
      }
      if (far < 0.05F) {
         return 0; // (not posed yet)
      }
      for (int i = 0; i < n; i++) {
         int o = i * CAP, a = i * 7;
         System.arraycopy(ANIMAL, a, out, o, 3);
         System.arraycopy(ANIMAL, a + 3, out, o + 4, 3);
         out[o + 3] = out[o + 7] = ANIMAL[a + 6];
         WEIGHTS[i] = Math.min(1F, 0.5F + 0.5F * size);
      }
      return n;
   }

   /** The pose is that of a body on the ground: hips (an animal's trunk) and head are low. */
   static boolean lying(float[] caps, boolean animal) {
      if (animal) {
         return Math.min(caps[2], caps[6]) < 0.35F;
      }
      return caps[2] < 0.42F && caps[4 * CAP + 2] < 0.55F;
   }

   // ------------------------------------------------------------------------------------------------ pressing

   /** The snow on the ground, 0..1. */
   private static float snow() {
      var w = zombie.iso.IsoWorld.instance;
      return w == null || w.currentCell == null ? 0F : Math.max(0, Math.min(100, w.currentCell.getSnowTarget())) / 100F;
   }

   /** How far a body's weight presses snow of depth {@code d} (squares) down: most of a thin cover, under half of a thick one; it never reaches the soil. */
   static float sink(float d) {
      return Math.min(0.72F * d, 0.03F + 0.38F * d);
   }

   /** The capsules {@code now} pressed into the snow, with {@code from} (the pose before) along the way from there; the number of primitives. */
   private static int press(float[] from, float[] now, int n) {
      return press(from, now, n, GroundTracks.snowDepth());
   }

   static int press(float[] from, float[] now, int n, float snowDepth) {
      float sink = Math.min(0.3F, sink(snowDepth) * GroundState.SOURCES.strengthPct / 100F);
      float way = from == null ? 0F : moved(from, now, n);
      int steps = Math.max(1, Math.min(4, (int)Math.ceil(way / 0.11F))), sent = 0;
      for (int s = 1; s <= steps; s++) {
         float[] c = now;
         if (s < steps) {
            float t = s / (float)steps;
            c = STEP;
            for (int i = 0; i < n * CAP; i++) {
               c[i] = from[i] + (now[i] - from[i]) * t;
            }
         }
         for (int i = 0; i < n; i++) {
            int o = i * CAP;
            float give = sink * WEIGHTS[i];
            if (Math.min(c[o + 2] - c[o + 3], c[o + 6] - c[o + 7]) >= give) {
               continue; // it does not reach the snow
            }
            if (GroundState.capsule(c[o], c[o + 1], c[o + 2], c[o + 3], c[o + 4], c[o + 5], c[o + 6], c[o + 7], give, 0.045F)) {
               sent++;
            }
         }
      }
      if (sent > 0) {
         presses++;
         prims += sent;
      }
      return sent;
   }

   static String stats() {
      return String.format(Locale.ROOT, "snow bodies: %s bodies=%d now=%d visits=%d presses=%d prims=%d corpses=%d (waited %d, by their picture %d, full turn %d) game_us/frame=%.2f%s", wanted ? "on" : "off", bodies, LIST.size(), visits,
         presses, prims, corpses, corpsesWaiting, corpsesDrawn, late, frames == 0L ? 0.0 : gameNs / 1e3 / frames, failed ? " FAILED" : "");
   }
}
