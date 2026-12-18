package pzopt;

import java.util.ArrayList;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.IsoRoom;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleDoor;
import zombie.vehicles.VehiclePart;

/**
 * Harness rigs of the loop pass (2026-12-18): scenes that reach loop items no other scene reaches. Each acts only when its
 * flag is set, starts {@code loop_rig_at} s (3) after the first tick, logs one {@code harness: <flag> ...} line when it
 * starts and a count line every 5 s. With {@code --prop devLoopCheck=true} the items' own "loop check" counts show
 * whether the item was asked.
 * <ul>
 * <li>{@code sneak=1} (A7, IsoZombie.closeSneakBonusCoeff): the player sneaks the whole run and is visible (god mode
 * stays), so a zombie that tests whether it sees the player takes the sneaking player's shelter test. Pair with
 * {@code brawl=N}, which brings hostile zombies to a visible player and holds the route in place.</li>
 * <li>{@code mechanics=1} (B318, IsoPlayer.updateMechanicsItems): a car parked beside the player (the nearest within 8
 * squares, else a fresh {@code mechanics_car}, Base.CarNormal); every 2 s one more worked-on part goes into the player's
 * mechanics list through IsoPlayer.addMechanicsItem (what ISUninstallVehiclePart and the other mechanic actions call), every
 * second one dated so that it runs out a game day later within a few seconds, so the list both grows and sheds entries.
 * The harness Lua opens the car's mechanics window (pzopt_harness_loopab.lua).</li>
 * <li>{@code car_doors=1} (F5, BaseVehicle.getModelInfoForPart): a car with animated doors (the nearest within 8 squares,
 * else a fresh {@code car_doors_car}, Base.ModernCar_Martin: in vanilla 42.23 only ModernCar_Martin and SportsCar_ez give their
 * parts' anims a model animation, and playPartAnim returns before getModelInfoForPart for every other car); every second the
 * next animated door, hood or trunk opens or closes as ISOpenVehicleDoor / ISCloseVehicleDoor do it (playPartAnim, then the
 * door's state); the car's render asks too (updateAnimationPlayer, the windows attached to a door). With mechanics=1 too,
 * both use this car.</li>
 * <li>{@code sink=1} (G17, IsoObject.checkExternalFluidSource): the nearest sink, tub or toilet within 25 squares (sprite
 * flag waterPiped), else the player is taken into the rooms of the buildings within 150 squares (bathrooms, kitchens and
 * laundries first, up to 12 rooms) until one has one, and held in that building (the bench route stops teleporting him); it is set to draw from an outside source as the plumbing action does (setUsesExternalWaterSource); with
 * no full rain collector above it the source is missing, and the rig asks its water three times a frame (getFluidAmount,
 * as the context menu and the drink / wash actions ask several times a frame).</li>
 * <li>{@code unexplored=1} (D23, IsoCell.roomSpotted): the building the player is in, else the nearest within 150 squares
 * (the player is taken into its largest room on its lowest floor and held in the building); every 5 s its rooms are marked
 * unexplored again, as in a building the save never saw, and with the player inside the game spots them again
 * (FBORenderCell.checkSeenRooms -> roomSpotted; the room spawner runs as on a first visit: use zombies=off). Not with
 * {@code explore=}: the walk would take the player out and the hold back in.</li>
 * <li>{@code animals_noflee=true} (B375, IsoAnimal.updateLOS by heights): read by {@code animals=N[:type]}: the spawned
 * kinds are set not to flee zombies (no vanilla animal definition has {@code fleeZombies=false}, so the item's path is
 * never taken otherwise). Zombies stay as the save has them (not with {@code zombies=off}); {@code crowd=N} adds some.
 * Count line here.</li>
 * <li>{@code mp_chat=S} (B1056, WordsFilter.searchText on the server): a multiplayer client says a line of ~200 characters
 * every S seconds (ChatManager, say chat); the server filters each line for bad words.</li>
 * </ul>
 * Game thread only (Scene.tick); every field is the game thread's.
 */
final class LoopRigs {
   private LoopRigs() {
   }

