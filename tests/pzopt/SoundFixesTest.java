package pzopt;

import fmod.fmod.FMODManager;
import fmod.fmod.FMODSoundEmitter;
import fmod.fmod.FMOD_STUDIO_PARAMETER_DESCRIPTION;
import fmod.javafmod;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import zombie.GameSounds;
import zombie.audio.BaseSoundEmitter;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AlarmClock;
import zombie.iso.Alarm;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoFire;
import zombie.iso.objects.IsoFireManager;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.network.GameClient;

import static pzopt.Check.check;

/**
 * The sound bug fixes (pzopt.BugFixes 401 and up, group "sound"). This JVM checks the setting and what needs no FMOD; two more
 * run the game's own sound classes on the game's FMOD library and banks (FmodRig): one with bugFixes=sound for the fixed
 * answers, one with bugFixes=none for the game's own. Both are skipped where the game's Linux libraries are missing.
 */
public final class SoundFixesTest {
   private static boolean on;
   private static int cases;
   private static int failed;

   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      if (args.length == 0) {
         check("none".equals(Config.BUG_FIXES) && !BugFixes.SOUND_AT_OBJECT && !BugFixes.ALARM_INSTANCES, "every fix is off by default (" + Config.BUG_FIXES + ")");
         settings();
         run("places", SoundFixesTest::places);
         run("occlusion", SoundFixesTest::occlusion);
         File game = new File(zombie.SoundManager.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParentFile();
         if (game.getName().equals("dev")) { // a test against a copy of the jar
            game = new File("/games/steamapps/common/ProjectZomboid/projectzomboid");
         }
         if (FmodRig.available(game)) {
            child("sound", game);
            child("none", game);
         } else {
            System.out.println("SoundFixesTest: no FMOD library in " + game + ", the cases with FMOD skipped");
         }
         System.out.println("SoundFixesTest: " + cases + " cases ok");
         check(failed == 0, failed + " groups of SoundFixesTest");
         return;
      }
      on = args[0].equals("sound");
      check(BugFixes.SOUND_AT_OBJECT == on && BugFixes.WALL_OCCLUSION == on, "the fixes follow the setting (" + Config.BUG_FIXES + ", enabled " + Overrides.enabled() + ")");
      try {
         FmodRig.start();
      } catch (Throwable t) {
         throw new AssertionError("FMOD", t);
      }
      run("atObject", SoundFixesTest::atObject);
      run("heights", SoundFixesTest::heights);
      run("alarms", SoundFixesTest::alarms);
      run("names", SoundFixesTest::names);
      run("roomTones", SoundFixesTest::roomTones);
      run("heart", SoundFixesTest::heart);
      run("pause", SoundFixesTest::pause);
      run("clock", SoundFixesTest::clock);
      run("emitters", SoundFixesTest::emitters);
      run("fires", SoundFixesTest::fires);
      System.out.println("SoundFixesTest (" + args[0] + "): " + cases + " cases ok");
      System.out.flush();
      Runtime.getRuntime().halt(failed == 0 ? 0 : 1); // the game's static threads and FMOD stay out of the exit
   }

   private interface Group {
      void run() throws Throwable;
   }

   private static void run(String name, Group group) {
      try {
         group.run();
      } catch (Throwable t) {
         failed++;
         System.err.println("SoundFixesTest " + name + " (" + (on ? "sound" : "none") + ")");
         t.printStackTrace();
      }
   }

   private static void child(String setting, File game) throws Exception {
      List<String> command = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java")));
      command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
      command.addAll(List.of("--enable-native-access=ALL-UNNAMED", "-Djava.library.path=" + new File(game, "natives"), "-Dpzopt.bugFixes=" + setting,
         "-cp", System.getProperty("java.class.path"), "pzopt.SoundFixesTest", setting));
      check(new ProcessBuilder(command).directory(game).inheritIO().start().waitFor() == 0, "the cases with bugFixes=" + setting);
   }

   private static void expect(Object fixed, Object stock, Object got, String what) {
      Object want = on ? fixed : stock;
      check(want.equals(got), what + ": " + got + ", expected " + want);
      cases++;
   }

   private static void is(Object want, Object got, String what) {
      check(want.equals(got), what + ": " + got + ", expected " + want);
      cases++;
   }

