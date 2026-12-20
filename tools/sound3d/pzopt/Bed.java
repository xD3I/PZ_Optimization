package pzopt;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Random;

/**
 * Offline rig for the headphone stage: the game's own FMOD and banks, the shipped {@link FmodCore} and {@link EarStage}, the mix written to a wav file.
 * No game, no sound card. Same format as the game (5.1, 32 kHz), the limiter with stereo input at the master's head like AudioLimiter.
 * <pre>java -cp ... pzopt.Bed out.wav stock|3d scenario [args]   (working dir = the game's)</pre>
 */
public final class Bed {
   private static final ValueLayout.OfLong P = ValueLayout.JAVA_LONG;
   private static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
   private static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;
   static final double STEP = 1024 / 32000.0; // one update = one block

   final FmodCore f;
   final long studio, core, master;
   final ArrayList<Long> banks = new ArrayList<>();
   final boolean ears;
   final boolean realtime;
   EarStage stage;
   private final MemorySegment out = Arena.global().allocate(64, 8);
   private final MethodHandle update, create, start, stop, releaseInst, set3d, getEvent, listener, load, setParam, busOf, setVolume;

   private static final class Ev {
      long inst, group, pan, up, channel;
      SoundEngine.Voice voice;
      float x, y, z;
   }

   Bed(String wav, boolean ears, boolean realtime, String earFile) throws Throwable {
      boolean mac = System.getProperty("os.name").startsWith("Mac");
      Path n = Path.of(mac ? "." : "natives").toAbsolutePath().normalize();
      System.load(n.resolve(mac ? "libfmod.dylib" : "libfmod.so").toString());
      System.load(n.resolve(mac ? "libfmodstudio.dylib" : "libfmodstudio.so").toString());
      this.f = new FmodCore(null, null); // as in the game: the libraries that are loaded
      this.ears = ears;
      this.realtime = realtime;
      var A = ValueLayout.ADDRESS;
      if (realtime && !Boolean.getBoolean("smallStack")) {
         System.out.println("room on Studio's stack: " + FmodCore.roomForJava(n.resolve(mac ? "libfmod.dylib" : "libfmod.so")));
      }
      ck("create", (int) this.f.s("FMOD_Studio_System_Create", A, I).invokeExact(this.out, 0x20309));
      this.studio = this.out.get(P, 0);
      ck("core", (int) this.f.s("FMOD_Studio_System_GetCoreSystem", P, A).invokeExact(this.studio, this.out));
      this.core = this.out.get(P, 0);
      ck("output", (int) this.f.c("FMOD_System_SetOutput", P, I).invokeExact(this.core, realtime ? 3 : 5)); // wav writer: in real time or as fast as it goes
      ck("format", (int) this.f.c("FMOD_System_SetSoftwareFormat", P, I, I, I).invokeExact(this.core, 32000, 6, 0));
      MemorySegment to = Arena.global().allocateFrom(wav);
      ck("init", (int) this.f.s("FMOD_Studio_System_Initialize", P, I, I, I, A).invokeExact(this.studio, 1024, realtime ? 0 : 4, 0x20300, to));
      if (realtime && ears && !Boolean.getBoolean("unguarded")) {
         this.f.guard(this.studio, true);
      }
      MethodHandle bank = this.f.s("FMOD_Studio_System_LoadBankFile", P, A, I, A);
      for (String b : new String[]{"ZomboidSound.strings", "ZomboidMusic", "ZomboidSound", "ZomboidSoundMP"}) {
         ck(b, (int) bank.invokeExact(this.studio, Arena.global().allocateFrom("media/sound/banks/" + b + ".bank"), 0, this.out));
         this.banks.add(this.out.get(P, 0));
      }
      this.update = this.f.s("FMOD_Studio_System_Update", P);
      this.create = this.f.s("FMOD_Studio_EventDescription_CreateInstance", P, A);
      this.start = this.f.s("FMOD_Studio_EventInstance_Start", P);
      this.stop = this.f.s("FMOD_Studio_EventInstance_Stop", P, I);
      this.releaseInst = this.f.s("FMOD_Studio_EventInstance_Release", P);
      this.set3d = this.f.s("FMOD_Studio_EventInstance_Set3DAttributes", P, A);
      this.getEvent = this.f.s("FMOD_Studio_System_GetEvent", P, A, A);
      this.load = this.f.s("FMOD_Studio_EventDescription_LoadSampleData", P);
      this.listener = this.f.s("FMOD_Studio_System_SetListenerAttributes", P, I, A, A);
      this.setParam = this.f.s("FMOD_Studio_EventInstance_SetParameterByName", P, A, F, I);
      this.setVolume = this.f.s("FMOD_Studio_EventInstance_SetVolume", P, F);
      this.busOf = this.f.s("FMOD_Studio_System_GetBus", P, A, A);
      this.f.system = this.core;
      float q = -0.70710678F;
      MemorySegment l = attributes(0, 0, 0, q, q);
      ck("listener", (int) this.listener.invokeExact(this.studio, 0, l, MemorySegment.NULL));
      ck("master", (int) this.f.c("FMOD_System_GetMasterChannelGroup", P, A).invokeExact(this.core, this.out));
      this.master = this.out.get(P, 0);
      long limiter = this.f.dsp(FmodCore.LIMITER);
      this.f.format(limiter, 2, 3);
      this.f.set(limiter, 0, 50.0F);
      this.f.set(limiter, 1, -2.0F);
      this.f.set(limiter, 2, 0.0F);
      this.f.add(this.master, FmodCore.HEAD, limiter);
      this.tick(5);
      if (ears) {
         ArrayList<Long> under = new ArrayList<>();
         for (long b : this.banks) {
            for (long bus : this.f.buses(b)) {
               if (this.f.path(bus).startsWith("bus:/InGame/") && !under.contains(bus)) {
                  under.add(bus);
               }
            }
         }
         this.stage = new EarStage(this.f, this.bus("bus:/InGame"), under.stream().mapToLong(Long::longValue).toArray());
         for (int i = 0; i < 100 && !this.stage.ready(); i++) {
            this.tick(1);
            if (realtime) Thread.sleep(5);
         }
         this.stage.build(Files.readAllBytes(Path.of(earFile)));
         this.stage.on(true);
         this.tick(4);
      }
   }

