package pzopt;

/**
 * {@code ragdollStairs}, the maths: what a body falling on a flight of stairs needs besides the game's ragdoll. The library already has steps to bump on (twelve
 * treads and risers over the three squares of a flight), but a body without a shot's impulse sinks together where it stands, its friction (1.5) holds it on the first
 * step, and one that lies across the flight never falls asleep, so the game waits for it for ever. Hence: a push down the flight for lost footing, higher up the body
 * the stronger; less friction while the body tumbles, a share of its own for every fall; muscles that do not let go before the body has stopped; more damping
 * once it has; and limbs that slid in from the open side of the flight are put out again (its steps are hollow).
 *
 * <p>Pure arithmetic, no game class: tools/ragdollrig/Stairs runs it against the library offline. Bodies: 11 x (position, quaternion xyzw) in Bullet space
 * (metres, y up, x and z the map's x and y). The game side is {@link RagdollTension}.
 */
public final class RagdollStairs {
   public static final int PARTS = RagdollMuscles.PARTS;
   /** A level's height, a flight's length (the treads cover all of it but the last 2.5 cm) and one step, in metres. */
   public static final float LEVEL = 2.44949F, RUN = 2.975F, TREAD = 0.25F, RISE = 0.2041F, FIRST = 0.152F;
   /** Share of the whole mass, by RagdollBodyPart. */
   static final float[] MASS = {0.1481F, 0.3111F, 0.0823F, 0.11125F, 0.0643F, 0.11125F, 0.0643F, 0.03075F, 0.02295F, 0.03075F, 0.02295F};
   /** Speed an impulse of 1 gives a mass share of 1 in the library, m/s (measured). */
   static final float SPEED_PER_IMPULSE = 0.0085F;

   /** Tunables; the defaults are the shipped ones. */
   public static float lost = 1.1F;                    // m/s down the flight at shoulder height for lost footing
   public static float blow = 0.35F;                   // m/s more, or less, when the blow came from upstairs, or from below
   public static float aside = 0.25F;                  // m/s to the side a blow from the side gives
   public static float slickLow = 0.6F, slickHigh = 1.3F; // friction of a tumbling body (1.5 in the game)
   public static float tone = 0.6F;                    // s since the hit the muscles stay at while the body tumbles
   public static float moving = 0.5F;                  // m/s from which a body tumbles
   public static float out = 25F;                      // m/s2 on a limb inside the steps, to the side it came from
   public static float settleSpeed = 0.3F, settleAfter = 1.2F; // m/s, s: from then on the body is calmed down until the library puts it to sleep

   /** Seconds between two looks at the speed: a body 72 km off the origin moves in steps of 8 mm. */
   private static final float WINDOW = 0.0995F;
   private static final int[] WATCH = {0, 1, 2, 4, 6};

   /** What the library's body dynamics should be. */
   public static final int STOCK = 0, SLICK = 1, SETTLE = 2;

   private RagdollStairs() {
   }

   /** One flight: climbing north (towards -z) or west (towards -x). {@code side} = the smaller edge across it, {@code foot} = where it begins, {@code floor} = the height it begins at. */
   public record Flight(boolean north, float side, float foot, float floor) {
      /** Metres up the flight; below 0 = before the first step, from {@link #RUN} on = upstairs. */
      public float up(float x, float z) {
         return this.foot - (this.north ? z : x);
      }

      public float across(float x, float z) {
         return (this.north ? x : z) - this.side;
      }

      /** Top of the step under a point, metres; NaN beside the flight. */
      public float surface(float x, float z) {
         float u = this.up(x, z), a = this.across(x, z);
         return u < 0F || u >= RUN + 0.025F || a < 0F || a > 1F ? Float.NaN : this.floor + FIRST + RISE * Math.min(11, (int)(u / TREAD));
      }
   }

   /** The flight a stairs square belongs to, {@code index} 0 = its bottom square, 1 = middle, 2 = top; {@code x}, {@code y} in the library's own coordinates. */
   public static Flight flight(boolean north, int index, float x, float y, int level) {
      return new Flight(north, north ? x : y, (north ? y : x) + index + 0.975F, level * LEVEL);
   }

   /** The head is less than this over the ground in a lying body, as in the game (0.4 of a level), metres. */
   private static final float LYING = 0.4F * LEVEL;

   /** Whether a body on the flight lies, by the height of its head over the step below it: the game measures from the character's own height, so one lying up the steps stood for ever. */
   public static boolean lies(Flight f, float headX, float headY, float headZ) {
      return headY <= f.surface(headX, headZ) + LYING; // NaN beside the flight: no
   }

   /** One ragdoll's memory. */
   public static final class State {
      public Flight flight;
      /** The last flight it was on: at its foot the head may still lie on the steps, and beside it an arm under them. */
      public Flight last;
      /** It has been on a flight: muscles and settling are this class's until it is released. */
      public boolean stairs;
      /** What the body dynamics are now, and the friction of this fall. */
      public int dynamics = STOCK;
      public float friction = 1F;
      /** Fastest of pelvis, chest, head and shins over the last tenth of a second, m/s. */
      public float speed;
      /** Seconds it has hardly moved, seconds since it started. */
      public float still, age;
      boolean started;
      private float window = -1F;
      private final float[] from = new float[WATCH.length * 3];
   }

