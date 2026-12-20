package pzopt;

import java.util.Arrays;

/**
 * How sounds reach one listener through {@link SoundMap}. One flood over the squares from the listener finds the cheapest way to every square at once
 * (distance, the kinds crossed), so a hundred sounds cost hardly more than one. For a sound behind something, {@link #hear} weighs the straight line
 * through the walls against that way round: what comes out is the dB lost in three bands, how far the sound has come, and the direction it seems to
 * come from, which is the first corner of the way (the open door, the window) once that way carries more than the wall lets through.
 */
final class SoundPaths {
   private static final float PER_SQUARE = 0.6F, MOST = 64.0F; // dB of the flood's cost: what a square further costs, and where it gives up
   private static final int STEPS = 4; // buckets a dB
   /** dB lost for going round a corner, per radian: low, middle, high. */
   private static final float[] BEND = {0.8F, 2.0F, 5.0F};
   /** The most the walls take, so that a horde in the next house never goes silent. */
   static final float[] CAP = {14, 24, 45};

   final SoundMap map;
   float x, y, z; // the listener's ear
   private final float[] cost = new float[SoundMap.SIZE];
   private final int[] from = new int[SoundMap.SIZE];
   private final boolean[] sky = new boolean[SoundMap.SIZE];
   private int skyVersion = -1;
   private int[][] bucket = new int[(int) (MOST * STEPS) + 80][64];
   private final int[] fill = new int[this.bucket.length];
   private int seenX, seenY, seenZ, seenVersion = -1;
   /** The cheapest square under the open sky, or -1. */
   private int out = -1;
   /** Grows with every flood. */
   int floods;
   int settled;

   SoundPaths(SoundMap map) {
      this.map = map;
   }

   /** One sound's way to the ear, filled by {@link #hear}. */
   static final class Way {
      float dirX = 1, dirY, dirZ; // where it seems to come from, a unit vector in squares (a storey = 3)
      float distance;
      final float[] loss = new float[3]; // dB, low middle high
      boolean free = true; // nothing in between
      float round; // 0 straight through, 1 all of it round the corner
   }

   boolean skyAt(int x, int y, int z) {
      this.roofs();
      return this.map.has(x, y, z) && this.sky[this.map.index(x, y, z)];
   }

   private void roofs() {
      if (this.skyVersion == this.map.version) {
         return;
      }
      this.skyVersion = this.map.version;
      int layer = SoundMap.LAYER;
      Arrays.fill(this.sky, SoundMap.SIZE - layer, SoundMap.SIZE, true);
      for (int i = SoundMap.SIZE - layer - 1; i >= 0; i--) {
         this.sky[i] = this.sky[i + layer] && this.map.floor[i + layer] == 0;
      }
   }

   /** The listener now; floods again when it changed square or the map changed. True if it did. */
   boolean listen(float x, float y, float z) {
      this.x = x;
      this.y = y;
      this.z = z;
      int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
      if (this.seenVersion == this.map.version && ix == this.seenX && iy == this.seenY && iz == this.seenZ) {
         return false;
      }
      this.seenVersion = this.map.version;
      this.seenX = ix;
      this.seenY = iy;
      this.seenZ = iz;
      this.roofs();
      this.flood(ix, iy, iz);
      this.floods++;
      return true;
   }

   private void push(int node, float c, int parent) {
      if (c < this.cost[node] && c < MOST) {
         this.cost[node] = c;
         this.from[node] = parent;
         int b = (int) (c * STEPS);
         int n = this.fill[b];
         if (n == this.bucket[b].length) {
            this.bucket[b] = Arrays.copyOf(this.bucket[b], n * 2);
         }
         this.bucket[b][n] = node;
         this.fill[b] = n + 1;
      }
   }

