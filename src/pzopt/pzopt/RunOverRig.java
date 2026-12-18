package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoWorld;
import zombie.vehicles.BaseVehicle;

/**
 * Harness rig {@code run_over=x,gap,groups} (2026-12-17, ragdollJoints / ragdollMuscles; mode=drive on a path running east): groups of four
 * standing zombies across the lane, the first at tile x, one every {@code gap} tiles, put there when the car is {@code run_over_ahead}
 * (40) tiles away. They have next to no health, so the hit kills them and the game hands them to the ragdoll; everything else is the game's own
 * vehicle hit. Group 1 faces the car, 2 stands sideways, 3 turns its back, then again. Every hit is logged with its epoch time, the car's speed and place.
 * Needs {@code avoid_zombies=false}, or the path pilot drives round them.
 */
final class RunOverRig {
   private static final float[][] SPOT = {{0.3F, -1.1F}, {0F, -0.4F}, {0.5F, 0.4F}, {0.2F, 1.1F}}; // tiles ahead, tiles across
   private static int groups = -1; // -1 = flags not read yet, 0 = off
   private static float firstX, gap, ahead, laneY;
   private static int made, hits, ragdolls;
   private static long lastClearNs;

   /** ride: seconds on or against the moving car since the hit, seconds at a time, the longest of those. */
   private record Stand(IsoZombie z, int group, int i, boolean[] hit, float[] ride, Track track) {
   }

   private static final ArrayList<Stand> all = new ArrayList<>();

   private RunOverRig() {
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (groups == 0) {
         return;
      }
      try {
         if (groups < 0) {
            String flag = HarnessFlags.get("run_over", "").trim();
            if (flag.isEmpty()) {
               groups = 0;
               return;
            }
            String[] f = flag.split(",");
            firstX = Float.parseFloat(f[0]);
            gap = Float.parseFloat(f[1]);
            groups = Integer.parseInt(f[2].trim());
            ahead = Float.parseFloat(HarnessFlags.get("run_over_ahead", "40"));
            laneY = Float.parseFloat(HarnessFlags.get("path", "0,0").split("/")[0].split(",")[1]);
            zombie.SystemDisabler.zombiesDontAttack = true;
            RagdollWatch.start();
            Log.info("harness: run over: " + groups + " groups from " + firstX + " every " + gap + " joints=" + Config.RAGDOLL_JOINTS + " muscles=" + Config.RAGDOLL_MUSCLES);
         }
         RagdollWatch.tick(nowNs);
         if (nowNs - lastClearNs > 500_000_000L) {
            lastClearNs = nowNs;
            for (IsoZombie z : new ArrayList<>(IsoWorld.instance.currentCell.getZombieList())) { // only the groups stand on the road
               if (all.stream().noneMatch(s -> s.z == z)) {
                  z.removeFromWorld();
                  z.removeFromSquare();
               }
            }
         }
         while (made < groups && firstX + made * gap - p.getX() < ahead) {
            spawn(made++);
         }
         BaseVehicle car = p.getVehicle();
         lastNs = rideNs;
         rideNs = nowNs;
         for (Stand s : all) {
            if (s.hit[0]) {
               ride(s, car, nowNs);
               continue;
            }
            if (s.z.isDead() || s.z.isRagdoll() || s.z.isKnockedDown()) {
               s.hit[0] = true;
               hits++;
               boolean rag = s.z.isRagdoll() || s.z.canRagdoll();
               ragdolls += rag ? 1 : 0;
               Log.info(String.format(Locale.ROOT, "harness: run over: hit t=%d group=%d i=%d ragdoll=%b dead=%b kmh=%.1f car=%.2f,%.2f state=%s", System.currentTimeMillis(), s.group, s.i, rag,
                     s.z.isDead(), car == null ? 0F : car.getCurrentAbsoluteSpeedKmHour(), p.getX(), p.getY(), s.z.getCurrentActionContextStateName()));
            } else {
               int way = s.group % 3;
               s.z.setForwardDirection(way == 0 ? -1F : way == 2 ? 1F : 0F, way == 1 ? 1F : 0F);
            }
         }
      } catch (Throwable t) {
         Log.warn("harness: run over: " + t);
         groups = 0;
      }
   }

   /** A riding body as drawn, in the car's frame, the last three frames. */
   private static final class Track {
      boolean on;
      int frames;
      final float[][] at = new float[3][BONES.length * 3];
   }

   private static final String[] BONES = {"Bip01_Pelvis", "Bip01_Head", "Bip01_L_Calf", "Bip01_R_Calf", "Bip01_L_Forearm", "Bip01_R_Forearm"};
   private static final zombie.iso.Vector3 BONE = new zombie.iso.Vector3();
   private static final ArrayList<Float> shake = new ArrayList<>(), twitch = new ArrayList<>();

