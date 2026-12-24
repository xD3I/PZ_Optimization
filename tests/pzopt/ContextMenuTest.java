package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import zombie.ui.UIFont;

/**
 * contextMenuFast against the game's own ISContextMenu.lua, without the game: random fills of menus and submenus (options
 * added, put on top, inserted, removed, renamed, replaced, given a class, other fonts, wrapped functions, gaps, the screen's
 * edges, controller moves, one-menu mode, menus used again) with the game's calcWidth and with pzopt_context_menu.lua's,
 * every width and place on the way and the finished menus compared; and the number of names measured for a big menu.
 */
public class ContextMenuTest {
   static long stockMeasured, ownMeasured;

   static int measure(UIFont font, String s) {
      int w = 0;
      for (int i = 0; i < s.length(); i++) {
         w += 3 + (s.charAt(i) * 7 + font.ordinal() * 3) % 9;
      }
      return w;
   }

   static JavaFunction fn(java.util.function.Function<LuaCallFrame, Object> f) {
      return (frame, n) -> {
         frame.push(f.apply(frame));
         return 1;
      };
   }

   static LuaVm vm() throws Exception {
      LuaVm vm = new LuaVm();
      KahluaTable fonts = vm.platform.newTable();
      for (UIFont f : UIFont.values()) {
         fonts.rawset(f.name(), f);
      }
      vm.env.rawset("UIFont", fonts);
      vm.env.rawset("JMeasure", fn(c -> {
         stockMeasured++;
         Object name = c.get(1);
         // the game's converter: nil stays null (0), a number becomes its text
         return name == null ? 0.0 : (double)measure((UIFont)c.get(0), String.valueOf(name));
      }));
      Object loaded = new Object();
      vm.env.rawset("JWidest", fn(c -> MenuWidth.widest((UIFont)c.get(0), loaded, c.get(1), (f, s) -> {
         ownMeasured++;
         return measure(f, s);
      })));
      Path repo = Path.of(System.getProperty("pzopt.repo", "."));
      String driver = Files.readString(repo.resolve("tests/lua/context-menu.lua"));
      vm.env.rawset("STAGE", 1.0);
      vm.run(vm.load(driver, "context-menu.lua"));
      Path lua = LuaVm.gameDir().resolve("media/lua");
      for (String f : new String[]{"shared/ISBaseObject.lua", "client/ISUI/Layout/ISDock.lua", "client/ISUI/Layout/ISBounds.lua",
         "client/ISUI/ISUIElement.lua", "client/ISUI/ISPanel.lua", "client/ISUI/ISContextMenu.lua"}) {
         vm.run(vm.loadFile(lua.resolve(f)));
      }
      vm.run(vm.loadFile(repo.resolve("src/lua/client/pzopt/pzopt_context_menu.lua")));
      vm.env.rawset("STAGE", 2.0);
      vm.run(vm.load(driver, "context-menu.lua"));
      return vm;
   }

   static final java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();

   static String fuzz(LuaVm vm, int seed, int steps, boolean fast) {
      return (String)vm.run((LuaClosure)vm.env.rawget("Fuzz"), (double)seed, (double)steps, fast)[1];
   }

   public static void main(String[] args) throws Exception {
      if (!Files.isDirectory(LuaVm.gameDir().resolve("media/lua"))) {
         System.out.println("ContextMenuTest: no game folder, skipped");
         return;
      }
      LuaVm vm = vm();
      int seeds = Integer.getInteger("pzopt.menuSeeds", 600), lines = 0, errors = 0;
      for (int seed = 1; seed <= seeds; seed++) {
         String game = fuzz(vm, seed * 7919, 60 + seed % 80, false), ours = fuzz(vm, seed * 7919, 60 + seed % 80, true);
         if (!game.equals(ours)) {
            String[] a = game.split("\n"), b = ours.split("\n");
            for (int i = 0; i < Math.min(a.length, b.length); i++) {
               Check.check(a[i].equals(b[i]), "seed " + seed + " line " + i + ": game {" + a[i] + "} ours {" + b[i] + "}");
            }
            Check.check(false, "seed " + seed + ": " + a.length + " lines, ours " + b.length);
         }
         lines += game.split("\n").length;
         for (String l : game.split("\n")) {
            if (l.startsWith("error in ")) {
               kinds.merge(l, 1, Integer::sum);
            }
         }
         errors += game.split("error in ").length - 1;
      }
      for (String where : new String[]{null, "under", "over"}) {
         Object[] r = vm.run((LuaClosure)vm.env.rawget("OverUs"), where);
         Check.check(r.length < 2 || r[1] == null, "another mod's calcWidth over ours, third mod " + where + ": " + (r.length < 2 ? "" : r[1]));
      }
      // a big menu: every name measured once instead of N * N / 2 times, the same width
      LuaClosure fill = (LuaClosure)vm.env.rawget("Fill");
      StringBuilder times = new StringBuilder();
      for (int n : new int[]{100, 400, 1600}) {
         long m0 = stockMeasured, o0 = ownMeasured, t0 = System.nanoTime();
         Object game = vm.run(fill, (double)n, false)[1];
         MenuWidth.worldExit(); // the names of the random menus
         long m1 = stockMeasured, t1 = System.nanoTime();
         Object ours = vm.run(fill, (double)n, true)[1];
         long t2 = System.nanoTime();
         Check.check(game.equals(ours), n + " options: width " + game + " / " + ours);
         long own = ownMeasured - o0;
         Check.check(own <= n * 1.5 + 2, n + " options: " + own + " names measured");
         Check.check(m1 - m0 > (long)n * n / 2, "the game measures " + (m1 - m0));
         times.append(String.format("; %d options %d -> %d names, %.1f -> %.1f ms", n, m1 - m0, own, (t1 - t0) / 1e6, (t2 - t1) / 1e6));
      }
      if (Boolean.getBoolean("pzopt.menuErrors")) {
         kinds.forEach((k, n) -> System.out.println(n + " x " + k));
      }
      System.out.println("ContextMenuTest: " + seeds + " random menus the same (" + lines + " lines, " + errors + " Lua errors of the random mods, the same in both)" + times);
   }
}
