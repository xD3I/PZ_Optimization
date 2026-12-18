package pzopt;

import java.util.ArrayList;

/**
 * The maths of glassShatter (pzopt.GlassShatter), free of game classes: how a pane breaks and how each shard flies.
 *
 * <p>Pattern: the Voronoi cells of seeds laid on rings round the point of impact, the rings growing outward: small pieces at
 * the impact, long radial ones toward the frame; the cells of a rectangle's Voronoi diagram cover it exactly, without gaps
 * or overlaps. A few patterns are made once in the unit square and stretched to the pane (a cell partition stays one).
 *
 * <p>Motion: computed once when the window breaks, as at most {@link #MAX_SEGS} pieces of closed form: flight under
 * gravity, cut where the shard meets the floor (it bounces once or twice), a wall or a higher surface (it drops back), a short
 * slide, rest lying flat. The vertex shader evaluates the piece its time falls into, so a flying shard costs the game
 * thread nothing per frame. {@link #pose} is the same evaluation in Java (the tests, the rig's log).
 *
 * <p>Units: squares, x east, y south; z up in the same length (a level is {@link #LEVEL} squares, as in the game's
 * physics: a square is about a metre). Seconds.
 */
final class GlassShards {
   private GlassShards() {
   }

   static final float LEVEL = 2.4494898F;
   static final float G = 9.81F;
   static final int MAX_SEGS = 7;
   static final int SEG = 16; // floats a segment: position, start time | velocity, slide factor (< 0: gravity) | quaternion | spin (rad/s)
   static final int MAX_SHARDS = 80;
   static final float REST = 0.006F; // a resting shard's height over its floor

   /** Our own random numbers: the game's Rand decides gameplay and is never touched. */
   static final class Rng {
      private long s;

      Rng(long seed) {
         this.s = seed;
      }

      long next() {
         long z = this.s += 0x9E3779B97F4A7C15L;
         z = (z ^ z >>> 30) * 0xBF58476D1CE4E5B9L;
         z = (z ^ z >>> 27) * 0x94D049BB133111EBL;
         return z ^ z >>> 31;
      }

      float f() {
         return (this.next() >>> 40) * 0x1p-24F;
      }

      float range(float a, float b) {
         return a + (b - a) * this.f();
      }
   }

   // ------------------------------------------------------------------------------------------------------------ pattern

   /** A pane's pieces in the unit square (x along the pane, y up), counter-clockwise polygons. */
   static final class Pattern {
      final float ix, iy; // the point of impact
      final float[][] cells;

      Pattern(float ix, float iy, float[][] cells) {
         this.ix = ix;
         this.iy = iy;
         this.cells = cells;
      }
   }

