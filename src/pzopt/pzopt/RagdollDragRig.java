package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.Vector3;
import zombie.iso.objects.IsoDeadBody;

/**
 * Harness rig {@code ragdoll_drag=head-back,legs-front,...} (2026-12-17, {@code ragdollDrag}): for every name a corpse is laid in front of the player, picked up
 * at that end through the game's own ISGrabCorpseAction, dragged along the same path with the movement keys (straight, a quarter turn, a stop, back the other way,
 * a short walk at the corpse), and laid down with the game's let-go. {@code ragdoll_drag_end}, one for all rounds or one per round: {@code lay} (default),
 * {@code abort} (the grapple is cut off), {@code fence} (a low fence is put on the player's square and the body thrown over it with the game's own
 * ISThrowCorpseOverFence), {@code off} (the setting goes off in mid drag, then laid down). The drawn skeletons are measured every frame the same way with the setting on and off: how far the hands are from the body, the lowest bone,
 * how much hands, head and feet shake. The route must not move the player.
 */
final class RagdollDragRig {
   /** World direction of the keys and the seconds they are held; {0, 0}: standing. Screen left is (-1, 1). */
   private static final float[][] PATH = {{0, 0, 0.7F}, {-1, 1, 3.0F}, {1, 1, 1.8F}, {0, 0, 0.9F}, {1, -1, 2.3F}, {0, 1, 1.0F}};
   private static final String[] BONES = {"Bip01_L_Hand", "Bip01_R_Hand", "Bip01_Head", "Bip01_L_Foot", "Bip01_R_Foot", "Bip01_Pelvis", "Bip01_Spine1", "Bip01_L_UpperArm", "Bip01_R_UpperArm", "Bip01_L_Forearm",
         "Bip01_R_Forearm", "Bip01_L_Calf", "Bip01_R_Calf", "Bip01_L_Toe0", "Bip01_R_Toe0", "Bip01_L_Thigh", "Bip01_R_Thigh", "Bip01_Spine"};
   private static String[] rounds; // null = flags not read yet
   private static String end;
   private static int round, leg, phase, dragged;
   private static boolean switched;
   private static zombie.iso.IsoObject fence;
   private static long phaseNs, legNs, logNs, lastNs;
   private static IsoDeadBody corpse;
   private static IsoZombie held;
   private static final float[][] was = new float[BONES.length][3], velocity = new float[BONES.length][3];
   private static int seen;
   private static long frames;
   private static double handSum, shakeSum;
   private static float handMost, lowest = 9F, shakeMost;

   private RagdollDragRig() {
   }

   static boolean active() {
      return rounds == null ? !HarnessFlags.get("ragdoll_drag", "").isBlank() : rounds.length > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (rounds != null && rounds.length == 0) {
         return;
      }
      try {
         if (rounds == null) {
            String s = HarnessFlags.get("ragdoll_drag", "").trim();
            rounds = s.isEmpty() ? new String[0] : s.split(",");
            end = HarnessFlags.get("ragdoll_drag_end", "lay").trim();
            if (rounds.length > 0) {
               zombie.SystemDisabler.zombiesDontAttack = true;
               p.setPrimaryHandItem(null);
               p.setSecondaryHandItem(null);
               clear(p, true);
               phaseNs = nowNs + 3_000_000_000L;
               Log.info("harness: ragdoll drag: " + s + " end=" + end + " ragdollDrag=" + Config.RAGDOLL_DRAG);
            }
            return;
         }
         step(p, nowNs);
         measure(p, nowNs);
      } catch (Throwable t) {
         Log.warn("harness: ragdoll drag rig: " + t);
         Showcase.releaseKeys();
         rounds = new String[0];
      }
   }