   /**
    * Right before the frame is drawn, every value at what it is drawn with: how far each body on the car is from going on as it did in the two frames before (cm, seen from
    * the car). The whole body together = shake, a limb against the body = twitch.
    */
   static void shown() {
      if (groups <= 0) {
         return;
      }
      IsoPlayer p = IsoPlayer.players[0];
      BaseVehicle car = p == null ? null : p.getVehicle();
      for (Stand s : all) {
         Track t = s.track;
         var player = s.hit[0] && t.on && car != null && s.z.isRagdoll() ? s.z.getAnimationPlayer() : null;
         if (player == null || !player.isReady()) {
            t.frames = 0;
            continue;
         }
         float[] now = t.at[t.frames % 3], a = t.at[(t.frames + 2) % 3], b = t.at[(t.frames + 1) % 3]; // one, two frames ago
         car.getForwardVector(FORWARD);
         float n = Math.max(0.01F, (float)Math.hypot(FORWARD.x, FORWARD.z)), fx = FORWARD.x / n, fy = FORWARD.z / n;
         for (int k = 0; k < BONES.length; k++) {
            zombie.core.skinnedmodel.model.Model.boneToWorldCoords(s.z, player.getSkinningBoneIndex(BONES[k], 0), BONE);
            float dx = BONE.x - car.getX(), dy = BONE.y - car.getY();
            now[k * 3] = dx * fx + dy * fy;
            now[k * 3 + 1] = dy * fx - dx * fy;
            now[k * 3 + 2] = (BONE.z - car.getZ()) * 2.44F;
         }
         if (++t.frames < 3) {
            continue;
         }
         float[] all3 = new float[3], each = new float[now.length];
         for (int k = 0; k < now.length; k++) {
            each[k] = now[k] - 2F * a[k] + b[k];
            all3[k % 3] += each[k] / BONES.length;
         }
         shake.add(100F * (float)Math.sqrt(all3[0] * all3[0] + all3[1] * all3[1] + all3[2] * all3[2]));
         float most = 0F;
         for (int k = 0; k < now.length; k += 3) {
            float x = each[k] - all3[0], y = each[k + 1] - all3[1], z = each[k + 2] - all3[2];
            most = Math.max(most, x * x + y * y + z * z);
         }
         twitch.add(100F * (float)Math.sqrt(most));
      }
   }

   private static String spread(ArrayList<Float> v) {
      if (v.isEmpty()) {
         return "none";
      }
      java.util.Collections.sort(v);
      double sum = 0;
      for (float f : v) {
         sum += f;
      }
      int n = v.size();
      return String.format(Locale.ROOT, "mean %.2f median %.2f p95 %.2f max %.1f cm", sum / n, v.get(n / 2), v.get(n * 95 / 100), v.get(n - 1));
   }

   private static final org.joml.Vector3f FORWARD = new org.joml.Vector3f();
   private static long rideNs, lastNs;

   private static void ride(Stand s, BaseVehicle car, long nowNs) {
      float dt = Math.min(0.1F, (nowNs - lastNs) / 1.0E9F);
      boolean on = false;
      if (car != null && Math.abs(car.getCurrentAbsoluteSpeedKmHour()) > 8F && s.z.isRagdoll()) {
         car.getForwardVector(FORWARD);
         float dx = s.z.getX() - car.getX(), dy = s.z.getY() - car.getY(), n = Math.max(0.01F, (float)Math.hypot(FORWARD.x, FORWARD.z));
         float along = (dx * FORWARD.x + dy * FORWARD.z) / n, across = (-dx * FORWARD.z + dy * FORWARD.x) / n;
         on = Math.abs(along) < 2.9F && Math.abs(across) < 1.1F; // a car is about 4.8 x 1.8 tiles
      }
      s.track.on = on;
      s.ride[1] = on ? s.ride[1] + dt : 0F;
      s.ride[0] += on ? dt : 0F;
      s.ride[2] = Math.max(s.ride[2], s.ride[1]);
   }

   private static void spawn(int g) {
      for (int i = 0; i < SPOT.length; i++) {
         float x = firstX + g * gap + SPOT[i][0], y = laneY + SPOT[i][1];
         var list = LuaManager.GlobalObject.addZombiesInOutfit((int)x, (int)y, 0, 1, null, 50);
         if (list == null || list.isEmpty()) {
            Log.warn("harness: run over: no zombie at " + x + "," + y);
            continue;
         }
         IsoZombie z = list.get(0);
         z.setX(x);
         z.setY(y);
         z.setUseless(true);
         z.setHealth(0.01F);
         all.add(new Stand(z, g, i, new boolean[1], new float[3], new Track()));
      }
   }

   static String summary() {
      if (groups <= 0) {
         return "";
      }
      StringBuilder each = new StringBuilder();
      float sum = 0F, most = 0F;
      int two = 0;
      for (Stand s : all) {
         if (s.hit[0]) {
            sum += s.ride[0];
            most = Math.max(most, s.ride[2]);
            two += s.ride[2] > 2F ? 1 : 0;
            each.append(String.format(Locale.ROOT, " %.1f", s.ride[0]));
         }
      }
      return String.format(Locale.ROOT, "\nrun_over_ride=mean %.2f s, longest at a time %.1f s, over 2 s %d of %d; each:%s", sum / Math.max(1, hits), most, two, hits, each)
            + "\nrun_over_shake=" + spread(shake) + "; twitch " + spread(twitch) + "; body frames " + shake.size() + " ride_bits=" + Config.DEV_RAGDOLL_RIDE
            + "\nrun_over=groups " + made + " zombies " + all.size() + " hit " + hits + " ragdolls " + ragdolls;
   }
}