   private static void settings() {
      check(BugFixes.on("all", "401", true) && BugFixes.on("sound", "401", true) && BugFixes.on("Sound", "419", true), "all and sound hold the group");
      check(!BugFixes.on("none", "401", true) && !BugFixes.on("", "401", true) && !BugFixes.on("none,sound", "401", true), "none");
      check(BugFixes.on("401, 403", "403", true) && !BugFixes.on("401,403", "40", true) && !BugFixes.on("401,403", "402", true), "a list names exactly its ids");
      check(!BugFixes.on("sound,-408", "408", true) && BugFixes.on("sound,-408", "407", true), "sound,-408");
      check(!BugFixes.on("all,-sound", "407", true) && BugFixes.on("all,-sound", "3", true) && BugFixes.on("all,-sound,407", "407", true), "all,-sound");
      check(!BugFixes.on("sound", "3", true) && BugFixes.on("3,sound", "3", true), "sound alone");
      cases += 6;
   }

   private static String at(SoundPlace p) {
      return p.x + " " + p.y + " " + p.z + " of " + p.squareX + "," + p.squareY + "," + p.squareZ;
   }

   /** 407: the point of an object by the side of its square it stands on. */
   private static void places() {
      is("10.5 20.0 1.0 of 10,20,1", at(SoundPlace.point(10, 20, 1, SoundPlace.N, true)), "north edge");
      is("10.0 20.5 0.0 of 10,20,0", at(SoundPlace.point(10, 20, 0, SoundPlace.W, true)), "west edge");
      is("10.5 21.0 0.0 of 10,20,0", at(SoundPlace.point(10, 20, 0, SoundPlace.S, true)), "south edge (a curtain)");
      is("11.0 20.5 0.0 of 10,20,0", at(SoundPlace.point(10, 20, 0, SoundPlace.E, true)), "east edge (a curtain)");
      is("10.5 20.5 0.0 of 10,20,0", at(SoundPlace.point(10, 20, 0, SoundPlace.NONE, true)), "a tree");
      is("-9.5 -20.0 -1.0 of -10,-20,-1", at(SoundPlace.point(-10, -20, -1, SoundPlace.N, true)), "negative squares");
      is("11.5 20.0 0.0 of 11,20,0", at(SoundPlace.between(10, 20, 12, 20, 0, SoundPlace.N, true)), "garage door of three");
      is("10.0 19.0 0.0 of 10,19,0", at(SoundPlace.between(10, 20, 10, 17, 0, SoundPlace.W, true)), "gate of four, west");
      check(SoundPlace.ofWall("SmashWindow") && SoundPlace.ofWall("HitBarricadeMetal") && SoundPlace.ofWall("WoodDoorBreak") && !SoundPlace.ofWall("ClothingDryerFinished") && !SoundPlace.ofWall(null), "sounds of walls");
      check(SoundPlace.isVoice("Character/Voice/Male/Cough") && SoundPlace.isVoice("Zombie/Voice/MaleA") && !SoundPlace.isVoice("Character/Foley/Footsteps") && !SoundPlace.isVoice(null), "voices");
      cases += 2;
   }

   /** 408: a north door of square (10, 20, 1): its own square, the one beside it, and the air beside an upper floor. */
   private static void occlusion() {
      SoundPlace door = SoundPlace.point(10, 20, 1, SoundPlace.N, true);
      is(0.0F, door.occlusion(false, squares(SoundPlace.SEEN, SoundPlace.HIDDEN, SoundPlace.GONE)), "seen from its own side");
      is(0.0F, door.occlusion(false, squares(SoundPlace.HIDDEN, SoundPlace.SEEN, SoundPlace.GONE)), "seen from the other side");
      is(1.0F, door.occlusion(false, squares(SoundPlace.HIDDEN, SoundPlace.HIDDEN, SoundPlace.SEEN)), "seen from neither");
      is(0.0F, door.occlusion(false, squares(SoundPlace.GONE, SoundPlace.SEEN, SoundPlace.GONE)), "its own square not loaded");
      is(1.0F, door.occlusion(false, squares(SoundPlace.GONE, SoundPlace.HIDDEN, SoundPlace.GONE)), "a square that is not loaded decides nothing");
      is(0.0F, door.occlusion(false, squares(SoundPlace.GONE, SoundPlace.GONE, SoundPlace.GONE)), "nothing loaded: clear as in the game");
      is(0.0F, door.occlusion(true, squares(SoundPlace.HIDDEN, SoundPlace.GONE, SoundPlace.SEEN)), "upper floor from the street");
      is(1.0F, door.occlusion(false, squares(SoundPlace.HIDDEN, SoundPlace.GONE, SoundPlace.SEEN)), "upper floor from a room");
      SoundPlace tree = SoundPlace.point(10, 20, 1, SoundPlace.NONE, true);
      is(1.0F, tree.occlusion(true, squares(SoundPlace.HIDDEN, SoundPlace.SEEN, SoundPlace.SEEN)), "no wall: one square");
   }

