package pzopt;

import java.util.ArrayList;
import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.RagdollBuilder;
import org.lwjgl.util.vector.Matrix4f;
import zombie.core.physics.RagdollController;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.vehicles.BaseVehicle;

/**
 * Where a ragdoll is drawn, and whether it rides on a moving car (docs/findings-ragdoll-muscles-2026-12-17.md "On the hood").
 * <ul>
 * <li>{@link VehicleSmooth} draws cars and the camera between two 100 Hz physics steps, a ragdoll was drawn at the last one: on a car at 50 km/h it jumped
 * by up to 14 cm with every step. {@link Track} puts every ragdoll between its own last two steps, at the same moment as the cars ({@link #draw} .. {@link #undraw}).
 * Under the simulation cap ({@link SimInterp}, 60 steps a second) the character glides between two simulation steps, but its pose, which holds the rest of the
 * body's way, changed at once with every step: 4 to 8 cm back and forth. There the steps are the simulation's, and the fraction is the cars'.
 * <li>The arms, legs and turns of the body changed with the steps too, 60 or 100 times a second. {@link Pose} blends them between the same two steps; the
 * game's own pose is back after the frame is drawn.
 * <li>The falling motion of {@link RagdollMuscles} went by the speed over the ground: a body on a driving car flew ({@link #share}).
 * </ul>
 * One per live ragdoll. Game thread only.
 */
final class RagdollRide {
   private static final float LOOK = 0.08F;
   static final boolean DRAW = (Config.DEV_RAGDOLL_RIDE & 1) != 0, FLY = (Config.DEV_RAGDOLL_RIDE & 2) != 0, POSE = (Config.DEV_RAGDOLL_RIDE & 4) != 0;
   private static final Vector3f FORWARD = new Vector3f();

   private BaseVehicle car;
   /** 0 = not on a car .. 1 = moves with it. */
   float share;
   float stepped; // s of physics since the last look
   private float px, py, cx, cy;
   private boolean seen, want;

   /** Before the game reads the body for this frame. */
   void look(RagdollController rc) {
      BaseVehicle v = rc.getRagdollStateData().lastCollidedVehicle;
      if (v == null || v.jniTransform == null) {
         this.car = null;
         this.share = 0F;
         return;
      }
      if (v != this.car) {
         this.car = v;
         this.seen = this.want = false;
         this.share = 0F;
      }
      float x = rc.getPelvisPositionX(), y = rc.getPelvisPositionY();
      if (!this.seen) {
         this.seen = true;
         this.mark(x, y);
      } else if (this.stepped >= LOOK) {
         float dx = v.getX() - this.cx, dy = v.getY() - this.cy, bx = x - this.px, by = y - this.py, t = this.stepped;
         this.want = rides(dx, dy, bx, by, t) && rc.getPelvisPositionZ() > v.getZ() + 0.12F && this.over(v, x, y);
         this.mark(x, y);
      }
      float to = this.want ? 1F : 0F;
      this.share += Math.max(-0.1F, Math.min(0.1F, to - this.share)); // ten frames from one to the other: no jump on the screen
   }

   /** Whether a body that went {@code bx, by} while the car went {@code dx, dy} in {@code t} s goes with it. */
   static boolean rides(float dx, float dy, float bx, float by, float t) {
      float car = (float)Math.hypot(dx, dy), off = (float)Math.hypot(bx - dx, by - dy);
      return car > 0.7F * t && off < 0.5F * car;
   }

   private void mark(float x, float y) {
      this.px = x;
      this.py = y;
      this.cx = this.car.getX();
      this.cy = this.car.getY();
      this.stepped = 0F;
   }

   private boolean over(BaseVehicle v, float x, float y) {
      if (v.getScript() == null) {
         return false;
      }
      v.getForwardVector(FORWARD);
      Vector3f size = v.getScript().getExtents();
      float dx = x - v.getX(), dy = y - v.getY(), n = Math.max(0.01F, (float)Math.hypot(FORWARD.x, FORWARD.z));
      return Math.abs(dx * FORWARD.x + dy * FORWARD.z) / n < size.z / 2F + 0.6F && Math.abs(dy * FORWARD.x - dx * FORWARD.z) / n < size.x / 2F + 0.5F;
   }

