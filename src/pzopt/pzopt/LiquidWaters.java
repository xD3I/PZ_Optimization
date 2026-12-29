package pzopt;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.joml.Vector2f;
import zombie.core.PerformanceSettings;
import zombie.core.opengl.RenderThread;
import zombie.core.opengl.Shader;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWaterFlow;
import zombie.iso.IsoWaterGeometry;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.WaterShader;

/**
 * Rivers, lakes, ponds and pools as liquid (key liquidWaters, pzopt.Liquid): their squares are deep cells of the ground
 * water's field, so blood, feet, wind and rain act on them by the puddles' rules; the game's own water pass draws them, with
 * the field's waves and blood in its shader. Every river flows south (LiquidWatersGlsl.CURRENT_X, CURRENT_Y) and takes the blood along; pools, ponds and lakes stand
 * still and keep it. A field for one level at a time: the player's, if there is water on it, else the lowest one drawn.
 */
public final class LiquidWaters {
   private LiquidWaters() {
   }

   /** Its bits of a square's ground word (LiquidGlsl.groundAt): 1 water you see (a square under a pier has 2), 4 in a room. */
   static final int BITS = 0xFFF;

   private static final int WATER = LiquidWatersGlsl.WATER, SHORE = LiquidWatersGlsl.SHORE, RIVER = LiquidWatersGlsl.RIVER, ROOM = LiquidWatersGlsl.ROOM;
   private static final int WIN = 60; // Liquid.WIN
   private static boolean broken; // the game's shader is not what it was

   static boolean on() {
      return Config.LIQUID_WATERS && Overrides.enabled() && !broken && !LiquidGpu.failed && !HdrMac.MAC && !CoreGl.legacyGl() && !zombie.network.GameServer.server && zombie.characters.IsoPlayer.numPlayers < 2;
   }

   // -------------------------------------------------------------------------------------------- the squares (game thread)

   private static final int[] code = new int[LiquidGpu.CELLS]; // what each square of the map is: LiquidWatersGlsl.waterCode without RIVER
   private static boolean dirty;
   private static final zombie.iso.IsoDirections[] AROUND = {zombie.iso.IsoDirections.N, zombie.iso.IsoDirections.S, zombie.iso.IsoDirections.W, zombie.iso.IsoDirections.E, zombie.iso.IsoDirections.NW, zombie.iso.IsoDirections.NE,
      zombie.iso.IsoDirections.SW, zombie.iso.IsoDirections.SE};

   private static int index(int x, int y, int l) {
      return x & 63 | (y & 63) << 6 | (l & 7) << 12;
   }

   /** Liquid's map looks at a square (null: not loaded). */
   static int ground(IsoGridSquare s, int x, int y, int l) {
      int c = 0, w = 0;
      if (s != null && on()) {
         if (s.has(IsoFlagType.water)) {
            c = WATER | (s.has(IsoFlagType.exterior) ? 0 : ROOM);
            w = (covered(s) ? 2 : 1) | (c & ROOM) >> 5;
         } else if (s.has(IsoFlagType.exterior)) {
            for (zombie.iso.IsoDirections d : AROUND) {
               IsoGridSquare n = s.getAdjacentSquare(d);
               if (n != null && n.has(IsoFlagType.water)) {
                  IsoWaterGeometry g = s.getWater();
                  if (g != null && g.isbShore()) {
                     c = SHORE;
                     for (int i = 0; i < 4; i++) {
                        c |= g.depth[i] > 0.5F ? 1 << i : 0;
                     }
                  }
                  break;
               }
            }
         }
      }
      if (w == 0 && l == 0 && s != null && LiquidRivers.on() && s.has(IsoFlagType.water) && !covered(s)) {
         w = 1; // not simulated: the streams of the streets end in it all the same
      }
      int i = index(x, y, l);
      if (code[i] != c) {
         code[i] = c;
         dirty = true;
      }
      return w;
   }

   /** A pier or a bridge lies over the water. */
   private static boolean covered(IsoGridSquare s) {
      java.util.List<IsoObject> os = s.getObjects();
      for (int i = 0; i < os.size(); i++) {
         IsoObject o = os.get(i);
         if (o.sprite != null && o.sprite.getProperties() != null && o.sprite.getProperties().has(IsoFlagType.solidfloor) && o.sprite.name != null && !o.sprite.name.startsWith("blends_natural_02")) {
            return true;
         }
      }
      return false;
   }

