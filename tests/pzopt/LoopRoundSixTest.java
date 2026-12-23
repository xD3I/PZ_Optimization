package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import zombie.core.random.RandAbstract;
import zombie.core.random.RandStandard;
import zombie.core.textures.Mask;
import zombie.core.utils.BooleanGrid;
import zombie.iso.BuildingDef;
import zombie.iso.RoomDef;
import zombie.iso.worldgen.attachments.AttachmentsHandler;
import zombie.iso.worldgen.utils.Direction;
import zombie.iso.worldgen.zombie.ClosestSelectionType;
import zombie.iso.worldgen.zombie.ZombieVoronoi;
import zombie.iso.worldgen.zones.ZoneGenerator;

/**
 * The loop pass' sixth round, and the two gaps of the fifth (G5, B2's walk over the alpha bytes). Both halves of an alternating
 * run answer the same question; G4, D15, D22-D24, E7-E11 and F13 have a check in the game only (devLoopCheck), G17 its own test.
 */
public class LoopRoundSixTest {
   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      System.setProperty("pzopt.loops", "B2,G5,N1,D19,D20,D26");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      ours(false);
      Check.check(!LoopAb.on(LoopAb.I_D26) && LoopAb.D26, "off half");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_D26) && !LoopAb.F14 && LoopCheck.ON, "items and checks on");
      part("alpha", LoopRoundSixTest::alpha);
      part("randomRoom", LoopRoundSixTest::randomRoom);
      part("voronoi", LoopRoundSixTest::voronoi);
      part("samples", LoopRoundSixTest::samples);
      part("attachments", LoopRoundSixTest::attachments);
      part("levels", LoopRoundSixTest::levels);
      for (int id : new int[] {LoopAb.I_G5, LoopAb.I_D19, LoopAb.I_D20, LoopAb.I_N1}) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundSixTest: ok");
   }

   private static final List<String> failed = new ArrayList<>();

   private interface Part {
      void run() throws Exception;
   }

   /** One part after the other: a failure does not hide the next one. */
   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         System.out.println("LoopRoundSixTest part " + name + " failed");
         e.printStackTrace(System.out);
         failed.add(name + ": " + e);
      }
      ours(true);
   }

   /** Which form answers from here on. */
   private static void ours(boolean on) {
      GtAb.benchPhase(!on, !on);
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   /** B2: the alpha bytes of a texture inside its used rectangle, which may leave the pixels on every side. */
   private static void alpha() throws Exception {
      Random r = new Random(22);
      Constructor<?> make = Mask.class.getDeclaredConstructor();
      make.setAccessible(true);
      Method walk = Mask.class.getDeclaredMethod("pzoptAlpha", ByteBuffer.class, int.class, int.class, int.class, int.class, int.class, int.class);
      walk.setAccessible(true);
      Field grid = field(Mask.class, "mask"), full = field(Mask.class, "full");
      int partial = 0;
      for (int round = 0; round < 4000; round++) {
         int hw = 1 + r.nextInt(80), hh = 1 + r.nextInt(40);
         int xs = r.nextInt(hw + 6) - 4, ys = r.nextInt(hh + 6) - 4, w = 1 + r.nextInt(90), h = 1 + r.nextInt(50);
         int xe = xs + w - r.nextInt(3), ye = ys + h - r.nextInt(3);
         ByteBuffer pixels = ByteBuffer.allocateDirect(4 * hw * hh + r.nextInt(9));
         for (int i = 0; i < pixels.capacity(); i++) {
            pixels.put(i, (byte)(r.nextInt(3) == 0 ? 0 : r.nextInt(256)));
         }
         Object[] masks = {make.newInstance(), make.newInstance()};
         for (Object m : masks) {
            grid.set(m, new BooleanGrid(w, h));
         }
         // the game's walk
         BooleanGrid g = (BooleanGrid)grid.get(masks[0]);
         pixels.rewind();
         for (int y = 0; y < hh; y++) {
            for (int x = 0; x < hw; x++) {
               pixels.get();
               pixels.get();
               pixels.get();
               int a = pixels.get();
               if (x >= xs && x < xe && y >= ys && y < ye) {
                  if (a == 0) {
                     full.set(masks[0], false);
                  }
                  g.setValue(x - xs, y - ys, a != 0);
               }
               if (y >= ye) {
                  break;
               }
            }
         }
         pixels.rewind();
         Check.check((Boolean)walk.invoke(masks[1], pixels, hw, hh, xs, xe, ys, ye), "walked");
         ByteBuffer a = ByteBuffer.allocate(2048), b = ByteBuffer.allocate(2048);
         g.PutToByteBuffer(a);
         ((BooleanGrid)grid.get(masks[1])).PutToByteBuffer(b);
         Check.check(Arrays.equals(a.array(), b.array()), "alpha " + xs + "," + ys + " " + xe + "," + ye + " of " + hw + "x" + hh);
         Check.check(full.get(masks[0]).equals(full.get(masks[1])), "full");
         if (xs < 0 || ys < 0 || xe > hw || ye > hh) {
            partial++;
         }
      }
      Check.check(partial > 500, "rectangles over the edge");
      ByteBuffer small = ByteBuffer.allocate(15);
      Check.check(!(Boolean)walk.invoke(make.newInstance(), small, 2, 2, 0, 2, 0, 2), "too few bytes: the game's walk and its exception");
   }

   /** G5: the same room and the same number of draws, with and without rooms of children. */
   private static void randomRoom() throws Exception {
      BuildingDef b = new BuildingDef();
      Random r = new Random(5);
      for (int i = 0; i < 620; i++) { // more than maximumRoomCount: isKidsRoom then goes by the name alone
         RoomDef room = new RoomDef(i, r.nextInt(3) == 0 ? "kidsbedroom" : "bedroom");
         room.building = b;
         room.area = r.nextInt(40);
         b.rooms.add(room);
      }
      Field rand = null;
      for (Field x : RandAbstract.class.getDeclaredFields()) {
         if (Random.class.isAssignableFrom(x.getType()) || x.getName().equals("rand")) {
            rand = x;
         }
      }
      Check.check(rand != null, "the generator");
      rand.setAccessible(true);
      int kids = 0, none = 0;
      for (int round = 0; round < 20000; round++) {
         int area = r.nextInt(6) == 0 ? 0 : r.nextInt(45);
         boolean noKids = r.nextInt(4) > 0;
         RoomDef[] got = new RoomDef[2];
         int[] next = new int[2];
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            rand.set(RandStandard.INSTANCE, generator(rand.getType(), round));
            got[half] = b.getRandomRoom(area, noKids);
            next[half] = RandStandard.INSTANCE.Next(1000000);
         }
         Check.check(got[0] == got[1] && next[0] == next[1], "room for area " + area + (noKids ? " without children" : ""));
         kids += got[0].isKidsRoom() ? 1 : 0;
         none += got[0].area < area ? 1 : 0;
      }
      Check.check(kids > 100 && none > 100, "both ends reached: " + kids + ", " + none);
      ours(true);
   }

   private static Object generator(Class<?> type, long seed) throws Exception {
      if (type.isAssignableFrom(Random.class)) {
         return new Random(seed);
      }
      for (Constructor<?> c : type.getConstructors()) {
         if (c.getParameterCount() == 1 && c.getParameterTypes()[0] == long.class) {
            return c.newInstance(seed);
         }
         if (c.getParameterCount() == 1 && c.getParameterTypes()[0] == int[].class) {
            return c.newInstance(new int[] {(int)seed, 1, 2, 3, 4});
         }
         if (c.getParameterCount() == 1 && c.getParameterTypes()[0] == byte[].class) {
            byte[] bytes = new byte[40];
            new Random(seed).nextBytes(bytes);
            return c.newInstance((Object)bytes);
         }
      }
      throw new IllegalStateException("generator " + type);
   }

   /** D19: the noise of whole cells, to the last bit. */
   private static void voronoi() {
      Random r = new Random(19);
      for (int round = 0; round < 60; round++) {
         long seed = r.nextLong();
         int points = 1 + r.nextInt(4), wx = r.nextInt(80) - 20, wy = r.nextInt(80) - 20;
         double scale = new double[] {0.4, 1.0, 7.3, 64.0, 256.0}[r.nextInt(5)];
         ClosestSelectionType type = ClosestSelectionType.values()[r.nextInt(3)];
         ours(false);
         double[] game = new ZombieVoronoi(seed, points, type, scale, 0.5).evaluateCellNoise(wx, wy);
         ours(true);
         double[] quick = new ZombieVoronoi(seed, points, type, scale, 0.5).evaluateCellNoise(wx, wy);
         Check.check(Arrays.equals(game, quick), "noise, scale " + scale + " " + type);
      }
   }

   /** D20: the zones of a chunk's samples in the order of the game's set. */
   private static void samples() throws Exception {
      Method set = ZoneGenerator.class.getDeclaredMethod("pzoptSet", int[].class), open = ZoneGenerator.class.getDeclaredMethod("pzoptOpenRow", Boolean[].class, int.class);
      set.setAccessible(true);
      open.setAccessible(true);
      Random r = new Random(20);
      for (int round = 0; round < 5000; round++) {
         int[] samples = new int[1 + r.nextInt(64)];
         int kinds = 1 + r.nextInt(6);
         for (int i = 0; i < samples.length; i++) {
            samples[i] = r.nextInt(kinds) * (r.nextBoolean() ? 1 : 64);
         }
         Set<Integer> game = Arrays.stream(samples).distinct().boxed().collect(HashSet::new, HashSet::add, java.util.AbstractCollection::addAll);
         Check.check(new ArrayList<>(game).equals(new ArrayList<>((Set<?>)set.invoke(null, (Object)samples))), "samples");
         Boolean[] has = new Boolean[1024];
         int row = r.nextInt(32), hole = r.nextInt(4) == 0 ? -1 : row * 32 + r.nextInt(1024 - row * 32);
         for (int i = 0; i < 1024; i++) {
            has[i] = i != hole;
         }
         Check.check(open.invoke(null, has, row).equals(!Arrays.stream(has).allMatch(b -> b)), "a chunk left");
      }
   }

   /** D26: which neighbours take part in a square's floor edges; the judge is the game's own code, written down as decisions. */
   private static void attachments() throws Exception {
      Method plan = AttachmentsHandler.class.getDeclaredMethod("pzoptPlan", String[].class, String.class);
      plan.setAccessible(true);
      Random r = new Random(26);
      String[] kinds = {null, "Grass", "Dirt", "Sand"};
      int some = 0;
      for (int round = 0; round < 200000; round++) {
         int k = 2 + r.nextInt(3);
         String floor = r.nextInt(20) == 0 ? null : new String(kinds[1 + r.nextInt(3)]);
         String[] m = new String[8];
         for (int i = 0; i < 8; i++) {
            String s = kinds[r.nextInt(k)];
            m[i] = s == null ? null : new String(s);
         }
         int expect = game(m, floor), got = (Integer)plan.invoke(null, m, floor);
         Check.check(expect == got, "plan for " + Arrays.toString(m) + " on " + floor + ": " + expect + " / " + got);
         some += got != 0 ? 1 : 0;
      }
      Check.check(some > 10000, "plans");
   }

   private static int game(String[] m, String floor) {
      List<String> found = Stream.of(m).distinct().toList();
      List<String> notNull = Stream.of(m).distinct().filter(Objects::nonNull).toList();
      int plan = 0;
      if (!notNull.isEmpty() && (notNull.size() != 1 || !notNull.getFirst().equals(floor))) {
         List<Direction> valid = new ArrayList<>(Direction.rose());
         if (found.size() > 1) {
            for (Direction dir : Direction.diagonals()) {
               List<String> mat = Stream.of(m[dir.index], m[dir.prev().index], m[dir.next().index]).distinct().toList();
               if ((mat.size() != 1 || mat.getFirst() != null) && mat.size() == 1 && !mat.getFirst().equals(floor)) {
                  valid.remove(dir);
                  valid.remove(dir.prev());
                  valid.remove(dir.next());
                  plan |= 1 << dir.index;
               }
            }
         }
         for (Direction dir : Direction.cardinals()) {
            if (m[dir.index] != null && valid.contains(dir)) {
               plan |= 1 << dir.index;
            }
         }
      }
      return plan;
   }

   /** N1, E12: the levels of a column, also when the loop's body adds one on top. */
   private static void levels() {
      LoopWorld w = new LoopWorld(-2, 3);
      Random r = new Random(1);
      for (int round = 0; round < 3000; round++) {
         int min = -r.nextInt(5), max = r.nextInt(31), grow = r.nextInt(4) == 0 ? min + r.nextInt(max - min + 1) : 99, x = r.nextInt(12);
         List<List<Integer>> seen = List.of(new ArrayList<>(), new ArrayList<>());
         for (int half = 0; half < 2; half++) {
            w.levels(min, max);
            boolean on = half == 1;
            for (int z = ColumnLevels.from(on, x, 3); z < ColumnLevels.to(on, x, 3, 31); z++) {
               if (w.cell.getGridSquare(x, 3, z) != null) {
                  seen.get(half).add(z);
                  if (z == grow) {
                     w.levels(min, max + 1);
                  }
               }
            }
         }
         Check.check(seen.get(0).equals(seen.get(1)), "levels " + min + ".." + max + " " + seen);
      }
   }
}