   private static SoundPlace.Squares squares(int own, int other, int ground) {
      return (x, y, z) -> {
         check(x == 10 && (y == 20 || y == 19), "asks only for the two squares: " + x + "," + y + "," + z);
         return z == 0 ? ground : y == 20 ? own : other;
      };
   }

   private static IsoGridSquare square(int x, int y, int z) throws Exception {
      IsoGridSquare square = FmodRig.bare(IsoGridSquare.class);
      square.x = x;
      square.y = y;
      square.z = z;
      return square;
   }

   private static String play(FMODSoundEmitter emitter, long sound) throws Throwable {
      check(sound != 0L, "the sound was created");
      emitter.tick();
      FmodRig.update(8);
      return FmodRig.position(sound);
   }

   /** 407: what FMOD is told for a door, a window and a tree played on a character's emitter, and after the character walked on. */
   private static void atObject() throws Throwable {
      FmodRig.define("TestDoor", "Object/Door/Open");
      FMODSoundEmitter hands = new FMODSoundEmitter();
      hands.parent = FmodRig.bare(IsoPlayer.class);
      hands.setPos(10.2F, 19.3F, 1.0F);
      IsoDoor door = FmodRig.bare(IsoDoor.class);
      door.square = square(12, 20, 1);
      door.north = true;
      long sound = hands.playSoundImpl("TestDoor", door);
      expect("12.5 20.0 3.0", "10.2 19.3 3.0", play(hands, sound), "407: a door");
      hands.setPos(8.0F, 15.0F, 1.0F);
      hands.tick();
      FmodRig.update(8);
      expect("12.5 20.0 3.0", "8.0 15.0 3.0", FmodRig.position(sound), "407: the character walks away from the door");
      hands.stopAll();
      IsoWindow window = FmodRig.bare(IsoWindow.class);
      window.square = square(5, 6, 0);
      expect("5.0 6.5 0.0", "8.0 15.0 3.0", play(hands, hands.playSoundImpl("TestDoor", window)), "407: a west window");
      hands.stopAll();
      IsoTree tree = FmodRig.bare(IsoTree.class);
      tree.square = square(3, 4, 0);
      SoundPlace.next(tree);
      sound = hands.playSoundImpl("TestDoor", (IsoObject) null);
      SoundPlace.done();
      expect("3.5 4.5 0.0", "8.0 15.0 3.0", play(hands, sound), "407: a tree named by the hint");
      hands.stopAll();
      is("8.0 15.0 3.0", play(hands, hands.playSoundImpl("TestDoor", (IsoObject) null)), "407: a sound of the character itself");
      is("8.0 15.0 3.0", play(hands, hands.playSoundImpl("TestDoor", (IsoObject) hands.parent)), "407: the character as the parent");
      hands.stopAll();
      FMODSoundEmitter world = new FMODSoundEmitter();
      world.setPos(1.5F, 2.5F, 0.0F);
      is("1.5 2.5 0.0", play(world, world.playSoundImpl("TestDoor", door)), "407: a world emitter stays where it is");
      world.stopAll();
   }

   /** 419: one height and the middle of the square for every way to play a sound on a square. */
   private static void heights() throws Throwable {
      FMODSoundEmitter world = new FMODSoundEmitter();
      is("7.5 8.5 3.0", play(world, world.playSound("TestDoor", square(7, 8, 1))), "419: playSound on a square");
      world.stopAll();
      expect("7.5 8.5 3.0", "7.5 8.5 4.5", play(world, world.playSoundImpl("TestDoor", square(7, 8, 1))), "419: playSoundImpl on a square");
      world.stopAll();
      expect("7.5 8.5 3.0", "7.0 8.0 3.0", play(world, world.playSound("TestDoor", 7, 8, 1)), "419: playSound with x, y, z");
      world.stopAll();
   }

