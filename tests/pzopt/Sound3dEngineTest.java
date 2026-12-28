package pzopt;

import fmod.fmod.FMODManager;
import fmod.javafmod;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

/** What becomes of sound3d's events, on the game's FMOD library and banks (FmodRig), without the game: sounds shorter than a tick, sounds nobody reports as ended, a new world. */
public class Sound3dEngineTest {
   private static SoundEngine engine;
   private static FmodCore core;
   private static long now = 1_000_000_000L;

   public static void main(String[] args) throws Throwable {
      if (args.length == 0) {
         File game = new File(zombie.SoundManager.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParentFile();
         if (game.getName().equals("dev")) { // a test against a copy of the jar
            game = new File("/games/steamapps/common/ProjectZomboid/projectzomboid");
         }
         if (!FmodRig.available(game)) {
            System.out.println("Sound3dEngineTest: no FMOD library in " + game + ", skipped");
            return;
         }
         List<String> command = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java")));
         command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
         command.addAll(List.of("--enable-native-access=ALL-UNNAMED", "-Djava.library.path=" + new File(game, "natives"), "-cp", System.getProperty("java.class.path"), "pzopt.Sound3dEngineTest", "fmod"));
         Check.check(new ProcessBuilder(command).directory(game).inheritIO().start().waitFor() == 0, "the cases with FMOD");
         return;
      }
      int bad = 0;
      try {
         cases();
         System.out.println("Sound3dEngineTest ok");
      } catch (Throwable t) {
         t.printStackTrace();
         bad = 1;
      }
      System.out.flush();
      Runtime.getRuntime().halt(bad); // FMOD's threads stay out of the exit
   }

   private static void cases() throws Throwable {
      Check.check(FmodCore.roomForJava(java.nio.file.Path.of("natives", System.mapLibraryName("fmod"))), "the stack of Studio's thread");
      FmodRig.start();
      FmodRig.listener(22.5F, 23.5F, 0);
      long master = javafmod.FMOD_System_GetMasterChannelGroup();
      core = new FmodCore(null, null);
      core.systemOf(master);
      long any = event("event:/Object/Door/Open");
      long studio = core.studioOf(any);
      javafmod.FMOD_Studio_ReleaseEventInstance(any);
      core.guard(studio, true); // would end the JVM here if the stack had been set in another copy of the library than the game's
      FmodRig.update(20);
      long under = FmodCore.updates();
      Check.check(under > 2, "Studio updates under the lock: " + under);
      engine = new SoundEngine(core, null, master, true, 1, 1);
      engine.listen(new float[]{22.5F, 23.5F, 0});
      SoundHouse.house(SoundMap.WALL_BRICK, SoundMap.WALL_BRICK);
      for (SoundMap.Cells[] row : SoundHouse.world) {
         for (SoundMap.Cells c : row) {
            engine.chunks.add(c);
         }
      }
      steps(3);

      long alarm = event("event:/Meta/HouseAlarm");
      SoundEngine.Voice v = engine.starting(alarm, 27.5F, 23.5F, 0, 0.5F);
      Check.check(engine.voice(alarm) == v, "known before the worker has looked");
      javafmod.FMOD_Studio_StartEvent(alarm);
      steps(40);
      Check.check(engine.attaches == 1 && engine.muffled == 1, "attached and behind the wall: " + engine.report());
      engine.forget();
      steps(40);
      Check.check(engine.muffled == 0, "a new world has none of the old walls: " + engine.report());

      long shorter = event("event:/Object/Door/Open");
      v = engine.starting(shorter, 27, 23, 0, 0.5F);
      javafmod.FMOD_Studio_StartEvent(shorter);
      javafmod.FMOD_Studio_EventInstance_Stop(shorter, true);
      javafmod.FMOD_Studio_ReleaseEventInstance(shorter);
      v.dead = true;
      steps(5);
      Check.check(engine.voice(shorter) == null, "begun and ended inside a tick");

      long untold = event("event:/Object/Door/Open");
      engine.starting(untold, 27, 23, 0, 0.5F);
      javafmod.FMOD_Studio_StartEvent(untold);
      steps(5);
      Check.check(engine.voice(untold) != null, "a door that plays");
      javafmod.FMOD_Studio_EventInstance_Stop(untold, true);
      javafmod.FMOD_Studio_ReleaseEventInstance(untold);
      steps(60);
      Check.check(engine.voice(untold) == null, "ended and nobody said so");
      Check.check(engine.voice(alarm) != null, "the alarm goes on");
      Check.check(engine.report().contains("fmod errors none"), engine.report());
      ambience();
      core.guard(studio, false);
      FmodRig.update(5);
      under = FmodCore.updates();
      FmodRig.update(20);
      Check.check(FmodCore.updates() == under, "and no longer");
   }

   /** The world's ambience (rain, wind, birds): the game keeps it at the player's x, y on level 0, on whatever level the player is. */
   private static void ambience() throws Throwable {
      SoundHouse.house(SoundMap.WALL_LIGHT, SoundMap.DOORWAY); // ground floor, upstairs, its roof is level 2
      for (int y = 20; y < 26; y++) {
         for (int x = 20; x < 30; x++) {
            SoundHouse.set('f', x, y, -1, SoundMap.FLOOR_HARD); // a basement under the ground floor
            if (x == 20) SoundHouse.set('w', x, y, -1, SoundMap.WALL_BRICK);
            if (x == 29) SoundHouse.set('w', x + 1, y, -1, SoundMap.WALL_BRICK);
            if (y == 20) SoundHouse.set('n', x, y, -1, SoundMap.WALL_BRICK);
            if (y == 25) SoundHouse.set('n', x, y + 1, -1, SoundMap.WALL_BRICK);
         }
         for (int x = 30; x < 33; x++) {
            SoundHouse.set('f', x, y, 1, SoundMap.FLOOR_WOOD); // a balcony on level 1 with a roof
            SoundHouse.set('f', x, y, 2, SoundMap.FLOOR_WOOD);
         }
      }
      engine.forget();
      for (SoundMap.Cells[] row : SoundHouse.world) {
         for (SoundMap.Cells c : row) {
            engine.chunks.add(c);
         }
      }
      engine.ambience = FMODManager.instance.getEventDescription("event:/World/Ambiance").address;
      long rain = event("event:/World/Ambiance");
      SoundEngine.Voice v = engine.starting(rain, 40.5F, 23.5F, 0, 0.4F);
      javafmod.FMOD_Studio_StartEvent(rain);
      // the place, whether it is a room to the game, the ambience's loss and distance there; upstairs as on the ground floor, a basement hears it through its ceiling
      Object[][] places = {{"street", 40.5F, 0, false, 0F, 0F}, {"ground floor room", 22.5F, 0, true, 0F, 0F}, {"room upstairs", 22.5F, 1, true, 0F, 0F}, {"roof", 22.5F, 2, false, 0F, 0F},
            {"covered balcony", 31.5F, 1, false, 0F, 0F}, {"porch below it", 31.5F, 0, false, 0F, 0F}, {"basement", 22.5F, -1, true, 11F, 3F}, {"roof again", 22.5F, 2, false, 0F, 0F}, {"room upstairs again", 22.5F, 1, true, 0F, 0F}};
      for (Object[] p : places) {
         float x = (Float) p[1], z = (Integer) p[2];
         engine.roomless = !(Boolean) p[3];
         engine.listen(new float[]{x, 23.5F, z});
         FmodRig.listener(x, 23.5F, z);
         v.x = x;
         steps(60);
         String now = engine.place(), told = engine.tell(rain);
         System.out.println("  " + p[0] + ": " + now);
         Check.check(told.startsWith(String.format(java.util.Locale.ROOT, "loss %s, %.1f squares, up 0, round 0.00, moved by ", (Float) p[4] == 0 ? "0.0 0.0 0.0" : "5.0 11.0 25.0", (Float) p[5])), p[0] + ": " + now);
         boolean roof = ((String) p[0]).startsWith("roof");
         Check.check(!roof || now.contains("under the sky") && told.endsWith("reverb 0"), p[0] + ": " + now);
         Check.check(!roof || FmodRig.position(rain).equals(x + " 23.5 " + z * 3), "at the ear: " + FmodRig.position(rain));
      }
      Check.check(engine.report().contains("fmod errors none"), engine.report());
   }

   private static long event(String path) {
      return javafmod.FMOD_Studio_System_CreateEventInstance(FMODManager.instance.getEventDescription(path).address);
   }

   private static void steps(int n) throws InterruptedException {
      for (int i = 0; i < n; i++) {
         FmodRig.update(2);
         engine.look(now);
         engine.round(now);
         now += 20_000_000L;
      }
   }
}