   /** The map starts anew. */
   static void forget() {
      Arrays.fill(code, 0);
      dirty = true;
   }

   /** Open water at a place. */
   static boolean at(float x, float y, float z) {
      return z >= 0F && on() && active && (int)z == level && deep(x, y) > 1F && (code[index((int)Math.floor(x), (int)Math.floor(y), level)] & WATER) != 0;
   }

   /** How deep the field is at a place of its level (mm); 0: land. LiquidWatersGlsl.dugAt. */
   static float deep(float x, float y) {
      int ix = (int)Math.floor(x), iy = (int)Math.floor(y), c = code[index(ix, iy, level)];
      if (!active || (c & (WATER | SHORE)) == 0) {
         return 0F;
      }
      if ((c & WATER) != 0) {
         return LiquidWatersGlsl.DEEP_MM;
      }
      float fx = x - ix, fy = y - iy, n = (c & 1) * (1F - fx) + (c >> 3 & 1) * fx, s = (c >> 1 & 1) * (1F - fx) + (c >> 2 & 1) * fx;
      return Math.max(0F, n * (1F - fy) + s * fy - 0.25F) / 0.75F * LiquidWatersGlsl.DEEP_MM;
   }

   /**
    * Blood runs or is washed into the water at a place: {@code litres} of it, over about half a metre, within a second. For
    * whoever has blood to give (washing). False: there is no simulated water there, nothing happened.
    */
   public static boolean taint(float x, float y, float z, float litres) {
      if (!at(x, y, z) || litres <= 0F) {
         return false;
      }
      Liquid.ink(x, y, 1F, litres / 0.636F); // (the push's bell of 0.45: pi r^2)
      bloodUntil = Math.max(bloodUntil, now() + KEEPS);
      return true;
   }

   // ------------------------------------------------------------------------------------------------------- the frame

   private static final int[] drawn = new int[8]; // the frame each level's water was last drawn in
   private static int frame;
   private static boolean active;
   static int level; // the field's

   private static Shader of, mine;
   private static volatile boolean patching;
   private static float drawing; // the squares given to the water pass now lie on the field's level

   /** IsoWater, before a level's squares are drawn: the program that draws them. */
   public static Shader shader(Shader effect, int z) {
      if (!Config.LIQUID_WATERS || !on()) {
         drawing = 0F;
         return effect;
      }
      if (z >= 0 && z < 8) {
         drawn[z] = frame;
      }
      drawing = active && z == level ? 1F : 0F;
      return mine == null || of != effect ? effect : mine;
   }

   /** WaterShader.startMainThread. */
   public static float drawing() {
      return drawing;
   }

   /** WaterShader.updateWaterParams (render thread, the program bound). */
   public static void uniforms(Shader s, float drawing) {
      if (s == mine) {
         LiquidWatersGpu.uniforms(s.getID(), drawing > 0.5F, SLOPES, Config.DEV_LIQUID_VIEW == 10 ? 1 : 0);
      }
   }

   static final float SLOPES = 20F; // a wave's slope in the picture against the field's

   /** The water program with the field in it, made anew when the game changes its own (the water quality). */
   private static void program() {
      Shader effect = zombie.iso.IsoWater.getInstance().effect;
      if (of == effect || effect == null) {
         return;
      }
      of = effect;
      mine = null;
      String name = PerformanceSettings.waterQuality == 0 ? "water_hq" : "water";
      RenderThread.invokeOnRenderContext(() -> {
         patching = true;
         try {
            zombie.core.ShaderHelper.glUseProgramObjectARB(0);
            Shader s = new WaterShader(name);
            s.Start();
            s.End();
            mine = broken ? null : s;
         } catch (Throwable t) {
            broken = true;
            Log.warn("liquid: the waters stay the game's: " + t);
         }
         patching = false;
      });
      Log.info("liquid: waters " + (mine == null ? "off" : "in " + name));
   }

   /** ShaderUnit: the game's water fragment shader gets the field. */
   public static String patchShader(String fileName, String text) {
      if (!patching || fileName == null || text == null) {
         return text;
      }
      String f = fileName.replace('\\', '/');
      if (!f.endsWith("/water.frag") && !f.endsWith("/water_hq.frag")) {
         return text;
      }
      String p = LiquidWatersGlsl.patchText(text);
      if (p == null) {
         broken = true;
         Log.warn("liquid: " + fileName + " has changed, the waters stay the game's");
         return text;
      }
      return p;
   }

