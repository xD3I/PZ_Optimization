package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.areas.DesignationZoneAnimal;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.worldgen.veins.OreVein;
import zombie.iso.worldgen.veins.OreVeinConfig;
import zombie.scripting.objects.Item;

/** The loop pass' eighth round: world loading (group B) and the crafting windows (group C). */
public class LoopRoundEightTest {
   private static final int[] CHECKED = {LoopAb.I_B318, LoopAb.I_S1, LoopAb.I_B153, LoopAb.I_B1097, LoopAb.I_B1087, LoopAb.I_B1090, LoopAb.I_B1107, LoopAb.I_B1237, LoopAb.I_B1258, LoopAb.I_B521};

   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      System.setProperty("pzopt.loops", "B317,B318,B521,B149,B153,B242,B1404,B1194,B215,B1237,B1097,B1087,B1102,B1107,B1090,B1258,S1");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_B1097) && LoopAb.B1258 && !LoopAb.B1104 && LoopCheck.ON, "items and checks on");
      part("idle", LoopRoundEightTest::idle);
      part("leaving", LoopRoundEightTest::leaving);
      part("mechanics", LoopRoundEightTest::mechanics);
      part("levels", LoopRoundEightTest::levels);
      part("columns", LoopRoundEightTest::columns);
      part("around", LoopRoundEightTest::around);
      part("shifts", LoopRoundEightTest::shifts);
      part("veins", LoopRoundEightTest::veins);
      part("roofs", LoopRoundEightTest::roofs);
      part("vehicleRows", LoopRoundEightTest::vehicleRows);
      part("byType", LoopRoundEightTest::byType);
      part("names", LoopRoundEightTest::names);
      part("groups", LoopRoundEightTest::groups);
      part("nodes", LoopRoundEightTest::nodes);
      part("containers", LoopRoundEightTest::containers);
      part("animalZones", LoopRoundEightTest::animalZones);
      for (int id : CHECKED) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundEightTest: ok");
   }

   private static final List<String> failed = new ArrayList<>();

   private interface Part {
      void run() throws Exception;
   }

   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         Throwable t = e instanceof InvocationTargetException ? e.getCause() : e;
         System.out.println("LoopRoundEightTest part " + name + " failed");
         t.printStackTrace(System.out);
         failed.add(name + ": " + t);
      }
      ours(true);
   }

   private static void ours(boolean on) {
      GtAb.benchPhase(!on, !on);
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   private static Method method(Class<?> c, String name, Class<?>... types) throws Exception {
      Method m = c.getDeclaredMethod(name, types);
      m.setAccessible(true);
      return m;
   }

   private static Object make(Class<?> c) throws Exception {
      Constructor<?> k = c.getDeclaredConstructor();
      k.setAccessible(true);
      return k.newInstance();
   }

   /** B317: the game's answer for layers with no nodes, with idle and other nodes, and without a root layer. */
   private static void idle() throws Exception {
      String p = "zombie.core.skinnedmodel.advancedanimation.";
      Class<?> animator = Class.forName(p + "AdvancedAnimator"), layer = Class.forName(p + "AnimLayer"), slot = Class.forName(p + "SubLayerSlot");
      Class<?> live = Class.forName(p + "LiveAnimNode"), node = Class.forName(p + "AnimNode");
      Method game = method(animator, "containsAnyIdleNodes"), mine = method(zombie.characters.IsoPlayer.class, "pzoptIdle", animator);
      Field idle = null;
      for (Field f : node.getDeclaredFields()) if (f.getType() == boolean.class && f.getName().toLowerCase().contains("idle")) idle = f;
      idle.setAccessible(true);
      Random r = new Random(317);
      int yes = 0;
      for (int round = 0; round < 3000; round++) {
         Object a = LoopWorld.make(animator);
         ArrayList<Object> subs = new ArrayList<>();
         LoopWorld.put(a, "subLayers", subs);
         for (int l = r.nextInt(4); l >= 0; l--) {
            ArrayList<Object> nodes = new ArrayList<>();
            for (int i = r.nextInt(4); i > 0; i--) {
               Object n = LoopWorld.make(live), source = LoopWorld.make(node);
               idle.setBoolean(source, r.nextInt(3) > 0);
               field(live, "active").setBoolean(n, r.nextInt(5) > 0);
               LoopWorld.put(n, "sourceNode", source);
               nodes.add(n);
            }
            Object made = LoopWorld.make(layer);
            LoopWorld.put(made, "liveAnimNodes", nodes);
            if (l == 0) {
               if (r.nextInt(20) > 0) LoopWorld.put(a, "rootLayer", made);
            } else {
               Object s = LoopWorld.make(slot);
               LoopWorld.put(s, "animLayer", made);
               subs.add(s);
            }
         }
         Check.check(game.invoke(a).equals(mine.invoke(null, a)), "idle nodes");
         yes += (Boolean)game.invoke(a) ? 1 : 0;
      }
      Check.check(yes > 500 && yes < 2500, "both answers: " + yes);
   }

   /** B153: from level to level that has a square. */
   private static void levels() throws Exception {
      Method next = method(IsoChunk.class, "pzoptNextLevel", long.class, int.class, int.class);
      Random r = new Random(153);
      for (int round = 0; round < 20000; round++) {
         long flags = r.nextInt(5) == 0 ? 0L : r.nextLong() & r.nextLong() & (r.nextBoolean() ? r.nextLong() : -1L);
         int min = r.nextInt(64) - 32, max = min + r.nextInt(32 - min);
         ArrayList<Integer> game = new ArrayList<>(), mine = new ArrayList<>();
         for (int z = min; z <= max; z++) if ((flags & 1L << z + 32) != 0L) game.add(z);
         for (int z = (Integer)next.invoke(null, flags, min, max); z <= max; z = (Integer)next.invoke(null, flags, z + 1, max)) mine.add(z);
         Check.check(game.equals(mine), "levels of " + Long.toHexString(flags) + " from " + min + " to " + max);
      }
   }

   private static void fill(IsoGridSquare s, Random r, int one) {
      s.getObjects().clear();
      if (r.nextInt(one) == 0) s.getObjects().add(LoopWorld.make(IsoObject.class));
   }

   /** B1194: the columns with something on level 0 or below. */
   private static void columns() throws Exception {
      Random r = new Random(1194);
      Method game = method(IsoChunk.class, "pzoptStockEmptyOnZero"), bits = method(IsoChunk.class, "pzoptFilledColumns");
      int full = 0;
      for (int round = 0; round < 400; round++) {
         int min = -r.nextInt(4);
         LoopWorld w = new LoopWorld(min, r.nextInt(3));
         for (IsoGridSquare[] level : w.chunk.squares) {
            for (int i = 0; i < 64; i++) {
               fill(level[i], r, round % 4 == 0 ? 1 : 1 + r.nextInt(3));
               if (r.nextInt(round % 4 == 0 ? 500 : 6) == 0) level[i] = null;
            }
         }
         Check.check((((Long)bits.invoke(w.chunk)) != -1L) == (Boolean)game.invoke(w.chunk), "empty squares on level 0");
         ours(true);
         boolean mine = w.chunk.hasEmptySquaresOnLevelZero();
         ours(false);
         Check.check(mine == w.chunk.hasEmptySquaresOnLevelZero(), "both halves");
         full += mine ? 0 : 1;
      }
      Check.check(full > 20 && full < 380, "both answers: " + full);
   }

   /** B149, B242: the nine squares around each one, as bits in each one's order. */
   private static void around() throws Exception {
      long[] rows = (long[])field(IsoChunk.class, "PZOPT_AROUND").get(null);
      long[] columns = (long[])field(Class.forName("zombie.iso.IsoCell$PzoptLot"), "AROUND").get(null);
      for (int x = 0; x < 8; x++) {
         for (int y = 0; y < 8; y++) {
            long a = 0L;
            ArrayList<Integer> game = new ArrayList<>(), mine = new ArrayList<>();
            for (int xx = -1; xx <= 1; xx++) {
               for (int yy = -1; yy <= 1; yy++) {
                  if (x + xx >= 0 && x + xx < 8 && y + yy >= 0 && y + yy < 8) {
                     a |= 1L << (y + yy) * 8 + x + xx;
                     game.add((x + xx) * 8 + y + yy);
                  }
               }
            }
            for (long left = columns[x * 8 + y]; left != 0L; left &= left - 1L) mine.add(Long.numberOfTrailingZeros(left));
            Check.check(rows[y * 8 + x] == a && game.equals(mine), "around " + x + "," + y);
         }
      }
   }

   /** B215: the chunks of the map after each of its four moves, both buffers, with chunks missing; each chunk also has another map, so none is unloaded. */
   private static void shifts() throws Exception {
      Random r = new Random(215);
      int w = IsoChunkMap.chunkGridWidth;
      IsoChunkMap other = LoopWorld.make(IsoChunkMap.class);
      for (int round = 0; round < 60; round++) {
         IsoChunk[] a = new IsoChunk[w * w], b = new IsoChunk[w * w];
         for (int i = 0; i < w * w; i++) {
            if (r.nextInt(6) > 0) a[i] = chunk(i);
            if (r.nextInt(6) > 0) b[i] = chunk(i);
         }
         for (String move : new String[] {"Up", "Down", "Left", "Right"}) {
            IsoChunk[][] game = null;
            List<Object> gone = null;
            int[] place = null;
            for (int half = 0; half < 2; half++) {
               ours(half == 1);
               IsoChunkMap map = LoopWorld.make(IsoChunkMap.class);
               IsoChunk[] ca = a.clone(), cb = b.clone();
               LoopWorld.put(map, "chunksSwapA", ca);
               LoopWorld.put(map, "chunksSwapB", cb);
               field(IsoChunkMap.class, "readBufferA").setBoolean(map, (round & 1) == 0);
               map.worldX = map.worldY = 500;
               for (IsoChunk[] all : new IsoChunk[][] {a, b}) {
                  for (IsoChunk c : all) {
                     if (c == null) continue;
                     c.refs.clear();
                     c.refs.add(other);
                     c.refs.add(map);
                  }
               }
               method(IsoChunkMap.class, move).invoke(map);
               List<Object> left = new ArrayList<>();
               for (IsoChunk[] all : new IsoChunk[][] {a, b}) {
                  for (IsoChunk c : all) if (c != null && c.refs.size() == 1) left.add(c);
               }
               if (half == 0) {
                  game = new IsoChunk[][] {ca, cb};
                  gone = left;
                  place = new int[] {map.worldX, map.worldY};
               } else {
                  Check.check(Arrays.equals(game[0], ca) && Arrays.equals(game[1], cb), move + ": the chunks");
                  Check.check(gone.equals(left) && !left.isEmpty() && place[0] == map.worldX && place[1] == map.worldY, move + ": the chunks that left");
               }
            }
         }
      }
   }

   private static IsoChunk chunk(int i) throws Exception {
      IsoChunk c = LoopWorld.make(IsoChunk.class);
      LoopWorld.put(c, "refs", new ArrayList<IsoChunkMap>());
      c.wx = i;
      return c;
   }

   private static final class Draws extends Random {
      int n;

      Draws(long seed) {
         super(seed);
      }

      @Override
      protected int next(int bits) {
         this.n++;
         return super.next(bits);
      }
   }

   /** B1404: a vein left out of a chunk is never hit by one of its squares and draws no number there. */
   private static void veins() throws Exception {
      Random r = new Random(1404);
      int out = 0, drawn = 0;
      for (int round = 0; round < 300; round++) {
         OreVeinConfig config = new OreVeinConfig(List.of(), r.nextInt(12), 0.5F, 1, 1 + r.nextInt(6), r.nextInt(40), 50 + r.nextInt(300), r.nextInt(40), 0.9F, 1.0F);
         OreVein vein = new OreVein(r.nextInt(5) - 2, r.nextInt(5) - 2, config, r);
         zombie.iso.Vector2 start = (zombie.iso.Vector2)field(OreVein.class, "startPoint").get(vein);
         for (int k = 0; k < 60; k++) {
            int wx = ((int)start.x >> 3) + r.nextInt(100) - 50, wy = ((int)start.y >> 3) + r.nextInt(100) - 50;
            boolean reach = vein.pzoptCanReach(wx * 8, wy * 8, wx * 8 + 7, wy * 8 + 7);
            Draws draws = new Draws(k);
            boolean any = false;
            for (int i = 0; i < 64; i++) any |= vein.isValid(wx * 8 + (i & 7), wy * 8 + (i >> 3), draws);
            Check.check(reach || !any && draws.n == 0, "a vein that was left out");
            out += reach ? 0 : 1;
            drawn += draws.n > 0 ? 1 : 0;
         }
      }
      Check.check(out > 1000 && drawn > 60, "left out " + out + ", drawn " + drawn);
   }

   /** B1237: the roof pieces around squares of a room, with squares appearing while the pass runs. */
   private static void roofs() throws Exception {
      Class<?> c = Class.forName("zombie.iso.IsoRoofFixer");
      Method start = method(c, "pzoptStartPass", ArrayList.class), near = method(c, "pzoptRoofNear", IsoCell.class, IsoGridSquare.class), stock = method(c, "pzoptStockNear", IsoCell.class, IsoGridSquare.class);
      Field seen = field(c, "pzoptSeen");
      Random r = new Random(1237);
      int found = 0;
      for (int round = 0; round < 200; round++) {
         LoopWorld w = new LoopWorld(0, 3);
         for (IsoGridSquare[] level : w.chunk.squares) {
            for (int i = 0; i < 64; i++) {
               if (r.nextInt(4) == 0) {
                  level[i] = null;
               } else if (r.nextInt(40) == 0) {
                  for (int k = 1 + r.nextInt(2); k > 0; k--) level[i].getObjects().add(roof(r));
               }
            }
         }
         ArrayList<IsoGridSquare> room = new ArrayList<>();
         for (int x = 2; x < 6; x++) for (int y = 1; y < 5; y++) if (w.square(x, y, 0) != null) room.add(w.square(x, y, 0));
         start.invoke(null, room);
         for (IsoGridSquare s : room) {
            for (int z = 2; z > 0; z--) {
               IsoGridSquare test = w.square(s.x, s.y, z);
               if (test == null) {
                  test = w.chunk.squares[z][s.y * 8 + s.x] = w.newSquare(s.x, s.y, z);
                  continue;
               }
               boolean game = stock.invoke(null, w.cell, test) != null;
               Check.check((Boolean)near.invoke(null, w.cell, test) == game, "a roof near");
               found += game ? 1 : 0;
            }
         }
         seen.set(null, null);
      }
      Check.check(found > 500, "roofs: " + found);
   }

   private static IsoObject roof(Random r) throws Exception {
      IsoSprite sprite = new IsoSprite();
      sprite.setType(r.nextInt(5) == 0 ? IsoObjectType.wall : IsoObjectType.WestRoofM);
      if (r.nextBoolean()) sprite.getProperties().set(IsoFlagType.solidfloor);
      if (r.nextInt(4) == 0) sprite.getProperties().set(IsoFlagType.FloorHeightOneThird);
      IsoObject o = LoopWorld.make(IsoObject.class);
      o.sprite = sprite;
      return o;
   }

   /** B521: the rows of the vehicles' table after the same writes, new ids and known ones. */
   private static void vehicleRows() throws Exception {
      Class<?> c = Class.forName("zombie.vehicles.VehiclesDB2$SQLStore"), v = Class.forName("zombie.vehicles.VehiclesDB2$VehicleBuffer");
      Method update = method(c, "updateVehicle", v);
      List<String> game = null;
      for (int half = 0; half < 2; half++) {
         ours(half == 1);
         Random r = new Random(521);
         try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            Statement s = conn.createStatement();
            s.executeUpdate("CREATE TABLE vehicles (id INTEGER PRIMARY KEY NOT NULL,wx INTEGER,wy INTEGER,x FLOAT,y FLOAT,inMeta BOOLEAN NULL DEFAULT FALSE,worldversion INTEGER,data BLOB);");
            conn.setAutoCommit(false);
            Object store = LoopWorld.make(c);
            LoopWorld.put(store, "conn", conn);
            for (int i = 0; i < 300; i++) {
               Object b = make(v);
               field(v, "id").setInt(b, 1 + r.nextInt(60));
               field(v, "wx").setInt(b, r.nextInt(100));
               field(v, "x").setFloat(b, r.nextFloat() * 800.0F);
               field(v, "worldVersion").setInt(b, 244);
               byte[] data = new byte[r.nextInt(300)];
               r.nextBytes(data);
               LoopWorld.put(b, "bb", ByteBuffer.wrap(data));
               update.invoke(store, b);
            }
            List<String> rows = new ArrayList<>();
            ResultSet rs = s.executeQuery("SELECT id, wx, x, worldversion, hex(data) FROM vehicles ORDER BY id");
            while (rs.next()) rows.add(rs.getInt(1) + " " + rs.getInt(2) + " " + rs.getFloat(3) + " " + rs.getInt(4) + " " + rs.getString(5));
            if (half == 0) game = rows;
            else Check.check(rows.equals(game) && rows.size() > 50, "the table");
         }
      }
   }

   private static final zombie.scripting.objects.ScriptModule MODULE = LoopWorld.make(zombie.scripting.objects.ScriptModule.class);
   static {
      LoopWorld.put(MODULE, "name", "Base");
   }

   private static Item script(String name) {
      Item item = LoopWorld.make(Item.class);
      LoopWorld.put(item, "moduleDotType", name);
      LoopWorld.put(item, "scriptObjectName", name.substring(5));
      LoopWorld.put(item, "module", MODULE);
      return item;
   }

   private static InventoryItem item(Item script) {
      InventoryItem item = LoopWorld.make(InventoryItem.class);
      LoopWorld.put(item, "scriptItem", script);
      return item;
   }

   /** B1097: the places of each type while items come, go and change their type; two scripts may have one name. */
   private static void byType() throws Exception {
      Random r = new Random(1097);
      List<Item> scripts = new ArrayList<>();
      for (int i = 0; i < 40; i++) scripts.add(script("Base.Thing" + i % 35));
      ArrayList<InventoryItem> list = new ArrayList<>();
      for (int round = 0; round < 3000; round++) {
         switch (list.size() < 30 ? 0 : r.nextInt(5)) {
            case 0 -> list.add(item(scripts.get(r.nextInt(40))));
            case 1 -> list.remove(r.nextInt(list.size()));
            case 2 -> list.get(r.nextInt(list.size())).setScriptItem(scripts.get(r.nextInt(40)));
            case 3 -> java.util.Collections.swap(list, r.nextInt(list.size()), r.nextInt(list.size()));
            default -> {
            }
         }
         ItemsByType index = ItemsByType.of(list);
         Check.check(index == null == list.size() < 12, "short lists are walked");
         if (index == null) continue;
         String name = "Base.Thing" + r.nextInt(37);
         ArrayList<Integer> places = new ArrayList<>();
         for (int i = 0; i < list.size(); i++) if (list.get(i).getScriptItem().getFullName().equals(name)) places.add(i);
         Check.check(places.equals(Arrays.stream(index.of(name)).boxed().toList()), "places of " + name);
      }
      list.set(3, item(null));
      Check.check(ItemsByType.of(list) == null, "an item without a type: the game's walk");
      ItemsByType.clear();
   }

   /** B1087: the match of an item's name, asked twice for most items. */
   private static void names() throws Exception {
      Class<?> c = Class.forName("zombie.entity.components.crafting.BaseCraftingLogic");
      Method match = method(c, "pzoptMatch", IdentityHashMap.class, Item.class, String.class, String[].class, boolean.class);
      String[] words = {"Long", "Plank", "Wooden", "Wood", "Nail", "Saw", "Ax"};
      Random r = new Random(1087);
      HashSet<Object> answers = new HashSet<>();
      for (int round = 0; round < 400; round++) {
         List<Item> items = new ArrayList<>();
         for (int i = 0; i < 20; i++) {
            Item item = script("Base." + words[r.nextInt(7)]);
            LoopWorld.put(item, "displayName", words[r.nextInt(7)] + " " + words[r.nextInt(7)]);
            items.add(item);
         }
         String typed = (words[r.nextInt(7)] + (r.nextBoolean() ? " " + words[r.nextInt(7)] : "")).toLowerCase();
         if (r.nextBoolean()) typed = typed.substring(0, 1 + r.nextInt(typed.length()));
         if (typed.isBlank()) continue;
         boolean full = r.nextInt(5) == 0;
         IdentityHashMap<Object, Object> seen = new IdentityHashMap<>();
         for (int i = 0; i < 60; i++) {
            Item item = items.get(r.nextInt(20));
            Object game = match.invoke(null, null, item, typed, typed.split(" "), full);
            Check.check(game == match.invoke(null, seen, item, typed, typed.split(" "), full), "match");
            answers.add(game);
         }
      }
      Check.check(answers.size() >= 5, "kinds of match: " + answers);
   }

   /** B1102: groups and single recipes in the game's order, the groups' own lists too. */
   private static void groups() throws Exception {
      String p = "zombie.entity.components.crafting.recipe.";
      Class<?> c = Class.forName(p + "CraftRecipeListNodeCollection"), n = Class.forName(p + "CraftRecipeListNode"), t = Class.forName(p + "CraftRecipeListNode$CraftRecipeListNodeType");
      Class<?> recipe = Class.forName("zombie.scripting.entity.components.crafting.CraftRecipe");
      Random r = new Random(1102);
      for (int round = 0; round < 400; round++) {
         IdentityHashMap<Object, Integer> rank = new IdentityHashMap<>();
         List<Object> nodes = new ArrayList<>();
         for (int i = r.nextInt(12); i > 0; i--) {
            Object node = LoopWorld.make(n);
            boolean group = r.nextInt(3) == 0;
            LoopWorld.put(node, "type", t.getEnumConstants()[group ? 0 : 1]);
            if (group) {
               ArrayList<Object> children = new ArrayList<>();
               for (int k = 1 + r.nextInt(6); k > 0; k--) children.add(node(n, t, recipe, rank, r));
               LoopWorld.put(node, "children", children);
            } else {
               node = node(n, t, recipe, rank, r);
            }
            nodes.add(node);
         }
         Comparator<Object> order = (a, b) -> Integer.compare(rank.get(a), rank.get(b));
         List<List<Object>> game = null;
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            List<List<Object>> before = new ArrayList<>();
            for (Object node : nodes) before.add(children(n, node) == null ? null : new ArrayList<>(children(n, node)));
            Object all = make(c);
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>)field(c, "nodes").get(all);
            list.addAll(nodes);
            method(c, "sort", Comparator.class).invoke(all, order);
            List<List<Object>> got = new ArrayList<>();
            for (Object node : list) {
               got.add(List.of(node));
               if (children(n, node) != null) got.add(new ArrayList<>(children(n, node)));
            }
            if (half == 0) {
               game = got;
               for (int i = 0; i < nodes.size(); i++) if (before.get(i) != null) LoopWorld.put(nodes.get(i), "children", before.get(i));
            } else {
               Check.check(game.equals(got), "the order of the recipes");
            }
         }
      }
   }

   @SuppressWarnings("unchecked")
   private static List<Object> children(Class<?> n, Object node) throws Exception {
      return (List<Object>)field(n, "children").get(node);
   }

   private static Object node(Class<?> n, Class<?> t, Class<?> recipe, Map<Object, Integer> rank, Random r) {
      Object node = LoopWorld.make(n), what = LoopWorld.make(recipe);
      rank.put(what, r.nextInt(15));
      LoopWorld.put(node, "type", t.getEnumConstants()[1]);
      LoopWorld.put(node, "recipe", what);
      return node;
   }

   /** B1107: the items sorted into one node per input line and item type. */
   private static void nodes() throws Exception {
      String p = "zombie.entity.components.crafting.recipe.";
      Class<?> c = Class.forName(p + "InputItemNodeCollection"), n = Class.forName(p + "InputItemNode"), input = Class.forName("zombie.scripting.entity.components.crafting.InputScript");
      Method add = method(c, "rebuildInputItemNode", input, InventoryItem.class);
      Random r = new Random(1107);
      List<Item> scripts = new ArrayList<>();
      for (int i = 0; i < 30; i++) scripts.add(script("Base.Thing" + i));
      List<InventoryItem> items = new ArrayList<>();
      for (int i = 0; i < 400; i++) items.add(item(scripts.get(r.nextInt(30))));
      List<List<Object>> game = null;
      for (int half = 0; half < 2; half++) {
         Object all = LoopWorld.make(c);
         ArrayList<Object> nodes = new ArrayList<>();
         LoopWorld.put(all, "inputItemNodes", nodes);
         LoopWorld.put(all, "oldInputItemNodeMap", new HashMap<>());
         if (half == 1) LoopWorld.put(all, "pzoptByItem", new IdentityHashMap<>());
         for (InventoryItem item : items) add.invoke(all, null, item);
         List<List<Object>> got = new ArrayList<>();
         for (Object node : nodes) {
            List<Object> one = new ArrayList<>((List<?>)field(n, "items").get(node));
            one.add(field(n, "scriptItem").get(node));
            got.add(one);
         }
         if (half == 0) game = got;
         else Check.check(game.equals(got) && got.size() == 30, "nodes: " + got.size());
      }
   }

   /** B1090: the answer "nothing changed" for lists that stay, change, swap items and hold an item twice; a change ends in the missing recipe data. */
   private static void containers() throws Exception {
      Class<?> c = Class.forName("zombie.entity.components.crafting.recipe.HandcraftLogic"), base = Class.forName("zombie.entity.components.crafting.BaseCraftingLogic");
      Random r = new Random(1090);
      int changed = 0, same = 0;
      Object[] logic = new Object[2];
      for (int i = 0; i < 2; i++) {
         logic[i] = LoopWorld.make(c);
         LoopWorld.put(logic[i], "allItems", new ArrayList<InventoryItem>());
         LoopWorld.put(logic[i], "containers", new ArrayList<>());
      }
      Method set = method(base, "setContainers", ArrayList.class);
      zombie.inventory.ItemContainer bag = LoopWorld.make(zombie.inventory.ItemContainer.class);
      ArrayList<InventoryItem> items = new ArrayList<>();
      LoopWorld.put(bag, "items", items);
      Item type = script("Base.Thing");
      for (int round = 0; round < 3000; round++) {
         switch (items.size() < 5 ? 0 : r.nextInt(12)) {
            case 0 -> items.add(item(type));
            case 1 -> items.remove(r.nextInt(items.size()));
            case 2 -> java.util.Collections.swap(items, r.nextInt(items.size()), r.nextInt(items.size()));
            case 3 -> items.set(r.nextInt(items.size()), item(type));
            case 4 -> items.set(r.nextInt(items.size()), items.get(r.nextInt(items.size())));
            default -> {
            }
         }
         boolean[] answer = new boolean[2];
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            try {
               answer[half] = (Boolean)set.invoke(logic[half], new ArrayList<>(List.of(bag)));
            } catch (InvocationTargetException e) {
               if (!(e.getCause() instanceof NullPointerException)) throw e;
               answer[half] = true; // the game goes on with the recipe's inputs, which this logic does not have
            }
         }
         Check.check(answer[0] == answer[1], "changed, round " + round);
         changed += answer[0] ? 1 : 0;
         same += answer[0] ? 0 : 1;
      }
      Check.check(changed > 500 && same > 200, changed + " changed, " + same + " not");
   }

   /** S1: the items that stop being updated; most frames none does. */
   private static void leaving() throws Exception {
      Method remove = method(zombie.iso.IsoCell.class, "ProcessRemoveItems", java.util.Iterator.class);
      String[] names = {"processItems", "processItemsRemove", "processWorldItems", "processWorldItemsRemove"};
      zombie.iso.IsoCell[] cell = new zombie.iso.IsoCell[2];
      java.util.Collection<Object>[][] kept = new java.util.Collection[2][4];
      for (int i = 0; i < 2; i++) {
         cell[i] = LoopWorld.make(zombie.iso.IsoCell.class);
         for (int k = 0; k < 4; k++) {
            kept[i][k] = (k & 1) == 0 ? new ArrayList<>() : new HashSet<>();
            LoopWorld.put(cell[i], names[k], kept[i][k]);
         }
      }
      Random r = new Random(173);
      for (int frame = 0; frame < 20000; frame++) {
         for (int k = 0; k < 4; k += 2) {
            List<Object> list = (List<Object>)kept[0][k];
            if (r.nextInt(4) == 0) {
               Object o = new Object();
               for (int i = 0; i < 2; i++) kept[i][k].add(o);
            }
            if (r.nextInt(6) == 0 && !list.isEmpty()) {
               Object o = r.nextInt(5) == 0 ? new Object() : list.get(r.nextInt(list.size())); // now and then one that is not in the list
               for (int i = 0; i < 2; i++) kept[i][k + 1].add(o);
            }
         }
         for (int i = 0; i < 2; i++) {
            ours(i == 1);
            remove.invoke(cell[i], (Object)null);
         }
         for (int k = 0; k < 4; k++) Check.check(kept[0][k].equals(kept[1][k]), names[k] + " at frame " + frame);
      }
      Check.check(kept[0][0].size() > 100 && kept[0][1].isEmpty(), kept[0][0].size() + " items left");
   }

   /** B318 (round 7): the parts worked on in the last day; the clock goes on, jumps and now and then goes back. */
   private static void mechanics() throws Exception {
      Method update = method(zombie.characters.IsoPlayer.class, "updateMechanicsItems");
      zombie.characters.IsoPlayer[] player = new zombie.characters.IsoPlayer[2];
      List<HashMap<Long, Long>> kept = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
         player[i] = LoopWorld.make(zombie.characters.IsoPlayer.class);
         kept.add(new HashMap<>());
         LoopWorld.put(player[i], "mechanicsItem", kept.get(i));
         Field due = zombie.characters.IsoPlayer.class.getDeclaredField("pzoptMechanicsDue");
         due.setAccessible(true);
         due.setLong(player[i], Long.MIN_VALUE); // its first value
      }
      zombie.GameTime time = zombie.GameTime.getInstance();
      boolean client = zombie.network.GameClient.client;
      zombie.network.GameClient.client = true; // addMechanicsItem without the experience points
      try {
         Random r = new Random(318);
         int day = 0, removed = 0;
         for (int step = 0; step < 20000; step++) {
            float hour = time.getTimeOfDay() + (r.nextInt(50) == 0 ? r.nextFloat() * 20.0F : r.nextInt(200) == 0 ? -r.nextFloat() * 5.0F : 0.02F);
            if (hour >= 24.0F) {
               hour -= 24.0F;
               day = (day + 1) % 28;
               time.setDay(day);
            }
            time.setTimeOfDay(Math.max(0.0F, hour));
            if (r.nextInt(20) == 0) {
               String id = Integer.toString(r.nextInt(40));
               long milli = time.getCalender().getTimeInMillis() - (r.nextInt(3) == 0 ? r.nextInt(100000000) : 0);
               for (zombie.characters.IsoPlayer p : player) p.addMechanicsItem(id, null, milli);
            }
            int before = kept.get(0).size();
            for (int half = 0; half < 2; half++) {
               ours(half == 1 && step % 1000 > 100);
               update.invoke(player[half]);
            }
            removed += before - kept.get(0).size();
            Check.check(kept.get(0).equals(kept.get(1)), "parts at step " + step);
         }
         Check.check(removed > 100, removed + " parts forgotten");
      } finally {
         zombie.network.GameClient.client = client;
      }
   }

   /** B1258: connected zones while zones move, come and go. */
   private static void animalZones() throws Exception {
      Random r = new Random(1258);
      ArrayList<DesignationZoneAnimal> all = DesignationZoneAnimal.designationAnimalZoneList;
      int most = 0;
      for (int round = 0; round < 3000; round++) {
         if (all.size() < 8 || r.nextInt(30) == 0) {
            DesignationZoneAnimal z = LoopWorld.make(DesignationZoneAnimal.class);
            move(z, r);
            all.add(z);
         }
         if (all.size() > 12) all.remove(r.nextInt(all.size()));
         if (r.nextInt(20) == 0) move(all.get(r.nextInt(all.size())), r);
         DesignationZoneAnimal zone = all.get(r.nextInt(all.size()));
         ours(false);
         List<DesignationZoneAnimal> game = DesignationZoneAnimal.getAllDZones(null, zone, null);
         ours(true);
         List<DesignationZoneAnimal> mine = DesignationZoneAnimal.getAllDZones(r.nextBoolean() ? null : new ArrayList<>(), zone, null);
         Check.check(game.equals(mine), "connected zones");
         mine.clear(); // the caller's own list
         most = Math.max(most, game.size());
      }
      all.clear();
      Check.check(most > 3, "connected: " + most);
   }

   private static void move(DesignationZoneAnimal z, Random r) {
      z.x = r.nextInt(6) * 5;
      z.y = r.nextInt(4) * 5;
      z.z = r.nextInt(8) == 0 ? 1 : 0;
      z.w = 1 + r.nextInt(5);
      z.h = 1 + r.nextInt(5);
   }
}
