package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import zombie.core.Core;
import zombie.core.textures.ColorInfo;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.sprite.IsoSprite;

/**
 * Sloped roofs drip (roofDrips): while it rains and for a while after, water falls from the lower edge of every sloped roof whose edge faces the picture
 * (roofs that fall to the south or the east), down to the ground or the roof below, with a small splash. TABLE has the lower edge of each of the
 * game's sloped roof tiles, from their depth maps (harness/glassroof/eaves.py): an edge with no roof going on below it is an eave. No simulation: a drop's
 * place is worked out from the time alone in the vertex shader. A roof with a rain pipe beside its edge has a gutter and drips little. Game thread, but draw().
 */
final class RoofDrips {
   private RoofDrips() {
   }

   private static final float LEVEL = Liquid.LEVEL, GUTTER = 0.3F; // how much of the water a gutter lets over
   private static final int MAX = 1024, INST = 12, POINTS = 10, PARTS = 4; // POINTS a square's length of edge; the drop, its ring, two droplets

   /** One lower edge of a tile. */
   private record Edge(boolean south, float reach, float height, float from, float to, float slope) {
   }

   /** One eave in the world. */
   private static final class Eave {
      IsoGridSquare on, roof;       // the tile's square; the square to ask whether the roof is shown
      boolean south, gutter;
      float x, y, z, len, fall;     // from where, metres down to what is below
      int level;                    // of the light it falls through
   }

   private static final class Seen {
      int wx, wy;
      double at = -1.0;
      final ArrayList<Eave> eaves = new ArrayList<>();
   }

   private static final Edge[] NONE = {}, ROOF = {}; // ROOF: a roof tile without such an edge
   private static final HashMap<String, Edge[]> TABLE = new HashMap<>();
   private static final IdentityHashMap<IsoSprite, Edge[]> KNOWN = new IdentityHashMap<>();
   private static final IdentityHashMap<IsoChunk, Seen> CHUNKS = new IdentityHashMap<>();
   private static IsoCell cell;
   private static double time;
   private static float flow = -1F;
   private static long ns, frames, drawn, scans, scanNs, found, gutters;

   static final class Frame {
      final float[] at = new float[MAX * INST];
      int n, ax, ay, az;
      float flow, windX, windY;
   }

   private static final Frame[] FRAMES = new Frame[8];
   private static Frame last;
   private static int frameIndex;

   private static Edge[] of(IsoSprite s) {
      if (s == null) {
         return NONE;
      }
      Edge[] e = KNOWN.get(s);
      if (e == null) {
         KNOWN.put(s, e = find(s.getName()));
      }
      return e;
   }

   private static Edge[] find(String n) {
      if (n == null || !n.startsWith("roofs_") || n.startsWith("roofs_accents") || n.startsWith("roofs_burnt")) {
         return NONE;
      }
      int k = n.lastIndexOf('_');
      String family = n.startsWith("roofs_30") ? "b" : n.startsWith("roofs_shallow") ? "c" : "a";
      return TABLE.getOrDefault(family + n.substring(k + 1), ROOF);
   }

   /** Water still runs off the roofs: the liquid's frame is wanted. */
   static boolean frame(IsoCell c, float rain, float dt) {
      if (!Config.ROOF_DRIPS || c == null) {
         flow = -1F;
         return false;
      }
      if (c != cell) {
         cell = c;
         CHUNKS.clear();
         last = null;
         flow = -1F;
      }
      time += dt;
      float want = rain > 0.01F ? 0.25F + 0.75F * Math.min(1F, rain * 1.2F) : 0F;
      flow = flow < 0F ? want : want > flow ? want - (want - flow) * (float)Math.exp(-dt / 12F) : want - (want - flow) * (float)Math.exp(-dt / 40F); // (it runs off for a minute or two)
      if (want == 0F && flow < 0.02F) {
         flow = 0F;
      }
      return flow > 0F;
   }

   /** The square's roof is sloped: Liquid.runoff leaves its edges to this. */
   static boolean sloped(IsoGridSquare s) {
      if (s != null) {
         java.util.List<IsoObject> o = s.getObjects();
         for (int i = 0; i < o.size(); i++) {
            Edge[] e = of(o.get(i).getSprite());
            if (e != NONE && !(e == ROOF && o.get(i).isFloor())) {
               return true;
            }
         }
      }
      return false;
   }

