package pzopt;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Made-up numbers for the performance overlay's panel (ProfPanelTest, tools/OverlayHost.java). */
final class OverlaySample {
   /** Any mix of elements and sizes the settings can make. */
   static ProfPanel.Data random(Random r) {
      ProfPanel.Data d = sample(r.nextInt(4) == 0 ? 0 : 1 + r.nextInt(40));
      d.stats = r.nextInt(4);
      d.graph = new int[] {0, 60, 240, 480, 960}[r.nextInt(5)];
      d.tree = r.nextBoolean();
      d.flame = r.nextBoolean();
      d.flameWide = r.nextBoolean();
      d.flameBelow = r.nextInt(3) == 0;
      d.modFlame = r.nextBoolean();
      d.threads = r.nextBoolean();
      d.mods = new int[] {0, 4, 8, 24}[r.nextInt(4)];
      d.modFunctions = r.nextInt(9);
      d.flameDepth = 4 + r.nextInt(60);
      d.right = r.nextBoolean();
      d.bottom = r.nextBoolean();
      if (r.nextInt(3) == 0) {
         d.power = "";
      }
      if (r.nextInt(3) == 0) {
         d.verdict = "";
      }
      d.verdictTone = r.nextInt(3);
      d.fpsOnly = r.nextInt(8) == 0; // overlayFpsOnly
      d.waiting = r.nextInt(8) == 0;
      return d;
   }

   static ProfPanel.Frames frames(int n, Random r) {
      float[] ms = new float[n + 1];
      for (int i = 0; i <= n; i++) {
         ms[i] = r.nextFloat() * r.nextFloat() * 60F;
      }
      return new ProfPanel.Frames() {
         public int count() {
            return n;
         }

         public float ms(int i) {
            return ms[i];
         }

         public float gpuMs(int i) {
            return ms[i] * 0.4F;
         }
      };
   }

   static ProfPanel.Data sample(int mods) {
      ProfPanel.Data d = new ProfPanel.Data();
      d.stats = 3;
      d.graph = 240;
      d.tree = d.flame = d.threads = d.modFlame = true;
      d.mods = 8;
      d.modFunctions = 3;
      d.flameDepth = 24;
      d.fps = 187;
      d.mean = 5.34F; d.p50 = 4.31F; d.p99 = 11.42F; d.p999 = 18.9F; d.max = 22.4F; d.low1 = 88F; d.jitter = 0.84F;
      d.budgetMs = 1000F / 240F; d.cap = 240; d.capNote = "   VRR on (165 Hz), paced"; d.spikes = 12; d.frames = 935; d.seconds = 5;
      d.gpu = 46; d.game = 96; d.render = 41; d.process = 22; d.machine = 31; d.cores = 16; d.heapUsed = 3.1F; d.heapMax = 8F;
      d.power = "power 214 W: CPU 82 W + GPU 132 W   1.1 J/frame";
      d.verdict = "below cap: game thread bound: chunk bakes 21 %, zombies 9 %";
      d.verdictTone = 1;
      d.stacks = 125;
      d.waitPct = 24;
      d.rows = List.of(row(0, "render", 48, 21, ""), row(1, "frame hand-off wait", 21, 21, "SpriteRenderer.pushFrameDown 21 %"),
            row(1, "chunk bakes", 12, 0, "FBORenderCell.renderOneLevel 5 %  IsoSprite.render 3 %"), row(1, "characters draw", 5, 0, "IsoZombie.render 2 %"),
            row(1, "Lua UI", 4, 0, "KahluaThread.luaMainloop 3 %"), row(0, "update", 41, 2, ""), row(1, "zombies", 14, 1, "IsoZombie.updateInternal 4 %"),
            row(1, "player", 8, 0, "IsoPlayer.updateLOS 3 %"), row(1, "Lua events", 6, 0, "Event.trigger 5 %"), row(0, "lighting", 7, 0, ""), row(0, "other", 4, 0, ""));
      GameThreadProfile.Node root = new GameThreadProfile.Node("game thread");
      root.count = 1000;
      grow(root, new Random(3), 0);
      d.flameBoxes = GameThreadProfile.boxes(root);
      d.threadNames = new String[] {"MainThread", "main", "pzopt-frame-1", "pzopt-frame-2", "LightingThread"};
      d.threadLoads = new float[] {96, 41, 22, 21, 8};
      if (mods > 0) {
         d.modsEnabled = true;
         d.lua = lua(mods);
      }
      return d;
   }

   private static GameThreadProfile.Row row(int depth, String n, float p, float w, String hint) {
      return new GameThreadProfile.Row(depth, n, p, w, hint);
   }

   private static final String[][] TOP = {{"GameWindow.renderInternal", "GameWindow.logic", "LightingThread.update"},
      {"IngameState.render", "IsoWorld.render", "IsoCell.render", "pzopt.BakeScheduler.run", "UIManager.render", "IsoZombie.update", "IsoPlayer.update"}};

   static void grow(GameThreadProfile.Node n, Random r, int depth) {
      if (depth > 16 || n.count < 6) return;
      int left = n.count;
      for (int i = 0; i < 4 && left > 3; i++) {
         int c = depth == 0 ? new int[] {520, 380, 70, 10}[i] : Math.round(left * (0.35F + 0.6F * r.nextFloat()));
         if (c < 2 || c > left || depth == 0 && i == 3) break;
         String[] names = TOP[Math.min(depth, 1)];
         GameThreadProfile.Node k = n.kid(depth == 0 ? names[i] : names[r.nextInt(names.length)] + (depth > 1 ? (char)('A' + r.nextInt(9)) : ""));
         k.count += c;
         left -= c;
         grow(k, r, depth + 1);
      }
   }