   private static void step(IsoPlayer p, long nowNs) {
      Showcase.releaseKeys();
      if (round >= rounds.length) {
         return;
      }
      switch (phase) {
         case 0 -> { // lay the body down beside the player
            if (nowNs < phaseNs) {
               return;
            }
            clear(p, false);
            lay(p, rounds[round].trim());
            next(1, nowNs + 800_000_000L);
         }
         case 1 -> { // face it and pick it up
            p.setForwardDirection(0.7071F, -0.7071F);
            if (nowNs < phaseNs) {
               return;
            }
            grab(p);
            Log.info(String.format(Locale.ROOT, "harness: ragdoll drag: grab t=%d round=%d kind=%s", System.currentTimeMillis(), round, rounds[round]));
            next(2, nowNs + 6_000_000_000L);
         }
         case 2 -> { // the game's pick-up animation
            held = p.getGrapplingTarget() instanceof IsoZombie z ? z : null;
            if (held != null && RagdollGrip.dragState(held.getCurrentActionContextStateName())) {
               dragged++;
               leg = 0;
               legNs = nowNs;
               Log.info(String.format(Locale.ROOT, "harness: ragdoll drag: start t=%d round=%d kind=%s state=%s canRagdoll=%b", System.currentTimeMillis(), round, rounds[round], held.getCurrentActionContextStateName(),
                     held.pzoptCanBeDraggedRagdoll()));
               next(3, 0L);
            } else if (nowNs > phaseNs) {
               Log.warn("harness: ragdoll drag: never dragged, player " + p.getCurrentActionContextStateName() + " corpse " + (held == null ? "-" : held.getCurrentActionContextStateName()));
               p.LetGoOfGrappled("Aborted");
               round++;
               next(0, nowNs + 2_000_000_000L);
            }
         }
         case 3 -> {
            float t = (nowNs - legNs) / 1e9F;
            if (t >= PATH[leg][2]) {
               leg++;
               legNs = nowNs;
               Log.info(String.format(Locale.ROOT, "harness: ragdoll drag: leg t=%d round=%d leg=%d moves=%b", System.currentTimeMillis(), round, leg, leg < PATH.length && (PATH[leg][0] != 0F || PATH[leg][1] != 0F)));
               if (leg >= PATH.length) {
                  Log.info(String.format(Locale.ROOT, "harness: ragdoll drag: let go t=%d round=%d %s", System.currentTimeMillis(), round, RagdollDrag.state()));
                  switch (ending()) {
                     case "abort" -> p.LetGoOfGrappled("Aborted");
                     case "fence" -> overFence(p);
                     default -> p.setDoGrappleLetGo();
                  }
                  next(4, nowNs + ("fence".equals(ending()) ? 5_500_000_000L : 2_300_000_000L)); // the throw is the longer animation
                  return;
               }
            }
            if (leg == 4 && "off".equals(ending()) && Config.RAGDOLL_DRAG && t > 1F) {
               Config.RAGDOLL_DRAG = false;
               switched = true;
               Log.info("harness: ragdoll drag: setting off in mid drag, " + RagdollDrag.state());
            }
            if (PATH[leg][0] != 0F || PATH[leg][1] != 0F) {
               Showcase.moveKeys(PATH[leg][0], PATH[leg][1]);
            }
         }
         case 4 -> { // what the game made of it
            if (nowNs < phaseNs) {
               return;
            }
            StringBuilder bodies = new StringBuilder();
            for (int y = p.getYi() - 4; y <= p.getYi() + 4; y++) {
               for (int x = p.getXi() - 4; x <= p.getXi() + 4; x++) {
                  var g = IsoWorld.instance.currentCell.getGridSquare(x, y, (int)p.getZ());
                  for (int i = 0; g != null && i < g.getStaticMovingObjects().size(); i++) {
                     if (g.getStaticMovingObjects().get(i) instanceof IsoDeadBody b) {
                        bodies.append(String.format(Locale.ROOT, " %.2f,%.2f,%.2f front=%b", b.getX(), b.getY(), b.getZ(), b.isFallOnFront()));
                     }
                  }
               }
            }
            Log.info(String.format(Locale.ROOT, "harness: ragdoll drag: after t=%d round=%d end=%s player=%s %.2f,%.2f grappling=%b ours=%s live=%d corpses:%s", System.currentTimeMillis(), round, ending(), p.getCurrentActionContextStateName(),
                  p.getX(), p.getY(), p.isGrappling(), RagdollDrag.state(), RagdollDrag.active(), bodies.length() == 0 ? " none" : bodies));
            if (switched) {
               Config.RAGDOLL_DRAG = true;
               switched = false;
            }
            if (fence != null) {
               var g = fence.getSquare();
               g.RemoveTileObject(fence);
               g.RecalcAllWithNeighbours(true);
               fence = null;
            }
            round++;
            next(0, nowNs);
         }
      }
   }

