package pzopt;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;
import zombie.CombatManager;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.combat.ShotDirection;
import zombie.core.physics.BallisticsTarget;
import zombie.core.physics.RagdollBodyPart;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.Vector3;
import zombie.iso.objects.IsoDeadBody;

/**
 * Harness rig {@code ragdoll_stairs=N} (2026-12-17, ragdollStairs): three flights of stairs built side by side in front of the player, climbing away from the
 * camera to a landing, and N rounds of one zombie on each: on the top step of the first, the middle of the second, the bottom of the third. Every round fells
 * them one after the other through the game's own hit code: 0 shot dead, 1 killed by a blow facing down, 2 shot but alive, 3 knocked down alive facing down (the third
 * by a shove), 4 the same facing up (the first by a shove). Logged with epoch times for the side-by-side video, with every change of
 * state, and where each body lay in the end against the steps under it. {@code ragdoll_stairs_gap_ms} (1100) between the three. Works with the setting off.
 */
final class RagdollStairsRig {
   private static final String[] TILES = {"fixtures_stairs_01_8", "fixtures_stairs_01_9", "fixtures_stairs_01_10"};
   private static final String[] WHAT = {"shot dead", "killed by a blow, facing down", "shot, survives", "knocked down alive, facing down", "knocked down alive, facing up"};
   private static final SkeletonBone[] BONES = {SkeletonBone.Bip01_Pelvis, SkeletonBone.Bip01_Spine1, SkeletonBone.Bip01_Head, SkeletonBone.Bip01_L_Hand, SkeletonBone.Bip01_R_Hand,
         SkeletonBone.Bip01_L_Calf, SkeletonBone.Bip01_R_Calf, SkeletonBone.Bip01_L_Foot, SkeletonBone.Bip01_R_Foot};
   private static int rounds = -1; // -1 = flags not read yet, 0 = off
   private static long nextNs, gapNs, lastLookNs;
   private static int round, felled;
   private static boolean spawned;
   private static int px, py;
   private static HandWeapon rifle, crowbar;
   private static Method hit;
   private static final ArrayList<Fall> falls = new ArrayList<>();
   private static final Vector3 AT = new Vector3();
   private static int total, ragdolls, gotUp, corpses;
   // ragdoll_stairs_where=building (2026-12-18, the showcase video): a house's own staircase near the player instead of the built flights; one zombie a
   // round on its top step, felled from the landing above (the player is put there for the hit and back at the bottom in the same tick, so the
   // camera stays below and the body falls down the flight); the top step tx,ty, (ddx,ddy) one square down the flight
   private static boolean inBuilding;
   private static int tx, ty, ddx, ddy;

   private static final class Fall {
      IsoZombie z;
      int flight;
      boolean down, ragdoll, up;
      String state = "";
      float deepest, x0, y0, z0;
      // getting up: from the end of the ragdoll on
      long rose;
      float over = -9F, under = 9F, jump, last = Float.NaN, overS, behind;
      long lastNs;
   }

   private RagdollStairsRig() {
   }

   static boolean active() {
      return rounds < 0 ? Integer.parseInt(HarnessFlags.get("ragdoll_stairs", "0").trim()) > 0 : rounds > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (rounds == 0) {
         return;
      }
      try {
         if (rounds < 0) {
            if ("building".equals(HarnessFlags.get("ragdoll_stairs_where", "").trim()) && !inBuilding) {
               if (firstNs == 0L) {
                  firstNs = nowNs;
               }
               inBuilding = findStairs(p, nowNs - firstNs > 15_000_000_000L); // the house's chunks may still be on their way
               if (!inBuilding && nowNs - firstNs <= 15_000_000_000L) {
                  return;
               }
            }
            rounds = Math.min(WHAT.length, Integer.parseInt(HarnessFlags.get("ragdoll_stairs", "0").trim()));
            if (rounds > 0) {
               start(p);
               nextNs = nowNs + 3_000_000_000L;
            }
            return;
         }
         if (inBuilding) {
            p.setForwardDirection(-ddx, -ddy); // looking up the flight
         } else {
            p.setForwardDirection(0F, -1F); // at the stairs: what is outside the view cone is not drawn
            var cam = zombie.iso.IsoCamera.cameras[0]; // the middle flight in the middle of the picture
            cam.deferedX = -0.5F;
            cam.deferedY = -4.7F;
         }
         zombie.ui.UIManager.setVisibleAllUI(false); // a clean picture, as with the V key
         hold();
         look(nowNs);
         if (nowNs < nextNs || round >= rounds) {
            return;
         }
         if (!spawned) {
            clear();
            spawn();
            spawned = true;
            felled = 0;
            nextNs = nowNs + 2_000_000_000L;
         } else if (felled < falls.size()) {
            fell(p, falls.get(felled));
            felled++;
            nextNs = nowNs + (felled < falls.size() ? gapNs : round >= 2 ? 8_500_000_000L : 5_000_000_000L);
         } else {
            end();
            spawned = false;
            round++;
         }
      } catch (Throwable t) {
         Log.warn("harness: ragdoll stairs: " + t);
         rounds = 0;
      }
   }

