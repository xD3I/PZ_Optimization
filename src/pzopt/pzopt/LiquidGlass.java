package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import zombie.core.Core;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoWindow;

/**
 * Rain on glass (liquidGlass): with the liquid rain's running water the drops that hit a window sit on it, run down it and drip off its sill; with
 * liquidCars the same on a vehicle's windows. Which panes are in view is known from their own drawing (as pzopt.Mirrors does it: the picture a window
 * draws is caught, its see-through texels are the glass); each has a tile in LiquidGlassGpu for as long as it is wet and in sight. Game thread.
 */
public final class LiquidGlass {
   private LiquidGlass() {
   }

   private static final float LEVEL = Liquid.LEVEL;
   private static final int TILES = LiquidGlassGlsl.TILES, PANE = LiquidGlassGlsl.PANE;

   /** A pane with a tile, or one that is to get one. */
   static final class Pane {
      Object of;               // a window, a door; a car's: its LiquidCars.Car
      int tile = -1, side;     // side: of a car (LiquidGlassCars)
      long seen = -1;          // the frame it was last drawn
      int warm;                // frames of quicker steps left
      float rain, wet;         // the rain on it, how wet it is (0..1)
      double looked = -100.0;  // when its surroundings were last looked at
      float share;             // of the rain, that reaches it
      boolean front, north;
      float r, g, b, alpha, light;
      final float[] iso = new float[4], uv = new float[4];
      Texture tex;
      IsoCurtain drape;        // drawn back, on our side of the glass
      int x, y, z;
      byte[] mask;
      final float[] at = new float[PANE * 4];
      RoofGlass.Face roof;     // it lies in a roof
   }

   private static final IdentityHashMap<Object, Pane> HOUSE = new IdentityHashMap<>();
   private static final Pane[] TILE = new Pane[TILES];
   private static final LiquidGlassGpu.Frame[] FRAMES = new LiquidGlassGpu.Frame[8];
   private static LiquidGlassGpu.Frame cur;
   private static final ArrayList<Pane> WAIT = new ArrayList<>(); // drawn last frame, without a tile
   private static long frameNo, ns, frames, panes;
   private static double time;
   private static float soaked = -1F; // how wet what stands in the rain is by now
   private static IsoCell cell;
   private static boolean frameOn;    // windows are caught as they draw
   /** One is being drawn: TextureDraw.Create hands its quads over. */
   public static boolean capturing;
   private static Pane cap;
   private static float capArea;

   static boolean on() {
      return Config.LIQUID_GLASS && Config.LIQUID_RAIN >= 3 && !LiquidGlassGpu.failed && Liquid.rainOn();
   }

   private static final String ROOF = "roof";

   /** The water of a face of roof glass (pzopt.RoofGlass). */
   static Pane roof(RoofGlass.Face f, int variant, Texture t) {
      Pane p = new Pane();
      p.of = ROOF;
      p.roof = f;
      p.side = variant;
      p.tex = t;
      return p;
   }

   /** It is in the picture. */
   static void roofSeen(Pane p) {
      if (p.seen != frameNo) {
         p.seen = frameNo;
         if (p.tile < 0) {
            WAIT.add(p);
         }
      }
   }

   static boolean cars() {
      return on() && Config.LIQUID_CARS;
   }

   /** Once a frame, before the liquid's own: true while a pane is wet (the liquid's frame has to go on then). */
   static boolean frame(IsoCell c, float rain, float dt) {
      frameNo++;
      cur = null;
      if (!on() || c == null) {
         if (cell != null) {
            reset();
         }
         frameOn = false;
         return false;
      }
      if (c != cell) {
         reset();
         cell = c;
      }
      time += dt;
      boolean rains = rain > 0.01F;
      soaked = soaked < 0F ? rains ? 0.8F : 0F : rains ? Math.min(1F, soaked + dt * (0.2F + 0.8F * rain) / 30F) : Math.max(0F, soaked - dt / 70F);
      boolean any = false;
      for (Pane p : TILE) {
         any |= p != null;
      }
      frameOn = (rains || soaked > 0.05F || any) && Core.getInstance().getZoom(0) < 2.6F;
      return any || soaked > 0.05F;
   }