   private static boolean has(IsoGridSquare s, String prefix, int from, int to) {
      if (s != null) {
         java.util.List<IsoObject> o = s.getObjects();
         for (int i = 0; i < o.size(); i++) {
            IsoSprite p = o.get(i).getSprite();
            String n = p == null ? null : p.getName();
            if (n != null && n.startsWith(prefix)) {
               if (from < 0) {
                  return true;
               }
               try {
                  int k = Integer.parseInt(n.substring(prefix.length()));
                  if (k >= from && k <= to) {
                     return true;
                  }
               } catch (NumberFormatException e) {
                  continue;
               }
            }
         }
      }
      return false;
   }

   /** The game's roofs do not say whether they have a gutter: its trim is under many without one. A rain pipe on the wall below, along the same edge, does. */
   private static boolean gutter(Eave e, int x, int y, int l) {
      for (int d = 0; d <= 12; d++) {
         for (int s = d == 0 ? 1 : -1; s <= 1; s += 2) {
            for (int z = l; z >= l - 1; z--) {
               for (int out = 0; out <= 1; out++) { // (a pipe can stand on the corner's square)
                  IsoGridSquare q = e.south ? cell.getGridSquare(x + d * s, y - out, z) : cell.getGridSquare(x - out, y + d * s, z);
                  if (has(q, "industry_02_", 260, 263)) {
                     return true;
                  }
               }
            }
         }
      }
      return false;
   }

   private static void scan(IsoChunk c, Seen s) {
      long t0 = System.nanoTime();
      s.wx = c.wx;
      s.wy = c.wy;
      s.at = time;
      s.eaves.clear();
      for (int z = c.minLevel; z <= c.maxLevel; z++) {
         IsoGridSquare[] q = c.getSquaresForLevel(z);
         for (int i = 0; q != null && i < q.length; i++) {
            if (q[i] == null) {
               continue;
            }
            java.util.List<IsoObject> o = q[i].getObjects();
            for (int k = 0; k < o.size(); k++) {
               for (Edge e : of(o.get(k).getSprite())) {
                  eave(s, q[i], e);
               }
            }
         }
      }
      scans++;
      found += s.eaves.size();
      scanNs += System.nanoTime() - t0;
   }

   private static void eave(Seen s, IsoGridSquare q, Edge e) {
      int dx = e.south ? 0 : 1, dy = e.south ? 1 : 0;
      boolean piece = e.reach < 0.8F; // the strip that hangs over the wall, on the square before it
      if (!piece && (sloped(cell.getGridSquare(q.x + dx, q.y + dy, q.z)) || sloped(cell.getGridSquare(q.x + dx, q.y + dy, q.z - 1)))) {
         return; // the roof goes on
      }
      Eave v = new Eave();
      v.on = q;
      v.roof = piece ? cell.getGridSquare(q.x - dx, q.y - dy, q.z + 1) : q;
      v.south = e.south;
      float out = e.reach + 0.10F;
      v.len = Math.min(1F, e.to) - e.from;
      if (v.len > 0.7F) { // (whole edges join their neighbours')
         v.len = 1F;
         v.x = e.south ? q.x : q.x + out;
         v.y = e.south ? q.y + out : q.y;
      } else {
         v.x = e.south ? q.x + e.from : q.x + out;
         v.y = e.south ? q.y + out : q.y + e.from;
      }
      v.z = (q.z + e.height) * LEVEL;
      float mx = e.south ? v.x + v.len * 0.5F : v.x, my = e.south ? v.y : v.y + v.len * 0.5F, low = Float.NaN;
      int gx = (int)Math.floor(mx), gy = (int)Math.floor(my), top = (int)Math.floor(q.z + e.height + 0.02F);
      for (int l = top; l >= top - 6 && low != low; l--) {
         IsoGridSquare g = cell.getGridSquare(gx, gy, l);
         if (g == null) {
            continue;
         }
         java.util.List<IsoObject> o = g.getObjects();
         for (int i = 0; i < o.size(); i++) {
            for (Edge r : of(o.get(i).getSprite())) { // a roof below
               float z = l + r.height + r.slope * ((r.south ? my - gy : mx - gx) - r.reach);
               if (z < q.z + e.height - 0.15F && !(low > z)) {
                  low = z;
               }
            }
         }
         if (low != low && g.TreatAsSolidFloor() && l < q.z + e.height - 0.15F) {
            low = l;
         }
      }
      if (low != low) {
         return; // nothing under it that is loaded
      }
      v.fall = v.z - low * LEVEL;
      v.level = (int)Math.floor(low + 0.01F); // (over it there may be no square)
      v.gutter = gutter(v, gx, gy, top);
      if (v.gutter) {
         gutters++;
      }
      s.eaves.add(v);
   }

