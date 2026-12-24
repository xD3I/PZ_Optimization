package pzopt;

import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

/**
 * liquidBleeding (2026-12-24): blood that comes slowly and does not end, laid straight on the ground's film, as drops that have just landed
 * (LiquidFilmGlsl.DEPOSIT reads them from a small ring of its own). So it needs no particle, no jet and no step of the solver, and is the
 * film's from then on: it runs, dries, is washed off and saved like all blood. {@link Drip} is somebody who bleeds on his feet, {@link Pool}
 * a body that bleeds out where it lies. No game classes: the lab (scene=bleed) and the tests run it too; pzopt.LiquidBleeding is the game's side.
 */
final class LiquidSeep {
   private LiquidSeep() {
   }

   static final int MOST = 256, RING = 1024, WORDS = 12; // drops a frame, on the GPU; floats a drop
   private static final float ML = 4.18879F * 1e6F; // a ball of radius r (m) in ml, of LiquidGpu.Params.scale
   static final GlassShards.Rng RNG = new GlassShards.Rng(0xB1EED);

   // ------------------------------------------------------------------------------------------------------- how much

   /** Drops a second of somebody who has lost {@code lost} (0 .. 1) of his health. */
   static float drops(float lost) {
      float s = Math.max(0F, Math.min(1F, (lost - 0.55F) / 0.4F));
      return lost <= 0F ? 0F : 0.6F + 7F * lost + 22F * s * s * (3F - 2F * s);
   }

   /** Millilitres a second of his (liquidBloodPct 100). */
   static float flow(float lost) {
      lost = Math.min(1F, lost);
      return lost <= 0F ? 0F : 0.32F * drops(lost) + 1.5F * lost * lost + 10F * lost * lost * lost * lost;
   }

   /** The share of a body's blood that has run out {@code t} seconds after its death, of {@code all}: quickly at first, then less, then none. */
   static float out(float t, float all) {
      float u = Math.max(0F, Math.min(1F, t / Math.max(1F, all)));
      return (1F - (float)Math.exp(-3F * u)) * (1F + 0.0524F * u); // (e^-3 is left at the end)
   }

   static final float POOL_ML = 1150F; // a body's puddle, liquidBloodPct 100

   // ------------------------------------------------------------------------------------------------------- the drops

   private static void add(LiquidGpu.Params q, float x, float y, float z, float vx, float vy, float vz, boolean loose, float r, float part) {
      if (q.nSeeps >= MOST) {
         return;
      }
      float[] a = q.seeps;
      int o = q.nSeeps++ * WORDS;
      a[o] = x;
      a[o + 1] = y;
      a[o + 2] = z;
      a[o + 3] = 1F;
      a[o + 4] = vx;
      a[o + 5] = vy;
      a[o + 6] = vz;
      a[o + 7] = loose ? 2F : 0F;
      a[o + 8] = r;
      a[o + 9] = part;
      a[o + 10] = 1F + RNG.f() * 1000F;
      a[o + 11] = 1F; // it has met the floor
   }

   /** A drop of {@code ml} that fell to (x, y), metres from the anchor, on the floor at height z; it came along at (vx, vy). */
   static void drop(LiquidGpu.Params q, float x, float y, float z, float vx, float vy, float ml) {
      float r = radius(ml, q.scale);
      add(q, x, y, z + 0.01F, vx, vy, -2.7F, true, r, ml / (ML * q.scale * r * r * r));
   }

   /** The radius a drop is drawn and lands with. */
   static float radius(float ml, float scale) {
      return Math.max(0.0035F, Math.min(0.012F, (float)Math.cbrt(ml / (ML * scale))));
   }

   /** {@code ml} well up at (x, y), over a spot of {@code wide} metres round it. */
   static void well(LiquidGpu.Params q, float x, float y, float z, float wide, float ml) {
      float r = wide / 1.9F;
      add(q, x, y, z + 0.01F, 0F, 0F, 0F, false, r, ml / (ML * q.scale * r * r * r));
   }

   /** Somebody who bleeds on his feet. */
   static final class Drip {
      private float owed = 0.7F;

      /** How many drops are due after dt more seconds; {@code few}: that share of them (each the bigger, {@link #ml}). */
      int due(float lost, float dt, float few) {
         this.owed += drops(lost) * few * dt * (0.4F + 1.2F * RNG.f());
         int n = Math.min(6, (int)this.owed);
         this.owed = Math.min(1F, this.owed - n);
         return n;
      }

      static float ml(float lost, float few, float much) {
         return flow(lost) / Math.max(1e-3F, drops(lost) * few) * much * (0.5F + RNG.f());
      }
   }

   /**
    * A body that bleeds out where it lies. The film alone spreads too slowly for it (a pool's rim holds until it is a millimetre and a half
    * deep), so the blood wells up all over the puddle as large as it is by now, never beyond: the rim is moved by the film.
    */
   static final class Pool {
      static final float DEEP = 1.0F; // mm over the whole puddle
      final float ml, all;
      float done, age; // ml out, seconds since its death
      private float cx, cy;
      private final float ux, uy, a2, a3, a5, p2, p3, p5;
      private float wait, base; // base: what was out when it was moved last
      private float wet;        // ml out, not laid down yet: it is dragged