   private static void reset() {
      HOUSE.clear();
      WAIT.clear();
      roofTiles = 0;
      RoofGlass.reset();
      java.util.Arrays.fill(TILE, null);
      soaked = -1F;
      cell = null;
      cap = null;
      capturing = false;
   }

   private static void free(Pane p) {
      if (p.tile >= 0) {
         roofTiles -= p.roof != null ? 1 : 0;
         TILE[p.tile] = null;
         p.tile = -1;
      }
      if (p.roof != null) {
         p.roof.pool.pane[p.side] = null;
      } else if (p.of instanceof LiquidCars.Car car) {
         car.panes[p.side] = null;
      } else {
         HOUSE.remove(p.of);
      }
   }

   static int roofTiles; // tiles that roofs have

   private static boolean give(Pane p) {
      int t = -1;
      long old = frameNo - 90;
      for (int i = 0; i < TILES; i++) {
         if (TILE[i] == null) {
            t = i;
            break;
         }
         if (TILE[i].seen < old) {
            old = TILE[i].seen;
            t = i;
         }
      }
      if (t < 0 && p.roof != null) { // (one tile serves a whole roof: it goes before a window's, up to 32 of them)
         int last = -1;
         for (int i = 0; i < TILES; i++) {
            if (TILE[i].roof == null && !(TILE[i].of instanceof LiquidCars.Car)) {
               last = i;
            }
         }
         t = roofTiles < TILES * 4 / 9 ? last : -1;
      }
      if (t < 0) {
         return false;
      }
      if (TILE[t] != null) {
         free(TILE[t]);
      }
      TILE[t] = p;
      roofTiles += p.roof != null ? 1 : 0;
      p.tile = t;
      p.warm = 12;
      return true;
   }

   /** Is it rained on there: under the open sky, no floor or roof over it. */
   private static boolean open(IsoGridSquare s) {
      if (s == null || !s.isOutside() || s.haveRoof) {
         return false;
      }
      for (int z = s.z + 1; z < s.z + 4; z++) {
         IsoGridSquare a = cell.getGridSquare(s.x, s.y, z);
         if (a != null && a.TreatAsSolidFloor()) {
            return false;
         }
      }
      return true;
   }

