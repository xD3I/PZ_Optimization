package pzopt;

import java.util.ArrayList;
import java.util.Arrays;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.math.PZMath;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.LightingJNI;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.vehicles.BaseVehicle;

/**
 * Calm zombies as rows ({@code calmZombies}, x3d-row 2026-12-26; behaviour change, off by default, single player, one player).
 *
 * <p>A zombie that nobody sees, that has no target, no 3D model and stands idle or wanders is updated by stock every 16th
 * frame, yet a dozen loops visit it on every frame (the scheduler's classification and buckets, the player's line of sight,
 * the cull pass, the vocals, the draw walk, renderlast, the group sweep), each reading a few fields of an object that is in
 * no near cache. Here such a zombie leaves those loops: it stays in the cell's lists, on its square and in every container
 * (mods, the map, combat and vehicles find a valid object), but its position and its next update time go into the packed
 * rows below, and the loops walk {@link #act}, the objects that are not calm.
 *
 * <p>The rows are walked once a frame by the frame workers ({@link #poll}, riding on the player's line-of-sight batch): a
 * row whose update is due, whose square the player could see (the lighting engine's bit, asked when the engine published a
 * new pass), that is within {@link #NEAR} squares of the player or of a moving vehicle, or that a sound reaches, wakes. A
 * hook in the setters an outside event goes through ({@link #touch}: target, spotted, hit, damage, fire, state change, path,
 * vehicle contact, fall, grapple) wakes it too. A woken zombie is a full zombie from the start of the next frame, updated on
 * that very frame, with the time it stood still added to its timers ({@code IsoZombie.pzoptCalmOut}).
 *
 * <p>An idle zombie is updated about once a second (it waits 13-50 s between two walks), a walking one every 16th frame, as
 * in stock's lowest tier. Rows and {@code act} change only on the game thread, in {@link #frame}, {@link #enter} and
 * {@link #sync}, when no batch is out; a worker or a setter only writes a row's {@link #wake} byte.
 *
 * <p>With {@code simRateHz} a frame here is a simulation step: the scheduler counts steps, {@link #frame} runs in the head of
 * a step only, and the multiplier and fps it reads are the step's ({@link SimCap#enterStep}). So the every-16th and
 * about-a-second updates count steps, and a due zombie gets the time of the steps since its last update. A due zombie away
 * from the player may be held for a later part of the same step ({@link SimSlice#hold}); it is a full zombie from the step's
 * head on and no row is made of it in that step. What reaches a row on a frame without a step (a setter, a sound) waits in
 * {@link #wake} or in the sound list for the next step. {@link SimInterp} keeps no track of a calm zombie (nobody sees it).
 */
public final class Calm {
   private Calm() {
   }

   public static final boolean ON = Config.CALM_ZOMBIES && Overrides.enabled();
   public static final boolean CENSUS = Config.DEV_CALM_CENSUS;
   private static final int PER_TASK = 128;
   private static final float NEAR = 10.0F;
   private static final int IDLE_MS = 1000;

   // reasons a row wakes
   private static final byte W_DUE = 1, W_NEAR = 2, W_VEHICLE = 3, W_SOUND = 4, W_SEEN = 5, W_TOUCH = 6;
   private static final int W_N = 7;

   /** The loops walk {@link #act} instead of the cell's set this frame. */
   public static boolean view;
   /** The cell's moving objects that are not calm, in no particular order: {@code [0, actN)}. */
   public static IsoMovingObject[] act = new IsoMovingObject[1024];
   public static int actN;
   private static final ArrayList<IsoZombie> frameZombies = new ArrayList<>(1024);
   private static final ArrayList<zombie.characters.animals.IsoAnimal> animals = new ArrayList<>(64); // the animals among act

   // the rows
   private static IsoZombie[] zs = new IsoZombie[4096];
   private static float[] xs = new float[4096], ys = new float[4096];
   private static int[] sx = new int[4096], sy = new int[4096], sz = new int[4096];
   private static int[] due = new int[4096], soundFrom = new int[4096], since = new int[4096];
   private static double[] clockAt = new double[4096];
   private static byte[] wake = new byte[4096];
   private static int n;