   /** The places of a body at its last two reads, and the physics steps they belong to. */
   static final class Track {
      private static final float JUMP = 1F; // squares in a step: a reset, not motion
      private final float[] last = new float[3], step = new float[3]; // the last place, the way of one step to it
      private long at = -1L;
      private long way = 1L; // steps between the last two poses
      private boolean two; // both are of one motion
      private int ahead = 1; // steps it may be carried on: one more than the last read took in (frames of one and two steps alternate)

      void reset() {
         this.at = -1L;
         this.two = false;
      }

      /** The pose about to be drawn has the body at {@code x, y, z}, read after {@code read} steps of physics. */
      boolean pose(long read, float x, float y, float z) { // true = a new one
         if (read == this.at) {
            return false;
         }
         long n = read - this.at;
         boolean go = this.at >= 0L && n > 0L && n <= 10L && Math.abs(x - this.last[0]) + Math.abs(y - this.last[1]) < JUMP * n;
         this.ahead = go ? (int)Math.min(4L, n + 1L) : 1;
         this.step[0] = go ? (x - this.last[0]) / n : 0F;
         this.step[1] = go ? (y - this.last[1]) / n : 0F;
         this.step[2] = go ? (z - this.last[2]) / n : 0F;
         this.last[0] = x;
         this.last[1] = y;
         this.last[2] = z;
         this.at = read;
         this.two = go;
         this.way = Math.max(1L, n);
         return true;
      }

      /** How far from the pose before the last (0) to the last (1) the body is at {@code time}; a pose is not carried on past its end. */
      float part(double time) {
         return !this.two ? 1F : (float)Math.max(0.0, Math.min(1.0, 1.0 + (time - this.at) / this.way));
      }

      /** Coordinate {@code i} of the body at {@code time} (in steps). */
      float shown(int i, double time) {
         return this.last[i] + this.step[i] * (float)Math.max(-1.0, Math.min(this.ahead, time - this.at));
      }
   }

   /** The bones of a body at its last two steps: three rows of four a bone, the fourth its place (Matrix4f mRC: R = the axis, C = 3 the place). */
   static final class Pose {
      static final int M = 12;
      private float[] before = new float[0], last = new float[0], own = new float[0];
      private float turnBefore, turnLast;

      private static void get(Matrix4f m, float[] f, int o) {
         f[o] = m.m00; f[o + 1] = m.m01; f[o + 2] = m.m02; f[o + 3] = m.m03;
         f[o + 4] = m.m10; f[o + 5] = m.m11; f[o + 6] = m.m12; f[o + 7] = m.m13;
         f[o + 8] = m.m20; f[o + 9] = m.m21; f[o + 10] = m.m22; f[o + 11] = m.m23;
      }

      private static void set(Matrix4f m, float[] f, int o) {
         m.m00 = f[o]; m.m01 = f[o + 1]; m.m02 = f[o + 2]; m.m03 = f[o + 3];
         m.m10 = f[o + 4]; m.m11 = f[o + 5]; m.m12 = f[o + 6]; m.m13 = f[o + 7];
         m.m20 = f[o + 8]; m.m21 = f[o + 9]; m.m22 = f[o + 10]; m.m23 = f[o + 11];
      }

      /** The player's own bones, kept for {@link #restore}; {@code step} = the first frame of a new step. */
      void read(AnimationPlayer player, int bones, boolean step) {
         if (this.own.length != bones * M) {
            this.own = new float[bones * M];
            this.last = new float[bones * M];
            this.before = new float[bones * M];
         }
         for (int b = 0; b < bones; b++) {
            get(player.getModelTransformAt(b), this.own, b * M);
         }
         if (step) {
            this.step(this.own, player.getRenderedAngle());
         }
      }

      void step(float[] bones, float turn) {
         float[] f = this.before;
         this.before = this.last;
         this.last = f;
         System.arraycopy(bones, 0, this.last, 0, bones.length);
         this.turnBefore = this.turnLast;
         this.turnLast = turn;
      }