   /** 409: two alarms ring at two houses, the first ends, the second goes on. */
   private static void alarms() throws Throwable {
      FmodRig.define("HouseAlarm", "Meta/HouseAlarm");
      GameClient.client = true; // no noise for zombies: there is no world here
      IsoPlayer.setInstance(FmodRig.bare(IsoPlayer.class));
      Alarm one = HouseAlarm.create(100, 200);
      Alarm two = HouseAlarm.create(300, 400);
      is(on, one instanceof HouseAlarm, "409: the class of an alarm");
      int before = playing();
      one.update();
      two.update();
      FmodRig.update(8);
      expect(2, 1, playing() - before, "409: events of two alarms");
      ByteBuffer saved = ByteBuffer.allocate(64);
      one.save(saved);
      saved.putInt(777).flip();
      Alarm loaded = HouseAlarm.create(0, 0);
      loaded.load(saved, 1);
      is(777, saved.getInt(), "409: the save has the game's length");
      ByteBuffer again = ByteBuffer.allocate(64);
      loaded.save(again);
      is("100,200", again.getInt(0) + "," + again.getInt(4), "409: an alarm comes back from a save");
      if (on) {
         HouseAlarm.stopAll(List.of(one, two));
         FmodRig.update(40);
         is(0, playing() - before, "409: stopAll silences them");
      }
      GameClient.client = false;
   }

   /** 404: every repaired name leads to an event of the banks; a mod's sound of that name stays. (The scripts' own text is in the game's files.) */
   private static void names() throws Throwable {
      if (!on) {
         return;
      }
      int missing = 0; // Build 42.21's banks still have some of the events that 42.22 moved: nothing to repair there
      for (String[] e : SoundNames.EVENTS) {
         if (FMODManager.instance.getEventDescription("event:/" + e[1]) == null) {
            missing++;
         }
         FmodRig.define(e[0], e[1]);
      }
      check(missing > 1 && FMODManager.instance.getEventDescription("event:/Meta/RollDice") == null, "missing in the banks: " + missing);
      System.out.println("404: " + missing + " of " + SoundNames.EVENTS.length + " events missing in the banks");
      FmodRig.define("DrinkingFromMug", "Character/Survival/Drink/FromMug");
      FmodRig.define("ToggleStove", "Object/Stove/Toggle");
      FmodRig.define("MailboxLargeTransferItem", "Object/LargeContainers/MailboxLarge/TransferItem");
      FmodRig.define("PinballMachineAmbience", "World/Object/PinballMachine");
      FmodRig.define("CorpseDropByArms", "Character/Survival/Corpse/DropByArms");
      FmodRig.define("ToggleMicrowave", "Object/Door/Open"); // a mod's
      GameSounds.getSound("ChatRollDice").clips.get(0).event = "Object/Door/Open"; // a mod changed this one, its event exists
      GameSounds.getSound("ChatRollDice").clips.get(0).eventDescription = FMODManager.instance.getEventDescription("event:/Object/Door/Open");
      is(missing - 1 + SoundNames.NAMES.length - 1, SoundNames.repair(), "404: repaired");
      is(0, SoundNames.repair(), "404: the second time there is nothing to do");
      is("Object/Door/Open", GameSounds.getSound("ToggleMicrowave").clips.get(0).event, "404: a mod's name");
      is("Object/Door/Open", GameSounds.getSound("ChatRollDice").clips.get(0).event, "404: a mod's event");
      FMODSoundEmitter emitter = new FMODSoundEmitter();
      for (String[][] table : new String[][][]{SoundNames.EVENTS, SoundNames.NAMES}) {
         for (String[] e : table) {
            check(emitter.playSoundImpl(e[0], (IsoObject) null) != 0L, "404: " + e[0] + " plays");
            emitter.tick();
            check(!emitter.isEmpty(), "404: " + e[0] + " runs");
            emitter.stopAll();
            cases++;
         }
      }
   }

   /** 406: the names the maps use. */
   private static void roomTones() throws Throwable {
      Class<?> type = Class.forName("zombie.audio.parameters.ParameterRoomTypeEx$RoomType");
      Field f = type.getDeclaredField("lowercaseMap");
      f.setAccessible(true);
      Map<?, ?> map = (Map<?, ?>) f.get(null);
      expect("Offices", "null", String.valueOf(map.get("Office")), "406: Office");
      expect("Warehousestorage", "null", String.valueOf(map.get("Warehouse")), "406: Warehouse");
   }