   private static int frameNo;
   private static double clock; // the sum of GameTime.getMultiplier() over the frames
   private static float mult = 0.8F;
   private static IsoCell cell;
   private static CellObjectSet source;
   private static final ArrayList<IsoMovingObject> log = new ArrayList<>(); // the set's changes since the last sync, in order
   private static boolean[] logAdd = new boolean[256];
   private static int groupTicks, idleEvery = 128;

   // counters: [0] totals of the window the bench report covers
   public static long frames, rowsTotal, actTotal, enters, polls, visReads, rebuilds, off;
   private static final long[] wakes = new long[W_N];
   private static final java.util.concurrent.atomic.AtomicLongArray WHY = new java.util.concurrent.atomic.AtomicLongArray(16); // census: the first test a zombie failed
   private static final String[] WHY_NAMES = {"calm", "class", "target", "state", "seen", "model", "near", "busy", "hold", "-", "square", "couldsee"};
   private static long whyFrames;

   /** CharDraw's walk: {@link #act} as it is now, for a pool thread (rows and act change only after the walk was taken). */
   public static Iterable<IsoMovingObject> snapshot() {
      final IsoMovingObject[] a = act;
      final int k = actN;
      return () -> new java.util.Iterator<>() {
         int i;
         IsoMovingObject o;

         public boolean hasNext() {
            while (o == null && i < k) o = a[i++]; // read once: an object that leaves meanwhile empties a place at the end
            return o != null;
         }

         public IsoMovingObject next() {
            IsoMovingObject r = o;
            o = null;
            return r;
         }
      };
   }

   // ---- the frame ----

   private static boolean wanted(IsoCell c) {
      if (!ON || !ZombAb.on(ZombAb.CALM) || GameServer.server || GameClient.client || IsoPlayer.numPlayers != 1) {
         return false;
      }
      IsoPlayer p = IsoPlayer.players[0];
      return p != null && !p.isAsleep() && !p.isSeeEveryone() && GameTime.getInstance().getTrueMultiplier() <= 1.0F && !zombie.core.Core.tutorial
         && c.getObjectList() instanceof CellObjectSet && Config.frameWorkersOn();
   }

   /** Game thread, the scheduler's startFrame after the frame count, no batch out: rows that wake become full zombies again. */
   public static void frame(long frameCounter) {
      if (CENSUS) log();
      if (!ON) {
         if (CENSUS) whyFrames++;
         return;
      }
      frameNo = (int)frameCounter;
      IsoCell c = IsoWorld.instance.getCell();
      mult = GameTime.getInstance().getMultiplier();
      clock += mult;
      if (c != cell) {
         clear();
         cell = c;
      }
      boolean want = wanted(c);
      if (!want) {
         off++;
         if (view || n > 0) {
            leave();
         }
         return;
      }
      if (CENSUS) whyFrames++;
      long t0 = ZombTiming.begin();
      if (!view || source != c.getObjectList()) {
         view = true;
         rebuild((CellObjectSet)c.getObjectList());
      } else {
         sync();
      }
      if (!polled && n > 0) {
         prepare();
         FrameBatch.run(tasks(), Calm::poll);
      }
      polled = false;
      for (int r = n - 1; r >= 0; r--) { // from the end: the row moved into r was looked at already
         byte w = wake[r];
         if (w != 0) {
            wakes[w]++;
            out(r, w);
         }
      }
      idleEvery = Math.max(1, Math.min(32, Math.round(GameWindow.averageFPS * IDLE_MS / 16000.0F))) * 16;
      frames++;
      rowsTotal += n;
      actTotal += actN;
      ZombTiming.end(ZombTiming.X1, t0);
   }

   /** Game thread: every row back to a full zombie, the loops back to the cell's set. */
   private static void leave() {
      sync();
      for (int r = n - 1; r >= 0; r--) {
         out(r, W_TOUCH);
      }
      view = false;
      polled = false;
      for (int i = 0; i < actN; i++) {
         act[i].pzoptCalmAt = 0;
      }
      Arrays.fill(act, 0, actN, null);
      actN = 0;
      log.clear();
      frameZombies.clear();
      animals.clear();
   }