   private static boolean read, carChosen;
   private static boolean sneak, mechanics, carDoors, sink, unexplored, animalsNoFlee;
   private static float mpChatSecs; // mp_chat=S
   private static long nextChatNs;
   private static int chatLines;
   private static long startNs, logNs;
   private static boolean started;

   // sneak
   private static long sneakFrames;
   // mechanics / car_doors
   private static BaseVehicle car;
   private static long nextMechNs, nextDoorNs;
   private static int mechAdded, mechCounter, doorToggles, doorIndex;
   private static int animatedToggles; // car_doors toggles of a part whose anim names a model animation (playPartAnim asks getModelInfoForPart)
   // sink
   private static IsoObject sinkObject;
   private static long sinkAsks;
   private static ArrayList<zombie.iso.RoomDef> sinkRooms; // candidate rooms (bathrooms / kitchens first) of the buildings within 150 squares
   private static int sinkTry = -1, sinkTried;
   private static long sinkLookNs, sinkGiveUpNs;
   // unexplored
   private static long nextUnexploredNs;
   private static int roomsReset, buildingsReset, roomsSpottedAgain;
   private static zombie.iso.BuildingDef unexploredDef;
   // sink / unexplored: the player is held in a building (the bench route stops teleporting him, Harness asks holdsPlayer)
   private static int[] holdAt;
   private static zombie.iso.BuildingDef holdDef;
   private static long nextHoldNs;
   private static int holdTeleports;

   static void tick(IsoPlayer p, long nowNs) {
      if (!read) {
         read = true;
         sneak = flag("sneak");
         mechanics = flag("mechanics");
         carDoors = flag("car_doors");
         sink = flag("sink");
         unexplored = flag("unexplored");
         animalsNoFlee = flag("animals_noflee");
         mpChatSecs = Float.parseFloat(HarnessFlags.get("mp_chat", "0").trim());
         startNs = nowNs + (long)(Float.parseFloat(HarnessFlags.get("loop_rig_at", "3").trim()) * 1e9f);
      }
      if (!(sneak || mechanics || carDoors || sink || unexplored || animalsNoFlee || mpChatSecs > 0f) || nowNs < startNs) {
         return;
      }
      if (!started) {
         started = true;
         logNs = nowNs;
         start(p);
         startRest(p);
      }
      if ((mechanics || carDoors) && !carChosen && sinkTry < 0) {
         chooseCar(p);
      }
      if (sneak) {
         if (!p.isSneaking()) {
            p.setSneaking(true);
         }
         if (p.getCheats().isSet(zombie.characters.CheatType.INVISIBLE)) {
            p.getCheats().set(zombie.characters.CheatType.INVISIBLE, false); // zombies must see the player to test the sneak shelter
         }
         sneakFrames++;
      }
      if ((mechanics || carDoors) && car != null && car.getSquare() == null) {
         car = null; // left the world
      }
      if (mechanics && car != null && nowNs >= nextMechNs) {
         nextMechNs = nowNs + 2_000_000_000L;
         addMechanicsItem(p);
      }
      if (carDoors && car != null && nowNs >= nextDoorNs) {
         nextDoorNs = nowNs + 1_000_000_000L;
         toggleDoor(p);
      }
      if (sink && sinkObject == null && sinkTry >= 0) {
         sinkSearch(p, nowNs);
      }
      if (holdAt != null && nowNs >= nextHoldNs) {
         nextHoldNs = nowNs + 1_000_000_000L;
         IsoBuilding b = p.getCurrentBuilding();
         if (b == null || b.getDef() != holdDef) {
            p.teleportTo(holdAt[0], holdAt[1], holdAt[2]);
            holdTeleports++;
         }
      }
      if (sink && sinkObject != null && sinkObject.getSquare() != null) {
         for (int i = 0; i < 3; i++) {
            sinkObject.getFluidAmount();
         }
         sinkAsks += 3;
      }
      if (unexplored && nowNs >= nextUnexploredNs) {
         nextUnexploredNs = nowNs + 5_000_000_000L;
         resetRooms(p);
      }
      if (mpChatSecs > 0f && nowNs >= nextChatNs) {
         nextChatNs = nowNs + (long)(mpChatSecs * 1e9f);
         chat(p);
      }
      if (nowNs - logNs >= 5_000_000_000L) {
         logNs = nowNs;
         countLines(p);
      }
   }

