package pzopt;

// test.sh: alone (compares sampled with measured times)
import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import se.krka.kahlua.vm.KahluaTable;

/**
 * The overlay's mod Lua panel (ModLuaLive) on a real Kahlua interpreter without the game: two mods, a vanilla window one of
 * them wraps, and a mod that stutters, driven frame by frame with the sampler running; the table's times against the measured
 * ones, the wrapper rule, the functions' places and events, the slow frames, the flame graph, the calls, and on / off again.
 */
public class ModLuaLiveTest {
   public static void main(String[] args) throws Exception {
      java.nio.file.Path home = Files.createTempDirectory("pzopt-modlive-test");
      System.setProperty("deployment.user.cachedir", home.toString());
      Class.forName("pzopt.Config");
      ModLuaProfileTest.foundHits().clear();
      File mods = new File(home.toFile(), "mods");
      ModLuaProfileTest.write(new File(mods, "BusyMod/42/mod.info"), "name=Busy Mod\nid=BusyMod\n");
      ModLuaProfileTest.write(new File(mods, "SpikyMod/42/mod.info"), "name=Spiky\nid=SpikyMod\n");
      String busyPath = new File(mods, "BusyMod/42/media/lua/client/Busy.lua").getAbsolutePath();
      String spikyPath = new File(mods, "SpikyMod/42/media/lua/client/Spiky.lua").getAbsolutePath();
      new File(busyPath).getParentFile().mkdirs();
      new File(spikyPath).getParentFile().mkdirs();
      String gamePath = new File("media/lua/client/ISUI/ISFakePanel.lua").getAbsolutePath();
      KahluaTable env = ModLuaProfileTest.newEnv();
      ModLuaProfileTest.thread = ModLuaProfileTest.newThread(env);
      ModLuaLive.threadSource = () -> ModLuaProfileTest.thread;
      ModLuaProfile.modName = id -> id.equals("BusyMod") ? "Busy Mod" : id.equals("SpikyMod") ? "汽车模组" : null;
      Check.check(ModLuaProfileTest.run(ModLuaProfileTest.thread, env, gamePath, ""
            + "function GamePanelRender() local s = 0 for i = 1, 9000 do s = s + i % 7 end return s end\n"), "the game file loads");
      env.rawset("longText", "ab".repeat(100000));
      Check.check(ModLuaProfileTest.run(ModLuaProfileTest.thread, env, busyPath, ""
            + "local function work(n) local s = 0 for i = 1, n do s = s + (i * 3) % 11 end return s end\n"
            + "function BusyTick() return work(12000) end\n"
            + "function BusyWrap() GamePanelRender() return work(3000) end\n"
            // string.reverse: one Java call long enough for the sampler to meet (400 short ones were at times missed altogether on the flip)
            + "function BusyJava() local t = {} for i = 1, 400 do t[i] = string.format('%d', i) end t[1] = string.reverse(longText) return t end\n"), "the busy mod loads");
      Check.check(ModLuaProfileTest.run(ModLuaProfileTest.thread, env, spikyPath, ""
            + "function SpikyTick() return 1 end\nfunction SpikyBurst() local s = 0 for i = 1, 400000 do s = s + i % 5 end return s end\n"), "the spiky mod loads");
      Object tick = env.rawget("BusyTick"), wrap = env.rawget("BusyWrap"), java = env.rawget("BusyJava"), vanilla = env.rawget("GamePanelRender");
      Object spiky = env.rawget("SpikyTick"), burst = env.rawget("SpikyBurst");
      for (int i = 0; i < 300; i++) { // warm
         ModLuaProfileTest.thread.pcall(tick, new Object[0]);
         ModLuaProfileTest.thread.pcall(wrap, new Object[0]);
         ModLuaProfileTest.thread.pcall(java, new Object[0]);
      }

      Check.check(ModLuaLive.view() == null && !ModLuaProfile.on, "nothing runs before it is wanted");
      ModLuaLive.want(true);
      Check.check(ModLuaProfile.on, "the hooks are on");
      long start = System.nanoTime(), tBusy = 0, tVanilla = 0, tBurst = 0, tJava = 0;
      int frames = 0;
      while (System.nanoTime() - start < 5_300_000_000L) {
         ModLuaLive.frame(System.nanoTime());
         long a = System.nanoTime();
         ModLuaProfileTest.callOn(tick, "OnTick");
         long j0 = System.nanoTime();
         ModLuaProfileTest.callOn(java, "OnPlayerUpdate");
         tJava += System.nanoTime() - j0;
         ModLuaProfileTest.callOn(wrap, "OnRenderTick");
         long b = System.nanoTime();
         ModLuaProfileTest.thread.pcall(vanilla, new Object[0]); // what the wrapped part costs, outside any mod
         long c = System.nanoTime();
         ModLuaProfileTest.callOn(frames % 120 == 60 ? burst : spiky, "OnTick");
         tBurst += System.nanoTime() - c;
         tBusy += b - a;
         tVanilla += c - b;
         frames++;
         Thread.sleep(4);
      }
      ModLuaLive.View v = ModLuaLive.view();
      Check.check(v != null && v.frames > 200, "a view over the window: " + (v == null ? "none" : v.frames + " frames"));
      Map<String, ModLuaLive.Mod> by = new HashMap<>();
      for (ModLuaLive.Mod m : v.origins) {
         by.put(m.id, m);
      }
      ModLuaLive.Mod busy = by.get("mod:BusyMod"), sp = by.get("mod:SpikyMod"), game = by.get("game");
      Check.check(busy != null && sp != null && game != null, "every origin is listed: " + by.keySet());
      double withMs = tBusy / 1e6 / frames, vanillaMs = tVanilla / 1e6 / frames, ownMs = withMs - vanillaMs;
      System.out.printf("ModLuaLiveTest: busy own %.3f (measured %.3f), with game %.3f (%.3f), game %.3f (%.3f), spiky %.3f (%.3f), slow %.2f, worst %.1f ms, %d frames of %.2f ms%n",
            busy.own, ownMs, busy.with, withMs, game.own, 2 * vanillaMs, sp.own, tBurst / 1e6 / frames, sp.slow, sp.max, v.frames, v.frameMs);
      near(busy.with, withMs, 0.2, "with the game's code");
      near(busy.own + game.own, withMs + vanillaMs, 0.2, "the mod's and the game's own time together");
      // the split is checked loosely: the measured one takes the game's function to cost the same in the wrapper as outside it, which on
      // the flip was off by up to 34 % (the sums were right); time put to the wrong side would halve the game's
      near(busy.own, ownMs, 0.4, "own time");
      near(game.own, 2 * vanillaMs, 0.4, "the game's own Lua: in the wrapper and outside it");
      Check.check(busy.name.equals("Busy Mod") && sp.name.equals("SpikyMod"), "a name, or the id when the face cannot write it: " + sp.name);
      Check.check(v.origins.get(0) == busy && !v.origins.get(v.origins.size() - 1).mod, "mods first, biggest first");
      Check.check(Math.abs(busy.calls - 3) < 0.2, "three handlers a frame: " + busy.calls);
      ModLuaLive.Func f = busy.functions.get(0);
      Check.check(f.name.equals("work") && f.file.equals("Busy.lua:1") && f.event.equals("OnTick"), "the hottest function, its place and event: " + f.name + " " + f.file + " " + f.event);
      Check.check(sp.max > 5 * sp.own && sp.slow > 3 * sp.own, "the stutter shows: " + sp.slow + " " + sp.max + " of " + sp.own);

      double javaShare = 0;
      for (ProfPanel.Box x : v.flame) {
         javaShare += x.tone == ProfPanel.T_JAVA ? x.x1 - x.x0 : 0;
      }
      System.out.printf("ModLuaLiveTest: Java call handler %.4f ms a frame, Java boxes %.4f of the flame graph (%.3f ms)%n", tJava / 1e6 / frames, javaShare, v.flameMs);
      boolean javaBox = false, gameBox = false, fnBox = false;
      for (ProfPanel.Box b : v.flame) {
         javaBox |= b.tone == ProfPanel.T_JAVA;
         gameBox |= b.tone == ProfPanel.T_GAME_FN && b.name.startsWith("GamePanelRender");
         fnBox |= b.tone == ProfPanel.T_MOD_FN && b.name.equals("work  Busy.lua:1");
         Check.check(b.x0 >= 0 && b.x1 <= 1.0001F && b.x0 < b.x1, "box " + b.name);
      }
      Check.check(v.flame.get(1).name.equals("Busy Mod") && v.flame.get(1).depth == 1, "the biggest mod stands first: " + v.flame.get(1).name);
      Check.check(javaBox && gameBox && fnBox, "Java, game and mod functions in the flame graph: " + javaBox + gameBox + fnBox);

      ModLuaLive.want(false);
      Check.check(ModLuaLive.view() == null && !ModLuaProfile.on, "off again");
      ModLuaLive.want(true); // and once more: nothing of the first time is left
      Check.check(ModLuaLive.view() == null && ModLuaProfile.on, "on again, empty");
      ModLuaLive.want(false);
      System.out.println("ModLuaLiveTest: ok");
   }

   private static void near(double got, double want, double tolerance, String what) {
      Check.check(Math.abs(got - want) <= want * tolerance + 0.02, what + ": " + got + " ms, measured " + want);
   }
}
