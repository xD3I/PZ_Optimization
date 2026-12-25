package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import org.joml.Vector3f;
import zombie.core.physics.Transform;
import zombie.core.physics.WorldSimulation;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.vehicles.BaseVehicle;

/**
 * Vehicles in the liquid (liquidCars, 2026-12-23): the blood of pzopt.Liquid lands on a car's body, runs down it, drips from it and dries;
 * the rain wets the body, thins and washes the blood, bursts on the roof and drips from the sills. Game thread: who is near, where each
 * car stands and what pulls at the liquid on it, how wet it is, and the game's own record of the blood (BaseVehicle.bloodIntensity, what
 * saves keep and washing lowers). The eight nearest have a film of their own (LiquidCarsGpu); a car that loses it shows the game's blood.
 */
public final class LiquidCars {
   private LiquidCars() {
   }

   static final float LEVEL = Liquid.LEVEL;
   private static final String[] SIDES = {"Front", "Rear", "Left", "Right"};
   private static final int MAX = 48;

   /** A vehicle's liquid; game thread, but for what is noted. */
   static final class Car {
      final BaseVehicle v;
      int slot = -1, gen;            // its film's layer; counts who had it
      volatile int shaped = -1;      // render thread: the gen its body's shape was baked for
      Object mesh;                   // render thread: the mesh that shape was baked from
      volatile LiquidGlassCars.Info glass; // liquidGlass: its windows, once they are known
      volatile long drawn = -100;    // LiquidCarsGpu.frameNo when its water was last drawn
      final LiquidGlass.Pane[] panes = new LiquidGlass.Pane[4];
      float soak, back, run;         // how wet by the rain (0..1), the water's way on it (m)
      double bloodUntil = -1.0;      // its film moves or may take blood till then
      boolean bloody;                // blood may be on it
      long seen;
      final float[] mine = new float[4], last = {-1F, -1F, -1F, -1F}; // of the game's blood on each side: what the film shows; what it was
      final float[] wash = {1F, 1F, 1F, 1F};
      final Vector3f vel = new Vector3f(), acc = new Vector3f();
      float dist;
      boolean moved, rained;
      float rinse = 1F; // what the rain has left of its blood since the game's record was last lowered

      Car(BaseVehicle v) {
         this.v = v;
      }
   }

   /** What the render thread needs of a car this frame. */
   static final class Shot {
      Car car;
      int slot, gen;
      boolean bloody, steps;
      double wx, wy;                 // its origin in the world
      float soak, rain, back, run;
      LiquidGlassCars.Info info;     // liquidGlass: its windows and their tiles
      final int[] glass = {-1, -1, -1, -1};
      final float[] m = new float[LiquidCarsGlsl.VEC * 4];
   }

   static final class Frame {
      final Shot[] shots = new Shot[MAX];
      int n;
      double time;
      float dt, rainNow, rain;
      final float[] sun = new float[4], sky = new float[4];
      final Map<BaseVehicle, Shot> by = new IdentityHashMap<>();

      Frame() {
         for (int i = 0; i < MAX; i++) {
            this.shots[i] = new Shot();
         }
      }
   }

   private static final Map<BaseVehicle, Car> CARS = new IdentityHashMap<>();
   private static final Car[] SLOT = new Car[LiquidCarsGlsl.SLOTS];
   private static final Frame[] FRAMES = new Frame[8];
   private static final ArrayList<Car> NEAR = new ArrayList<>();
   private static final Vector3f T = new Vector3f();
   private static IsoCell cell;
   private static int frameNo, gens;
   private static long lastNs, ns, frames;
   private static double time;
   static Frame now; // game thread: this frame's

   static boolean on() {
      return Config.LIQUID_CARS && Overrides.enabled() && !LiquidGpu.failed && !LiquidCarsGpu.failed && !HdrMac.MAC && !zombie.network.GameServer.server && (Liquid.on() || Config.LIQUID_RAIN > 0);
   }

