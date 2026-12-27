package pzopt;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoCamera;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.PlayerCamera;
import zombie.vehicles.BaseVehicle;

/**
 * Interpolated drawing under the simulation-rate cap ({@code simInterp}, gtw-simcap 2026-12-04, needs {@code simRateHz},
 * off by default). The cap steps the simulation at most N times a second; every frame in between would show the same
 * world. With this key each frame draws the moving objects (characters: zombies, players, animals; vehicles with their
 * seated characters) and player 0's camera at the blend of their states after the last two completed steps, at the
 * frame's own time minus one step interval: the picture moves evenly in time, one step (1 / N s) behind the simulation.
 *
 * <p>The pattern is pzopt.VehicleSmooth's: {@link #afterStep} records every object's state at the end of a step;
 * {@link #beforeRender} (GameWindow.frameStep, before renderInternal) puts the shown values in, {@link #afterRender} puts
 * the simulation's values back right after renderInternal, so no simulation code (the next step, the lighting thread's
 * update, Lua tick events) ever reads an interpolated value. Everything the render phase reads (the frame workers, the
 * character draw preparation, the camera's frame state) runs inside renderInternal and sees one consistent set.
 *
 * <p>Resets (drawn at the simulation's state, no blend): an object new in the last step, one that moved by more than
 * {@link #JUMP} tiles in a step (teleport, spawn), one whose floor changed (level change), a character seated in a vehicle
 * whose vehicle is not blended (seat change: it follows its vehicle's blend instead), one moved between the step and the
 * render by something else, objects with {@code pzoptNoInterp} in their mod data ({@code setVariable} not needed: the
 * opt-out is {@link #optOut}). The camera resets on a jump of more than {@link #CAM_JUMP} offscreen pixels in a step
 * (camera cut). Poses, facing and animation stay at the step rate in this first version.
 */
public final class SimInterp {
   private SimInterp() {
   }

   /** simInterp with the cap configured; both keys are live since 2026-12-06 (GtwLive): read per step and per frame. */
   public static boolean enabled() {
      return Config.SIM_INTERP && Config.SIM_RATE_HZ > 0;
   }

   /**
    * simInterp / simRateHz switched off while the game runs (game thread, from {@link #afterStep} or {@link #beforeRender}
    * once the keys read off): the tracks of every character and vehicle and the camera's last two steps are dropped, so
    * nothing is held for objects that leave the cell meanwhile and a later switch-on starts clean (every object new: drawn
    * where the simulation has it until its second step). Never while a blend is shown (afterRender has run first).
    */
   private static void dropTracks() {
      if (!recorded) {
         return;
      }
      recorded = false;
      TRACKS.clear();
      lastStepNs = prevStepNs = 0L; // alpha() shows the latest state until two steps are known
      camStamp = camPrevStamp = Long.MIN_VALUE / 2; // the camera blends again once two steps after the switch are recorded
      camPX = camPY = camCX = camCY = 0f;
   }

   private static boolean recorded; // afterStep has recorded since the last dropTracks
   static final float JUMP = 1.5f;
   static final float CAM_JUMP = 400f;

   /** A per-object opt-out (a mod or a rig: draw this object at its simulation state). */
   private static final java.util.Set<IsoMovingObject> OPT_OUT = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

   public static void optOut(IsoMovingObject o, boolean out) {
      if (out) {
         OPT_OUT.add(o);
      } else {
         OPT_OUT.remove(o);
      }
   }

   static final class Track {
      float px, py, pz, cx, cy, cz;
      final Quaternionf prot = new Quaternionf(), crot = new Quaternionf();
      final Vector3f porg = new Vector3f(), corg = new Vector3f();
      long stamp, prevStamp;
      // characters: the last two positions the simulation CHANGED (a zombie in a lower update tier moves every 2nd-16th
      // step, by that many steps' worth): blended over its own update gap, not the step's
      long pNs, cNs, changeStamp;
      float off; // simSlice: how long after its step's grid time this character is updated (ns, smoothed): it is drawn that much later
   }

   /** Steps a character may skip and still count as moving (the update tiers' 1/2 and 1/4). */
   static final int MAX_GAP = 4;

   /**
    * The time the previous position of a character that just changed counts from: its last change when that is at most
    * MAX_GAP steps back (an update tier skipped steps), else one step interval before this step (it starts moving now).
    */
   static long prevChangeNs(long gapSteps, long lastChangeNs, long stepNs, long intervalNs) {
      return gapSteps <= MAX_GAP && lastChangeNs > 0L ? lastChangeNs : stepNs - intervalNs;
   }