      /**
       * The bones {@code part} of the way between the two steps, seen from the character as it is now ({@code turnBefore}, {@code turnLast}: how far it has turned since each),
       * the hip where the pose of this frame has it ({@code own}): between two steps the game still moves the character, and the hip against it. {@link Track} moves the whole body.
       */
      static void blend(float[] before, float[] last, float[] own, float turnBefore, float turnLast, float part, int hip, float[] out) {
         float s = (float)Math.sin(turnBefore), c = (float)Math.cos(turnBefore), ls = (float)Math.sin(turnLast), lc = (float)Math.cos(turnLast);
         int h = hip * M;
         for (int o = 0; o < last.length; o += M) {
            for (int k = 0; k < 4; k++) {
               float x = before[o + k], y = before[o + 4 + k], z = before[o + 8 + k], hx = 0F, hy = 0F, hz = 0F;
               if (k == 3) {
                  x -= before[h + 3];
                  y -= before[h + 7];
                  z -= before[h + 11];
                  hx = own[h + 3];
                  hy = own[h + 7];
                  hz = own[h + 11];
               }
               float px = last[o + k], ly = last[o + 4 + k], pz = last[o + 8 + k];
               if (k == 3) {
                  px -= last[h + 3];
                  ly -= last[h + 7];
                  pz -= last[h + 11];
               }
               float tx = x * c - z * s, tz = x * s + z * c, lx = px * lc - pz * ls, lz = px * ls + pz * lc;
               float vx = tx + (lx - tx) * part, vy = y + (ly - y) * part, vz = tz + (lz - tz) * part;
               if (k < 3) { // an axis keeps its length
                  float n = (float)Math.sqrt(vx * vx + vy * vy + vz * vz), to = (float)Math.sqrt(lx * lx + ly * ly + lz * lz);
                  if (n > 0.2F * to) {
                     vx *= to / n;
                     vy *= to / n;
                     vz *= to / n;
                  } else { // turned right round in a step
                     vx = lx;
                     vy = ly;
                     vz = lz;
                  }
               }
               out[o + k] = vx + hx;
               out[o + 4 + k] = vy + hy;
               out[o + 8 + k] = vz + hz;
            }
         }
      }

      void show(AnimationPlayer player, float part, int hip) {
         if (shown.length < this.last.length) {
            shown = new float[this.last.length];
         }
         float now = player.getRenderedAngle();
         blend(this.before, this.last, this.own, now - this.turnBefore, now - this.turnLast, part, hip, shown);
         for (int b = 0; b < this.last.length / M; b++) {
            set(player.getModelTransformAt(b), shown, b * M);
         }
         player.UpdateSkinTransforms(); // the skins are made from the bones again
      }

      void restore(AnimationPlayer player) {
         for (int b = 0; b < this.own.length / M; b++) {
            set(player.getModelTransformAt(b), this.own, b * M);
         }
         player.UpdateSkinTransforms();
      }

      private static float[] shown = new float[0];
   }

   private final Track track = new Track();
   private final Pose pose = new Pose();
   private static final ArrayList<RagdollRide> BENT = new ArrayList<>();
   private AnimationPlayer player;
   private boolean capped;
   private static final zombie.iso.Vector3 PELVIS = new zombie.iso.Vector3();
   long read; // RagdollTension.total at the game's last read of the body

   private record Moved(IsoGameCharacter c, float x, float nx, float y, float ny, float z, float lz) {
   }

   private static final ArrayList<Moved> moved = new ArrayList<>();

   private static final StringBuilder DUMP = new StringBuilder();
   private static int lines;