   /** With the liquid's frame: every pane's data, the steps, before anything is drawn. */
   static LiquidGlassGpu.Frame queue(float rain, float dt, int anchorX, int anchorY) {
      if (cell == null || !on()) {
         return null;
      }
      long t0 = System.nanoTime();
      LiquidGlassGpu.Frame f = FRAMES[(int)(frameNo & 7)];
      if (f == null) {
         f = FRAMES[(int)(frameNo & 7)] = new LiquidGlassGpu.Frame();
      }
      f.fresh.clear();
      f.nStep = f.nWarm = f.n = f.placed = f.nHouse = f.nRoof = 0;
      f.tag = RoofGlass.alternate(frameNo);
      f.dt = dt;
      float fall = rain > 0.01F ? 0.25F + 0.75F * rain : 0F;
      if (LiquidCars.now != null && Config.LIQUID_CARS) {
         for (int i = 0; i < LiquidCars.now.n; i++) {
            car(LiquidCars.now.shots[i], fall);
         }
      }
      for (Pane p : WAIT) {
         if (p.tile < 0 && p.seen >= frameNo - 2 && (p.roof != null || HOUSE.get(p.of) == p)) {
            look(p, fall);
            if (p.rain > 0.02F || soaked * p.share > 0.08F) {
               p.wet = soaked * Math.min(1F, 0.35F + p.share);
               if (give(p)) {
                  LiquidGlassGpu.Fresh n = new LiquidGlassGpu.Fresh();
                  n.tile = p.tile;
                  n.of = p.tex;
                  n.roof = p.roof;
                  System.arraycopy(p.iso, 0, n.iso, 0, 4);
                  System.arraycopy(p.uv, 0, n.uv, 0, 4);
                  cover(p, n);
                  f.fresh.add(n);
               }
            }
         }
      }
      WAIT.clear();
      for (int i = 0; i < TILES; i++) {
         Pane p = TILE[i];
         if (p == null) {
            continue;
         }
         boolean roof = p.roof != null, house = !(p.of instanceof LiquidCars.Car);
         if (house) {
            look(p, fall);
         }
         p.wet = p.rain > 0.01F ? Math.min(1F, p.wet + dt * p.rain / 20F) : p.wet - dt / 75F;
         if (p.wet <= 0F && p.rain <= 0.01F || p.seen < frameNo - 1800 && fall == 0F) {
            free(p);
            continue;
         }
         float[] a = p.at;
         if (roof) {
            RoofGlass.Face q = p.roof;
            a[0] = q.w;
            a[1] = q.len;
            a[2] = LiquidGlassGlsl.TW / q.w;
            a[3] = LiquidGlassGlsl.TH / q.len;
            a[4] = 0F;
            a[5] = Math.max(0.28F, 1.6F * q.s * LEVEL / q.stretch); // (what its weight pulls along the slope; flat glass is laid with a little fall)
            a[7] = (p.tile * 131 + p.side * 977) & 4095;
            a[8] = 0F; // (nothing is seen falling off its lower end)
            a[11] = 2F;
            a[15] = 2F;
         } else if (house) {
            a[0] = 1F;
            a[1] = LEVEL;
            a[2] = LiquidGlassGlsl.TW;
            a[3] = LiquidGlassGlsl.TH / LEVEL;
            a[4] = 0F;
            a[5] = 1F;
            a[7] = (p.x * 31 + p.y * 17 + p.z * 7 + (p.north ? 3 : 0)) & 4095;
            a[8] = p.front ? LEVEL : 0F;
            a[11] = 2F;
            a[12] = p.x - anchorX;
            a[13] = p.y - anchorY;
            a[14] = p.z * LEVEL;
            a[15] = p.north ? 0F : 1F;
            a[16] = p.front ? p.r * 0.9F : 0F;
            a[17] = p.front ? p.g * 0.9F : 0F;
            a[18] = p.front ? p.b * 0.9F : 0F;
            a[19] = p.front ? 1F : 0F;
            float l = Math.max(0F, Math.min(1F, (p.light - 0.02F) / 0.10F));
            a[20] = p.alpha * l * l * (3F - 2F * l) * (p.rain > 0.01F ? 1F : Math.min(1F, p.wet * 6F));
         }
         a[6] = p.rain;
         a[10] = p.wet;
         System.arraycopy(a, 0, f.pane, i * PANE * 4, PANE * 4);
         if (p.seen >= frameNo - 3 && (!roof || RoofGlass.on())) {
            f.step[f.nStep++] = i;
            if (house && p.front && p.of instanceof IsoWindow) {
               int o = f.nHouse++ * 4;
               f.house[o] = p.x;
               f.house[o + 1] = p.y;
               f.house[o + 2] = p.z;
               f.house[o + 3] = p.north ? 0 : 1;
               f.at[o] = i % LiquidGlassGlsl.COLS * LiquidGlassGlsl.TW;
               f.at[o + 1] = i / LiquidGlassGlsl.COLS * LiquidGlassGlsl.TH;
            }
            panes++;
            if (p.warm > 0) {
               p.warm--;
               f.warm[f.nWarm++] = i;
            }
         }
      }
      f.fade = 1F - Math.max(0F, Math.min(1F, (Core.getInstance().getZoom(0) - 2F) / 0.6F));
      ns += System.nanoTime() - t0;
      frames++;
      if (Config.INSTRUMENT && frames % 2000 == 0) {
         StringBuilder o = new StringBuilder(stats());
         for (Pane p : TILE) {
            if (p != null && o.length() < 6000) {
               o.append(String.format(java.util.Locale.ROOT, " | %s tile %d at %d,%d,%d %s front %b seen %d drape %s rain %.2f wet %.2f pull %.2f %.2f air %.1f light %.2f", p.roof != null ? "roof" : p.of instanceof LiquidCars.Car ? "car" : "house", p.tile, p.x, p.y, p.z, p.north ? "N" : "W", p.front, frameNo - p.seen, p.drape == null || p.drape.getSprite() == null ? "-" : p.drape.getSprite().getName(), p.at[6], p.at[10], p.at[4], p.at[5], p.at[11], p.light));
            }
         }
         Log.info(o.toString());
      }
      return cur = f;
   }