   /**
    * About {@code want} pieces (at most MAX_SHARDS) round the impact (ix, iy) of a pane whose width is {@code aspect} of its
    * height (the rings are round on the pane, not in the unit square).
    */
   static Pattern pattern(float ix, float iy, float aspect, int want, long seed) {
      Rng r = new Rng(seed);
      want = Math.min(want, MAX_SHARDS);
      ArrayList<float[]> seeds = new ArrayList<>();
      // the farthest corner, in pane heights
      float far = 0F;
      for (int c = 0; c < 4; c++) {
         far = Math.max(far, (float)Math.hypot(((c & 1) - ix) * aspect, (c >> 1) - iy));
      }
      int spokes = want < 45 ? 7 : 9;
      for (int rings = 2; rings <= 24; rings++) { // the fewest rings that give the wanted number inside the pane
         seeds.clear();
         seeds.add(new float[] {ix, iy});
         Rng q = new Rng(seed + 17);
         for (int k = 1; k <= rings; k++) {
            float rad = far * (float)Math.pow(k / (float)rings, 1.6);
            float turn = q.f();
            int n = spokes + (k & 1);
            for (int j = 0; j < n; j++) {
               double a = (j + turn + q.range(-0.28F, 0.28F)) * 2.0 * Math.PI / n;
               float rr = rad * q.range(0.86F, 1.08F);
               float x = ix + (float)Math.cos(a) * rr / aspect, y = iy + (float)Math.sin(a) * rr;
               if (x > 0.01F && x < 0.99F && y > 0.01F && y < 0.99F) {
                  seeds.add(new float[] {x, y});
               }
            }
         }
         if (seeds.size() >= want) {
            break;
         }
      }
      while (seeds.size() > want) { // thin out, never the piece at the impact
         seeds.remove(1 + (int)(r.f() * (seeds.size() - 1)));
      }
      int n = seeds.size();
      ArrayList<float[]> cells = new ArrayList<>(n);
      float[] a = new float[64], b = new float[64];
      for (int i = 0; i < n; i++) {
         float sx = seeds.get(i)[0], sy = seeds.get(i)[1];
         int m = 4;
         a[0] = 0F; a[1] = 0F; a[2] = 1F; a[3] = 0F; a[4] = 1F; a[5] = 1F; a[6] = 0F; a[7] = 1F;
         for (int j = 0; j < n && m > 2; j++) {
            if (j == i) {
               continue;
            }
            // keep the side of the bisector nearer to seed i (distances on the pane: x counts aspect)
            float ox = seeds.get(j)[0], oy = seeds.get(j)[1];
            float nx = (ox - sx) * aspect * aspect, ny = oy - sy;
            float d = nx * (ox + sx) * 0.5F + ny * (oy + sy) * 0.5F;
            int o = 0;
            for (int k = 0; k < m; k++) {
               float px = a[k * 2], py = a[k * 2 + 1];
               int k2 = (k + 1) % m;
               float qx = a[k2 * 2], qy = a[k2 * 2 + 1];
               float dp = nx * px + ny * py - d, dq = nx * qx + ny * qy - d;
               if (dp <= 0F) {
                  b[o * 2] = px;
                  b[o * 2 + 1] = py;
                  o++;
               }
               if (dp < 0F && dq > 0F || dp > 0F && dq < 0F) {
                  float t = dp / (dp - dq);
                  b[o * 2] = px + (qx - px) * t;
                  b[o * 2 + 1] = py + (qy - py) * t;
                  o++;
               }
            }
            float[] sw = a;
            a = b;
            b = sw;
            m = o;
         }
         if (m > 2) {
            cells.add(java.util.Arrays.copyOf(a, m * 2));
         }
      }
      return new Pattern(ix, iy, cells.toArray(new float[0][]));
   }

   static float area(float[] poly) {
      float s = 0F;
      int n = poly.length / 2;
      for (int i = 0; i < n; i++) {
         int j = (i + 1) % n;
         s += poly[i * 2] * poly[j * 2 + 1] - poly[j * 2] * poly[i * 2 + 1];
      }
      return s * 0.5F;
   }

   /** The polygon's centre of area into out[0..1]. */
   static void centre(float[] poly, float[] out) {
      double cx = 0, cy = 0, s = 0;
      int n = poly.length / 2;
      for (int i = 0; i < n; i++) {
         int j = (i + 1) % n;
         double w = (double)poly[i * 2] * poly[j * 2 + 1] - (double)poly[j * 2] * poly[i * 2 + 1];
         s += w;
         cx += (poly[i * 2] + poly[j * 2]) * w;
         cy += (poly[i * 2 + 1] + poly[j * 2 + 1]) * w;
      }
      if (Math.abs(s) < 1e-9) {
         out[0] = poly[0];
         out[1] = poly[1];
         return;
      }
      out[0] = (float)(cx / (3.0 * s));
      out[1] = (float)(cy / (3.0 * s));
   }

   // ------------------------------------------------------------------------------------------------------------- flight

   /** What the shards can hit. */
   interface World {
      /** The height (in squares) of the highest surface at or under height h in the square (x, y): the floor, a counter's top. */
      float floor(int x, int y, float h);

      /** Is the way from square (x, y) to its neighbour (nx, ny) closed at height h (a wall, a closed door or window, furniture)? */
      boolean wall(int x, int y, int nx, int ny, float h);
   }

   /** One shard's flight: its pieces and when it came to rest. */
   static final class Flight {
      final float[] seg = new float[MAX_SEGS * SEG];
      int n;
      float rest; // seconds: lying still from here on
      int bounces, walls;
   }

   private static void put(Flight f, float x, float y, float z, float t, float vx, float vy, float vz, float slide) {
      int o = f.n++ * SEG;
      f.seg[o] = x;
      f.seg[o + 1] = y;
      f.seg[o + 2] = z;
      f.seg[o + 3] = t;
      f.seg[o + 4] = vx;
      f.seg[o + 5] = vy;
      f.seg[o + 6] = vz;
      f.seg[o + 7] = slide;
   }