   private static final String[] NAMES = {"Common Sense", "Authentic Z", "Мод погоды", "KI5 Vehicles Core", "True Music", "Proximity Inventory", "Simple Read While Walking", "Brita's Weapon Pack",
      "Horde Night", "A Very Long Mod Name That Nobody Would Want To Read On A Panel Like This One", "Map Symbols Plus", "Noir's Attachments", "Skill Recovery Journal", "Car Repair Overhaul"};

   private static ModLuaLive.View lua(int n) {
      ModLuaLive.View v = new ModLuaLive.View();
      v.frameMs = 5.34;
      v.slowFrameMs = 14.2;
      v.frames = 935;
      v.slowFrames = 9;
      v.modsRan = n;
      ArrayList<ModLuaLive.Mod> l = new ArrayList<>();
      String[][] fn = {{"onPlayerUpdate", "CS_Main.lua:212", "OnPlayerUpdate"}, {"prerender", "CS_InventoryPane.lua:88", "UI prerender"}, {"getNearby", "CS_Util.lua:14", "OnTick"}, {"isValid", "CS_Util.lua:40", "OnTick"}};
      for (int i = 0; i < n; i++) {
         ModLuaLive.Mod m = new ModLuaLive.Mod();
         m.mod = true;
         m.name = m.id = NAMES[i % NAMES.length];
         m.own = 0.62 / (1 + i * 0.8);
         m.with = m.own * 1.7;
         m.slow = i == 1 ? 3.1 : m.own * 1.2;
         m.max = i == 1 ? 9.8 : m.own * 4;
         m.calls = 3.2 + i * 7;
         ArrayList<ModLuaLive.Func> fs = new ArrayList<>();
         for (int k = 0; k < fn.length; k++) {
            ModLuaLive.Func f = new ModLuaLive.Func();
            f.name = fn[k][0];
            f.file = fn[k][1];
            f.event = fn[k][2];
            f.ms = m.own * (0.5 / (k + 1));
            fs.add(f);
         }
         m.functions = fs;
         v.modsMs += m.own;
         l.add(m);
      }
      ModLuaLive.Mod g = new ModLuaLive.Mod();
      g.id = "game";
      g.name = "Project Zomboid";
      g.own = g.with = 0.44;
      g.slow = 0.6;
      g.max = 2.2;
      g.calls = 310;
      l.add(g);
      v.luaMs = v.modsMs + g.own;
      v.origins = l;
      ArrayList<ProfPanel.Box> b = new ArrayList<>();
      b.add(new ProfPanel.Box(0, 1, 0, "mod Lua", ProfPanel.T_ROOT));
      float x = 0;
      Random r = new Random(5);
      for (int i = 0; i < Math.min(n, 9); i++) {
         float w = (1 - x) * 0.4F;
         b.add(new ProfPanel.Box(x, x + w, 1, NAMES[i], ProfPanel.T_MOD));
         b.add(new ProfPanel.Box(x, x + w * 0.7F, 2, "OnPlayerUpdate", ProfPanel.T_EVENT));
         b.add(new ProfPanel.Box(x + w * 0.7F, x + w, 2, "UI prerender", ProfPanel.T_EVENT));
         b.add(new ProfPanel.Box(x, x + w * 0.66F, 3, "onPlayerUpdate  CS_Main.lua:212", ProfPanel.T_MOD_FN));
         b.add(new ProfPanel.Box(x, x + w * 0.4F, 4, "getNearby  CS_Util.lua:14", ProfPanel.T_MOD_FN));
         b.add(new ProfPanel.Box(x, x + w * 0.2F, 5, "IsoCell.getGridSquare", ProfPanel.T_JAVA));
         b.add(new ProfPanel.Box(x + w * 0.4F, x + w * 0.62F, 4, "refreshBackpacks  ISInventoryPage.lua:1250", ProfPanel.T_GAME_FN));
         x += w;
      }
      v.flame = b;
      return v;
   }

   /** A recording's figures: a minute near 4.2 ms with a stutter in the middle; {@code seed} 2 is a slower run. */
   static OverlayRecorder.Summary recording(int seed, boolean mods) {
      Random r = new Random(seed);
      int n = 14000;
      float[] v = new float[n * 8];
      for (int i = 0; i < n; i++) {
         float ms = (seed == 2 ? 4.6F : 4.1F) + r.nextFloat() * 0.5F;
         if (r.nextInt(300) == 0 || i > 6000 && i < 6400 && r.nextInt(6) == 0) {
            ms = 9F + r.nextFloat() * (seed == 2 ? 20F : 12F);
         }
         int o = i * 8;
         v[o] = ms;
         v[o + 1] = 2.1F;
         v[o + 2] = 31F;
         v[o + 3] = 62F;
         v[o + 4] = 88F;
         v[o + 5] = 54F;
         v[o + 6] = 58F;
         v[o + 7] = 212F;
      }
      OverlayRecorder.Summary s = OverlayRecorder.summarize(v, 1000.0 / 240);
      s.file = "2026-12-20_21-3" + seed + "-07.csv";
      if (mods) {
         s.modsMs = seed == 2 ? 1.31 : 0.92;
         s.mods = java.util.List.of(new String[] {"Better Sorting", "0.412"}, new String[] {"Common Sense", "0.221"},
               new String[] {"Fancy Handwork", "0.118"}, new String[] {"Mod Options", "0.083"}, new String[] {"Expanded Helicopter Events", "0.051"});
      }
      return s;
   }
}