   long bus(String path) throws Throwable {
      ck(path, (int) this.busOf.invokeExact(this.studio, Arena.global().allocateFrom(path), this.out));
      return this.out.get(P, 0);
   }

   private static MemorySegment attributes(float x, float y, float z, float fx, float fy) {
      MemorySegment a = Arena.ofAuto().allocate(48, 8);
      a.set(F, 0, x);
      a.set(F, 4, y);
      a.set(F, 8, z);
      a.set(F, 24, fx);
      a.set(F, 28, fy);
      a.set(F, 44, 1.0F);
      return a;
   }

   static void ck(String what, int r) {
      if (r != 0) {
         throw new IllegalStateException(what + ": FMOD " + r);
      }
   }

   void tick(int n) throws Throwable {
      for (int i = 0; i < n; i++) {
         ck("update", (int) this.update.invokeExact(this.studio));
         this.blocks++;
      }
   }

   long blocks;
   private final HashMap<String, Long> descriptions = new HashMap<>();

   Ev play(String event, float x, float y, float z, float volume) throws Throwable {
      Long d = this.descriptions.get(event);
      if (d == null) {
         ck(event, (int) this.getEvent.invokeExact(this.studio, Arena.global().allocateFrom(event), this.out));
         d = this.out.get(P, 0);
         int l = (int) this.load.invokeExact(d.longValue());
         ck("flush", (int) this.f.s("FMOD_Studio_System_FlushSampleLoading", P).invokeExact(this.studio));
         this.descriptions.put(event, d);
      }
      ck("instance", (int) this.create.invokeExact(d.longValue(), this.out));
      Ev e = new Ev();
      e.inst = this.out.get(P, 0);
      this.move(e, x, y, z);
      int v = (int) this.setVolume.invokeExact(e.inst, volume);
      int p = (int) this.setParam.invokeExact(e.inst, Arena.ofAuto().allocateFrom("Occlusion"), Float.parseFloat(System.getProperty("occlusion", "0")), 1);
      if (this.engine != null) {
         e.voice = this.engine.starting(e.inst, x, y, z / 3, 0.5F);
         ck("flush", (int) this.f.s("FMOD_Studio_System_FlushCommands", P).invokeExact(this.studio));
         this.engine.look(this.clock());
      } else if (this.ears && !this.realtime) {
         ck("flush", (int) this.f.s("FMOD_Studio_System_FlushCommands", P).invokeExact(this.studio)); // the group is there: attached before the first sample
         this.attach(e);
      }
      ck("start", (int) this.start.invokeExact(e.inst));
      if (Boolean.getBoolean("noise")) {
         ck("flush", (int) this.f.s("FMOD_Studio_System_FlushCommands", P).invokeExact(this.studio));
         this.hiss(e);
      }
      return e;
   }