   /** The curtain's picture hangs in the same frame as the window's: where it is on the pane. */
   private static void cover(Pane p, LiquidGlassGpu.Fresh n) {
      Texture t = p.drape == null || p.drape.getSprite() == null ? null : p.drape.getSprite().getTextureForCurrentFrame(p.drape.getDir()), w = p.tex;
      if (t == null || w == null || w.getWidth() <= 0 || w.getHeight() <= 0) {
         return;
      }
      float ku = (p.iso[2] - p.iso[0]) / w.getWidth(), kv = (p.iso[3] - p.iso[1]) / w.getHeight();
      n.cover = t;
      n.coverIso[0] = p.iso[0] + (t.getOffsetX() - w.getOffsetX()) * ku;
      n.coverIso[1] = p.iso[1] + (t.getOffsetY() - w.getOffsetY()) * kv;
      n.coverIso[2] = n.coverIso[0] + t.getWidth() * ku;
      n.coverIso[3] = n.coverIso[1] + t.getHeight() * kv;
      n.coverUv[0] = t.getXStart();
      n.coverUv[1] = t.getYStart();
      n.coverUv[2] = t.getXEnd();
      n.coverUv[3] = t.getYEnd();
   }

   /** What of the rain reaches a house's pane: which side of it is outdoors, how the wind stands. */
   private static void look(Pane p, float fall) {
      if (p.roof != null) {
         p.share = p.rain = 1F;
         p.rain = fall * 1.1F;
         return;
      }
      if (time - p.looked > 1.5) {
         p.looked = time;
         IsoGridSquare s = cell.getGridSquare(p.x, p.y, p.z), o = s == null ? null : s.getAdjacentSquare(p.north ? IsoDirections.N : IsoDirections.W);
         p.front = open(s);
         p.share = p.front || open(o) ? 1F : 0F;
         if (p.share > 0F) {
            float side = p.front ? -1F : 1F, into = side * (p.north ? Air.windY : Air.windX); // (blown against it, m/s)
            p.share = Math.max(0.30F, Math.min(1.2F, 0.62F + (into < 0F ? 0.04F : 0.14F) * into)); // (in the lee the air that turns round the house still brings some)
         }
      }
      p.rain = fall * p.share;
   }

   /** The four panes of a car: their planes from its own mesh (LiquidGlassCars), what pulls at the water on them. */
   private static void car(LiquidCars.Shot s, float fall) {
      java.util.Arrays.fill(s.glass, -1);
      LiquidGlassCars.Info info = s.car.glass;
      if (info == null || s.slot < 0) {
         return;
      }
      s.info = info;
      boolean drawn = LiquidCarsGpu.frameNo - s.car.drawn < 8;
      for (int k = 0; k < 4; k++) {
         LiquidGlassCars.Side d = info.side[k];
         if (d == null) {
            continue;
         }
         Pane p = s.car.panes[k];
         if (p == null) {
            if (s.soak < 0.05F || !drawn) {
               continue;
            }
            p = new Pane();
            p.of = s.car;
            p.side = k;
            p.mask = d.mask;
            p.wet = s.soak;
            p.seen = frameNo;
            if (!give(p)) {
               continue;
            }
            s.car.panes[k] = p;
            LiquidGlassGpu.Fresh n = new LiquidGlassGpu.Fresh();
            n.tile = p.tile;
            n.mask = d.mask;
            FRAMES[(int)(frameNo & 7)].fresh.add(n);
         }
         if (drawn) {
            p.seen = frameNo;
         }
         lay(s, d, k, fall, p);
         s.glass[k] = p.tile;
      }
   }