   private static void start(IsoPlayer p) throws ReflectiveOperationException {
      gapNs = (long)(Float.parseFloat(HarnessFlags.get("ragdoll_stairs_gap_ms", "1100")) * 1e6);
      zombie.SystemDisabler.zombiesDontAttack = true;
      px = p.getXi();
      py = p.getYi();
      rifle = weapon(p, "Base.AssaultRifle");
      crowbar = weapon(p, "Base.Crowbar");
      hit = CombatManager.class.getDeclaredMethod("processTargetedHit", HandWeapon.class, zombie.characters.IsoGameCharacter.class, zombie.characters.IsoGameCharacter.class,
            RagdollBodyPart.class, ShotDirection.class);
      hit.setAccessible(true);
      RagdollTension.follows = !"false".equals(HarnessFlags.get("ragdoll_stairs_follow", "true"));
      if (!inBuilding) {
         build();
      }
      RagdollWatch.start();
      clear();
      Log.info("harness: ragdoll stairs: " + rounds + " rounds at " + px + "," + py + " stairs=" + Config.RAGDOLL_STAIRS + " joints=" + Config.RAGDOLL_JOINTS + " muscles=" + Config.RAGDOLL_MUSCLES);
   }

   /** The nearest indoor flight with a free landing above its top step; the player to the floor three squares past its bottom, facing it. */
   private static long firstNs;

   private static boolean findStairs(IsoPlayer p, boolean last) {
      if (bx1 < 0) {
         pickBuilding(p);
      }
      IsoCell cell = IsoWorld.instance.currentCell;
      int x0 = p.getXi(), y0 = p.getYi();
      int ax = bx1 >= 0 ? bx0 - 2 : x0 - 40, ay = bx1 >= 0 ? by0 - 2 : y0 - 40, zx = bx1 >= 0 ? bx1 + 2 : x0 + 40, zy = bx1 >= 0 ? by1 + 2 : y0 + 40;
      double best = -1e9;
      int[] pick = null;
      for (int y = ay; y <= zy; y++) {
         for (int x = ax; x <= zx; x++) {
            IsoGridSquare sq = cell.getGridSquare(x, y, 0);
            if (sq == null || sq.getBuilding() == null) {
               continue;
            }
            boolean n = sq.has(TN), w = sq.has(TW);
            if (!n && !w) {
               continue;
            }
            int dx = w ? 1 : 0, dy = n ? 1 : 0, sx = dy, sy = dx; // (sx, sy) across the flight
            IsoGridSquare prev = cell.getGridSquare(x - sx, y - sy, 0);
            if (prev != null && prev.has(n ? TN : TW)) {
               continue; // not the first column of the flight
            }
            int width = 0;
            for (int k = 0; k < 6; k++) {
               IsoGridSquare c = cell.getGridSquare(x + k * sx, y + k * sy, 0), land = cell.getGridSquare(x + k * sx - dx, y + k * sy - dy, 1),
                  stand = cell.getGridSquare(x + k * sx + 3 * dx, y + k * sy + 3 * dy, 0);
               if (c == null || !c.has(n ? TN : TW) || land == null || stand == null || !stand.isFree(false)) {
                  break;
               }
               width++;
            }
            if (width == 0) {
               continue;
            }
            double score = width * 100 - Math.hypot(x - x0, y - y0);
            if (score > best) {
               best = score;
               pick = new int[] {x, y, dx, dy, width};
            }
         }
      }
      if (pick == null) {
         if (last) {
            Log.warn("harness: ragdoll stairs: no indoor stairs near " + x0 + "," + y0 + ", building the flights");
         }
         return false;
      }
      tx = pick[0];
      ty = pick[1];
      ddx = pick[2];
      ddy = pick[3];
      columns = Math.min(3, pick[4]);
      int mid = (columns - 1) / 2;
      px = tx + mid * ddy + 3 * ddx;
      py = ty + mid * ddx + 3 * ddy;
      p.teleportTo(px + 0.5F, py + 0.5F, 0);
      String lights = HarnessFlags.get("lights", "").trim();
      if ("on".equals(lights) || "lamps".equals(lights)) {
         Scene.lightsOnAround(px, py, "lamps".equals(lights)); // the route-start switch-on ran before the move
      }
      Log.info("harness: ragdoll stairs: the building's stairs, top step " + tx + "," + ty + (ddx == 1 ? " (west flight)" : " (north flight)") + ", " + pick[4]
         + " squares wide, " + columns + " zombies a round, player at " + px + "," + py);
      return true;
   }