   /** A character's blend: the state of time now - its own update gap, between its last two changes. */
   static float charAlpha(long nowNs, long pNs, long cNs) {
      long span = cNs - pNs;
      if (span <= 0L || pNs == 0L) {
         return 1f;
      }
      float a = (float)(nowNs - cNs) / (float)span;
      return a < 0f ? 0f : (a > 1f ? 1f : a);
   }

   static final class Saved {
      IsoMovingObject o;
      float x, nx, y, ny, z, lz;
      final zombie.core.physics.Transform jni = new zombie.core.physics.Transform();
      boolean vehicle;
   }

   private static float late; // simSlice: the step's own frame starts this long after the grid time (ns, smoothed)

   /** simSlice: a delay that follows later arrivals quickly and earlier ones slowly, so that the drawn time never stalls. Pure. */
   static float follow(float off, long seenNs) {
      float d = seenNs - off;
      return Math.max(0f, off + d * (d > 0f ? 0.2f : 0.03f));
   }

   /** The frame's own step part moved zombies (or a flush did, before the next step's values are taken): their new positions. */
   static void slicesMoved() {
      if (!recorded || broken || !enabled()) {
         return;
      }
      long now = SimCap.frameStartNs();
      for (Map.Entry<IsoMovingObject, Track> e : TRACKS.entrySet()) {
         Track t = e.getValue();
         IsoMovingObject o = e.getKey();
         if (t.stamp == stamp && o instanceof IsoGameCharacter && (o.getX() != t.cx || o.getY() != t.cy || o.getZ() != t.cz)) {
            sliceMoved(t, o, now);
         }
      }
   }

   private static void sliceMoved(Track t, IsoMovingObject o, long nowNs) {
      t.off = follow(t.off, Math.max(0L, nowNs - lastStepNs));
      changed(t, o.getX(), o.getY(), o.getZ(), lastStepNs);
   }

   private static IdentityHashMap<IsoMovingObject, Track> TRACKS = new IdentityHashMap<>();
   private static int tracksPeak; // the most tracks this map has held: its table never shrinks and every frame walks it
   private static final ArrayList<Saved> SHOWN = new ArrayList<>();
   private static final ArrayList<Saved> POOL = new ArrayList<>();
   private static long stamp;

   /** RagdollRide: the simulation steps recorded so far, and an object's states at the last two. */
   static long steps() {
      return stamp;
   }

   static Track track(IsoMovingObject o) {
      return TRACKS.get(o);
   }

   private static long lastStepNs, prevStepNs;
   private static float camPX, camPY, camCX, camCY;
   private static long camStamp, camPrevStamp;
   private static boolean camSaved;
   private static float camSavedX, camSavedY;
   private static boolean broken;
   private static MethodHandle updateTransform;
   private static final Vector3f SEAT = new Vector3f();
   private static final Quaternionf QA = new Quaternionf();
   static float lastAlpha = -1f;

   /** The blend fraction of a frame at {@code nowNs}: the state of time now - one step interval, between the steps. */
   static float alpha(long nowNs, long prevNs, long lastNs, long intervalNs) {
      long span = lastNs - prevNs;
      if (span <= 0L || prevNs == 0L) {
         return 1f;
      }
      float a = (float)(nowNs - intervalNs - prevNs) / (float)span;
      return a < 0f ? 0f : (a > 1f ? 1f : a);
   }