   /** Once a frame: is there water in the picture? */
   static boolean wanted() {
      frame++;
      if (!Config.LIQUID_WATERS || !on() || !zombie.iso.IsoWater.getInstance().getShaderEnable()) {
         active = false;
         return false;
      }
      program();
      boolean any = false;
      for (int i = 0; i < 8 && mine != null; i++) {
         any |= drawn[i] > 0 && frame - drawn[i] < 120;
      }
      active &= any;
      return any;
   }

   private static final int BRIDGE = 14; // squares its road is wide, at the most
   private static final int[][] MAPS = new int[8][];
   private static int maps, mapX, mapY, mapZ = -99;
   private static long mapAt;
   private static final float[] pace = new float[4096]; // at each corner of the squares: whether the picture's water runs there
   private static final byte[] shoreOff = new byte[4096]; // squares to the bank, up to 2
   private static final int[] body = new int[4096], queue = new int[4096]; // which water each square belongs to
   private static final Vector2f FLOW = new Vector2f();

   /** Which level the field is on (puddles: the ground). */
   static int level(int player, boolean puddles) {
      int l = puddles ? 0 : player >= 0 && player < 8 && drawn[player] > 0 && frame - drawn[player] < 120 ? player : 0;
      for (int i = 0; i < 8 && !puddles && l == 0 && !(drawn[0] > 0 && frame - drawn[0] < 120); i++) {
         l = drawn[i] > 0 && frame - drawn[i] < 120 ? i : 0;
      }
      return level = l;
   }

   /** The frame's field: what is new in the squares, when they changed or the window moved. */
   static LiquidWatersGpu.Water fill(zombie.iso.IsoCell cell, int wx, int wy, int z, boolean blood) {
      double t = now();
      if (blood) {
         bloodUntil = Math.max(bloodUntil, t + KEEPS);
      }
      LiquidWatersGpu.Water w = new LiquidWatersGpu.Water();
      long ns = System.nanoTime();
      boolean moved = wx != mapX || wy != mapY || z != mapZ || !active;
      if (moved || dirty && ns - mapAt > 200_000_000L) {
         dirty = false;
         mapAt = ns;
         mapX = wx;
         mapY = wy;
         mapZ = z;
         active = true;
         w.map = MAPS[maps & 7] == null ? MAPS[maps & 7] = new int[LiquidWatersGlsl.SPLASH] : MAPS[maps & 7];
         maps++;
         survey(cell, wx, wy, z, w.map, t);
      }
      if (bloodUntil > t || !kept.isEmpty()) {
         w.sums = frame % 30 == 0;
         if (frame % 30 == 15) {
            remember(wx, wy, z, t);
         }
      }
      return w;
   }

