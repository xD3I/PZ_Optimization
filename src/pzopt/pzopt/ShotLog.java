package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

/**
 * Dev (gtw-simcap, 2026-12-04): one line per round of the showcase=horde rig in Zomboid/pzopt-shotlog.out
 * ({@code devShotLog}). Everything here runs on the game thread inside the simulation step (Showcase.tick), so a capped
 * run and a locked run record the same moments.
 *
 * <p>Per round: the trigger-down moment (time, step, target id, distance, action state, health, dying / dead / on the
 * floor, hit by an earlier round in the last 300 ms, zombies within 2 and 5 tiles), the step the round was seen leaving
 * (the ammo counter), the aim error then (screen pixels between the aim point the game's mouse has and the target's head
 * bone), and the result: which zombie lost health within 300 ms of the round (the target or another), how much, killed.
 * A killing round also gets the time to the rig's next trigger press. harness/shotlog.py reads it.
 */
public final class ShotLog {
   public static final boolean ON = Config.DEV_SHOT_LOG;

   private static final long WINDOW_NS = 300_000_000L;
   private static final zombie.iso.Vector3 head = new zombie.iso.Vector3();
   private static final Map<IsoZombie, float[]> health = new IdentityHashMap<>(); // {health, dead 0/1}
   private static final ArrayList<Round> rounds = new ArrayList<>();
   private static long t0Ns, step;
   private static Press press;
   private static Round lastKill;

   private record Press(long ns, long step, IsoZombie z, int id, float dist, String state, float hp, boolean dying, boolean dead, boolean floor,
         boolean hit300, int near2, int near5, int part) {
   }

   private static final class Round {
      Press p;
      long ns, step;
      float aimErr = -1F;
      String weapon;
      int hitId = -1;
      boolean hitTarget, killed, otherHit;
      float dmg;
      int hits;
      float nextMs = -1F;
   }

   private ShotLog() {
   }

   /** Showcase.spawnHorde: time zero of the log. */
   public static void start(long nowNs) {
      t0Ns = nowNs;
   }

   /** Showcase.aimedTrigger, the trigger goes down at {@code z}. */
   public static void press(IsoPlayer p, long nowNs, IsoZombie z, int part, Long lastShotAtZ, java.util.List<IsoZombie> a, java.util.List<IsoZombie> b) {
      if (z == null) return;
      int n2 = 0, n5 = 0;
      for (int i = 0; i < a.size() + b.size(); i++) {
         IsoZombie o = i < a.size() ? a.get(i) : b.get(i - a.size());
         if (o == null || o.isDead()) continue;
         double r = Math.hypot(o.getX() - p.getX(), o.getY() - p.getY());
         if (r < 2) n2++;
         if (r < 5) n5++;
      }
      String st;
      try {
         st = z.getActionStateName();
      } catch (Throwable t) {
         st = "?";
      }
      press = new Press(nowNs, step, z, z.getID(), (float)Math.hypot(z.getX() - p.getX(), z.getY() - p.getY()), st, z.getHealth(),
            !z.isDead() && (z.getHealth() <= 0F || z.isRagdollSimulationActive()), z.isDead(), z.isOnFloor(),
            lastShotAtZ != null && nowNs - lastShotAtZ < WINDOW_NS, n2, n5, part);
      if (lastKill != null && lastKill.nextMs < 0F) lastKill.nextMs = (nowNs - lastKill.ns) / 1e6F;
      lastKill = null;
   }

   /** Showcase.roundFired: the ammo counter saw a round leave; aim error against the pressed target's head now. */
   public static void round(long nowNs, int aimX, int aimY) {
      Round r = new Round();
      r.p = press;
      r.ns = nowNs;
      r.step = step;
      IsoPlayer pl = IsoPlayer.getInstance();
      r.weapon = pl == null || pl.getPrimaryHandItem() == null ? "-" : pl.getPrimaryHandItem().getType();
      if (press != null && press.z() != null) {
         try {
            IsoZombie z = press.z();
            zombie.CombatManager.getBoneWorldPos(z, "Bip01_Head", head);
            float zoom = zombie.core.Core.getInstance().getZoom(0);
            float hx = (zombie.iso.IsoUtils.XToScreen(head.x, head.y, head.z, 0) - zombie.iso.IsoCamera.getOffX(0)) / zoom;
            float hy = (zombie.iso.IsoUtils.YToScreen(head.x, head.y, head.z, 0) - zombie.iso.IsoCamera.getOffY(0)) / zoom;
            r.aimErr = (float)Math.hypot(aimX - hx, aimY - hy);
         } catch (Throwable ignored) {
         }
      }
      rounds.add(r);
   }

   /** Showcase.tick, once per step: health changes of every horde zombie, credited to the latest round within 300 ms. */
   public static void step(long nowNs, java.util.List<IsoZombie> a, java.util.List<IsoZombie> b) {
      step++;
      for (int i = 0; i < a.size() + b.size(); i++) {
         IsoZombie o = i < a.size() ? a.get(i) : b.get(i - a.size());
         if (o != null && !health.containsKey(o)) health.put(o, new float[] {o.getHealth(), o.isDead() ? 1F : 0F});
      }
      Round last = rounds.isEmpty() ? null : rounds.get(rounds.size() - 1);
      boolean credit = last != null && nowNs - last.ns < WINDOW_NS;
      var it = health.entrySet().iterator();
      while (it.hasNext()) {
         var e = it.next();
         IsoZombie z = e.getKey();
         float[] s = e.getValue();
         float hp = z.getHealth();
         boolean dead = z.isDead() || hp <= 0F;
         float d = s[0] - hp;
         boolean newlyDead = dead && s[1] == 0F;
         if (credit && (d > 1e-4F || newlyDead)) {
            last.hits++;
            last.dmg += Math.max(0F, d);
            boolean isTarget = last.p != null && last.p.z() == z;
            if (isTarget || last.hitId < 0) {
               last.hitId = z.getID();
               last.hitTarget = isTarget;
            }
            if (!isTarget) last.otherHit = true;
            if (newlyDead) {
               last.killed = true;
               lastKill = last;
            }
         }
         s[0] = hp;
         s[1] = dead ? 1F : 0F;
         if (z.isDead() && z.getCurrentSquare() == null) it.remove();
      }
   }