   /** Time until a body at height z with upward speed vz has fallen to h (0 when it is there already and moving down). */
   static float fall(float z, float vz, float h) {
      float d = vz * vz + 2F * G * (z - h);
      if (d <= 0F) {
         return 0F; // never that high: it is under the surface's height
      }
      return Math.max(0F, (vz + (float)Math.sqrt(d)) / G);
   }

   /**
    * The flight of a shard let go at time t0 from (x, y, z) with velocity v, lying in the plane of quaternion q0 and turning
    * at {@code spin} rad/s round a random axis. {@code radius}: half its size (it meets the floor that high while it tumbles).
    */
   static void fly(World w, Rng r, float x, float y, float z, float t0, float vx, float vy, float vz, float[] q0, float spin, float radius, Flight f) {
      f.n = 0;
      f.bounces = 0;
      f.walls = 0;
      int want = r.f() < 0.55F ? 2 : 1;
      float t = t0;
      int[] hopStart = new int[MAX_SEGS + 1];
      int hops = 0;
      hopStart[hops++] = 0;
      put(f, x, y, z, t, vx, vy, vz, -1F);
      int ix = (int)Math.floor(x), iy = (int)Math.floor(y);
      float end = t; // when the last hop lands
      while (true) {
         // one flight from (x, y, z, t) with (vx, vy, vz), square by square, until it meets a floor
         float from = 0F; // seconds into this piece already known to be free
         boolean landed = false;
         while (!landed) {
            float hz = z + vz * from - 0.5F * G * from * from;
            float fl = w.floor(ix, iy, hz);
            float contact = f.bounces < want ? Math.min(radius * 0.5F, 0.03F) : REST;
            float tf = Math.max(from, fall(z, vz, fl + contact));
            float tx = vx > 1e-5F ? (ix + 1 - x) / vx : vx < -1e-5F ? (ix - x) / vx : Float.MAX_VALUE;
            float ty = vy > 1e-5F ? (iy + 1 - y) / vy : vy < -1e-5F ? (iy - y) / vy : Float.MAX_VALUE;
            float tm = Math.max(from, Math.min(tx, ty));
            if (tf <= tm) {
               float nx = x + vx * tf, ny = y + vy * tf, nz = fl + contact, nvz = vz - G * tf;
               t += tf;
               // the edge of the square it landed in, kept a hair inside against rounding
               x = Math.max(ix + 1e-3F, Math.min(ix + 1 - 1e-3F, nx));
               y = Math.max(iy + 1e-3F, Math.min(iy + 1 - 1e-3F, ny));
               z = nz;
               vz = nvz;
               landed = true;
               break;
            }
            boolean alongX = tx <= ty;
            int nx = alongX ? ix + (vx > 0F ? 1 : -1) : ix, ny = alongX ? iy : iy + (vy > 0F ? 1 : -1);
            float h = z + vz * tm - 0.5F * G * tm * tm;
            if (w.wall(ix, iy, nx, ny, h)) {
               // back off the wall: most of the speed into it is lost
               f.walls++;
               x = x + vx * tm;
               y = y + vy * tm;
               z = h;
               vz = vz - G * tm;
               t += tm;
               if (alongX) {
                  x = vx > 0F ? ix + 1 - 0.01F : ix + 0.01F;
                  y = Math.max(iy + 1e-3F, Math.min(iy + 1 - 1e-3F, y));
                  vx *= -0.22F;
                  vy *= 0.6F;
               } else {
                  y = vy > 0F ? iy + 1 - 0.01F : iy + 0.01F;
                  x = Math.max(ix + 1e-3F, Math.min(ix + 1 - 1e-3F, x));
                  vy *= -0.22F;
                  vx *= 0.6F;
               }
               if (f.n >= 4 || f.walls > 2) { // pieces run out: straight down and stay
                  vx = 0F;
                  vy = 0F;
                  want = f.bounces;
               }
               put(f, x, y, z, t, vx, vy, vz, -1F);
               from = 0F;
               continue;
            }
            ix = nx;
            iy = ny;
            from = tm;
         }
         end = t;
         if (f.bounces < want && f.n < 5 && -vz > 0.6F) {
            f.bounces++;
            float turn = r.range(-0.5F, 0.5F), c = (float)Math.cos(turn), s = (float)Math.sin(turn), k = r.range(0.4F, 0.65F);
            float ox = vx;
            vx = (ox * c - vy * s) * k;
            vy = (ox * s + vy * c) * k;
            vz = -vz * r.range(0.16F, 0.3F);
            hopStart[hops++] = f.n;
            put(f, x, y, z, t, vx, vy, vz, -1F);
            continue;
         }
         break;
      }
      hopStart[hops] = f.n;
      // a landing that still stood on its contact height: it lies down during the slide's first moment (a few mm)
      float fl = w.floor(ix, iy, z) + REST;
      float slide = 0.10F + 0.12F * r.f();
      vx *= 0.45F;
      vy *= 0.45F;
      // the slide ends v * T / 2 away, inside its square
      float lim = 0.04F, dx = vx * slide * 0.5F, dy = vy * slide * 0.5F;
      float ex = Math.max(Math.min(x, ix + lim), Math.min(Math.max(x, ix + 1 - lim), x + dx));
      float ey = Math.max(Math.min(y, iy + lim), Math.min(Math.max(y, iy + 1 - lim), y + dy));
      vx = (ex - x) * 2F / slide;
      vy = (ey - y) * 2F / slide;
      put(f, x, y, Math.max(z, fl), t, vx, vy, (fl - Math.max(z, fl)) * 2F / slide, 1F / slide);
      f.rest = t + slide;
      // turning: a free tumble a hop, another axis after each bounce; the last hop's turn ends lying flat
      float[] q = q0.clone(), flat = new float[4], rel = new float[4], ax = new float[3];
      float sp = spin;
      for (int h = 0; h < hops; h++) {
         int a = hopStart[h], b = hopStart[h + 1];
         float hopFrom = f.seg[a * SEG + 3], hopTo = h + 1 < hops ? f.seg[hopStart[h + 1] * SEG + 3] : end;
         axis(r, ax);
         float om = sp * r.range(0.6F, 1.3F);
         if (h == hops - 1 && hopTo - hopFrom < 0.06F) {
            om = 0F; // too short to turn in: it tips over while it slides
         } else if (h == hops - 1) {
            lieFlat(q, flat);
            mulConj(flat, q, rel); // the turn from q to flat
            float sn = (float)Math.sqrt(rel[0] * rel[0] + rel[1] * rel[1] + rel[2] * rel[2]);
            float ang = 2F * (float)Math.atan2(sn, rel[3]); // 0..pi (lieFlat picks the nearer side)
            if (sn > 1e-4F) {
               ax[0] = rel[0] / sn;
               ax[1] = rel[1] / sn;
               ax[2] = rel[2] / sn;
            } else {
               ax[0] = 1F;
               ax[1] = 0F;
               ax[2] = 0F;
               ang = 0F;
            }
            float dur = Math.max(1e-3F, hopTo - hopFrom);
            int turns = Math.max(0, Math.round((om * dur - ang) / (2F * (float)Math.PI)));
            om = (ang + turns * 2F * (float)Math.PI) / dur;
         }
         for (int i = a; i < b; i++) {
            float from = f.seg[i * SEG + 3], to = i + 1 < b ? f.seg[(i + 1) * SEG + 3] : hopTo;
            turn(f, i, q, ax, om);
            rotate(q, ax, om * (to - from));
         }
         sp *= 0.55F;
      }
      // the slide: what is left of the turn to lying flat (nothing, unless the last hop was too short for it)
      lieFlat(q, flat);
      mulConj(flat, q, rel);
      float left = (float)Math.sqrt(rel[0] * rel[0] + rel[1] * rel[1] + rel[2] * rel[2]);
      if (left > 1e-3F) {
         for (int i = 0; i < 3; i++) {
            ax[i] = rel[i] / left;
         }
         turn(f, f.n - 1, q, ax, 2F * (float)Math.atan2(left, rel[3]) / slide);
      } else {
         turn(f, f.n - 1, q, ax, 0F);
      }
   }

