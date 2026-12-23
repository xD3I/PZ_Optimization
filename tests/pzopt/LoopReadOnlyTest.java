package pzopt;

import java.io.DataInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Random;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameTime;
import zombie.Lua.LuaManager;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.sprite.IsoSprite;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehicleParts;

/** The third round's items that had only been read: D5, L32, L50, A2 and the order of F2's callbacks. (L38 has its check in the game.) */
public class LoopReadOnlyTest {
   private static sun.misc.Unsafe unsafe;

   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      System.setProperty("pzopt.loops", "D5,L32,L50,A2,F2");
      System.setProperty("pzopt.devLoopCheck", "true");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      Check.check(LoopAb.on(LoopAb.I_D5) && LoopAb.on(LoopAb.I_F2) && LoopCheck.ON, "items and checks on");
      callbackOrder();
      emptyRenders();
      fill();
      doors();
      emitter();
      Check.check(LoopCheck.checks(LoopAb.I_F2) > 0 && LoopCheck.diffs(LoopAb.I_F2) == 0, "F2: " + LoopCheck.describe());
      System.out.println("LoopReadOnlyTest: ok");
   }

   // ---- F2 ----

   private static final List<String> calls = new ArrayList<>();
   private static VehicleParts running;

   private static VehiclePart part(String id, String function) {
      VehiclePart part = new VehiclePart(null);
      var script = new zombie.scripting.objects.VehicleScript.Part();
      script.id = id;
      if (function != null) {
         script.luaFunctions = new gnu.trove.map.hash.THashMap<>();
         script.luaFunctions.put("update", function);
      }
      part.setScriptPart(script);
      return part;
   }

   /** The same vehicle updated by updatePart one by one (the game's loop) and by update(): the same callbacks, in the same order, with the same minutes, also when a callback moves the clock or a later part's time. */
   private static void callbackOrder() throws Exception {
      LuaVm vm = new LuaVm();
      LuaManager.env = vm.env;
      LuaManager.thread = vm.thread;
      LuaManager.caller = new LuaCaller(vm.converters);
      KahluaTable test = vm.platform.newTable();
      vm.env.rawset("Test", test);
      JavaFunction log = (frame, n) -> {
         VehiclePart part = (VehiclePart)frame.get(1);
         calls.add(part.getId() + " " + frame.get(2) + " at " + GameTime.getInstance().getWorldAgeHours());
         return 0;
      };
      test.rawset("log", log);
      test.rawset("clock", (JavaFunction)(frame, n) -> {
         log.call(frame, n);
         GameTime.getInstance().setTimeOfDay(GameTime.getInstance().getTimeOfDay() + 0.25F);
         return 0;
      });
      test.rawset("later", (JavaFunction)(frame, n) -> {
         log.call(frame, n);
         running.getPartByIndex(running.getPartCount() - 1).setLastUpdated(0.0F);
         return 0;
      });
      String[] functions = {"Test.log", "Test.clock", "Test.later", null, null, "Test.log"};
      Random r = new Random(17);
      int called = 0;
      for (int round = 0; round < 500; round++) {
         int n = 1 + r.nextInt(50);
         long seed = r.nextLong();
         float start = 7.0F + r.nextInt(10);
         List<String> game = run(n, seed, start, functions, true);
         List<String> ours = run(n, seed, start, functions, false);
         Check.check(game.equals(ours), "round " + round + "\n" + game + "\n" + ours);
         called += game.size();
      }
      Check.check(called > 2000, "callbacks: " + called);
   }

   private static List<String> run(int n, long seed, float start, String[] functions, boolean game) {
      Random r = new Random(seed);
      VehicleParts parts = new VehicleParts();
      for (int i = 0; i < n; i++) {
         VehiclePart part = part("P" + i, functions[r.nextInt(functions.length)]);
         part.setLastUpdated(r.nextInt(4) == 0 ? -1.0F : start - 7.0F + 24.0F - r.nextFloat() * 0.1F);
         parts.add(part);
      }
      running = parts;
      GameTime.getInstance().setNightsSurvived(1);
      GameTime.getInstance().setTimeOfDay(start);
      calls.clear();
      List<String> all = new ArrayList<>();
      for (int frame = 0; frame < 3; frame++) {
         boolean did = false;
         if (game) {
            for (int i = 0; i < parts.getPartCount(); i++) {
               did |= parts.updatePart(parts.getPartByIndex(i));
            }
         } else {
            did = parts.update();
         }
         all.add("frame " + frame + " " + did);
         all.addAll(calls);
         calls.clear();
         for (int i = 0; i < parts.getPartCount(); i++) {
            all.add("time " + parts.getPartByIndex(i).getLastUpdated());
         }
         GameTime.getInstance().setTimeOfDay(GameTime.getInstance().getTimeOfDay() + 0.01F);
      }
      return all;
   }

   // ---- A2 ----

   /** Every class of the game that is an IUpdater has a render() of one instruction: return. */
   private static void emptyRenders() throws Exception {
      Check.check(RenderLast.renderEmpty(), "the walk is left out");
      List<String> found = new ArrayList<>();
      try (JarFile jar = new JarFile(LuaVm.gameDir().resolve("projectzomboid.jar").toFile())) {
         for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements();) {
            JarEntry entry = e.nextElement();
            if (!entry.getName().startsWith("zombie/") || !entry.getName().endsWith(".class")) {
               continue;
            }
            byte[] bytes;
            try (InputStream in = jar.getInputStream(entry)) {
               bytes = in.readAllBytes();
            }
            int length = codeLength(bytes, "zombie/interfaces/IUpdater", "render", "()V");
            if (length >= 0) {
               found.add(entry.getName());
               Check.check(length == 1, entry.getName() + ": render() of " + length + " bytes");
            }
         }
      }
      Check.check(found.size() >= 4, "updaters: " + found);
      // G1: what the walk over a chunk's edges calls for each square is one return too
      try (JarFile jar = new JarFile(LuaVm.gameDir().resolve("projectzomboid.jar").toFile());
         InputStream in = jar.getInputStream(jar.getEntry("zombie/iso/IsoChunk.class"))) {
         int length = codeLength(in.readAllBytes(), null, "fixObjectAmbientEmittersOnSquare", null);
         Check.check(length == 1, "fixObjectAmbientEmittersOnSquare: " + length + " bytes");
      }
   }

   /** The code length of a method in a class that implements the interface itself (null: any class); 0 without an own one, -1 for other classes. */
   private static int codeLength(byte[] bytes, String implemented, String method, String descriptor) throws Exception {
      DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(bytes));
      in.readInt();
      in.readInt();
      int n = in.readUnsignedShort();
      Object[] pool = new Object[n];
      for (int i = 1; i < n; i++) {
         int tag = in.readUnsignedByte();
         switch (tag) {
            case 1 -> pool[i] = in.readUTF();
            case 7 -> pool[i] = in.readUnsignedShort();
            case 8, 16, 19, 20 -> in.readUnsignedShort();
            case 15 -> in.skipBytes(3);
            case 5, 6 -> {
               in.readLong();
               i++;
            }
            default -> in.readInt();
         }
      }
      int access = in.readUnsignedShort();
      in.readInt();
      boolean updater = implemented == null;
      for (int i = in.readUnsignedShort(); i > 0; i--) {
         updater |= implemented != null & pool[(Integer)pool[in.readUnsignedShort()]].equals(implemented);
      }
      if (!updater || (access & 0x0200) != 0) {
         return -1;
      }
      for (int kind = 0; kind < 2; kind++) {
         for (int members = in.readUnsignedShort(); members > 0; members--) {
            in.readUnsignedShort();
            Object name = pool[in.readUnsignedShort()], type = pool[in.readUnsignedShort()];
            for (int attributes = in.readUnsignedShort(); attributes > 0; attributes--) {
               Object attribute = pool[in.readUnsignedShort()];
               int length = in.readInt();
               if (kind == 1 && method.equals(name) && (descriptor == null || descriptor.equals(type)) && "Code".equals(attribute)) {
                  in.readInt();
                  return in.readInt();
               }
               in.skipBytes(length);
            }
         }
      }
      return 0;
   }

   // ---- L50 ----

   /** fillTask with objects that stand on no square: the task's part of the array is empty after it and nothing else changed. */
   private static void fill() throws Exception {
      Class<?> c = SchedulerClassify.class;
      Field levels = c.getDeclaredField("levels"), objs = c.getDeclaredField("objs"), n = c.getDeclaredField("streamN"), size = c.getDeclaredField("PER_TASK");
      Method task = c.getDeclaredMethod("fillTask", int.class);
      for (java.lang.reflect.AccessibleObject o : new java.lang.reflect.AccessibleObject[] {levels, objs, n, size, task}) {
         o.setAccessible(true);
      }
      Object[] array = (Object[])levels.get(null);
      Object[] objects = (Object[])objs.get(null);
      Object level = zombie.core.math.PZMath.class; // any enum constant of the array's type below
      level = array.getClass().getComponentType().getEnumConstants()[0];
      Object stray = unsafe.allocateInstance(IsoMovingObject.class);
      int per = size.getInt(null);
      for (int count : new int[] {0, 1, per - 1, per, per + 1, 2 * per, 2 * per + 3}) {
         for (int t = 0; t < 4; t++) {
            java.util.Arrays.fill(array, level);
            java.util.Arrays.fill(objects, 0, 4 * per, stray);
            n.setInt(null, count);
            task.invoke(null, t);
            for (int i = 0; i < 5 * per; i++) {
               boolean mine = i >= t * per && i < Math.min((t + 1) * per, count);
               Check.check((array[i] == null) == mine, "count " + count + " task " + t + " at " + i);
            }
         }
      }
      java.util.Arrays.fill(array, null);
      java.util.Arrays.fill(objects, null);
   }

   // ---- D5 ----

   private static void doors() throws Exception {
      Class<?> c = Class.forName("zombie.iso.fboRenderChunk.FBORenderCell");
      Object cell = unsafe.allocateInstance(c);
      Method[] seen = new Method[4];
      String[] names = {"hasSeenDoorW", "hasSeenDoorN", "hasSeenWindowW", "hasSeenWindowN"};
      for (int i = 0; i < 4; i++) {
         seen[i] = c.getDeclaredMethod(names[i], int.class, IsoGridSquare.class);
         seen[i].setAccessible(true);
      }
      long at = unsafe.objectFieldOffset(IsoGridSquare.class.getDeclaredField("objects"));
      IsoObjectType[] types = {IsoObjectType.doorFrW, IsoObjectType.doorW, IsoObjectType.doorFrN, IsoObjectType.doorN, IsoObjectType.wall, IsoObjectType.MAX, null};
      Random r = new Random(5);
      for (int round = 0; round < 3000; round++) {
         IsoGridSquare square = (IsoGridSquare)unsafe.allocateInstance(IsoGridSquare.class);
         zombie.util.list.PZArrayList<IsoObject> objects = new zombie.util.list.PZArrayList<>(IsoObject.class, 4); // the field's type before 42.22
         boolean[] expected = new boolean[4];
         for (int i = r.nextInt(6); i > 0; i--) {
            IsoObjectType type = types[r.nextInt(types.length)];
            IsoObject o;
            if (r.nextInt(4) == 0) {
               o = (IsoObject)unsafe.allocateInstance(zombie.iso.objects.IsoWindowFrame.class);
            } else {
               o = (IsoObject)unsafe.allocateInstance(IsoObject.class);
            }
            if (type != null) {
               o.sprite = new IsoSprite();
               o.sprite.setTileType(type);
               expected[0] |= type == IsoObjectType.doorFrW || type == IsoObjectType.doorW;
               expected[1] |= type == IsoObjectType.doorFrN || type == IsoObjectType.doorN;
               expected[2] |= square.isWindowOrWindowFrame(o, false);
               expected[3] |= square.isWindowOrWindowFrame(o, true);
            }
            objects.add(o);
         }
         unsafe.putObject(square, at, objects);
         for (int i = 0; i < 4; i++) {
            Check.check((Boolean)seen[i].invoke(cell, 0, square) == expected[i], names[i] + " round " + round);
         }
      }
   }

   // ---- L32 ----

   /** A silent emitter answers no without its lock; one with a sound is asked as before. */
   private static void emitter() throws Exception {
      Class<?> c = Class.forName("fmod.fmod.FMODSoundEmitter");
      Object emitter = unsafe.allocateInstance(c);
      Field toStart = c.getDeclaredField("toStart"), instances = c.getDeclaredField("instances");
      Class<?> kind = null;
      for (Class<?> inner : c.getDeclaredClasses()) {
         if (inner.getSuperclass() != null && inner.getSuperclass().getSimpleName().equals("Sound") && inner.getSimpleName().equals("FileSound")) {
            kind = inner;
         }
      }
      Check.check(kind != null, "a sound class");
      Field name = kind.getSuperclass().getDeclaredField("name");
      name.setAccessible(true);
      Method byName = c.getMethod("isPlaying", String.class), byRef = c.getMethod("isPlaying", long.class);
      ArrayList<Object>[] lists = new ArrayList[] {new ArrayList<>(), new ArrayList<>()};
      unsafe.putObject(emitter, unsafe.objectFieldOffset(toStart), lists[0]);
      unsafe.putObject(emitter, unsafe.objectFieldOffset(instances), lists[1]);
      Check.check(!(Boolean)byName.invoke(emitter, "a") && !(Boolean)byRef.invoke(emitter, 7L), "silent");
      for (ArrayList<Object> list : lists) {
         Object sound = unsafe.allocateInstance(kind);
         name.set(sound, "a");
         list.add(sound);
         Check.check((Boolean)byName.invoke(emitter, "a") && !(Boolean)byName.invoke(emitter, "b"), "one sound");
         list.clear();
         Check.check(!(Boolean)byName.invoke(emitter, "a"), "silent again");
      }
   }
}