   private static final StringBuilder straggle = new StringBuilder();
   private static final Map<IsoZombie, float[]> lastPos = new IdentityHashMap<>(); // {x, y, step of the last move}

   /**
    * Showcase.tick, once per step: with 5 or fewer horde zombies left, each one's step, position, whether it moved since
    * the last step, its update tier (the scheduler's classification), the culled flag, action state and target, for
    * Zomboid/pzopt-straggle.out (the interp arm's stragglers: does a far zombie on a low tier still advance).
    */
   public static void straggle(long nowNs, IsoPlayer p, java.util.List<IsoZombie> a) {
      if (a.size() > 5 || p == null) return;
      for (IsoZombie z : a) {
         if (z == null || z.isDead()) continue;
         float[] lp = lastPos.get(z);
         boolean moved = lp == null || lp[0] != z.getX() || lp[1] != z.getY();
         if (lp == null) lastPos.put(z, lp = new float[3]);
         if (moved) lp[2] = step;
         lp[0] = z.getX();
         lp[1] = z.getY();
         String tier = "?";
         try {
            zombie.UpdateSchedulerSimulationLevel l = zombie.MovingObjectUpdateScheduler.instance.pzoptClassifySerial(z, zombie.GameWindow.averageFPS);
            tier = l == null ? "-" : l.name() + "/" + l.getFrameMod();
         } catch (Throwable ignored) {
         }
         String st;
         try {
            st = z.getActionStateName();
         } catch (Throwable t) {
            st = "?";
         }
         straggle.append(String.format(Locale.ROOT, "%.1f\t%d\t%d\t%.3f\t%.3f\t%.2f\t%b\t%d\t%s\t%b\t%s\t%s\n", (nowNs - t0Ns) / 1e6, step, z.getID(),
               z.getX(), z.getY(), Math.hypot(z.getX() - p.getX(), z.getY() - p.getY()), moved, (long)(step - lp[2]), tier, z.isSceneCulled(), st,
               z.getTarget() == null ? "-" : z.getTarget().getClass().getSimpleName()));
      }
   }

   /** Showcase's end: the file. */
   public static void write() {
      StringBuilder sb = new StringBuilder(
            "# pzopt shot log (devShotLog): one line per round; t = ms since the horde came; press_* = at trigger-down; aim_err px (screen, zoom-scaled) at the round; hit = id of the first zombie that lost health within 300 ms\n");
      sb.append("n\tt_ms\tstep\tpress_t_ms\tpress_step\ttgt\tdist\tstate\thp\tdying\tdead\tfloor\thit300\tnear2\tnear5\taim_part\taim_err\tweapon\thit\thit_tgt\tother_hit\thits\tdmg\tkilled\tnext_ms\n");
      int n = 0;
      for (Round r : rounds) {
         Press p = r.p;
         sb.append(String.format(Locale.ROOT, "%d\t%.1f\t%d\t", ++n, (r.ns - t0Ns) / 1e6, r.step));
         if (p == null) sb.append("-\t-\t-\t-\t-\t-\t-\t-\t-\t-\t-\t-\t-\t-\t");
         else sb.append(String.format(Locale.ROOT, "%.1f\t%d\t%d\t%.2f\t%s\t%.3f\t%b\t%b\t%b\t%b\t%d\t%d\t%s\t",
               (p.ns() - t0Ns) / 1e6, p.step(), p.id(), p.dist(), p.state(), p.hp(), p.dying(), p.dead(), p.floor(), p.hit300(), p.near2(), p.near5(),
               p.part() == zombie.core.physics.RagdollBodyPart.BODYPART_HEAD.ordinal() ? "head" : p.part() == zombie.core.physics.RagdollBodyPart.BODYPART_COUNT.ordinal() ? "none" : "body"));
         sb.append(String.format(Locale.ROOT, "%.1f\t%s\t%d\t%b\t%b\t%d\t%.3f\t%b\t%.0f\n", r.aimErr, r.weapon, r.hitId, r.hitTarget, r.otherHit, r.hits, r.dmg, r.killed, r.nextMs));
      }
      try {
         java.nio.file.Files.writeString(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-straggle.out").toPath(),
               "t_ms\tstep\tid\tx\ty\tdist\tmoved\tsteps_since_move\ttier\tculled\tstate\ttarget\n" + straggle);
      } catch (Exception e) {
         Log.warn("harness: showcase: pzopt-straggle.out write failed: " + e);
      }
      try {
         java.nio.file.Files.writeString(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-shotlog.out").toPath(), sb);
      } catch (Exception e) {
         Log.warn("harness: showcase: pzopt-shotlog.out write failed: " + e);
      }
   }
}
