package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.joml.Vector2i;
import zombie.core.textures.Mask;
import zombie.core.utils.BooleanGrid;
import zombie.core.utils.DirectBufferAllocator;
import zombie.core.utils.WrappedBuffer;
import zombie.iso.BuildingDef;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.iso.RoomDef;
import zombie.iso.areas.IsoRoom;
import zombie.iso.areas.isoregion.data.DataChunk;
import zombie.iso.areas.isoregion.data.DataRoot;
import zombie.iso.areas.isoregion.metagrid.WorldRegionToMetaGrid;
import zombie.iso.areas.isoregion.regions.IsoChunkRegion;
import zombie.iso.areas.isoregion.regions.IsoWorldRegion;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.worldgen.StaticModule;
import zombie.iso.worldgen.WorldGenChunk;
import zombie.iso.worldgen.WorldGenTile;
import zombie.iso.worldgen.biomes.Feature;
import zombie.iso.worldgen.biomes.TileGroup;
import zombie.iso.worldgen.roads.RoadEdge;
import zombie.iso.worldgen.roads.RoadGenerator;
import zombie.iso.worldgen.utils.ChunkCoord;
import zombie.iso.worldgen.utils.probabilities.ProbaDouble;

/**
 * The loop pass' fifth round. The items are on and alternate (GtAb's phase), so a test asks the same code twice, once in the
 * game's form and once in ours; the items' own checks run beside it. N2, G5, G10, G12, G13 and D15 need a world: game only.
 */