   /** The world was left (or another cell came): hold nothing. */
   public static void clear() {
      for (int i = 0; i < actN; i++) {
         if (act[i] != null) act[i].pzoptCalmAt = 0;
      }
      for (int r = 0; r < n; r++) {
         zs[r].pzoptCalmAt = 0;
      }
      Arrays.fill(act, 0, actN, null);
      Arrays.fill(zs, 0, n, null);
      Arrays.fill(wake, (byte)0);
      actN = n = 0;
      view = false;
      polled = false;
      source = null;
      cell = null;
      log.clear();
      frameZombies.clear();
      animals.clear();
   }

   // ---- the set ----

   /** CellObjectSet, game thread: an object came into the set or left it. */
   static void changed(IsoMovingObject o, boolean added) {
      if (!view) {
         return;
      }
      if (log.size() == logAdd.length) {
         logAdd = Arrays.copyOf(logAdd, logAdd.length * 2);
      }
      logAdd[log.size()] = added;
      log.add(o);
   }

   /** Game thread, no batch over the rows out: the set's changes since the last call applied to {@link #act} and the rows. */
   public static void sync() {
      if (!view) {
         return;
      }
      if (!log.isEmpty()) {
         if (pollOut) FrameBatch.join(); // a row moved under the poll would be judged with another row's place
         for (int i = 0; i < log.size(); i++) {
            IsoMovingObject o = log.get(i);
            if (logAdd[i]) {
               if (o.pzoptCalmAt == 0) addAct(o);
            } else {
               drop(o);
            }
         }
         log.clear();
      }
      if (actN + n != source.size()) { // changed without add or remove (an iterator's remove, clear)
         rebuild(source);
      }
   }

   private static void rebuild(CellObjectSet set) {
      rebuilds++;
      source = set;
      log.clear();
      for (int i = 0; i < actN; i++) {
         act[i].pzoptCalmAt = 0;
      }
      Arrays.fill(act, 0, actN, null);
      actN = 0;
      animals.clear();
      for (int r = n - 1; r >= 0; r--) {
         if (!set.contains(zs[r])) drop(zs[r]);
      }
      for (IsoMovingObject o : set) {
         if (o.pzoptCalmAt >= 0) addAct(o);
      }
   }

   private static void addAct(IsoMovingObject o) {
      if (actN == act.length) {
         act = Arrays.copyOf(act, actN * 2);
      }
      act[actN++] = o;
      o.pzoptCalmAt = actN; // index + 1
      if (o instanceof zombie.characters.animals.IsoAnimal a) animals.add(a);
   }

   private static void dropAct(IsoMovingObject o) {
      int i = o.pzoptCalmAt - 1;
      IsoMovingObject last = act[--actN];
      act[actN] = null;
      if (last != o) {
         act[i] = last;
         last.pzoptCalmAt = i + 1;
      }
      o.pzoptCalmAt = 0;
      if (o instanceof zombie.characters.animals.IsoAnimal) animals.remove(o);
   }

   private static void dropRow(int r) {
      zs[r].pzoptCalmAt = 0;
      int k = --n;
      if (r != k) {
         IsoZombie z = zs[k];
         zs[r] = z;
         xs[r] = xs[k];
         ys[r] = ys[k];
         sx[r] = sx[k];
         sy[r] = sy[k];
         sz[r] = sz[k];
         due[r] = due[k];
         soundFrom[r] = soundFrom[k];
         since[r] = since[k];
         clockAt[r] = clockAt[k];
         wake[r] = wake[k];
         z.pzoptCalmAt = -(r + 1);
      }
      zs[k] = null;
      wake[k] = 0;
   }

   private static void drop(IsoMovingObject o) {
      int at = o.pzoptCalmAt;
      if (at > 0) dropAct(o);
      else if (at < 0) dropRow(-at - 1);
   }

   // ---- in and out ----

   /**
    * Any thread, reads only: this zombie may leave the full simulation now. {@code frame} is the scheduler's frame. The tests
    * are ordered by how many zombies they turn away. The zombie's own part is IsoZombie.pzoptCalmBusy.
    */
   public static boolean eligible(IsoZombie z) {
      int why = why(z);
      if (CENSUS) {
         WHY.incrementAndGet(why);
      }
      return why == 0;
   }

