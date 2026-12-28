package pzopt;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoWindow;
import zombie.iso.sprite.IsoSpriteManager;

/**
 * Harness rig {@code liquid_rig=clean} (2026-12-28): is the liquid's blood cleaned as the game's own is? A corner of a room is put up on
 * open ground: a north wall (squares 0 .. 7 | 0: the corner piece, wall, a fridge before a wall, a door, wall, a window, a wall a player built,
 * wall) and a west wall (0 | 1 .. 5). {@code clean_steps}, one after the other, each until the player's actions are done and
 * {@code clean_wait} (1.2) s more:
 * {@code blood} (blows at each of them), {@code drops} (a few small drops on the wall 7 | 0), {@code see} (what lies on the GPU, face by
 * face, against what the game offers), {@code menu:x:y} (the game's own way: the menu of the wall there, Clean Stains, the cursor,
 * ISCleanBlood), {@code all} (the same without the menu, at once, wherever something is offered), {@code wall:x:y} (IsoObject.cleanWallBlood),
 * {@code paint:x:y} (ISPaintAction), {@code plaster:x:y} (ISPlasterAction), {@code door} (opened or shut), {@code away}, {@code back}, {@code stay}. Lines {@code harness: clean: ... epoch_ms=}.
 */
final class LiquidCleanRig {
   private LiquidCleanRig() {
   }

   private static final int W = 8, H = 6;
   private static final String[] FACES = {"floor", "north", "west", "things", "things^", "door", "door^", "open", "open^"};
   private static String[] steps;
   private static int at = -1, x0, y0, z0, looks, todo;
   private static long until, begun, since;
   private static double wait;
   private static boolean built, clicked;
   private static LiquidLook look;
   private static final List<Integer> squares = new ArrayList<>();

   static boolean active() {
      return "clean".equals(HarnessFlags.get("liquid_rig", "").trim());
   }

   static void start(long nowNs) {
      steps = HarnessFlags.get("clean_steps", "blood,see,menu:1:0,see,all,see").trim().split("[, ]+");
      wait = Double.parseDouble(HarnessFlags.get("clean_wait", "1.2").trim());
      until = nowNs + 500_000_000L;
   }

   private static IsoGridSquare sq(int x, int y) {
      return IsoPlayer.getInstance().getCell().getGridSquare(x0 + x, y0 + y, z0);
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (steps == null || p == null || at >= steps.length || nowNs < until) {
         return;
      }
      if (!built) {
         built = true;
         until = nowNs + 2_500_000_000L;
         if (!build(p)) {
            Log.warn("harness: clean: no open ground");
            steps = null;
         }
         return;
      }
      if (at >= 0 && !done(p, steps[at], nowNs)) {
         until = nowNs + (long)((steps[at].equals("all") ? 0.15 : 0.3) * 1e9);
         return;
      }
      if (++at < steps.length) {
         begun = nowNs;
         until = nowNs + (long)(wait * 1e9);
         Log.info("harness: clean: step " + steps[at] + " epoch_ms=" + System.currentTimeMillis());
         step(p, steps[at].split(":"));
      } else {
         Log.info("harness: clean: end " + Liquid.stats().replace('\n', ' ') + " epoch_ms=" + System.currentTimeMillis());
      }
   }

