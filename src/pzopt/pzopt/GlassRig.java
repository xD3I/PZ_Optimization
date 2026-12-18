package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoBrokenGlass;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoWindow;

/**
 * Harness rig {@code glass_rig=show|cost|doors|burst} (2026-12-17, glassShatter).
 *
 * <p>Both start by going to the street with the most two-floor homes within 700 squares ({@code glass_where=here}: stay), {@code
 * glass_load} (7) s for its chunks.
 *
 * <p>show: house windows within {@code glass_r} (45) squares are broken one after another, each by another
 * cause ({@code glass_seq}, default {@code bullet,melee,zombie,explosion,upper,behind}; {@code glass_step} 6.2 s each): the
 * player is put in front of the window, the window breaks {@code glass_at} (1.6) s later through the game's own calls. bullet:
 * the gunfire path (addBrokenGlass, then smashWindow) with a pistol in hand; melee: WeaponHit with a crowbar until it gives;
 * zombie: a zombie at the window, Thump until it gives; explosion: a blast outside (the game's own explosions break no
 * window: the rig's call); upper: a first-floor window hit from inside, the glass falls to the ground; behind: hit from
 * outside, the glass falls into the room. Lines {@code harness: glass: ... epoch_ms=}, and GlassShatter's own per window.
 *
 * <p>cost: the player stands where most windows are near; phases of {@code glass_phase} (4) s in turn: 0, 1 and {@code
 * glass_n} (20) windows broken at once, each with the feature on and off ({@code glass_cycles} times 3), the windows whole
 * again after each. One line a phase: frames, mean frame, the game thread's share of the shards.
 *
 * <p>doors: doors of Rosewood's map are destroyed one after another, {@code glass_doors} ({@link #DOORS}) = {@code
 * cause@x,y,N|W[,open][,kind]} separated by spaces or ;: the player beside each ({@code glass_load} s more when it is far), then
 * shot / crowbar / axe: one WeaponHit at its last point of health, zombie: one Thump, sledgehammer: the game's own timed
 * action. kind (sliding, one, two, garage): when the door is not there (each save's ransacked houses are its own), the nearest
 * shut glass door of that kind within 30 squares. {@code +} before an item: the same place, {@code 1.3} s after the one before (a double door's second leaf).
 */
final class GlassRig {
   private GlassRig() {
   }

   private static String mode = null;
   private static final ArrayList<Event> events = new ArrayList<>();
   private static long startNs;
   private static double step, at;
   private static int done = -1, placed = -1;
   private static IsoZombie thumper;

   private static final class Event {
      String cause;
      IsoWindow w;
      float px, py, angle;
      int pz, x, y, z;
      boolean north;
      boolean fromOpposite; // what breaks it stands on the far (north / west) side
   }

   /** A sliding door, a glazed front door, the next one open, a garage door with lights; a shop's double doors, shut and open; a wooden door. */
   private static final String DOORS = "crowbar@7951,11503,W,sliding zombie@7949,11503,N,one sledgehammer@7943,11504,W,open,one axe@7944,11494,W,garage "
      + "bullet@8074,11496,W +crowbar@8074,11497,W sledgehammer@8074,11498,W,open +sledgehammer@8074,11499,W,open";

   private static final class Door {
      String cause, label, kind;
      int x, y;
      boolean north, open;
      double start, when; // seconds: the player goes there, it is destroyed
      boolean gone, done, opened;
      zombie.iso.objects.IsoDoor d;
   }

   private static final ArrayList<Door> doors = new ArrayList<>();

   private static void doorsSetup() {
      double load = Double.parseDouble(HarnessFlags.get("glass_load", "7").trim()), t = 0;
      Door last = null;
      for (String it : HarnessFlags.get("glass_doors", DOORS).trim().split("[ ;]+")) {
         boolean same = it.startsWith("+");
         String[] a = it.substring(same ? 1 : 0).split("@"), b = a[1].split(",");
         Door e = new Door();
         e.cause = a[0];
         e.x = Integer.parseInt(b[0]);
         e.y = Integer.parseInt(b[1]);
         e.north = b[2].equals("N");
         e.open = b.length > 3 && b[3].equals("open");
         e.kind = b.length > 3 && !e.open ? b[3] : b.length > 4 ? b[4] : null;
         if (last != null && !same) {
            t += step;
         }
         if (!same && (last == null || Math.hypot(e.x - last.x, e.y - last.y) > 40)) {
            e.start = t;
            t += load;
         } else {
            e.start = t;
         }
         e.when = same ? last.when + 1.3 : t + at;
         e.label = "door" + (doors.size() + 1) + "-" + e.cause + (e.open ? "-open" : "");
         doors.add(e);
         last = e;
      }
      Log.info("harness: glass: " + doors.size() + " doors, the last at " + last.when + " s");
   }