   private static String ending() {
      String[] all = end.split(",");
      return all[round % all.length].trim();
   }

   /** A low fence on the north edge of the player's square, and the body over it as the context menu does it. */
   private static void overFence(IsoPlayer p) {
      fence = p.getCurrentSquare().addTileObject(fenceTile());
      p.getCurrentSquare().RecalcAllWithNeighbours(true);
      action("ISThrowCorpseOverFence", p, fence, zombie.iso.IsoDirections.N);
      Log.info("harness: ragdoll drag: over the fence " + fence.getSprite().getName() + " at " + p.getCurrentSquare().getX() + "," + p.getCurrentSquare().getY());
   }

   private static String fenceTile() {
      for (int i = 0; i < 128; i++) {
         var s = zombie.iso.sprite.IsoSpriteManager.instance.namedMap.get("fencing_01_" + i);
         if (s != null && s.getProperties().has(zombie.iso.SpriteDetails.IsoFlagType.HoppableN) && !s.getProperties().has(zombie.iso.SpriteDetails.IsoFlagType.HoppableW)) {
            return "fencing_01_" + i;
         }
      }
      throw new IllegalStateException("no low fence tile");
   }

   /** As the player does it: the game's own ISGrabCorpseAction in the action queue (it turns to the body, kneels, then calls pickUpCorpse). */
   private static void grab(IsoPlayer p) {
      action("ISGrabCorpseAction", p, corpse);
   }

   /** {@code ISTimedActionQueue.add(name:new(args))}. */
   private static void action(String name, Object... args) {
      var type = (se.krka.kahlua.vm.KahluaTable)LuaManager.env.rawget(name);
      var queue = (se.krka.kahlua.vm.KahluaTable)LuaManager.env.rawget("ISTimedActionQueue");
      Object[] with = new Object[args.length + 1];
      with[0] = type;
      System.arraycopy(args, 0, with, 1, args.length);
      Object[] made = LuaManager.caller.pcall(LuaManager.thread, type.rawget("new"), with);
      if (made == null || made.length < 2 || !Boolean.TRUE.equals(made[0])) {
         throw new IllegalStateException(name + ":new failed " + (made != null && made.length > 1 ? made[1] : ""));
      }
      Object[] added = LuaManager.caller.pcall(LuaManager.thread, queue.rawget("add"), new Object[] {made[1]});
      if (added == null || added.length == 0 || !Boolean.TRUE.equals(added[0])) {
         throw new IllegalStateException("ISTimedActionQueue.add failed " + (added != null && added.length > 1 ? added[1] : ""));
      }
   }

   private static void next(int to, long at) {
      phase = to;
      phaseNs = at;
   }

   /** A dead body to the right of the player on the screen, its head or its legs towards them, on its back or its front. */
   private static void lay(IsoPlayer p, String kind) {
      boolean head = kind.startsWith("head"), front = kind.endsWith("front");
      float x = p.getX() + 0.6F, y = p.getY() - 0.6F, s = head == front ? -1F : 1F; // the game picks the end from the body's bearing (pickUpBody/to_pickUpBody-*.xml)
      var list = LuaManager.GlobalObject.addZombiesInOutfit((int)x, (int)y, (int)p.getZ(), 1, null, 50);
      IsoZombie z = list.get(0);
      z.setX(x);
      z.setY(y);
      z.setForwardDirection(s * 0.7071F, -s * 0.7071F);
      z.setFallOnFront(front);
      z.setOnFloor(true);
      z.setHealth(0F);
      AnimationPlayer a = z.getAnimationPlayer();
      a.setTargetAngle((float)Math.atan2(-s, s));
      a.setAngleToTarget();
      corpse = new IsoDeadBody(z, false);
      corpse.setFallOnFront(front);
      LiquidBleeding.died(z, corpse); // liquidBleeding: it was killed just now
      int cut = Integer.parseInt(HarnessFlags.get("ragdoll_drag_cut", "0").trim());
      if (cut != 0) { // ragdollLimbs: a corpse that has lost these parts (a bit each)
         corpse.getModData().rawset(RagdollLimbs.KEY, (double)cut);
      }
   }

