package pzopt;

import java.util.ArrayList;

/**
 * Where liquid comes from (game thread, no game classes): jets that last a moment (a spurt from a wound), pours, loose
 * spray. Each frame every source writes the particles it let out since the last one as an event of pzopt.LiquidGpu.
 */
final class LiquidSource {
   static final int BLOOD = 0, WATER = 1;

   private static final class Jet {
      float x, y, z, vx, vy, vz, radius, time, left, delay, swing, phase, spread, size, sizeVar, rate, owed, fade, wob, lash = 0.9F;
      int kind;
      boolean loose;
      long seed;
   }

   /** Liquid is let out in steps of this many seconds whatever the frame rate, the solvers' own: else a slow frame lets out more of it, and faster. */
   static final float STEP = 1F / 120F;

   private final ArrayList<Jet> jets = new ArrayList<>();
   private float owedTime;
   float reach = 1F; // liquidDistancePct: how far from the wound its blood lands, of what the blow gives it
   private GlassShards.Rng rng = new GlassShards.Rng(0x5EED);
   int slot; // the ring's next particle
   int top; // particles used since the ring was last empty: what the passes have to look at
   int emittedTotal;

   int active() {
      return this.jets.size();
   }

   /** Something still pours; single drops (Liquid.drop) do not count. */
   boolean pours() {
      for (int i = this.jets.size() - 1; i >= 0; i--) {
         if (this.jets.get(i).time > 0.021F) {
            return true;
         }
      }
      return false;
   }

   void reseed() {
      this.rng = new GlassShards.Rng(0x5EED);
      this.slot = 0;
   }

   void clear() {
      this.jets.clear();
   }

   /** The anchor moved: what still flows goes on at its own place, not that many squares beside it. */
   void shift(int dx, int dy) {
      for (Jet j : this.jets) {
         j.x += dx;
         j.y += dy;
      }
   }

   /** Seconds a drop thrown up at {@code vz} from {@code h} metres over the ground needs to land. */
   private static float flight(float vz, float h) {
      return (vz + (float)Math.sqrt(vz * vz + 2F * Air.GRAVITY * h)) / Air.GRAVITY;
   }

   /**
    * How much of its speed a drop keeps (the same part of it up and sideways) to land at {@code reach} times the distance. Slower it also
    * falls sooner, so this is more than {@code reach} below 1; its weight would change nothing: everything falls alike.
    */
   static float slower(float vz, float h, float reach) {
      if (reach == 1F) {
         return 1F;
      }
      float lo = 0F, hi = Math.max(1F, reach), far = reach * flight(vz, h);
      for (int i = 0; i < 20; i++) {
         float k = (lo + hi) * 0.5F;
         if (k * flight(k * vz, h) < far) {
            lo = k;
         } else {
            hi = k;
         }
      }
      return (lo + hi) * 0.5F;
   }

   private float gauss() {
      return (this.rng.f() + this.rng.f() + this.rng.f() - 1.5F) * 1.6F;
   }

   /**
    * A stream of {@code seconds} (its speed and width falling to {@code fade} of the start), {@code fluid}: at rest density
    * for a solver of particle spacing {@code spacing}; else loose drops of radius {@code size}, {@code rate} a second.
    */
   Jet jet(int kind, boolean fluid, float spacing, float x, float y, float z, float vx, float vy, float vz, float radius, float seconds, float delay, float fade, float spread,
         float size, float rate) {
      if (this.jets.size() >= 200) {
         return null;
      }
      Jet j = new Jet();
      j.x = x;
      j.y = y;
      j.z = z;
      j.vx = vx;
      j.vy = vy;
      j.vz = vz;
      j.radius = radius;
      j.time = j.left = seconds;
      j.delay = delay;
      j.fade = fade;
      j.spread = spread;
      j.kind = kind;
      j.swing = fluid ? 0.55F : 0F;
      j.phase = this.rng.f() * 6.28F;
      j.loose = !fluid;
      j.size = fluid ? spacing * 0.62F : size;
      j.sizeVar = 1F;
      float v = (float)Math.sqrt(vx * vx + vy * vy + vz * vz);
      j.rate = fluid ? 0.8F * (float)Math.PI * radius * radius * v / (spacing * spacing * spacing) : rate;
      this.jets.add(j);
      return j;
   }

