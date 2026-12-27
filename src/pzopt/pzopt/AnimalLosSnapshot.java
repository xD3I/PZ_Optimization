package pzopt;

import java.util.Set;
import zombie.MovingObjectUpdateScheduler;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoUtils;

/**
 * {@code animalLosSnapshot} (2026-10-05, Louisville 120 fps pass): what every animal's {@code updateLOS} walk reads, taken
 * once per scheduler frame. Stock walks the cell's whole object set (a HashSet of ~2,400 zombies in the Louisville horde)
 * once per animal per frame, touching every zombie object; that was 10 % of the game thread with entityUpdateParallel and
 * tiered updates on. The walk only acts on zombies (the animalLosFast fold: a tick, or a spotted call within 10 squares)
 * and on non-animal players; every other object only had its distance computed and dropped. So the set is walked once, in
 * its own iteration order, into primitive arrays: per kept entry its kind, and for a zombie its position and whether the
 * stock filters (not reanimated-for-grapple-only, a current square) pass. Each animal then scans the arrays.
 *
 * Difference from stock (an intended edit, documented in docs/override-edits.md): the zombies' positions and filters are
 * the ones of the frame's first animal update instead of each animal's own moment, i.e. at most one frame's update order
 * apart; players are read live, as stock does. The snapshot is rebuilt when the scheduler frame or the set's size changes.
 */
public final class AnimalLosSnapshot {
   private AnimalLosSnapshot() {
   }

   public static final byte ZOMBIE = 1; // a zombie passing the grapple / square filters
   public static final byte PLAYER = 2; // a non-animal player: the stock per-object path, live
   public static final byte ANIMAL = 3; // an animal: only the self entry matters (spottedList.add(this))

   public static int n;
   public static byte[] kind = new byte[4096];
   public static float[] x = new float[4096];
   public static float[] y = new float[4096];
   public static float[] z = new float[4096];
   public static IsoMovingObject[] obj = new IsoMovingObject[4096];
   private static long frame = Long.MIN_VALUE;
   private static int setSize = -1;
   public static long builds;
   public static long uses;

   public static boolean enabled() {
      return Config.ANIMAL_LOS_SNAPSHOT && Overrides.enabled() && GtAb.on(GtAb.ANIMAL_SNAP);
   }

   // animalLosSnapshotExact (gtw-islands, 2026-12-04): what could make an animal's walk read something else than the snapshot
   // is an update between two animals that moves or filters a zombie, or a change of the set. Every in-place update of an
   // entity that is not an animal (the scheduler's bucket loop: a player, a vehicle, a zombie updating in the loop when the
   // frame is not a combined one) marks the snapshot dirty, and the set's add counter (pzopt.CellObjectSet) joins its size.
   private static boolean dirty = true;
   private static int setVersion = -1;
   public static long invalidations, rebuildsDirty, rebuildsVersion;

   private static boolean exact() {
      return Config.ANIMAL_LOS_SNAPSHOT_EXACT && IslandsAb.on(IslandsAb.SNAPSHOT_EXACT);
   }

   /** Game thread, the bucket loop after an in-place update of an entity that is not an animal. */
   public static void invalidate() {
      if (!dirty) {
         dirty = true;
         invalidations++;
      }
   }