   private static int why(IsoZombie z) {
      if (z.getClass() != IsoZombie.class) return 1;
      if (z.target != null) return 2;
      if (z.getAlpha(0) != 0.0F || z.getTargetAlpha(0) != 0.0F) return 4;
      if (z.hasActiveModel()) return 5; // not isSceneCulled: a zombie that never had a model is not marked culled, and stock updates it at its distance's tier
      zombie.ai.State s = z.getCurrentState();
      if (s != zombie.ai.states.ZombieIdleState.instance() && s != zombie.ai.states.WalkTowardState.instance() && s != zombie.ai.states.PathFindState.instance()) return 3;
      IsoPlayer p = IsoPlayer.players[0];
      if (p == null) return 6;
      float dx = z.getX() - p.getX(), dy = z.getY() - p.getY();
      if (dx * dx + dy * dy < (NEAR + 2.0F) * (NEAR + 2.0F)) return 6;
      IsoGridSquare sq = z.getCurrentSquare();
      if (sq == null || sq.chunk == null) return 10;
      if (z.pzoptCalmBusy()) return 7;
      if (sq.lighting[0] instanceof LightingJNI.JNILighting jl && ((jl.pzoptPeekVis() & 4) != 0)) return 11; // could be seen (or to be read again first, -1): only outside the view cone; the poll's test
      if (z.pzoptCalmHold > frameNo) return 8;
      return 0;
   }

   /** Game thread, startFrame after the classification: this zombie, not updated this frame, becomes a row. */
   public static void enter(IsoZombie z) {
      if (z.pzoptCalmAt <= 0) {
         return;
      }
      dropAct(z);
      if (n == zs.length) {
         int k = n * 2;
         zs = Arrays.copyOf(zs, k);
         xs = Arrays.copyOf(xs, k);
         ys = Arrays.copyOf(ys, k);
         sx = Arrays.copyOf(sx, k);
         sy = Arrays.copyOf(sy, k);
         sz = Arrays.copyOf(sz, k);
         due = Arrays.copyOf(due, k);
         soundFrom = Arrays.copyOf(soundFrom, k);
         since = Arrays.copyOf(since, k);
         clockAt = Arrays.copyOf(clockAt, k);
         wake = Arrays.copyOf(wake, k);
      }
      int r = n++;
      IsoGridSquare sq = z.getCurrentSquare();
      zs[r] = z;
      xs[r] = z.getX();
      ys[r] = z.getY();
      sx[r] = sq.x;
      sy[r] = sq.y;
      sz[r] = sq.z;
      int past = Math.floorMod(frameNo - z.getID() - 1, z.getCurrentSimulationLevel().getFrameMod()) + 1; // frames since its last update, in the tier that one ran at
      boolean idle = z.getCurrentState() == zombie.ai.states.ZombieIdleState.instance();
      due[r] = frameNo - Math.floorMod(frameNo - z.getID(), 16) + (idle ? idleEvery : 16);
      since[r] = groupTicks;
      soundFrom[r] = z.pzoptCalmSound;
      clockAt[r] = clock - (double)(past * mult);
      wake[r] = 0;
      z.pzoptCalmAt = -(r + 1);
      enters++;
   }

   private static void out(int r, byte why) {
      IsoZombie z = zs[r];
      float passed = Math.max(0.0F, (float)(clock - (double)mult - clockAt[r])); // up to the frame before this one: its update covers this one
      boolean tick = since[r] != groupTicks;
      dropRow(r);
      addAct(z);
      boolean due = why == W_DUE;
      float covered = due ? 15.0F * mult : 0.0F; // a 1/16 update covers sixteen frames, this one included
      z.pzoptCalmOut(Math.max(0.0F, passed - covered), tick);
      if (due) {
         z.setCurrentSimulationLevel(zombie.UpdateSchedulerSimulationLevel.SIXTEENTH); // SchedulerClassify runs this frame's update in that tier
      } else {
         z.pzoptCalmHold = frameNo + 2;
         z.pzoptCalmNow = frameNo; // updated on this frame, at the full tier
         if (why == W_SOUND) z.pzoptCalmSound = frameNo + 16; // it heard this one: the next look at the sounds after a tier's step
      }
   }