   /**
    * A wound: jets inside a cone round the blow (dx, dy, unit length on the map), and a mist of fine drops. {@code power} 1:
    * a hard blow; {@code amount}: how much of it.
    */
   void wound(boolean fluid, float spacing, float x, float y, float z, float dx, float dy, float power, float amount) {
      this.wound(fluid, spacing, x, y, z, dx, dy, power, amount, 1F);
   }

   /** {@code much}: this times the blood. Below 1 fewer and shorter jets, together exactly that part of it. */
   void wound(boolean fluid, float spacing, float x, float y, float z, float dx, float dy, float power, float amount, float much) {
      if (much > 1F) {
         amount *= much;
         much = 1F;
      }
      int all = Math.max(2, Math.round(5F * amount + this.rng.f() * 2F)), n = Math.max(1, Math.round(all * (float)Math.sqrt(much)));
      float length = all * much / n, h = Math.max(0.05F, z - (float)Math.floor(z / Liquid.LEVEL) * Liquid.LEVEL);
      for (int i = 0; i < n; i++) {
         float side = this.gauss() * 0.75F, up = 0.35F + this.gauss() * 0.7F, s = (1.6F + 3.4F * this.rng.f()) * power;
         float full = speed(s, side, up * 0.8F, 0.6F);
         s = aimed(s, side, up * 0.8F, 5F * power); // (the aim only turns it: a jet far off the blow's line is no faster than the fastest along it)
         float slow = slower(up * s * 0.8F + 0.6F, h, this.reach);
         float vx = (dx - dy * side) * s * slow, vy = (dy + dx * side) * s * slow, vz = (up * s * 0.8F + 0.6F) * slow;
         float r = (fluid ? 0.012F + 0.015F * this.rng.f() : 0.02F);
         if (fluid) {
            r *= (float)Math.sqrt(full / Math.max(1e-3F, Math.sqrt(vx * vx + vy * vy + vz * vz))); // slower and wider: as much blood in the same time, no denser
         }
         Jet j = this.jet(BLOOD, fluid, spacing, x + dx * 0.05F + this.gauss() * 0.05F, y + dy * 0.05F + this.gauss() * 0.05F, z + this.gauss() * 0.08F, vx, vy, vz, r, (0.05F + 0.11F * this.rng.f()) * length, 0.035F * this.rng.f() * i, 0.35F, (fluid ? 0.16F : 0.45F) * slow,
            0.0085F, 900F);
         if (j != null) {
            j.lash *= slow;
         }
      }
      for (int i = 0; i < 2 + (int)(2 * amount); i++) { // the mist: small, fast, wide
         float s = (2.5F + 3.5F * this.rng.f()) * power, side = this.gauss() * 1.1F, up = 0.25F + 0.5F * this.gauss();
         s = aimed(s, side, up, 6F * power);
         float slow = slower(s * up + 0.5F, h, this.reach);
         this.jet(BLOOD, false, spacing, x, y, z, (dx - dy * side) * s * slow, (dy + dx * side) * s * slow, (s * up + 0.5F) * slow, 0.03F, 0.03F, 0F, 0.6F, 1.3F * slow, 0.0042F, 1700F * much);
      }
   }

   private static float speed(float s, float side, float up, float lift) {
      return (float)Math.sqrt(s * s * (1F + side * side) + (s * up + lift) * (s * up + lift));
   }

   private static float aimed(float s, float side, float up, float most) {
      return Math.min(s, most / (float)Math.sqrt(1F + side * side + up * up));
   }