   /** Nobody else in the picture. */
   private static void clear(IsoPlayer p, boolean all) {
      IsoCell cell = IsoWorld.instance.currentCell;
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         if (z != held || all) {
            z.removeFromWorld();
            z.removeFromSquare();
         }
      }
      for (int y = p.getYi() - 14; y <= p.getYi() + 14; y++) {
         for (int x = p.getXi() - 14; x <= p.getXi() + 14; x++) {
            var g = cell.getGridSquare(x, y, (int)p.getZ());
            if (g != null) {
               for (IsoMovingObject o : new ArrayList<>(g.getStaticMovingObjects())) {
                  if (o instanceof IsoDeadBody b) {
                     g.removeCorpse(b, false);
                  }
               }
            }
         }
      }
      held = null;
   }

   private static void measure(IsoPlayer p, long nowNs) {
      boolean on = phase == 3 && held != null && held.hasAnimationPlayer() && held.isBeingGrappled();
      float dt = (nowNs - lastNs) / 1e9F;
      lastNs = nowNs;
      if (!on) {
         seen = 0;
         return;
      }
      Vector3 v = new Vector3(), w = new Vector3();
      float hand = 0F;
      for (int h = 0; h < 2; h++) {
         bone(p, h, v);
         float best = 9F;
         for (int b = 2; b < BONES.length; b++) {
            bone(held, b, w);
            float x = v.x - w.x, y = v.y - w.y, z = (v.z - w.z) * 2.44949F;
            best = Math.min(best, (float)Math.sqrt(x * x + y * y + z * z));
         }
         hand = Math.max(hand, best);
      }
      float low = 9F, shake = 0F;
      for (int b = 0; b < BONES.length; b++) {
         bone(held, b, w);
         float[] at = {w.x, w.y, w.z * 2.44949F};
         low = Math.min(low, at[2] - held.getZ() * 2.44949F);
         float a = 0F;
         for (int k = 0; k < 3; k++) {
            float s = dt > 0F ? (at[k] - was[b][k]) / dt : 0F, d = s - velocity[b][k];
            a += d * d;
            velocity[b][k] = s;
            was[b][k] = at[k];
         }
         shake = seen >= 2 && b < 5 ? Math.max(shake, (float)Math.sqrt(a)) : shake;
      }
      seen++;
      if (seen > 3) {
         frames++;
         handSum += hand;
         handMost = Math.max(handMost, hand);
         lowest = Math.min(lowest, low);
         shakeSum += shake;
         shakeMost = Math.max(shakeMost, shake);
      }
      if (nowNs - logNs >= 250_000_000L) {
         logNs = nowNs;
         bone(held, 2, v);
         Log.info(String.format(Locale.ROOT, "harness: ragdoll drag: at t=%d round=%d leg=%d player=%.2f,%.2f dir=%.0f corpse=%.2f,%.2f,%.3f angle=%.0f hand_cm=%.1f low_cm=%.1f shake=%.2f head_up_cm=%.0f | %s", System.currentTimeMillis(),
               round, leg, p.getX(), p.getY(), p.getDirectionAngle(), held.getX(), held.getY(), held.getZ(), Math.toDegrees(held.getAnimationPlayer().getAngle()), hand * 100F, low * 100F, shake, (v.z - held.getZ()) * 244.9F, RagdollDrag.state()));
      }
   }

   private static void bone(zombie.characters.IsoGameCharacter c, int b, Vector3 out) {
      Model.boneToWorldCoords(c, c.getAnimationPlayer().getSkinningBoneIndex(BONES[b], 0), out);
   }

   static String summary() {
      return rounds == null || rounds.length == 0 ? "" : String.format(Locale.ROOT, "\nragdoll_drag=rounds %d dragged %d frames %d hand_cm mean %.1f max %.1f lowest_bone_cm %.1f shake_m_s mean %.3f max %.2f", round, dragged, frames,
            frames == 0L ? 0.0 : handSum / frames * 100.0, handMost * 100F, lowest * 100F, frames == 0L ? 0.0 : shakeSum / frames, shakeMost);
   }
}