   /** 402: the heartbeat takes the parameter through the character's emitter calls. */
   private static void heart() throws Throwable {
      FmodRig.define("HeartBeat", "Character/Foley/Heartbeat");
      FMODSoundEmitter body = new FMODSoundEmitter();
      long heart = body.playSoundImpl("HeartBeat", (IsoObject) null);
      body.setParameterValueByName(heart, "MoodlePanic", 0.75F); // before its first tick
      body.tick();
      FmodRig.update(4);
      is(0.75F, FmodRig.parameter(heart, "MoodlePanic"), "402: given before the event starts");
      body.setParameterValueByName(heart, "MoodlePanic", 1.0F);
      FmodRig.update(4);
      is(1.0F, FmodRig.parameter(heart, "MoodlePanic"), "402: given while it plays");
      body.stopAll();
   }

   /** The list's item "pause calls the channel function on a channel group" is no bug: the library takes it. */
   private static void pause() throws Throwable {
      long group = javafmod.FMOD_System_CreateChannelGroup("SoundFixesTest");
      javafmod.FMOD_Channel_SetPaused(group, true); // SoundManager.pauseSoundAndMusic
      is(true, FmodRig.paused(group), "the game's pause of sound files");
      javafmod.FMOD_ChannelGroup_SetPaused(group, false); // SoundManager.resumeSoundAndMusic
      is(false, FmodRig.paused(group), "the game's end of the pause");
   }

   /** A character's emitter that sends no packets (there is no server here): what a ringing clock asks of one. */
   private static final class Body extends zombie.characters.BaseCharacterSoundEmitter {
      final FMODSoundEmitter extra = new FMODSoundEmitter();

      private Body(IsoPlayer player) {
         super(player);
      }

      @Override
      public void register() {}

      @Override
      public void unregister() {}

      @Override
      public long playVocals(String var1) { return 0L; }

      @Override
      public void playFootsteps(String var1, float var2) {}

      @Override
      public long playSound(String var1) { return 0L; }

      @Override
      public long playSound(String var1, IsoObject var2) { return this.extra.playSoundImpl(var1, var2); }

      @Override
      public long playSoundImpl(String var1, IsoObject var2) { return 0L; }

      @Override
      public void tick() { this.extra.tick(); }

      @Override
      public void set(float var1, float var2, float var3) {}

      @Override
      public boolean isClear() { return false; }

      @Override
      public void setPitch(long var1, float var3) {}

      @Override
      public void setVolume(long var1, float var3) {}

      @Override
      public int stopSound(long var1) { return this.extra.stopSound(var1); }

      @Override
      public int stopSoundDelayRelease(long var1) { return 0; }

      @Override
      public void stopSoundLocal(long var1) {}

      @Override
      public void stopOrTriggerSoundLocal(long var1) {}

      @Override
      public int stopSoundByName(String var1) { return 0; }

      @Override
      public void stopOrTriggerSound(long var1) {}

      @Override
      public void stopOrTriggerSoundByName(String var1) {}

      @Override
      public void stopAll() {}

      @Override
      public boolean hasSoundsToStart() { return false; }

      @Override
      public boolean isPlaying(long var1) { return this.extra.isPlaying(var1); }

      @Override
      public boolean isPlaying(String var1) { return false; }

      @Override
      public void setParameterValue(long var1, FMOD_STUDIO_PARAMETER_DESCRIPTION var3, float var4) {}

      @Override
      public void setParameterValueByName(long var1, String var3, float var4) {}
   }