   /** Liquid moves on a car, or the rain washes one: the film has to be stepped. */
   static boolean busy() {
      if (!on()) {
         return false;
      }
      for (Car c : SLOT) {
         if (steps(c)) {
            return true;
         }
      }
      return false;
   }

   /** Water still drips from a car near by. */
   static boolean drips() {
      if (Config.LIQUID_RAIN < 2 || !on()) {
         return false;
      }
      for (Car c : SLOT) {
         if (c != null && c.soak > 0.05F) {
            return true;
         }
      }
      return false;
   }

   /** Each frame, before the liquid's own (Liquid.frameStart). rain: 0..1, falling as water. */
   static void frame(IsoCell c, float rain) {
      now = null;
      if (c == null || !on()) {
         if (cell != null) {
            reset();
         }
         return;
      }
      long t0 = System.nanoTime();
      if (c != cell) {
         reset();
         cell = c;
      }
      float dt = lastNs == 0L ? 0F : Math.min(0.1F, (t0 - lastNs) * 1e-9F);
      lastNs = t0;
      dt = zombie.GameTime.isGamePaused() ? 0F : dt * Math.min(4F, Math.max(0F, zombie.GameTime.getInstance().getTrueMultiplier()));
      time += dt;
      frameNo++;
      float px = IsoCamera.frameState.camCharacterX, py = IsoCamera.frameState.camCharacterY;
      NEAR.clear();
      for (BaseVehicle v : c.getVehicles()) {
         float d = v == null ? 1e9F : Math.max(Math.abs(v.getX() - px), Math.abs(v.getY() - py));
         if (d > 70F || v.getScript() == null || v.getScript().getExtents() == null || v.getScript().getCenterOfMassOffset() == null || v.jniTransform == null) {
            continue;
         }
         Car car = CARS.get(v);
         if (car == null) {
            CARS.put(v, car = new Car(v));
            IsoGridSquare s = v.getCurrentSquare();
            car.soak = rain > 0F && s != null && s.isOutside() ? Math.min(1F, 0.4F + rain) : 0F; // (it stood in the rain before it was near)
         }
         car.seen = frameNo;
         car.dist = d;
         NEAR.add(car);
         move(car, dt, rain);
      }
      if ((frameNo & 63) == 0) {
         CARS.values().removeIf(x -> {
            if (x.seen == frameNo) {
               return false;
            }
            lose(x);
            return true;
         });
      }
      NEAR.sort((a, b) -> Float.compare(a.dist, b.dist));
      slots();
      Frame f = FRAMES[frameNo & 7];
      if (f == null) {
         f = FRAMES[frameNo & 7] = new Frame();
      }
      f.n = 0;
      f.by.clear();
      f.time = time;
      f.dt = dt;
      f.rainNow = rain;
      f.rain = rain * 0.25F * Config.LIQUID_WASH_PCT / 100F;
      for (int i = 0; i < NEAR.size() && f.n < MAX; i++) {
         Car car = NEAR.get(i);
         if (car.soak > 0.01F || car.slot >= 0) {
            shot(f.shots[f.n++], car, rain);
         }
      }
      for (int i = 0; i < f.n; i++) {
         f.by.put(f.shots[i].car.v, f.shots[i]);
      }
      Liquid.sky(f.sun, f.sky);
      now = f;
      ns += System.nanoTime() - t0;
      frames++;
      zombie.core.SpriteRenderer.instance.drawGeneric(LiquidCarsGpu.begin(f));
   }