   /** What pulls at the water on one side of a car (its weight, how it brakes and turns, the air it drives through), and the rain it meets. */
   static void lay(LiquidCars.Shot s, LiquidGlassCars.Side d, int k, float fall, Pane p) {
      float[] m = s.m, a = p.at;
      float ax = m[28], ay = m[29], az = m[30], v = (float)Math.sqrt(ax * ax + ay * ay + az * az), drag = 0.0036F * v;
      a[0] = d.lenV;
      a[1] = d.lenU;
      a[2] = LiquidGlassGlsl.TW / d.lenV;
      a[3] = LiquidGlassGlsl.TH / d.lenU;
      // (a car's body trembles, and its glass is smooth: drops let go sooner than on a house)
      a[4] = 1.6F * ((m[24] + drag * ax) * d.v[0] + (m[25] + drag * ay) * d.v[1] + (m[26] + drag * az) * d.v[2]);
      a[5] = 1.6F * ((m[24] + drag * ax) * d.u[0] + (m[25] + drag * ay) * d.u[1] + (m[26] + drag * az) * d.u[2]);
      a[7] = (System.identityHashCode(s.car) + k * 977) & 4095;
      a[8] = 0F;
      a[11] = v;
      a[15] = 2F;
      float into = -(ax * d.n[0] + ay * d.n[1] + az * d.n[2]);
      a[21] = k < 2 ? 1.6F * drag * 0.45F * Math.max(0F, into) : 0F; // (the air that meets a windscreen goes off to either side)
      p.rain = s.rain > 0.01F ? fall * Math.max(0.25F, Math.min(1.5F, 0.60F + 0.5F * Math.max(0F, d.n[1]) + (into < 0F ? 0.02F : 0.07F) * into)) : 0F;
   }

   static void lost(LiquidCars.Car car) {
      for (Pane p : car.panes) {
         if (p != null) {
            free(p);
         }
      }
   }

   // ----------------------------------------------------------------------------------------------- the windows as they draw

   /** pzopt.TileRecord: the game thread has to draw it, its picture is caught. */
   public static boolean capturable(IsoObject o) {
      return frameOn && (o instanceof IsoWindow || o instanceof IsoDoor) && glass(o) >= 0;
   }

   /** 0 on a north edge, 1 on a west one, -1: no water to be seen on it. */
   private static int glass(IsoObject o) {
      IsoGridSquare s = o.square;
      if (s == null) {
         return -1;
      }
      if (o instanceof IsoWindow w) {
         if (w.IsOpen() || w.isDestroyed() || w.getBarricadeOnSameSquare() != null) {
            return -1;
         }
         IsoCurtain c = w.HasCurtains();
         return c != null && !c.IsOpen() && c.square == s ? -1 : w.isNorth() ? 0 : 1; // (a closed curtain on our side hides it)
      }
      IsoDoor d = (IsoDoor)o;
      if (d.IsOpen() || d.getSprite() == null || DoorGlass.band(d.getSprite().getName()) < 0 || d.getBarricadeOnSameSquare() != null) {
         return -1;
      }
      return d.isNorth() ? 0 : 1;
   }

   /** FBORenderCell.renderTranslucent, a window or a door about to draw. */
   public static boolean begin(IsoObject o) {
      if (!frameOn || cur == null || !(o instanceof IsoWindow || o instanceof IsoDoor)) {
         return false;
      }
      int k = glass(o);
      if (k < 0) {
         Pane had = HOUSE.get(o);
         if (had != null) {
            free(had); // opened, broken, boarded up
         }
         return false;
      }
      Pane p = HOUSE.get(o);
      IsoCurtain drape = o instanceof IsoWindow w ? w.HasCurtains() : null;
      if (drape != null && drape.square != o.square) {
         drape = null;
      }
      if (p != null && p.tile >= 0 && p.drape != drape) {
         free(p); // (hung up or taken down)
         p = null;
      }
      if (p == null) {
         p = new Pane();
         p.drape = drape;
         p.of = o;
         p.x = o.square.x;
         p.y = o.square.y;
         p.z = o.square.z;
         p.north = k == 0;
         HOUSE.put(o, p);
      } else if (p.seen == frameNo) {
         return false;
      }
      cap = p;
      capArea = 0F;
      capturing = true;
      return true;
   }

