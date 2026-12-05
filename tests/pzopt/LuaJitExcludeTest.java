package pzopt;

import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.ChunkOrigin;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * luaJitExclude / luaJitContain (gtw-lua, 2026-12-04): a listed file or mod never gets compiled code (queued functions
 * are refused with the reason, and run interpreted with the interpreter's results); compiled code that fails inside the
 * JVM (a LinkageError) loses its code, is counted, the call reports a Lua error (pcall false, never an Error leaving
 * the Lua stack), and the next call interprets with the right result.
 */
public class LuaJitExcludeTest {
   static final String SRC = "local t = {} ; function F(n) local s = 0 for i = 1, n do s = s + i * 2 end t[n] = s return s end ; return F";

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.luaJit", "true");
      System.setProperty("pzopt.luaJitThreshold", "1");
      System.setProperty("pzopt.luaJitRateMs", "0");
      System.setProperty("pzopt.luaJitExclude", " mod:excl_mod , client/Skip/skipme.lua,Other.lua ");
      System.setProperty("pzopt.luaJitContain", "true");
      Check.check(LuaJit.ON && LuaJit.CONTAIN, "luaJit and luaJitContain on");
      LuaVm vm = new LuaVm();
      // the game's error paths read these (set as in a game; LuaJitDiffTest does the same)
      zombie.Lua.LuaManager.env = vm.env;
      zombie.Lua.LuaManager.thread = vm.thread;
      zombie.ui.UIManager.defaultthread = vm.thread;

      // the matching rules
      Check.check(LuaJit.excluded(proto(vm, "/x/mods/excl_mod/42/media/lua/client/A.lua", "excl_mod")), "mod: entry matches the mod id");
      Check.check(!LuaJit.excluded(proto(vm, "/x/mods/other/42/media/lua/client/A.lua", "other")), "another mod is not excluded");
      Check.check(LuaJit.excluded(proto(vm, "/game/media/lua/client/Skip/skipme.lua", null)), "a path suffix matches");
      Check.check(!LuaJit.excluded(proto(vm, "/game/media/lua/client/NoSkip/skipme.lua", null)), "the suffix matches whole path components");
      Check.check(LuaJit.excluded(proto(vm, "C:\\game\\media\\lua\\shared\\Other.lua", null)), "a bare file name matches, Windows separators");
      Check.check(!LuaJit.excluded(proto(vm, "/game/media/lua/shared/AnOther.lua", null)), "a file name matches whole");

      // an excluded function: queued at the threshold, refused with the reason, always interpreted, same results
      Prototype ex = runMany(vm, "/x/mods/excl_mod/42/media/lua/client/A.lua", "excl_mod");
      Check.check(ex.pzoptJit == null && ex.pzoptJitState == 3, "excluded: no code, state 3 (" + ex.pzoptJitState + ")");
      Check.check("excluded by luaJitExclude".equals(ex.pzoptJitWhy), "excluded: reason " + ex.pzoptJitWhy);
      Check.check(LuaJit.excludedN.get() >= 1, "excluded counted");

      // a function that is not excluded gets code through the same path (the compiler thread)
      Prototype in = runMany(vm, "/x/mods/other/42/media/lua/client/B.lua", "other");
      for (int i = 0; i < 200 && in.pzoptJit == null; i++) {
         Thread.sleep(10);
      }
      Check.check(in.pzoptJit != null, "not excluded: compiled (state " + in.pzoptJitState + ", " + in.pzoptJitWhy + ")");

      // containment: compiled code that throws a LinkageError
      LuaClosure c = load(vm, "/x/mods/other/42/media/lua/client/C.lua", "other");
      Object f = vm.run(c)[1];
      Prototype p = ((LuaClosure)f).prototype;
      LuaJitCode broken = new LuaJitCode() {
         @Override
         public int run(KahluaThread t, LuaCallFrame fr) {
            throw new BootstrapMethodError("test: a call site that cannot link");
         }
      };
      p.pzoptJit = broken;
      p.pzoptJitState = 2;
      long before = LuaJit.containedN.get();
      Object[] r = vm.thread.pcall(f, new Object[] {10.0});
      Check.check(r.length > 1 && Boolean.FALSE.equals(r[0]) && String.valueOf(r[1]).contains("luaJit: compiled code failed"),
            "contained: the call reports a Lua error: " + java.util.Arrays.toString(r));
      Check.check(LuaJit.containedN.get() == before + 1, "contained: counted");
      Check.check(p.pzoptJit == null && p.pzoptJitState == 3 && String.valueOf(p.pzoptJitWhy).startsWith("contained:"),
            "contained: the function lost its code (" + p.pzoptJitWhy + ")");
      Object[] r2 = vm.thread.pcall(f, new Object[] {10.0});
      Check.check(r2.length > 1 && Boolean.TRUE.equals(r2[0]) && Double.valueOf(110.0).equals(r2[1]), "contained: the next call interprets: "
            + java.util.Arrays.toString(r2));
      System.out.println("LuaJitExcludeTest ok (" + LuaJit.summary() + ")");
      System.exit(0); // the compiler threads are daemons, but leave at once
   }

   static LuaClosure load(LuaVm vm, String file, String mod) throws Exception {
      return LuaCompiler.loadstring(SRC, file, vm.env, new ChunkOrigin(file, file, mod));
   }

   static Prototype proto(LuaVm vm, String file, String mod) throws Exception {
      return load(vm, file, mod).prototype;
   }

   /** Runs the chunk, then its F 50 times (the threshold is 1: F is queued on its first entry); returns F's prototype. */
   static Prototype runMany(LuaVm vm, String file, String mod) throws Exception {
      LuaClosure c = load(vm, file, mod);
      Object f = vm.run(c)[1];
      for (int i = 0; i < 50; i++) {
         Object[] r = vm.run(f, 10.0);
         Check.check(Double.valueOf(110.0).equals(r[1]), file + ": F(10) = " + r[1]);
      }
      return ((LuaClosure)f).prototype;
   }
}