   private static void turn(Flight f, int i, float[] q, float[] ax, float om) {
      int o = i * SEG;
      System.arraycopy(q, 0, f.seg, o + 8, 4);
      f.seg[o + 12] = ax[0] * om;
      f.seg[o + 13] = ax[1] * om;
      f.seg[o + 14] = ax[2] * om;
   }

   private static void axis(Rng r, float[] out) {
      float z = r.range(-0.6F, 0.6F);
      double a = r.f() * 2.0 * Math.PI;
      float s = (float)Math.sqrt(1F - z * z);
      out[0] = (float)Math.cos(a) * s;
      out[1] = (float)Math.sin(a) * s;
      out[2] = z;
   }

   /** q turned by angle a round the world axis ax (|ax| = 1). */
   static void rotate(float[] q, float[] ax, float a) {
      float s = (float)Math.sin(a * 0.5F), c = (float)Math.cos(a * 0.5F);
      mul(ax[0] * s, ax[1] * s, ax[2] * s, c, q[0], q[1], q[2], q[3], q);
   }

   private static void mul(float ax, float ay, float az, float aw, float bx, float by, float bz, float bw, float[] out) {
      float x = aw * bx + ax * bw + ay * bz - az * by;
      float y = aw * by - ax * bz + ay * bw + az * bx;
      float z = aw * bz + ax * by - ay * bx + az * bw;
      float w = aw * bw - ax * bx - ay * by - az * bz;
      float k = 1F / (float)Math.sqrt(x * x + y * y + z * z + w * w);
      out[0] = x * k;
      out[1] = y * k;
      out[2] = z * k;
      out[3] = w * k;
   }