   private static boolean done(IsoPlayer p, String step, long nowNs) {
      if (nowNs - begun > 14_000_000_000L && !step.equals("all")) {
         Log.warn("harness: clean: " + step + " does not end");
         p.StopAllActionQueue();
         return true;
      }
      if (!p.getCharacterActions().isEmpty() || p.getPath2() != null) {
         if (!step.equals("all") || nowNs - since < 6_000_000_000L) {
            return false;
         }
         Log.warn("harness: clean: square " + squares.get(todo - 1) % W + "," + squares.get(todo - 1) / W + " takes too long: " + p.getCharacterActions() + " " + p.getPath2());
         lua("ISTimedActionQueue.clear(...)", p);
      }
      if (step.startsWith("menu") && !clicked) { // (the entry makes the player stand up first: the cursor comes some frames later)
         if (p.getCell().getDrag(p.getIndex()) == null) {
            return false;
         }
         clicked = true;
         String[] k = step.split(":");
         IsoGridSquare s = sq(Integer.parseInt(k[1]), Integer.parseInt(k[2]));
         lua("""
            local p, x, y, z = ...
            local n = p:getPlayerNum()
            local d = getCell():getDrag(n)
            local s = getCell():getGridSquare(x, y, z)
            local good = d and d.isValid and s and d:isValid(s)
            print("harness: clean: the cursor on it is " .. (good and "good" or "BAD"))
            if good and d.create then d:create(x, y, z, false, "") end
            getCell():setDrag(nil, n)
            """, p, (double)s.x, (double)s.y, (double)s.z);
         return false;
      }
      if (step.startsWith("see")) {
         if (look.looks == looks) {
            return false;
         }
         if (looks >= 0) {
            seen();
            looks = -1;
         }
         return true;
      }
      if (step.equals("all")) {
         while (todo < squares.size()) {
            int k = squares.get(todo++), x = k % W, y = k / W;
            if (offered(sq(x, y))) {
               since = nowNs;
               p.teleportTo(x0 + Math.max(x, 1) + 0.5F, y0 + Math.max(y, 1) + 0.6F, z0);
               lua("""
                  local p, s = ...
                  if p and s and ISWorldObjectContextMenu.canCleanBlood(p, s) then ISWorldObjectContextMenu.doCleanBlood(p, s) end
                  local q = ISTimedActionQueue.getTimedActionQueue(p)
                  for _, a in ipairs(q and q.queue or {}) do -- the same action, over sooner
                     if a.Type == "ISCleanBlood" then
                        a.maxTime = 5
                        if a.action then a.action:setTime(5) end
                     end
                  end
                  """, p, sq(x, y));
               return false;
            }
         }
      }
      return true;
   }

   private static boolean offered(IsoGridSquare s) {
      return s != null && s.haveStains();
   }

   private static void step(IsoPlayer p, String[] k) {
      IsoCell c = p.getCell();
      int x = k.length > 2 ? Integer.parseInt(k[1]) : 0, y = k.length > 2 ? Integer.parseInt(k[2]) : 0;
      IsoGridSquare s = sq(x, y);
      switch (k[0]) {
         case "blood" -> {
            float a = y0 + 1.3F;
            LiquidRig.gore(c, x0 + 1.5F, a, z0, 0.55F, 0F, -1.5F, 4);
            LiquidRig.gore(c, x0 + 1.1F, y0 + 1.1F, z0, 0.6F, -1.2F, -1.2F, 4);
            LiquidRig.gore(c, x0 + 1.3F, y0 + 3.5F, z0, 0.5F, -1.5F, 0F, 4);
            LiquidRig.gore(c, x0 + 2.5F, a + 0.4F, z0, 0.6F, 0F, -1.4F, 4);
            LiquidRig.gore(c, x0 + 3.5F, a, z0, 0.5F, 0F, -1.5F, 4);
            LiquidRig.gore(c, x0 + 5.5F, a, z0, 0.55F, 0F, -1.5F, 4);
            LiquidRig.gore(c, x0 + 6.5F, a, z0, 0.5F, 0F, -1.5F, 4);
         }
         case "drops" -> {
            for (int i = 0; i < 6; i++) {
               Liquid.speck(x0 + 7.15F + 0.12F * i, y0 + 0.4F, z0, 0.8F + 0.13F * i);
            }
         }
         case "see" -> {
            look = look == null ? new LiquidLook(true) : look;
            looks = look.looks;
            look.look();
         }
         case "menu" -> {
            IsoObject o = null;
            for (int i = 0; i < s.getObjects().size(); i++) {
               o = s.getObjects().get(i).getProperties() != null && (s.getObjects().get(i).getProperties().has(IsoFlagType.cutN) || s.getObjects().get(i).getProperties().has(IsoFlagType.cutW)) ? s.getObjects().get(i) : o;
            }
            Log.info("harness: clean: menu of " + (o == null ? null : o.getSprite().getName()) + " at " + x + "," + y + ": blood " + s.haveBlood() + " wall " + s.haveBloodWall() + " floor " + s.haveBloodFloor());
            clicked = o == null;
            lua(o == null ? "print('harness: clean: no wall to click')" : """
               local p, o = ...
               local n = p:getPlayerNum()
               local c = ISWorldObjectContextMenu.createMenu(n, {o}, 200, 200, false)
               local found
               for i = 1, c and c.numOptions and c.numOptions - 1 or 0 do
                  local e = c.options and c.options[i]
                  if e and e.name == getText("ContextMenu_CleanStains") then found = e end
               end
               if c and c.hideAndChildren then c:hideAndChildren() end
               print("harness: clean: the menu " .. (found and "has" or "DOES NOT HAVE") .. " Clean Stains")
               if not found or not found.onSelect then return end
               found.onSelect(found.target, found.param1, found.param2, found.param3, found.param4, found.param5, found.param6, found.param7, found.param8, found.param9, found.param10)
               """, p, o);
         }
         case "all" -> {
            squares.clear();
            todo = 0;
            for (int i = 0; i < W * H; i++) {
               squares.add(i);
            }
         }
         case "wall" -> wall(s).cleanWallBlood();
         case "paint" -> lua("local p, o = ...; if not o or not o:getProperties() then print('harness: clean: nothing to paint') return end; o:getProperties():set('PaintingType', 'wall'); ISTimedActionQueue.add(ISPaintAction:new(p, o, nil, 'PaintYellow'))", p, wall(s));
         case "plaster" -> lua("local p, o = ...; if not o or not o.pzoptPlastered then print('harness: clean: nothing to plaster') return end; local a = ISPlasterAction:new(p, o, nil); a.isValid = function() return true end; a.complete = function() return true end; ISTimedActionQueue.add(a)", p, wall(s)); // (the look of the wall stays: only a player's own wall frame has a plastered one)
         case "door" -> ((IsoDoor)sq(3, 0).getDoorOrWindow(true)).ToggleDoorSilent();
         case "away" -> p.teleportTo(x0 - 120F, y0 + 3F, z0);
         case "back" -> p.teleportTo(x0 + 4.5F, y0 + 3.5F, z0);
         default -> {
         }
      }
   }

