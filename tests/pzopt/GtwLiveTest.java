package pzopt;

import java.io.File;
import java.nio.file.Files;

/**
 * The game-thread wall pass's keys apply while the game runs (2026-12-06, pzopt.GtwLive): every one is a live key routed to
 * GtwLive, a change through UserOptions.set lands in Config at once (clamped as at boot), a -D pin wins, a Performance
 * category switch still acts on the next launch, and the classes' switch-overs reset what they derived (ZombieLadder's
 * controllers, BatchStats' estimates, TimerSlack's per-thread slack, ShortWait's waiter, SimInterp's gate).
 */
public class GtwLiveTest {
   public static void main(String[] args) throws Exception {
      File dir = Files.createTempDirectory("pzopt-gtwlive").toFile();
      System.setProperty("pzopt.userOptionsFile", new File(dir, "options.ini").getPath());

      // every key: known, live, ours (not the Enhancements' or the overlay's)
      for (String k : GtwLive.KEYS) {
         Check.check(Config.knows(k), k + " registered");
         Check.check(Config.isLive(k), k + " live");
         Check.check(GtwLive.owns(k) && !Enhancements.owns(k), k + " routed to GtwLive");
      }
      Check.check(GtwLive.KEYS.size() == 31, "31 keys: " + GtwLive.KEYS.size());
      Check.check(!GtwLive.owns("catZombiesEnabled") && !Config.isLive("catZombiesEnabled") && !Config.isLive("catSmoothEnabled"),
            "the Performance category switches stay next-launch");

      // a change applies at once, with the boot clamps; "" goes back to the default
      Check.check(!Config.ZOMBIE_LADDER, "zombieLadder off by default");
      UserOptions.set("zombieLadder", "true");
      Check.check(Config.ZOMBIE_LADDER && "true".equals(Config.value("zombieLadder")), "zombieLadder on now");
      UserOptions.set("zombieLadderMaxDrop", "9");
      Check.check(Config.ZOMBIE_LADDER_MAX_DROP == 3, "maxDrop clamped to 3: " + Config.ZOMBIE_LADDER_MAX_DROP);
      UserOptions.set("zombieRateFloorHz", "0");
      Check.check(Config.ZOMBIE_RATE_FLOOR_HZ == 1, "floor Hz clamped to 1: " + Config.ZOMBIE_RATE_FLOOR_HZ);
      UserOptions.set("zombieLadder", "");
      UserOptions.set("zombieLadderMaxDrop", "");
      UserOptions.set("zombieRateFloorHz", "");
      Check.check(!Config.ZOMBIE_LADDER && Config.ZOMBIE_LADDER_MAX_DROP == 2 && Config.ZOMBIE_RATE_FLOOR_HZ == 60, "defaults back now");
      UserOptions.set("luaJitExclude", "mod:a, b.lua");
      Check.check("mod:a, b.lua".equals(Config.LUA_JIT_EXCLUDE), "a string key: " + Config.LUA_JIT_EXCLUDE);
      UserOptions.set("luaJitExclude", "");
      Check.check("".equals(Config.LUA_JIT_EXCLUDE), "string default back");

      // a -D pin wins over the player's choice, live too
      System.setProperty("pzopt.simRateHz", "30");
      UserOptions.set("simRateHz", "60");
      Check.check(Config.SIM_RATE_HZ == 30, "the pin wins: " + Config.SIM_RATE_HZ);
      System.clearProperty("pzopt.simRateHz");
      UserOptions.set("simRateHz", "");
      Check.check(Config.SIM_RATE_HZ == 0, "unpinned: default 0");

      // extraFrames brings its own step rate and the motion between steps; a rate of the player's own stays
      Check.check(!Config.EXTRA_FRAMES && !Config.SIM_INTERP, "extraFrames off by default");
      UserOptions.set("extraFrames", "true");
      Check.check(Config.EXTRA_FRAMES && Config.SIM_RATE_HZ == Config.EXTRA_FRAMES_HZ && Config.SIM_INTERP, "extraFrames: " + Config.SIM_RATE_HZ + " steps, motion between them");
      UserOptions.set("simRateHz", "120");
      Check.check(Config.SIM_RATE_HZ == 120 && Config.SIM_INTERP, "extraFrames with the player's own rate: " + Config.SIM_RATE_HZ);
      UserOptions.set("simRateHz", "");
      UserOptions.set("extraFrames", "");
      Check.check(Config.SIM_RATE_HZ == 0 && !Config.SIM_INTERP, "extraFrames off again: stock steps");

      // a Performance category switch acts on the next launch, also for its live keys; their own changes stay live under it
      UserOptions.set("zombieOffscreenMin", "true");
      Check.check(Config.ZOMBIE_OFFSCREEN_MIN, "zombieOffscreenMin on");
      UserOptions.set("catZombiesEnabled", "false");
      Check.check(Config.ZOMBIE_OFFSCREEN_MIN, "the category switch waits for the next launch");
      UserOptions.set("zombieOffscreenMin", "false");
      Check.check(!Config.ZOMBIE_OFFSCREEN_MIN, "the key's own change still applies at once");
      UserOptions.set("zombieOffscreenMin", "");
      UserOptions.set("catZombiesEnabled", "");

      // ZombieLadder: the controllers reset at the mode edges; a warm-up frame after everything was off
      long t = System.nanoTime();
      ZombieLadder.setStateForTest(0.4F, 2, false);
      Check.check(ZombieLadder.liveEdges(t, true), "first active frame after none: a warm-up");
      Check.check(ZombieLadder.stateForTest().equals("1.0 0 0 0 0"), "activation starts clean: " + ZombieLadder.stateForTest());
      ZombieLadder.setStateForTest(0.4F, 2, true);
      Check.check(!ZombieLadder.liveEdges(t, true), "no edge: no warm-up");
      Check.check(ZombieLadder.stateForTest().equals("0.4 2 3 3 3"), "no edge: state kept: " + ZombieLadder.stateForTest());
      Config.ZOMBIE_LADDER = true;
      Check.check(!ZombieLadder.liveEdges(t, true) && ZombieLadder.stateForTest().startsWith("1.0 2 0 "),
            "ladder on: level 1, its window cleared, the floor kept: " + ZombieLadder.stateForTest());
      ZombieLadder.setStateForTest(0.3F, 1, true);
      ZombieLadder.liveEdges(t, true);
      Check.check(ZombieLadder.stateForTest().startsWith("0.3 "), "ladder stays on: level kept");
      Config.ZOMBIE_LADDER = false;
      ZombieLadder.liveEdges(t, true);
      Check.check(ZombieLadder.stateForTest().startsWith("1.0 "), "ladder off: level back to 1 (stock model cap)");
      ZombieLadder.liveEdges(t, false);
      ZombieLadder.setStateForTest(0.5F, 2, true); // devLadderCensus kept the cull running: no warm-up needed
      Check.check(!ZombieLadder.liveEdges(t, true) && ZombieLadder.stateForTest().equals("1.0 0 0 0 0"),
            "re-activation with the cull running: clean, no warm-up: " + ZombieLadder.stateForTest());

      // BatchStats: batchInline switched forgets every site's measured costs
      BatchStats.Site s = BatchStats.site(i -> { }, 0);
      s.estNs = 100.0;
      s.parNs = 5000.0;
      s.sinceProbe = 7;
      Check.check(!BatchStats.track() || BatchStats.ON, "track() off without batchInline");
      UserOptions.set("batchInline", "true");
      Check.check(BatchStats.track(), "track() on with batchInline");
      Check.check(s.estNs < 0.0 && s.parNs < 0.0 && s.sinceProbe == 0, "the site starts as at boot");
      UserOptions.set("batchInline", "");

      // ShortWait: an armed waiter is still disarmed after the key goes off; arm reads the key
      UserOptions.set("waitWake", "true");
      Check.check(ShortWait.arm(), "armed with the key on");
      UserOptions.set("waitWake", "");
      ShortWait.disarm();
      Check.check(!ShortWait.arm(), "not armed with the key off");
      ShortWait.signal(); // nobody registered: a no-op

      // TimerSlack: a thread takes the key at its next slice and gives its own slack back at 0
      boolean linux = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux");
      long own = linux ? TimerSlack.kernelSlack() : -1L;
      UserOptions.set("waitTimerSlackNs", "0");
      TimerSlack.apply();
      Check.check(TimerSlack.held() == -1L, "key 0, never changed: untouched");
      UserOptions.set("waitTimerSlackNs", "2000");
      TimerSlack.apply();
      if (linux) {
         Check.check(TimerSlack.held() == 2000L, "the slack taken: " + TimerSlack.held());
         Check.check(TimerSlack.kernelSlack() == 2000L, "the kernel has it: " + TimerSlack.kernelSlack());
      }
      UserOptions.set("waitTimerSlackNs", "0");
      TimerSlack.apply();
      Check.check(TimerSlack.held() == -1L, "back to its own slack: " + TimerSlack.held());
      if (linux) {
         Check.check(TimerSlack.kernelSlack() == own, "its own slack again: " + TimerSlack.kernelSlack() + " vs " + own);
      }
      UserOptions.set("waitTimerSlackNs", "");

      // SimInterp follows both keys
      Check.check(!SimInterp.enabled(), "off by default");
      UserOptions.set("simInterp", "true");
      Check.check(!SimInterp.enabled(), "needs the cap");
      UserOptions.set("simRateHz", "60");
      Check.check(SimInterp.enabled() && SimCap.configured(), "on with the cap");
      UserOptions.set("simRateHz", "");
      UserOptions.set("simInterp", "");
      Check.check(!SimInterp.enabled() && !SimCap.configured(), "off again");

      // simSlice: applies at once, on by default (acts only under the fixed interval)
      Check.check(Config.SIM_SLICE && SimSlice.on() && Config.SIM_SLICE_STEP && GtwLive.owns("simSlice"), "simSlice on by default, live");
      UserOptions.set("simSlice", "false");
      Check.check(!Config.SIM_SLICE && !SimSlice.on(), "simSlice off");
      UserOptions.set("simSlice", "");
      Check.check(Config.SIM_SLICE && SimSlice.on(), "simSlice on again");

      // tileRecordParallel: the TextureDraw clean-up stays on once a recorder may have run
      boolean ever = TileRecord.everOn;
      UserOptions.set("tileRecordParallel", "false");
      Check.check(!Config.TILE_RECORD_PARALLEL && TileRecord.everOn == ever, "off: the clean-up flag unchanged");
      UserOptions.set("tileRecordParallel", "true");
      Check.check(Config.TILE_RECORD_PARALLEL && TileRecord.everOn, "on: the clean-up flag set");
      UserOptions.set("tileRecordParallel", "false");
      Check.check(TileRecord.everOn, "off again: the clean-up flag stays for the session");
      UserOptions.set("tileRecordParallel", "");
      System.out.println("GtwLiveTest ok");
   }
}