   /** SimCap.exitStep (game thread, the step done, the frame's values back): record the step's states. */
   public static void afterStep(long stepNs) {
      if (!enabled()) {
         dropTracks();
         return;
      }
      if (broken || IsoWorld.instance == null || IsoWorld.instance.currentCell == null) {
         return;
      }
      recorded = true;
      boolean grid = SimSlice.allowed() && SimCap.gridNs() > 0L;
      if (grid) {
         late = follow(late, Math.max(0L, stepNs - SimCap.gridNs()));
         stepNs = SimCap.gridNs();
      } else {
         late = 0f;
      }
      stamp++;
      prevStepNs = lastStepNs;
      lastStepNs = stepNs;
      if (Calm.view) { // calmZombies: nobody sees a calm zombie, no track; once it wakes it is an object new in the last step
         Calm.sync();
         IsoMovingObject[] act = Calm.act;
         for (int i = 0, k = Calm.actN; i < k; i++) {
            record(act[i], stepNs, grid);
         }
      } else {
         for (IsoMovingObject o : IsoWorld.instance.currentCell.getObjectList()) {
            record(o, stepNs, grid);
         }
      }
      tracksPeak = Math.max(tracksPeak, TRACKS.size());
      for (Iterator<Map.Entry<IsoMovingObject, Track>> it = TRACKS.entrySet().iterator(); it.hasNext();) {
         if (it.next().getValue().stamp != stamp) {
            it.remove(); // gone from the cell
         }
      }
      if (Calm.view && tracksPeak > 256 && TRACKS.size() < tracksPeak / 4) {
         TRACKS = new IdentityHashMap<>(TRACKS);
         tracksPeak = TRACKS.size();
      }
      PlayerCamera cam = IsoCamera.cameras[0];
      if (cam != null) {
         camPX = camCX;
         camPY = camCY;
         camPrevStamp = camStamp;
         camCX = cam.offX;
         camCY = cam.offY;
         panPX = panCX;
         panPY = panCY;
         panCX = cam.rightClickX;
         panCY = cam.rightClickY;
         follows = false;
         IsoPlayer p = IsoPlayer.players[0];
         if (p != null && SimCap.extra()) { // is the step's camera the one PlayerCamera.center gives?
            float z = IsoCamera.frameState.calculateCameraZ(p);
            float ex = IsoUtils.XToScreen(p.getX(), p.getY(), z, 0) - IsoCamera.getOffscreenWidth(0) / 2.0F + IsoCamera.playerOffsetX;
            float ey = IsoUtils.YToScreen(p.getX(), p.getY(), z, 0) - IsoCamera.getOffscreenHeight(0) / 2.0F - p.getOffsetY() * 1.5F + IsoCamera.playerOffsetY;
            follows = p.getVehicle() != null || Math.abs(ex - cam.offX) < 16F && Math.abs(ey - cam.offY) < 16F;
         }
         camStamp = stamp;
      }
   }

   private static float panPX, panPY, panCX, panCY;
   private static boolean follows;

   /** extraFrames: the last step left the camera on the player (a rig, a mod or a cut scene may hold it elsewhere). */
   static boolean cameraFollows() {
      return follows && camStamp == stamp && recorded;
   }

   /** extraFrames: the camera's pan (aiming, looking ahead while driving) between the last two steps, like the player. */
   static void pan(PlayerCamera cam) {
      if (lastAlpha >= 0f && camPrevStamp == stamp - 1L && cam.rightClickX == panCX && cam.rightClickY == panCY) {
         float dx = panCX - panPX, dy = panCY - panPY;
         if (dx * dx + dy * dy <= CAM_JUMP * CAM_JUMP) {
            cam.rightClickX = panPX + dx * lastAlpha;
            cam.rightClickY = panPY + dy * lastAlpha;
         }
      }
   }

   /** One object's state at the end of the step. */
   private static void record(IsoMovingObject o, long stepNs, boolean grid) {
      if (!(o instanceof IsoGameCharacter) && !(o instanceof BaseVehicle)) {
         return;
      }
      Track t = TRACKS.get(o);
      if (o instanceof IsoGameCharacter) {
         float x = o.getX(), y = o.getY(), z = o.getZ();
         if (t == null) {
            t = new Track();
            TRACKS.put(o, t);
            t.px = t.cx = x;
            t.py = t.cy = y;
            t.pz = t.cz = z;
            t.pNs = 0L;
            t.cNs = stepNs;
            t.changeStamp = stamp;
            t.off = late;
         } else if (x != t.cx || y != t.cy || z != t.cz) {
            t.off = o instanceof IsoZombie && grid ? follow(t.off, (long)late) : late; // the player moves with the camera
            changed(t, x, y, z, stepNs);
         }
         t.stamp = stamp;
         return;
      }
      if (t == null) {
         t = new Track();
         TRACKS.put(o, t);
         t.prevStamp = -1L;
      } else {
         t.px = t.cx;
         t.py = t.cy;
         t.pz = t.cz;
         t.prot.set(t.crot);
         t.porg.set(t.corg);
         t.prevStamp = t.stamp;
      }
      t.cx = o.getX();
      t.cy = o.getY();
      t.cz = o.getZ();
      if (o instanceof BaseVehicle v) {
         t.corg.set(v.jniTransform.origin);
         v.jniTransform.getRotation(t.crot);
      }
      t.stamp = stamp;
   }