   /** devRagdollRide bit 8: what every frame had to go by, for a body that has met a car (pzopt-ragdoll-ride.out). */
   private void dump(RagdollController rc, IsoGameCharacter c, AnimationPlayer player, double time) {
      if ((Config.DEV_RAGDOLL_RIDE & 8) == 0 || this.car == null || lines >= 150000) {
         return;
      }
      lines++;
      var d = rc.getRagdollStateData();
      DUMP.append(System.nanoTime()).append(' ').append(rc.getID()).append(' ').append(time).append(' ').append(this.read).append(' ').append(this.share);
      for (float f : new float[] {c.getX(), c.getY(), c.getZ(), PELVIS.x, PELVIS.y, PELVIS.z, rc.getDesiredCharacterPositionX(), rc.getDesiredCharacterPositionY(), this.car.getX(), this.car.getY(),
            player.getRenderedAngle(), d.simulationRenderedAngle, c.getAnimAngleRadians(), d.simulationCharacterForwardAngle, rootX, rootY}) {
         DUMP.append(' ').append(f);
      }
      DUMP.append('\n');
   }

   static void write() {
      if (lines > 0) {
         try {
            java.nio.file.Files.writeString(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-ragdoll-ride.out").toPath(), DUMP);
         } catch (java.io.IOException e) {
            Log.warn("ragdoll ride: " + e);
         }
      }
   }

   float rootX, rootY; // the character's place at the game's last read

   /** VehicleSmooth, its cars at the places they are drawn at: the body at the same moment, {@code time} in steps of physics since the start. */
   void draw(RagdollController rc, double time) {
      IsoGameCharacter c = rc.getGameCharacterObject();
      AnimationPlayer player = c == null ? null : c.getAnimationPlayer();
      if (player == null || !player.isReady() || !rc.isInitialized() || !c.isRagdoll()) {
         this.track.reset();
         return;
      }
      Model.boneToWorldCoords(c, RagdollBuilder.instance.pelvisBone, PELVIS);
      this.dump(rc, c, player, time);
      if (!DRAW) {
         return;
      }
      float a = SimInterp.lastAlpha; // the cars' place between the last two simulation steps, -1 = not under the cap
      float bx = PELVIS.x, by = PELVIS.y, bz = PELVIS.z;
      long step = this.read;
      if (a >= 0F) {
         SimInterp.Track t = SimInterp.track(c);
         if (t == null) {
            this.track.reset();
            return;
         }
         bx += t.cx - c.getX(); // the body where the simulation has it: the pose on the character's own place, not the glided one
         by += t.cy - c.getY();
         bz += t.cz - c.getZ();
         step = SimInterp.steps();
         time = step - 1 + (double)a;
      }
      if (a >= 0F != this.capped) {
         this.capped = a >= 0F;
         this.track.reset(); // the other clock
      }
      boolean first = this.track.pose(step, bx, by, bz);
      if (POSE) {
         this.pose.read(player, player.getModelTransformsCount(), first);
         float part = this.track.part(time);
         RagdollLimbs.show(player, first, part);
         if (part < 1F) {
            this.player = player;
            BENT.add(this);
            this.pose.show(player, part, RagdollBuilder.instance.pelvisBone.index);
         }
      }
      float dx = this.track.shown(0, time) - PELVIS.x, dy = this.track.shown(1, time) - PELVIS.y, dz = this.track.shown(2, time) - PELVIS.z;
      if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) < 1.0E-4F || dx * dx + dy * dy > 1F) {
         return;
      }
      moved.add(new Moved(c, c.getX(), c.getNextX(), c.getY(), c.getNextY(), c.getZ(), c.getLastZ()));
      c.setX(c.getX() + dx);
      c.setY(c.getY() + dy);
      if (Math.floor(c.getZ() + dz) == Math.floor(c.getZ())) { // never drawn on another floor
         c.setZ(c.getZ() + dz);
      }
   }

   static void undraw() {
      for (int i = moved.size() - 1; i >= 0; i--) {
         Moved m = moved.get(i);
         m.c.setX(m.x);
         m.c.setNextX(m.nx);
         m.c.setY(m.y);
         m.c.setNextY(m.ny);
         m.c.setZ(m.z);
         m.c.setLastZ(m.lz);
      }
      moved.clear();
      for (int i = 0; i < BENT.size(); i++) {
         RagdollRide r = BENT.get(i);
         r.pose.restore(r.player);
         RagdollLimbs.unshow(r.player);
         r.player = null;
      }
      BENT.clear();
   }
}