   private static final String[] CHAT_WORDS = {"anyone", "near", "the", "gas", "station", "need", "nails", "and", "planks", "for", "the", "north", "wall", "watch", "out", "horde", "coming", "from", "the", "river", "road", "meet", "at", "the", "school"};

   /** mp_chat=S: a say line of ~200 characters (the server runs each through WordsFilter.searchText). */
   private static void chat(IsoPlayer p) {
      if (!zombie.network.GameClient.client) {
         return;
      }
      StringBuilder b = new StringBuilder(220);
      for (int i = 0; b.length() < 200; i++) {
         b.append(CHAT_WORDS[(chatLines * 7 + i) % CHAT_WORDS.length]).append(' ');
      }
      try {
         zombie.chat.ChatManager.getInstance().sendMessageToChat(zombie.network.chat.ChatType.say, b.toString());
         chatLines++;
      } catch (Throwable t) {
         Log.warn("harness: mp_chat: " + t);
         mpChatSecs = 0f;
      }
   }

   private static boolean flag(String name) {
      String v = HarnessFlags.get(name, "").trim();
      return !v.isEmpty() && !"0".equals(v) && !"false".equalsIgnoreCase(v) && !"off".equalsIgnoreCase(v);
   }

   private static void start(IsoPlayer p) {
      if (sneak) {
         p.setSneaking(true);
         Log.info("harness: sneak=1: the player sneaks and is visible from now on (god mode stays); zombies within 12 squares: " + zombiesNear(p, 12f)[0]);
      }
      if (sink) {
         sinkObject = findSink(p, 25);
         if (sinkObject == null) {
            sinkRooms = sinkRooms(p, 150);
            sinkTry = 0;
            Log.info("harness: sink=1: no sink, tub or toilet (waterPiped) within 25 squares of " + p.getXi() + "," + p.getYi() + "," + (int)p.getZ() + "; "
               + sinkRooms.size() + " candidate rooms in the buildings within 150 squares (bathrooms, kitchens, laundries first): the player is taken into them one by one");
         } else {
            sinkFound(p, "within 25 squares");
         }
      }
      if (unexplored) {
         unexploredStart(p);
      }
   }

   /** mechanics / car_doors: the car is chosen once the sink search (which may move the player) is over. */
   private static void chooseCar(IsoPlayer p) {
      carChosen = true;
      {
         car = parkedCar(p);
         String what = car == null ? "no car (nothing within 8 squares, spawning failed)" : car.getScriptName() + " at " + (int)car.getX() + "," + (int)car.getY() + ", " + car.getPartCount() + " parts";
         if (mechanics) {
            Log.info("harness: mechanics=1: " + what + "; a worked-on part every 2 s into the player's mechanics list");
         }
         if (carDoors) {
            Log.info("harness: car_doors=1: " + what + "; " + doorParts().size() + " doors / hood / trunk, one toggled every second");
         }
      }
   }

   private static void startRest(IsoPlayer p) {
      if (animalsNoFlee) {
         Log.info("harness: animals_noflee=true: animals not fleeing zombies " + noFleeAnimals() + ", zombies loaded " + zombiesLoaded());
      }
      if (mpChatSecs > 0f) {
         Log.info("harness: mp_chat=" + mpChatSecs + ": a say line every " + mpChatSecs + " s" + (zombie.network.GameClient.client ? "" : " (not a multiplayer client: nothing is sent)"));
      }
   }