   private static IsoObject wall(IsoGridSquare s) {
      for (int i = 0; i < s.getObjects().size(); i++) {
         var q = s.getObjects().get(i).getProperties();
         if (q != null && (q.has(IsoFlagType.WallN) || q.has(IsoFlagType.WallW) || q.has(IsoFlagType.WallNW))) {
            return s.getObjects().get(i);
         }
      }
      return s.getFloor();
   }

   /** A line a square: what lies there, whether it is to be seen, and what the game says. */
   private static void seen() {
      TreeMap<Integer, StringBuilder> by = new TreeMap<>();
      int bad = 0, shown = 0, extra = 0;
      for (LiquidLook.Page q : look.pages.values()) {
         int x = q.x() - x0, y = q.y() - y0;
         if (x >= -1 && y >= -1 && x < W + 1 && y < H + 2 && q.level() == z0) {
            by.computeIfAbsent((y + 8) * 64 + x + 8, k -> new StringBuilder()).append(String.format(Locale.ROOT, " %s %.3f mm %.2f ml%s,", FACES[q.face()], q.most(), q.ml(), q.most() < LiquidPage.SEEN ? " (not to be seen)" : ""));
         }
      }
      for (int y = -1; y < H + 2; y++) {
         for (int x = -1; x < W + 1; x++) {
            IsoGridSquare s = sq(x, y);
            StringBuilder b = by.get((y + 8) * 64 + x + 8);
            if (s == null) {
               continue;
            }
            boolean wall = s.haveBloodWall(), floor = s.haveBloodFloor(), hw = false, hf = false;
            for (int f = 0; f < 9; f++) {
               LiquidLook.Page q = look.pages.get(LiquidPage.key(s.x, s.y, s.z, f));
               hw |= f > 0 && q != null && q.most() >= LiquidPage.SEEN;
               hf |= f == 0 && q != null && q.most() >= LiquidPage.SEEN;
            }
            shown += hw || hf ? 1 : 0;
            String r = hw && !wall || hf && !floor ? " MISSED" : wall && !hw ? " wall offered for nothing" : "";
            bad += r.equals(" MISSED") ? 1 : 0;
            extra += r.startsWith(" wall") ? 1 : 0;
            if (!r.isEmpty() || b != null && steps[at].equals("see:all")) {
               Log.info("harness: clean: " + x + "," + y + ":" + (b == null ? " nothing," : b) + " offered: wall " + wall + " floor " + floor + r);
            }
         }
      }
      Log.info("harness: clean: seen: " + shown + " squares with blood to be seen, " + bad + " of them not offered, " + extra + " walls offered for nothing epoch_ms=" + System.currentTimeMillis());
   }