   /**
    * Before a physics step of a ragdoll that has been on a flight. The library cuts the parts' speeds whenever it is read, so the bodies come from the read
    * of this step and the impulses go on after it; {@code dt} is the time since the last such read.
    *
    * @param hit a shot or an explosion has put its own impulse on the body: no lost footing on top
    * @param hx hz the unit direction of the blow that felled it, 0 0 = none
    * @param dice two numbers 0..1, the same for all steps of one fall
    * @param impulse 33 floats, cleared here: an impulse at the centre of every body
    * @return whether {@code impulse} holds anything; {@link State#dynamics} is what the library's body dynamics should be now
    */
   public static boolean step(State s, float[] b, float dt, boolean hit, float hx, float hz, float[] dice, float[] impulse) {
      java.util.Arrays.fill(impulse, 0F);
      boolean any = false;
      Flight f = s.flight;
      if (!s.started) {
         s.started = true;
         s.friction = slickLow + (slickHigh - slickLow) * dice[0];
         s.dynamics = f == null ? STOCK : SLICK;
         if (f != null && !hit) {
            lostFooting(f, b, hx, hz, 0.8F + 0.4F * dice[1], impulse);
            any = true;
         }
      }
      s.age += dt;
      if (s.window < 0F) {
         s.window = 0F;
         watch(s, b);
      } else if ((s.window += dt) >= WINDOW) {
         s.speed = speed(s, b) / s.window;
         watch(s, b);
         s.still = s.speed < settleSpeed ? s.still + s.window : 0F;
         s.window = 0F;
         s.dynamics = s.still >= settleAfter ? SETTLE : f != null && s.speed > moving ? SLICK : s.speed > moving || s.dynamics != SETTLE ? STOCK : SETTLE;
      }
      Flight near = f != null ? f : s.last;
      return near != null && putOut(near, b, dt, impulse) || any;
   }

   /** The feet stay, the rest goes: every body part is moved down the flight, the higher above the pelvis' step the faster. */
   static void lostFooting(Flight f, float[] b, float hx, float hz, float share, float[] impulse) {
      float up = f.north() ? -hz : -hx, side = f.north() ? hx : hz; // the blow, up the flight and across it
      float down = (lost - blow * up) * share, across = aside * side * share;
      float ground = f.surface(b[0], b[2]);
      if (Float.isNaN(ground)) {
         ground = b[1] - 0.95F;
      }
      for (int p = 0; p < PARTS; p++) {
         float h = Math.max(0F, Math.min(1.2F, (b[p * 7 + 1] - ground) / 1.4F)), m = MASS[p] / SPEED_PER_IMPULSE;
         impulse[p * 3 + (f.north() ? 2 : 0)] += down * h * m;
         impulse[p * 3 + (f.north() ? 0 : 2)] += across * h * m;
      }
   }

   /** A body part under the steps is pushed to the nearer side of the flight. */
   static boolean putOut(Flight f, float[] b, float dt, float[] impulse) {
      boolean any = false;
      for (int p = 0; p < PARTS; p++) {
         float x = b[p * 7], z = b[p * 7 + 2], top = f.surface(x, z);
         if (!(b[p * 7 + 1] < top - 0.06F) || b[p * 7 + 1] < f.floor() - 0.5F) {
            continue;
         }
         impulse[p * 3 + (f.north() ? 0 : 2)] += (f.across(x, z) < 0.5F ? -out : out) * dt * MASS[p] / SPEED_PER_IMPULSE;
         any = true;
      }
      return any;
   }

   private static void watch(State s, float[] b) {
      for (int i = 0; i < WATCH.length; i++) {
         System.arraycopy(b, WATCH[i] * 7, s.from, i * 3, 3);
      }
   }

   private static float speed(State s, float[] b) {
      float most = 0F;
      for (int i = 0; i < WATCH.length; i++) {
         float dx = b[WATCH[i] * 7] - s.from[i * 3], dy = b[WATCH[i] * 7 + 1] - s.from[i * 3 + 1], dz = b[WATCH[i] * 7 + 2] - s.from[i * 3 + 2];
         most = Math.max(most, dx * dx + dy * dy + dz * dz);
      }
      return (float)Math.sqrt(most);
   }

   /** The library's body dynamics for {@link State#dynamics}, as Bullet.setRagdollBodyDynamics takes them; null = the game's own. */
   public static float[] dynamics(State s) { // all parts, linear and angular damping, deactivation time, sleeping speeds, friction, rolling friction
      return switch (s.dynamics) {
         case SLICK -> new float[] {PARTS, 0.05F, 0.85F, 0.8F, 1.6F, 2.5F, s.friction, 0.5F};
         case SETTLE -> new float[] {PARTS, 0.4F, 0.95F, 0.3F, 3F, 6F, 1.5F, 0.5F};
         default -> null;
      };
   }
}
