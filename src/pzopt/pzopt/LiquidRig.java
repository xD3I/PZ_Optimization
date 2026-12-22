package pzopt;

import java.util.Locale;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoZombieGiblets;

/**
 * Harness rig {@code liquid_rig=blood} (2026-12-22, liquidBlood): the same blows, through the game's own gore calls, once per
 * variant. The player stands {@code liquid_back} (3.2) squares in front of the nearest long north wall ({@code liquid_where=out}:
 * a house's outside, {@code in}: a room; {@code door} / {@code window}: the nearest one in a room's north wall. The door is hit shut, opened,
 * hit open and shut again; the window is hit from inside and outside, broken, and hit once more). Every {@code liquid_step} (12) s the next of {@code liquid_variants} is put on:
 * {@code stock} or {@code solver:film:surface}, separated by commas; the blood of the last one is taken away. Blows at 0.5 s
 * (body, towards the wall), 2.5 s (head, along it), 5 s (three at once), 7 s (it bleeds out on the floor). Lines {@code harness:
 * liquid: ... epoch_ms=}; the GPU sections carry the variant's name (liquidSim.<variant>...).
 */
final class LiquidRig {
   private LiquidRig() {
   }

   private static String mode;
   private static String[] variants;
   private static double step, back;
   private static long startNs;
   private static int phase = -1, next;
   private static int wx, wy, wz;
   private static boolean set;
   private static double[] AT = {0.5, 2.5, 5.0, 7.0};
   private static zombie.iso.IsoObject target; // liquid_where=door / window

   static boolean active() {
      if (mode == null) {
         mode = HarnessFlags.get("liquid_rig", "").trim();
      }
      return !mode.isEmpty();
   }

   static void routeStart(IsoPlayer p, long nowNs) {
      if (!active() || p == null) {
         return;
      }
      variants = HarnessFlags.get("liquid_variants", "stock,drops:film:sprites,sph:film:surface,pbf:film:surface,mpm:film:march,flip:film:surface").trim().split("[, ]+");
      step = Double.parseDouble(HarnessFlags.get("liquid_step", "12").trim());
      back = Double.parseDouble(HarnessFlags.get("liquid_back", "3.2").trim());
      startNs = nowNs;
   }

   private static IsoGridSquare sq(int x, int y, int z) {
      return IsoWorld.instance.currentCell.getGridSquare(x, y, z);
   }

   private static boolean clear(int x, int y, int z, boolean out) {
      IsoGridSquare s = sq(x, y, z);
      return s != null && s.TreatAsSolidFloor() && s.has(IsoFlagType.exterior) == out && !s.isSolid() && !s.isSolidTrans() && s.getObjects().size() <= (out ? 3 : 5) && s.getTree() == null;
   }

   /** The nearest shut door or whole window in a north wall with a room (three rows of floor) before it. */
   private static boolean findFitting(IsoPlayer p, boolean window) {
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 1e9;
      for (int y = cy - 45; y <= cy + 45; y++) {
         for (int x = cx - 45; x <= cx + 45; x++) {
            IsoGridSquare s = sq(x, y, z);
            zombie.iso.IsoObject o = s == null || s.has(IsoFlagType.exterior) ? null : s.getDoorOrWindow(true);
            boolean ok = window ? o instanceof zombie.iso.objects.IsoWindow w && !w.isSmashed() && !w.isOpen() && w.getSprite().depthTexture != null && w.HasCurtains() == null : o instanceof zombie.iso.objects.IsoDoor;
            for (int j = window ? 1 : 0; ok && j < 3; j++) {
               ok = clear(x, y + j, z, false) && (j == 0 || !sq(x, y + j, z).has(IsoFlagType.collideN) && sq(x, y + j, z).getDoorOrWindow(true) == null);
            }
            double d = Math.hypot(x - cx, y - cy);
            if (ok && d < best) {
               best = d;
               wx = x - 2;
               wy = y;
               wz = z;
               target = o;
            }
         }
      }
      AT = window ? new double[] {0.5, 3.0, 6.5, 8.0} : new double[] {0.5, 2.5, 5.5, 7.0, 10.5};
      Log.info("harness: liquid: " + (window ? "window " : "door ") + (target == null ? "none" : target.getSprite().getName() + " at " + (wx + 2) + "," + wy + "," + wz));
      return target != null;
   }

