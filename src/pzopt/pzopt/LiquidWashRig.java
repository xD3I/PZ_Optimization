package pzopt;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import zombie.characterTextures.BloodBodyPartType;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.iso.objects.IsoZombieGiblets;

/**
 * Harness rig {@code liquid_rig=wash} (2026-12-23, pzopt.LiquidWash): the player in white clothes, a bag on the back, an axe in the
 * hands, is bloodied by the game's gore and washes at a bucket of water through the game's own Lua timed actions. {@code wash_steps}, one
 * after the other, each until its actions are done and {@code wash_wait} (1.5) s more:
 * {@code dress} (as above), {@code blood} (six blows, blood on the axe), {@code self:<litres>} (ISWashYourself; fewer litres than parts: only
 * those), {@code jacket trousers shoes shirt bag weapon} (ISWashClothing), {@code off:<thing>} / {@code on:<thing>} (undressed, dressed),
 * {@code hood} (ISClothingExtraAction), {@code show:<thing>} (into the hand / out of it), {@code car} (blood at the nearest car, its
 * count of it logged), {@code stay}, {@code blank} (the game's own blood set to 0 by hand where the liquid's is: a mod's washing). Each step logs what lies on the
 * player before and after ({@code harness: wash: ... epoch_ms=}).
 */
final class LiquidWashRig {
   private LiquidWashRig() {
   }

   private static final String[][] CLOTHES = {{"shirt", "Base.Tshirt_WhiteLongSleeveTINT"}, {"trousers", "Base.Trousers_WhiteTINT"}, {"shoes", "Base.Shoes_TrainerTINT"}, {"jacket", "Base.HoodieDOWN_WhiteTINT"}, {"bag", "Base.Bag_NormalHikingBag"}};
   private static String[] steps;
   private static int at = -1, blows;
   private static long until, nextBlow;
   private static double wait;
   private static boolean car;

   static boolean active() {
      return "wash".equals(HarnessFlags.get("liquid_rig", "").trim());
   }

   static void start(long nowNs) {
      steps = HarnessFlags.get("wash_steps", "dress,blood,self:3,self:20,jacket,off:trousers,trousers,on:trousers,weapon,bag").trim().split("[, ]+");
      wait = Double.parseDouble(HarnessFlags.get("wash_wait", "1.5").trim());
      until = nowNs + 2_500_000_000L;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (steps == null || p == null || at >= steps.length) {
         return;
      }
      if (blows > 0) {
         if (nowNs >= nextBlow) {
            nextBlow = nowNs + 300_000_000L;
            blow(p, --blows);
            until = nowNs + 2_000_000_000L;
         }
         return;
      }
      if (!p.getCharacterActions().isEmpty()) {
         until = nowNs + (long)(wait * 1e9);
      }
      if (nowNs < until) {
         return;
      }
      if (at >= 0) {
         log("after " + steps[at], p);
      }
      if (++at < steps.length) {
         until = nowNs + (long)(wait * 1e9);
         log("before " + steps[at], p);
         step(p, steps[at]);
      } else {
         Log.info("harness: wash: end " + LiquidBody.stats() + " epoch_ms=" + System.currentTimeMillis());
      }
   }

   private static void log(String what, IsoPlayer p) {
      Log.info(String.format(Locale.ROOT, "harness: wash: %s: %s epoch_ms=%d", what, LiquidWash.describe(p), System.currentTimeMillis()));
   }

   private static InventoryItem find(IsoPlayer p, String thing) {
      if (thing.equals("weapon")) {
         return p.getInventory().FindAndReturn("Axe");
      }
      for (String[] c : CLOTHES) {
         if (c[0].equals(thing)) {
            InventoryItem it = p.getInventory().FindAndReturn(c[1].substring(5));
            return it == null && thing.equals("jacket") ? p.getInventory().FindAndReturn("HoodieUP_WhiteTINT") : it;
         }
      }
      return null;
   }