   /** a * conj(b), with w >= 0. */
   private static void mulConj(float[] a, float[] b, float[] out) {
      mul(a[0], a[1], a[2], a[3], -b[0], -b[1], -b[2], b[3], out);
      if (out[3] < 0F) {
         for (int i = 0; i < 4; i++) {
            out[i] = -out[i];
         }
      }
   }

   static void apply(float[] q, float x, float y, float z, float[] out) {
      float tx = 2F * (q[1] * z - q[2] * y), ty = 2F * (q[2] * x - q[0] * z), tz = 2F * (q[0] * y - q[1] * x);
      out[0] = x + q[3] * tx + q[1] * tz - q[2] * ty;
      out[1] = y + q[3] * ty + q[2] * tx - q[0] * tz;
      out[2] = z + q[3] * tz + q[0] * ty - q[1] * tx;
   }

   /** The smallest turn of q that brings the shard's normal (its local z) straight up or straight down. */
   private static void lieFlat(float[] q, float[] out) {
      float[] n = new float[3];
      apply(q, 0F, 0F, 1F, n);
      float up = n[2] >= 0F ? 1F : -1F;
      // axis = n x (0, 0, up)
      float ax = n[1] * up, ay = -n[0] * up, s = (float)Math.sqrt(ax * ax + ay * ay);
      System.arraycopy(q, 0, out, 0, 4);
      if (s > 1e-5F) {
         rotate(out, new float[] {ax / s, ay / s, 0F}, (float)Math.atan2(s, n[2] * up));
      }
   }

   /** The quaternion of a shard in its window: local x along the pane, y up, z off it. */
   static float[] paneQuat(boolean north) {
      // north wall: x -> east, y -> up, z -> north; west wall: x -> south, y -> up, z -> east
      float h = (float)Math.sqrt(0.5);
      if (north) {
         return new float[] {h, 0F, 0F, h}; // a quarter turn round x: y -> z, z -> -y
      }
      float[] q = {h, 0F, 0F, h};
      rotate(q, new float[] {0F, 0F, 1F}, (float)(Math.PI * 0.5)); // ... and one round z: x -> y, -y -> x
      return q;
   }

   /** The shard at time t: position into p, orientation into q (what the vertex shader computes). */
   static void pose(float[] seg, int off, int n, float t, float[] p, float[] q) {
      int i = 0;
      while (i + 1 < n && t >= seg[off + (i + 1) * SEG + 3]) {
         i++;
      }
      int o = off + i * SEG;
      float d = Math.max(0F, t - seg[o + 3]);
      float s = seg[o + 7];
      if (s >= 0F) { // the slide: stops after 1 / s
         d = s > 0F ? Math.min(d, 1F / s) : 0F;
         float k = d - 0.5F * s * d * d;
         p[0] = seg[o] + seg[o + 4] * k;
         p[1] = seg[o + 1] + seg[o + 5] * k;
         p[2] = seg[o + 2] + seg[o + 6] * k;
      } else {
         p[0] = seg[o] + seg[o + 4] * d;
         p[1] = seg[o + 1] + seg[o + 5] * d;
         p[2] = seg[o + 2] + seg[o + 6] * d - 0.5F * G * d * d;
      }
      q[0] = seg[o + 8];
      q[1] = seg[o + 9];
      q[2] = seg[o + 10];
      q[3] = seg[o + 11];
      float wx = seg[o + 12], wy = seg[o + 13], wz = seg[o + 14], w = (float)Math.sqrt(wx * wx + wy * wy + wz * wz);
      if (w > 1e-5F) {
         rotate(q, new float[] {wx / w, wy / w, wz / w}, w * d);
      }
   }

