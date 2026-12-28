package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import zombie.ZomboidFileSystem;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoChunk;
import zombie.iso.IsoWorld;

/**
 * {@code sound3d} (off by default): every sound of the world from where it is. On headphones through measured ear filters ({@link EarStage}); walls, doors,
 * windows and floors muffle it by what they are made of, and it comes round the corner from the opening ({@link SoundPaths}); rooms answer by their real
 * size ({@link SoundSpace}). Only parts of the game's own FMOD, no library of ours; nothing of ours runs on FMOD's mixer thread.
 * <p>This class is the game's side: the hooks of FMODSoundEmitter and AmbientStreamManager come in here, the scan of the squares on the game thread, the worker thread, the sounds that bypass the emitters. If something is
 * missing or fails, one line in the log says so and the game's own sound goes on.
 * <p>Split screen: there is one picture for several ears, so the ear stage stays off and nothing is moved; a sound is as muffled as for the player who
 * hears it best, the reverb is the first player's room.
 */
public final class Sound3D {
   public static final boolean ENABLED = Config.SOUND3D && Overrides.enabled();
   /** The stock reverbs by zone and by the player's room type. */
   private static final String[] MUTED = {"bus:/InGame/Ambiance/Reverb/Reverb_Inside", "bus:/InGame/Ambiance/Reverb/Reverb_Zone"};
   /** Events the game starts by itself, not through an emitter. */
   private static final String[] WATCHED = {"HouseAlarm", "Helicopter", "Thunder", "RumbleThunder"};
   private static final boolean LOG = Config.DEV_SOUND3D_LOG || Config.DEV_SOUND3D_ALTERNATE > 0;
   private static final long ROUND = 20_000_000L, LOOK = 2_000_000L, IDLE = 4_000_000L;

   private static volatile boolean failed, stop, running, gameTurn;
   private static volatile int turn;
   private static volatile SoundEngine engine;
   private static Thread worker;
   private static long coreGroup;
   private static long[] watched; // the descriptions of WATCHED
   private static long ambience; // of the rain, wind and birds the player is always in the middle of (AmbientStreamManager keeps it at the player's x, y on level 0)
   /** What started while the engine was still opening (a world's first second: fridges, clocks, generators): place and lift by event. */
   private static final java.util.concurrent.ConcurrentHashMap<Long, float[]> early = new java.util.concurrent.ConcurrentHashMap<>();
   private static volatile long lastTick;

   private Sound3D() {
   }

   /** Whether the walls are this engine's: the game's own occlusion stays out of it. */
   public static boolean on() {
      return ENABLED && running && !failed && !gameTurn && Config.SOUND3D_WALLS;
   }

   public static int turn() {
      return turn;
   }

   // ---- the hooks, on any thread

   public static void starting(long inst, float x, float y, float z, float lift) {
      if (failed || inst == 0L || x == 0.0F && y == 0.0F) {
         return; // without a place: the game's own (a sound of the player's head); if it gets one later, moved() takes it in
      }
      SoundEngine e = engine;
      lift = Math.max(0.03F, Math.min(0.97F, lift));
      if (e == null) {
         early.put(inst, new float[]{x, y, z, lift});
      } else {
         e.starting(inst, x, y, z, lift);
      }
   }

   public static void moved(long inst, float x, float y, float z) {
      if (failed) {
         return;
      }
      SoundEngine e = engine;
      SoundEngine.Voice v = e == null ? null : e.voice(inst);
      if (v == null) {
         starting(inst, x, y, z, 0.4F); // it started without a place, or before the engine was there
      } else {
         v.x = x;
         v.y = y;
         v.z = z;
         float ox = v.offX, oy = v.offY, oz = v.offZ;
         if (Math.abs(ox) + Math.abs(oy) + Math.abs(oz) > 0.01F) {
            fmod.javafmod.FMOD_Studio_EventInstance3D(inst, x + ox, y + oy, z * 3.0F + oz);
         }
      }
   }

   public static void gone(long inst) {
      SoundEngine e = engine;
      SoundEngine.Voice v = e == null ? null : e.voice(inst);
      if (v != null) {
         v.dead = true;
      }
      if (!early.isEmpty()) {
         early.remove(inst);
      }
   }

   /** An event the game started by itself and forgets about (admin sounds): its place is read from FMOD. */
   public static void watch(long inst) {
      SoundEngine e = engine;
      if (e != null && !failed && inst != 0L) {
         e.watch(inst);
      }
   }

   // ---- game thread

   private static int cursor, sentChunks, near;
   private static long lastScan, scanNs, ticks, worstScan;
   private static final SoundMap.Cells[] sent = new SoundMap.Cells[(SoundMap.CHUNKS * 2 + 1) * (SoundMap.CHUNKS * 2 + 1)]; // what the worker's map holds, by its own slots
   private static int lastWx, lastWy;
   private static Object world;