   /** Any thread: something outside its own update reached a calm zombie; it is a full one from the next frame. */
   public static void touch(IsoGameCharacter chr) {
      int at = chr.pzoptCalmAt;
      if (at < 0) {
         wake[-at - 1] = W_TOUCH;
      }
   }

   /** Any thread, the zombie's group test: a group tick passed while it was a row. */
   public static boolean beat(IsoZombie z) {
      if (!z.pzoptCalmBeat) {
         return false;
      }
      z.pzoptCalmBeat = false;
      return true;
   }

   /** ZombieGroupManager.preupdate: the once-a-second tick. */
   public static void groupTick() {
      groupTicks++;
   }

   /** ZombieGroupManager.preupdate: this group is looked at on this frame (every group every 8th frame while zombies are calm). */
   public static boolean groupDue(int i) {
      return !view || (i + frameNo & 7) == 0;
   }

   // ---- the poll ----

   private static boolean polled, pollOut;

   /** Game thread: the batch the poll rode on was joined. */
   public static void landed() {
      pollOut = false;
   }

   private static float px, py;
   private static int lightCounter = -2;
   private static boolean lightNew;
   private static final float[] mx = new float[64], my = new float[64];
   private static int movers;
   private static final Object soundLock = new Object();
   private static int[] sndNew = new int[256], snd = new int[256]; // x, y, radius squared
   private static int sndNewN, sndN;

   /** WorldSoundManager.addSound, any thread: a sound zombies may hear ({@code reach}: its radius times the best hearing). */
   public static void sound(int x, int y, float reach) {
      if (!view) {
         return;
      }
      synchronized (soundLock) {
         if (sndNewN + 3 > sndNew.length) {
            sndNew = Arrays.copyOf(sndNew, sndNew.length * 2);
         }
         sndNew[sndNewN] = x;
         sndNew[sndNewN + 1] = y;
         sndNew[sndNewN + 2] = (int)Math.min(2.0E9F, (reach + 1.0F) * (reach + 1.0F));
         sndNewN += 3;
      }
   }

   /** Game thread: how many poll tasks ride on the batch about to start; 0 when nothing is calm. */
   public static int begin() {
      if (!view || n == 0) {
         return 0;
      }
      prepare();
      polled = pollOut = true;
      return tasks();
   }

   private static int tasks() {
      return (n + PER_TASK - 1) / PER_TASK;
   }

   private static void prepare() {
      polls++;
      IsoPlayer p = IsoPlayer.players[0];
      px = p.getX();
      py = p.getY();
      int c = LightingJNI.getUpdateCounter(0);
      lightNew = c != lightCounter;
      lightCounter = c;
      if ((frameNo & 7) == 0) {
         movers = 0;
         for (BaseVehicle v : cell.getVehicles()) {
            if (movers < mx.length && Math.abs(v.getCurrentSpeedKmHour()) > 4.0F) {
               mx[movers] = v.getX();
               my[movers++] = v.getY();
            }
         }
      }
      synchronized (soundLock) {
         int[] t = snd;
         snd = sndNew;
         sndN = sndNewN;
         sndNew = t;
         sndNewN = 0;
      }
   }

   /** A frame worker: one slice of the rows. */
   public static void poll(int t) {
      int from = t * PER_TASK, to = Math.min(n, from + PER_TASK), next = frameNo + 1;
      int[] sounds = snd;
      int reads = 0;
      final float near = NEAR * NEAR, wide = (NEAR + 8.0F) * (NEAR + 8.0F);
      for (int r = from; r < to; r++) {
         if (wake[r] != 0) {
            continue;
         }
         float x = xs[r], y = ys[r], dx = x - px, dy = y - py;
         byte w = due[r] <= next ? W_DUE : dx * dx + dy * dy < near ? W_NEAR : 0;
         for (int k = 0; w == 0 && k < movers; k++) {
            float ax = x - mx[k], ay = y - my[k];
            if (ax * ax + ay * ay < wide) w = W_VEHICLE;
         }
         if (w == 0 && sndN != 0 && soundFrom[r] <= next) {
            for (int k = 0; k < sndN; k += 3) {
               float ax = x - sounds[k], ay = y - sounds[k + 1];
               if (ax * ax + ay * ay <= sounds[k + 2]) {
                  w = W_SOUND;
                  break;
               }
            }
         }
         if (w == 0 && lightNew) {
            reads++;
            if (LightingJNI.getCouldSee(0, sx[r], sy[r], sz[r] + 32)) w = W_SEEN; // not getSquareLighting: that read takes the square's changed flag, and its floor stays drawn with the old light
         }
         if (w != 0) {
            wake[r] = w;
         }
      }
      if (CENSUS && reads != 0) {
         VIS.add(reads);
      }
   }

