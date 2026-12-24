package pzopt;

import zombie.iso.IsoGridSquare;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.weather.ClimateManager;

/**
 * The laws everything obeys that moves by pzopt's own physics: liquid blood and rain (pzopt.Liquid, on the GPU: LiquidGlsl.WIND) and realHair's hair
 * (pzopt.HairPhysics, on the CPU). One clock, one gravity, one wind with its gusts, eddies and shelter, one drag. A square is a metre; x east, y south, up.
 */
final class Air {
   private Air() {
   }

   static final float GRAVITY = 9.81F; // m/s2
   static final float DRAG = 0.0004F, LEAST_RADIUS = 0.002F; // what a ball of water of radius r loses to the air: DRAG / r x (its speed against the air)2
   static final float TAKE = 3F; // the wind takes it along this much more than the still air holds it back

   static double time; // seconds the game's world has run: stands still in a pause, runs faster with the game's speed
   static float dt; // this frame's
   private static long lastNs;

   static float windX, windY; // the wind at head height, squares a second
   static double windGone; // how far it has blown (along x - y)
   static final float[] gust = new float[4]; // foliage sway's gust field: its drift (cells), its speed (cells a second)
   private static float windNow = -1F, windDir = 2F;
   private static double gustU, gustV;

   /** Game thread, first in the frame. */
   static void frame() {
      long now = System.nanoTime();
      float d = lastNs == 0L ? 0F : Math.min(0.1F, (now - lastNs) * 1e-9F);
      lastNs = now;
      dt = zombie.GameTime.isGamePaused() ? 0F : d * Math.min(4F, Math.max(0F, zombie.GameTime.getInstance().getTrueMultiplier()));
      time += dt;
      wind(ClimateManager.getInstance(), dt);
   }

   /**
    * The climate's speed, the way the grass leans (the sign of the game's wind angle, as its own sprites and rain have it) and foliage sway's gusts at the
    * place they are now; the same field runs here when the sway is off.
    */
   private static void wind(ClimateManager cm, float dt) {
      float pct = Config.LIQUID_WIND_PCT / 100F, kph = cm == null ? 0F : cm.getWindspeedKph(), to = cm != null && cm.getWindAngleIntensity() < 0F ? -1F : 1F;
      float u = Math.min(14F, kph / 3.6F * 0.4F) * pct; // (squares a second at head height: the climate's wind is the one over the roofs)
      windNow = windNow < 0F ? u : windNow + (u - windNow) * Math.min(1F, dt * 0.5F);
      windDir = windDir > 1F ? to : windDir + (to - windDir) * Math.min(1F, dt * 1.5F);
      blow(windNow, windDir);
      double speed = (1.5 + 7.5 * Math.max(0F, Math.min(1F, cm == null ? 0.2F : cm.getWindIntensity()))) / 8.0;
      gust[2] = (float)(-to * speed);
      gust[3] = (float)(-0.35 * speed);
      if (!Sway.gusts(gust)) {
         gustU = (gustU + gust[2] * dt + 32.0) % 32.0;
         gustV = (gustV + gust[3] * dt + 32.0) % 32.0;
         gust[0] = (float)gustU;
         gust[1] = (float)gustV;
      }
      windGone = (windGone + windNow * windDir * dt) % 65536.0;
   }

   static void blow(float speed, float dir) {
      float v = 0.35F * Math.abs(dir);
      windX = speed * (dir + v) * 0.5F / 0.749F;
      windY = speed * (v - dir) * 0.5F / 0.749F;
   }

   // ------------------------------------------------------------------------------ the wind at a place, for the CPU (LiquidGlsl.WIND is the same for the GPU)

   private static final float[] FIELD = new float[1024];

   static {
      for (int i = 0; i < 1024; i++) { // the texture the GPU has (LiquidGpu.wind)
         double v = Math.sin((i & 31) * 127.1F + (i >> 5) * 311.7F) * 43758.5453;
         FIELD[i] = Math.round((float)(v - Math.floor(v)) * 255F) / 255F;
      }
   }

   /** The same field as the texture the shaders read: 32 x 32, one byte each. */
   static void gustTexture(java.nio.ByteBuffer to) {
      for (int i = 0; i < 1024; i++) {
         to.put((byte)Math.round(FIELD[i] * 255F));
      }
      to.flip();
   }