   private static final zombie.iso.SpriteDetails.IsoObjectType TN = zombie.iso.SpriteDetails.IsoObjectType.stairsTN, TW = zombie.iso.SpriteDetails.IsoObjectType.stairsTW;
   private static int columns = 1, bx0, by0, bx1 = -1, by1;

   /**
    * The public building nearest the player (ragdoll_stairs_rooms, room names containing any of them: classroom, library, hall, courthouse, police, ...)
    * with an upper floor; the player to it so its chunks load, its rectangle kept for the stairs search.
    */
   private static void pickBuilding(IsoPlayer p) {
      String[] want = HarnessFlags.get("ragdoll_stairs_rooms", "classroom,school,library,hall,court,police,gym,church,office").toLowerCase(Locale.ROOT).split(",");
      zombie.iso.BuildingDef best = null;
      double bestScore = -1e9;
      for (zombie.iso.BuildingDef b : IsoWorld.instance.getMetaGrid().getBuildings()) {
         double d = Math.hypot(b.getX() - p.getX(), b.getY() - p.getY());
         if (d > 2500) {
            continue;
         }
         int hits = 0;
         boolean up = false, skip = false;
         for (zombie.iso.RoomDef r : b.getRooms()) {
            up |= r.level >= 1;
            String nm = String.valueOf(r.name).toLowerCase(Locale.ROOT);
            skip |= nm.contains("prison") || nm.contains("cell");
            for (String w : want) {
               hits += !w.isBlank() && nm.contains(w.trim()) ? nm.contains("classroom") ? 5 : 1 : 0;
            }
         }
         if (!up || skip || hits == 0) {
            continue;
         }
         double score = hits * 10 + b.getW() * b.getH() / 50.0 - d / 50.0;
         if (score > bestScore) {
            bestScore = score;
            best = b;
         }
      }
      if (best == null) {
         bx1 = -2;
         Log.warn("harness: ragdoll stairs: no public building with an upper floor within 2500 squares");
         return;
      }
      bx0 = best.getX();
      by0 = best.getY();
      bx1 = best.getX2();
      by1 = best.getY2();
      StringBuilder names = new StringBuilder();
      for (zombie.iso.RoomDef r : best.getRooms()) {
         if (names.indexOf(r.name) < 0 && names.length() < 200) {
            names.append(r.name).append(' ');
         }
      }
      p.teleportTo(best.getX() + best.getW() / 2.0F, best.getY2() + 3.0F, 0);
      Log.info("harness: ragdoll stairs: to the building " + bx0 + "," + by0 + " .. " + bx1 + "," + by1 + " rooms " + names.toString().trim());
   }

   private static HandWeapon weapon(IsoPlayer p, String type) {
      if (p.getInventory().AddItem(type) instanceof HandWeapon w) {
         return w;
      }
      throw new IllegalArgumentException(type + " is not a weapon");
   }

   private static int flightX(int f) {
      return px - 2 + 2 * f;
   }