   private static final java.util.concurrent.atomic.LongAdder VIS = new java.util.concurrent.atomic.LongAdder();

   // ---- the loops over the cell's zombies ----

   /** SchedulerClassify, game thread, the frame's fill: a zombie that stays a full one this frame. */
   static void beginFrameZombies() {
      frameZombies.clear();
   }

   static void frameZombie(IsoZombie z) {
      frameZombies.add(z);
   }

   /** The frame's full zombies for the per-frame loops over the cell's zombie list, or null: walk the list. */
   public static ArrayList<IsoZombie> zombies() {
      if (!view || frameZombies.isEmpty()) {
         return null;
      }
      return frameZombies;
   }

   /** Game thread: the cell's animals (never calm), or null: walk the cell's set. */
   public static ArrayList<zombie.characters.animals.IsoAnimal> animals() {
      if (!view) {
         return null;
      }
      sync();
      return animals;
   }

   // the animals' line of sight (AnimalLosSnapshot, AnimalLosSkip), game thread, after sync(): where the calm zombies stand
   static int rows() {
      return n;
   }

   /** The rows' places into the given arrays from {@code at} on; the arrays hold {@link #rows} more. */
   static void places(float[] x, float[] y, float[] z, IsoMovingObject[] obj, int at) {
      System.arraycopy(xs, 0, x, at, n);
      System.arraycopy(ys, 0, y, at, n);
      for (int r = 0; r < n; r++) z[at + r] = sz[r];
      if (obj != null) System.arraycopy(zs, 0, obj, at, n);
   }

   /** VirtualZombieManager's look for zombies without a square: the whole list every 64th frame. */
   public static boolean sweepAll() {
      return (frameNo & 63) == 0;
   }

   /** IsoWorld.sceneCullZombies: the list it walks; a zombie of the frame that has left the cell since is taken out first. */
   public static java.util.List<IsoZombie> cullList(java.util.List<IsoZombie> stock) {
      ArrayList<IsoZombie> l = zombies();
      if (l == null) {
         return stock;
      }
      sync();
      int k = 0;
      for (int i = 0; i < l.size(); i++) {
         IsoZombie z = l.get(i);
         if (z.pzoptCalmAt > 0) l.set(k++, z);
      }
      while (l.size() > k) l.remove(l.size() - 1);
      return l;
   }

   /** Is this member of {@link #zombies} still in the cell and a full zombie? */
   public static boolean here(IsoZombie z) {
      return z.pzoptCalmAt > 0;
   }

   /** ZombieVocalsManager, once a 500 ms round: the calm zombies near enough to be among the {@code k} nearest voices. */
   public static void vocals(zombie.characters.ZombieVocalsManager m, int k) {
      if (!view || n == 0) {
         return;
      }
      IsoPlayer p = IsoPlayer.players[0];
      float x = p.getX(), y = p.getY();
      if (near.length < k) {
         near = new float[k];
         nearRow = new int[k];
      }
      int have = 0;
      float worst = 70.0F * 70.0F;
      for (int r = 0; r < n; r++) {
         float dx = xs[r] - x, dy = ys[r] - y, d = dx * dx + dy * dy;
         if (d >= worst) {
            continue;
         }
         int i = have < k ? have++ : k - 1;
         while (i > 0 && near[i - 1] > d) {
            near[i] = near[i - 1];
            nearRow[i] = nearRow[i - 1];
            i--;
         }
         near[i] = d;
         nearRow[i] = r;
         if (have == k) worst = near[k - 1];
      }
      for (int i = 0; i < have; i++) {
         m.addCharacter(zs[nearRow[i]]);
      }
   }