   private void flood(int ix, int iy, int iz) {
      Arrays.fill(this.cost, Float.MAX_VALUE);
      Arrays.fill(this.fill, 0);
      this.out = -1;
      this.settled = 0;
      SoundMap m = this.map;
      if (!m.has(ix, iy, iz)) {
         return;
      }
      final byte[] north = m.north, west = m.west, floor = m.floor;
      final float[] mid = SoundMap.MID;
      final int side = SoundMap.SIDE, layer = SoundMap.LAYER;
      final float diagonal = PER_SQUARE * 1.41421356F, storey = PER_SQUARE * SoundMap.STOREY;
      this.push(m.index(ix, iy, iz), 0, -1);
      for (int b = 0; b < (int) (MOST * STEPS); b++) {
         for (int k = 0; k < this.fill[b]; k++) { // grows while it is read
            int n = this.bucket[b][k];
            float c = this.cost[n];
            if ((int) (c * STEPS) != b) {
               continue; // a cheaper way was found since
            }
            this.settled++;
            if (this.out < 0 && this.sky[n]) {
               this.out = n;
            }
            int q = n % layer, x = q % side, y = q / side;
            boolean r = x + 1 < side, l = x > 0, d = y + 1 < side, u = y > 0;
            float e = r ? mid[west[n + 1]] : 99, w = l ? mid[west[n]] : 99, s = d ? mid[north[n + side]] : 99, o = u ? mid[north[n]] : 99;
            if (r) this.push(n + 1, c + PER_SQUARE + e, n);
            if (l) this.push(n - 1, c + PER_SQUARE + w, n);
            if (d) this.push(n + side, c + PER_SQUARE + s, n);
            if (u) this.push(n - side, c + PER_SQUARE + o, n);
            // a diagonal step goes either way round the corner, whichever takes less
            if (r && d) this.push(n + 1 + side, c + diagonal + Math.min(e + mid[north[n + 1 + side]], s + mid[west[n + 1 + side]]), n);
            if (l && d) this.push(n - 1 + side, c + diagonal + Math.min(w + mid[north[n - 1 + side]], s + mid[west[n + side]]), n);
            if (r && u) this.push(n + 1 - side, c + diagonal + Math.min(e + mid[north[n + 1]], o + mid[west[n + 1 - side]]), n);
            if (l && u) this.push(n - 1 - side, c + diagonal + Math.min(w + mid[north[n - 1]], o + mid[west[n - side]]), n);
            if (n + layer < SoundMap.SIZE) this.push(n + layer, c + storey + mid[floor[n + layer]], n);
            if (n >= layer) this.push(n - layer, c + storey + mid[floor[n]], n);
         }
      }
   }

   private final int[] chain = new int[512];
   private final float[] px = new float[514], py = new float[514], pz = new float[514], a0 = new float[514], a1 = new float[514], a2 = new float[514];
   private final float[] straight = new float[3], test = new float[3];

   /** A sound at (sx, sy, sz); {@code open}: it hangs in the sky (helicopter, thunder), only its direction counts and any square under the sky hears it. */
   void hear(float sx, float sy, float sz, boolean open, Way to) {
      float dx = sx - this.x, dy = sy - this.y, dz = (sz - this.z) * SoundMap.STOREY, d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
      to.loss[0] = to.loss[1] = to.loss[2] = 0;
      to.round = 0;
      to.distance = d;
      if (d > 0.05F) {
         to.dirX = dx / d;
         to.dirY = dy / d;
         to.dirZ = dz / d;
      } else {
         to.dirX = -0.70710677F; // in the listener: straight up the screen
         to.dirY = -0.70710677F;
         to.dirZ = 0;
      }
      this.straight[0] = this.straight[1] = this.straight[2] = 0;
      if (open) { // to where its line leaves the window's top
         float up = Math.max(0.2F, to.dirZ), t = (this.map.z0 + SoundMap.LEVELS - 0.01F - this.z) * SoundMap.STOREY / up;
         this.map.line(this.x, this.y, this.z, this.x + to.dirX * t, this.y + to.dirY * t, this.map.z0 + SoundMap.LEVELS - 0.01F, this.straight);
      } else {
         this.map.line(this.x, this.y, this.z, sx, sy, sz, this.straight);
      }
      to.free = this.straight[1] < 0.5F;
      if (to.free) {
         return;
      }
      int goal = open ? this.out : this.map.has((int) Math.floor(sx), (int) Math.floor(sy), (int) Math.floor(sz)) ? this.map.index((int) Math.floor(sx), (int) Math.floor(sy), (int) Math.floor(sz)) : -1;
      boolean way = goal >= 0 && this.cost[goal] < MOST && this.round(goal, sx, sy, sz, open);
      // a way that is the straight line itself must not count twice
      float own = !way ? 0 : open ? 1 : Math.min(1, Math.max((this.roundLength - d) / 0.5F, (this.straight[1] - this.roundLoss[1]) / 3));
      way &= own > 0;
      float direct = energy(this.straight[1]), around = way ? own * energy(this.roundLoss[1] + PER_SQUARE * Math.max(0, this.roundLength - d)) : 0;
      if (way && !open) {
         float w = around * around / (around * around + direct * direct + 1e-12F);
         to.round = w;
         to.distance = d + w * Math.max(0, this.roundLength - d);
      } else if (way) {
         to.round = around * around / (around * around + direct * direct + 1e-12F);
      }
      for (int i = 0; i < 3; i++) {
         float e = energy(this.straight[i]) + (way ? own * energy(this.roundLoss[i]) : 0);
         to.loss[i] = Math.max(0, Math.min(CAP[i], -10 * (float) Math.log10(Math.max(1e-9F, e))));
      }
      if (to.round > 0.01F) {
         float w = to.round, vx = to.dirX * (1 - w) + this.firstX * w, vy = to.dirY * (1 - w) + this.firstY * w, vz = to.dirZ * (1 - w) + this.firstZ * w;
         float l = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
         if (l > 0.05F) {
            to.dirX = vx / l;
            to.dirY = vy / l;
            to.dirZ = vz / l;
         }
      }
   }