   /** The car's motion, its water, and the game's record of its blood. */
   private static void move(Car car, float dt, float rain) {
      BaseVehicle v = car.v;
      IsoGridSquare s = v.getCurrentSquare();
      boolean out = s != null && s.isOutside();
      car.rained = out && rain > 0.01F;
      float wx = car.vel.x, wy = car.vel.y, wz = car.vel.z;
      if (v.getCurrentAbsoluteSpeedKmHour() > 0.5F || car.vel.lengthSquared() > 0F) {
         v.getLinearVelocity(T);
         car.vel.set(T.x, T.z, T.y); // Bullet's y is up
         if (car.vel.lengthSquared() < 0.01F) {
            car.vel.zero();
         }
      }
      if (dt > 0F) {
         float k = Math.min(1F, dt * 8F); // (the wheels' own shaking left out)
         car.acc.x += ((car.vel.x - wx) / dt - car.acc.x) * k;
         car.acc.y += ((car.vel.y - wy) / dt - car.acc.y) * k;
         car.acc.z += ((car.vel.z - wz) / dt - car.acc.z) * k;
         float a = car.acc.length();
         if (a > 9F) {
            car.acc.mul(9F / a);
         }
         float sp = car.vel.length();
         car.moved = sp > 1.5F;
         car.soak = rain > 0.01F && out ? Math.min(1F, car.soak + dt * (0.25F + 0.75F * rain) * rain / 12F) : Math.max(0F, car.soak - dt * (1F + 0.15F * sp) / 150F);
         car.back = (car.back + dt * Math.min(0.5F, Math.max(0F, sp - 4F) * 0.03F)) % 512F;
         car.run = (car.run + dt * (0.06F + 0.22F * rain)) % 512F;
         if (rain > 0.01F && out && car.bloody) {
            washed(car, (float)Math.exp(-dt * rain * 0.012F * Config.LIQUID_WASH_PCT / 100F));
         }
      }
      // washing (ISWashVehicle, a mod) lowers the game's record: as much of the film goes
      for (int i = 0; i < 4; i++) {
         float b = v.getBloodIntensity(SIDES[i]);
         if (car.last[i] > 0F && b < car.last[i] - 0.004F) {
            float k = b / car.last[i];
            car.mine[i] = Math.min(b, car.mine[i] * k);
            car.wash[i] *= k;
            car.bloodUntil = Math.max(car.bloodUntil, time + 1.0);
         }
         car.last[i] = b;
      }
   }

   /** The rain has taken that much of the blood: our share of the game's record goes with it, in steps (it counts in hundredths). */
   private static void washed(Car car, float k) {
      car.rinse *= k;
      if (car.rinse > 0.88F) {
         return;
      }
      for (int i = 0; i < 4; i++) {
         if (car.mine[i] > 0F) {
            float b = car.v.getBloodIntensity(SIDES[i]), other = Math.max(0F, b - car.mine[i]), m = car.mine[i] * car.rinse; // the game's own blood stays
            car.mine[i] = m < 0.015F ? 0F : m;
            car.v.setBloodIntensity(SIDES[i], other + car.mine[i] + 0.001F);
            car.last[i] = car.v.getBloodIntensity(SIDES[i]);
         }
      }
      car.rinse = 1F;
   }

   /** Its film moves, dries or is washed now. */
   private static boolean steps(Car c) {
      return c != null && c.slot >= 0 && c.bloody && (c.bloodUntil > time || c.rained);
   }

   private static void slots() {
      int k = 0;
      for (Car car : NEAR) { // the nearest within 24 squares; a bloody one keeps its film to 40
         if (car.slot >= 0 && car.dist < (car.bloody ? 60F : 34F)) {
            continue;
         }
         if (car.slot >= 0) {
            lose(car);
         }
         if (car.dist > 24F) {
            continue;
         }
         int free = -1;
         Car far = null;
         for (int i = 0; i < SLOT.length; i++) {
            Car o = SLOT[i];
            if (o == null) {
               free = i;
               break;
            }
            if (o.dist > car.dist + 4F && (far == null || o.dist + (o.bloody ? 0F : 100F) > far.dist + (far.bloody ? 0F : 100F))) {
               far = o;
            }
         }
         if (free < 0 && far != null && (!far.bloody || far.dist > 24F)) {
            free = far.slot;
            lose(far);
         }
         if (free >= 0) {
            SLOT[free] = car;
            car.slot = free;
            car.gen = ++gens;
            if (++k >= 2) { // (a body is baked when it is drawn: not all in one frame)
               break;
            }
         }
      }
   }