   /** Walks each water of the window: one that ends inside is still; a long one that goes on past it, where the game knows a current, is a river. */
   private static void survey(zombie.iso.IsoCell cell, int wx, int wy, int z, int[] out, double t) {
      Arrays.fill(out, 0);
      Arrays.fill(body, 0);
      Arrays.fill(pace, 0F);
      Arrays.fill(shoreOff, (byte)0);
      int base = (z & 7) << 12;
      for (int y = 0; y < WIN; y++) {
         for (int x = 0; x < WIN; x++) {
            int i = index(wx + x, wy + y, 0);
            if ((code[base + i] & WATER) == 0) {
               continue;
            }
            int near = 2;
            for (int k = 0; k < 25 && near > 0; k++) {
               int dx = k % 5 - 2, dy = k / 5 - 2, xx = x + dx, yy = y + dy;
               if (xx >= 0 && yy >= 0 && xx < WIN && yy < WIN && (code[base + index(wx + xx, wy + yy, 0)] & WATER) == 0) {
                  near = Math.min(near, Math.max(Math.abs(dx), Math.abs(dy)) - 1);
               }
            }
            shoreOff[i] = (byte)near;
         }
      }
      int n = 0;
      for (int y = 0; y < WIN; y++) {
         for (int x = 0; x < WIN; x++) {
            int i = index(wx + x, wy + y, 0);
            if ((code[base + i] & (WATER | SHORE)) == 0 || body[i] != 0) {
               continue;
            }
            n++;
            int head = 0, tail = 0, x0 = x, x1 = x, y0 = y, y1 = y, mid = -1;
            boolean room = false;
            queue[tail++] = y << 8 | x;
            body[i] = n;
            while (head < tail) {
               int q = queue[head++], qx = q & 255, qy = q >> 8, qi = index(wx + qx, wy + qy, 0);
               x0 = Math.min(x0, qx);
               x1 = Math.max(x1, qx);
               y0 = Math.min(y0, qy);
               y1 = Math.max(y1, qy);
               room |= (code[base + qi] & ROOM) != 0;
               if (mid < 0 || shoreOff[qi] > shoreOff[index(wx + (mid & 255), wy + (mid >> 8), 0)]) {
                  mid = q;
               }
               for (int k = 0; k < 9; k++) {
                  int a = qx + k % 3 - 1, b = qy + k / 3 - 1;
                  if (a < 0 || b < 0 || a >= WIN || b >= WIN) {
                     continue;
                  }
                  int ai = index(wx + a, wy + b, 0);
                  if (body[ai] == 0 && (code[base + ai] & (WATER | SHORE)) != 0) {
                     body[ai] = n;
                     queue[tail++] = b << 8 | a;
                  }
               }
               for (int k = 0; k < 4 && (code[base + qi] & WATER) != 0; k++) { // on the other side of a bridge (the water beside one has no bank) it is the same river
                  int dx = k == 0 ? -1 : k == 1 ? 1 : 0, dy = k == 2 ? -1 : k == 3 ? 1 : 0;
                  for (int m = 1; m <= BRIDGE; m++) {
                     int a = qx + dx * m, b = qy + dy * m;
                     if (a < 0 || b < 0 || a >= WIN || b >= WIN) {
                        break;
                     }
                     int ai = index(wx + a, wy + b, 0), c = code[base + ai];
                     if ((c & (WATER | SHORE)) != 0) {
                        if (m > 1 && (c & WATER) != 0 && body[ai] == 0) {
                           body[ai] = n;
                           queue[tail++] = b << 8 | a;
                        }
                        break;
                     }
                  }
               }
            }
            boolean on = x0 == 0 || y0 == 0 || x1 == WIN - 1 || y1 == WIN - 1, river = false;
            if (on && !room && z == 0 && Math.max(x1 - x0, y1 - y0) >= 40) {
               IsoGridSquare s = cell == null ? null : cell.getGridSquare(wx + (mid & 255), wy + (mid >> 8), z);
               river = s != null && IsoWaterFlow.getFlow(s, 0, 0, FLOW).y > 0.001F;
            }
            for (int k = 0; k < tail; k++) {
               int qx = queue[k] & 255, qy = queue[k] >> 8, qi = index(wx + qx, wy + qy, 0);
               out[qi * 2] = code[base + qi] | (river ? RIVER : 0);
               if (!river && !kept.isEmpty()) {
                  float[] had = kept.get(key(wx + qx, wy + qy, z));
                  out[qi * 2 + 1] = had == null ? 0 : Float.floatToRawIntBits(aged(had, t));
               }
            }
         }
      }
      for (int y = 1; y < WIN; y++) {
         for (int x = 1; x < WIN; x++) {
            boolean runs = false;
            for (int k = 0; k < 4; k++) {
               runs |= (out[index(wx + x - (k & 1), wy + y - (k >> 1), 0) * 2] & RIVER) != 0;
            }
            pace[index(wx + x, wy + y, 0)] = runs ? 1F : 0F; // one pace from bank to bank: slower beside a pier, the pattern was pressed into lines along it
         }
      }
   }

   // the game's shader moves its pattern by (-47.6 sin, -41.6 cos) x speed px a second (two tiles' scale): the current, on the screen
   private static final double SCREEN_X = 64.0 * (LiquidWatersGlsl.CURRENT_X - LiquidWatersGlsl.CURRENT_Y), SCREEN_Y = 32.0 * (LiquidWatersGlsl.CURRENT_X + LiquidWatersGlsl.CURRENT_Y);
   private static final float ANGLE = (float)Math.atan2(-SCREEN_X / 47.6, -SCREEN_Y / 41.6), SPEED = (float)Math.hypot(SCREEN_X / 47.6, SCREEN_Y / 41.6);