   /** FBORenderCell, after the windows: what drips in the picture. */
   static Frame collect(int playerIndex, ArrayList<IsoChunk> chunks, int anchorX, int anchorY, int winZ, float windX, float windY) {
      if (!Config.ROOF_DRIPS || cell == null || flow <= 0F) {
         return null;
      }
      if (last != null && (frames & 3L) != 0L && last.ax == anchorX && last.ay == anchorY && last.az == winZ) { // (the eaves stay where they are: the list is made every fourth frame)
         frames++;
         drawn += last.n;
         return last.n == 0 ? null : last;
      }
      long t0 = System.nanoTime();
      Frame f = FRAMES[frameIndex & 7];
      if (f == null) {
         f = FRAMES[frameIndex & 7] = new Frame();
      }
      frameIndex++;
      last = f;
      f.ax = anchorX;
      f.ay = anchorY;
      f.az = winZ;
      f.n = 0;
      f.flow = flow;
      f.windX = windX;
      f.windY = windY;
      int scan = 2, camZ = (int)Math.floor(IsoCamera.frameState.camCharacterZ);
      float a32 = 32F * Core.tileScale, a16 = 16F * Core.tileScale, ox = IsoCamera.frameState.offX, oy = IsoCamera.frameState.offY, zoom = Core.getInstance().getZoom(playerIndex);
      float ww = IsoCamera.getScreenWidth(playerIndex) * zoom, wh = IsoCamera.getScreenHeight(playerIndex) * zoom;
      for (int i = 0; i < chunks.size(); i++) {
         IsoChunk c = chunks.get(i);
         Seen s = CHUNKS.get(c);
         if (s == null) {
            CHUNKS.put(c, s = new Seen());
         }
         boolean other = s.at < 0.0 || s.wx != c.wx || s.wy != c.wy;
         if ((other || time - s.at > 4.0) && scan > 0) {
            scan--;
            scan(c, s);
         } else if (other) {
            continue;
         }
         for (int k = 0; k < s.eaves.size() && f.n < MAX; k++) {
            Eave e = s.eaves.get(k);
            float sx = (e.x - e.y) * a32 - ox, sy = (e.x + e.y - 6F * e.z / LEVEL) * a16 - oy;
            if (e.level < winZ - 1 || e.level > winZ + 2 || sx < -2F * a32 || sx > ww + 2F * a32 || sy < -26F * a16 || sy > wh + 2F * a16) {
               continue;
            }
            boolean hidden = e.on.z > camZ && FBORenderCutaways.getInstance().pzoptSquareHidden(playerIndex, e.on) || e.roof != null && e.roof != e.on && e.roof.z > camZ && FBORenderCutaways.getInstance().pzoptSquareHidden(playerIndex, e.roof);
            if (hidden) {
               continue; // the roof is taken off: nothing falls from it
            }
            int at = f.n++ * INST;
            f.at[at] = e.x - anchorX;
            f.at[at + 1] = e.y - anchorY;
            f.at[at + 2] = e.z;
            f.at[at + 3] = e.south ? 1F : 0F;
            f.at[at + 4] = e.len;
            f.at[at + 5] = e.fall;
            f.at[at + 6] = e.gutter ? GUTTER : 1F;
            f.at[at + 7] = (e.on.x * 73 ^ e.on.y * 151 ^ e.on.z * 31) & 4095;
            f.at[at + 8] = e.level;
         }
      }
      if (CHUNKS.size() > 1500) {
         CHUNKS.clear();
      }
      ns += System.nanoTime() - t0;
      frames++;
      drawn += f.n;
      if (Config.INSTRUMENT && frames % 2000 == 1) {
         Log.info(stats());
      }
      return f.n == 0 ? null : f;
   }

   static String stats() {
      return String.format(java.util.Locale.ROOT, "roof drips: flow %.2f, %.1f eaves a frame, game thread %.2f us a frame, %d scans of %.1f us, %d eaves found, %d with a gutter", flow, frames == 0 ? 0.0 : (double)drawn / frames,
         frames == 0 ? 0.0 : ns / 1e3 / frames, scans, scans == 0 ? 0.0 : scanNs / 1e3 / scans, found, gutters);
   }

   // ------------------------------------------------------------------------------------------------- the render thread

   private static final java.nio.FloatBuffer B = org.lwjgl.BufferUtils.createFloatBuffer(MAX * INST);
   private static int buffer;