   private long noise;

   /** Noise into the event's own channel group, in front of its panner: a known broad sound through the game's real path. */
   private void hiss(Ev e) throws Throwable {
      if (!Boolean.getBoolean("noise")) {
         return;
      }
      this.makeNoise();
      long g = this.f.groupOfEvent(e.inst);
      ck("noise", (int) this.f.c("FMOD_System_PlaySound", P, P, P, I, ValueLayout.ADDRESS).invokeExact(this.core, this.noise, g, 0, this.out));
      e.channel = this.out.get(P, 0);
   }

   private void makeNoise() throws Throwable {
      if (this.noise == 0L) {
         Random r = new Random(1);
         MemorySegment pcm = Arena.global().allocate(64000 * 4L, 8);
         for (int i = 0; i < 64000; i++) pcm.set(F, i * 4L, Boolean.getBoolean("tone") ? (float) (0.25 * Math.sin(2 * Math.PI * 440 * i / 32000)) : (float) (r.nextGaussian() * 0.25));
         MethodHandle make = this.f.c("FMOD_System_CreateSound", P, ValueLayout.ADDRESS, I, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
         for (int size = 160; size < 260 && this.noise == 0L; size += 4) { // the structure's size is the version's
            MemorySegment x = Arena.global().allocate(400, 8);
            x.set(I, 0, size);
            x.set(I, 4, 64000 * 4);
            x.set(I, 12, 1);
            x.set(I, 16, 32000);
            x.set(I, 20, 5);
            if ((int) make.invokeExact(this.core, pcm, 0x800 | 0x1000 | 2, x, this.out) == 0) this.noise = this.out.get(P, 0);
         }
      }
   }

   boolean attach(Ev e) {
      if (e.group != 0L) {
         return true;
      }
      e.group = this.f.groupOfEvent(e.inst);
      if (e.group != 0L) {
         e.pan = this.stage.event(e.group, false);
         this.raise(e);
      }
      return e.group != 0L;
   }

   SoundEngine engine; // scenes: the whole engine on a house built by hand (tests/pzopt/SoundHouse.java)

   long clock() throws Throwable {
      return (long) (this.now() * 1e9) + 1;
   }

   private void engine(boolean walls, float reverb) throws Throwable {
      this.engine = new SoundEngine(this.f, this.stage, this.f.groupOfBus(this.sfx()), walls, 1, reverb);
      this.engine.beforeStart = !this.realtime;
      for (SoundMap.Cells[] row : SoundHouse.world) {
         for (SoundMap.Cells c : row) {
            this.engine.chunks.add(c);
         }
      }
   }

   private long sfx() throws Throwable {
      long b = this.bus("bus:/InGame/Sfx");
      this.f.lock(b, true);
      this.tick(6);
      return b;
   }

   /** One event of a scene; x, y, z (storeys). */
   Ev sound(String event, float x, float y, float z, float volume) throws Throwable {
      Ev e = this.play(event, x, y, z * 3, volume);
      return e;
   }

   void move(Ev e, float x, float y, float z) throws Throwable {
      e.x = x;
      e.y = y;
      e.z = z;
      SoundEngine.Voice v = e.voice;
      if (v != null) { // as Sound3D.moved does it
         v.x = x;
         v.y = y;
         v.z = z / 3;
      }
      MemorySegment at = v == null ? attributes(x, y, z, 1, 0) : attributes(x + v.offX, y + v.offY, z + v.offZ, 1, 0);
      ck("set3d", (int) this.set3d.invokeExact(e.inst, at));
      this.raise(e);
   }

   private void raise(Ev e) {
      if (this.stage != null && e.pan != 0L && this.engine == null) {
         float el = (float) Math.toDegrees(Math.atan2(e.z, Math.hypot(e.x, e.y)));
         if (e.up == 0L && el > 1) {
            e.up = this.stage.lifter(e.group, e.pan);
         }
         if (e.up != 0L) {
            this.stage.height(e.up, e.pan, el);
         }
      }
   }

   /** azimuth clockwise from up the screen, height in degrees, distance. */
   void aim(Ev e, double az, double el, double dist) throws Throwable {
      this.aim(e, az, el, dist, 0, 0);
   }

   void aim(Ev e, double az, double el, double dist, float ex, float ey) throws Throwable {
      double a = Math.toRadians(az), b = Math.toRadians(el), h = 0.70710678, c = Math.cos(b) * dist;
      // up the screen = (-1,-1), to the right = (1,-1)
      this.move(e, ex + (float) (c * h * (-Math.cos(a) + Math.sin(a))), ey + (float) (c * h * (-Math.cos(a) - Math.sin(a))), (float) (Math.sin(b) * dist));
   }

   void end(Ev e, boolean now) throws Throwable {
      if (e.channel != 0L) {
         int c = (int) this.f.c("FMOD_Channel_Stop", P).invokeExact(e.channel);
      }
      if (e.voice != null) e.voice.dead = true;
      int a = (int) this.stop.invokeExact(e.inst, now ? 1 : 0), b = (int) this.releaseInst.invokeExact(e.inst);
   }

   void close() throws Throwable {
      ck("release", (int) this.f.s("FMOD_Studio_System_Release", P).invokeExact(this.studio));
   }

   /** Seconds of sound mixed so far (flushing commands mixes too, so counting updates does not do). */
   double now() throws Throwable {
      ck("clock", (int) this.f.c("FMOD_ChannelGroup_GetDSPClock", P, ValueLayout.ADDRESS, ValueLayout.ADDRESS).invokeExact(this.master, this.out, MemorySegment.NULL));
      return this.out.get(P, 0) / 32000.0;
   }

   private void chain(String title, Ev e) {
      StringBuilder s = new StringBuilder(title);
      for (long g = this.f.groupOfEvent(e.inst); g != 0L && g != this.master; g = this.f.parent(g)) {
         s.append(" |");
         for (int i = this.f.size(g) - 1; i >= 0; i--) {
            long d = this.f.dspAt(g, i);
            s.append(' ').append(this.f.type(d)).append(':').append(this.f.channels(d));
            if (this.f.type(d) == FmodCore.PAN) for (int q : new int[]{20, 14, 15, 16, 17, 21, 3, 2}) s.append(q == 20 ? "(" : ",").append(q == 20 || q == 14 ? this.f.getInt(d, q) : this.f.getFloat(d, q));
            if (d == e.up) s.append("up").append(this.f.getFloat(d, FmodCore.PAN_HEIGHT));
            if (d == e.pan) s.append("pan").append(this.f.getInt(d, FmodCore.PAN_SPEAKERS)).append('/').append(this.f.getFloat(d, FmodCore.PAN_MIN_EXTENT));
         }
      }
      System.out.println(s);
   }

   static double cpu() {
      return java.lang.ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos() / 1e9;
   }

   public static void main(String[] a) throws Throwable {
      boolean ears = a[1].startsWith("3d");
      String file = System.getProperty("ears", "media/pzopt/sound3d/ears-kemar.bin");
      Bed b = new Bed(a[0], ears, a[2].equals("race") || a[2].equals("storm"), file);
      long from = b.blocks;
      StringBuilder marks = new StringBuilder();
      switch (a[2]) {
         case "points" -> { // points <event> <seconds> <distance> az:el ...
            double sec = Double.parseDouble(a[4]), dist = Double.parseDouble(a[5]);
            for (int i = 6; i < a.length; i++) {
               String[] p = a[i].split(":");
               Ev e = b.play(a[3], 5, 5, 0, Float.parseFloat(System.getProperty("volume", "1")));
               b.aim(e, Double.parseDouble(p[0]), Double.parseDouble(p[1]), p.length > 2 ? Double.parseDouble(p[2]) : dist);
               marks.append(String.format(Locale.ROOT, "%s %.3f%n", a[i], b.now()));
               b.tick((int) (sec / STEP));
               b.end(e, true);
               b.tick((int) (Double.parseDouble(System.getProperty("gap", "0.4")) / STEP));
            }
         }
         case "circle" -> { // circle <event> <seconds a turn> <distance> <height deg> [every seconds: started again and again]
            double turn = Double.parseDouble(a[4]), dist = Double.parseDouble(a[5]), el = Double.parseDouble(a[6]), every = a.length > 7 ? Double.parseDouble(a[7]) : 0;
            Ev e = null;
            double born = -1e9;
            int n = (int) (turn / STEP);
            for (int k = 0; k < n; k++) {
               if (e == null || every > 0 && (k * STEP - born) >= every) {
                  if (e != null) b.end(e, false);
                  e = b.play(a[3], 5, 5, 0, Float.parseFloat(System.getProperty("volume", "1")));
                  born = k * STEP;
               }
               b.aim(e, 360.0 * k / n, el, dist);
               b.tick(1);
            }
            b.end(e, false);
            b.tick(20);
         }
         case "crowd" -> crowd(b, Integer.parseInt(a[3]), Double.parseDouble(a[4]));
         case "demo" -> demo(b, a[3].split(","), a[4].split(","), Double.parseDouble(a[5])); // demo <events> <every s> <distance>
         case "race" -> race(b);
         case "storm" -> storm(b, Double.parseDouble(a[3]), Integer.parseInt(a[4])); // storm <seconds> <starts a second>
         case "verb" -> verb(b);
         case "house" -> house(b, a[3], Double.parseDouble(a[4]), java.util.Arrays.copyOfRange(a, 5, a.length)); // house <event> <seconds> lx,ly,lz:sx,sy,sz[:o|c|g] ...
         case "chain" -> { // chain <event> ...: the units between the event's panner and the head of bus:/InGame, right after the attaching and later
            for (int i = 3; i < a.length; i++) {
               Ev e = b.play(a[i], -4, 0, 3, 1);
               b.chain(a[i] + " at the start", e);
               b.tick(20);
               b.chain("  after 20 updates", e);
               b.end(e, true);
               b.tick(5);
            }
         }
         default -> throw new IllegalArgumentException(a[2]);
      }
      String err = b.f.errors();
      double blocksBefore = from * STEP;
      b.close();
      Files.writeString(Path.of(a[0] + ".txt"), "start " + blocksBefore + "\n" + marks);
      System.out.printf(Locale.ROOT, "%s %s: %.1f s of sound, FMOD errors %s%s%n", a[1], a[2], (b.blocks - from) * STEP, err, b.stage == null ? "" : ", " + b.stage.groups + " buses, " + b.stage.taps + " taps");
   }

   /** Listener and sound at places in and round the house; o: the doorway, c: its door shut, w: no doorway. Prints what the engine makes of it. */
   private static void house(Bed b, String event, double sec, String[] places) throws Throwable {
      StringBuilder marks = new StringBuilder();
      for (String s : places) {
         String[] p = s.split(":");
         SoundHouse.house(SoundMap.WALL_LIGHT, p.length < 3 || p[2].equals("o") ? SoundMap.DOORWAY : p[2].equals("c") ? SoundMap.DOOR_WOOD : SoundMap.WALL_LIGHT);
         float[] l = floats(p[0]), x = floats(p[1]);
         if (b.engine == null && b.ears) {
            b.engine(true, Float.parseFloat(System.getProperty("reverb", "1")));
         } else if (b.ears) {
            for (SoundMap.Cells[] row : SoundHouse.world) for (SoundMap.Cells c : row) b.engine.chunks.add(c);
         }
         b.ear(l[0], l[1], l[2]);
         if (b.engine != null) {
            if (p.length > 3) b.engine.on(p[3].equals("on")); // :off / :on, the game's turn of devSound3dAlternate
            b.engine.listen(l);
            for (int i = 0; i < 40; i++) {
               b.engine.round(b.clock());
               b.tick(1);
            }
         }
         Ev e = b.sound(event, x[0], x[1], x[2], 1);
         marks.append(String.format(Locale.ROOT, "%s %.3f%n", s, b.now()));
         for (int i = 0; i < sec / STEP; i++) {
            b.tick(1);
            if (b.engine != null) {
               b.engine.look(b.clock());
               b.engine.round(b.clock());
            }
         }
         if (b.engine != null) {
            System.out.println(s + "  " + b.engine.tell(e.inst));
            if (Boolean.getBoolean("chain")) b.chain("  ", e);
         }
         b.end(e, true);
         b.tick(30);
         if (b.engine != null) b.engine.round(b.clock());
      }
      if (b.engine != null) System.out.println(b.engine.report());
      Files.writeString(Path.of(System.getProperty("marks", "/tmp/s3d/house.txt")), marks);
   }

   static float[] floats(String s) {
      String[] p = s.split(",");
      float[] r = new float[p.length];
      for (int i = 0; i < r.length; i++) r[i] = Float.parseFloat(p[i]);
      return r;
   }

   void ear(float x, float y, float z) throws Throwable {
      float q = -0.70710678F;
      ck("listener", (int) this.listener.invokeExact(this.studio, 0, attributes(x, y, z * 3, q, q), MemorySegment.NULL));
   }

   /** The listening file: for each sound a circle at ear height, then (the first two) one 45 degrees up, then an arc from the front over the head to behind. */
   private static void demo(Bed b, String[] events, String[] every, double dist) throws Throwable {
      for (int part = 0; part < 3; part++) {
         for (int s = 0; s < events.length; s++) {
            double sec = part == 2 ? 10 : 16, wait = Double.parseDouble(every[s]);
            System.out.printf(Locale.ROOT, "%5.1f s  %s  %s%n", b.now(), part == 0 ? "circle at ear height, clockwise from up the screen" : part == 1 ? "circle 45 degrees up" : "arc: front, overhead, behind", events[s]);
            ArrayList<Ev> alive = new ArrayList<>();
            for (int k = 0, next = 0; k * STEP < sec; k++) {
               if (k >= next) {
                  alive.add(b.play(events[s], 5, 5, 0, 1));
                  next += (int) (wait / STEP);
               }
               double t = k * STEP / sec;
               for (Ev e : alive) {
                  if (part < 2) b.aim(e, 360 * t, part == 1 ? 45 : 0, dist);
                  else b.aim(e, t < .5 ? 0 : 180, t < .5 ? 180 * t : 180 - 180 * t, dist);
               }
               while (alive.size() > 3) b.end(alive.remove(0), false);
               b.tick(1);
            }
            for (Ev e : alive) b.end(e, false);
            b.tick(40);
         }
      }
   }

   /** SFXREVERB's own level at several decay times, for noise that goes on: harness/sound3d/verb.py. */
   private static void verb(Bed b) throws Throwable {
      long g = b.f.newGroup("verb", b.master), v = b.f.dsp(FmodCore.SFXREVERB);
      b.f.add(g, FmodCore.HEAD, v);
      int wide = Integer.getInteger("wide", 0);
      if (wide > 0) {
         b.f.format(v, wide, wide == 2 ? 3 : wide == 12 ? 8 : 6);
      }
      StringBuilder marks = new StringBuilder();
      b.makeNoise();
      ck("play", (int) b.f.c("FMOD_System_PlaySound", P, P, P, I, ValueLayout.ADDRESS).invokeExact(b.core, b.noise, g, 0, b.out));
      for (float[] s : new float[][]{{0, 0, 0}, {1, .2F, 55}, {1, .5F, 55}, {1, 1, 55}, {1, 2, 55}, {1, 4, 55}, {1, .5F, 0}, {1, .5F, 100}, {1, 1.2F, 30}}) {
         b.f.set(v, 11, s[0] == 0 ? -80.0F : 0.0F);
         b.f.set(v, 12, s[0] == 0 ? 0.0F : -80.0F);
         b.f.set(v, 0, s[1] * 1000 + 100 * (1 - s[0]));
         b.f.set(v, 10, s[2]);
         b.f.set(v, 4, 60.0F);
         b.f.set(v, 9, 8000.0F);
         marks.append(String.format(Locale.ROOT, "%.0f/%.1f/%.0f %.3f%n", s[0], s[1], s[2], b.now()));
         b.tick((int) (6 / STEP));
      }
      Files.writeString(Path.of(System.getProperty("marks", "/tmp/s3d/verb.txt")), marks);
   }

   static final String[] ZOO = {"event:/Zombie/Voice/Male", "event:/Meta/HouseAlarm"};

   /** A horde and more: n events alive at once, coming and going and walking about. */
   private static void crowd(Bed b, int n, double seconds) throws Throwable {
      String[] kinds = System.getProperty("events").split(",");
      Random r = new Random(5);
      ArrayList<Ev> alive = new ArrayList<>();
      ArrayList<double[]> at = new ArrayList<>();
      double c0 = 0;
      long mine = 0, worst = 0, count = 0;
      if (b.ears && Boolean.getBoolean("engine")) {
         SoundHouse.house(SoundMap.WALL_LIGHT, SoundMap.DOORWAY);
         b.engine(!"false".equals(System.getProperty("walls")), Float.parseFloat(System.getProperty("reverb", "1")));
      }
      float ex = b.engine == null ? 0 : 22.5F, ey = b.engine == null ? 0 : 23.5F;
      b.ear(ex, ey, 0);
      int blocks = (int) (seconds / STEP), warm = (int) (3 / STEP);
      for (int k = 0; k < blocks + warm; k++) {
         if (k == warm) {
            c0 = cpu();
         }
         while (alive.size() < n) {
            alive.add(b.play(kinds[r.nextInt(kinds.length)], ex + 3, ey + 3, 0, 1));
            at.add(new double[]{r.nextDouble() * 360, r.nextInt(4) == 0 ? 25 : 0, 2 + 25 * r.nextDouble(), (r.nextDouble() - .5) * 40, 1 + r.nextDouble() * 4});
         }
         for (int i = alive.size() - 1; i >= 0; i--) {
            double[] p = at.get(i);
            p[0] += p[3] * STEP;
            p[4] -= STEP;
            b.aim(alive.get(i), p[0], p[1], p[2], ex, ey);
            if (p[4] < 0) {
               b.end(alive.remove(i), false);
               at.remove(i);
            }
         }
         if (b.engine != null) {
            long t = b.clock(), t0 = System.nanoTime();
            b.engine.listen(new float[]{ex, ey + k % 20 * 0.1F, 0});
            b.engine.look(t);
            b.engine.round(t);
            t0 = System.nanoTime() - t0;
            if (k >= warm) {
               mine += t0;
               worst = Math.max(worst, t0);
               count++;
            }
         }
         b.tick(1);
      }
      System.out.printf(Locale.ROOT, "crowd of %d: %.2f %% of a core for FMOD and this rig%n", n, 100 * (cpu() - c0 - mine / 1e9) / seconds);
      if (b.engine != null) {
         System.out.printf(Locale.ROOT, "  the engine's round %.2f ms mean, %.2f worst%n  %s%n", mine / 1e6 / count, worst / 1e6, b.engine.report());
      }
   }

   /**
    * What can go wrong with native handles: Studio on its own thread, the mixer in real time, a game thread at 60 Hz that starts, moves, stops (at once, with a
    * fade, not at all), forgets to say so, and the engine on its own thread as Sound3D runs it, switching over every three seconds, the world
    * changing every seven. With MALLOC_PERTURB_ and MALLOC_MMAP_THRESHOLD_ a touch of something freed is a crash.
    */
   private static void storm(Bed b, double seconds, int rate) throws Throwable {
      String[] kinds = System.getProperty("events").split(",");
      Random r = new Random(Long.getLong("seed", 11));
      SoundHouse.house(SoundMap.WALL_LIGHT, SoundMap.DOORWAY);
      Thread meter = null;
      if (System.getProperty("meter") != null) {
         FmodCore f = new FmodCore(null, null);
         f.system = b.core;
         meter = MixMeter.start(f, b.master, Path.of(System.getProperty("meter")));
      }
      if (b.ears) {
         b.engine(true, 1);
      }
      SoundEngine e = b.engine;
      FmodCore mine = new FmodCore(null, null); // the game thread's own scratch memory
      mine.system = b.core;
      boolean[] halt = {false};
      Throwable[] bad = {null};
      long[] told = {0, 0};
      Thread w = new Thread(() -> {
         try {
            long next = System.nanoTime(), turn = next, world = next;
            boolean on = true;
            while (!halt[0]) {
               long t = System.nanoTime();
               boolean waiting = e.look(t);
               if (t >= next) {
                  if (t - turn > Long.getLong("turnMs", 3000) * 1_000_000L && !Boolean.getBoolean("steady")) {
                     turn = t;
                     e.on(on = !on);
                  }
                  if (t - world > 7_000_000_000L) {
                     world = t;
                     e.forget();
                     for (SoundMap.Cells[] row : SoundHouse.world) for (SoundMap.Cells c : row) e.chunks.add(c);
                  }
                  e.round(t);
                  told[0]++;
                  told[1] = Math.max(told[1], System.nanoTime() - t);
                  next = t + 20_000_000L;
               }
               Thread.sleep(waiting ? 2 : 4);
            }
         } catch (Throwable t) {
            bad[0] = t;
         }
      });
      if (e != null) {
         e.listen(new float[]{22.5F, 23.5F, 0});
         w.setDaemon(true);
         w.start();
      }
      MethodHandle at = mine.s("FMOD_Studio_EventInstance_Set3DAttributes", P, ValueLayout.ADDRESS);
      ArrayList<Ev> alive = new ArrayList<>();
      ArrayList<Double> until = new ArrayList<>();
      long t0 = System.nanoTime(), started = 0, same = 0, forgot = 0;
      double due = 0;
      for (int k = 0; (System.nanoTime() - t0) / 1e9 < seconds && bad[0] == null; k++) {
         double now = (System.nanoTime() - t0) / 1e9;
         for (due += rate / 60.0; due >= 1 && alive.size() < 300; due--) {
            String kind = kinds[r.nextInt(kinds.length)];
            Long d = b.descriptions.get(kind);
            if (d == null) {
               b.end(b.play(kind, 30, 30, 0, 1), true);
               d = b.descriptions.get(kind);
            }
            ck("instance", (int) b.create.invokeExact(d.longValue(), b.out));
            Ev v = new Ev();
            v.inst = b.out.get(P, 0);
            float x = 10 + r.nextFloat() * 25, y = 10 + r.nextFloat() * 25, z = r.nextInt(3);
            int moved = (int) b.set3d.invokeExact(v.inst, attributes(x, y, z * 3, 1, 0));
            if (e != null) {
               v.voice = e.starting(v.inst, x, y, z, 0.5F);
            }
            ck("start", (int) b.start.invokeExact(v.inst));
            v.x = x;
            v.y = y;
            v.z = z;
            started++;
            if (r.nextInt(8) == 0) { // ends inside the tick it started in
               b.end(v, r.nextBoolean());
               same++;
            } else {
               alive.add(v);
               until.add(now + r.nextDouble() * r.nextDouble() * 6);
            }
         }
         for (int i = alive.size() - 1; i >= 0; i--) {
            Ev v = alive.get(i);
            if (now > until.get(i)) {
               if (r.nextInt(6) == 0) { // nobody tells the engine
                  v.voice = null;
                  forgot++;
               }
               b.end(v, r.nextInt(3) == 0);
               alive.remove(i);
               until.remove(i);
            } else {
               SoundEngine.Voice o = v.voice;
               v.x += (r.nextFloat() - .5F) * .2F;
               if (o != null) {
                  o.x = v.x;
               }
               int moved = (int) b.set3d.invokeExact(v.inst, attributes(v.x + (o == null ? 0 : o.offX), v.y + (o == null ? 0 : o.offY), v.z * 3 + (o == null ? 0 : o.offZ), 1, 0));
            }
         }
         b.tick(1);
         Thread.sleep(16);
         if (k % 600 == 599 && e != null) {
            System.out.printf(Locale.ROOT, "%4.0f s: %d started (%d within a tick, %d never told), %d alive; %s%n", now, started, same, forgot, alive.size(), e.report());
         }
      }
      for (Ev v : alive) b.end(v, true);
      b.tick(4);
      Thread.sleep(3000);
      b.tick(4);
      Thread.sleep(500);
      halt[0] = true;
      if (e != null) {
         w.join();
         System.out.printf(Locale.ROOT, "%d started (%d within a tick, %d never told), %d rounds, worst %.2f ms, %d updates of Studio under the lock, %s%n", started, same, forgot, told[0], told[1] / 1e6,
               FmodCore.updates(), e.report());
      }
      if (meter != null) {
         MixMeter.stop = true;
         meter.join();
      }
      if (bad[0] != null) {
         throw bad[0];
      }
   }

   /**
    * Studio on its own thread and the mixer in real time, as in the game: every start gets an equaliser at -60 dB as soon as its channel group is there.
    * What is heard of it in the wav came through before: harness/sound3d/race.py counts. Sleeping {@code poll} microseconds between two looks.
    */
   private static void race(Bed b) throws Throwable {
      ArrayList<Double> ms = new ArrayList<>();
      int n = 150;
      long poll = Long.getLong("poll", 500);
      StringBuilder at = new StringBuilder();
      for (int i = 0; i < n; i++) {
         at.append(b.now()).append('\n');
         Ev e = b.play(System.getProperty("event", "event:/Object/Door/Open"), 2, -1, 0, 1);
         b.tick(1);
         long t0 = System.nanoTime();
         while (!b.attach(e) && System.nanoTime() - t0 < 500_000_000L) {
            Thread.sleep(poll / 1000, (int) (poll % 1000) * 1000);
         }
         long eq = b.f.dsp(FmodCore.THREE_EQ);
         for (int k = 0; k < 3; k++) b.f.set(eq, k, Float.parseFloat(System.getProperty("gain", "-60")));
         b.f.add(e.group, FmodCore.HEAD, eq);
         ms.add((System.nanoTime() - t0) / 1e6);
         Thread.sleep(237 + i % 31);
         b.end(e, true);
         b.tick(1);
         Thread.sleep(100);
      }
      Files.writeString(Path.of(System.getProperty("marks", "/tmp/s3d/race.txt")), at);
      ms.sort(null);
      System.out.printf(Locale.ROOT, "attached after %.1f ms (median), %.1f (90 %%), %.1f (worst)%n", ms.get(n / 2), ms.get(n * 9 / 10), ms.get(n - 1));
   }
}