   /** Its film goes to another car: what was on it is the game's blood again. */
   private static void lose(Car car) {
      LiquidGlass.lost(car);
      if (car.slot >= 0) {
         SLOT[car.slot] = null;
         car.slot = -1;
         car.shaped = -1;
         car.bloody = false;
         car.bloodUntil = -1.0;
         boolean had = false;
         for (int i = 0; i < 4; i++) {
            had |= car.mine[i] > 0F;
            car.mine[i] = 0F;
         }
         if (had) {
            car.v.doBloodOverlay();
         }
      }
   }

   static void reset() {
      for (Car c : SLOT) {
         if (c != null) {
            lose(c);
         }
      }
      CARS.clear();
      NEAR.clear();
      cell = null;
      lastNs = 0L;
   }

   /** Texels a metre: the five charts, two rows of them, fill the layer. */
   static float scale(float[] m) {
      float l = m[17] - m[15], w = 2F * m[7], h = m[16] - m[11];
      return Math.min(64F, Math.min((LiquidCarsGlsl.W - 2) / (l + w), (LiquidCarsGlsl.H - 2) / (w + 2F * h)));
   }

   private static void shot(Shot s, Car car, float rain) {
      BaseVehicle v = car.v;
      s.car = car;
      s.info = null;
      java.util.Arrays.fill(s.glass, -1);
      s.slot = car.slot;
      s.gen = car.gen;
      s.bloody = car.bloody;
      s.steps = steps(car);
      s.soak = car.soak;
      s.back = car.back;
      s.run = car.run;
      IsoGridSquare sq = v.getCurrentSquare();
      boolean out = sq != null && sq.isOutside();
      s.rain = out ? rain : 0F;
      float[] m = s.m;
      Transform x = v.getWorldTransform(BaseVehicle.allocTransform());
      // the frame's axes in the world (east, south, up): G is Bullet's own frame with its x turned round (CarGlass); joml: a column first
      float[] ax = {-x.basis.m00, -x.basis.m02, -x.basis.m01, x.basis.m10, x.basis.m12, x.basis.m11, x.basis.m20, x.basis.m22, x.basis.m21};
      BaseVehicle.releaseTransform(x);
      s.wx = (double)v.jniTransform.origin.x + WorldSimulation.instance.offsetX;
      s.wy = (double)v.jniTransform.origin.z + WorldSimulation.instance.offsetY;
      fill(m, car.slot, ax, v.getScript().getExtents(), v.getScript().getCenterOfMassOffset(), v.jniTransform.origin.y, (float)Math.floor(v.getZ() + 0.05F) * LEVEL, car.vel, car.acc, car.moved, out);
      // front, behind, the x side, the other (G's x is the car's right)
      m[32] = car.wash[0];
      m[33] = car.wash[1];
      m[34] = car.wash[3];
      m[35] = car.wash[2];
      java.util.Arrays.fill(car.wash, 1F);
   }

   /** LiquidCarsGlsl.CARS' nine vectors. ax: the frame's axes in the world; e, com: the script's body; height: the frame's origin, floor: the ground under it (m). */
   static void fill(float[] m, int slot, float[] ax, Vector3f e, Vector3f com, float height, float floor, Vector3f vel, Vector3f acc, boolean moved, boolean out) {
      m[2] = height;
      m[3] = slot;
      for (int i = 0; i < 3; i++) {
         m[4 + i * 4] = ax[i * 3];
         m[5 + i * 4] = ax[i * 3 + 1];
         m[6 + i * 4] = ax[i * 3 + 2];
      }
      m[7] = e.x * 0.5F + 0.14F + Math.abs(com.x);
      m[11] = com.y - e.y * 0.5F - 0.35F;
      m[15] = com.z - e.z * 0.5F - 0.2F;
      m[16] = com.y + e.y * 0.5F + 0.22F;
      m[17] = com.z + e.z * 0.5F + 0.2F;
      m[18] = scale(m);
      m[19] = floor - height;
      m[20] = vel.x;
      m[21] = vel.y;
      m[22] = vel.z;
      m[23] = com.y - e.y * 0.5F - 0.05F;
      float gx = -acc.x / 9.81F, gy = -acc.y / 9.81F, gz = -1F - acc.z / 9.81F, ux = Air.windX - vel.x, uy = Air.windY - vel.y, uz = -vel.z;
      for (int i = 0; i < 3; i++) {
         m[24 + i] = gx * ax[i * 3] + gy * ax[i * 3 + 1] + gz * ax[i * 3 + 2];
         m[28 + i] = ux * ax[i * 3] + uy * ax[i * 3 + 1] + uz * ax[i * 3 + 2];
      }
      m[27] = moved ? 1F : 0F;
      m[31] = out ? 1F : 0F;
   }