   static void draw(LiquidGpu.Params q, Frame f) {
      if (buffer == 0) {
         buffer = LiquidGpu.buffer(16L);
      }
      LiquidGpu.state();
      LiquidGpu.bind(4, LiquidGpu.lights());
      B.clear();
      B.put(f.at, 0, f.n * INST).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, B, GL15.GL_STREAM_DRAW);
      LiquidGpu.bind(10, buffer);
      LiquidGpu.use(LiquidGpu.draw("roofDrips", DRIPS_V, DRIPS_F));
      LiquidGpu.view(q);
      LiquidGpu.u4("uRainS", 0.0085F, 0.6F, 0F, 0F);
      LiquidGpu.u4("uDrip", f.flow, f.windX, f.windY, 0F);
      LiquidGpu.ask(q);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, f.n * POINTS * PARTS);
      LiquidGpu.done();
   }

   /** A place on an edge drips over and over: the drop gathers, falls, splashes. How much water there is says how many places drip. */
   static final String DRIPS_V = "#version 430\n#define POINTS " + POINTS + "\n#define PARTS " + PARTS + "\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + """
      layout(std430, binding = 10) readonly buffer B10 { vec4 EV[]; };  // three an eave: from where, 1: along x | length, fall, share, seed | level
      uniform vec4 uRainS, uDrip;  // drop size | how much water, wind
      out vec2 vQ; flat out vec4 vA; flat out vec3 vL;
      uint hu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; return x ^ (x >> 16); }
      float rn(inout uint s) { s = hu(s + 0x9e3779b9u); return float(s >> 8) / 16777216.0; }
      void main() {
         int e = gl_InstanceID / (POINTS * PARTS), k = gl_InstanceID / PARTS % POINTS, part = gl_InstanceID % PARTS; vec4 a = EV[e * 3], b = EV[e * 3 + 1], l = EV[e * 3 + 2];
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec3(0.0); vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         uint s = hu(uint(b.w) * 64u + uint(k)); float full = smoothstep(0.0, 0.12, uDrip.x * b.z - rn(s) * 0.88); if (full <= 0.0) return;
         float gather = 0.12 + 1.1 * rn(s) * rn(s) / (0.3 + uDrip.x), fall = sqrt(2.0 * b.y / 9.81), T = gather + fall + 0.30, at = (float(k) + 0.15 + 0.7 * rn(s)) / float(POINTS), u = uOrg.z / T + rn(s), t = fract(u) * T - gather;
         s += uint(floor(u)) * 7919u; vec3 p = a.xyz + (a.w > 0.5 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0)) * (at + 0.03 * (rn(s) - 0.5)) * b.x; float px = 1.4142136 / abs(uMapA.x), size = uRainS.x * (0.6 + 0.7 * rn(s)) * (0.5 + 0.5 * full), ft = min(max(t, 0.0), fall);
         if (part == 0 ? t > fall : t < fall) return; vec4 li = lightAt(p.xy, int(l.x)); if (li.a < 0.1) return; vL = li.rgb;
         p += vec3(uDrip.yz * 0.10 * ft * ft, -4.905 * ft * ft); vec3 o = p; float r = size * px, fade = 1.0, bias = 0.06;
         if (part == 0) { o.z += min(9.81 * ft * 0.022, -p.z + a.z); if (t < 0.0) r *= 1.0 + t / gather; }  // (as long as it falls while the picture is taken)
         else if (part == 1) {  // the ring where it lands
            t -= fall; r = 0.015 + 0.30 * t; p.z += 0.006; vec3 g = p + vec3(c * (r + 0.02), 0.0); vQ = c * (r + 0.02) / r; vA = vec4(r, max(0.12, 1.2 / (r * px)), (1.0 - t / 0.30) * 0.7, 1.0); gl_Position = clip(toPx(g), toDepth(g, 0.05)); return;
         } else { t -= fall; float w = rn(s) * 3.14159 + float(part) * 3.14159; vec3 v = vec3(vec2(cos(w), sin(w)) * (0.25 + 0.5 * rn(s)), 0.8 + 0.7 * rn(s)); float h = v.z * t - 4.905 * t * t; if (h < 0.0) return; p += vec3(v.xy * t, h); o = p; r *= 0.55; fade = 1.0 - t / 0.30; }
         if (r < 0.62) { fade *= r / 0.62; r = 0.62; }
         vec2 A = toPx(p), E = toPx(o), d = A - E; float len = length(d); vec2 dir = len > 1e-3 ? d / len : vec2(0.0, 1.0), nor = vec2(-dir.y, dir.x), hs = vec2(len * 0.5 + r + 1.0, r + 1.0);
         vQ = c * hs; vA = vec4(len * 0.5, r, fade, 0.0); gl_Position = clip((A + E) * 0.5 + dir * vQ.x + nor * vQ.y, toDepth(p, bias));
      }
      """;

   static final String DRIPS_F = "#version 430\n" + LiquidDrawGlsl.BEFORE + """
      uniform vec4 uRainS; uniform vec4 uSky; in vec2 vQ; flat in vec4 vA; flat in vec3 vL;
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      void main() {
         float cov = vA.w > 0.5 ? (1.0 - smoothstep(0.0, vA.y, abs(length(vQ) - 1.0))) * 0.5 : clamp(vA.y - length(vec2(vQ.x - clamp(vQ.x, -vA.x, vA.x), vQ.y)) + 0.5, 0.0, 1.0);
         cov *= vA.z * uRainS.y; if (cov < 0.002 || covered()) discard; oC = vec4((vL * 0.95 + uSky.rgb * 0.5) * cov, 0.0); oT = vec4(vec3(1.0 - cov * 0.8), 1.0);
      }
      """;

   /** family (a: steep, b: roofs_30, c: shallow) + number, side the tile falls to, where its edge lies in the square, its height (levels), from, to along it, slope. */
   private static final String ROWS = """
         a0 S 1.18 -0.03 0.13 0.87 -0.33;a1 S 1.3 0.26 0.27 1 -0.34;a2 S 1.3 0.59 0.27 1 -0.34;a3 E 1.29 0.59 0.25 1 -0.34;a4 E 1.28 0.26 0.25 1 -0.34;
         a5 E 1.17 -0.04 0.12 0.86 -0.34;a6 S 0.51 0.95 0 1 -0.14;a7 E 0.5 0.95 0 1 -0.14;a8 E 1.17 -0.04 0.12 0.86 -0.33;a8 S 1.18 -0.03 0.13 0.87 -0.32;
         a9 E 1.28 0.26 0.24 1 -0.26;a9 S 1.29 0.26 0.25 1 -0.26;a10 E 1.28 0.59 0.24 1 -0.26;a10 S 1.3 0.6 0.26 1 -0.26;a14 E 1.28 0.26 0.25 1 -0.34;a15 S 1.3 0.26 0.27 1 -0.34;
         a16 S 1.18 -0.03 0.13 0.87 -0.33;a17 E 1.17 -0.04 0.12 0.86 -0.34;a21 E 0.5 0.95 0 0.51 -0.08;a21 S 0.51 0.95 0 0.5 -0.08;a24 S 1.18 -0.03 0.13 0.87 -0.33;
         a25 S 1.3 0.26 0.27 1 -0.34;a26 S 1.3 0.59 0.27 1 -0.34;a27 E 1.29 0.59 0.25 1 -0.34;a28 E 1.28 0.26 0.25 1 -0.34;a29 E 1.17 -0.04 0.12 0.86 -0.34;
         a30 E 1 0.95 0.02 0.51 -0.06;a30 S 0.51 0.95 0.5 1 -0.06;a31 E 0.5 0.95 0.52 1 -0.07;a31 S 1.01 0.95 0.02 0.5 -0.06;a32 S 1.18 -0.03 0.13 0.87 -0.33;
         a33 S 1.3 0.26 0.27 1 -0.34;a34 S 1.3 0.59 0.27 1 -0.34;a35 E 1.29 0.59 0.25 1 -0.34;a36 E 1.28 0.26 0.25 1 -0.34;a37 E 1.17 -0.04 0.12 0.86 -0.34;
         a38 S 0.51 0.95 0 1 -0.14;a39 E 0.5 0.95 0 1 -0.14;a40 E 1.17 -0.04 0.12 0.86 -0.33;a40 S 1.18 -0.03 0.13 0.87 -0.32;a41 E 1.28 0.26 0.24 1 -0.26;
         a41 S 1.29 0.26 0.25 1 -0.26;a42 E 1.28 0.59 0.24 1 -0.26;a42 S 1.3 0.6 0.26 1 -0.26;a46 E 1.28 0.26 0.25 1 -0.34;a47 S 1.3 0.26 0.27 1 -0.34;
         a48 S 1.18 -0.03 0.13 0.87 -0.33;a49 E 1.17 -0.04 0.12 0.86 -0.34;a53 E 0.5 0.95 0 0.51 -0.08;a53 S 0.51 0.95 0 0.5 -0.08;a56 S 1.18 -0.03 0.13 0.87 -0.33;
         a57 S 1.3 0.26 0.27 1 -0.34;a58 S 1.3 0.59 0.27 1 -0.34;a59 E 1.29 0.59 0.25 1 -0.34;a60 E 1.28 0.26 0.25 1 -0.34;a61 E 1.17 -0.04 0.12 0.86 -0.34;
         a62 E 1 0.95 0.02 0.51 -0.06;a62 S 0.51 0.95 0.5 1 -0.06;a63 E 0.5 0.95 0.52 1 -0.07;a63 S 1.01 0.95 0.02 0.5 -0.06;a64 E 1.17 -0.04 0.12 0.86 -0.33;
         a64 S 1.18 -0.03 0.13 0.87 -0.32;a65 E 1.28 0.26 0.24 1 -0.26;a65 S 1.29 0.26 0.25 1 -0.26;a66 E 1.28 0.59 0.24 1 -0.26;a66 S 1.3 0.6 0.26 1 -0.26;
         a70 E 1.29 0.59 0.25 1 -0.34;a71 S 1.3 0.59 0.27 1 -0.34;a72 E 1.17 -0.04 0.12 0.86 -0.33;a72 S 1.18 -0.03 0.13 0.87 -0.32;a73 E 1.28 0.26 0.24 1 -0.26;
         a73 S 1.29 0.26 0.25 1 -0.26;a74 E 1.28 0.59 0.24 1 -0.26;a74 S 1.3 0.6 0.26 1 -0.26;a75 S 1.3 0.26 0.27 1 -0.34;a76 E 1.28 0.26 0.25 1 -0.34;
         a77 E 1.17 -0.04 0.12 0.86 -0.34;a78 E 1.29 0.59 0.25 1 -0.34;a79 S 1.3 0.59 0.27 1 -0.34;a80 E 1.09 0.16 0.04 1 -0.07;a81 E 1.08 0.24 0.04 1 -0.09;
         a86 S 1.08 0.25 0.04 1 -0.07;a87 S 1.05 0.16 0.01 1 -0.07;a94 S 1.18 -0.03 0.13 0.87 -0.33;a95 E 1.17 -0.04 0.12 0.86 -0.34;a96 E 1.09 0.16 0.04 1 -0.07;
         a97 E 1.08 0.24 0.04 1 -0.09;a99 E 1.09 0.16 0.04 1 -0.07;a100 S 1.05 0.16 0.01 1 -0.07;a102 S 1.08 0.25 0.04 1 -0.07;a103 S 1.05 0.16 0.01 1 -0.07;
         a104 S 1.18 -0.03 0.13 0.87 -0.33;a105 S 1.3 0.26 0.27 1 -0.34;a106 S 1.18 -0.03 0.13 0.87 -0.33;a107 S 1.3 0.26 0.27 1 -0.34;a108 E 1.28 0.26 0.25 1 -0.34;
         a109 E 1.17 -0.04 0.12 0.86 -0.34;a110 E 1.28 0.26 0.25 1 -0.34;a111 E 1.17 -0.04 0.12 0.86 -0.34;a112 S 1.18 -0.03 0.13 0.87 -0.33;a113 S 1.3 0.26 0.27 1 -0.34;
         a114 S 1.18 -0.03 0.13 0.87 -0.33;a115 S 1.3 0.26 0.27 1 -0.34;a116 E 1.28 0.26 0.25 1 -0.34;a117 E 1.17 -0.04 0.12 0.86 -0.34;a118 E 1.28 0.26 0.25 1 -0.34;
         a119 E 1.17 -0.04 0.12 0.86 -0.34;a120 E 1.09 0.24 0.03 1 -0.08;a124 E 1.08 0.24 0.04 1 -0.07;a126 S 1.06 0.16 0.05 1 -0.07;a127 S 1.08 0.25 0.05 1 -0.07;
         a128 E 1.09 0.16 0.04 1 -0.07;a129 E 1.08 0.24 0.04 1 -0.09;a131 E 1.09 0.16 0.04 1 -0.07;a132 S 1.05 0.16 0.01 1 -0.07;a134 S 1.08 0.25 0.04 1 -0.07;
         a135 S 1.05 0.16 0.01 1 -0.07;a136 S 1.18 -0.03 0.13 0.87 -0.33;a137 S 1.3 0.26 0.27 1 -0.34;a138 S 1.18 -0.03 0.13 0.87 -0.33;a139 S 1.3 0.26 0.27 1 -0.34;
         a140 E 1.28 0.26 0.25 1 -0.34;a141 E 1.17 -0.04 0.12 0.86 -0.34;a142 E 1.28 0.26 0.25 1 -0.34;a143 E 1.17 -0.04 0.12 0.86 -0.34;a144 E 1.09 0.24 0.03 1 -0.08;
         a148 E 1.08 0.24 0.04 1 -0.07;a150 S 1.06 0.16 0.05 1 -0.07;a151 S 1.08 0.25 0.05 1 -0.07;a160 E 1.09 0.24 0.03 1 -0.08;a164 E 1.08 0.24 0.04 1 -0.07;
         a166 S 1.06 0.16 0.05 1 -0.07;a167 S 1.08 0.25 0.05 1 -0.07;b0 S 1.01 0.01 0.02 1 -0.18;b1 S 1.02 0.18 0.02 1 -0.17;b2 S 1.02 0.35 0.02 1 -0.18;
         b3 S 1.01 0.51 0.02 0.99 -0.18;b4 S 1.01 0.68 0.02 1 -0.17;b5 S 1.01 0.85 0.02 1 -0.18;b8 E 1 0.84 0.01 0.99 -0.18;b9 E 1.01 0.68 0.01 1 -0.18;b10 E 1.01 0.51 0.01 1 -0.18;
         b11 E 1.01 0.35 0.01 0.99 -0.18;b12 E 1.01 0.18 0.02 1 -0.17;b13 E 1.02 0.01 0.01 1 -0.17;b64 E 1.02 0.01 0.01 1 -0.14;b64 S 1.02 0.01 0.01 1 -0.13;
         b65 E 1.01 0.18 0.02 1 -0.13;b65 S 1.03 0.18 0.02 1 -0.13;b66 E 1.01 0.35 0.01 1 -0.14;b66 S 1.03 0.35 0.02 1 -0.13;b67 E 1.01 0.51 0.01 1 -0.14;
         b67 S 1.02 0.52 0.02 1 -0.13;b68 E 1.01 0.68 0.01 1 -0.14;b68 S 1.02 0.68 0.02 1 -0.13;b69 E 1 0.85 0.01 1 -0.14;b69 S 1.02 0.85 0.02 1 -0.13;c0 E 1.05 0.16 0.04 1 -0.13;
         c1 E 1.06 0.26 0.04 1 -0.13;c6 S 1.07 0.26 0.06 1 -0.13;c7 S 1.07 0.16 0.06 1 -0.13;c8 E 1.05 0.16 0.07 1 -0.1;c9 E 1.06 0.26 0.07 1 -0.11;c12 E 1.06 0.26 0.04 1 -0.1;
         c12 S 1.07 0.26 0.06 1 -0.11;c13 E 1.05 0.17 0.04 1 -0.1;c13 S 1.07 0.17 0.06 1 -0.11;c14 S 1.07 0.16 0.1 1 -0.11;c15 S 1.07 0.26 0.09 1 -0.11;c16 S 1.01 0.21 0.03 1 -0.06;
         c17 S 1.01 0.31 0.03 1 -0.06;c20 E 1 0.18 0.01 1 -0.12;c21 E 1 0.3 0.01 1 -0.1;c22 S 1.04 0.3 0.03 1 -0.09;c23 S 1.04 0.19 0.02 1 -0.1;c24 E 1.05 0.16 0.04 1 -0.13;
         c25 E 1.06 0.26 0.04 1 -0.13;c30 S 1.07 0.26 0.06 1 -0.13;c31 S 1.07 0.16 0.06 1 -0.13;c32 E 1.05 0.16 0.07 1 -0.1;c33 E 1.06 0.26 0.07 1 -0.11;c36 E 1.06 0.26 0.04 1 -0.1;
         c36 S 1.07 0.26 0.06 1 -0.11;c37 E 1.05 0.17 0.04 1 -0.1;c37 S 1.07 0.17 0.06 1 -0.11;c38 S 1.07 0.16 0.1 1 -0.11;c39 S 1.07 0.26 0.09 1 -0.11;c40 S 1.01 0.21 0.03 1 -0.06;
         c41 S 1.01 0.31 0.03 1 -0.06;c44 E 1 0.18 0.01 1 -0.12;c45 E 1 0.3 0.01 1 -0.1;c46 S 1.04 0.3 0.03 1 -0.09;c47 S 1.04 0.19 0.02 1 -0.1;c48 E 1.05 0.16 0.04 1 -0.13;
         c49 E 1.06 0.26 0.04 1 -0.13;c54 S 1.07 0.26 0.06 1 -0.13;c55 S 1.07 0.16 0.06 1 -0.13;c56 E 1.05 0.16 0.07 1 -0.1;c57 E 1.06 0.26 0.07 1 -0.11;c60 E 1.06 0.26 0.04 1 -0.1;
         c60 S 1.07 0.26 0.06 1 -0.11;c61 E 1.05 0.17 0.04 1 -0.1;c61 S 1.07 0.17 0.06 1 -0.11;c62 S 1.07 0.16 0.1 1 -0.11;c63 S 1.07 0.26 0.09 1 -0.11;c64 S 1.01 0.21 0.03 1 -0.06;
         c65 S 1.01 0.31 0.03 1 -0.06;c68 E 1 0.18 0.01 1 -0.12;c69 E 1 0.3 0.01 1 -0.1;c70 S 1.04 0.3 0.03 1 -0.09;c71 S 1.04 0.19 0.02 1 -0.1;c72 E 1.05 0.16 0.04 1 -0.13;
         c73 E 1.06 0.26 0.04 1 -0.13;c78 S 1.07 0.26 0.06 1 -0.13;c79 S 1.07 0.16 0.06 1 -0.13;c80 E 1.05 0.16 0.07 1 -0.1;c81 E 1.06 0.26 0.07 1 -0.11;c84 E 1.06 0.26 0.04 1 -0.1;
         c84 S 1.07 0.26 0.06 1 -0.11;c85 E 1.05 0.17 0.04 1 -0.1;c85 S 1.07 0.17 0.06 1 -0.11;c86 S 1.07 0.16 0.1 1 -0.11;c87 S 1.07 0.26 0.09 1 -0.11;c88 S 1.01 0.21 0.03 1 -0.06;
         c89 S 1.01 0.31 0.03 1 -0.06;c92 E 1 0.18 0.01 1 -0.12;c93 E 1 0.3 0.01 1 -0.1;c94 S 1.04 0.3 0.03 1 -0.09;c95 S 1.04 0.19 0.02 1 -0.1;c96 E 1.05 0.16 0.04 1 -0.13;
         c97 E 1.06 0.26 0.04 1 -0.13;c102 S 1.07 0.26 0.06 1 -0.13;c103 S 1.07 0.16 0.06 1 -0.13;c104 E 1.06 0.26 0.07 1 -0.11;c105 E 1.05 0.16 0.07 1 -0.1;
         c108 E 1.06 0.26 0.04 1 -0.1;c108 S 1.07 0.26 0.06 1 -0.11;c109 E 1.05 0.17 0.04 1 -0.1;c109 S 1.07 0.17 0.06 1 -0.11;c110 S 1.07 0.16 0.1 1 -0.11;
         c111 S 1.07 0.26 0.09 1 -0.11;c112 S 1.01 0.21 0.03 1 -0.06;c113 S 1.01 0.31 0.03 1 -0.06;c116 E 1 0.18 0.01 1 -0.12;c117 E 1 0.3 0.01 1 -0.1;c118 S 1.04 0.3 0.03 1 -0.09;
         c119 S 1.04 0.19 0.02 1 -0.1;c120 E 1.05 0.16 0.04 1 -0.13;c121 E 1.06 0.26 0.04 1 -0.13;c126 S 1.07 0.26 0.06 1 -0.13;c127 S 1.07 0.16 0.06 1 -0.13;
         c128 E 1.06 0.26 0.07 1 -0.11;c129 E 1.05 0.16 0.07 1 -0.1;c132 E 1.06 0.26 0.04 1 -0.1;c132 S 1.07 0.26 0.06 1 -0.11;c133 E 1.05 0.17 0.04 1 -0.1;
         c133 S 1.07 0.17 0.06 1 -0.11;c134 S 1.07 0.16 0.1 1 -0.11;c135 S 1.07 0.26 0.09 1 -0.11;c136 S 1.01 0.21 0.03 1 -0.06;c137 S 1.01 0.31 0.03 1 -0.06;
         c140 E 1 0.18 0.01 1 -0.12;c141 E 1 0.3 0.01 1 -0.1;c142 S 1.04 0.3 0.03 1 -0.09;c143 S 1.04 0.19 0.02 1 -0.1;
      """;

   static {
      for (String row : ROWS.split(";")) {
         String[] t = row.trim().split(" ");
         if (t.length < 7) {
            continue;
         }
         Edge e = new Edge(t[1].equals("S"), Float.parseFloat(t[2]), Float.parseFloat(t[3]), Float.parseFloat(t[4]), Float.parseFloat(t[5]), Float.parseFloat(t[6]));
         TABLE.merge(t[0], new Edge[] {e}, (x, y) -> new Edge[] {x[0], y[0]});
      }
   }
}