public class LoopRoundFiveTest {
   private static sun.misc.Unsafe unsafe;

   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      System.setProperty("pzopt.loops", "B2,B16,C15,D11,D12,D13,D16,D17,D18,D25,F12,G3,G8,N3,N17");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      ours(false);
      Check.check(!LoopAb.on(LoopAb.I_D17), "off half");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_D17) && LoopAb.on(LoopAb.I_N17) && LoopCheck.ON, "items and checks on");
      part("masks", LoopRoundFiveTest::masks);
      part("buffers", LoopRoundFiveTest::buffers);
      part("rooms", LoopRoundFiveTest::rooms);
      part("columns", LoopRoundFiveTest::columns);
      part("bounds", LoopRoundFiveTest::bounds);
      part("vehicleIds", LoopRoundFiveTest::vehicleIds);
      part("modules", LoopRoundFiveTest::modules);
      part("features", LoopRoundFiveTest::features);
      part("roads", LoopRoundFiveTest::roads);
      part("regions", LoopRoundFiveTest::regions);
      for (int id : new int[] {LoopAb.I_C15, LoopAb.I_D11, LoopAb.I_D12, LoopAb.I_D13, LoopAb.I_D16, LoopAb.I_D17, LoopAb.I_D18, LoopAb.I_F12, LoopAb.I_G3, LoopAb.I_G8, LoopAb.I_N3}) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundFiveTest: ok");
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
         System.out.println("LoopRoundFiveTest part " + name + " failed");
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

   private static void put(Object o, Class<?> c, String name, Object value) throws Exception {
      unsafe.putObject(o, unsafe.objectFieldOffset(c.getDeclaredField(name)), value);
   }

   /** B2: a copied rectangle has the values the game reads one by one, also where it leaves the source. */
   private static void masks() {
      Random r = new Random(2);
      for (int round = 0; round < 3000; round++) {
         Mask from = new Mask(1 + r.nextInt(150), 1 + r.nextInt(20));
         if (r.nextInt(4) > 0) {
            boolean[] values = new boolean[200 * 40];
            for (int i = 0; i < values.length; i++) {
               values[i] = r.nextBoolean();
            }
            from = new Mask(values, 200, 40, 0, 0, 1 + r.nextInt(150), 1 + r.nextInt(20));
         }
         int x = r.nextInt(200) - 60, y = r.nextInt(30) - 8, w = 1 + r.nextInt(140), h = 1 + r.nextInt(24);
         ours(false);
         Mask stock = new Mask(from, x, y, w, h);
         ours(true);
         Mask copy = new Mask(from, x, y, w, h);
         ByteBuffer a = ByteBuffer.allocate(4096), b = ByteBuffer.allocate(4096);
         grid(stock).PutToByteBuffer(a);
         grid(copy).PutToByteBuffer(b);
         Check.check(a.equals(b) && java.util.Arrays.equals(a.array(), b.array()), "mask " + x + "," + y + " " + w + "x" + h);
      }
   }

   private static BooleanGrid grid(Mask m) {
      try {
         return (BooleanGrid)field(Mask.class, "mask").get(m);
      } catch (Exception e) {
         throw new IllegalStateException(e);
      }
   }

   /** B16: the kept total is the sum over the live buffers, whichever are freed first. */
   private static void buffers() {
      Random r = new Random(16);
      List<WrappedBuffer> live = new ArrayList<>();
      long sum = DirectBufferAllocator.getBytesAllocated();
      for (int round = 0; round < 5000; round++) {
         if (live.isEmpty() || r.nextInt(5) > 1) {
            int size = 1 + r.nextInt(500);
            live.add(DirectBufferAllocator.allocate(size));
            sum += size;
         } else {
            WrappedBuffer b = live.remove(r.nextInt(live.size()));
            sum -= b.capacity();
            b.dispose();
         }
         Check.check(DirectBufferAllocator.getBytesAllocated() == sum, "total");
         ours(false);
         Check.check(DirectBufferAllocator.getBytesAllocated() == sum, "the list's sum");
         ours(true);
      }
      for (WrappedBuffer b : live) {
         b.dispose();
      }
   }

   /** G3: squares that enter, leave and change rooms, in both halves of an alternating run; a second list by hand is the judge. */
   private static void rooms() throws Exception {
      Random r = new Random(3);
      IsoRoom[] rooms = {new IsoRoom(), new IsoRoom()};
      List<List<IsoGridSquare>> expect = List.of(new ArrayList<>(), new ArrayList<>());
      IsoGridSquare[] squares = new IsoGridSquare[200];
      for (int i = 0; i < squares.length; i++) {
         squares[i] = (IsoGridSquare)unsafe.allocateInstance(IsoGridSquare.class);
         put(squares[i], IsoGridSquare.class, "objects", new ArrayList<>());
      }
      for (int round = 0; round < 100000; round++) {
         ours(r.nextInt(4) > 0);
         int k = r.nextInt(10) > 0 ? 0 : 1;
         IsoGridSquare s = squares[r.nextInt(squares.length)];
         int what = r.nextInt(1000);
         if (what == 0) {
            rooms[k].refreshSquares();
         } else if (what == 1) {
            rooms[k].getSquares().remove(s); // a mod through the list itself
            expect.get(k).remove(s);
         } else if (what < 600) {
            rooms[k].addSquare(s);
            if (!expect.get(k).contains(s)) {
               expect.get(k).add(s);
            }
         } else {
            rooms[k].removeSquare(s);
            expect.get(k).remove(s);
         }
         Check.check(same(rooms[k].squares, expect.get(k)), "room list after step " + round);
      }
      ours(true);
   }

   private static boolean same(List<?> a, List<?> b) {
      if (a.size() != b.size()) {
         return false;
      }
      for (int i = 0; i < a.size(); i++) {
         if (a.get(i) != b.get(i)) {
            return false;
         }
      }
      return true;
   }

   /** G8: the answer follows the sprite's name. */
   private static void columns() throws Exception {
      IsoSprite s = (IsoSprite)unsafe.allocateInstance(IsoSprite.class);
      Check.check(!s.pzoptIsColumn(), "no name");
      String[] names = {"lighting_outdoor_01_3", "recreational_sports_01_21", "recreational_sports_01_20", "walls_01_1", "recreational_sports_01_32", "x_lighting_outdoor_9"};
      boolean[] column = {true, true, false, false, true, true};
      for (int round = 0; round < 60; round++) {
         int i = (round / 3) % names.length;
         s.name = names[i];
         Check.check(s.pzoptIsColumn() == column[i], names[i]);
      }
   }

   /** N3: the chunks of a building in the game's order. */
   private static void bounds() throws Exception {
      Random r = new Random(33);
      for (int round = 0; round < 3000; round++) {
         BuildingDef[] both = new BuildingDef[2];
         long seed = r.nextLong();
         for (int half = 0; half < 2; half++) {
            Random rr = new Random(seed);
            BuildingDef b = both[half] = new BuildingDef();
            int ox = rr.nextInt(15000) - (rr.nextInt(5) == 0 ? 7500 : 0), oy = rr.nextInt(15000);
            for (int i = 1 + rr.nextInt(12); i > 0; i--) {
               RoomDef room = new RoomDef(i, "r");
               for (int j = 1 + rr.nextInt(3); j > 0; j--) {
                  room.getRects().add(new RoomDef.RoomRect(ox + rr.nextInt(120), oy + rr.nextInt(60), 1 + rr.nextInt(20), 1 + rr.nextInt(20)));
               }
               room.CalculateBounds();
               (rr.nextInt(4) == 0 ? b.emptyoutside : b.rooms).add(room);
            }
            ours(half == 1);
            b.CalculateBounds(new ArrayList<>());
         }
         Field f = field(BuildingDef.class, "overlappedChunks");
         Check.check(f.get(both[0]).equals(f.get(both[1])), "chunks of a building: " + f.get(both[0]) + " / " + f.get(both[1]));
      }
      ours(true);
   }

   /** F12: the lowest unused id, with gaps from an old save, over a cleared set. */
   private static void vehicleIds() throws Exception {
      Class<?> c = Class.forName("zombie.vehicles.VehiclesDB2$MainThread");
      Constructor<?> make = c.getDeclaredConstructor();
      make.setAccessible(true);
      Object main = make.newInstance();
      gnu.trove.set.hash.TIntHashSet used = (gnu.trove.set.hash.TIntHashSet)field(c, "usedIds").get(main);
      Method allocate = c.getDeclaredMethod("allocateID"), reset = c.getDeclaredMethod("Reset");
      allocate.setAccessible(true);
      reset.setAccessible(true);
      Random r = new Random(12);
      for (int world = 0; world < 20; world++) {
         reset.invoke(main);
         Set<Integer> mine = new HashSet<>();
         for (int i = 0; i < 300; i++) {
            int id = 1 + r.nextInt(600);
            used.add(id);
            mine.add(id);
         }
         for (int i = 0; i < 400; i++) {
            ours(r.nextInt(3) > 0);
            int id = 1;
            while (mine.contains(id)) {
               id++;
            }
            mine.add(id);
            Check.check((int)allocate.invoke(main) == id, "vehicle id " + id);
         }
      }
      ours(true);
   }

   /** D13: the first module over a square. */
   private static void modules() throws Exception {
      Method at = WorldGenChunk.class.getDeclaredMethod("pzoptModuleAt", int.class, int.class);
      at.setAccessible(true);
      Random r = new Random(13);
      for (int round = 0; round < 300; round++) {
         List<StaticModule> modules = new ArrayList<>();
         for (int i = r.nextInt(8); i > 0; i--) {
            int x = r.nextInt(50), y = r.nextInt(50);
            StaticModule m = new StaticModule(null, null, x, x + r.nextInt(30), y, y + r.nextInt(30));
            modules.add(m);
         }
         WorldGenChunk c = (WorldGenChunk)unsafe.allocateInstance(WorldGenChunk.class);
         put(c, WorldGenChunk.class, "staticModules", modules);
         for (int i = 0; i < 100; i++) {
            at.invoke(c, r.nextInt(80), r.nextInt(80));
         }
      }
   }

   /** D12: the prepared list draws what the game's filter, sums and walk draw, from the same random numbers. */
   private static void features() {
      Random r = new Random(1212);
      WorldGenTile tile = new WorldGenTile();
      int picked = 0;
      for (int round = 0; round < 400; round++) {
         List<Feature> list = new ArrayList<>();
         for (int i = 1 + r.nextInt(9); i > 0; i--) {
            List<TileGroup> groups = new ArrayList<>();
            for (int j = 1 + r.nextInt(4); j > 0; j--) {
               groups.add(new TileGroup(1 + r.nextInt(4), 1 + r.nextInt(4), List.of("t" + i + j)));
            }
            list.add(new Feature(groups, 1 + r.nextInt(8), 8, new ProbaDouble(r.nextDouble() * 0.3)));
         }
         for (int i = 0; i < 4; i++) {
            int size = 8 >> i;
            List<Feature> fit = new ArrayList<>();
            float before = 0.0F, after = 0.0F;
            for (Feature f : list) {
               before += f.probability().getValue();
               if (f.minSize() <= size) {
                  fit.add(f);
                  after += f.probability().getValue();
               }
            }
            BiomeTiles ours = BiomeTiles.of(list, size);
            Check.check(BiomeTiles.of(list, size) == ours, "kept");
            long seed = r.nextLong();
            Random a = new Random(seed), b = new Random(seed);
            for (int k = 0; k < 200; k++) {
               Feature stock = tile.findFeature(fit, before, after, a);
               int pick = ours.pick(b);
               Check.check(pick < 0 ? stock == null : stock == ours.features.get(pick), "feature");
               if (pick >= 0) {
                  picked++;
                  List<TileGroup> groups = new ArrayList<>(stock.tileGroups());
                  groups.removeIf(g -> g.sx() > size || g.sy() > size);
                  Check.check(groups.equals(ours.groups.get(pick)), "groups");
               }
            }
            Check.check(a.nextLong() == b.nextLong(), "draws");
         }
      }
      Check.check(picked > 10000, "picked " + picked);
   }

   /** D11: the roads over a chunk and the order of the set. */
   @SuppressWarnings("unchecked")
   private static void roads() throws Exception {
      IsoMetaGrid grid = (IsoMetaGrid)unsafe.allocateInstance(IsoMetaGrid.class);
      grid.minX = 0;
      grid.minY = 0;
      grid.maxX = 3;
      grid.maxY = 3;
      IsoWorld world = (IsoWorld)unsafe.allocateInstance(IsoWorld.class);
      put(world, IsoWorld.class, "metaGrid", grid);
      IsoWorld before = IsoWorld.instance;
      IsoWorld.instance = world;
      try {
         Random r = new Random(11);
         int found = 0;
         for (int round = 0; round < 20; round++) {
            Map<ChunkCoord, Set<RoadEdge>> edges = new HashMap<>();
            for (int i = 0; i < 60; i++) {
               RoadEdge e = new RoadEdge(new Vector2i(r.nextInt(1100), r.nextInt(1100)), new Vector2i(r.nextInt(1100), r.nextInt(1100)), List.of(), 1.0);
               for (Vector2i p : new Vector2i[] {e.a, e.b, e.subnexus}) {
                  edges.computeIfAbsent(new ChunkCoord(Math.floorDiv(p.x, 8), Math.floorDiv(p.y, 8)), k -> new HashSet<>()).add(e);
               }
            }
            RoadGenerator g = (RoadGenerator)unsafe.allocateInstance(RoadGenerator.class);
            put(g, RoadGenerator.class, "roadEdges", edges);
            for (int cx = 0; cx < 130; cx += 3) {
               for (int cy = 0; cy < 130; cy += 2) {
                  found += g.getRoads(cx, cy).size();
               }
            }
         }
         Check.check(found > 500, "roads found: " + found);
      } finally {
         IsoWorld.instance = before;
      }
   }

   /** C15, D16, D17, D18, D25, N17: the same edits in two worlds of regions, one worked out in the game's form, one in ours; ids, orders and counts must agree. */
   private static void regions() throws Exception {
      Field logger = field(zombie.iso.areas.isoregion.IsoRegions.class, "logger");
      logger.set(null, new zombie.iso.areas.isoregion.IsoRegionsLogger(false)); // resetAllData warns once per region, in the game too
      Random r = new Random(15);
      for (int world = 0; world < 12; world++) {
         DataRoot[] roots = {new DataRoot(), new DataRoot()};
         WorldRegionToMetaGrid[] grids = {new WorldRegionToMetaGrid(), new WorldRegionToMetaGrid()};
         int size = 2 + r.nextInt(5);
         int walls = 1 + r.nextInt(6);
         for (int step = 0; step < 12; step++) {
            int edits = step == 0 ? size * size * 64 * 3 : 1 + r.nextInt(80);
            int[][] edit = new int[edits][];
            for (int i = 0; i < edits; i++) {
               int x = step == 0 ? i % (size * 8) : r.nextInt(size * 8);
               int y = step == 0 ? i / (size * 8) % (size * 8) : r.nextInt(size * 8);
               int z = step == 0 ? i / (size * size * 64) : r.nextInt(4);
               int flags = 0;
               for (int bit : new int[] {1, 2, 4, 8, 16, 32, 64}) {
                  if (r.nextInt(bit < 4 ? 8 : 3) < (bit < 4 ? walls : 1)) {
                     flags |= bit;
                  }
               }
               edit[i] = new int[] {x, y, z, flags};
            }
            String[] dump = new String[2];
            for (int half = 0; half < 2; half++) {
               ours(half == 1);
               for (int[] e : edit) {
                  roots[half].select.reset(e[0], e[1], e[2], true);
                  roots[half].updateExistingSquare(e[0], e[1], e[2], (byte)e[3]);
               }
               roots[half].processDirtyChunks();
               dump[half] = dump(roots[half], size, grids[half]);
            }
            Check.check(dump[0].equals(dump[1]), "regions, world " + world + " step " + step);
            Check.check(dump[0].length() > 1000, "something to compare");
         }
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            roots[half].resetAllData();
         }
      }
      ours(true);
   }

   private static String dump(DataRoot root, int size, WorldRegionToMetaGrid grid) throws Exception {
      StringBuilder s = new StringBuilder();
      Method roomDef = WorldRegionToMetaGrid.class.getDeclaredMethod("regionToRoomDef", IsoWorldRegion.class);
      roomDef.setAccessible(true);
      Method regionsOf = DataChunk.class.getDeclaredMethod("getChunkRegions", int.class);
      regionsOf.setAccessible(true);
      Map<IsoWorldRegion, Boolean> worlds = new IdentityHashMap<>();
      for (int cy = 0; cy < size; cy++) {
         for (int cx = 0; cx < size; cx++) {
            DataChunk c = root.getDataChunk(cx, cy);
            for (int z = 0; z < 4; z++) {
               for (int i = 0; i < 64; i++) {
                  IsoChunkRegion region = c.getIsoChunkRegion(i & 7, i >> 3, z);
                  s.append(region == null ? -1 : region.getID()).append(' ').append(c.getSquare(i & 7, i >> 3, z)).append(' ');
               }
               for (Object o : (List<?>)regionsOf.invoke(c, z)) {
                  IsoChunkRegion region = (IsoChunkRegion)o;
                  IsoWorldRegion w = region.getIsoWorldRegion();
                  s.append("\nregion ").append(region.getID()).append(' ').append(region.getSquareSize()).append(' ').append(region.getRoofCnt()).append(' ').append(region.getChunkBorderSquaresCnt()).append(" connected");
                  for (IsoChunkRegion n : region.getConnectedNeighbors()) {
                     s.append(' ').append(n.getID());
                  }
                  s.append(" all");
                  for (Object n : (List<?>)field(IsoChunkRegion.class, "allNeighbors").get(region)) {
                     s.append(' ').append(((IsoChunkRegion)n).getID());
                  }
                  if (w != null && worlds.put(w, true) == null) {
                     s.append("\nworld ").append(w.getID()).append(' ').append(w.getSquareSize()).append(' ').append(w.getRoofCnt()).append(' ').append(w.isEnclosed()).append(" regions");
                     for (IsoChunkRegion m : w.getChunkRegions()) {
                        s.append(' ').append(m.getID());
                     }
                     s.append(" neighbours");
                     for (IsoWorldRegion n : w.getNeighbors()) {
                        s.append(' ').append(n.getID());
                     }
                     s.append(" rects");
                     for (RoomDef.RoomRect q : ((RoomDef)roomDef.invoke(grid, w)).getRects()) {
                        s.append(' ').append(q.x).append(',').append(q.y).append(',').append(q.w).append(',').append(q.h);
                     }
                  }
               }
            }
         }
      }
      s.append("\ncell");
      for (IsoWorldRegion w : root.getIsoWorldRegionsInCell(0, 0, new ArrayList<>())) {
         s.append(' ').append(w == null ? -1 : w.getID());
      }
      s.append("\nsaved");
      for (int i = 0; i < size * size; i++) {
         ByteBuffer b = ByteBuffer.allocate(5000);
         root.getDataChunk(i % size, i / size).save(b);
         s.append(' ').append(b.position()).append(':').append(java.util.Arrays.hashCode(b.array()));
         b.flip();
         DataRoot other = new DataRoot();
         other.select.reset(0, 0, 0, true);
         DataChunk back = other.getDataChunk(0, 0);
         back.load(b, 0, true);
         for (int k = 0; k < 256; k++) {
            s.append(' ').append(back.getSquare(k & 7, k >> 3 & 7, k >> 6));
         }
      }
      return s.toString();
   }
}