   /** Three flights climbing north (bottom square four north of the player) and one landing behind them. */
   private static void build() {
      IsoCell cell = IsoWorld.instance.currentCell;
      ArrayList<IsoGridSquare> touched = new ArrayList<>();
      for (int f = 0; f < 3; f++) {
         for (int i = 0; i < 3; i++) {
            IsoGridSquare sq = cell.getGridSquare(flightX(f), py - 4 - i, 0);
            sq.addTileObject(TILES[i]);
            touched.add(sq);
         }
      }
      for (int y = py - 9; y <= py - 7; y++) {
         for (int x = px - 5; x <= px + 5; x++) {
            IsoGridSquare sq = cell.getOrCreateGridSquare(x, y, 1);
            sq.addFloor("carpentry_02_57");
            touched.add(sq);
         }
      }
      for (IsoGridSquare sq : touched) {
         sq.RecalcAllWithNeighbours(true);
         sq.getChunk().checkPhysicsLater(sq.getZ());
      }
      IsoGridSquare mid = cell.getGridSquare(flightX(0), py - 5, 0);
      Log.info("harness: ragdoll stairs: built, middle square stairs=" + mid.HasStairs() + " type=" + mid.getStairs() + " apparent z " + mid.getApparentZ(0.5F, 0.5F));
   }