   private static void countLines(IsoPlayer p) {
      if (sneak) {
         int[] z = zombiesNear(p, 12f);
         Log.info("harness: sneak: " + sneakFrames + " frames sneaking, sneaking now " + p.isSneaking() + ", zombies within 12 squares " + z[0] + ", targeting the player " + z[1]);
      }
      if (mechanics) {
         Log.info("harness: mechanics: " + mechAdded + " parts added, car " + (car != null) + ", window open " + mechanicsWindowOpen());
      }
      if (carDoors) {
         Log.info("harness: car_doors: " + doorToggles + " door / hood / trunk toggles, " + animatedToggles + " of them through a model animation (getModelInfoForPart), car "
            + (car == null ? "none" : car.getScriptName()) + checks(LoopAb.I_F5, "F5"));
      }
      if (sink) {
         Log.info("harness: sink: " + sinkAsks + " water asks, object " + (sinkObject == null ? "not found yet (" + sinkTried + " rooms tried)" : "in the world " + (sinkObject.getSquare() != null))
            + ", outside source found " + (sinkObject != null && sinkObject.hasExternalWaterSource()) + ", player held " + (holdAt != null) + " (" + holdTeleports + " teleports back)"
            + checks(LoopAb.I_G17, "G17"));
      }
      if (unexplored) {
         IsoBuilding b = p.getCurrentBuilding();
         Log.info("harness: unexplored: " + (unexploredDef == null ? 0 : unexploredDef.getRooms().size()) + " rooms in the building, " + roomsReset + " marked unexplored in "
            + buildingsReset + " resets, " + roomsSpottedAgain + " spotted again by the game, player inside it " + (b != null && b.getDef() == unexploredDef)
            + checks(LoopAb.I_D23, "D23 (roomSpotted calls)"));
      }
      if (mpChatSecs > 0f) {
         Log.info("harness: mp_chat: " + chatLines + " say lines sent");
      }
      if (animalsNoFlee) {
         Log.info("harness: animals_noflee: animals not fleeing zombies " + noFleeAnimals() + ", zombies loaded " + zombiesLoaded());
      }
   }

   private static int[] zombiesNear(IsoPlayer p, float r) {
      int near = 0, targeting = 0;
      ArrayList<IsoZombie> list = zombie.iso.IsoWorld.instance.currentCell.getZombieList();
      for (int i = 0; i < list.size(); i++) {
         IsoZombie z = list.get(i);
         if (z.DistToSquared(p) <= r * r) {
            near++;
            if (z.getTarget() == p) {
               targeting++;
            }
         }
      }
      return new int[]{near, targeting};
   }

   private static int zombiesLoaded() {
      return zombie.iso.IsoWorld.instance.currentCell.getZombieList().size();
   }

   private static int noFleeAnimals() {
      int n = 0;
      for (IsoMovingObject o : zombie.iso.IsoWorld.instance.currentCell.getObjectList()) {
         if (o instanceof IsoAnimal a && a.adef != null && !a.adef.fleeZombies) {
            n++;
         }
      }
      return n;
   }

   /** The vehicle the player sits in, else the nearest within 8 squares, else a fresh mechanics_car beside the player. */
   private static BaseVehicle parkedCar(IsoPlayer p) {
      if (p.getVehicle() != null && (!carDoors || animated(p.getVehicle()))) {
         return p.getVehicle();
      }
      BaseVehicle best = null;
      float bestD = 64f;
      for (BaseVehicle v : zombie.iso.IsoWorld.instance.currentCell.getVehicles()) {
         if (carDoors && !animated(v)) {
            continue; // F5 is only asked for a part whose anim names a model animation
         }
         float d = v.DistToSquared(p);
         if (d < bestD) {
            bestD = d;
            best = v;
         }
      }
      if (best != null) {
         return best;
      }
      IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int px = p.getXi(), py = p.getYi(), pz = (int)p.getZ();
      for (int r = 3; r <= 10; r++) {
         for (int[] d : new int[][]{{r, 0}, {-r, 0}, {0, r}, {0, -r}}) {
            IsoGridSquare sq = cell.getGridSquare(px + d[0], py + d[1], pz);
            if (sq != null && sq.isFree(false) && sq.getBuilding() == null) {
               try {
                  BaseVehicle v = zombie.Lua.LuaManager.GlobalObject.addVehicleDebug(carDoors ? HarnessFlags.get("car_doors_car", "Base.ModernCar_Martin") : HarnessFlags.get("mechanics_car", "Base.CarNormal"), zombie.iso.IsoDirections.E, 0, sq);
                  if (v != null && v.getSquare() != null) {
                     v.repair();
                     return v;
                  }
               } catch (Throwable t) {
                  Log.warn("harness: loop rigs: car spawn at " + sq.x + "," + sq.y + " failed: " + t);
               }
            }
         }
      }
      return null;
   }

