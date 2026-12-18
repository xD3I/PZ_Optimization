package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import se.krka.kahlua.converter.KahluaConverterManager;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimNode;
import zombie.core.skinnedmodel.advancedanimation.LiveAnimNode;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.LightingJNI;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteGrid;

/** The loop pass' fourth round: the items that run without a world, with their checks on. The others have their check in the game only. */
public class LoopRoundFourTest {
   private static sun.misc.Unsafe unsafe;

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L37,L44,L57,L60,A5,A6,A7,A8,A16,G6,G7,G15");
      System.setProperty("pzopt.devLoopCheck", "true");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      Check.check(LoopAb.on(LoopAb.I_L57) && LoopAb.on(LoopAb.I_G6) && LoopCheck.ON, "items and checks on");
      shore();
      spriteGrid();
      converters();
      overloads();
      sneak();
      thumps();
      puddles();
      visibleRooms();
      entities();
      basements();
      zones();
      directions();
      for (int id : new int[] {LoopAb.I_L44, LoopAb.I_A16, LoopAb.I_L57, LoopAb.I_A5, LoopAb.I_A6, LoopAb.I_A7, LoopAb.I_A8, LoopAb.I_G6, LoopAb.I_G15}) {
         Check.check(LoopCheck.checks(id) > 0L && LoopCheck.diffs(id) == 0L, LoopAb.name(id) + ":" + LoopCheck.describe());
      }
      System.out.println("LoopRoundFourTest: ok");
   }

   private static Object field(Class<?> c, Object o, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f.get(o);
   }

   /** L37, river speed: the first dry offset of the sorted list gives the float the game's walk over all 100 gives. */
   private static void shore() throws Exception {
      Class<?> c = Class.forName("zombie.iso.IsoWaterFlow");
      int[] dx = (int[])field(c, null, "pzoptDx"), dy = (int[])field(c, null, "pzoptDy");
      float[] slow = (float[])field(c, null, "pzoptSlow");
      Random r = new Random(37);
      for (int round = 0; round < 50000; round++) {
         boolean[][] dry = new boolean[10][10];
         int parts = 1 + r.nextInt(60);
         float s = 1.0F;
         for (int x = -5; x < 5; x++) {
            for (int y = -5; y < 5; y++) {
               if (dry[x + 5][y + 5] = r.nextInt(parts) == 0) {
                  s = (float)Math.min(s, Math.max(0.0, Math.sqrt(x * x + y * y)) / 4.0);
               }
            }
         }
         float ours = 1.0F;
         for (int i = 0; i < slow.length; i++) {
            if (dry[dx[i] + 5][dy[i] + 5]) {
               ours = slow[i];
               break;
            }
         }
         Check.check(ours == s, "shore " + ours + " / " + s);
      }
   }

   /** L57: the place of a sprite in its grid, also after changes, for a sprite that is in two grids, twice in one, and in none. */
   private static void spriteGrid() {
      Random r = new Random(57);
      IsoSprite[] sprites = new IsoSprite[12];
      for (int i = 0; i < sprites.length; i++) {
         sprites[i] = new IsoSprite();
      }
      IsoSpriteGrid[] grids = {new IsoSpriteGrid(3, 2, 2), new IsoSpriteGrid(2, 2, 1), new IsoSpriteGrid(1, 4, 1)};
      for (int round = 0; round < 20000; round++) {
         IsoSpriteGrid grid = grids[r.nextInt(grids.length)];
         if (r.nextInt(8) == 0) {
            grid.setSprite(r.nextInt(4), r.nextInt(4), r.nextInt(2), r.nextInt(5) == 0 ? null : sprites[r.nextInt(sprites.length)]);
         }
         IsoSprite sprite = sprites[r.nextInt(sprites.length)];
         int expected = -1;
         for (int i = grid.getSpriteCount() - 1; i >= 0; i--) {
            if (grid.getSpriteFromIndex(i) == sprite) {
               expected = i;
            }
         }
         Check.check(grid.getSpriteIndex(sprite) == expected, "place of a sprite");
      }
   }

   /** A6: every pair of a Lua value and a Java class twice, against the walk the game makes (the check inside compares). */
   private static void converters() {
      KahluaConverterManager m = new LuaVm().converters;
      Object[] values = {1.0, 2.5, -7.0, Double.NaN, "text", Boolean.TRUE, new Object(), new ArrayList<>(), new HashMap<>()};
      Class<?>[] classes = {int.class, float.class, double.class, long.class, short.class, byte.class, char.class, boolean.class, Integer.class, Float.class,
         Double.class, Number.class, Object.class, String.class, CharSequence.class, List.class, ArrayList.class, Comparable.class, Boolean.class, IsoDirections.class};
      for (int round = 0; round < 3; round++) {
         for (Object v : values) {
            for (Class<?> c : classes) {
               Object o;
               try {
                  o = m.fromLuaToJava(v, c);
               } catch (RuntimeException e) {
                  continue; // no boxed class for this primitive in the game's table
               }
               if (v instanceof Double d && c == int.class) {
                  Check.check(o.equals(d.intValue()), "int of " + d);
               }
            }
         }
         Check.check(m.fromLuaToJava(null, int.class) == null, "null");
         zombie.Lua.KahluaNumberConverter.install(m); // a change of the tables: every kept route is built again
      }
   }

   public static final class Overloads {
      public String f(int a) {
         return "int";
      }

      public String f(String a) {
         return "string";
      }

      public String f(Object a, boolean b) {
         return "object boolean";
      }

      public String f(String a, int b) {
         return "string int";
      }

      public String f(Double a, Double b) {
         return "doubles";
      }

      public String f(IsoDirections a, int b) {
         return "direction int";
      }
   }

   /** A5: calls of an overloaded method with changing kinds of arguments: the answer of the overload the game's passes pick (the check inside compares each pick). */
   private static void overloads() throws Exception {
      LuaVm vm = new LuaVm();
      for (Method m : Overloads.class.getDeclaredMethods()) {
         vm.exposer.exposeMethod(Overloads.class, m, vm.env);
      }
      vm.env.rawset("O", new Overloads());
      vm.env.rawset("D", IsoDirections.N);
      Object closure = se.krka.kahlua.luaj.compiler.LuaCompiler.loadstring(
         "local out = {}; for i = 1, 400 do local k = i % 6;"
            + " if k == 0 then out[i] = O:f(1) elseif k == 1 then out[i] = O:f('a') elseif k == 2 then out[i] = O:f(O, true)"
            + " elseif k == 3 then out[i] = O:f('a', 2) elseif k == 4 then out[i] = O:f(1, 2) else out[i] = O:f(D, 3) end end; return table.concat(out, ',')",
         "overloads", vm.env);
      Object[] result = vm.thread.pcall(closure, new Object[0]);
      Check.check(Boolean.TRUE.equals(result[0]), "the script ran: " + (result.length > 1 ? result[1] : ""));
      String[] names = ((String)result[1]).split(",");
      String[] expected = {"int", "string", "object boolean", "string int", "doubles", "direction int"};
      for (int i = 1; i <= 400; i++) {
         Check.check(names[i - 1].equals(expected[i % 6]), "call " + i + ": " + names[i - 1]);
      }
   }

   private static IsoGridSquare square(List<IsoObject> objects) throws Exception {
      IsoGridSquare s = (IsoGridSquare)unsafe.allocateInstance(IsoGridSquare.class);
      unsafe.putObject(s, unsafe.objectFieldOffset(IsoGridSquare.class.getDeclaredField("objects")), objects);
      return s;
   }

   private static IsoSprite sprite(String name) {
      IsoSprite s = new IsoSprite();
      s.name = name;
      return s;
   }

   /** A7: every sprite of the game's table and a few others, in every direction, against the game's walk (the check inside). */
   private static void sneak() throws Exception {
      Class<?> c = zombie.characters.IsoZombie.class;
      Object zombie = unsafe.allocateInstance(c);
      Method coeff = c.getDeclaredMethod("closeSneakBonusCoeff", IsoGridSquare.class, IsoDirections.class);
      coeff.setAccessible(true);
      List<String> names = new ArrayList<>(((java.util.Map<String, String>)field(c, null, "temporaryMapCloseSneakBonusDir")).keySet());
      Check.check(names.size() > 50, "table: " + names.size());
      Random r = new Random(7);
      int found = 0;
      for (int round = 0; round < 20000; round++) {
         List<IsoObject> objects = new ArrayList<>();
         for (int i = r.nextInt(4); i > 0; i--) {
            IsoObject o = (IsoObject)unsafe.allocateInstance(IsoObject.class);
            int kind = r.nextInt(4);
            o.sprite = kind == 0 ? null : sprite(kind == 1 ? null : kind == 2 ? "walls_interior_house_01_2" : names.get(r.nextInt(names.size())));
            objects.add(o);
         }
         if (coeff.invoke(zombie, square(objects), IsoDirections.values()[r.nextInt(8)]) != null) {
            found++;
         }
      }
      Check.check(found > 1000 && coeff.invoke(zombie, null, IsoDirections.N) == null, "values found: " + found);
   }

   /** A8: the thump times of nodes with and without thump events, also after an event is added. */
   private static void thumps() throws Exception {
      Random r = new Random(8);
      List<LiveAnimNode> nodes = new ArrayList<>();
      for (int i = 0; i < 200; i++) {
         AnimNode node = new AnimNode();
         for (int e = r.nextInt(5); e > 0; e--) {
            node.events.add(event(r));
         }
         LiveAnimNode live = (LiveAnimNode)unsafe.allocateInstance(LiveAnimNode.class);
         unsafe.putObject(live, unsafe.objectFieldOffset(LiveAnimNode.class.getDeclaredField("sourceNode")), node);
         nodes.add(live);
      }
      float[] times = new float[10];
      for (int round = 0; round < 20000; round++) {
         LiveAnimNode live = nodes.get(r.nextInt(nodes.size()));
         List<AnimEvent> events = live.getSourceNode().events;
         if (r.nextInt(50) == 0 && events.size() < 9) {
            events.add(event(r));
         }
         int n = zombie.characters.ThumpAnimations.getThumpTimes(live, times);
         int at = 0;
         for (AnimEvent e : events) {
            if (e.eventName.equalsIgnoreCase("ThumpFrame")) {
               float time = e.time == AnimEvent.AnimEventTime.PERCENTAGE ? e.timePc : e.time == AnimEvent.AnimEventTime.START ? 0.0F : 1.0F;
               Check.check(at < n && times[at] == time, "thump time");
               at++;
            }
         }
         Check.check(at == n, "thumps " + n + " / " + at);
      }
   }

   private static AnimEvent event(Random r) {
      AnimEvent e = new AnimEvent();
      e.eventName = r.nextBoolean() ? r.nextBoolean() ? "ThumpFrame" : "thumpframe" : "Other";
      e.time = AnimEvent.AnimEventTime.values()[r.nextInt(AnimEvent.AnimEventTime.values().length)];
      e.timePc = r.nextFloat();
      return e;
   }

   /** G6: the puddle's direction by street line, for every number and every order, against the game's walk (the check inside). */
   private static void puddles() throws Exception {
      Random r = new Random(6);
      int lines = 0;
      for (int round = 0; round < 50000; round++) {
         List<IsoObject> objects = new ArrayList<>();
         for (int i = r.nextInt(4); i > 0; i--) {
            IsoObject o = (IsoObject)unsafe.allocateInstance(IsoObject.class);
            if (r.nextInt(3) > 0) {
               ArrayList<zombie.iso.sprite.IsoSpriteInstance> attached = new ArrayList<>();
               for (int j = r.nextInt(4); j > 0; j--) {
                  var instance = (zombie.iso.sprite.IsoSpriteInstance)unsafe.allocateInstance(zombie.iso.sprite.IsoSpriteInstance.class);
                  int kind = r.nextInt(6);
                  instance.parentSprite = sprite(kind == 0 ? null : kind == 1 ? "blends_natural_01_22" : "street_trafficlines_01_" + r.nextInt(48));
                  attached.add(instance);
               }
               o.attachedAnimSprite = attached;
            }
            objects.add(o);
         }
         IsoGridSquare s = square(objects);
         s.z = -1; // below ground: no question to the regions, which need a world
         if (s.getPuddlesDir() != 8) {
            lines++;
         }
      }
      Check.check(lines > 5000, "street lines: " + lines);
   }

   /** G15: the kept answers follow the list when it is made again. */
   private static void visibleRooms() throws Exception {
      Class<?> c = LightingJNI.class;
      ArrayList<LightingJNI.VisibleRoom>[] lists = (ArrayList<LightingJNI.VisibleRoom>[])field(c, null, "visibleRooms");
      if (lists[0] == null) {
         lists[0] = new ArrayList<>();
      }
      Field age = c.getDeclaredField("pzoptRoomsAge");
      age.setAccessible(true);
      Random r = new Random(15);
      for (int round = 0; round < 2000; round++) {
         lists[0].clear();
         boolean[] listed = new boolean[40];
         for (int i = 0; i < 40; i++) {
            if (listed[i] = r.nextInt(3) == 0) {
               LightingJNI.VisibleRoom room = new LightingJNI.VisibleRoom();
               room.cellX = i % 3;
               room.cellY = i % 2;
               room.metaId = i;
               lists[0].add(room);
            }
         }
         age.setInt(null, age.getInt(null) + 1);
         for (int i = 0; i < 100; i++) {
            int room = r.nextInt(40);
            Check.check(LightingJNI.isRoomVisible(0, room % 3, room % 2, room) == listed[room], "room " + room);
            Check.check(!LightingJNI.isRoomVisible(0, room % 3 + 1, room % 2, room), "another cell");
         }
      }
      lists[0].clear();
      age.setInt(null, age.getInt(null) + 1);
   }

   /** L44: adds and removals in an unordered array, beside one the game's removeValue works on: the same order after every step, also for entities whose place was never written. */
   private static void entities() throws Exception {
      Class<?> c = zombie.entity.GameEntity.class, arrayClass = zombie.entity.util.Array.class;
      Method place = c.getDeclaredMethod("pzoptPlace", int.class, int.class), takeOut = c.getDeclaredMethod("pzoptTakeOut", arrayClass, int.class);
      place.setAccessible(true);
      takeOut.setAccessible(true);
      var ours = new zombie.entity.util.Array<zombie.entity.GameEntity>(false, 16);
      var game = new zombie.entity.util.Array<zombie.entity.GameEntity>(false, 16);
      List<zombie.entity.GameEntity> out = new ArrayList<>();
      for (int i = 0; i < 300; i++) {
         out.add(new zombie.vehicles.VehiclePart(null));
      }
      Random r = new Random(44);
      for (int step = 0; step < 40000; step++) {
         if (!out.isEmpty() && (ours.size == 0 || r.nextInt(2) == 0)) {
            var e = out.remove(r.nextInt(out.size()));
            ours.add(e);
            game.add(e);
            if (r.nextInt(20) > 0) {
               place.invoke(e, 5, ours.size - 1);
            }
         } else {
            var e = ours.get(r.nextInt(ours.size));
            takeOut.invoke(e, ours, 5);
            game.removeValue(e, true);
            out.add(e);
         }
         Check.check(ours.size == game.size, "size");
         if (step % 16 == 0) {
            for (int i = 0; i < ours.size; i++) {
               Check.check(ours.get(i) == game.get(i), "order at " + i);
            }
         }
      }
   }

   /** A16: the placements of every chunk round random ones, against the walk over all (the check inside); the list grows between the questions. */
   private static void basements() throws Exception {
      Class<?> c = Class.forName("zombie.basements.Basements");
      java.lang.reflect.Constructor<?> made = c.getDeclaredConstructor();
      made.setAccessible(true);
      Object basements = made.newInstance();
      ArrayList<Object> placements = (ArrayList<Object>)field(c, basements, "basementPlacements");
      Class<?> p = Class.forName("zombie.basements.BasementPlacement");
      java.lang.reflect.Constructor<?> placement = p.getDeclaredConstructor();
      placement.setAccessible(true);
      Method has = c.getDeclaredMethod("chunkHasBasement", zombie.iso.IsoChunk.class);
      has.setAccessible(true);
      zombie.iso.IsoChunk chunk = (zombie.iso.IsoChunk)unsafe.allocateInstance(zombie.iso.IsoChunk.class);
      Random r = new Random(16);
      int found = 0;
      for (int round = 0; round < 60; round++) {
         Object one = placement.newInstance();
         int[] values = {r.nextInt(400) - 100, r.nextInt(400) - 100, r.nextInt(30), r.nextInt(30)};
         String[] names = {"x", "y", "w", "h"};
         for (int i = 0; i < 4; i++) {
            Field f = p.getDeclaredField(names[i]);
            f.setAccessible(true);
            if (f.getType() == short.class) {
               f.setShort(one, (short)values[i]);
            } else {
               f.setInt(one, values[i]);
            }
         }
         placements.add(one);
         for (int i = 0; i < 2000; i++) {
            chunk.wx = r.nextInt(60) - 15;
            chunk.wy = r.nextInt(60) - 15;
            if ((Boolean)has.invoke(basements, chunk)) {
               found++;
            }
         }
      }
      Check.check(found > 1000, "chunks with a basement: " + found);
   }

   /** G7: the zones that meet a rectangle, collected over several chunks that share zones, in the order of the game's test (the list first). */
   private static void zones() throws Exception {
      Class<?> c = zombie.iso.IsoMetaChunk.class;
      Field zones = c.getDeclaredField("zones"), size = c.getDeclaredField("zonesSize");
      zones.setAccessible(true);
      size.setAccessible(true);
      Random r = new Random(7);
      int found = 0;
      for (int round = 0; round < 20000; round++) {
         var all = new zombie.iso.zones.Zone[12];
         for (int i = 0; i < all.length; i++) {
            all[i] = new zombie.iso.zones.Zone();
            all[i].x = r.nextInt(40);
            all[i].y = r.nextInt(40);
            all[i].z = r.nextInt(2);
            all[i].w = 1 + r.nextInt(12);
            all[i].h = 1 + r.nextInt(12);
         }
         int x = r.nextInt(40), y = r.nextInt(40), z = r.nextInt(3) == 0 ? Integer.MAX_VALUE : r.nextInt(2), w = 1 + r.nextInt(10), h = 1 + r.nextInt(10);
         ArrayList<zombie.iso.zones.Zone> ours = new ArrayList<>(), game = new ArrayList<>();
         for (int chunk = 0; chunk < 4; chunk++) {
            var mine = new zombie.iso.zones.Zone[8];
            int n = r.nextInt(9);
            for (int i = 0; i < n; i++) {
               mine[i] = all[r.nextInt(all.length)];
            }
            var meta = new zombie.iso.IsoMetaChunk();
            zones.set(meta, mine);
            size.setInt(meta, n);
            meta.getZonesIntersecting(x, y, z, w, h, ours);
            for (int i = 0; i < n; i++) {
               if (!game.contains(mine[i]) && mine[i].intersects(x, y, z, w, h)) {
                  game.add(mine[i]);
               }
            }
         }
         Check.check(ours.equals(game), "zones of round " + round);
         found += game.size();
      }
      Check.check(found > 5000, "zones: " + found);
   }

   /** L60: the arrays kept hold what values() gives, after everything above. */
   private static void directions() throws Exception {
      Check.check(java.util.Arrays.equals((Object[])field(zombie.characters.IsoPlayer.class, null, "pzoptDirections"), IsoDirections.values()), "IsoPlayer");
      Check.check(java.util.Arrays.equals((Object[])field(IsoGridSquare.class, null, "DIRECTIONS"), IsoDirections.values()), "IsoGridSquare");
   }
}