   /** Every zombie and corpse about goes. */
   private static void clear() {
      IsoCell cell = IsoWorld.instance.currentCell;
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         z.removeFromWorld();
         z.removeFromSquare();
      }
      for (int z = 0; z < 2; z++) {
         for (int y = py - 14; y <= py + 12; y++) {
            for (int x = px - 12; x <= px + 12; x++) {
               IsoGridSquare g = cell.getGridSquare(x, y, z);
               if (g != null) {
                  for (IsoMovingObject o : new ArrayList<>(g.getStaticMovingObjects())) {
                     if (o instanceof IsoDeadBody b) {
                        g.removeCorpse(b, false);
                     }
                  }
               }
            }
         }
      }
   }

   private static boolean up(int flight) {
      return round == 4 || round == 0 && flight == 1;
   }

   private static void spawn() {
      falls.clear();
      for (int f = 0; f < (inBuilding ? columns : 3); f++) {
         int x = inBuilding ? tx + f * ddy : flightX(f), y = inBuilding ? ty + f * ddx : py - 6 + f;
         var list = LuaManager.GlobalObject.addZombiesInOutfit(x, y, 0, 1, null, 50);
         if (list == null || list.isEmpty()) {
            Log.warn("harness: ragdoll stairs: no zombie at " + x + "," + y);
            continue;
         }
         Fall l = new Fall();
         l.z = list.get(0);
         l.flight = f;
         l.z.setUseless(true);
         IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
         l.x0 = x + 0.5F;
         l.y0 = y + 0.5F;
         l.z0 = sq.getApparentZ(0.5F, 0.5F);
         falls.add(l);
      }
   }

   /** Until its turn every zombie stands where it was put, facing down the flight (to the camera) or up. */
   private static void hold() {
      for (Fall l : falls) {
         if (!l.down && !l.z.isDead()) {
            l.z.setX(l.x0);
            l.z.setY(l.y0);
            l.z.setZ(l.z0);
            if (inBuilding) {
               l.z.setForwardDirection(up(l.flight) ? -ddx : ddx, up(l.flight) ? -ddy : ddy);
            } else {
               l.z.setForwardDirection(0F, up(l.flight) ? -1F : 1F);
            }
         }
      }
   }

   private static void fell(IsoPlayer p, Fall l) throws ReflectiveOperationException {
      IsoZombie z = l.z;
      l.down = true;
      total++;
      if (inBuilding) {
         // dealt from the landing: the zombie facing down the flight is hit from behind; back at the bottom before anything is drawn
         float bx = p.getX(), by = p.getY(), bz = p.getZ();
         p.setX(l.x0 - ddx);
         p.setY(l.y0 - ddy);
         p.setZ(1F);
         p.setForwardDirection(ddx, ddy);
         try {
            fellFrom(p, l, !up(l.flight), round == 3 || round == 4);
         } finally {
            p.setX(bx);
            p.setY(by);
            p.setZ(bz);
            p.setForwardDirection(-ddx, -ddy);
         }
         return;
      }
      fellFrom(p, l, up(l.flight), round == 3 && l.flight == 2 || round == 4 && l.flight == 0);
   }

   private static void fellFrom(IsoPlayer p, Fall l, boolean behind, boolean shove) throws ReflectiveOperationException {
      IsoZombie z = l.z;
      z.setHitFromBehind(behind);
      p.setPrimaryHandItem(round == 0 || round == 2 ? rifle : crowbar);
      p.setSecondaryHandItem(round == 0 || round == 2 ? rifle : crowbar);
      if (round == 0 || round == 2) {
         BallisticsTarget t = z.ensureExistsBallisticsTarget(z); // as the aiming code keeps one for every zombie under the sights
         t.add();
         z.setUsePhysicHitReaction(z.canRagdoll());
         hit.invoke(CombatManager.getInstance(), rifle, p, z, RagdollBodyPart.BODYPART_SPINE, inBuilding && behind ? ShotDirection.SOUTH : ShotDirection.NORTH);
         if (round == 2) {
            z.setHealth(50F);
            p.setCriticalHit(true); // knocked down, not only hit
         }
         z.Hit(rifle, p, round == 0 ? 10F : 0.5F, false, 1F, false);
         p.setCriticalHit(false);
      } else {
         boolean kill = round == 1;
         if (!kill) {
            z.setHealth(50F);
         }
         p.setVariable("ZombieHitReaction", l.flight == 1 && !shove ? "HeadRight" : ""); // what the swing's animation sets: a blow to the head, or an ordinary one
         p.setCriticalHit(true); // always fells it
         p.setDoShove(shove);
         z.Hit(shove ? p.bareHands : crowbar, p, kill ? 50F : 0.5F, false, 1F, false);
         p.setDoShove(false);
         p.setCriticalHit(false);
         p.clearVariable("ZombieHitReaction");
      }
      Log.info(String.format(Locale.ROOT, "harness: ragdoll stairs: felled t=%d round=%d flight=%d (%s) at %.2f,%.2f,%.2f canRagdoll=%b wants=%b dead=%b knockedDown=%b health=%.2f state=%s reaction=%s", System.currentTimeMillis(), round, l.flight,
            WHAT[round], z.getX(), z.getY(), z.getZ(), z.canRagdoll(), z.usePhysicHitReaction(), z.isDead(), z.isKnockedDown(), z.getHealth(), z.getCurrentActionContextStateName(), z.getHitReaction()));
   }

   /** Top of what is under a point, in levels: the physics' steps, the landing or the ground. */
   private static float ground(float x, float y, float z) {
      for (int f = 0; f < 3; f++) {
         float s = RagdollStairs.flight(true, 0, flightX(f), py - 4, 0).surface(x, y);
         if (!Float.isNaN(s)) {
            return s / RagdollStairs.LEVEL;
         }
      }
      return z > 0.8F && y < py - 6 && y > py - 9 && x > px - 5 && x < px + 6 ? 1F : 0F;
   }

   /** The bone furthest under the ground, in metres (positive = under), and the pelvis' height over it. */
   private static float[] depth(IsoZombie z) {
      AnimationPlayer a = z.getAnimationPlayer();
      float deep = -9F, pelvis = 0F;
      if (a == null || !a.isReady()) {
         return new float[] {0F, 0F};
      }
      for (SkeletonBone sk : BONES) {
         var b = a.getSkeletonBoneHierarchy().getBone(sk);
         if (b == null) {
            continue;
         }
         Model.boneToWorldCoords(z, b.index, AT);
         float over = (AT.z - ground(AT.x, AT.y, AT.z)) * RagdollStairs.LEVEL;
         if (sk == SkeletonBone.Bip01_Pelvis) {
            pelvis = over;
         }
         deep = Math.max(deep, -over);
      }
      return new float[] {deep, pelvis};
   }

   /**
    * Every frame of a survivor from the end of its ragdoll: how far its lowest bone is over the ground or the steps below it (about 0.1 m for a foot that stands), how far the
    * pelvis moves in one frame, and how far the character's own height is off the ground it is on. Logged for 1.5 s, the summary is over 4 s.
    */
   private static void rise(Fall l, long nowNs) {
      if (!l.ragdoll || l.z.isDead() || l.z.getCurrentSquare() == null) {
         return;
      }
      String s = l.z.getCurrentActionContextStateName();
      if (l.rose == 0L) {
         if (s == null || s.contains("ragdoll") || !s.startsWith("getup")) {
            float[] d = depth(l.z);
            l.last = d[1];
            return;
         }
         l.rose = l.lastNs = nowNs;
      }
      float t = (nowNs - l.rose) * 1e-9F;
      if (t > 4F) {
         return;
      }
      float[] d = depth(l.z);
      float over = -d[0], off = l.z.getZ() - slope(l.z.getX(), l.z.getY());
      l.over = Math.max(l.over, over);
      l.under = Math.min(l.under, over);
      l.overS += over > 0.2F ? (nowNs - l.lastNs) * 1e-9F : 0F;
      l.lastNs = nowNs;
      l.jump = Math.max(l.jump, Math.abs(d[1] - l.last));
      l.last = d[1];
      l.behind = Math.max(l.behind, Math.abs(off));
      if (t < 1.5F) {
         Log.info(String.format(Locale.ROOT, "harness: ragdoll stairs: rise round=%d flight=%d ms=%.0f z=%.3f off=%.3f low=%.3f pelvis=%.3f at %.2f,%.2f %s", round, l.flight, t * 1000F, l.z.getZ(), off, over, d[1], l.z.getX(), l.z.getY(), s));
      }
   }

   /** The height a standing character has there, levels: the game's straight slope over the flight. */
   private static float slope(float x, float y) {
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
      return sq != null && sq.HasStairs() ? sq.getApparentZ(x - sq.getX(), y - sq.getY()) : 0F;
   }

   private static void look(long nowNs) {
      RagdollWatch.tick(nowNs);
      for (Fall l : falls) {
         rise(l, nowNs);
      }
      if (nowNs - lastLookNs < 50_000_000L) {
         return;
      }
      lastLookNs = nowNs;
      for (Fall l : falls) {
         if (!l.down || l.z.getCurrentSquare() == null && l.z.isDead()) {
            continue;
         }
         l.deepest = Math.max(l.deepest, depth(l.z)[0]);
         String s = l.z.getCurrentActionContextStateName();
         if (s != null && !s.equals(l.state)) {
            l.state = s;
            l.ragdoll |= s.contains("ragdoll");
            l.up |= l.down && s.startsWith("getup");
            float[] d = depth(l.z);
            Log.info(String.format(Locale.ROOT, "harness: ragdoll stairs: state t=%d round=%d flight=%d %s at %.2f,%.2f,%.2f onFloor=%b pelvis %.2f m over the ground", System.currentTimeMillis(), round, l.flight, s, l.z.getX(), l.z.getY(), l.z.getZ(),
                  l.z.isOnFloor(), d[1]));
         }
      }
   }

   private static void end() {
      IsoCell cell = IsoWorld.instance.currentCell;
      for (Fall l : falls) {
         boolean alive = !l.z.isDead() && l.z.getCurrentSquare() != null;
         float[] d = depth(l.z);
         ragdolls += l.ragdoll ? 1 : 0;
         gotUp += l.up ? 1 : 0;
         Log.info(String.format(Locale.ROOT, "harness: ragdoll stairs: end round=%d flight=%d ragdoll=%b gotUp=%b alive=%b state=%s at %.2f,%.2f,%.2f went %.2f squares; deepest bone under the ground %.2f m, at the end %.2f m", round, l.flight, l.ragdoll, l.up, alive,
               l.z.getCurrentActionContextStateName(), l.z.getX(), l.z.getY(), l.z.getZ(), l.z.getY() - l.y0, l.deepest, d[0]));
         if (l.rose != 0L) {
            Log.info(String.format(Locale.ROOT, "harness: ragdoll stairs: rose round=%d flight=%d lowest bone at most %.0f cm over the ground (%.2f s above 20 cm), at least %.0f cm; pelvis at most %.0f cm in one frame; its own height at most %.2f levels off", round, l.flight,
                  l.over * 100F, l.overS, l.under * 100F, l.jump * 100F, l.behind));
         }
      }
      for (int z = 0; z < 2; z++) {
         for (int y = py - 12; y <= py + 4; y++) {
            for (int x = px - 8; x <= px + 8; x++) {
               IsoGridSquare g = cell.getGridSquare(x, y, z);
               if (g == null) {
                  continue;
               }
               for (IsoMovingObject o : g.getStaticMovingObjects()) {
                  if (o instanceof IsoDeadBody b) {
                     corpses++;
                     Log.info(String.format(Locale.ROOT, "harness: ragdoll stairs: corpse round=%d on %d,%d,%d at %.2f,%.2f,%.2f ragdollFall=%b steps under it %.2f", round, x, y, z, b.getX(), b.getY(), b.getZ(), b.ragdollFall, ground(b.getX(), b.getY(), b.getZ())));
                  }
               }
            }
         }
      }
   }

   static String summary() {
      return rounds > 0 ? "\nragdoll_stairs=rounds " + round + " falls " + total + " as ragdolls " + ragdolls + " got up " + gotUp + " corpses " + corpses : "";
   }
}