   /** A character the simulation moved at {@code ns}: its last two positions and their times. */
   private static void changed(Track t, float x, float y, float z, long ns) {
      t.pNs = prevChangeNs(stamp - t.changeStamp, t.cNs, ns, SimCap.intervalNs());
      t.px = t.cx;
      t.py = t.cy;
      t.pz = t.cz;
      t.cx = x;
      t.cy = y;
      t.cz = z;
      t.cNs = ns;
      t.changeStamp = stamp;
   }

   /** GameWindow.frameStep, before renderInternal: the shown states in. */
   /** Game-thread ns this frame spent in beforeRender + afterRender (the per-frame log's interp_ns). */
   static long costNs;

   public static void beforeRender(long frameStartNs) {
      afterRender(); // a render that threw left shown values in place
      lastAlpha = -1f;
      long c0 = System.nanoTime();
      try {
         blend(frameStartNs);
      } finally {
         costNs += System.nanoTime() - c0;
      }
   }

   private static void blend(long frameStartNs) {
      if (!enabled()) {
         dropTracks(); // afterRender ran at the top of beforeRender: nothing blended is on show
         return;
      }
      if (broken || !SimCap.activeNow() || !SimCapAb.interpOn() || IsoWorld.instance == null || IsoWorld.instance.currentCell == null) {
         return;
      }
      float a = alpha(frameStartNs - (long)late, prevStepNs, lastStepNs, SimCap.intervalNs());
      lastAlpha = a;
      boolean carried = SimCap.extra() && VehicleSmooth.enabled() && VehicleSmooth.MODE != VehicleSmooth.OFF;
      try {
         for (Map.Entry<IsoMovingObject, Track> e : TRACKS.entrySet()) {
            Track t = e.getValue();
            IsoMovingObject o = e.getKey();
            boolean ch = o instanceof IsoGameCharacter;
            if (Config.SIM_SLICE && ch && t.stamp == stamp && (o.getX() != t.cx || o.getY() != t.cy || o.getZ() != t.cz)) {
               sliceMoved(t, o, frameStartNs); // moved by this frame's slice of the step (simSlice)
            }
            if (t.stamp != stamp || (ch ? t.pNs == 0L : t.prevStamp != stamp - 1L)) {
               continue; // new in the last step
            }
            if (OPT_OUT.contains(o) || o.getX() != t.cx || o.getY() != t.cy || o.getZ() != t.cz) {
               continue; // opted out, or moved since the step by something else
            }
            float dx = t.cx - t.px, dy = t.cy - t.py;
            if (dx * dx + dy * dy > JUMP * JUMP || (int)Math.floor(t.cz) != (int)Math.floor(t.pz)) {
               continue; // teleport, spawn or level change
            }
            if (o instanceof IsoGameCharacter c && c.getVehicle() != null) {
               continue; // seated: placed with its vehicle below
            }
            if (dx == 0f && dy == 0f && t.cz == t.pz && !(o instanceof BaseVehicle)) {
               continue;
            }
            if (o instanceof BaseVehicle v) {
               if (carried) {
                  continue; // extraFrames: VehicleSmooth draws the cars at the frame's own time
               }
               if (!vehicleHandle() || (t.corg.equals(t.porg) && t.crot.equals(t.prot))) {
                  continue; // a parked car stays as it is
               }
               Saved s = POOL.isEmpty() ? new Saved() : POOL.remove(POOL.size() - 1);
               save(s, o);
               s.vehicle = true;
               s.jni.set(v.jniTransform);
               SHOWN.add(s);
               v.jniTransform.origin.set(t.porg).lerp(t.corg, a);
               t.prot.slerp(t.crot, a, QA);
               v.jniTransform.setRotation(QA.normalize());
               v.setX(t.px + dx * a);
               v.setY(t.py + dy * a);
               updateTransform.invokeExact(v);
               for (int i = 0; i < v.getMaxPassengers(); i++) {
                  IsoGameCharacter c = v.getCharacter(i);
                  if (c == null) {
                     continue;
                  }
                  Saved cs = POOL.isEmpty() ? new Saved() : POOL.remove(POOL.size() - 1);
                  save(cs, c);
                  SHOWN.add(cs);
                  Vector3f p = v.getPassengerWorldPos(i, SEAT);
                  if (p != null) {
                     c.setX(p.x);
                     c.setY(p.y);
                     c.setZ(p.z);
                  }
               }
            } else {
               Saved s = POOL.isEmpty() ? new Saved() : POOL.remove(POOL.size() - 1);
               save(s, o);
               SHOWN.add(s);
               float ca = charAlpha(frameStartNs - (long)t.off, t.pNs, t.cNs);
               if (ca >= 1f) {
                  SHOWN.remove(SHOWN.size() - 1);
                  POOL.add(s);
                  continue; // its last move is fully shown: drawn where the simulation has it
               }
               o.setX(t.px + dx * ca);
               o.setY(t.py + dy * ca);
               o.setZ(t.pz + (t.cz - t.pz) * ca);
            }
         }
         PlayerCamera cam = IsoCamera.cameras[0];
         if (cam != null && !carried && camStamp == stamp && camPrevStamp == stamp - 1L && IsoPlayer.numPlayers <= 1 && cam.offX == camCX && cam.offY == camCY) {
            float dx = camCX - camPX, dy = camCY - camPY;
            if (dx * dx + dy * dy <= CAM_JUMP * CAM_JUMP) {
               camSavedX = cam.offX;
               camSavedY = cam.offY;
               camSaved = true;
               cam.offX = camPX + dx * a;
               cam.offY = camPY + dy * a;
            }
         }
      } catch (Throwable e) {
         Log.warn("simInterp: off after " + e);
         broken = true;
         afterRender();
      }
   }

