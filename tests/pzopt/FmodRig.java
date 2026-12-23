package pzopt;

import fmod.fmod.FMODManager;
import fmod.javafmod;
import fmod.javafmodJNI;
import java.io.File;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import zombie.GameSounds;
import zombie.SoundManager;
import zombie.audio.GameSound;
import zombie.audio.GameSoundClip;

import static pzopt.Check.check;

/**
 * The game's own FMOD library, banks and Java sound classes without the game and without a sound device: the output is FMOD's
 * "no sound, not in real time", every {@link #update} mixes one block. For tests that run in a JVM started in the game's folder
 * with -Djava.library.path=natives. What FMOD was told is read back through its C interface.
 */
final class FmodRig {
   private static final Linker LINKER = Linker.nativeLinker();
   private static SymbolLookup studio;
   private static SymbolLookup core;

   private FmodRig() {
   }

   /** Whether the game's Linux libraries are there. */
   static boolean available(File game) {
      return System.getProperty("os.name").startsWith("Linux") && new File(game, "natives/libfmodintegration64.so").isFile()
         && new File(game, "media/sound/banks/Desktop/ZomboidSound.bank").isFile();
   }

   static void start() throws Throwable {
      File natives = new File("natives");
      javafmodJNI.init();
      check(javafmod.FMOD_System_Create() == 0, "FMOD system");
      core = SymbolLookup.libraryLookup(Path.of(natives.getPath(), "libfmod.so"), Arena.global());
      studio = SymbolLookup.libraryLookup(Path.of(natives.getPath(), "libfmodstudio.so"), Arena.global());
      MemorySegment system = SymbolLookup.libraryLookup(Path.of(natives.getPath(), "libfmodintegration64.so"), Arena.global())
         .find("globalSystem").orElseThrow().reinterpret(8).get(ValueLayout.ADDRESS, 0);
      int r = (int) LINKER.downcallHandle(core.find("FMOD_System_SetOutput").orElseThrow(),
         FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)).invokeExact(system, 4);
      check(r == 0, "FMOD output: no sound (" + r + ")");
      check(javafmod.FMOD_System_Init(1024, 0L, 0x20300L) == 0, "FMOD init");
      for (String bank : new String[]{"ZomboidSound.strings", "ZomboidSound", "ZomboidSoundMP"}) {
         javafmod.FMOD_Studio_System_LoadBankFile(new File("media/sound/banks/Desktop/" + bank + ".bank").getAbsolutePath());
      }
      for (String step : new String[]{"initGlobalParameters", "initEvents"}) {
         Method m = FMODManager.class.getDeclaredMethod(step);
         m.setAccessible(true);
         m.invoke(FMODManager.instance);
      }
      listener(0.0F, 0.0F, 0.0F); // the library keeps a sound's direction in the struct this fills: without it FMOD refuses positions
      if (SoundManager.instance == null) {
         SoundManager.instance = new SoundManager();
      }
   }

   /** The game's listener (SoundListener.tick), z in storeys. */
   static void listener(float x, float y, float z) {
      float d = -0.70710677F;
      javafmod.FMOD_Studio_Listener3D(0, x, y, z * 3.0F, 0.0F, 0.0F, 0.0F, d, d, 0.0F, 0.0F, 0.0F, 1.0F);
   }

   /** Mixes blocks; FMOD's command thread gets a moment after each, so that what was set is in force when this returns. */
   static void update(int times) throws InterruptedException {
      for (int i = 0; i < times; i++) {
         javafmod.FMOD_System_Update();
         Thread.sleep(1L);
      }
   }

   /** A sound of the game's scripts: a name and its event. */
   static GameSound define(String name, String event) {
      GameSound sound = new GameSound();
      sound.name = name;
      GameSoundClip clip = new GameSoundClip(sound);
      clip.event = event;
      sound.clips.add(clip);
      GameSounds.addSound(sound);
      return sound;
   }

   private static MethodHandle studio(String name, FunctionDescriptor type) {
      return LINKER.downcallHandle(studio.find(name).orElseThrow(), type);
   }

   /** Where FMOD has this event: x, y, z (a storey is 3 units). */
   static String position(long event) throws Throwable {
      try (Arena arena = Arena.ofConfined()) {
         MemorySegment at = arena.allocate(48, 4);
         int r = (int) studio("FMOD_Studio_EventInstance_Get3DAttributes",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)).invokeExact(event, at);
         return r != 0 ? "error " + r : at.get(ValueLayout.JAVA_FLOAT, 0) + " " + at.get(ValueLayout.JAVA_FLOAT, 4) + " " + at.get(ValueLayout.JAVA_FLOAT, 8);
      }
   }

   /** The value this event's parameter was set to. */
   static float parameter(long event, String name) throws Throwable {
      try (Arena arena = Arena.ofConfined()) {
         MemorySegment value = arena.allocate(8, 4);
         int r = (int) studio("FMOD_Studio_EventInstance_GetParameterByName",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
            .invokeExact(event, arena.allocateFrom(name), value, MemorySegment.NULL);
         return r != 0 ? Float.NaN : value.get(ValueLayout.JAVA_FLOAT, 0);
      }
   }

   /** Whether a channel group is paused. */
   static boolean paused(long group) throws Throwable {
      try (Arena arena = Arena.ofConfined()) {
         MemorySegment value = arena.allocate(4, 4);
         int r = (int) LINKER.downcallHandle(core.find("FMOD_ChannelGroup_GetPaused").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)).invokeExact(group, value);
         check(r == 0, "channel group (" + r + ")");
         return value.get(ValueLayout.JAVA_INT, 0) != 0;
      }
   }

   /** How many instances of an event exist. */
   static int instances(String path) throws Throwable {
      try (Arena arena = Arena.ofConfined()) {
         MemorySegment count = arena.allocate(4, 4);
         int r = (int) studio("FMOD_Studio_EventDescription_GetInstanceCount",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)).invokeExact(FMODManager.instance.getEventDescription(path).address, count);
         return r != 0 ? -1 : count.get(ValueLayout.JAVA_INT, 0);
      }
   }

   private static final sun.misc.Unsafe UNSAFE = unsafe();

   private static sun.misc.Unsafe unsafe() {
      try {
         Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
         f.setAccessible(true);
         return (sun.misc.Unsafe) f.get(null);
      } catch (ReflectiveOperationException e) {
         throw new AssertionError(e);
      }
   }

   static void set(Class<?> type, Object target, String field, Object value) throws Exception {
      Field f = type.getDeclaredField(field);
      UNSAFE.putObject(target, UNSAFE.objectFieldOffset(f), value);
   }

   /** An object of the game without its constructor (it would want a world). */
   @SuppressWarnings("unchecked")
   static <T> T bare(Class<T> type) throws Exception {
      return (T) UNSAFE.allocateInstance(type);
   }
}