   /** A wound at (x, y): the cars within reach take blood from now on. */
   static void near(float x, float y) {
      if (!on()) {
         return;
      }
      for (Car c : SLOT) {
         if (c != null && Math.abs(c.v.getX() - x) < 9F && Math.abs(c.v.getY() - y) < 9F) {
            c.bloodUntil = Math.max(c.bloodUntil, time + Config.LIQUID_DRY_S * 2F + 30F);
            c.bloody = true;
         }
      }
   }

   /** Is this one's blood a film of its own? */
   static boolean has(BaseVehicle v) {
      Car c = CARS.get(v);
      return c != null && c.slot >= 0 && c.shaped == c.gen && on();
   }

   /** Liquid.stain: that much of a side's blood is the film's to show. */
   static void add(BaseVehicle v, String side, float more) {
      Car c = CARS.get(v);
      for (int i = 0; c != null && i < 4; i++) {
         if (SIDES[i].equals(side)) {
            c.mine[i] = Math.min(1F, c.mine[i] + more);
         }
      }
   }

   /** BaseVehicle.doBloodOverlay: a side's blood without what the film shows. */
   public static float shown(BaseVehicle v, String side) {
      float b = v.getBloodIntensity(side);
      Car c = CARS.isEmpty() || Thread.currentThread() != zombie.GameWindow.gameThread ? null : CARS.get(v);
      for (int i = 0; c != null && c.slot >= 0 && i < 4; i++) {
         if (SIDES[i].equals(side)) {
            return Math.max(0F, b - c.mine[i]);
         }
      }
      return b;
   }

   private static zombie.characters.IsoGameCharacter lastRam;
   private static long lastRamNs;

   /** BaseVehicle.hitCharacter: somebody was hit by it: blood at the place, towards the car, which drives on into it. */
   public static void rammed(BaseVehicle v, zombie.characters.IsoGameCharacter chr, float speed) {
      if (!Config.LIQUID_CARS || !Liquid.on() || !on() || speed < 4F || chr == null || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return;
      }
      long t = System.nanoTime();
      if (chr == lastRam && t - lastRamNs < 400_000_000L) {
         return;
      }
      lastRam = chr;
      lastRamNs = t;
      v.getLinearVelocity(T);
      float dx = v.getX() - chr.getX(), dy = v.getY() - chr.getY(), l = Math.max(0.1F, (float)Math.hypot(dx, dy)), k = Math.min(4F, 1F + speed * 0.15F);
      Liquid.giblet(chr.getX(), chr.getY(), chr.getZ() + 0.35F, dx / l * k, dy / l * k);
      if (speed > 9F) {
         Liquid.giblet(chr.getX(), chr.getY(), chr.getZ() + 0.3F, dx / l * k * 0.6F - dy / l, dy / l * k * 0.6F + dx / l);
      }
   }

   static String describe() {
      int films = 0, wet = 0, bloody = 0;
      for (Car c : CARS.values()) {
         films += c.slot >= 0 ? 1 : 0;
         wet += c.soak > 0.01F ? 1 : 0;
         bloody += c.bloody ? 1 : 0;
      }
      return String.format(java.util.Locale.ROOT, "cars: %d known, %d films, %d wet, %d near blood, game thread %.1f us a frame; %s", CARS.size(), films, wet, bloody, frames == 0 ? 0.0 : ns / 1e3 / frames, LiquidCarsGpu.describe());
   }
}