   private static void save(Saved s, IsoMovingObject o) {
      s.o = o;
      s.vehicle = false;
      s.x = o.getX();
      s.nx = o.getNextX();
      s.y = o.getY();
      s.ny = o.getNextY();
      s.z = o.getZ();
      s.lz = o.getLastZ();
   }

   /** GameWindow.frameStep, right after renderInternal: the simulation's values back. */
   private static final ArrayList<float[]> CULL_SHOWN = new ArrayList<>();
   private static float cullCamX, cullCamY;
   private static boolean cullSwapped;

   /**
    * IsoWorld.renderInternal, around the zombie / animal scene cull: the cull's results (scene-culled flags, model slots,
    * animation blending) are read by the next step, so it runs on the simulation's characters and camera, not the drawn
    * ones. {@code true}: the simulation's values in; {@code false}: the drawn ones back. Vehicles stay drawn (the cull reads none).
    */
   public static void simValuesForCull(boolean sim) {
      if (sim) {
         if (SHOWN.isEmpty() && !camSaved) {
            return;
         }
         cullSwapped = true;
         CULL_SHOWN.clear();
         for (int k = 0; k < SHOWN.size(); k++) {
            Saved s = SHOWN.get(k);
            IsoMovingObject o = s.o;
            if (s.vehicle) {
               CULL_SHOWN.add(null);
               continue;
            }
            CULL_SHOWN.add(new float[] {o.getX(), o.getNextX(), o.getY(), o.getNextY(), o.getZ(), o.getLastZ()});
            o.setX(s.x);
            o.setNextX(s.nx);
            o.setY(s.y);
            o.setNextY(s.ny);
            o.setZ(s.z);
            o.setLastZ(s.lz);
         }
         if (camSaved) {
            PlayerCamera cam = IsoCamera.cameras[0];
            cullCamX = cam.offX;
            cullCamY = cam.offY;
            cam.offX = camSavedX;
            cam.offY = camSavedY;
         }
      } else if (cullSwapped) {
         cullSwapped = false;
         for (int k = 0; k < SHOWN.size() && k < CULL_SHOWN.size(); k++) {
            float[] v = CULL_SHOWN.get(k);
            if (v == null) {
               continue;
            }
            IsoMovingObject o = SHOWN.get(k).o;
            o.setX(v[0]);
            o.setNextX(v[1]);
            o.setY(v[2]);
            o.setNextY(v[3]);
            o.setZ(v[4]);
            o.setLastZ(v[5]);
         }
         CULL_SHOWN.clear();
         if (camSaved) {
            PlayerCamera cam = IsoCamera.cameras[0];
            cam.offX = cullCamX;
            cam.offY = cullCamY;
         }
      }
   }