   /** The nearest open meadow: eight by eight squares of grass floor, no wall. */
   private static boolean findGrass(IsoPlayer p) {
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 1e9;
      for (int y = cy - 60; y <= cy + 60; y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            double d = Math.hypot(x - cx, y - cy);
            boolean ok = d < best;
            for (int j = 0; ok && j < 8; j++) {
               for (int i = -3; ok && i < 6; i++) {
                  IsoGridSquare s = sq(x + i, y + j, z);
                  String n = s == null || s.getFloor() == null || s.getFloor().getSprite() == null ? null : s.getFloor().getSprite().getName();
                  ok = n != null && n.startsWith("blends_natural_01") && s.has(IsoFlagType.exterior) && s.getTree() == null && !s.isSolid() && !s.isSolidTrans() && !s.has(IsoFlagType.collideN) && !s.has(IsoFlagType.collideW);
               }
            }
            if (ok) {
               best = d;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      Log.info("harness: liquid: grass at " + wx + "," + wy);
      return best < 1e9;
   }

   /** A place among bushes or plants (liquid_where=bush|plants): the most of them where the blows land. */
   private static boolean findPlants(IsoPlayer p, boolean bush) {
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 0;
      for (int y = cy - 60; y <= cy + 60; y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            double n = -Math.hypot(x - cx, y - cy) * 0.01;
            boolean ok = true;
            for (int j = -1; ok && j < 5; j++) {
               for (int i = -1; ok && i < 5; i++) {
                  IsoGridSquare s = sq(x + i, y + j, z);
                  ok = s != null && s.has(IsoFlagType.exterior) && s.getTree() == null && !s.isSolid() && !s.has(IsoFlagType.collideN) && !s.has(IsoFlagType.collideW);
                  for (int k = 0; ok && k < s.getObjects().size(); k++) {
                     zombie.iso.sprite.IsoSprite sp = s.getObjects().get(k).getSprite();
                     if (sp != null && (bush ? sp.isBush : sp.getName() != null && sp.getName().startsWith("d_plants"))) {
                        n += i > 0 && i < 4 && j < 3 ? 2 : 0.5;
                     }
                  }
               }
            }
            if (ok && n > best) {
               best = n;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      Log.info("harness: liquid: " + (bush ? "bushes" : "plants") + " at " + wx + "," + wy + " score " + best);
      return best > 0;
   }

   private static boolean find(IsoPlayer p) {
      String where = HarnessFlags.get("liquid_where", "out").trim();
      if (where.equals("door") || where.equals("window")) {
         return findFitting(p, where.equals("window"));
      }
      if (where.equals("car")) { // (car_rig=N parks them first) the wounds fly at the nearest car's side
         double near = 1e9;
         for (zombie.vehicles.BaseVehicle v : p.getCell().getVehicles()) {
            double d = Math.hypot(v.getX() - p.getX(), v.getY() - p.getY());
            if (d < near) {
               near = d;
               wx = (int)Math.floor(v.getX()) - 1;
               wy = (int)Math.floor(v.getY()) + 1;
               wz = p.getZi();
            }
         }
         return near < 1e9;
      }
      if (where.equals("here")) { // where the run starts: open ground, a lawn
         wx = p.getXi() - 2;
         wy = (int)Math.floor(p.getY() - back);
         wz = p.getZi();
         return true;
      }
      if (where.equals("grass")) {
         return findGrass(p);
      }
      if (where.equals("bush") || where.equals("plants")) {
         return findPlants(p, where.equals("bush"));
      }
      boolean out = !"in".equals(HarnessFlags.get("liquid_where", "out").trim());
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 1e9;
      for (int y = cy - 45; y <= cy + 45; y++) {
         for (int x = cx - 45; x <= cx + 45; x++) {
            boolean ok = true;
            for (int i = 0; ok && i < (out ? 4 : 3); i++) { // four squares of wall, no window or door, three free rows before it
               IsoGridSquare s = sq(x + i, y, z);
               ok = s != null && (s.has(IsoFlagType.WallN) || s.has(IsoFlagType.WallNW)) && !s.has(IsoFlagType.windowN) && !s.has(IsoFlagType.DoorWallN);
               for (int j = 0; ok && j < (out ? 5 : 2); j++) {
                  ok = clear(x + i, y + j, z, out) && (j == 0 || !sq(x + i, y + j, z).has(IsoFlagType.collideN)) && (i == 0 || !sq(x + i, y + j, z).has(IsoFlagType.collideW));
               }
            }
            double d = Math.hypot(x - cx, y - cy);
            if (ok && d < best) {
               best = d;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      return best < 1e9;
   }

   private static void variant(String v) {
      if (target instanceof zombie.iso.objects.IsoDoor d && d.isOpen()) {
         d.ToggleDoorSilent();
      }
      for (int y = -8; y <= 12; y++) {
         for (int x = -10; x <= 14; x++) {
            IsoGridSquare s = sq(wx + x, wy + y, wz);
            if (s != null) {
               s.removeBlood(false, false);
            }
         }
      }
      String[] k = v.split(":");
      Config.LIQUID_BLOOD = !k[0].equals("stock");
      if (Config.LIQUID_BLOOD) {
         Config.LIQUID_SOLVER = java.util.List.of("drops", "sph", "pbf", "mpm", "flip").indexOf(k[0]);
         Config.LIQUID_FILM = java.util.List.of("stain", "film", "pipes", "lbm").indexOf(k[1]);
         Config.LIQUID_SURFACE = java.util.List.of("sprites", "surface", "metaballs", "march", "aniso").indexOf(k[2]);
      }
      if (k.length > 3) {
         Config.LIQUID_GROUND = k.length > 4 && k[4].equals("ground");
         Config.LIQUID_RAIN = java.util.List.of("off", "drops", "splash", "full").indexOf(k[3]);
      } else if (k[0].equals("stock")) {
         Config.LIQUID_RAIN = 0;
         Config.LIQUID_GROUND = false;
      }
      if (k.length > 5) { // the sixth: how much of the wind (%)
         Config.LIQUID_WIND_PCT = Integer.parseInt(k[5]);
      }
      zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
      Log.info(String.format(Locale.ROOT, "harness: liquid: wind %.0f km/h, intensity %.2f, angle %.2f, rain %.2f", cm.getWindspeedKph(), cm.getWindIntensity(), cm.getWindAngleIntensity(), cm.getPrecipitationIntensity()));
      Liquid.restart("." + v.replace(':', '-'));
      Log.info(String.format(Locale.ROOT, "harness: liquid: variant %s at %d,%d,%d epoch_ms=%d", v, wx, wy, wz, System.currentTimeMillis()));
   }

   /** liquid_split=true: a second player at this machine (the game's split screen), a step beside the first; it only stands. */
   private static void split(IsoPlayer p) {
      try {
         IsoCell cell = p.getCell();
         IsoPlayer q = new IsoPlayer(cell, zombie.characters.SurvivorFactory.CreateSurvivor(), wx + 3, (int)(wy + back), wz);
         IsoPlayer.setInstance(p);
         q.dressInRandomOutfit();
         cell.getAddList().remove(q);
         cell.getObjectList().remove(q);
         q.saveFileName = IsoPlayer.getUniqueFileName();
         java.lang.reflect.Method m = zombie.Lua.LuaManager.GlobalObject.class.getDeclaredMethod("addPlayerToWorld", int.class, IsoPlayer.class, boolean.class);
         m.setAccessible(true);
         m.invoke(null, 1, q, false);
         startNs += 3_000_000_000L;
         Log.info("harness: liquid: split screen, a second player at " + (wx + 3) + "," + (int)(wy + back));
      } catch (Exception e) {
         Log.warn("harness: liquid: no second player: " + e);
      }
   }

   private static long crowdNs;

   /** liquid_crowd_blood=S: every zombie within 14 squares takes a wound every S seconds (what liquidBodies costs at worst). */
   private static void crowd(IsoPlayer p, long nowNs) {
      float s = Float.parseFloat(HarnessFlags.get("liquid_crowd_blood", "0").trim());
      if (s <= 0F || p == null || nowNs < crowdNs) {
         return;
      }
      crowdNs = nowNs + (long)(s * 1e9F);
      int n = 0;
      for (zombie.iso.IsoMovingObject o : p.getCell().getObjectList()) {
         if (o instanceof zombie.characters.IsoZombie z && z.DistToSquared(p) < 196F) {
            LiquidBody.blow(p.getCell(), z.getX(), z.getY(), (int)Math.floor(z.getZ()), 1.2F, n % 2 == 0 ? 1F : -1F, n % 3 - 1F, 1F);
            n++;
         }
      }
      Log.info("harness: liquid: crowd wounds " + n + ", " + LiquidBody.stats());
   }

   static void tick(IsoPlayer p, long nowNs) {
      crowd(p, nowNs);
      if (startNs == 0L || p == null || !active()) {
         return;
      }
      if (!set && "car".equals(HarnessFlags.get("liquid_where", "")) && p.getCell().getVehicles().isEmpty() && nowNs < startNs + 6_000_000_000L) {
         return;
      }
      if (!set) {
         set = true;
         if (!find(p)) {
            Log.warn("harness: liquid: no free wall within 45 squares");
            variants = new String[0];
            return;
         }
         p.teleportTo(wx + 2.0F, (float)(wy + back), wz);
         p.setX(wx + 2.0F);
         p.setY((float)(wy + back));
         p.setDir(zombie.iso.IsoDirections.valueOf(HarnessFlags.get("liquid_face", "N").trim())); // SE: towards the camera
         startNs = nowNs + 2_500_000_000L; // the camera and the light arrive
         if (Boolean.parseBoolean(HarnessFlags.get("liquid_split", "false").trim())) {
            split(p);
         }
      }
      double t = (nowNs - startNs) / 1e9;
      int i = (int)Math.floor(t / step);
      if (t < 0 || i >= variants.length) {
         return;
      }
      if (i != phase) {
         phase = i;
         next = 0;
         variant(variants[i]);
      }
      double at = t - i * step;
      if (next == AT.length && at > step - 0.4) {
         next++;
         StringBuilder b = new StringBuilder("harness: liquid: map (cells/light), rows from the wall:");
         for (int y = -1; y < 3; y++) {
            b.append(" |");
            for (int x = -1; x < 5; x++) {
               b.append(' ').append(Liquid.words(wx + x, wy + y, wz));
            }
         }
         Log.info(b.toString());
      }
      while (next < AT.length && at >= AT[next]) {
         blow(next++);
      }
   }

   private static void blow(int n) {
      float x = wx + 2.1F, y = wy + 1.7F;
      IsoCell cell = IsoWorld.instance.currentCell;
      Log.info("harness: liquid: blow " + n + " players " + IsoPlayer.numPlayers + " epoch_ms=" + System.currentTimeMillis());
      String body = HarnessFlags.get("liquid_body", "").trim(); // animal | player: the blows fall on the nearest one (pzopt.LiquidBody)
      if (!body.isEmpty()) {
         zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
         zombie.characters.IsoGameCharacter near = body.equals("player") ? p : null;
         if (near == null) {
            for (zombie.iso.IsoMovingObject o : cell.getObjectList()) {
               if (o instanceof zombie.characters.animals.IsoAnimal q && n == 0) { // beside the player, whole in the picture
                  q.setX(wx + 3.6F);
                  q.setY((float)(wy + back) + 0.4F);
               }
               if (o instanceof zombie.characters.animals.IsoAnimal q && (near == null || q.DistToSquared(p) < near.DistToSquared(p))) {
                  near = q;
               }
            }
         }
         if (near == null) {
            Log.info("harness: liquid: no body to hit yet");
            return;
         }
         if (near != p) {
            p.setDir(zombie.iso.IsoDirections.fromAngle(near.getX() - p.getX(), near.getY() - p.getY())); // what is behind the player's back is not drawn
         }
         float a = n * 2.1F, c = (float)Math.cos(a), s = (float)Math.sin(a);
         String arm = HarnessFlags.get("liquid_weapon", "").trim(); // e.g. Base.Axe: into the player's hands; every blow bloodies it as the game does
         if (!arm.isEmpty()) {
            if (p.getPrimaryHandItem() == null || !arm.equals(p.getPrimaryHandItem().getFullType())) {
               zombie.inventory.InventoryItem it = zombie.inventory.InventoryItemFactory.CreateItem(arm);
               p.getInventory().AddItem(it);
               p.setPrimaryHandItem(it);
               p.setSecondaryHandItem(it.isTwoHandWeapon() ? it : null);
               p.resetEquippedHandsModels();
            } else if (p.getPrimaryHandItem() instanceof zombie.inventory.types.HandWeapon w) {
               w.setBloodLevel(w.getBloodLevel() + 0.15F);
               p.resetEquippedHandsModels();
            }
         }
         Log.info("harness: liquid: hits " + near.getClass().getSimpleName() + " at " + near.getX() + "," + near.getY());
         gore(cell, near.getX() - c * 0.1F, near.getY() - s * 0.1F, 0.3F, c * 1.4F, s * 1.4F, 3);
         return;
      }
      if (target instanceof zombie.iso.objects.IsoDoor d) {
         float e = wx + 2.5F;
         switch (n) {
            case 0 -> gore(cell, e, wy + 1.5F, 0.5F, 0.1F, -1.6F, 4);
            case 1 -> gore(cell, e + 0.3F, wy + 1.4F, 0.55F, -0.4F, -1.6F, 4);
            case 3 -> gore(cell, wx + 3.4F, wy + 0.7F, 0.5F, -1.7F, -0.1F, 5);
            default -> d.ToggleDoorSilent();
         }
         return;
      }
      if (target instanceof zombie.iso.objects.IsoWindow w) {
         float e = wx + 2.5F;
         switch (n) {
            case 0 -> gore(cell, e - 0.15F, wy + 1.5F, 0.5F, 0.1F, -1.6F, 4);
            case 1 -> gore(cell, e + 0.15F, wy - 1.1F, 0.55F, 0F, 1.7F, 4);
            case 2 -> w.smashWindow(false, false);
            default -> gore(cell, e, wy + 1.5F, 0.5F, 0F, -1.8F, 5);
         }
         return;
      }
      switch (n) {
         case 0 -> gore(cell, x, y, 0.45F, -0.25F, -1.5F, 3);
         case 1 -> gore(cell, x, y, 0.62F, -1.4F, -0.7F, 4);
         case 2 -> {
            gore(cell, x - 0.8F, y - 0.2F, 0.5F, 0.6F, -1.9F, 5);
            gore(cell, x, y, 0.5F, 0.1F, -2F, 5);
            gore(cell, x + 0.8F, y - 0.1F, 0.5F, 1.5F, -1.2F, 5);
         }
         default -> {
            for (int i = 0; i < 6; i++) {
               IsoChunk c = sq((int)x, (int)y, wz).getChunk();
               Liquid.bleed(x + 0.25F * (i % 3), y + 0.2F, wz, true);
               c.addBloodSplat(x + 0.25F * (i % 3), y + 0.2F, wz, zombie.core.random.Rand.Next(20));
            }
         }
      }
   }

   private static void gore(IsoCell cell, float x, float y, float z, float vx, float vy, int n) {
      for (int i = 0; i < n; i++) {
         new IsoZombieGiblets(IsoZombieGiblets.GibletType.A, cell, x, y, wz + z, vx, vy);
      }
      sq((int)x, (int)y, wz).getChunk().addBloodSplat(x, y, wz, zombie.core.random.Rand.Next(20)); // splatBloodFloorBig
      Liquid.bleed(x, y, wz, false);
   }

   static void end() {
      if (active()) {
         Log.info(Liquid.stats());
         Log.info("liquid: bodies: " + LiquidBody.stats());
      }
   }
}