   /** 405 (multiplayer clients: only there a clock rings on the player): dropped, picked up again and put into a bag while it rings. */
   private static void clock() throws Throwable {
      FmodRig.define("AlarmClockLoop", "Character/Survival/AlarmClockRinging");
      String event = "event:/Character/Survival/AlarmClockRinging";
      IsoPlayer player = FmodRig.bare(IsoPlayer.class);
      FmodRig.set(IsoGameCharacter.class, player, "emitter", new Body(player));
      FMODSoundEmitter item = new FMODSoundEmitter();
      ItemContainer pocket = FmodRig.bare(ItemContainer.class);
      pocket.parent = player;
      pocket.setSourceGrid(square(40, 50, 0));
      ItemContainer shelf = FmodRig.bare(ItemContainer.class);
      shelf.setSourceGrid(square(41, 50, 0));
      InventoryItem backpack = FmodRig.bare(InventoryItem.class);
      backpack.setContainer(pocket);
      ItemContainer inBag = FmodRig.bare(ItemContainer.class);
      inBag.containingItem = backpack;
      AlarmClock clock = FmodRig.bare(AlarmClock.class);
      GameClient.client = true;
      try {
         clock.setContainer(pocket);
         ring(clock, item, player);
         is(1, FmodRig.instances(event), "405: on the player");
         clock.setContainer(shelf);
         ring(clock, item, player);
         expect(1, 2, FmodRig.instances(event), "405: put on a shelf");
         is("41.5 50.5 0.0", item.x + " " + item.y + " " + item.z, "405: its place");
         clock.setContainer(pocket);
         ring(clock, item, player);
         expect(1, 3, FmodRig.instances(event), "405: taken again");
         clock.setContainer(inBag);
         String bag;
         try {
            ring(clock, item, player);
            bag = "rings " + FmodRig.instances(event);
         } catch (NullPointerException e) {
            bag = "error";
         }
         expect("rings 1", "error", bag, "405: in a bag the player carries");
      } finally {
         GameClient.client = false;
      }
   }

   private static void ring(AlarmClock clock, FMODSoundEmitter item, IsoPlayer player) throws Throwable {
      for (int i = 0; i < 3; i++) {
         IsoPlayer.players[0] = player; // a local player while the clock asks; not while the emitters tick: there is no map to look for walls in
         try {
            clock.updateSound(item);
         } finally {
            IsoPlayer.players[0] = null;
         }
         item.tick();
         player.getEmitter().tick();
         FmodRig.update(20);
      }
   }

   /** 411 and 418: what becomes of an emitter given to the world. */
   private static void emitters() throws Throwable {
      IsoWorld world = FmodRig.bare(IsoWorld.class);
      ArrayList<Object> current = new ArrayList<>();
      FmodRig.set(IsoWorld.class, world, "freeEmitters", new ArrayDeque<>());
      FmodRig.set(IsoWorld.class, world, "currentEmitters", current);
      FmodRig.set(IsoWorld.class, world, "emitterOwners", new HashMap<>());
      BaseSoundEmitter hook = world.getFreeEmitter();
      world.setEmitterOwner(hook, FmodRig.bare(IsoTree.class));
      world.takeOwnershipOfEmitter(hook);
      expect(1, 0, current.size(), "418: the hook's emitter stays with the world");
      BaseSoundEmitter radio = world.getFreeEmitter();
      world.takeOwnershipOfEmitter(radio);
      is(false, current.contains(radio), "418: taking an emitter without an owner");
      FmodRig.define("SmokeBombLoop", "Meta/HouseAlarm");
      FmodRig.define("SmokeBombExplode", "Object/Door/Open");
      long loop = radio.playSoundImpl("SmokeBombLoop", (IsoObject) null);
      long bang = radio.playSoundImpl("SmokeBombExplode", (IsoObject) null);
      radio.tick();
      world.returnOwnershipOfEmitter(radio);
      expect(false, true, radio.isPlaying(loop), "411: the loop of a smoke bomb nobody owns");
      is(true, radio.isPlaying(bang), "411: its bang rings out");
      is(true, current.contains(radio), "411: the world updates it until it is silent");
      radio.stopAll();
   }

   /** 410: which fires ask for a sound place. */
   private static void fires() throws Throwable {
      Field f = IsoFireManager.class.getDeclaredField("fireSounds");
      f.setAccessible(true);
      Field list = f.getType().getDeclaredField("fires");
      list.setAccessible(true);
      List<?> fires = (List<?>) list.get(f.get(null));
      int before = fires.size();
      IsoFire smoke = FmodRig.bare(IsoFire.class);
      smoke.smoke = true;
      smoke.lifeStage = 4;
      IsoFire embers = FmodRig.bare(IsoFire.class);
      embers.lifeStage = 5;
      IsoFire flames = FmodRig.bare(IsoFire.class);
      flames.lifeStage = 3;
      IsoFireManager.updateSound(smoke);
      IsoFireManager.updateSound(embers);
      IsoFireManager.updateSound(flames);
      expect(1, 3, fires.size() - before, "410: smoke, embers and flames");
      is(true, fires.contains(flames), "410: flames");
   }

   private static int playing() throws Throwable {
      return FmodRig.instances("event:/Meta/HouseAlarm");
   }
}
