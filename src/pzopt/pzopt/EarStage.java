package pzopt;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * Headphones for {@link Sound3D}, out of FMOD's own parts. FMOD's panner keeps its distance curves and sizes but aims at twelve virtual speakers (7.1.4)
 * instead of six; the buses of the world's sounds carry twelve channels up to the head of {@code bus:/InGame}; there every speaker goes through the pair
 * of measured ear filters of its direction (FMOD's convolution effect) and the sum enters the master bus where the six channels did, as plain left and
 * right. So nothing is panned twice: after the filters no panner comes, and the fold to stereo (AudioLimiter) passes left and right through. Music and
 * the interface are on other buses ({@code bus:/Music}, {@code bus:/Game}) and never get here. The limiter stays last.
 * <p>FMOD's 7.1.4 panner does not look at the height itself: a second one behind it, which pans nothing, lifts the ground speakers to the ceiling
 * ({@link #height}); only events above the listener get it.
 */
final class EarStage {
   private static final int SPEAKERS = 12, SUB = 3;
   /**
    * Degrees a sound is wide at the least. Most events ask for 30, but container, car door and stove sounds for 180: half the circle, so nobody could hear
    * where they are. Their size still widens them close by.
    */
   private static final float TRIM = 1.122F; // +1 dB, in the connection (the convolution's own wet level changed nothing); noise through the game's events, below the limiter: without it 1.1 to 3.9 dB under stock all round (zombie voice, door, alarm)
   private static final float NARROW = 30.0F;
   /** Squares a sound is big at the most: doors and containers say 9, so two squares away they came from everywhere. Explosions (30) stay as they are. */
   private static final float SMALL = 3.0F, HUGE = 20.0F;

   private final FmodCore f;
   private final long inGameBus;
   private final long[] buses;
   private final ArrayList<long[]> widened = new ArrayList<>(); // {dsp, channels, speaker mode} of the buses' units as Studio made them
   private final HashSet<Long> known = new HashSet<>(); // the buses' channel groups
   private final long[] inputs = new long[SPEAKERS], outputs = new long[SPEAKERS]; // connections of the convolutions
   private long dry; // bus:/InGame -> the master bus as the game has it
   private boolean on, built;
   int rate, taps, groups;

   EarStage(FmodCore f, long inGameBus, long[] buses) {
      this.f = f;
      this.inGameBus = inGameBus;
      this.buses = buses;
      f.lock(inGameBus, true); // locked: Studio keeps the channel groups, so they are widened once and for all
      for (long b : buses) {
         f.lock(b, true);
      }
   }

   /** True once Studio has made every bus's channel group (a few updates after the locking). */
   boolean ready() {
      if (this.f.groupOfBus(this.inGameBus) == 0L) {
         return false;
      }
      for (long b : this.buses) {
         if (this.f.groupOfBus(b) == 0L) {
            return false;
         }
      }
      return true;
   }

   /** {@code ears}: a file of harness/sound3d/ears.py. The network is made silent; {@link #on} opens it. */
   void build(byte[] ears) {
      ByteBuffer b = ByteBuffer.wrap(ears).order(ByteOrder.LITTLE_ENDIAN);
      if (b.getLong() != 0x00315352_41455A50L || b.getInt(12) != SPEAKERS - 1) { // "PZEARS1\0"
         throw new IllegalStateException("not an ear filter file");
      }
      this.rate = b.getInt(8);
      this.taps = b.getInt(16);
      long group = this.f.groupOfBus(this.inGameBus), above = this.f.parent(group);
      long head = this.f.dspAt(group, FmodCore.HEAD), tail = this.f.dspAt(above, FmodCore.TAIL); // the tail: the master bus's own limiter and compressor still work on it
      if (this.f.outputs(head) != 1) {
         throw new IllegalStateException("bus:/InGame has " + this.f.outputs(head) + " outputs, not one");
      }
      this.dry = this.f.output(head, 0);
      int at = 20;
      for (int s = 0; s < SPEAKERS; s++) {
         if (s == SUB) {
            continue;
         }
         MemorySegment ir = Arena.global().allocate(2 + this.taps * 4L, 8); // 16 bit: the number of channels, then left, right, left ...
         ir.set(ValueLayout.JAVA_SHORT, 0, (short) 2);
         for (int i = 0; i < this.taps * 2; i++, at += 2) {
            ir.set(ValueLayout.JAVA_SHORT, 2 + i * 2L, b.getShort(at));
         }
         long c = this.f.dsp(FmodCore.CONVOLUTION);
         this.f.data(c, 0, ir);
         this.f.set(c, 2, -80.0F); // nothing of the dry signal
         this.inputs[s] = this.f.connect(c, head);
         this.outputs[s] = this.f.connect(tail, c);
         if (this.inputs[s] == 0L || this.outputs[s] == 0L) {
            throw new IllegalStateException("the convolution could not be connected: " + this.f.errors());
         }
         this.matrix(s, false);
      }
      this.built = true;
   }

   private void matrix(int s, boolean open) {
      try (Arena a = Arena.ofConfined()) {
         MemorySegment m = a.allocate(SPEAKERS * 4L, 8); // one output: this speaker's channel
         m.set(ValueLayout.JAVA_FLOAT, s * 4L, open ? TRIM : 0.0F);
         this.f.matrix(this.inputs[s], m, 1, SPEAKERS);
      }
   }

   /** Over to the ears and back; FMOD ramps the connections, no click. */
   void on(boolean want) {
      if (!this.built || want == this.on) {
         return;
      }
      this.f.hold(); // the formats of every bus's units change: not while the mixer is inside one
      try {
         this.turn(want);
      } finally {
         this.f.letGo();
      }
   }

   private void turn(boolean want) {
      this.on = want;
      if (want) {
         this.known.add(this.f.groupOfBus(this.inGameBus));
         for (long bus : this.buses) {
            this.known.add(this.f.groupOfBus(bus));
         }
         this.groups = this.known.size();
         for (long g : this.known) {
            int n = this.f.size(g);
            for (int i = 0; i < n; i++) {
               long d = this.f.dspAt(g, i);
               int c = this.f.channels(d);
               if (c > 0 && c < SPEAKERS) {
                  this.widened.add(new long[]{d, c, this.f.speakerMode(d)});
                  this.wide(d);
               }
            }
         }
      } else {
         for (long[] w : this.widened) {
            this.f.format(w[0], (int) w[1], (int) w[2]);
         }
         this.widened.clear();
      }
      for (int s = 0; s < SPEAKERS; s++) {
         if (s != SUB) {
            this.matrix(s, want);
         }
      }
      this.f.mix(this.dry, want ? 0.0F : 1.0F);
   }

   boolean on() {
      return this.on;
   }

   private void widen(long group) {
      int n = group == 0L ? 0 : this.f.size(group);
      for (int i = 0; i < n; i++) {
         this.carry(this.f.dspAt(group, i));
      }
   }

   /** A unit fixed at fewer channels passes all twelve. */
   private void wide(long d) {
      int c = d == 0L ? 0 : this.f.channels(d);
      if (c > 0 && c < SPEAKERS) {
         this.f.format(d, SPEAKERS, FmodCore.MODE_7POINT1POINT4);
      }
   }

   /** An event's units: the eight speakers on the ground, all twelve behind a lifter; with the stage off 5.1 again. */
   private void carry(long d) {
      int c = d == 0L ? 0 : this.f.channels(d), want = !this.on ? 6 : this.up ? SPEAKERS : 8;
      if (c != 0 && c != want && (this.on || c >= 8)) {
         this.f.format(d, want, !this.on ? FmodCore.MODE_5POINT1 : this.up ? FmodCore.MODE_7POINT1POINT4 : FmodCore.MODE_7POINT1);
      }
   }

   private boolean up;

   /**
    * An event's own channel group: its panner aims at the eight speakers on the ground (a third less work than all twelve), what comes behind it
    * carries them up to the event's bus. The panner, or 0 for an
    * event without one of its own: gunshots place their layers one by one (nested events, there only once they play), so those are asked again.
    */
   long event(long group, boolean lifted) {
      return this.event(group, lifted, null);
   }

   /** {@code nested}: the groups inside the event that are done; they end on their own, so each is touched once, when it is new. */
   long event(long group, boolean lifted, long[] nested) {
      this.up = lifted;
      long pan = this.aim(group, true, nested);
      for (long g = this.f.parent(group), n = 0; g != 0L && !this.known.contains(g) && n < 4; g = this.f.parent(g), n++) { // Studio's own group between event and bus
         this.widen(g);
      }
      return pan;
   }

   private long aim(long group, boolean top, long[] nested) {
      long pan = 0L;
      int n = this.f.size(group);
      for (int i = 0; i < n; i++) { // 0 = the output end
         long d = this.f.dspAt(group, i);
         if (d == 0L) {
            continue;
         }
         if (this.f.type(d) == FmodCore.PAN) {
            if (this.f.getFloat(d, FmodCore.PAN_BLEND) == 0.0F) {
               continue; // a lifter
            }
            this.f.set(d, FmodCore.PAN_SPEAKERS, this.on ? FmodCore.MODE_7POINT1 : 0);
            if (this.on && this.f.getFloat(d, FmodCore.PAN_MIN_EXTENT) > NARROW) {
               this.f.set(d, FmodCore.PAN_MIN_EXTENT, NARROW);
            }
            if (this.on) {
               float size = this.f.getFloat(d, FmodCore.PAN_SOUND_SIZE);
               if (size > SMALL && size < HUGE) {
                  this.f.set(d, FmodCore.PAN_SOUND_SIZE, SMALL);
               }
            }
            pan = pan == 0L ? d : pan;
         } else if (pan == 0L) {
            this.carry(d);
         }
      }
      if (pan == 0L) {
         for (int i = this.f.groups(group) - 1; i >= 0; i--) {
            long g = this.f.groupAt(group, i);
            if (g != 0L && fresh(g, nested)) {
               this.aim(g, false, nested);
            }
         }
      }
      return top ? pan : 0L;
   }

   private static boolean fresh(long g, long[] nested) {
      for (int i = 0; nested != null && i < nested.length; i++) {
         if (nested[i] == g) {
            return false;
         }
         if (nested[i] == 0L) {
            nested[i] = g;
            return true;
         }
      }
      return true;
   }

   /** The unit that lifts an event: put right behind its panner. */
   long lifter(long group, long pan) {
      int n = this.f.size(group);
      for (int i = 0; i < n; i++) {
         if (this.f.dspAt(group, i) == pan) {
            long up = this.f.dsp(FmodCore.PAN);
            this.f.set(up, FmodCore.PAN_MODE, 2); // surround
            this.f.set(up, FmodCore.PAN_SPEAKERS, FmodCore.MODE_7POINT1POINT4);
            this.f.set(up, FmodCore.PAN_BLEND, 0.0F); // pans nothing itself
            if (this.f.add(group, i, up)) {
               this.event(group, true);
               return up;
            }
            this.f.release(up);
            return 0L;
         }
      }
      return 0L;
   }

   /** Beyond 45 degrees up the sound also gets wider, until straight overhead all four ceiling speakers play it alike. */
   void height(long lifter, long pan, float degrees) {
      this.f.set(lifter, FmodCore.PAN_HEIGHT, lift(degrees));
      if (degrees > 45.0F || this.f.getFloat(pan, FmodCore.PAN_MIN_EXTENT) > NARROW) {
         this.f.set(pan, FmodCore.PAN_MIN_EXTENT, this.on ? width(degrees) : NARROW);
      }
   }

   static float width(float degrees) {
      return NARROW + (360.0F - NARROW) * Math.max(0.0F, Math.min(1.0F, (degrees - 45.0F) / 45.0F));
   }

   /** Studio itself moves the least width of a few events (the house alarm goes back to 174 degrees): from afar such a one is a point. */
   void narrow(long pan, float distance) {
      if (!this.on) {
         return;
      }
      if (this.f.getFloat(pan, FmodCore.PAN_SOUND_SIZE) < HUGE && distance > 8 && this.f.getFloat(pan, FmodCore.PAN_MIN_EXTENT) > 170.0F && this.f.getFloat(pan, FmodCore.PAN_MIN_EXTENT) < 180.5F) {
         this.f.set(pan, FmodCore.PAN_EXTENT_MODE, 2);
      }
   }

   static long panner(FmodCore f, long group) {
      int n = f.size(group);
      for (int i = 0; i < n; i++) {
         long d = f.dspAt(group, i);
         if (d != 0L && f.type(d) == FmodCore.PAN) {
            return d;
         }
      }
      return 0L;
   }

   static int index(FmodCore f, long group, long dsp) {
      int n = f.size(group);
      for (int i = 0; i < n; i++) {
         if (f.dspAt(group, i) == dsp) {
            return i;
         }
      }
      return -2;
   }

   /** How far up the ceiling speakers (at 45 degrees) a sound at this height goes. Below the listener 7.1.4 has none: level. */
   static float lift(float degrees) {
      return Math.max(0.0F, Math.min(1.0F, degrees / 45.0F));
   }
}
