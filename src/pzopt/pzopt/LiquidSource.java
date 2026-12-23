package pzopt;

import java.util.ArrayList;

/**
 * Where liquid comes from (game thread, no game classes): jets that last a moment (a spurt from a wound), pours, loose
 * spray. Each frame every source writes the particles it let out since the last one as an event of pzopt.LiquidGpu.
 */
final class LiquidSource {
   static final int BLOOD = 0, WATER = 1;

   private static final class Jet {
      float x, y, z, vx, vy, vz, radius, time, left, delay, swing, phase, spread, size, sizeVar, rate, owed, fade, wob;
      int kind;
      boolean loose;
      long seed;
   }

   private final ArrayList<Jet> jets = new ArrayList<>();
   private GlassShards.Rng rng = new GlassShards.Rng(0x5EED);
   int slot; // the ring's next particle
   int top; // particles used since the ring was last empty: what the passes have to look at
   int emittedTotal;

   int active() {
      return this.jets.size();
   }

   void reseed() {
      this.rng = new GlassShards.Rng(0x5EED);
      this.slot = 0;
   }

   void clear() {
      this.jets.clear();
   }

   private float gauss() {
      return (this.rng.f() + this.rng.f() + this.rng.f() - 1.5F) * 1.6F;
   }

   /**
    * A stream of {@code seconds} (its speed and width falling to {@code fade} of the start), {@code fluid}: at rest density
    * for a solver of particle spacing {@code spacing}; else loose drops of radius {@code size}, {@code rate} a second.
    */
   void jet(int kind, boolean fluid, float spacing, float x, float y, float z, float vx, float vy, float vz, float radius, float seconds, float delay, float fade, float spread,
         float size, float rate) {
      if (this.jets.size() >= 200) {
         return;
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
      float length = all * much / n;
      for (int i = 0; i < n; i++) {
         float side = this.gauss() * 0.75F, up = 0.35F + this.gauss() * 0.7F, s = (1.6F + 3.4F * this.rng.f()) * power;
         float vx = (dx - dy * side) * s, vy = (dy + dx * side) * s, vz = up * s * 0.8F + 0.6F;
         float r = (fluid ? 0.012F + 0.015F * this.rng.f() : 0.02F);
         this.jet(BLOOD, fluid, spacing, x + dx * 0.05F + this.gauss() * 0.05F, y + dy * 0.05F + this.gauss() * 0.05F, z + this.gauss() * 0.08F, vx, vy, vz, r, (0.05F + 0.11F * this.rng.f()) * length, 0.035F * this.rng.f() * i, 0.35F, fluid ? 0.16F : 0.45F,
            0.0085F, 900F);
      }
      for (int i = 0; i < 2 + (int)(2 * amount); i++) { // the mist: small, fast, wide
         float s = (2.5F + 3.5F * this.rng.f()) * power, side = this.gauss() * 1.1F;
         this.jet(BLOOD, false, spacing, x, y, z, (dx - dy * side) * s, (dy + dx * side) * s, s * (0.25F + 0.5F * this.gauss()) + 0.5F, 0.03F, 0.03F, 0F, 0.6F, 1.3F, 0.0042F, 1700F * much);
      }
   }

   /** This frame's events into {@code q} (q.dt seconds). Returns whether any particle was let out. */
   boolean emit(LiquidGpu.Params q) {
      q.nEvents = 0;
      q.emitted = 0;
      for (int i = this.jets.size() - 1; i >= 0; i--) {
         Jet j = this.jets.get(i);
         float dt = q.dt;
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
            float vz = j.vz + (float)Math.sin(j.phase * 1.7F + (j.time - j.left) * 41F) * j.swing * 0.9F;
            this.event(q, j.x, j.y, j.z, j.radius * (0.6F + 0.4F * k) * (float)Math.sqrt(gust / throb), (j.vx * ca - j.vy * sa) * k * throb, (j.vx * sa + j.vy * ca) * k * throb, vz * k * throb, j.spread, n, j.kind + (j.loose ? 2 : 0), j.size, -Math.max(dt, 1e-3F));
         }
         j.left -= dt;
         if (j.left <= 1e-4F) {
            this.jets.remove(i);
         }
      }
      this.emittedTotal += q.emitted;
      return q.nEvents > 0;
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