   private static void addMechanicsItem(IsoPlayer p) {
      VehiclePart part = null;
      for (int i = 0; i < car.getPartCount() && part == null; i++) {
         VehiclePart c = car.getPartByIndex((mechCounter + i) % car.getPartCount());
         InventoryItem item = c.getInventoryItem();
         if (item != null) {
            part = c;
         }
      }
      if (part == null) {
         return;
      }
      long now = zombie.GameTime.getInstance().getCalender().getTimeInMillis();
      // every second entry runs out (a game day after its date) a minute of game time from now
      long milli = mechCounter % 2 == 0 ? now : now - 86_400_000L + 60_000L;
      // the game's ids are item id, car id and a digit run together; the rig numbers its own so every add is a new entry
      String id = String.valueOf(900_000_000L + mechCounter);
      mechCounter++;
      try {
         p.addMechanicsItem(id, part, milli);
         mechAdded++;
      } catch (Throwable t) {
         Log.warn("harness: mechanics: addMechanicsItem failed: " + t);
         mechanics = false;
      }
   }

   private static boolean mechanicsWindowOpen() {
      try {
         Object ui = zombie.Lua.LuaManager.env.rawget("pzoptLoopRigMechanicsOpen");
         return Boolean.TRUE.equals(ui);
      } catch (Throwable t) {
         return false;
      }
   }

   /** The part's Open anim names a model animation: only then playPartAnim goes on to getModelInfoForPart (F5). */
   private static boolean animatedPart(VehiclePart part) {
      zombie.scripting.objects.VehicleScript.Anim a = part.getAnimById("Open");
      return a != null && a.anim != null && !a.anim.isBlank();
   }

   /** Vanilla 42.23: only ModernCar_Martin and SportsCar_ez have animated doors, hood and trunk (their own part models). */
   private static boolean animated(BaseVehicle v) {
      for (int i = 0; i < v.getPartCount(); i++) {
         VehiclePart part = v.getPartByIndex(i);
         if (part.getDoor() != null && animatedPart(part)) {
            return true;
         }
      }
      return false;
   }

   private static ArrayList<VehiclePart> doorParts() {
      ArrayList<VehiclePart> out = new ArrayList<>(), animatedOnly = new ArrayList<>();
      if (car == null) {
         return out;
      }
      for (int i = 0; i < car.getPartCount(); i++) {
         VehiclePart part = car.getPartByIndex(i);
         if (part.getDoor() != null) {
            out.add(part);
            if (animatedPart(part)) {
               animatedOnly.add(part);
            }
         }
      }
      return animatedOnly.isEmpty() ? out : animatedOnly;
   }

   private static void toggleDoor(IsoPlayer p) {
      ArrayList<VehiclePart> doors = doorParts();
      if (doors.isEmpty()) {
         return;
      }
      VehiclePart part = doors.get(doorIndex++ % doors.size());
      VehicleDoor door = part.getDoor();
      boolean open = !door.isOpen();
      try {
         door.setLocked(false);
         car.playPartAnim(part, open ? "Open" : "Close"); // ISOpenVehicleDoor:start / ISCloseVehicleDoor:start
         door.setOpen(open); // their complete()
         doorToggles++;
         if (animatedPart(part)) {
            animatedToggles++;
         }
      } catch (Throwable t) {
         Log.warn("harness: car_doors: " + part.getId() + " failed: " + t);
         carDoors = false;
      }
   }