   private static void lua(String code, Object... a) {
      try {
         Object f = se.krka.kahlua.luaj.compiler.LuaCompiler.loadstring(code, "pzopt-wash-rig", zombie.Lua.LuaManager.env);
         Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, a);
         if (r == null || r.length == 0 || r[0] != Boolean.TRUE) {
            Log.warn("harness: wash: " + code + ": " + java.util.Arrays.toString(r));
         }
      } catch (Exception e) {
         Log.warn("harness: wash: " + code + ": " + e);
      }
   }

   private static void step(IsoPlayer p, String step) {
      String[] k = step.split(":");
      InventoryItem it = find(p, k.length > 1 ? k[1] : k[0]);
      switch (k[0]) {
         case "dress" -> dress(p);
         case "blood" -> {
            blows = 6;
            nextBlow = 0L;
         }
         case "self" -> lua("local p, s = ...; ISTimedActionQueue.add(ISWashYourself:new(p, s))", p, bucket(p, k.length > 1 ? Float.parseFloat(k[1]) : 20F));
         case "jacket", "trousers", "shoes", "shirt", "bag", "weapon" -> lua("local p, s, i = ...; ISWorldObjectContextMenu.onWashClothing(p, s, p:getInventory():getSoapList(nil, true), nil, i)", p, bucket(p, 20F), it);
         case "off" -> {
            Scene.unpinWorn(it);
            p.removeWornItem(it);
            p.resetModelNextFrame();
         }
         case "on" -> {
            p.setWornItem(it instanceof InventoryContainer c ? c.canBeEquipped() : it.getBodyLocation(), it);
            p.resetModelNextFrame();
         }
         case "show" -> {
            p.setPrimaryHandItem(p.getPrimaryHandItem() == it ? null : it);
            p.setSecondaryHandItem(null);
            p.resetEquippedHandsModels();
         }
         case "hood" -> lua("local p, i = ...; ISTimedActionQueue.add(ISClothingExtraAction:new(p, i, 'Base.HoodieUP_WhiteTINT'))", p, it);
         case "car" -> car(p);
         case "blank" -> {
            for (int i = 0; i < LiquidWash.PARTS; i++) {
               p.getHumanVisual().setBlood(BloodBodyPartType.FromIndex(i), 0F);
            }
         }
         default -> {
         }
      }
   }

   private static void dress(IsoPlayer p) {
      List<InventoryItem> old = new ArrayList<>(p.getInventory().getItemsFromCategory("Clothing"));
      old.addAll(p.getInventory().getItemsFromCategory("Container"));
      p.clearWornItems();
      for (InventoryItem it : old) {
         Scene.unpinWorn(it); // (the harness puts back on what falls off)
         p.getInventory().Remove(it);
      }
      p.getHumanVisual().removeBlood();
      p.getHumanVisual().removeDirt();
      for (String[] c : CLOTHES) {
         InventoryItem it = InventoryItemFactory.CreateItem(c[1]);
         if (it.getVisual() != null) {
            it.getVisual().setTint(new zombie.core.ImmutableColor(1F, 1F, 1F));
         }
         p.getInventory().AddItem(it);
         p.setWornItem(it instanceof InventoryContainer b ? b.canBeEquipped() : it.getBodyLocation(), it);
      }
      for (int i = 0; i < 4; i++) {
         p.getInventory().AddItem(InventoryItemFactory.CreateItem("Base.Soap2"));
      }
      InventoryItem axe = InventoryItemFactory.CreateItem("Base.Axe");
      p.getInventory().AddItem(axe);
      p.setPrimaryHandItem(axe);
      p.setSecondaryHandItem(axe);
      p.resetEquippedHandsModels();
      p.resetModelNextFrame();
      p.setDir(zombie.iso.IsoDirections.SE);
   }

   private static void blow(IsoPlayer p, int n) {
      float a = n * 2.1F, c = (float)Math.cos(a), s = (float)Math.sin(a), h = n % 3 == 0 ? 0.55F : n % 3 == 1 ? 0.4F : 0.2F;
      for (int i = 0; i < 3; i++) {
         new IsoZombieGiblets(IsoZombieGiblets.GibletType.A, p.getCell(), p.getX() - c * 0.12F, p.getY() - s * 0.12F, p.getZi() + h, c * 1.4F, s * 1.4F);
      }
      if (p.getPrimaryHandItem() instanceof zombie.inventory.types.HandWeapon w) {
         w.setBloodLevel(w.getBloodLevel() + 0.15F);
         p.resetEquippedHandsModels();
      }
      if (n % 2 == 0) {
         p.addBlood(null, false, true, false); // the game's own beside it
      }
   }

   private static IsoWorldInventoryObject bucket;

   /** A bucket with so much water before the player, towards the camera. */
   private static IsoWorldInventoryObject bucket(IsoPlayer p, float litres) {
      IsoGridSquare s = p.getCell().getGridSquare(p.getXi() + 1, p.getYi() + 1, p.getZi());
      if (bucket == null || bucket.getSquare() == null) {
         InventoryItem it = InventoryItemFactory.CreateItem("Base.Bucket");
         s.AddWorldInventoryItem(it, 0.2F, 0.2F, 0F);
         bucket = it.getWorldItem();
      }
      var f = bucket.getFluidContainer() == null ? bucket.getItem().getFluidContainer() : bucket.getFluidContainer(); // (on the ground the object has it)
      f.setCapacity(Math.max(litres, 10F));
      f.Empty();
      f.addFluid(zombie.entity.components.fluids.FluidType.Water, litres);
      return bucket;
   }

   private static void car(IsoPlayer p) {
      zombie.vehicles.BaseVehicle best = null;
      for (zombie.vehicles.BaseVehicle v : p.getCell().getVehicles()) {
         best = best == null || v.DistToSquared(p) < best.DistToSquared(p) ? v : best;
      }
      if (best == null) {
         Log.warn("harness: wash: no car");
         return;
      }
      if (!car) { // blood flies at its side, then it is washed
         car = true;
         for (int i = 0; i < 8; i++) {
            float dx = best.getX() - p.getX(), dy = best.getY() - p.getY(), l = Math.max(0.1F, (float)Math.hypot(dx, dy));
            Liquid.giblet(p.getX() + 0.3F * dx / l, p.getY() + 0.3F * dy / l, p.getZi() + 0.4F, 2F * dx / l, 2F * dy / l);
         }
      }
      List<String> b = new ArrayList<>();
      for (String side : new String[] {"Front", "Rear", "Left", "Right"}) {
         b.add(side + "=" + best.getBloodIntensity(side));
      }
      Log.info("harness: wash: car " + b + " epoch_ms=" + System.currentTimeMillis());
   }
}