   /** This frame's events into {@code q} (q.dt seconds). Returns whether any particle was let out. */
   boolean emit(LiquidGpu.Params q) {
      q.nEvents = 0;
      q.emitted = 0;
      this.owedTime += q.dt;
      int steps = (int)(this.owedTime / STEP + 1e-3F);
      this.owedTime = Math.max(0F, this.owedTime - steps * STEP);
      if (steps == 0 || this.jets.isEmpty()) {
         return false;
      }
      int parts = Math.min(steps, Math.max(1, LiquidGpu.MAX_EVENTS / this.jets.size())); // (very many at once in a slow frame: coarser)
      float step = steps * STEP / parts;
      for (int k = parts - 1; k >= 0; k--) {
         this.emit(q, step, k * step);
      }
      this.emittedTotal += q.emitted;
      return q.nEvents > 0;
   }

   /** One step of {@code step} seconds that ended {@code ago} seconds before the frame's end: what it let out has gone that far. */
   private void emit(LiquidGpu.Params q, float step, float ago) {
      for (int i = this.jets.size() - 1; i >= 0; i--) {
         Jet j = this.jets.get(i);
         float dt = step;
         if (j.delay > 0F) {
            j.delay -= dt;
            continue;
         }
         dt = Math.min(dt, j.left);
         float k = 1F - (1F - j.fade) * (1F - j.left / j.time);
         float gust = 1F, throb = 1F;
         if (!j.loose) { // torn flesh does not pour like a pipe: it spurts, so its drops come unequal and unevenly spaced
            j.wob += (this.gauss() * 1.1F - j.wob) * Math.min(1F, dt * 70F);
            gust = Math.max(0.1F, 1F + 1.5F * j.wob);
            throb = Math.max(0.55F, 1F + 0.28F * j.wob);
         }
         j.owed += j.rate * dt * k * gust * (j.loose ? 1F : (0.6F + 0.4F * k) * (0.6F + 0.4F * k)); // (what its narrowing opening lets through: more would burst in the air)
         int n = Math.min((int)j.owed, 4096);
         j.owed -= n;
         if (n > 0 && q.nEvents < LiquidGpu.MAX_EVENTS) {
            // its aim swings as it weakens: the thread it draws in the air curves
            float a = (float)Math.sin(j.phase + (j.time - j.left) * 34F) * j.swing * 0.35F, ca = (float)Math.cos(a), sa = (float)Math.sin(a);
            float vz = j.vz + (float)Math.sin(j.phase * 1.7F + (j.time - j.left) * 41F) * j.swing * j.lash;
            float vx = (j.vx * ca - j.vy * sa) * k * throb, vy = (j.vx * sa + j.vy * ca) * k * throb;
            vz *= k * throb;
            this.event(q, j.x + vx * ago, j.y + vy * ago, j.z + (vz - 0.5F * Air.GRAVITY * ago) * ago, j.radius * (0.6F + 0.4F * k) * (float)Math.sqrt(gust / throb), vx, vy, vz - Air.GRAVITY * ago, j.spread, n, j.kind + (j.loose ? 2 : 0), j.size, -Math.max(dt, 1e-3F));
         }
         j.left -= dt;
         if (j.left <= 1e-4F) {
            this.jets.remove(i);
         }
      }
   }

   /** {@code shape} < 0: along the way of -shape seconds; 0..1: a ball, its drops' size spread. */
   void event(LiquidGpu.Params q, float x, float y, float z, float size, float vx, float vy, float vz, float spread, int n, int kind, float r, float shape) {
      if (q.nEvents >= LiquidGpu.MAX_EVENTS || n <= 0) {
         return;
      }
      int o = q.nEvents++ * LiquidGpu.EVENT;
      float[] e = q.events;
      e[o] = x;
      e[o + 1] = y;
      e[o + 2] = z;
      e[o + 3] = size;
      e[o + 4] = vx;
      e[o + 5] = vy;
      e[o + 6] = vz;
      e[o + 7] = spread;
      e[o + 8] = this.slot;
      e[o + 9] = q.emitted;
      e[o + 10] = n;
      e[o + 11] = kind;
      e[o + 12] = r;
      e[o + 13] = shape;
      e[o + 14] = 8F;
      e[o + 15] = this.rng.f() * 1000F;
      q.emitted += n;
      this.top = this.slot + n >= q.particles ? q.particles : Math.max(this.top, this.slot + n);
      this.slot = (this.slot + n) % q.particles;
      q.top = this.top;
   }
}