   /** TextureDraw.Create while it draws: the largest picture is the window's. */
   public static void caught(TextureDraw t) {
      Pane p = cap;
      if (p == null || t.tex == null) {
         return;
      }
      float xa = Math.min(Math.min(t.x0, t.x1), Math.min(t.x2, t.x3)), xb = Math.max(Math.max(t.x0, t.x1), Math.max(t.x2, t.x3));
      float ya = Math.min(Math.min(t.y0, t.y1), Math.min(t.y2, t.y3)), yb = Math.max(Math.max(t.y0, t.y1), Math.max(t.y2, t.y3)), area = (xb - xa) * (yb - ya);
      if (area <= 1F) {
         return;
      }
      float a32 = 32F * Core.tileScale, a16 = 16F * Core.tileScale, ox = IsoCamera.frameState.offX, oy = IsoCamera.frameState.offY;
      float u0 = (xa + ox) / a32 - (p.x - p.y), u1 = (xb + ox) / a32 - (p.x - p.y), v0 = (ya + oy) / a16 - (p.x + p.y - 6F * p.z), v1 = (yb + oy) / a16 - (p.x + p.y - 6F * p.z);
      float s0 = t.flipped ? t.u1 : t.u0, s1 = t.flipped ? t.u0 : t.u1, t0 = t.v0, t1 = t.v2;
      if (capArea > 0F && p.tex == t.tex) { // (drawn as two halves)
         float[] i = p.iso, w = p.uv;
         float ku = (w[2] - w[0]) / Math.max(1e-6F, i[2] - i[0]), kv = (w[3] - w[1]) / Math.max(1e-6F, i[3] - i[1]), a = Math.min(i[0], u0), b = Math.max(i[2], u1), c = Math.min(i[1], v0), d = Math.max(i[3], v1);
         w[0] += (a - i[0]) * ku;
         w[2] += (b - i[2]) * ku;
         w[1] += (c - i[1]) * kv;
         w[3] += (d - i[3]) * kv;
         i[0] = a;
         i[1] = c;
         i[2] = b;
         i[3] = d;
         return;
      }
      if (area <= capArea) {
         return;
      }
      capArea = area;
      p.tex = t.tex;
      p.iso[0] = u0;
      p.iso[1] = v0;
      p.iso[2] = u1;
      p.iso[3] = v1;
      p.uv[0] = s0;
      p.uv[1] = t0;
      p.uv[2] = s1;
      p.uv[3] = t1;
      p.alpha = (t.col0 >>> 24) / 255F;
      p.r = (t.col0 & 255) / 255F;
      p.g = (t.col0 >> 8 & 255) / 255F;
      p.b = (t.col0 >> 16 & 255) / 255F;
      p.light = Math.max(p.r, Math.max(p.g, p.b));
   }

   /** Where the panes were drawn: the roofs' glass too, then what is to be drawn is known. */
   static void roofs(int playerIndex, ArrayList<zombie.iso.IsoChunk> chunks, int anchorX, int anchorY) {
      if (cur != null && cell != null) {
         RoofGlass.collect(cur, playerIndex, chunks, cell, time, anchorX, anchorY, soaked, frameOn && soaked > 0.05F);
      }
   }

   public static void end() {
      Pane p = cap;
      LiquidGlassGpu.Frame f = cur;
      cap = null;
      capturing = false;
      if (p == null || capArea <= 0F) {
         return;
      }
      p.seen = frameNo;
      if (p.tile < 0) {
         WAIT.add(p);
      } else if (f != null && f.n < TILES) {
         f.tiles[f.n] = p.tile;
         System.arraycopy(p.iso, 0, f.iso, f.n * 4, 4);
         if (f.placed == f.n && LiquidFront.inPlace() && Liquid.glassAt(f.n)) {
            f.placed++;
         }
         f.n++;
      }
   }

   public static String stats() {
      return String.format(java.util.Locale.ROOT, "rain on glass: %d frames, %.1f panes, game thread %.2f us a frame, %s", frames, frames == 0 ? 0.0 : (double)panes / frames, frames == 0 ? 0.0 : ns / 1e3 / frames, LiquidGlassGpu.describe()) + "; " + RoofGlass.stats();
   }
}