   private static float field(double u, double v) {
      int x = (int)Math.floor(u), y = (int)Math.floor(v);
      float fx = (float)(u - x), fy = (float)(v - y);
      int x1 = x + 1 & 31, y1 = (y + 1 & 31) << 5;
      x &= 31;
      y = (y & 31) << 5;
      float a = FIELD[y | x], b = FIELD[y | x1], c = FIELD[y1 | x], d = FIELD[y1 | x1];
      return a + (b - a) * fx + (c + (d - c) * fx - a - (b - a) * fx) * fy;
   }

   /** How much of the wind reaches head height on a square: none under a roof, 0.15, 0.4, 0.65 of it one, two, three squares behind a wall. */
   static float shelter(IsoGridSquare s, float x, float y) {
      if (s == null || !s.has(IsoFlagType.exterior)) {
         return 0F;
      }
      float u = (float)Math.sqrt(windX * windX + windY * windY);
      if (u < 0.01F) {
         return 1F;
      }
      float dx = windX / u, dy = windY / u;
      for (int k = 0; k < 3 && s != null; k++) {
         float bx = x - dx, by = y - dy;
         int ax = (int)Math.floor(x), ay = (int)Math.floor(y), cx = (int)Math.floor(bx), cy = (int)Math.floor(by);
         IsoGridSquare t = s;
         boolean stopped = false;
         if (cx != ax) { // (over the edge between the two: the west edge of the eastern one)
            t = cx < ax ? s.w : s.e;
            stopped = shut(cx < ax ? s : t, false);
         }
         if (!stopped && cy != ay && t != null) {
            IsoGridSquare o = t;
            t = cy < ay ? o.n : o.s;
            stopped = shut(cy < ay ? o : t, true);
         }
         if (stopped) {
            return k == 0 ? 0.15F : k == 1 ? 0.4F : 0.65F;
         }
         s = t;
         x = bx;
         y = by;
      }
      return 1F;
   }

   /** Is the north (west) edge of the square closed at head height? A wall, a shut door, a window's pane; not an open one, a low fence, wire. (No furniture is that high.) */
   private static boolean shut(IsoGridSquare s, boolean north) {
      if (s == null) {
         return false;
      }
      zombie.iso.IsoObject o = s.getSpecialObjects().isEmpty() ? null : s.getDoorOrWindow(north);
      if (o != null) {
         return Liquid.state(o) != 1;
      }
      if (s.has(north ? IsoFlagType.WallN : IsoFlagType.WallW) || s.has(IsoFlagType.WallNW) || s.has(north ? IsoFlagType.windowN : IsoFlagType.windowW)) {
         return !s.has(north ? IsoFlagType.HoppableN : IsoFlagType.HoppableW);
      }
      return s.has(north ? IsoFlagType.collideN : IsoFlagType.collideW) && !s.has(north ? IsoFlagType.HoppableN : IsoFlagType.HoppableW) && !s.has(north ? IsoFlagType.transparentN : IsoFlagType.transparentW);
   }

   /**
    * The wind at (x, y), {@code h} metres over its floor, {@code shelter} of it getting there: o[0] east, o[1] south, o[2] up, squares a second.
    * LiquidGlsl.windAt with the place's shelter known.
    */
   static void at(double x, double y, float h, float shelter, float[] o) {
      float speed = (float)Math.sqrt(windX * windX + windY * windY);
      if (speed < 0.01F || shelter <= 0F) {
         o[0] = o[1] = o[2] = 0F;
         return;
      }
      int cx = (int)Math.floor(x), cy = (int)Math.floor(y);
      double fx = x - cx, fy = y - cy, u = (cx - cy & 255) + fx - fy, v = (cx + cy & 255) + fx + fy, t = time % 512.0;
      float s = shelter * (0.35F + 1.3F * field(u * 0.125 + gust[0], v * 0.125 + gust[1])) * (0.35F + 0.75F * Math.max(0F, Math.min(1F, h / 2.2F)));
      u *= 0.9;
      v *= 0.9;
      float n = field(u + 1.3 * t - 0.5, v - 0.7 * t - 0.5) - 0.5F, m = field(u + 11.3 + h - 0.9 * t - 0.5, v + 7.7 + h - 1.1 * t - 0.5) - 0.5F;
      o[0] = (windX - windY * n * 0.6F) * s;
      o[1] = (windY + windX * n * 0.6F) * s;
      o[2] = speed * m * 0.35F * s;
   }
}