   private static zombie.iso.objects.IsoDoor door(Door e) {
      IsoGridSquare s = sq(e.x, e.y, 0);
      for (int i = 0; s != null && i < s.getSpecialObjects().size(); i++) {
         if (s.getSpecialObjects().get(i) instanceof zombie.iso.objects.IsoDoor d && d.north == e.north && GlassShatter.panes(d) != null) {
            return d;
         }
      }
      return null;
   }

   /** A sliding door, a garage door, a door with one pane or with two: what a door stands for in the list. */
   private static String kind(String sprite) {
      int[] p = DoorPanes.of(sprite);
      return p == null ? "" : sprite.startsWith("fixtures_doors_01_1") ? "sliding" : sprite.startsWith("walls_garage") ? "garage" : p.length == 2 ? "one" : "two";
   }

   /** The house of the list was ransacked in this save (each save's own): the nearest whole glass door of the same kind, if any. */
   private static zombie.iso.objects.IsoDoor instead(Door e, String want) {
      zombie.iso.objects.IsoDoor best = null;
      double bestD = 1e9;
      for (int y = e.y - 30; y <= e.y + 30; y++) {
         for (int x = e.x - 30; x <= e.x + 30; x++) {
            IsoGridSquare s = sq(x, y, 0);
            for (int i = 0; s != null && i < s.getSpecialObjects().size(); i++) {
               if (s.getSpecialObjects().get(i) instanceof zombie.iso.objects.IsoDoor d && want.equals(kind(d.getSprite().getName())) && !d.isOpen()
                  && !used.contains(d)) {
                  double dd = Math.hypot(x - e.x, y - e.y);
                  if (dd < bestD && (!want.equals("garage") || DoorPanes.of(d.getSprite().getName()).length == 5)) {
                     bestD = dd;
                     best = d;
                  }
               }
            }
         }
      }
      return best;
   }

   private static final java.util.HashSet<zombie.iso.objects.IsoDoor> used = new java.util.HashSet<>();

   private static void doorsTick(IsoPlayer p, double t) {
      for (int i = 0; i < doors.size(); i++) {
         Door e = doors.get(i);
         if (!e.gone && t >= e.start) {
            e.gone = true;
            p.teleportTo(e.x + 0.5F, e.y + 0.5F, 0); // its chunks first
         }
         if (e.gone && !e.opened && t >= (i > 0 && e.when - doors.get(i - 1).when < at ? doors.get(i - 1).when + 0.3 : e.when - at + 0.05)) {
            e.opened = true;
            e.d = door(e);
            if (e.d == null) {
               String want = e.kind;
               e.d = want == null ? null : instead(e, want);
               if (e.d == null) {
                  Log.warn("harness: glass: " + e.label + ": no door at " + e.x + "," + e.y + " and no " + want + " door near");
                  e.done = true;
                  continue;
               }
               Log.info("harness: glass: " + e.label + ": no door at " + e.x + "," + e.y + ", the " + want + " door at " + e.d.getSquare().x + "," + e.d.getSquare().y + " instead");
               e.x = e.d.getSquare().x;
               e.y = e.d.getSquare().y;
               e.north = e.d.north;
            }
            used.add(e.d);
            if (thumper != null) {
               thumper.removeFromWorld();
               thumper.removeFromSquare();
               thumper = null;
            }
            if (e.open && !e.d.isOpen()) {
               e.d.ToggleDoorSilent();
            }
            hand(p, switch (e.cause) {
               case "bullet" -> "Base.Pistol";
               case "axe" -> "Base.Axe";
               case "sledgehammer" -> "Base.Sledgehammer";
               default -> "Base.Crowbar";
            });
            // beyond the door, so that the glass falls towards the camera; a zombie there, the player on the near side
            float off = e.cause.equals("zombie") ? 2.2F : e.cause.equals("bullet") ? -1.7F : -0.85F, along = e.cause.equals("zombie") ? 1.2F : 0.5F;
            place(p, e, off, along);
            Log.info("harness: glass: " + e.label + ": " + e.d.getSprite().getName() + " at " + e.x + "," + e.y + " " + (e.north ? "N" : "W") + (e.d.isOpen() ? " open" : " shut") + ", player to "
               + p.getX() + "," + p.getY());
         }
         if (e.opened && !e.done) {
            float cx = e.x + (e.north || e.open ? 0.5F : 0F), cy = e.y + (e.north && !e.open ? 0F : 0.5F);
            p.setDirectionAngle((float)Math.toDegrees(Math.atan2(cy - p.getY(), cx - p.getX())));
            if (e.cause.equals("sledgehammer") && t >= e.when - 0.9 && p.getCharacterActions().isEmpty()) {
               sledge(p, e);
            }
            if (t >= e.when) {
               e.done = true;
               Log.info("harness: glass: " + e.label + " now, window " + e.x + "," + e.y + ",0 epoch_ms=" + System.currentTimeMillis());
               Stats.mark("glass-" + e.label);
               destroy(p, e);
            }
         }
      }
   }