   public static void afterRender() {
      if (SHOWN.isEmpty() && !camSaved) {
         return;
      }
      long c0 = System.nanoTime();
      for (int k = SHOWN.size() - 1; k >= 0; k--) {
         Saved s = SHOWN.get(k);
         IsoMovingObject o = s.o;
         if (s.vehicle) {
            ((BaseVehicle)o).jniTransform.set(s.jni);
         }
         o.setX(s.x);
         o.setNextX(s.nx);
         o.setY(s.y);
         o.setNextY(s.ny);
         o.setZ(s.z);
         o.setLastZ(s.lz);
         if (s.vehicle && updateTransform != null) {
            try {
               updateTransform.invokeExact((BaseVehicle)o);
            } catch (Throwable e) {
               Log.warn("simInterp: restore " + e);
            }
         }
         s.o = null;
         POOL.add(s);
      }
      SHOWN.clear();
      if (camSaved) {
         PlayerCamera cam = IsoCamera.cameras[0];
         cam.offX = camSavedX;
         cam.offY = camSavedY;
         camSaved = false;
      }
      costNs += System.nanoTime() - c0;
   }

   private static boolean vehicleHandle() {
      if (updateTransform != null) {
         return true;
      }
      try {
         var m = BaseVehicle.class.getDeclaredMethod("updateTransform");
         m.setAccessible(true);
         updateTransform = MethodHandles.lookup().unreflect(m);
         return true;
      } catch (ReflectiveOperationException | RuntimeException e) {
         Log.warn("simInterp: vehicles not blended: " + e);
         broken = true;
         return false;
      }
   }

   // ---- dev motion log (devSimMotionLog): what each frame shows, for harness/simmotion.py ----
   static final boolean MOTION = Config.DEV_SIM_MOTION_LOG;
   private static final IsoZombie[] WATCH = new IsoZombie[4];
   private static java.io.BufferedWriter motion;
   private static long motionT0;
   private static int motionRows;

   /** GameWindow.frameStep, after beforeRender: one row with the frame's time, the camera and four zombies on screen. */
   public static void logFrame(long frameStartNs) {
      if (!MOTION || IsoWorld.instance == null || IsoWorld.instance.currentCell == null || IsoCamera.cameras[0] == null) {
         return;
      }
      try {
         if (motion == null) {
            java.io.File f = new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-simmotion.out");
            motion = new java.io.BufferedWriter(new java.io.FileWriter(f, false));
            motion.write("# t_us step capped alpha cam_x cam_y zoom z0_x z0_y z1_x z1_y z2_x z2_y z3_x z3_y  (screen px: camera offsets; zombies relative to the camera, offscreen px; NaN = none)\n");
            motionT0 = frameStartNs;
         }
         ArrayList<IsoZombie> zs = IsoWorld.instance.currentCell.getZombieList();
         IsoPlayer p = IsoPlayer.players[0];
         for (int i = 0; i < WATCH.length; i++) {
            if (WATCH[i] != null && (WATCH[i].isDead() || !zs.contains(WATCH[i]))) {
               WATCH[i] = null;
            }
            if (WATCH[i] == null && p != null) {
               IsoZombie best = null;
               float bd = Float.MAX_VALUE;
               for (IsoZombie z : zs) {
                  boolean taken = false;
                  for (IsoZombie w : WATCH) {
                     taken |= w == z;
                  }
                  float d = z.DistToSquared(p);
                  if (!taken && !z.isDead() && d < bd && d < 400f) {
                     bd = d;
                     best = z;
                  }
               }
               WATCH[i] = best;
            }
         }
         PlayerCamera cam = IsoCamera.cameras[0];
         float zoom = zombie.core.Core.getInstance().getZoom(0);
         StringBuilder b = new StringBuilder(160);
         b.append((frameStartNs - motionT0) / 1000L).append(' ').append(SimCap.stepNow() ? 1 : 0).append(' ').append(SimCap.activeNow() ? 1 : 0)
            .append(' ').append(lastAlpha).append(' ').append(cam.offX).append(' ').append(cam.offY).append(' ').append(zoom);
         for (IsoZombie z : WATCH) {
            if (z == null) {
               b.append(" NaN NaN");
            } else {
               b.append(' ').append(IsoUtils.XToScreen(z.getX(), z.getY(), z.getZ(), 0) - cam.offX).append(' ')
                  .append(IsoUtils.YToScreen(z.getX(), z.getY(), z.getZ(), 0) - cam.offY);
            }
         }
         motion.write(b.append('\n').toString());
         if (++motionRows % 500 == 0) {
            motion.flush();
         }
      } catch (Throwable e) {
         Log.warn("simInterp: motion log " + e);
      }
   }
}