      /** (ax, ay) to (bx, by): from its hips to its neck, or wherever the wound is, metres from the body's place. */
      Pool(float ax, float ay, float bx, float by, float ml, float all) {
         this.ml = ml;
         this.all = all * (0.8F + 0.4F * RNG.f());
         float dx = bx - ax, dy = by - ay, l = Math.max(1e-3F, (float)Math.sqrt(dx * dx + dy * dy)), t = 0.35F + 0.55F * RNG.f(), side = (dx > dy == RNG.f() < 0.85F ? 1F : -1F) * (0.14F + 0.16F * RNG.f());
         this.ux = dx / l;
         this.uy = dy / l;
         this.cx = ax + dx * t - this.uy * side; // more to one side, mostly the one towards the camera: the body hides what lies behind it
         this.cy = ay + dy * t + this.ux * side;
         this.a2 = 0.10F + 0.12F * RNG.f();
         this.a3 = 0.06F + 0.12F * RNG.f();
         this.a5 = 0.03F + 0.07F * RNG.f();
         this.p2 = RNG.f() * 6.2832F;
         this.p3 = RNG.f() * 6.2832F;
         this.p5 = RNG.f() * 6.2832F;
      }

      /** How far its rim is from its middle in the direction of angle {@code a} (from the body's line), when {@code out} ml are out. */
      private float rim(float a, float out) {
         return (float)Math.sqrt(out * 1e-3F / (DEEP * Math.PI)) * (1F + this.a2 * (float)Math.sin(2F * a + this.p2) + this.a3 * (float)Math.sin(3F * a + this.p3) + this.a5 * (float)Math.sin(5F * a + this.p5));
      }

      /** dt more seconds; what has run out goes to (x, y, z) in portions every {@code every} seconds. False: it bleeds no more. */
      boolean step(LiquidGpu.Params q, float x, float y, float z, float dt, float every) {
         this.age += dt;
         this.wait -= dt;
         if (this.wait > 0F) {
            return true;
         }
         float due = this.ml * out(this.age, this.all) - this.done;
         if (due > 0F) {
            this.wait = every * (0.8F + 0.4F * RNG.f());
            this.done += due;
            int n = Math.max(1, Math.min(24, Math.round(due / 4F))); // (many when one comes back to a body: its puddle is there at once)
            for (int i = 0; i < n; i++) {
               float a = RNG.f() * 6.2832F, rim = this.rim(a, this.done - this.base), wide = Math.max(0.05F, Math.min(0.17F, 0.45F * rim)), r = Math.max(0F, rim - 0.8F * wide) * (float)Math.sqrt(RNG.f()), c = (float)Math.cos(a) * r, s = (float)Math.sin(a) * r;
               well(q, x + this.cx + c * this.ux - s * this.uy, y + this.cy + c * this.uy + s * this.ux, z, wide, due / n);
            }
         }
         return this.age < this.all;
      }

      /** It is dragged and came (dx, dy) in these dt seconds: a ragged streak along the way, single drops when little comes any more. */
      void smear(LiquidGpu.Params q, float x, float y, float z, float dt, float dx, float dy) {
         this.age += dt;
         float due = Math.max(0F, this.ml * out(this.age, this.all) - this.done), l = (float)Math.sqrt(dx * dx + dy * dy);
         this.done += due;
         this.wet += due;
         int n = Math.min(Math.max(1, Math.min(12, Math.round(l / 0.03F))), (int)(this.wet / 0.3F));
         this.moved();
         if (n == 0 || l < 1e-4F) {
            return;
         }
         float each = this.wet / n;
         this.wet = 0F;
         for (int i = 0; i < n; i++) {
            float t = RNG.f() * l, side = 0.13F * (RNG.f() + RNG.f() - 1F), much = 0.25F + 1.5F * RNG.f() * RNG.f(); // (1 on the whole, give or take)
            float wide = 0.02F + 0.03F * RNG.f() * RNG.f(), far = (0.6F + 0.9F * RNG.f()) * wide;
            for (int k = 0; k < 4; k++) { // the cloth draws every spot out
               float g = (t + k * far) / l;
               well(q, x - dx * g - dy / l * side, y - dy * g + dx / l * side, z, wide * (1F - 0.12F * k), each * much * (0.4F - 0.1F * k));
            }
         }
      }

      /** It lies somewhere else now: the next blood is the beginning of another puddle. */
      void moved() {
         this.base = this.done;
         this.cx = this.cy = 0F;
      }

      /** 1 at first, 0 when nothing comes any more. */
      float ebb() {
         return 1F - out(this.age, this.all);
      }
   }

   // ------------------------------------------------------------------------------------------------- the render thread

   private static int bP, bV, bX, slot, awake;
   private static final FloatBuffer BUF = BufferUtils.createFloatBuffer(MOST * 4);

   /** LiquidGpu.sim: this frame's drops into the ring. */
   static void take(LiquidGpu.Params q) {
      int n = q.nSeeps;
      if (n == 0) {
         return;
      }
      q.nSeeps = 0;
      if (bP == 0) {
         bP = LiquidGpu.buffer(RING * 16L);
         bV = LiquidGpu.buffer(RING * 16L);
         bX = LiquidGpu.buffer(RING * 16L);
      }
      if (slot + n > RING) {
         slot = 0;
      }
      for (int k = 0; k < 3; k++) {
         BUF.clear();
         for (int i = 0; i < n; i++) {
            BUF.put(q.seeps, i * WORDS + k * 4, 4);
         }
         BUF.flip();
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, k == 0 ? bP : k == 1 ? bV : bX);
         GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, slot * 16L, BUF);
      }
      slot += n;
      awake = 6; // (steps: a drop whose page another one is just making waits for the next)
   }

   /** Something waits to be laid on the film in this step. */
   static boolean any() {
      return awake > 0;
   }

   static void bind() {
      awake--;
      LiquidGpu.bind(0, bP);
      LiquidGpu.bind(1, bV);
      LiquidGpu.bind(2, bX);
   }

   /** A new world, or the anchor moved: what has not been laid yet is left out. */
   static void clear() {
      awake = 0;
      if (bP != 0) {
         LiquidGpu.zero(bP);
      }
   }
}