   private static IsoObject findSink(IsoPlayer p, int radius) {
      IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int px = p.getXi(), py = p.getYi(), pz = (int)p.getZ();
      IsoObject best = null;
      int bestD = Integer.MAX_VALUE;
      for (int y = py - radius; y <= py + radius; y++) {
         for (int x = px - radius; x <= px + radius; x++) {
            IsoGridSquare sq = cell.getGridSquare(x, y, pz);
            if (sq == null || sq.getRoom() == null) {
               continue;
            }
            int d = (x - px) * (x - px) + (y - py) * (y - py);
            if (d >= bestD) {
               continue;
            }
            for (int i = 0; i < sq.getObjects().size(); i++) {
               IsoObject o = sq.getObjects().get(i);
               if (o.getSprite() != null && o.getSprite().getProperties().has(IsoFlagType.waterPiped)) {
                  best = o;
                  bestD = d;
                  break;
               }
            }
         }
      }
      return best;
   }

   /** ", item X asked N times" from devLoopCheck's counts (empty without devLoopCheck). */
   private static String checks(int id, String what) {
      return LoopCheck.ON ? ", " + what + " checked " + LoopCheck.checks(id) + " times" : ", (devLoopCheck off: no item count)";
   }

   /** The building defs whose rectangle is within {@code radius} squares of the player, nearest first (the whole map's list, loaded or not). */
   private static ArrayList<zombie.iso.BuildingDef> buildingsNear(IsoPlayer p, int radius) {
      ArrayList<zombie.iso.BuildingDef> out = new ArrayList<>();
      ArrayList<Integer> dist = new ArrayList<>();
      int px = p.getXi(), py = p.getYi();
      for (zombie.iso.BuildingDef d : zombie.iso.IsoWorld.instance.getMetaGrid().getBuildings()) {
         if (d == null || d.getRooms().isEmpty()) {
            continue;
         }
         int dx = Math.max(0, Math.max(d.getX() - px, px - d.getX2()));
         int dy = Math.max(0, Math.max(d.getY() - py, py - d.getY2()));
         int dd = dx * dx + dy * dy;
         if (dd > radius * radius) {
            continue;
         }
         int at = 0;
         while (at < dist.size() && dist.get(at) <= dd) {
            at++;
         }
         out.add(at, d);
         dist.add(at, dd);
      }
      return out;
   }

   /** Take the player into a room (the middle of its first rectangle) and hold him in that building from now on. */
   private static void holdIn(IsoPlayer p, zombie.iso.RoomDef room) {
      zombie.iso.RoomDef.RoomRect r = room.getRects().isEmpty() ? null : room.getRects().get(0);
      int x = r == null ? room.getX() + room.getW() / 2 : r.getX() + r.getW() / 2;
      int y = r == null ? room.getY() + room.getH() / 2 : r.getY() + r.getH() / 2;
      holdAt = new int[]{x, y, room.level};
      holdDef = room.getBuilding();
      p.teleportTo(x, y, room.level);
      nextHoldNs = System.nanoTime() + 3_000_000_000L; // the chunks around load first
   }

   static boolean holdsPlayer() {
      return holdAt != null;
   }

   private static boolean sinkRoomName(zombie.iso.RoomDef r) {
      String n = r.getName() == null ? "" : r.getName().toLowerCase(java.util.Locale.ROOT);
      return n.contains("bath") || n.contains("kitchen") || n.contains("laundry") || n.contains("toilet") || n.contains("restroom") || n.contains("washroom");
   }

   private static ArrayList<zombie.iso.RoomDef> sinkRooms(IsoPlayer p, int radius) {
      ArrayList<zombie.iso.RoomDef> named = new ArrayList<>(), other = new ArrayList<>();
      for (zombie.iso.BuildingDef d : buildingsNear(p, radius)) {
         for (zombie.iso.RoomDef r : d.getRooms()) {
            (sinkRoomName(r) ? named : other).add(r);
         }
      }
      named.addAll(other.subList(0, Math.min(other.size(), 20)));
      return named;
   }