   /** What failed on the game thread; the worker then switches everything off, the game's tick goes on. */
   private static volatile Throwable broken;

   public static void gameTick(IsoPlayer player) {
      if (broken != null) {
         return;
      }
      try {
         tick(player);
      } catch (RuntimeException | LinkageError e) {
         broken = e;
         if (worker == null) {
            failed = true;
            Log.warn("sound3d: off, the game's own sound goes on: " + e);
         }
      }
   }

   private static void tick(IsoPlayer player) {
      if (failed || player == null || IsoWorld.instance == null || IsoWorld.instance.currentCell == null) {
         return;
      }
      long t0 = System.nanoTime();
      if (world != IsoWorld.instance.currentCell) { // another world: nothing of the last one's walls
         world = IsoWorld.instance.currentCell;
         java.util.Arrays.fill(sent, null);
         sentChunks = 0;
         if (engine != null) {
            engine.forget();
         }
      }
      lastTick = t0;
      if (worker == null) {
         watched = describe(WATCHED);
         ambience = describe("WorldAmbiance")[0];
         coreGroup = fmod.javafmod.FMOD_System_GetMasterChannelGroup();
         worker = new Thread(Sound3D::run, "pzopt-sound3d");
         worker.setDaemon(true);
         worker.start();
         Runtime.getRuntime().addShutdownHook(new Thread(Sound3D::shutdown, "pzopt-sound3d-stop"));
      }
      SoundEngine e = engine;
      if (e == null) {
         return;
      }
      int players = 0;
      boolean roomless = false;
      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         if (p != null && !p.isDead()) {
            players++;
            roomless |= p.getCurrentSquare() != null && !p.getCurrentSquare().isInARoom();
         }
      }
      e.roomless = roomless;
      float[] at = new float[Math.max(1, players) * 3];
      put(at, 0, player);
      for (int i = 0, n = 3; i < IsoPlayer.numPlayers && n < at.length; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         if (p != null && p != player && !p.isDead()) {
            put(at, n, p);
            n += 3;
         }
      }
      e.listen(at);
      // the squares: 200 chunks a second (all 169 in under a second), twice as many until the first time through
      int side = SoundMap.CHUNKS * 2 + 1, cells = side * side;
      long gap = sentChunks < cells ? 1_000_000L : 5_000_000L;
      // a chunk takes 20 to 50 us: the second one of a tick only when the first was quick (M1 Pro in a horde: 0.1 ms a tick with two always)
      long most = sentChunks < cells ? 200_000L : 40_000L;
      for (int n = 0; n < (sentChunks < cells ? 4 : 2) && t0 - lastScan >= gap && (n == 0 || System.nanoTime() - t0 < most); n++) {
         lastScan = Math.max(lastScan + gap, t0 - 2 * gap);
         scan(player, side, cells);
      }
      long t = System.nanoTime() - t0;
      scanNs += t;
      worstScan = Math.max(worstScan, t);
      ticks++;
   }

   /** On the game thread: asking the game for a sound it does not know makes one. */
   private static long[] describe(String... names) {
      long[] d = new long[names.length];
      for (int i = 0; i < d.length; i++) {
         zombie.audio.GameSound s = zombie.GameSounds.getSound(names[i]);
         zombie.audio.GameSoundClip clip = s == null || s.clips.isEmpty() ? null : s.clips.get(0);
         d[i] = clip == null || clip.eventDescription == null ? 0L : clip.eventDescription.address;
      }
      return d;
   }

   private static void put(float[] at, int i, IsoPlayer p) {
      at[i] = p.getX();
      at[i + 1] = p.getY();
      at[i + 2] = p.getZ();
   }

   private static void scan(IsoPlayer player, int side, int cells) {
      int wx = (int) Math.floor(player.getX() / 8), wy = (int) Math.floor(player.getY() / 8), level = (int) Math.floor(player.getZ() + 0.01F), dx, dy;
      if (Math.max(Math.abs(wx - lastWx), Math.abs(wy - lastWy)) > 3) {
         sentChunks = 0; // somewhere else altogether
      }
      lastWx = wx;
      lastWy = wy;
      if (sentChunks >= cells && (near++ & 1) == 0) { // every other look goes to the nine chunks round the player: a door there is heard within ~0.1 s
         int k = near / 2 % 9;
         dx = k % 3 - 1;
         dy = k / 3 - 1;
      } else {
         cursor = (cursor + 1) % cells;
         dx = cursor % side - SoundMap.CHUNKS;
         dy = cursor / side - SoundMap.CHUNKS;
      }
      sentChunks++;
      IsoChunk c = IsoWorld.instance.currentCell.getChunk(wx + dx, wy + dy);
      if (c == null) {
         return;
      }
      SoundMap.Cells now = SoundMapScan.scan(c, level - SoundMap.BELOW, level - SoundMap.BELOW + SoundMap.LEVELS - 1);
      int slot = SoundMap.slot(c.wx, c.wy);
      SoundMap.Cells was = sent[slot];
      if (was == null || was.wx != c.wx || was.wy != c.wy || !now.same(was)) {
         sent[slot] = now;
         engine.chunks.add(now);
      }
   }

   // ---- worker

   private static FmodCore core;
   private static EarStage ears;
   private static volatile boolean room;
   private static volatile long studio; // Studio's system while it takes our lock for its updates

   /** GameWindow, before FMOD is started: only then can Studio's thread get a stack on which Java may run ({@link FmodCore#guard}). */
   public static void beforeFmod() {
      java.nio.file.Path lib = AudioLimiter.library();
      room = lib != null && FmodCore.roomForJava(lib);
   }

   /** From here on Studio frees nothing while the worker has an event's units in hand. */
   private static void guard() throws InterruptedException {
      if (!room) {
         throw new IllegalStateException("no room for Java on FMOD's Studio thread");
      }
      long system = 0L;
      for (int i = 0; i < watched.length && system == 0L; i++) { // any event knows its system
         long inst = watched[i] == 0L ? 0L : fmod.javafmod.FMOD_Studio_System_CreateEventInstance(watched[i]);
         if (inst != 0L) {
            system = core.studioOf(inst);
            fmod.javafmod.FMOD_Studio_ReleaseEventInstance(inst);
         }
      }
      if (system == 0L) {
         throw new IllegalStateException("FMOD's Studio system not found");
      }
      core.guard(system, true);
      studio = system;
      for (int i = 0; i < 250 && FmodCore.updates() < 2 && !stop; i++) {
         Thread.sleep(20);
      }
      if (FmodCore.updates() < 2) {
         throw new IllegalStateException("FMOD does not say when Studio updates");
      }
   }

   private static void unguard() {
      long s = studio;
      studio = 0L;
      if (s != 0L) {
         core.guard(s, false);
      }
   }
   private static int muted;

   private static void shutdown() {
      stop = true;
      Thread w = worker;
      if (w != null) {
         try {
            w.join(300);
         } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
         }
      }
      try {
         unguard(); // FMOD's thread must not call into a JVM that is going down
      } catch (Throwable t) {
         Log.warn("sound3d: " + t);
      }
   }

   private static void run() {
      SoundEngine e = null;
      try {
         e = open();
         if (e == null || stop) {
            return;
         }
         engine = e;
         long next = System.nanoTime(), seen = 0, report = next + 5_000_000_000L, busy = 0, worst = 0, rounds = 0, began = next;
         while (!stop) {
            if (broken != null) {
               throw broken;
            }
            long t0 = System.nanoTime();
            if (!early.isEmpty()) {
               for (Long inst : early.keySet()) {
                  float[] at = early.remove(inst);
                  if (at != null && e.voice(inst) == null) {
                     e.starting(inst, at[0], at[1], at[2], at[3]);
                  }
               }
            }
            boolean waiting = e.look(t0);
            if (t0 >= next) {
               alternate(e, t0);
               if (t0 - seen > 60_000_000L) {
                  seen = t0;
                  for (long d : watched) {
                     for (long inst : d == 0L ? FmodCore.NONE : core.instances(d, 16)) {
                        e.watch(inst);
                     }
                  }
               }
               e.round(t0);
               if (!running) {
                  running = true;
                  turn++; // what plays already lets go of the game's muffling
               }
               rounds++;
               next = Math.max(next + ROUND, t0 + ROUND / 2);
            }
            long t = System.nanoTime() - t0;
            busy += t;
            worst = Math.max(worst, t);
            if (t0 >= report && rounds > 0) {
               if (LOG) Log.info(String.format(java.util.Locale.ROOT, "sound3d: %s; %s; worker %.1f %% of a core, worst %.2f ms; game thread %.3f ms a tick, worst %.2f", e.report(), e.place(),
                     100.0 * busy / (t0 - began), worst / 1e6, ticks == 0 ? 0 : scanNs / 1e6 / ticks, worstScan / 1e6));
               began = t0;
               busy = worst = rounds = 0;
               scanNs = ticks = worstScan = 0;
               report = t0 + 5_000_000_000L;
            }
            boolean still = t0 - lastTick > 1_000_000_000L; // the main menu, a loading screen, a pause: nothing new starts at a place
            long wait = Math.min(still ? ROUND : waiting ? LOOK : IDLE, Math.max(200_000L, next - System.nanoTime()));
            Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
         }
      } catch (Throwable t) {
         failed = true;
         turn++;
         StringBuilder s = new StringBuilder();
         for (int i = 0; i < Math.min(4, t.getStackTrace().length); i++) {
            s.append(" < ").append(t.getStackTrace()[i]);
         }
         Log.warn("sound3d: off, the game's own sound goes on: " + t + s);
         try {
            early.clear();
            mute(false);
            if (e != null) {
               e.on(false);
            } else if (ears != null) {
               ears.on(false);
            }
            unguard();
         } catch (Throwable again) {
            Log.warn("sound3d: " + again);
         }
      }
   }

   private static SoundEngine open() throws Exception {
      core = new FmodCore(null, null);
      core.systemOf(coreGroup);
      guard();
      long inGame = fmod.javafmod.FMOD_Studio_System_GetBus("bus:/InGame"), sfx = fmod.javafmod.FMOD_Studio_System_GetBus("bus:/InGame/Sfx");
      if (inGame == 0L || sfx == 0L) {
         throw new IllegalStateException("the game has no bus:/InGame/Sfx");
      }
      boolean phones = Config.SOUND3D_OUTPUT.equals("headphones") && IsoPlayer.numPlayers < 2;
      String file = "ears-" + Config.SOUND3D_EARS + ".bin";
      if (phones) {
         HashSet<Long> under = new HashSet<>();
         long[] banks = new long[Math.max(1, fmod.javafmodJNI.FMOD_Studio_System_GetBankCount())];
         int n = fmod.javafmodJNI.FMOD_Studio_System_GetBankList(banks);
         for (int i = 0; i < n; i++) {
            for (long b : core.buses(banks[i])) {
               if (core.path(b).startsWith("bus:/InGame/")) {
                  under.add(b);
               }
            }
         }
         EarStage s = new EarStage(core, inGame, under.stream().mapToLong(Long::longValue).toArray());
         for (int i = 0; i < 250 && !s.ready() && !stop; i++) {
            Thread.sleep(20);
         }
         if (!s.ready()) {
            throw new IllegalStateException("FMOD did not make the buses' channel groups");
         }
         Path p = ZomboidFileSystem.instance.getMediaFile("pzopt/sound3d/" + file).toPath();
         s.build(Files.readAllBytes(p));
         int[] format = core.mixFormat();
         if (format[0] != s.rate) {
            throw new IllegalStateException("the mix runs at " + format[0] + " Hz, the ear filters at " + s.rate);
         }
         ears = s;
         s.on(true);
      } else {
         core.lock(sfx, true);
      }
      for (int i = 0; i < 250 && core.groupOfBus(sfx) == 0L && !stop; i++) {
         Thread.sleep(20);
      }
      long parent = core.groupOfBus(sfx);
      if (parent == 0L) {
         throw new IllegalStateException("FMOD did not make the channel group of bus:/InGame/Sfx");
      }
      SoundEngine e = new SoundEngine(core, ears, parent, Config.SOUND3D_WALLS, Config.SOUND3D_WALLS_PCT / 100.0F, Config.SOUND3D_REVERB ? Config.SOUND3D_REVERB_PCT / 100.0F : 0);
      e.ambience = ambience;
      mute(true);
      Log.info("sound3d: on, " + (phones ? "headphones (" + file + ", " + ears.taps + " taps, " + ears.groups + " buses)" : IsoPlayer.numPlayers > 1 ? "split screen: no ear filters" : "speakers: no ear filters")
            + ", walls " + (Config.SOUND3D_WALLS ? Config.SOUND3D_WALLS_PCT + " %" : "the game's") + ", reverb " + (Config.SOUND3D_REVERB ? Config.SOUND3D_REVERB_PCT + " %, " + muted + " stock reverb buses muted" : "the game's"));
      return e;
   }

   private static void mute(boolean on) {
      muted = 0;
      for (String name : Config.SOUND3D_REVERB ? MUTED : new String[0]) {
         long b = fmod.javafmod.FMOD_Studio_System_GetBus(name);
         if (b != 0L && fmod.javafmod.FMOD_Studio_Bus_SetMute(b, on) == 0) {
            muted++;
         }
      }
   }

   private static long turnFrom;

   /** {@code devSound3dAlternate}=S: S seconds of the game's own sound, S seconds of this, in one run; the log has the times for the recording. */
   private static void alternate(SoundEngine e, long now) {
      int s = Config.DEV_SOUND3D_ALTERNATE;
      if (s <= 0 || turnFrom != 0 && now - turnFrom < s * 1_000_000_000L) {
         return;
      }
      turnFrom = now;
      gameTurn = !gameTurn;
      turn++;
      mute(!gameTurn);
      e.on(!gameTurn);
      Log.info("sound3d: turn " + (gameTurn ? "game" : "3d") + " epoch_ms=" + System.currentTimeMillis());
   }
}