   private static void place(IsoPlayer p, Door e, float off, float along) {
      float px = e.x + (e.north ? along : off), py = e.y + (e.north ? off : along);
      p.teleportTo(px, py, 0);
      p.setX(px);
      p.setY(py);
      p.setLastX(px);
      p.setLastY(py);
   }

   private static void sledge(IsoPlayer p, Door e) {
      try {
         Object f = se.krka.kahlua.luaj.compiler.LuaCompiler.loadstring("local p, d = ...; ISTimedActionQueue.add(ISDestroyStuffAction:new(p, d))", "pzopt-glass-rig", zombie.Lua.LuaManager.env);
         zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, p, e.d);
      } catch (Exception x) {
         Log.warn("harness: glass: no sledgehammer action: " + x);
      }
   }

   private static void destroy(IsoPlayer p, Door e) {
      zombie.iso.objects.IsoDoor d = e.d;
      switch (e.cause) {
         case "zombie" -> {
            IsoGridSquare o = sq(e.x - (e.north ? 0 : 1), e.y - (e.north ? 1 : 0), 0);
            ArrayList<IsoZombie> l = o == null ? null : zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(o.x, o.y, o.z, 1, null, 50);
            if (l == null || l.isEmpty()) {
               Log.warn("harness: glass: no zombie");
               return;
            }
            thumper = l.get(0);
            thumper.setX(e.x + (e.north ? 0.5F : -0.4F));
            thumper.setY(e.y + (e.north ? -0.4F : 0.5F));
            d.setHealth(0);
            d.Thump(thumper, 1);
         }
         case "sledgehammer" -> {
            if (p.getCharacterActions().isEmpty()) {
               Log.warn("harness: glass: the sledgehammer action is not there");
            } else {
               p.getCharacterActions().get(0).forceComplete(); // done now instead of after its full time
            }
         }
         default -> {
            d.setHealth(1);
            d.WeaponHit(p, p.getPrimaryHandItem() instanceof HandWeapon h ? h : null);
         }
      }
      if (!e.cause.equals("sledgehammer") && d.getObjectIndex() != -1) {
         Log.warn("harness: glass: " + e.label + " is still there");
      }
   }

   static boolean active() {
      if (mode == null) {
         mode = HarnessFlags.get("glass_rig", "").trim();
      }
      return !mode.isEmpty();
   }

   private static IsoGridSquare sq(int x, int y, int z) {
      return IsoWorld.instance.currentCell.getGridSquare(x, y, z);
   }

   private static ArrayList<IsoWindow> windows(int cx, int cy, int r, int z0, int z1) {
      ArrayList<IsoWindow> out = new ArrayList<>();
      for (int z = z0; z <= z1; z++) {
         for (int y = cy - r; y <= cy + r; y++) {
            for (int x = cx - r; x <= cx + r; x++) {
               IsoGridSquare s = sq(x, y, z);
               if (s == null) {
                  continue;
               }
               for (int i = 0; i < s.getSpecialObjects().size(); i++) {
                  if (s.getSpecialObjects().get(i) instanceof IsoWindow w && !w.isDestroyed() && !w.isGlassRemoved() && !w.IsOpen() && !w.isBarricaded()
                     && !w.isInvincible() && w.getOppositeSquare() != null) {
                     out.add(w);
                  }
               }
            }
         }
      }
      return out;
   }

   static void routeStart(IsoPlayer p, long nowNs) {
      if (!active() || p == null) {
         return;
      }
      step = Double.parseDouble(HarnessFlags.get("glass_step", "6.2").trim());
      at = Double.parseDouble(HarnessFlags.get("glass_at", "1.6").trim());
      double load = 0.0;
      if ("doors".equals(mode)) {
         doorsSetup();
      } else if (!"here".equals(HarnessFlags.get("glass_where", "houses").trim()) && toHouses(p)) {
         load = Double.parseDouble(HarnessFlags.get("glass_load", "7").trim());
      }
      startNs = nowNs + (long)(load * 1e9);
   }

   /** The player to the street with the most two-floor homes near (the map's building list: nothing has to be loaded). */
   private static boolean toHouses(IsoPlayer p) {
      ArrayList<int[]> homes = new ArrayList<>();
      for (zombie.iso.BuildingDef b : IsoWorld.instance.getMetaGrid().getBuildings()) {
         if (Math.abs(b.getX() - p.getXi()) > 700 || Math.abs(b.getY() - p.getYi()) > 700) {
            continue;
         }
         boolean bed = false, up = false;
         for (zombie.iso.RoomDef r : b.getRooms()) {
            bed |= "bedroom".equals(r.name);
            up |= r.level == 1 && "bedroom".equals(r.name);
         }
         if (bed) {
            homes.add(new int[] {b.getX() + b.getW() / 2, b.getY() + b.getH() / 2, up ? 3 : 1});
         }
      }
      double best = 0;
      int[] spot = null;
      for (int[] h : homes) {
         double s = 0;
         for (int[] o : homes) {
            s += Math.max(0.0, 1.0 - Math.hypot(h[0] - o[0], h[1] - o[1]) / 45.0) * o[2];
         }
         if (h[2] == 3 && s > best) {
            best = s;
            spot = h;
         }
      }
      if (spot == null) {
         Log.warn("harness: glass: no two-floor home within 700 squares (" + homes.size() + " homes)");
         return false;
      }
      Log.info("harness: glass: to the homes round " + spot[0] + "," + spot[1] + " (" + homes.size() + " homes on the list)");
      p.teleportTo(spot[0], spot[1], 0);
      return true;
   }

   private static boolean set;

   private static void set(IsoPlayer p) {
      int r = Integer.parseInt(HarnessFlags.get("glass_r", "45").trim());
      if ("burst".equals(mode)) {
         burstSetup(p, Integer.parseInt(HarnessFlags.get("glass_r", "14").trim()));
         return;
      }
      if ("cost".equals(mode)) {
         if (!"doors".equals(HarnessFlags.get("glass_cost", ""))) {
            costSetup(p, r);
         } else {
            phase = Double.parseDouble(HarnessFlags.get("glass_phase", "4").trim());
            cycles = Integer.parseInt(HarnessFlags.get("glass_cycles", "3").trim());
         }
      } else {
         ArrayList<IsoWindow> all = windows(p.getXi(), p.getYi(), r, 0, 1);
         ArrayList<IsoWindow> used = new ArrayList<>();
         float nx = p.getX(), ny = p.getY();
         for (String c : HarnessFlags.get("glass_seq", "bullet,melee,zombie,explosion,upper,behind").split(",")) {
            Event e = pick(all, used, c.trim(), nx, ny);
            if (e == null) {
               Log.warn("harness: glass: no window for " + c + " (" + all.size() + " windows near)");
               continue;
            }
            used.add(e.w);
            nx = e.px;
            ny = e.py;
            e.x = e.w.getSquare().x;
            e.y = e.w.getSquare().y;
            e.z = e.w.getSquare().z;
            e.north = e.w.isNorth();
            events.add(e);
            Log.info(String.format(Locale.ROOT, "harness: glass: %s: %s at %d,%d,%d %s, player to %.1f,%.1f,%d", e.cause, e.w.getSprite().getName(), e.w.getSquare().x,
               e.w.getSquare().y, e.w.getSquare().z, e.w.isNorth() ? "N" : "W", e.px, e.py, e.pz));
         }
      }
   }

   /** The nearest unused window that fits the cause, with a free square to land on and a place for the player to stand. */
   private static Event pick(ArrayList<IsoWindow> all, ArrayList<IsoWindow> used, String cause, float nx, float ny) {
      boolean inRoomSide = cause.equals("zombie") || cause.equals("explosion"); // glass into the room the camera looks into
      boolean behind = cause.equals("behind");
      Event best = null;
      float bestD = Float.MAX_VALUE;
      for (IsoWindow w : all) {
         if (used.contains(w) || w.getSquare().z != (cause.equals("upper") ? 1 : 0)) {
            continue;
         }
         IsoGridSquare s = w.getSquare(), o = w.getOppositeSquare();
         boolean roomHere = s.getRoom() != null, roomThere = o.getRoom() != null;
         if (roomHere == roomThere || roomHere != inRoomSide) {
            continue;
         }
         IsoGridSquare land = behind ? o : s;
         if (cause.equals("upper")) {
            land = sq(s.x, s.y, 0);
         }
         if (land == null || !land.isFree(false) || land.getTree() != null) {
            continue;
         }
         // the player: in the room (bullet, melee, upper: at the far side of the edge; zombie, explosion: on the near side), behind: outside
         int side = inRoomSide || behind ? 1 : -1;
         float dist = cause.equals("bullet") ? 1.7F : cause.equals("melee") || cause.equals("upper") || behind ? 0.75F : 2.4F, along = inRoomSide ? 1.1F : 0F;
         Event e = null;
         for (float d = dist; d > 0.5F && e == null; d -= 0.9F) {
            for (float a = along; a > -1.2F && e == null; a -= inRoomSide ? 1.1F : 9F) {
               float cx = s.x + (w.isNorth() ? 0.5F + a : side * d), cy = s.y + (w.isNorth() ? side * d : 0.5F + a);
               IsoGridSquare st = sq((int)Math.floor(cx), (int)Math.floor(cy), s.z);
               if (st != null && st.isFree(false) && st.getRoom() == (inRoomSide ? s.getRoom() : behind ? null : o.getRoom())) {
                  e = new Event();
                  e.px = cx;
                  e.py = cy;
               }
            }
         }
         if (e == null) {
            continue;
         }
         e.cause = cause;
         e.w = w;
         e.pz = s.z;
         e.fromOpposite = !behind;
         e.angle = (float)Math.toDegrees(Math.atan2(s.y + (w.isNorth() ? 0F : 0.5F) - e.py, s.x + (w.isNorth() ? 0.5F : 0F) - e.px));
         float dd = Math.abs(e.px - nx) + Math.abs(e.py - ny);
         if (dd < bestD) {
            bestD = dd;
            best = e;
         }
      }
      return best;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (startNs == 0L || p == null || !active()) {
         return;
      }
      if (nowNs < startNs) {
         return;
      }
      double t = (nowNs - startNs) / 1e9;
      if ("doors".equals(mode)) {
         doorsTick(p, t);
         return;
      }
      if (!set) {
         set = true;
         set(p);
      }
      if ("cost".equals(mode)) {
         costTick(p, t);
         return;
      }
      if ("burst".equals(mode)) {
         burstTick(p, t);
         return;
      }
      int i = (int)(t / step);
      if (i >= events.size()) {
         return;
      }
      Event e = events.get(i);
      if (placed != i) {
         placed = i;
         if (thumper != null) {
            thumper.removeFromWorld();
            thumper.removeFromSquare();
            thumper = null;
         }
         p.teleportTo(e.px, e.py, e.pz);
         p.setX(e.px);
         p.setY(e.py);
         p.setLastX(e.px);
         p.setLastY(e.py);
         hand(p, e.cause.equals("bullet") ? "Base.Pistol" : "Base.Crowbar");
         openCurtain(e.w);
      }
      p.setDirectionAngle(e.angle);
      if (done != i && t - i * step >= at) {
         done = i;
         if (e.w.getSquare() == null || e.w.getSquare().x != e.x || e.w.getSquare().y != e.y || e.w.getSquare().z != e.z) {
            e.w = null; // its chunk was unloaded meanwhile: the window that stands there now
            for (IsoWindow w : windows(e.x, e.y, 0, e.z, e.z)) {
               e.w = w.isNorth() == e.north ? w : e.w;
            }
            if (e.w == null) {
               Log.warn("harness: glass: " + e.cause + ": its window is gone");
               return;
            }
         }
         Log.info("harness: glass: " + e.cause + " now, window " + e.w.getSquare().x + "," + e.w.getSquare().y + "," + e.w.getSquare().z + " epoch_ms=" + System.currentTimeMillis());
         Stats.mark("glass-" + e.cause);
         breakIt(p, e);
         if (!e.w.isDestroyed()) {
            Log.warn("harness: glass: " + e.cause + " left the window whole");
         }
      }
   }

   private static void openCurtain(IsoWindow w) {
      IsoCurtain c = w.HasCurtains();
      if (c != null && !c.IsOpen()) {
         c.ToggleDoorSilent();
      }
   }

   private static HandWeapon hand(IsoPlayer p, String type) {
      InventoryItem it = zombie.inventory.InventoryItemFactory.CreateItem(type);
      if (it instanceof HandWeapon hw) {
         p.getInventory().AddItem(hw);
         p.setPrimaryHandItem(hw);
         return hw;
      }
      return null;
   }

   private static void breakIt(IsoPlayer p, Event e) {
      IsoWindow w = e.w;
      IsoGridSquare s = w.getSquare();
      switch (e.cause) {
         case "bullet" -> { // CombatManager.processIsoWindow
            w.addBrokenGlass(p);
            w.smashWindow();
         }
         case "zombie" -> {
            IsoGridSquare o = w.getOppositeSquare();
            ArrayList<IsoZombie> l = zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(o.x, o.y, o.z, 1, null, 50);
            if (l == null || l.isEmpty()) {
               Log.warn("harness: glass: no zombie");
               return;
            }
            thumper = l.get(0);
            thumper.setX(s.x + (w.isNorth() ? 0.5F : -0.4F));
            thumper.setY(s.y + (w.isNorth() ? -0.4F : 0.5F));
            for (int k = 0; k < 400 && !w.isDestroyed(); k++) {
               w.Thump(thumper);
            }
         }
         case "explosion" -> {
            GlassShatter.blow(w, GlassShards.Cause.EXPLOSION, s.x + (w.isNorth() ? 0.9F : -2F), s.y + (w.isNorth() ? -2F : 0.9F));
            w.smashWindow(false, false);
            w.addBrokenGlass(false);
         }
         default -> {
            HandWeapon hw = p.getPrimaryHandItem() instanceof HandWeapon h ? h : null;
            for (int k = 0; k < 60 && !w.isDestroyed(); k++) {
               w.WeaponHit(p, hw);
            }
         }
      }
   }

   // ------------------------------------------------------------------------------------------------------------- cost

   private static final ArrayList<IsoWindow> near = new ArrayList<>();
   private static double phase;
   private static int cycles, phaseNow = -1, n20;
   private static float cx, cy;
   private static boolean broken, restored, measured;
   private static long m0Ns, m0Frames, m0Glass, m0Spawn, m0Bursts, frameCount, m0Epoch;
   private static int maxAlive;

   private static void costSetup(IsoPlayer p, int r) {
      phase = Double.parseDouble(HarnessFlags.get("glass_phase", "4").trim());
      cycles = Integer.parseInt(HarnessFlags.get("glass_cycles", "3").trim());
      n20 = Integer.parseInt(HarnessFlags.get("glass_n", "20").trim());
      ArrayList<IsoWindow> all = windows(p.getXi(), p.getYi(), r, 0, 1);
      int best = -1;
      IsoGridSquare spot = null;
      for (IsoWindow w : all) {
         IsoGridSquare s = w.getSquare().getRoom() == null ? w.getSquare() : w.getOppositeSquare();
         if (s.z != 0 || s.getRoom() != null || !s.isFree(false)) {
            continue;
         }
         int c = 0;
         for (IsoWindow o : all) {
            c += Math.hypot(o.getSquare().x - s.x, o.getSquare().y - s.y) < 16 ? 1 : 0;
         }
         if (c > best) {
            best = c;
            spot = s;
         }
      }
      if (spot == null) {
         Log.warn("harness: glass: cost: no windows");
         return;
      }
      cx = spot.x + 0.5F;
      cy = spot.y + 0.5F;
      p.teleportTo(cx, cy, 0);
      final IsoGridSquare at0 = spot;
      all.sort((a, b) -> Double.compare(Math.hypot(a.getSquare().x - at0.x, a.getSquare().y - at0.y), Math.hypot(b.getSquare().x - at0.x, b.getSquare().y - at0.y)));
      for (int i = 0; i < Math.min(n20, all.size()); i++) {
         near.add(all.get(i));
      }
      Log.info("harness: glass: cost at " + spot.x + "," + spot.y + ": " + near.size() + " windows, the farthest "
         + (int)Math.hypot(near.get(near.size() - 1).getSquare().x - spot.x, near.get(near.size() - 1).getSquare().y - spot.y) + " squares off");
   }

   private static final ArrayList<zombie.iso.objects.IsoDoor> nearDoors = new ArrayList<>();

   /** glass_cost=doors: the same phases with the glass of the doors round a home, the doors themselves stay (their removal is the game's work either way). */
   private static void costDoors(IsoPlayer p, double t) {
      cx = 7953.5F;
      cy = 11503.5F;
      if (t < 8) {
         if (p.getX() != cx || p.getY() != cy) {
            p.teleportTo(cx, cy, 0);
            p.setX(cx);
            p.setY(cy);
         }
         return;
      }
      for (int y = (int)cy - 18; y <= cy + 18; y++) {
         for (int x = (int)cx - 18; x <= cx + 18; x++) {
            IsoGridSquare s = sq(x, y, 0);
            for (int i = 0; s != null && i < s.getSpecialObjects().size(); i++) {
               if (s.getSpecialObjects().get(i) instanceof zombie.iso.objects.IsoDoor d && GlassShatter.panes(d) != null) {
                  nearDoors.add(d);
               }
            }
         }
      }
      nearDoors.sort((a, b) -> Double.compare(Math.hypot(a.getX() - cx, a.getY() - cy), Math.hypot(b.getX() - cx, b.getY() - cy)));
      Log.info("harness: glass: cost: " + nearDoors.size() + " glass doors, the nearest " + (nearDoors.isEmpty() ? "-" : nearDoors.get(0).getSprite().getName()));
   }

   private static void costTick(IsoPlayer p, double t) {
      boolean ofDoors = "doors".equals(HarnessFlags.get("glass_cost", ""));
      if (ofDoors) {
         if (nearDoors.isEmpty()) {
            costDoors(p, t);
            return;
         }
         t -= 8;
         p.setDirectionAngle(180F);
      }
      frameCount++;
      if (near.isEmpty() && !ofDoors) {
         return;
      }
      int i = (int)(t / phase);
      double in = t - i * phase;
      if (i >= cycles * 6) {
         return;
      }
      int n = i % 6 / 2 == 0 ? 0 : i % 6 / 2 == 1 ? 1 : ofDoors ? nearDoors.size() : near.size();
      boolean on = i % 2 == (i / 6 & 1); // on and off swap places every cycle
      if (phaseNow != i) {
         phaseNow = i;
         broken = restored = measured = false;
         Config.GLASS_SHATTER = on;
         GlassShatter.section = "glass." + n + (on ? ".on" : ".off");
      }
      if (!broken && in >= 0.5) {
         broken = true;
         m0Ns = System.nanoTime();
         m0Epoch = System.currentTimeMillis();
         m0Frames = frameCount;
         m0Glass = GlassShatter.frameNs;
         m0Spawn = GlassShatter.spawnNs;
         m0Bursts = GlassShatter.bursts;
         maxAlive = 0;
         for (int k = 0; on && ofDoors && k < n; k++) {
            GlassShatter.shatter(nearDoors.get(k), GlassShards.Cause.MELEE, p);
         }
         for (int k = 0; !ofDoors && k < n; k++) {
            IsoWindow w = near.get(k);
            GlassShatter.blow(w, k % 2 == 0 ? GlassShards.Cause.MELEE : GlassShards.Cause.EXPLOSION, cx, cy);
            w.smashWindow(false, false);
            w.addBrokenGlass(k % 3 == 0);
         }
      }
      maxAlive = Math.max(maxAlive, GlassShatter.alive());
      if (broken && !measured && in >= phase - 0.8) {
         measured = true;
         double s = (System.nanoTime() - m0Ns) / 1e9;
         long f = Math.max(1, frameCount - m0Frames);
         Log.info(String.format(Locale.ROOT, "harness: glass: cost windows=%d feature=%s frames=%d mean_ms=%.4f glass_us_frame=%.2f made_us=%.0f bursts=%d shards=%d from_epoch_ms=%d to_epoch_ms=%d",
            n, on ? "on" : "off", f, s * 1e3 / f, (GlassShatter.frameNs - m0Glass) / 1e3 / f, (GlassShatter.spawnNs - m0Spawn) / 1e3, GlassShatter.bursts - m0Bursts, maxAlive, m0Epoch,
            System.currentTimeMillis()));
      }
      if (!restored && in >= phase - 0.7) {
         restored = true;
         GlassShatter.clear();
         for (int k = 0; !ofDoors && k < n; k++) {
            IsoWindow w = near.get(k);
            w.reset();
            w.invalidateRenderChunkLevel(zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_OBJECT_MODIFY);
            for (IsoGridSquare s : new IsoGridSquare[] {w.getSquare(), w.getOppositeSquare()}) {
               IsoBrokenGlass g = s == null ? null : s.getBrokenGlass();
               if (g != null) {
                  s.RemoveTileObject(g);
               }
            }
         }
      }
   }

   // ------------------------------------------------------------------------------------------------------------ burst

   /*
    * glass_rig=burst (2026-12-18, the showcase video): every window within glass_r (14) squares of the outdoor spot with the most
    * windows near, both floors, blown out at once, each from the middle of its own building (the glass flies out of every house
    * together); glass_burst_at (3) s after the chunks loaded, again every glass_phase (8) s, glass_cycles (3) times, whole between.
    * The player stands glass_burst_back (6) squares south-east of the spot, facing it.
    */
   private static final ArrayList<float[]> burstFrom = new ArrayList<>();
   private static int burstDone = -1, burstRestored = -1;

   private static void burstSetup(IsoPlayer p, int r) {
      phase = Double.parseDouble(HarnessFlags.get("glass_phase", "8").trim());
      cycles = Integer.parseInt(HarnessFlags.get("glass_cycles", "3").trim());
      ArrayList<IsoWindow> all = windows(p.getXi(), p.getYi(), 45, 0, 1);
      int best = -1;
      IsoGridSquare spot = null;
      for (IsoWindow w : all) {
         IsoGridSquare s = w.getSquare().getRoom() == null ? w.getSquare() : w.getOppositeSquare();
         if (s.z != 0 || s.getRoom() != null || !s.isFree(false)) {
            continue;
         }
         int c = 0;
         for (IsoWindow o : all) {
            c += Math.hypot(o.getSquare().x - s.x, o.getSquare().y - s.y) < r ? 1 : 0;
         }
         if (c > best) {
            best = c;
            spot = s;
         }
      }
      IsoWindow own = null;
      IsoGridSquare inside = null, outside = null;
      if ("inside".equals(HarnessFlags.get("glass_burst_view", "").trim())) {
         // the player in an upper-floor room behind one of its windows, looking out at the street; the outward view towards the
         // camera (south / east) counts half again
         double bestIn = -1;
         for (IsoWindow w : all) {
            IsoGridSquare a = w.getSquare(), b = w.getOppositeSquare();
            if (a.z != 1 || a.getRoom() != null == (b.getRoom() != null)) {
               continue;
            }
            IsoGridSquare in = a.getRoom() != null ? a : b, out = in == a ? b : a;
            if (!in.isFree(false)) {
               continue;
            }
            double c = 0;
            for (IsoWindow o : all) {
               c += o != w && Math.hypot(o.getSquare().x - out.x, o.getSquare().y - out.y) < r ? 1 : 0;
            }
            c *= out.x > in.x || out.y > in.y ? 1.5 : 1.0;
            if (c > bestIn) {
               bestIn = c;
               own = w;
               inside = in;
               outside = out;
            }
         }
         if (inside != null) {
            spot = outside;
         }
      }
      if (spot == null) {
         Log.warn("harness: glass: burst: no windows");
         return;
      }
      cx = spot.x + 0.5F;
      cy = spot.y + 0.5F;
      for (IsoWindow w : all) {
         if (w == own || Math.hypot(w.getSquare().x - cx, w.getSquare().y - cy) >= r) {
            continue;
         }
         zombie.iso.BuildingDef b = w.getSquare().getBuilding() != null ? w.getSquare().getBuilding().getDef()
            : w.getOppositeSquare().getBuilding() != null ? w.getOppositeSquare().getBuilding().getDef() : null;
         near.add(w);
         burstFrom.add(b == null ? new float[] {cx, cy} : new float[] {b.getX() + b.getW() / 2.0F, b.getY() + b.getH() / 2.0F});
      }
      if (inside != null) {
         p.teleportTo(inside.x + 0.5F, inside.y + 0.5F, inside.z);
         p.setDirectionAngle((float)Math.toDegrees(Math.atan2(outside.y - inside.y, outside.x - inside.x)));
      } else {
         float back = Float.parseFloat(HarnessFlags.get("glass_burst_back", "6").trim());
         p.teleportTo(cx + back, cy + back, 0);
         p.setDirectionAngle(225F);
      }
      String lights = HarnessFlags.get("lights", "").trim();
      if ("on".equals(lights) || "lamps".equals(lights)) {
         Scene.lightsOnAround(spot.x, spot.y, "lamps".equals(lights)); // the route-start switch-on ran where the player was before the move
      }
      Log.info("harness: glass: burst at " + spot.x + "," + spot.y + (inside != null ? " seen from " + inside.x + "," + inside.y + "," + inside.z : "") + ": "
         + near.size() + " windows within " + r + " squares");
   }

   private static void burstTick(IsoPlayer p, double t) {
      double t0 = Double.parseDouble(HarnessFlags.get("glass_burst_at", "3").trim());
      if (near.isEmpty() || t < t0) {
         return;
      }
      int i = (int)((t - t0) / phase);
      double in = t - t0 - i * phase;
      if (i >= cycles) {
         return;
      }
      if (burstDone != i) {
         burstDone = i;
         for (int k = 0; k < near.size(); k++) {
            IsoWindow w = near.get(k);
            float[] from = burstFrom.get(k);
            GlassShatter.blow(w, GlassShards.Cause.EXPLOSION, from[0], from[1]);
            w.smashWindow(false, false);
            w.addBrokenGlass(k % 3 == 0);
         }
         Log.info("harness: glass: burst " + (i + 1) + "/" + cycles + ": " + near.size() + " windows epoch_ms=" + System.currentTimeMillis());
      }
      if (burstRestored != i && in >= phase - 0.5) {
         burstRestored = i;
         if (i == cycles - 1) {
            return; // the last one stays broken
         }
         GlassShatter.clear();
         for (IsoWindow w : near) {
            w.reset();
            w.invalidateRenderChunkLevel(zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_OBJECT_MODIFY);
            for (IsoGridSquare s : new IsoGridSquare[] {w.getSquare(), w.getOppositeSquare()}) {
               IsoBrokenGlass g = s == null ? null : s.getBrokenGlass();
               if (g != null) {
                  s.RemoveTileObject(g);
               }
            }
         }
      }
   }

   static void end() {
      if (active()) {
         Log.info(GlassShatter.stats());
      }
   }
}
