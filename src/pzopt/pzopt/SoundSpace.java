package pzopt;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * The rooms of {@link SoundMap} as a sound hears them: the squares one can reach without crossing a wall, a door or a window frame. Size and
 * surfaces give the reverberation time (Eyring's formula: volume over what the walls swallow; an open door or window swallows everything that meets it).
 * Squares under the open sky are one space of their own, whose echo comes from the walls round the listener.
 */
final class SoundSpace {
   private static final int MOST = 1500;

   int id, squares;
   boolean outdoors;
   float volume, surface, swallowed; // cubic metres, square metres, square metres of open window
   float decay; // seconds
   float delay; // milliseconds to the first wall and back
   float level; // dB of the reverberation against a common living room's
   float bright; // how much shorter the high notes ring, 0.1-1

   /** The spaces of one state of the map. */
   static final class Finder {
      private final SoundMap map;
      private final SoundPaths paths;
      private final short[] label = new short[SoundMap.SIZE];
      private final ArrayList<SoundSpace> spaces = new ArrayList<>();
      private final int[] queue = new int[MOST + 8];
      private int version = -1;
      private final SoundSpace outside = new SoundSpace();

      Finder(SoundMap map, SoundPaths paths) {
         this.map = map;
         this.paths = paths;
         this.outside.outdoors = true;
         this.outside(null, 0, 0, 0);
      }

      SoundSpace outside() {
         return this.outside;
      }

      /** The space of a square; null for one the map does not hold. */
      SoundSpace at(int x, int y, int z) {
         if (!this.map.has(x, y, z)) {
            return null;
         }
         if (this.version != this.map.version) {
            this.version = this.map.version;
            Arrays.fill(this.label, (short) 0);
            this.spaces.clear();
         }
         if (this.paths.skyAt(x, y, z)) {
            return this.outside;
         }
         int l = this.label[this.map.index(x, y, z)];
         return l > 0 ? this.spaces.get(l - 1) : this.fill(this.map.index(x, y, z));
      }

      private SoundSpace fill(int start) {
         SoundMap m = this.map;
         SoundSpace s = new SoundSpace();
         this.spaces.add(s);
         s.id = this.spaces.size();
         short id = (short) s.id;
         int head = 0, tail = 0, side = SoundMap.SIDE, layer = SoundMap.LAYER;
         this.queue[tail++] = start;
         this.label[start] = id;
         float wall = SoundMap.STOREY;
         while (head < tail) {
            int n = this.queue[head++], q = n % layer, x = q % side, y = q / side;
            s.squares++;
            s.volume += SoundMap.STOREY;
            s.surface += 1;
            s.swallowed += SoundMap.SWALLOWS[m.floor[n] == 0 ? 0 : m.floor[n]];
            // the ceiling, or the storeys open above (a hall, a stairwell)
            int above = n + layer;
            while (above < SoundMap.SIZE && m.floor[above] == 0) {
               s.volume += SoundMap.STOREY;
               above += layer;
            }
            s.surface += 1;
            s.swallowed += above < SoundMap.SIZE ? SoundMap.SWALLOWS[m.floor[above]] : 1;
            for (int d = 0; d < 4; d++) {
               int to = d == 0 ? n + 1 : d == 1 ? n - 1 : d == 2 ? n + side : n - side;
               boolean in = d == 0 ? x + 1 < side : d == 1 ? x > 0 : d == 2 ? y + 1 < side : y > 0;
               int kind = !in ? 0 : d == 0 ? m.west[to] : d == 1 ? m.west[n] : d == 2 ? m.north[to] : m.north[n];
               if (kind != 0) {
                  s.surface += wall;
                  // a door's or window's hole is a third to a half of its square's wall
                  s.swallowed += wall * (kind == SoundMap.DOORWAY ? 0.5F : kind == SoundMap.WINDOW_OPEN ? 0.3F : SoundMap.SWALLOWS[kind]);
               } else if (!in || this.paths.skyAt(m.x0 + to % layer % side, m.y0 + to % layer / side, m.z0 + to / layer)) {
                  s.surface += wall; // a porch: open to the outside
                  s.swallowed += wall;
               } else if (this.label[to] == 0) {
                  if (tail < MOST) {
                     this.label[to] = id;
                     this.queue[tail++] = to;
                  }
               }
            }
         }
         s.swallowed += 0.45F * s.squares; // what stands in it
         s.sound();
         return s;
      }

      /** Outdoors: how many of the directions round the listener end at a wall, and how far off. */
      void listen(float x, float y, float z) {
         this.outside(this.map, x, y, z);
      }

      private void outside(SoundMap m, float x, float y, float z) {
         int hits = 0, rays = 24;
         float sum = 0;
         for (int i = 0; m != null && i < rays; i++) {
            double a = 2 * Math.PI * i / rays;
            float d = m.wall(x, y, z, (float) Math.cos(a), (float) Math.sin(a), 45);
            if (d > 0) {
               hits++;
               sum += d;
            }
         }
         float walls = (float) hits / rays, far = hits == 0 ? 40 : Math.max(2, sum / hits);
         SoundSpace o = this.outside;
         o.decay = 0.5F + 1.3F * walls;
         o.delay = Math.min(250, 2 * far / 343 * 1000);
         o.level = -16 + 10 * walls - (far > 15 ? (far - 15) / 5 : 0); // an open field hardly answers, a street between houses does
         o.bright = 0.5F;
      }
   }

   private void sound() {
      float mean = Math.min(0.95F, this.swallowed / this.surface);
      this.decay = Math.max(0.15F, Math.min(6, 0.161F * this.volume / (-this.surface * (float) Math.log(1 - mean))));
      this.delay = Math.max(1, Math.min(60, 4 * this.volume / this.surface / 343 * 1000)); // the mean way between two walls
      // the reverberation's level goes with 1 / (what is swallowed); 14 square metres is a living room
      this.level = Math.max(-14, Math.min(4, -10 * (float) Math.log10(this.swallowed / 14)));
      this.bright = Math.max(0.3F, Math.min(0.85F, 0.95F - mean * 1.6F));
   }
}