   // -------------------------------------------------------------------------------------------------------------- push

   /** What broke the window. */
   enum Cause {
      UNKNOWN, BULLET, MELEE, ZOMBIE, EXPLOSION, VEHICLE
   }

   /**
    * The push a shard starts with. {@code dist}: from the impact, in squares; (da, dh): from the impact to the shard along
    * the pane and up, unit length or 0. The result: out = {speed along the pane, off the pane, up, release time, spin}.
    * {@code lean}: the blow's own direction along the pane (a bullet or a blast from the side), per unit off it.
    */
   static void push(Cause c, float dist, float da, float dh, float lean, Rng r, float[] out) {
      float along, off, up, rel, spin;
      switch (c) {
         case BULLET: {
            // a narrow fast spray from the hole; the rest of the pane cracks and drops a moment later
            float near = (float)Math.exp(-dist * dist / (0.17F * 0.17F));
            off = r.range(0.08F, 0.4F) + near * r.range(4.5F, 8.5F);
            along = off * (lean + r.range(-0.1F, 0.1F)) + da * r.range(0F, 0.3F);
            up = near * r.range(-0.2F, 1.1F) + r.range(-0.1F, 0.1F);
            rel = near > 0.35F ? 0.0F : 0.04F + dist * 0.28F + 0.12F * r.f();
            spin = 4F + 16F * near;
            break;
         }
         case MELEE: {
            float near = (float)Math.exp(-dist / 0.55F);
            boolean drops = r.f() > 0.35F + 0.5F * near; // cracked loose, not struck: it falls under the sill (where the game's tile lies)
            off = drops ? r.range(0.1F, 0.45F) : r.range(0.6F, 1.4F) + near * r.range(0.8F, 2.4F);
            along = off * lean + da * (drops ? r.range(0F, 0.35F) : r.range(0.3F, 1.5F));
            up = drops ? r.range(-0.1F, 0.2F) : dh * r.range(0.1F, 0.9F) + r.range(0F, 0.7F) * near;
            rel = dist * (drops ? 0.2F : 0.07F) + 0.02F * r.f();
            spin = drops ? 3.5F : 7F;
            break;
         }
         case EXPLOSION: {
            boolean drops = r.f() < 0.3F; // the rim's pieces, held by the frame for a moment
            off = drops ? r.range(0.2F, 0.8F) : r.range(3.0F, 9.0F);
            along = off * lean + da * (drops ? r.range(0F, 0.5F) : r.range(0.4F, 2.2F));
            up = drops ? r.range(-0.1F, 0.3F) : r.range(-0.2F, 2.4F);
            rel = drops ? 0.03F + 0.1F * r.f() : dist * 0.01F;
            spin = drops ? 5F : 15F;
            break;
         }
         case VEHICLE: {
            float hard = r.f(); // a push, not a blast: many just fall
            off = 0.25F + 4.75F * hard * hard;
            along = off * lean + da * r.range(0.2F, 1.4F);
            up = r.range(0F, 1.5F);
            rel = dist * 0.03F;
            spin = 10F;
            break;
         }
         case ZOMBIE: {
            // beaten in by hand: it sags out of the frame, most of it lands under the sill
            float near = (float)Math.exp(-dist / 0.4F);
            off = r.range(0.25F, 0.75F) + near * r.range(0.3F, 1.1F);
            along = da * r.range(0F, 0.45F);
            up = r.range(-0.1F, 0.25F);
            rel = dist * 0.16F + 0.09F * r.f();
            spin = 4F;
            break;
         }
         default: {
            off = r.range(0.4F, 1.1F);
            along = da * r.range(0F, 0.5F);
            up = r.range(-0.1F, 0.2F);
            rel = dist * 0.14F + 0.06F * r.f();
            spin = 4.5F;
         }
      }
      out[0] = along;
      out[1] = off;
      out[2] = up;
      out[3] = rel;
      out[4] = spin;
   }
}