   /** IsoWater's vertices of a square (eight floats each, the second and third the game's flow and speed): the current's in their place. */
   public static void flow(IsoGridSquare s, float[] out, int at) {
      if (!Config.LIQUID_WATERS || s == null || mine == null || !on()) {
         return;
      }
      boolean runs = out[at + 2] > 0.001F || out[at + 10] > 0.001F || out[at + 18] > 0.001F || out[at + 26] > 0.001F; // (the game's own stands still at the bank)
      for (int i = 0; i < 4; i++, at += 8) {
         int x = s.x + (i >> 1), y = s.y + (i == 1 || i == 2 ? 1 : 0);
         boolean known = active && s.z == mapZ && x > mapX && y > mapY && x < mapX + WIN && y < mapY + WIN;
         out[at + 1] = ANGLE;
         out[at + 2] = SPEED * (known ? pace[index(x, y, 0)] : runs ? 1F : 0F);
      }
   }

   /** Something comes down into the water: a body, somebody jumping off. */
   static boolean fell(LiquidGpu.Params q, zombie.iso.IsoMovingObject o) {
      float dz = o.getLastZ() - o.getZ();
      return dz > 0.02F && o.getZ() - level < 0.12F && deep(o.getX(), o.getY()) > 20F;
   }

   // -------------------------------------------------------------------------------- the blood of still waters, kept

   private static final double KEEPS = 420.0; // seconds after which nothing is left of it (it fades by a hundredth a second, as in the puddles)
   private static final HashMap<Long, float[]> kept = new HashMap<>(); // a square: mm of blood, when (low, high: seconds)
   private static double bloodUntil;

   private static double now() {
      zombie.GameTime g = zombie.GameTime.getInstance();
      return g == null ? 0.0 : g.getWorldAgeHours() * g.getMinutesPerDay() * 2.5;
   }

   private static long key(int x, int y, int z) {
      return (long)(x & 0xFFFFFF) << 32 | (long)(y & 0xFFFFFF) << 8 | z & 255;
   }

   private static float aged(float[] had, double t) {
      double d = t - (had[1] * 4096.0 + had[2]);
      return d < -60.0 || d > KEEPS * 2.0 ? 0F : had[0] * (float)Math.exp(-0.01 * Math.max(0.0, d)); // (the numbers round: a moment ago may read as a moment ahead)
   }

   private static void remember(int wx, int wy, int z, double t) {
      int[] m = MAPS[maps - 1 & 7];
      float t1 = (float)Math.floor(t / 4096.0), t0 = (float)(t - t1 * 4096.0);
      boolean any = false;
      for (int y = wy; y < wy + WIN; y++) {
         for (int x = wx; x < wx + WIN; x++) {
            int c = m[index(x, y, 0) * 2];
            if ((c & (WATER | SHORE)) == 0) {
               continue;
            }
            float b = (c & RIVER) != 0 ? 0F : LiquidWatersGpu.blood(x, y);
            if (b > 0.01F) {
               kept.put(key(x, y, z), new float[] {b, t1, t0});
               any = true;
            } else if (b >= 0F && !kept.isEmpty()) {
               kept.remove(key(x, y, z));
            }
         }
      }
      if (any) {
         bloodUntil = Math.max(bloodUntil, t + 30.0);
      }
      kept.values().removeIf(v -> aged(v, t) < 0.01F);
   }

   /** For the save (LiquidStore.state): the blood in the waters, null when there is none. */
   static byte[] save() {
      if (kept.isEmpty()) {
         return null;
      }
      ByteBuffer b = ByteBuffer.allocate(4 + kept.size() * 20);
      b.putInt(1);
      for (Map.Entry<Long, float[]> e : kept.entrySet()) {
         b.putLong(e.getKey()).putFloat(e.getValue()[0]).putFloat(e.getValue()[1]).putFloat(e.getValue()[2]);
      }
      return b.array();
   }

   static void load(byte[] was) {
      kept.clear();
      bloodUntil = 0.0;
      dirty = true;
      mapZ = -99;
      if (was == null || was.length < 4 || (was.length - 4) % 20 != 0) {
         return;
      }
      ByteBuffer b = ByteBuffer.wrap(was);
      if (b.getInt() != 1) {
         return;
      }
      while (b.remaining() >= 20) {
         kept.put(b.getLong(), new float[] {b.getFloat(), b.getFloat(), b.getFloat()});
      }
   }

   static String describe() {
      return active ? "waters: level " + level + ", blood kept in " + kept.size() + " squares" : "waters: none in the picture";
   }
}