   /** One step of the sink search: take the player into the next candidate room, wait for its squares, look for a waterPiped object. */
   private static void sinkSearch(IsoPlayer p, long nowNs) {
      if (sinkLookNs == 0L) {
         if (sinkTry >= sinkRooms.size() || sinkTried >= 12) {
            Log.warn("harness: sink=1: no waterPiped object in " + sinkTried + " rooms of the buildings within 150 squares; G17 is not reached in this run");
            sinkTry = -1;
            return;
         }
         zombie.iso.RoomDef r = sinkRooms.get(sinkTry);
         holdIn(p, r);
         sinkTried++;
         sinkLookNs = nowNs + 2_000_000_000L;
         sinkGiveUpNs = nowNs + 8_000_000_000L;
         return;
      }
      if (nowNs < sinkLookNs) {
         return;
      }
      zombie.iso.RoomDef r = sinkRooms.get(sinkTry);
      IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int loaded = 0;
      IsoObject found = null;
      for (zombie.iso.RoomDef.RoomRect rr : r.getRects()) {
         for (int y = rr.getY(); y < rr.getY2() && found == null; y++) {
            for (int x = rr.getX(); x < rr.getX2() && found == null; x++) {
               IsoGridSquare sq = cell.getGridSquare(x, y, r.level);
               if (sq == null) {
                  continue;
               }
               loaded++;
               for (int i = 0; i < sq.getObjects().size(); i++) {
                  IsoObject o = sq.getObjects().get(i);
                  if (o.getSprite() != null && o.getSprite().getProperties().has(IsoFlagType.waterPiped)) {
                     found = o;
                     break;
                  }
               }
            }
         }
      }
      if (found != null) {
         sinkObject = found;
         sinkTry = -1;
         sinkFound(p, "room '" + r.getName() + "' after " + sinkTried + " rooms tried");
         return;
      }
      if (loaded == 0 && nowNs < sinkGiveUpNs) {
         return; // not loaded yet
      }
      sinkTry++;
      sinkLookNs = 0L;
   }

   private static void sinkFound(IsoPlayer p, String where) {
      sinkObject.setUsesExternalWaterSource(true); // as the plumbing action
      Log.info("harness: sink=1: " + (sinkObject.getSprite() == null ? "?" : sinkObject.getSprite().getName()) + " at " + sinkObject.getSquare().x + "," + sinkObject.getSquare().y + ","
         + sinkObject.getSquare().z + " (" + where + ") draws from an outside source now (found: " + sinkObject.hasExternalWaterSource() + "); its water asked 3 times a frame");
   }

   /** unexplored=1: the player's building, else the nearest within 150 squares (the player is taken into its largest room on its lowest floor and held there). */
   private static void unexploredStart(IsoPlayer p) {
      IsoBuilding b = p.getCurrentBuilding();
      if (b != null && b.getDef() != null) {
         unexploredDef = b.getDef();
         Log.info("harness: unexplored=1: the player is in a building of " + unexploredDef.getRooms().size() + " rooms; they are marked unexplored every 5 s");
         return;
      }
      for (zombie.iso.BuildingDef d : buildingsNear(p, 150)) {
         zombie.iso.RoomDef best = null;
         for (zombie.iso.RoomDef r : d.getRooms()) {
            if (best == null || r.level < best.level || r.level == best.level && r.area > best.area) {
               best = r;
            }
         }
         if (best == null) {
            continue;
         }
         unexploredDef = d;
         holdIn(p, best);
         Log.info("harness: unexplored=1: the player is taken into room '" + best.getName() + "' of the building at " + d.getX() + "," + d.getY() + " (" + d.getRooms().size()
            + " rooms) and held there; its rooms are marked unexplored every 5 s");
         return;
      }
      Log.warn("harness: unexplored=1: no building within 150 squares of " + p.getXi() + "," + p.getYi() + "; D23 is not reached in this run");
   }

   private static void resetRooms(IsoPlayer p) {
      if (unexploredDef == null) {
         return;
      }
      buildingsReset++;
      for (zombie.iso.RoomDef r : unexploredDef.getRooms()) {
         if (r.explored) {
            if (buildingsReset > 1) {
               roomsSpottedAgain++; // marked unexplored 5 s ago, explored again since: the game spotted it (FBORenderCell.checkSeenRooms / IsoRoom.onSee -> roomSpotted)
            }
            r.explored = false;
            roomsReset++;
         }
      }
   }
}