   /** Game thread, from IsoAnimal.updateLOS: the snapshot for this frame, built on the first call. */
   public static void ensure(Set<IsoMovingObject> set) {
      long f = MovingObjectUpdateScheduler.instance.getFrameCounter();
      int size = set.size();
      CellObjectSet cs = CellObjectSet.of(set);
      int version = cs != null ? cs.version : -1;
      boolean ex = exact();
      if (f == frame && size == setSize) {
         if (!ex || !dirty && version == setVersion) {
            uses++;
            dirty = false;
            return;
         }
         if (dirty) {
            rebuildsDirty++;
         } else {
            rebuildsVersion++;
         }
      }

      frame = f;
      setSize = size;
      setVersion = version;
      dirty = false;
      builds++;
      if (obj.length < size) {
         int cap = Integer.highestOneBit(size) << 1;
         kind = new byte[cap];
         x = new float[cap];
         y = new float[cap];
         z = new float[cap];
         obj = new IsoMovingObject[cap];
      }

      if (Calm.view) { // calmZombies: the full objects, then the calm zombies' rows, without touching those zombies
         Calm.sync();
         int k = 0;
         IsoMovingObject[] act = Calm.act;
         for (int i = 0, end = Calm.actN; i < end; i++) {
            IsoMovingObject o = act[i];
            if (o instanceof IsoZombie zombie) {
               if (!zombie.isReanimatedForGrappleOnly() && zombie.getCurrentSquare() != null) {
                  kind[k] = ZOMBIE;
                  x[k] = zombie.getX();
                  y[k] = zombie.getY();
                  z[k] = zombie.getZ();
                  obj[k++] = zombie;
               }
            } else if (o instanceof IsoPlayer) {
               kind[k] = o instanceof IsoAnimal ? ANIMAL : PLAYER;
               obj[k++] = o;
            }
         }
         int rows = Calm.rows();
         Calm.places(x, y, z, obj, k);
         java.util.Arrays.fill(kind, k, k + rows, ZOMBIE);
         k += rows;
         for (int i = k; i < n; i++) {
            obj[i] = null;
         }
         n = k;
         return;
      }

      if (ObjectKinds.of(set)) { // loops=L3: the set's order and the kinds as arrays
         int k = 0;
         IsoMovingObject[] all = ObjectKinds.all;
         byte[] kinds = ObjectKinds.kind;
         for (int i = 0, end = ObjectKinds.n; i < end; i++) {
            byte t = kinds[i];
            if (t == ObjectKinds.ZOMBIE) {
               IsoZombie zombie = (IsoZombie)all[i];
               if (!zombie.isReanimatedForGrappleOnly() && zombie.getCurrentSquare() != null) {
                  kind[k] = ZOMBIE;
                  x[k] = zombie.getX();
                  y[k] = zombie.getY();
                  z[k] = zombie.getZ();
                  obj[k++] = zombie;
               }
            } else if (t != ObjectKinds.OTHER) {
               kind[k] = t == ObjectKinds.ANIMAL ? ANIMAL : PLAYER;
               obj[k++] = all[i];
            }
         }
         for (int i = k; i < n; i++) {
            obj[i] = null;
         }
         n = k;
         return;
      }

      int k = 0;
      for (IsoMovingObject o : set) {
         if (o instanceof IsoZombie zombie) {
            if (zombie.isReanimatedForGrappleOnly() || zombie.getCurrentSquare() == null) {
               continue;
            }

            kind[k] = ZOMBIE;
            x[k] = zombie.getX();
            y[k] = zombie.getY();
            z[k] = zombie.getZ();
            obj[k++] = zombie;
         } else if (o instanceof IsoAnimal) {
            kind[k] = ANIMAL;
            obj[k++] = o;
         } else if (o instanceof IsoPlayer) {
            kind[k] = PLAYER;
            obj[k++] = o;
         }
      }

      for (int i = k; i < n; i++) {
         obj[i] = null; // nothing held past this frame's entries
      }

      n = k;
   }

   // ---------------------------------------------------------------- loops=B375: zombies counted by height
   // An animal that does not flee only counts the zombies within one level of it, between one player of the list and the next
   // (a player's call comes after the ticks before it). So the zombies are counted once per snapshot by their exact height and
   // by how many players stand before them; an animal then sums up at most 64 heights instead of walking every zombie. Heights
   // are compared exactly as the walk does, only once per distinct value (stairs give a few odd ones). Game thread, as the snapshot.

   private static final int HEIGHTS = 64, SEGMENTS = 9;
   private static final float[] height = new float[HEIGHTS];
   private static final int[][] heightCount = new int[SEGMENTS][HEIGHTS];
   private static int heights; // -1: too many heights or players, the walk has to do it
   private static long heightsOf = -1L; // the build the counts belong to
   public static int[] special = new int[256]; // the places of the players and animals, in order
   public static int specials;

   /** The counts for the snapshot as it is; false = the caller walks. */
   public static boolean byHeight() {
      if (heightsOf != builds) {
         heightsOf = builds;
         countHeights();
      }
      return heights >= 0;
   }

   private static void countHeights() {
      heights = 0;
      specials = 0;
      int segment = 0;
      int last = 0;
      java.util.Arrays.fill(heightCount[0], 0);
      for (int i = 0; i < n; i++) {
         if (kind[i] != ZOMBIE) {
            if (specials == special.length) {
               special = java.util.Arrays.copyOf(special, specials * 2);
            }
            special[specials++] = i;
            if (kind[i] == PLAYER) {
               if (++segment == SEGMENTS) {
                  heights = -1;
                  return;
               }
               java.util.Arrays.fill(heightCount[segment], 0);
            }
            continue;
         }
         float v = z[i];
         if (heights == 0 || Float.floatToRawIntBits(height[last]) != Float.floatToRawIntBits(v)) {
            last = 0;
            while (last < heights && Float.floatToRawIntBits(height[last]) != Float.floatToRawIntBits(v)) last++;
            if (last == heights) {
               if (heights == HEIGHTS) {
                  heights = -1;
                  return;
               }
               height[heights++] = v;
            }
         }
         heightCount[segment][last]++;
      }
   }

   /** The zombies within one level of {@code myZ} that stand between player {@code segment - 1} and player {@code segment} of the list. */
   public static int ticks(int segment, float myZ) {
      int ticks = 0;
      int[] c = heightCount[segment];
      for (int i = 0; i < heights; i++) {
         if (!(zombie.core.math.PZMath.abs(height[i] - myZ) > 1.0F)) {
            ticks += c[i];
         }
      }
      return ticks;
   }