   private static float energy(float db) {
      return (float) Math.pow(10, -db / 10);
   }

   private final float[] roundLoss = new float[3];
   private float roundLength, firstX, firstY, firstZ;

   /** The flood's way to a square, pulled tight: its length, what it crosses and the bends; the direction of its first corner. */
   private boolean round(int goal, float sx, float sy, float sz, boolean open) {
      int n = 0;
      for (int at = goal; at >= 0; at = this.from[at]) {
         if (n == this.chain.length) {
            return false;
         }
         this.chain[n++] = at;
      }
      // points from the ear to the sound, with the losses up to each
      SoundMap m = this.map;
      int last = n - 1;
      for (int i = 0; i < n; i++) {
         int c = this.chain[n - 1 - i], q = c % SoundMap.LAYER;
         this.px[i] = m.x0 + q % SoundMap.SIDE + 0.5F;
         this.py[i] = m.y0 + q / SoundMap.SIDE + 0.5F;
         this.pz[i] = m.z0 + c / SoundMap.LAYER + 0.5F;
         if (i == 0) {
            this.a0[0] = this.a1[0] = this.a2[0] = 0;
         } else {
            this.step(this.chain[n - i], c, i);
         }
      }
      this.px[0] = this.x;
      this.py[0] = this.y;
      this.pz[0] = this.z;
      if (!open) {
         this.px[last] = sx;
         this.py[last] = sy;
         this.pz[last] = sz;
      }
      float length = 0, bend = 0, ux = 0, uy = 0, uz = 0;
      boolean first = true;
      for (int i = 0; i < last; ) {
         int j = i + 1;
         for (int k = i + 2, misses = 0; k <= last && misses < 3; k++) { // the furthest point seen from here without crossing more than the way itself does
            this.test[0] = this.test[1] = this.test[2] = 0;
            m.line(this.px[i], this.py[i], this.pz[i], this.px[k], this.py[k], this.pz[k], this.test);
            if (this.test[1] <= this.a1[k] - this.a1[i] + 0.1F) {
               j = k;
               misses = 0;
            } else {
               misses++;
            }
         }
         float vx = this.px[j] - this.px[i], vy = this.py[j] - this.py[i], vz = (this.pz[j] - this.pz[i]) * SoundMap.STOREY, l = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
         if (l > 1e-3F) {
            vx /= l;
            vy /= l;
            vz /= l;
            if (first) {
               this.firstX = vx;
               this.firstY = vy;
               this.firstZ = vz;
               first = false;
            } else {
               bend += (float) Math.acos(Math.max(-1, Math.min(1, vx * ux + vy * uy + vz * uz)));
            }
            ux = vx;
            uy = vy;
            uz = vz;
            length += l;
         }
         i = j;
      }
      if (first) {
         return false;
      }
      bend = Math.min(bend, 3.2F);
      this.roundLoss[0] = this.a0[last] + BEND[0] * bend;
      this.roundLoss[1] = this.a1[last] + BEND[1] * bend;
      this.roundLoss[2] = this.a2[last] + BEND[2] * bend;
      this.roundLength = length;
      return true;
   }

   /** The losses of the flood's step from square a to square b added up at point i. */
   private void step(int a, int b, int i) {
      SoundMap m = this.map;
      int side = SoundMap.SIDE, layer = SoundMap.LAYER, d = b - a, k1, k2 = 0;
      if (d == 1) k1 = m.west[b];
      else if (d == -1) k1 = m.west[a];
      else if (d == side) k1 = m.north[b];
      else if (d == -side) k1 = m.north[a];
      else if (d == layer) k1 = m.floor[b];
      else if (d == -layer) k1 = m.floor[a];
      else {
         boolean right = d == 1 + side || d == 1 - side, down = d == side + 1 || d == side - 1;
         int sx = right ? a + 1 : a - 1, sy = down ? a + side : a - side; // the two squares beside the diagonal
         int x1 = m.west[right ? a + 1 : a], y1 = m.north[down ? b : sx], y2 = m.north[down ? a + side : a], x2 = m.west[right ? b : sy];
         boolean one = SoundMap.MID[x1] + SoundMap.MID[y1] <= SoundMap.MID[y2] + SoundMap.MID[x2];
         k1 = one ? x1 : y2;
         k2 = one ? y1 : x2;
      }
      this.a0[i] = this.a0[i - 1] + SoundMap.LOW[k1] + SoundMap.LOW[k2];
      this.a1[i] = this.a1[i - 1] + SoundMap.MID[k1] + SoundMap.MID[k2];
      this.a2[i] = this.a2[i - 1] + SoundMap.HIGH[k1] + SoundMap.HIGH[k2];
   }
}