   private static float[] near = new float[20];
   private static int[] nearRow = new int[20];

   // devCalmCensus: a console line a second about every zombie of the cell, to compare the crowd's behaviour with the key on and off
   private static long logAt;
   private static java.util.IdentityHashMap<IsoZombie, float[]> logPos = new java.util.IdentityHashMap<>();

   private static void log() {
      long now = System.currentTimeMillis();
      IsoPlayer p = IsoPlayer.players[0];
      IsoCell c = IsoWorld.instance.getCell();
      if (now - logAt < 1000L || p == null || c == null) {
         return;
      }
      float sec = (now - logAt) / 1000.0F;
      logAt = now;
      int idle = 0, walk = 0, path = 0, other = 0, target = 0, movers = 0, n10 = 0, n20 = 0, n40 = 0, same = 0, groups = 0;
      double dist = 0.0;
      java.util.IdentityHashMap<IsoZombie, float[]> next = new java.util.IdentityHashMap<>();
      java.util.ArrayList<IsoZombie> list = c.getZombieList();
      for (int i = 0; i < list.size(); i++) {
         IsoZombie z = list.get(i);
         zombie.ai.State s = z.getCurrentState();
         if (s == zombie.ai.states.ZombieIdleState.instance()) idle++;
         else if (s == zombie.ai.states.WalkTowardState.instance()) walk++;
         else if (s == zombie.ai.states.PathFindState.instance()) path++;
         else other++;
         if (z.target != null) target++;
         if (z.group != null) groups++;
         float d = z.DistTo(p);
         if (d < 40.0F) n40++;
         if (d < 20.0F) n20++;
         if (d < 10.0F) n10++;
         float[] was = logPos.get(z);
         if (was != null) {
            same++;
            float m = (float)Math.hypot(z.getX() - was[0], z.getY() - was[1]);
            if (m < 20.0F) {
               dist += m;
               if (m > 0.05F) movers++;
            }
         }
         next.put(z, new float[]{z.getX(), z.getY()});
      }
      logPos = next;
      Log.info(String.format(java.util.Locale.ROOT, "calm log: epoch_ms=%d zombies=%d rows=%d idle=%d walk=%d path=%d other=%d target=%d grouped=%d moving=%d tiles_per_s=%.4f near10=%d near20=%d near40=%d health=%.0f",
         now, list.size(), n, idle, walk, path, other, target, groups, movers, same == 0 ? 0.0 : dist / same / sec, n10, n20, n40, p.getBodyDamage().getOverallBodyHealth()));
   }

   public static String describe() {
      if (!ON && !CENSUS) {
         return "calm off";
      }
      StringBuilder sb = new StringBuilder("calm");
      if (ON) {
         long f = Math.max(1L, frames);
         sb.append(" frames=").append(frames).append(" off=").append(off).append(" rows=").append(rowsTotal / f).append(" act=").append(actTotal / f)
            .append(" idleEvery=").append(idleEvery).append(" rebuilds=").append(rebuilds).append(" enters/frame=").append(per(enters, f))
            .append(" wakes/frame due=").append(per(wakes[W_DUE], f)).append(" near=").append(per(wakes[W_NEAR], f)).append(" vehicle=").append(per(wakes[W_VEHICLE], f))
            .append(" sound=").append(per(wakes[W_SOUND], f)).append(" seen=").append(per(wakes[W_SEEN], f)).append(" touch=").append(per(wakes[W_TOUCH], f));
      }
      if (CENSUS) {
         long f = Math.max(1L, whyFrames);
         sb.append(" | census/frame (").append(whyFrames).append(" frames):");
         for (int i = 0; i < WHY_NAMES.length; i++) {
            sb.append(' ').append(WHY_NAMES[i]).append('=').append(per(WHY.get(i), f));
         }
         sb.append(" visReads=").append(per(VIS.sum(), f));
      }
      return sb.toString();
   }

   private static String per(long v, long f) {
      return String.format(java.util.Locale.ROOT, "%.2f", (double)v / f);
   }
}