   /** devLoopCheck: every segment's count by the walk. */
   public static void checkHeights(float myZ) {
      int segment = 0, walked = 0, s = 0;
      boolean same = true;
      for (int i = 0; i < n; i++) {
         if (kind[i] == ZOMBIE) {
            if (!(zombie.core.math.PZMath.abs(z[i] - myZ) > 1.0F)) walked++;
         } else {
            same &= s < specials && special[s++] == i;
            if (kind[i] == PLAYER) {
               same &= walked == ticks(segment++, myZ);
               walked = 0;
            }
         }
      }
      LoopCheck.count(LoopAb.I_B375, same && s == specials && walked == ticks(segment, myZ));
   }

   // ---------------------------------------------------------------- devAnimalLosSnapshotCheck (gtw-islands)

   // per mode: [0] the plain snapshot (animalLosSnapshotExact off, or its off half), [1] the exact one
   public static final long[] checkWalks = new long[2], checkStaleWalks = new long[2], checkMembershipWalks = new long[2],
      checkValueEntries = new long[2], checkDecisionWalks = new long[2], checkEntries = new long[2];
   public static final float[] checkMaxShift = new float[2];
   private static long checkTotal;

   /**
    * Game thread, before an animal's snapshot walk: the live set walked as {@link #ensure} walks it, compared entry by entry
    * (object, kind, a zombie's position and filters). A walk whose inputs all match reads exactly what the stock fold walk
    * reads at this animal's moment. For a stale zombie entry the decisions this animal would take from it are compared too
    * (the level filter; for an animal that flees zombies the 10-square test and the distance handed to spotted()).
    */
   public static void check(IsoMovingObject self, Set<IsoMovingObject> set, float myZ, float locX, float locY, boolean noFlee) {
      int m = exact() ? 1 : 0;
      checkWalks[m]++;
      int k = 0;
      boolean membership = false;
      boolean decision = false;
      int values = 0;
      for (IsoMovingObject o : set) {
         byte kd;
         float zx = 0.0F, zy = 0.0F, zz = 0.0F;
         if (o instanceof IsoZombie zb) {
            if (zb.isReanimatedForGrappleOnly() || zb.getCurrentSquare() == null) {
               continue;
            }
            kd = ZOMBIE;
            zx = zb.getX();
            zy = zb.getY();
            zz = zb.getZ();
         } else if (o instanceof IsoAnimal) {
            kd = ANIMAL;
         } else if (o instanceof IsoPlayer) {
            kd = PLAYER;
         } else {
            continue;
         }
         if (k >= n || obj[k] != o || kind[k] != kd) {
            membership = true;
            break;
         }
         if (kd == ZOMBIE && (x[k] != zx || y[k] != zy || z[k] != zz)) {
            values++;
            checkMaxShift[m] = Math.max(checkMaxShift[m], Math.max(Math.abs(x[k] - zx), Math.abs(y[k] - zy)));
            boolean lv0 = Math.abs(z[k] - myZ) > 1.0F;
            boolean lv1 = Math.abs(zz - myZ) > 1.0F;
            if (lv0 != lv1) {
               decision = true;
            } else if (!lv1 && !noFlee) {
               float d0 = IsoUtils.DistanceTo(x[k], y[k], locX, locY);
               float d1 = IsoUtils.DistanceTo(zx, zy, locX, locY);
               if (d0 > 10.0F != d1 > 10.0F || d1 <= 10.0F && d0 != d1) {
                  decision = true;
               }
            }
         }
         k++;
      }
      if (!membership && k != n) {
         membership = true;
      }
      checkEntries[m] += k;
      checkValueEntries[m] += values;
      if (membership) {
         checkMembershipWalks[m]++;
      }
      if (membership || values > 0) {
         checkStaleWalks[m]++;
         if (checkStaleWalks[0] + checkStaleWalks[1] <= 12) {
            Log.info("animal los snapshot check: stale walk (frame " + frame + ", exact " + (m == 1) + ", noFlee " + noFlee + "): membership " + membership
               + ", zombie values " + values + ", decision " + (membership || decision) + ", max shift " + checkMaxShift[m]);
         }
      }
      if (membership || decision) {
         checkDecisionWalks[m]++;
      }
      if (++checkTotal % 5000L == 0L) {
         Log.info(census());
      }
   }

   public static String census() {
      StringBuilder b = new StringBuilder("animal los snapshot check:");
      for (int m = 0; m < 2; m++) {
         b.append(m == 0 ? " plain" : "; exact").append(" walks ").append(checkWalks[m]).append(" stale ").append(checkStaleWalks[m]).append(" (membership ")
            .append(checkMembershipWalks[m]).append(", decisions ").append(checkDecisionWalks[m]).append("), entries ").append(checkEntries[m])
            .append(" stale zombie values ").append(checkValueEntries[m]).append(", max shift ").append(checkMaxShift[m]).append(" sq");
      }
      return b.append("; snapshot builds ").append(builds).append(" uses ").append(uses).append(" invalidations ").append(invalidations)
         .append(" rebuilds dirty ").append(rebuildsDirty).append(" version ").append(rebuildsVersion).toString();
   }
}