   private static boolean build(IsoPlayer p) {
      int cx = p.getXi(), cy = p.getYi();
      z0 = p.getZi();
      double best = 1e9;
      String to = HarnessFlags.get("clean_at", "").trim(); // x,y: there (a second run on a kept save: what stands there is not put up again)
      IsoCell c = p.getCell();
      if (!to.isEmpty()) {
         x0 = Integer.parseInt(to.split(",")[0].trim());
         y0 = Integer.parseInt(to.split(",")[1].trim());
         best = 0;
      }
      for (int y = cy - 60; y <= cy + 60 && to.isEmpty(); y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            double d = Math.hypot(x - cx, y - cy);
            boolean ok = d < best;
            for (int j = -1; ok && j <= H + 1; j++) {
               for (int i = -1; ok && i <= W; i++) {
                  IsoGridSquare s = c.getGridSquare(x + i, y + j, z0);
                  ok = s != null && s.TreatAsSolidFloor() && s.has(IsoFlagType.exterior) && !s.isSolid() && !s.isSolidTrans() && s.getTree() == null && s.getObjects().size() <= 2 && !s.has(IsoFlagType.collideN) && !s.has(IsoFlagType.collideW);
               }
            }
            if (ok) {
               best = d;
               x0 = x;
               y0 = y;
            }
         }
      }
      Log.info("harness: clean: the walls at " + x0 + "," + y0 + "," + z0);
      if (best == 1e9) {
         return false;
      }
      if (sq(1, 0) != null && wall(sq(1, 0)) == sq(1, 0).getFloor()) {
         String t = "walls_interior_house_02_";
         sq(0, 0).addTileObject(t + 50);
         for (int x = 1; x < W; x++) {
            if (x == 6) {
               sq(x, 0).AddSpecialObject(new IsoThumpable(c, sq(x, 0), t + 49, true, null));
            } else {
               sq(x, 0).addTileObject(x == 3 ? t + 59 : x == 5 ? t + 57 : t + 49);
            }
         }
         for (int y = 1; y < H; y++) {
            sq(0, y).addTileObject(t + 48);
         }
         sq(3, 0).AddSpecialObject(new IsoDoor(c, sq(3, 0), "fixtures_doors_01_1", true));
         sq(5, 0).AddSpecialObject(new IsoWindow(c, sq(5, 0), IsoSpriteManager.instance.getSprite("fixtures_windows_01_1"), true));
         sq(2, 0).addTileObject("appliances_refrigeration_01_0");
         for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
               sq(x, y).RecalcAllWithNeighbours(true);
               sq(x, y).invalidateRenderChunkLevel(~0L);
            }
         }
      }
      for (String n : new String[] {"Base.Bleach", "Base.Bleach", "Base.Bleach", "Base.Sponge"}) {
         InventoryItem it = InventoryItemFactory.CreateItem(n);
         p.getInventory().AddItem(it);
         if (it.getFluidContainer() != null) {
            it.getFluidContainer().setCapacity(50F);
            it.getFluidContainer().addFluid(zombie.entity.components.fluids.FluidType.Bleach, 40F);
         }
      }
      p.teleportTo(x0 + 4.5F, y0 + 3.5F, z0);
      p.setDir(zombie.iso.IsoDirections.N);
      return true;
   }

   private static void lua(String code, Object... a) {
      try {
         Object f = se.krka.kahlua.luaj.compiler.LuaCompiler.loadstring(code, "pzopt-clean-rig", zombie.Lua.LuaManager.env);
         Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, a);
         if (r == null || r.length == 0 || r[0] != Boolean.TRUE) {
            Log.warn("harness: clean: " + code + ": " + java.util.Arrays.toString(r));
         }
      } catch (Exception e) {
         Log.warn("harness: clean: " + code + ": " + e);
      }
   }
}
