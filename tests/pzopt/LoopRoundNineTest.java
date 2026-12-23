package pzopt;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import zombie.characters.IsoPlayer;
import zombie.core.fonts.AngelCodeFont;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Clothing;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoUtils;
import zombie.ui.TextManager;
import zombie.ui.UIElement;
import zombie.ui.UIFont;
import zombie.ui.UITextBox2;
import zombie.worldMap.WorldMapCell;
import zombie.worldMap.WorldMapFeature;
import zombie.worldMap.WorldMapGeometry;
import zombie.worldMap.WorldMapProperties;
import zombie.worldMap.styles.WorldMapPolygonStyleLayer;
import zombie.worldMap.styles.WorldMapStyleLayer.FilterArgs;
import zombie.worldMap.styles.WorldMapStyleV1;

/** The loop pass' ninth round: the rest of the windows (group C) and the loops over players and cars (group F). */
public class LoopRoundNineTest {
   private static final int[] CHECKED = {LoopAb.I_S3, LoopAb.I_B1649, LoopAb.I_B1582, LoopAb.I_B1590, LoopAb.I_B1588, LoopAb.I_B1173, LoopAb.I_B1640};
   private static final List<String> failed = new ArrayList<>();

   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before Build 42.23 the constructor does not seed it
      System.setProperty("pzopt.loops", "S3,S4,S5,B1649,B1582,B1590,B1578,B1588,B1173,B1558,B1131,B1640,B1072,B1437,B1441,B1634,B1631,B1046,B1418");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_B1649) && LoopAb.S3 && LoopAb.S5 && !LoopAb.S1 && LoopCheck.ON, "items and checks on");
      part("list", LoopRoundNineTest::list);
      part("listThreads", LoopRoundNineTest::listThreads);
      part("mapFilter", LoopRoundNineTest::mapFilter);
      part("wrap", LoopRoundNineTest::wrap);
      part("textBox", LoopRoundNineTest::textBox);
      part("menu", LoopRoundNineTest::menu);
      part("clamp", LoopRoundNineTest::clamp);
      part("fish", LoopRoundNineTest::fish);
      part("fixers", LoopRoundNineTest::fixers);
      part("pyramid", LoopRoundNineTest::pyramid);
      part("cars", LoopRoundNineTest::cars);
      part("carBuffer", LoopRoundNineTest::carBuffer);
      part("serverCells", LoopRoundNineTest::serverCells);
      part("actions", LoopRoundNineTest::actions);
      part("packets", LoopRoundNineTest::packets);
      part("wetness", LoopRoundNineTest::wetness);
      for (int id : CHECKED) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundNineTest: ok");
   }

   private interface Part {
      void run() throws Exception;
   }

   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         Throwable t = e instanceof InvocationTargetException ? e.getCause() : e;
         System.out.println("LoopRoundNineTest part " + name + " failed");
         t.printStackTrace(System.out);
         failed.add(name + ": " + t);
      }
      ours(true);
   }

   private static void ours(boolean on) {
      GtAb.benchPhase(!on, !on);
   }

   private static Method method(Class<?> c, String name, Class<?>... types) throws Exception {
      Method m = c.getDeclaredMethod(name, types);
      m.setAccessible(true);
      return m;
   }

   private static Object get(Object o, String name) throws Exception {
      for (Class<?> c = o instanceof Class<?> s ? s : o.getClass(); c != null; c = c.getSuperclass()) {
         try {
            Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o instanceof Class<?> ? null : o);
         } catch (NoSuchFieldException e) {
            // in a class above
         }
      }
      throw new IllegalStateException("no field " + name);
   }

   private static void set(Object o, String name, Object value) throws Exception {
      for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
         try {
            Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            f.set(o, value);
            return;
         } catch (NoSuchFieldException e) {
            // in a class above
         }
      }
      throw new IllegalStateException("no field " + name);
   }

   /** S3: a plain list next to the kept one through every way the game and a mod can write. */
   private static void list() {
      Random r = new Random(3);
      ProcessList<Object> mine = new ProcessList<>();
      ArrayList<Object> game = new ArrayList<>();
      List<Object> all = new ArrayList<>();
      for (int i = 0; i < 900; i++) all.add(new Object());
      int indexed = 0;
      for (int round = 0; round < 60000; round++) {
         int what = r.nextInt(1000);
         if (what < 900) {
            Object o = all.get(r.nextInt(900));
            boolean add = !game.contains(o);
            if (add) game.add(o);
            Check.check(mine.addNew(o) == add, "added");
         } else if (what < 980) {
            Set<Object> gone = new HashSet<>();
            for (int i = r.nextInt(12); i > 0; i--) gone.add(all.get(r.nextInt(900)));
            Check.check(mine.takeOut(gone) == game.removeAll(gone), "taken out");
         } else if (what < 985 && !game.isEmpty()) {
            int at = r.nextInt(game.size());
            Check.check(mine.remove(at) == game.remove(at), "one out");
         } else if (what < 989 && !game.isEmpty()) {
            int at = r.nextInt(game.size());
            Object o = new Object();
            mine.set(at, o);
            game.set(at, o);
            all.set(r.nextInt(900), o);
         } else if (what < 991) {
            Collections.shuffle(game, new Random(round));
            Collections.shuffle(mine, new Random(round));
         } else if (what < 993) {
            mine.removeIf(o -> (o.hashCode() & 7) == 3);
            game.removeIf(o -> (o.hashCode() & 7) == 3);
         } else if (what < 995) {
            Object o = all.get(r.nextInt(900));
            mine.add(o); // a mod adds without looking: the same element twice
            game.add(o);
         } else if (what == 995) {
            mine.clear();
            game.clear();
         }
         if (mine.indexed()) indexed++;
         if (round % 50 == 0) Check.check(mine.equals(game), "round " + round);
      }
      Check.check(mine.equals(game) && indexed > 20000, "indexed " + indexed);
      ProcessList<Object> cut = new ProcessList<>();
      ArrayList<Object> plain = new ArrayList<>();
      for (int i = 0; i < 600; i++) {
         cut.addNew(all.get(i));
         plain.add(all.get(i));
      }
      List<Object> a = cut.subList(10, 60), b = plain.subList(10, 60);
      for (int i = 0; i < 400; i++) {
         Object o = new Object();
         a.set(i % 50, o);
         b.set(i % 50, o);
         Object old = all.get(10 + i % 50);
         a.set((i + 1) % 50, old);
         b.set((i + 1) % 50, old);
         if (i % 20 == 0) {
            boolean add = !new ArrayList<>(plain).contains(o);
            Check.check(cut.contains(o) != add, "the cut writes through");
         }
      }
      for (int i = 0; i < 100; i++) {
         Object o = all.get(r.nextInt(900));
         boolean add = !plain.contains(o);
         if (add) plain.add(o);
         Check.check(cut.addNew(o) == add && !cut.indexed(), "after a sub-list the list is walked");
      }
   }

   /** S3: the loader thread fills, the game thread goes on: no set of another thread is used. */
   private static void listThreads() throws Exception {
      ProcessList<Object> list = new ProcessList<>();
      List<Object> all = new ArrayList<>();
      for (int i = 0; i < 400; i++) all.add(new Object());
      Thread loader = new Thread(() -> all.subList(0, 300).forEach(o -> {
         list.addNew(o);
         list.addNew(o);
      }));
      loader.start();
      loader.join();
      Check.check(list.size() == 300, "loaded " + list.size());
      for (int n = 0; n < 3; n++) for (Object o : all) list.addNew(o);
      Check.check(list.size() == 400 && new HashSet<>(list).size() == 400 && list.indexed(), "then added " + list.size());
   }

   /** B1649: the features of a cell that a style layer draws, while cells and filters change. */
   private static void mapFilter() throws Exception {
      Random r = new Random(1649);
      String[] keys = {"building", "natural", "water"}, values = {"yes", "Residential", "forest", "river"};
      List<WorldMapPolygonStyleLayer> layers = new ArrayList<>();
      List<WorldMapStyleV1.WorldMapPolygonStyleLayerV1> handles = new ArrayList<>();
      for (int i = 0; i < 5; i++) {
         WorldMapPolygonStyleLayer layer = new WorldMapPolygonStyleLayer("layer" + i);
         WorldMapStyleV1.WorldMapPolygonStyleLayerV1 handle = LoopWorld.make(WorldMapStyleV1.WorldMapPolygonStyleLayerV1.class);
         LoopWorld.put(handle, "polygonStyle", layer);
         handle.setFilter(keys[i % 3], i == 4 ? "*" : values[i % 4]);
         layers.add(layer);
         handles.add(handle);
      }
      Check.check(MapFilter.slot(new WorldMapPolygonStyleLayer("none")) == -1, "a layer without a filter");
      WorldMapPolygonStyleLayer foreign = new WorldMapPolygonStyleLayer("mod");
      foreign.filter = (feature, args) -> true;
      Check.check(MapFilter.slot(foreign) == -1, "another maker's filter is asked each time");
      List<WorldMapCell> cells = new ArrayList<>();
      for (int i = 0; i < 12; i++) cells.add(new WorldMapCell());
      FilterArgs args = new FilterArgs();
      int hits = 0;
      for (int round = 0; round < 6000; round++) {
         WorldMapCell cell = cells.get(r.nextInt(12));
         int what = r.nextInt(100);
         if (what < 4) {
            for (int i = r.nextInt(20); i >= 0; i--) {
               WorldMapFeature f = new WorldMapFeature(cell);
               f.geometry = LoopWorld.make(WorldMapGeometry.class);
               f.geometry.type = WorldMapGeometry.Type.values()[r.nextInt(3)];
               f.properties = new WorldMapProperties();
               f.properties.put(keys[r.nextInt(3)], values[r.nextInt(4)]);
               cell.features.add(f);
            }
         } else if (what == 4) {
            cell.features.clear();
         } else if (what == 5) {
            handles.get(r.nextInt(4)).setFilter(keys[r.nextInt(3)], values[r.nextInt(4)]);
         }
         WorldMapPolygonStyleLayer layer = layers.get(r.nextInt(5));
         int slot = MapFilter.slot(layer);
         if (slot == -2) {
            MapFilter.clear();
            slot = MapFilter.slot(layer);
         }
         Check.check(slot >= 0, "a number for a filter of the game");
         List<WorldMapFeature> want = new ArrayList<>();
         for (WorldMapFeature f : cell.features) if (layer.filter.filter(f, args)) want.add(f);
         List<WorldMapFeature> got = Arrays.asList(MapFilter.of(cell, slot, args));
         Check.check(want.equals(got), "features, round " + round);
         hits += got.size();
      }
      Check.check(hits > 1000, "hits " + hits);
   }

   private static AngelCodeFont font(int seed) throws Exception {
      Random r = new Random(seed);
      AngelCodeFont font = LoopWorld.make(AngelCodeFont.class);
      AngelCodeFont.CharDef[] chars = new AngelCodeFont.CharDef[256];
      for (int i = 32; i < 127; i++) {
         AngelCodeFont.CharDef c = LoopWorld.make(AngelCodeFont.CharDef.class);
         c.id = i;
         c.width = (short)(3 + r.nextInt(9));
         c.xadvance = (short)(c.width + r.nextInt(3));
         chars[i] = c;
      }
      font.chars = chars;
      set(font, "lineHeight", 14 + seed % 5);
      return font;
   }

   private static AngelCodeFont[] fonts() throws Exception {
      AngelCodeFont[] fonts = new AngelCodeFont[UIFont.values().length];
      for (int i = 0; i < fonts.length; i++) fonts[i] = font(i);
      LoopWorld.put(TextManager.instance, "enumToFont", fonts);
      set(TextManager.instance, "font", fonts[0]);
      Field thread = zombie.GameWindow.class.getDeclaredField("gameThread");
      thread.setAccessible(true);
      thread.set(null, Thread.currentThread());
      return fonts;
   }

   private static String text(Random r, int words) {
      StringBuilder s = new StringBuilder();
      for (int i = 0; i < words; i++) {
         for (int n = 1 + r.nextInt(r.nextInt(8) == 0 ? 40 : 9); n > 0; n--) s.append((char)('a' + r.nextInt(26)));
         s.append(r.nextInt(12) == 0 ? "\n" : " ");
      }
      return s.toString();
   }

   /** B1582: the wrapped text, the same string object or an equal one, and again after the fonts changed. */
   private static void wrap() throws Exception {
      AngelCodeFont[] fonts = fonts();
      Random r = new Random(1582);
      List<String> texts = new ArrayList<>();
      for (int i = 0; i < 60; i++) texts.add(text(r, 1 + r.nextInt(30)));
      UIFont[] names = UIFont.values();
      for (int round = 0; round < 4000; round++) {
         String text = texts.get(r.nextInt(60));
         if (r.nextBoolean()) text = new String(text);
         UIFont font = names[r.nextInt(4)];
         int width = 60 + 40 * r.nextInt(6), lines = r.nextInt(4) - 1;
         String suffix = r.nextBoolean() ? "..." : "";
         ours(false);
         String game = TextManager.instance.WrapText(font, text, width, lines, suffix);
         ours(true);
         Check.check(game.equals(TextManager.instance.WrapText(font, text, width, lines, suffix)), "wrapped, round " + round);
         if (round % 1500 == 1499) for (int i = 0; i < 4; i++) fonts[i] = font(100 + round + i);
      }
   }

   private static Object box(AngelCodeFont[] fonts) throws Exception {
      UITextBox2 box = LoopWorld.make(UITextBox2.class);
      LoopWorld.put(box, "lines", new java.util.Stack<String>());
      LoopWorld.put(box, "textOffsetOfLineStart", new gnu.trove.list.array.TIntArrayList());
      set(box, "pzoptInset", -1);
      set(box, "text", "");
      set(box, "alwaysPaginate", true); // the game's default: every frame
      return box;
   }

   /** B1590: two boxes through the same typing, one the game's way. */
   private static void textBox() throws Exception {
      AngelCodeFont[] fonts = fonts();
      Object game = box(fonts), mine = box(fonts);
      Method paginate = method(UITextBox2.class, "Paginate");
      Random r = new Random(1590);
      String text = "";
      double width = 200.0;
      UIFont font = UIFont.values()[0];
      boolean many = true, wrap = true;
      int most = 0;
      for (int round = 0; round < 3000; round++) {
         switch (r.nextInt(12)) {
            case 0 -> text = text(r, r.nextInt(25));
            case 1, 2 -> text = text + (char)('a' + r.nextInt(26));
            case 3 -> text = new String(text);
            case 4 -> width = 80 + r.nextInt(300);
            case 5 -> font = UIFont.values()[r.nextInt(4)];
            case 6 -> many = r.nextInt(4) != 0;
            case 7 -> wrap = r.nextInt(4) != 0;
            case 8 -> fonts[r.nextInt(4)] = font(1000 + round);
            default -> {
            }
         }
         for (Object box : new Object[] {game, mine}) {
            set(box, "text", text);
            set(box, "width", (float)width);
            set(box, "font", font);
            set(box, "multipleLine", many);
            set(box, "wrapLines", wrap);
            ours(box == mine);
            paginate.invoke(box);
         }
         Check.check(get(game, "lines").equals(get(mine, "lines")) && get(game, "textOffsetOfLineStart").equals(get(mine, "textOffsetOfLineStart")), "lines, round " + round);
         most = Math.max(most, ((List<?>)get(mine, "lines")).size());
      }
      Check.check(most > 5, "lines " + most);
   }

   /** B1578: the widest name of a menu while options are added, renamed and taken away, and between menus. */
   private static void menu() throws Exception {
      AngelCodeFont[] fonts = fonts();
      Method widest = method(Class.forName("zombie.ui.ISUIWrapper.ISContextMenuWrapper"), "pzoptWidest", UIFont.class, se.krka.kahlua.vm.KahluaTable.class);
      Random r = new Random(1578);
      List<se.krka.kahlua.vm.KahluaTable> menus = new ArrayList<>();
      for (int i = 0; i < 3; i++) menus.add(table());
      for (int round = 0; round < 3000; round++) {
         se.krka.kahlua.vm.KahluaTable menu = menus.get(r.nextInt(6) == 0 ? r.nextInt(3) : 0);
         int n = menu.len();
         switch (r.nextInt(8)) {
            case 0 -> {
               for (int i = n; i > 0; i--) menu.rawset(i, null);
            }
            case 1 -> {
               if (n > 0) ((se.krka.kahlua.vm.KahluaTable)menu.rawget(1 + r.nextInt(n))).rawset("name", text(r, 1 + r.nextInt(3)));
            }
            case 2 -> fonts[0] = font(5000 + round);
            default -> {
               se.krka.kahlua.vm.KahluaTable option = table();
               option.rawset("name", text(r, 1 + r.nextInt(3)));
               menu.rawset(n + 1, option);
            }
         }
         double want = 0.0;
         for (int i = 1; i <= menu.len(); i++) {
            want = Math.max(want, TextManager.instance.MeasureStringX(UIFont.values()[0], (String)((se.krka.kahlua.vm.KahluaTable)menu.rawget(i)).rawget("name")));
         }
         Check.check((Double)widest.invoke(null, UIFont.values()[0], menu) == want, "widest, round " + round);
      }
   }

   private static se.krka.kahlua.vm.KahluaTable table() {
      return new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.LinkedHashMap<>());
   }

   /** B1588: windows in windows, also ones that stick out of their parents, scrolled or of no size. */
   private static void clamp() throws Exception {
      Random r = new Random(1588);
      for (int round = 0; round < 1500; round++) {
         UIElement e = null;
         for (int depth = 1 + r.nextInt(6); depth > 0; depth--) {
            UIElement child = new UIElement();
            child.setX(r.nextInt(400) - 120 + (r.nextBoolean() ? 0.5 : 0.0));
            child.setY(r.nextInt(400) - 120);
            child.setWidth(r.nextInt(500));
            child.setHeight(r.nextInt(6) == 0 ? -20 : r.nextInt(500) + 0.75);
            child.setParent(e);
            e = child;
         }
         for (int i = 0; i < 4; i++) {
            double v = r.nextInt(1200) - 300 + r.nextDouble();
            ours(false);
            double x = e.clampToParentX(v), y = e.clampToParentY(v);
            ours(true);
            Check.check(e.clampToParentX(v) == x && e.clampToParentY(v) == y, "clamped " + v);
         }
      }
   }

   /** B1173: a fish point or not, on both sides of zero and in the no-fish zones. */
   private static void fish() throws Exception {
      Class<?> c = Class.forName("zombie.iso.FishSchoolManager");
      Object fish = LoopWorld.make(c);
      LoopWorld.put(fish, "noFishZones", new ArrayList<>(List.of(new int[] {100, 100, 400, 300}, new int[] {-900, -50, -500, 90})));
      Class<?> record = Class.forName("zombie.iso.FishSchoolManager$PzoptFish");
      LoopWorld.put(fish, "pzoptFish", Array.newInstance(record, 4096));
      Method mine = method(c, "pzoptIsFishPoint", int.class, int.class), game = method(c, "isFishPoint", int.class, int.class);
      int points = 0;
      for (int seed : new int[] {17, 90001}) {
         set(fish, "seed", seed);
         for (int x = -700; x < 700; x += 1) {
            for (int y = -130; y < 400; y += 3) {
               boolean point = (Boolean)mine.invoke(fish, x, y);
               Check.check(point == (Boolean)game.invoke(fish, x, y), "fish point " + x + ", " + y);
               points += point ? 1 : 0;
            }
         }
      }
      Check.check(points > 500, "points " + points);
   }

   /** B1558: the items for a repair, in the order of the game's walk through the bags. */
   private static void fixers() throws Exception {
      Class<?> c = Class.forName("zombie.scripting.objects.Fixing"), fixer = Class.forName("zombie.scripting.objects.Fixing$Fixer"), ask = Class.forName("zombie.scripting.objects.Fixing$PredicateRequired");
      Method gather = method(c, "pzoptGather", ItemContainer.class, ask, ArrayList.class);
      Constructor<?> make = fixer.getConstructors()[0], predicate = ask.getDeclaredConstructors()[0];
      predicate.setAccessible(true);
      Random r = new Random(1558);
      String[] types = {"Base.Glue", "Base.DuctTape", "Base.Nails", "Base.Plank"};
      int some = 0, enough = 0;
      for (int round = 0; round < 3000; round++) {
         List<InventoryItem> all = new ArrayList<>();
         ItemContainer top = bag(r, types, 3, all);
         int need = r.nextInt(6);
         Object[] answers = new Object[2];
         int[] uses = new int[2];
         InventoryItem broken = all.isEmpty() ? null : all.get(r.nextInt(all.size()));
         Object of = make.newInstance(types[r.nextInt(4)], null, need);
         for (int half = 0; half < 2; half++) {
            Object p = predicate.newInstance();
            set(p, "fixer", of);
            set(p, "brokenItem", broken);
            ArrayList<InventoryItem> out = new ArrayList<>();
            if (half == 0) {
               top.getAllRecurse(asPredicate(p), out);
            } else {
               gather.invoke(null, top, p, out);
            }
            answers[half] = out;
            uses[half] = (Integer)get(p, "uses");
         }
         Check.check(same((List<?>)answers[0], (List<?>)answers[1]) && uses[0] == uses[1], "items for a repair, round " + round);
         some += ((List<?>)answers[0]).isEmpty() ? 0 : 1;
         enough += uses[0] >= need ? 1 : 0;
      }
      Check.check(some > 500 && enough > 500 && enough < 2900, some + " with items, " + enough + " enough");
   }

   @SuppressWarnings("unchecked")
   private static java.util.function.Predicate<InventoryItem> asPredicate(Object p) {
      return (java.util.function.Predicate<InventoryItem>)p;
   }

   private static boolean same(List<?> a, List<?> b) {
      if (a.size() != b.size()) return false;
      for (int i = 0; i < a.size(); i++) if (a.get(i) != b.get(i)) return false;
      return true;
   }

   private static ItemContainer bag(Random r, String[] types, int deep, List<InventoryItem> all) {
      ItemContainer container = LoopWorld.make(ItemContainer.class);
      ArrayList<InventoryItem> items = new ArrayList<>();
      for (int i = r.nextInt(12); i > 0; i--) {
         InventoryItem item;
         if (deep > 0 && r.nextInt(5) == 0) {
            item = LoopWorld.make(InventoryContainer.class);
            LoopWorld.put(item, "container", bag(r, types, deep - 1, all));
            LoopWorld.put(item, "fullType", "Base.Bag");
         } else {
            item = LoopWorld.make(InventoryItem.class);
            LoopWorld.put(item, "fullType", types[r.nextInt(4)]);
         }
         items.add(item);
         all.add(item);
      }
      LoopWorld.put(container, "items", items);
      return container;
   }

   /** B1640: the picture tiles under their number and under their text, through requests, frames and the cache's limit. */
   private static void pyramid() throws Exception {
      Class<?> c = Class.forName("zombie.worldMap.ImagePyramid");
      Constructor<?> make = c.getDeclaredConstructor();
      make.setAccessible(true);
      Object[] pyramids = {make.newInstance(), make.newInstance()};
      Method key = method(c, "getKey", int.class, int.class, int.class), cache = method(c, "checkTextureCache", int.class, int.class, int.class, String.class);
      Method ready = method(c, "getReadyTexture", int.class, int.class, int.class), start = method(c, "startFrame"), end = method(c, "endFrame");
      Method needed = method(c, "calculateRequiredTiles", gnu.trove.list.array.TIntArrayList.class, int.class);
      for (Object p : pyramids) {
         set(p, "imageWidth", 256 * 64);
         set(p, "imageHeight", 256 * 64);
         set(p, "maxZ", 5);
         set(p, "maxTextures", 40);
      }
      Object state = Arrays.stream(Class.forName("zombie.worldMap.ImagePyramid$TextureState").getEnumConstants()).filter(s -> s.toString().equals("Ready")).findFirst().get();
      Random r = new Random(1640);
      int found = 0;
      for (int frame = 0; frame < 400; frame++) {
         int[] asked = new int[90];
         for (int i = 0; i < asked.length; i += 3) {
            asked[i] = r.nextInt(12);
            asked[i + 1] = r.nextInt(12);
            asked[i + 2] = r.nextInt(6);
         }
         gnu.trove.list.array.TIntArrayList wanted = new gnu.trove.list.array.TIntArrayList();
         for (int i = r.nextInt(60); i > 0; i--) wanted.add(r.nextInt(80) - 3);
         List<List<Object>> seen = new ArrayList<>();
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            Object p = pyramids[half];
            List<Object> out = new ArrayList<>();
            start.invoke(p);
            needed.invoke(p, wanted, r.nextInt(1) + 2);
            out.add(get(p, "maxTextures"));
            for (int i = 0; i < asked.length; i += 3) {
               Object tile = ready.invoke(p, asked[i], asked[i + 1], asked[i + 2]);
               out.add(tile == null ? "none" : get(tile, "key") + "/" + get(tile, "requestNumber"));
               if (tile != null) found++;
               String name = (String)key.invoke(null, asked[i], asked[i + 1], asked[i + 2]);
               if (tile == null && !((Map<?, ?>)get(p, "textures")).containsKey(name)) {
                  Object fresh = cache.invoke(p, asked[i], asked[i + 1], asked[i + 2], name);
                  out.add(fresh != null);
                  if (fresh != null) set(fresh, "state", state);
               }
            }
            end.invoke(p);
            TreeSet<String> flags = new TreeSet<>();
            for (Object tile : ((Map<?, ?>)get(p, "textures")).values()) flags.add(get(tile, "key") + " " + get(tile, "requiredThisFrame"));
            out.add(flags);
            seen.add(out);
         }
         Check.check(seen.get(0).equals(seen.get(1)), "frame " + frame);
      }
      Check.check(found > 1000, "found " + found);
   }

   /** B1634: no car within the game's 10 squares is refused. */
   private static void cars() throws Exception {
      Method near = method(Class.forName("zombie.vehicles.VehicleManager"), "pzoptNear", float.class, float.class, zombie.vehicles.BaseVehicle.class);
      zombie.vehicles.BaseVehicle other = LoopWorld.make(zombie.vehicles.BaseVehicle.class);
      Random r = new Random(1634);
      int refused = 0;
      for (int i = 0; i < 200000; i++) {
         float x = r.nextInt(15000) + r.nextFloat(), y = r.nextInt(15000) + r.nextFloat(), z = r.nextInt(4) - 1;
         float a = x + (r.nextInt(3) == 0 ? (r.nextBoolean() ? 10.0F : -10.0F) : r.nextFloat() * 30.0F - 15.0F), b = y + (r.nextBoolean() ? 0.0F : r.nextFloat() * 30.0F - 15.0F);
         set(other, "x", a);
         set(other, "y", b);
         boolean close = IsoUtils.DistanceTo(x, y, z, a, b, 0.0F) < 10.0F, asked = (Boolean)near.invoke(null, x, y, other);
         Check.check(asked || !close, "a car at " + (a - x) + ", " + (b - y));
         refused += asked ? 0 : 1;
      }
      Check.check(refused > 20000, "refused " + refused);
   }

   /** B1631: the entries of a car's buffer that a packet leaves. */
   private static void carBuffer() throws Exception {
      Class<?> c = Class.forName("zombie.vehicles.VehicleInterpolation");
      Class<?> dataClass = Class.forName("zombie.vehicles.VehicleInterpolationData");
      Constructor<?> make = c.getDeclaredConstructor(), data = dataClass.getDeclaredConstructor();
      make.setAccessible(true);
      data.setAccessible(true);
      Method update = method(c, "update", long.class);
      Object[] cars = {make.newInstance(), make.newInstance()};
      Random r = new Random(1631);
      long time = 5000L;
      int dropped = 0;
      for (int round = 0; round < 5000; round++) {
         time += r.nextInt(r.nextInt(20) == 0 ? 3000 : 200);
         long stamp = time - r.nextInt(400);
         int delay = 300 + r.nextInt(400);
         List<List<Long>> left = new ArrayList<>();
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            Object d = data.newInstance();
            set(d, "time", stamp);
            @SuppressWarnings("unchecked") TreeSet<Object> buffer = (TreeSet<Object>)get(cars[half], "buffer");
            buffer.add(d);
            set(cars[half], "delay", delay);
            set(cars[half], "history", delay + 300);
            int before = buffer.size();
            update.invoke(cars[half], time);
            dropped += before - buffer.size();
            List<Long> times = new ArrayList<>();
            for (Object o : buffer) times.add((Long)get(o, "time"));
            times.add((Boolean)get(cars[half], "buffering") ? 1L : 0L);
            left.add(times);
         }
         Check.check(left.get(0).equals(left.get(1)), "left, round " + round);
      }
      Check.check(dropped > 2000, "dropped " + dropped);
   }

   /** B1441: cells by their nearest player, equal distances in the order they came in. */
   @SuppressWarnings("unchecked")
   private static void serverCells() throws Exception {
      Class<?> c = Class.forName("zombie.network.ServerMap$DistToCellComparator"), cellClass = Class.forName("zombie.network.ServerMap$ServerCell");
      Constructor<?> make = c.getDeclaredConstructor();
      make.setAccessible(true);
      Object by = make.newInstance();
      Method score = method(c, "pzoptScore", cellClass);
      zombie.iso.Vector2[] pos = (zombie.iso.Vector2[])get(by, "pos");
      Random r = new Random(1441);
      for (int round = 0; round < 500; round++) {
         int players = r.nextInt(12);
         for (int i = 0; i < players; i++) pos[i].set(r.nextInt(2000) + r.nextFloat(), r.nextInt(2000));
         set(by, "posCount", players);
         List<Object> cells = new ArrayList<>();
         for (int i = 0; i < 30; i++) {
            Object cell = LoopWorld.make(cellClass);
            set(cell, "wx", r.nextInt(32));
            set(cell, "wy", r.nextInt(32));
            cells.add(cell);
         }
         List<Object> game = new ArrayList<>(cells);
         game.sort((java.util.Comparator<Object>)by);
         Map<Object, Float> scores = new java.util.IdentityHashMap<>();
         for (Object cell : cells) scores.put(cell, (Float)score.invoke(by, cell));
         cells.sort((a, b) -> Float.compare(scores.get(a), scores.get(b)));
         Check.check(same(game, cells), "order, round " + round);
      }
   }

   /** B1046: the four questions about a player's action, and the list that remove works on. */
   private static void actions() throws Exception {
      Class<?> c = Class.forName("zombie.core.ActionManager"), packet = Class.forName("zombie.network.packets.NetTimedActionPacket");
      Class<?> states = Class.forName("zombie.core.Transaction$TransactionState");
      @SuppressWarnings("unchecked") java.util.Collection<Object> actions = (java.util.Collection<Object>)get(c, "actions");
      IsoPlayer[] players = new IsoPlayer[3];
      Object[] ids = new Object[3];
      for (int i = 0; i < 3; i++) {
         players[i] = LoopWorld.make(IsoPlayer.class);
         players[i].onlineId = (short)i;
         ids[i] = LoopWorld.make(Class.forName("zombie.network.fields.character.ConnectionPlayer"));
         LoopWorld.put(ids[i], "player", players[i]);
      }
      String[] names = {"isRejected", "isDone", "isLooped", "getDuration"};
      Method of = method(c, "pzoptOf", IsoPlayer.class, byte.class);
      Random r = new Random(1046);
      Set<Object> answers = new HashSet<>();
      for (int round = 0; round < 3000; round++) {
         actions.clear();
         for (int i = r.nextInt(6); i > 0; i--) {
            Object action = LoopWorld.make(packet);
            LoopWorld.put(action, "player", ids[r.nextInt(3)]);
            set(action, "id", (byte)r.nextInt(3));
            set(action, "state", states.getEnumConstants()[r.nextInt(states.getEnumConstants().length)]);
            set(action, "duration", r.nextInt(3) - 1L);
            set(action, "startTime", (long)r.nextInt(100));
            set(action, "endTime", 100L + r.nextInt(100));
            actions.add(action);
         }
         IsoPlayer player = players[r.nextInt(3)];
         byte id = (byte)r.nextInt(3);
         for (String name : names) {
            Method m = method(c, name, IsoPlayer.class, byte.class);
            ours(false);
            Object game = m.invoke(null, player, id);
            ours(true);
            Check.check(game.equals(m.invoke(null, player, id)), name + ", round " + round);
            answers.add(name + (game instanceof Boolean ? game : ""));
         }
         List<Object> want = new ArrayList<>();
         for (Object a : actions) if (get(a, "id").equals(id) && get(get(a, "player"), "player") == player) want.add(a);
         Check.check(same(want, (List<?>)of.invoke(null, player, id)), "the player's actions");
      }
      actions.clear();
      Check.check(answers.size() == 7, "answers " + answers);
   }

   /** B1418: the packets that are due leave, the young ones stay in their order. */
   private static void packets() throws Exception {
      Class<?> c = Class.forName("zombie.network.GameClient");
      Object client = LoopWorld.make(c);
      @SuppressWarnings("unchecked") ArrayList<zombie.network.ZomboidNetData> list = (ArrayList<zombie.network.ZomboidNetData>)get(c, "MainLoopNetData");
      Method deal = method(c, "pzoptDeal", long.class);
      Random r = new Random(1418);
      for (int round = 0; round < 300; round++) {
         list.clear();
         List<Object> stay = new ArrayList<>();
         for (int i = r.nextInt(60); i > 0; i--) {
            zombie.network.ZomboidNetData d = new zombie.network.ZomboidNetData(16); // no type: the game drops it
            d.time = 1000L + r.nextInt(20);
            list.add(d);
            if (d.time + 5L > 1012L) stay.add(d);
         }
         deal.invoke(client, 1012L);
         Check.check(same(stay, list), "packets that stay, round " + round);
      }
      list.clear();
   }

   /** S5: the clothes whose wetness was sent, while clothes come and go. */
   @SuppressWarnings("unchecked")
   private static void wetness() throws Exception {
      Class<?> c = Class.forName("zombie.characters.ClothingWetnessSync");
      IsoPlayer player = LoopWorld.make(IsoPlayer.class);
      ItemContainer inventory = LoopWorld.make(ItemContainer.class);
      ArrayList<InventoryItem> items = new ArrayList<>();
      LoopWorld.put(inventory, "items", items);
      LoopWorld.put(player, "inventory", inventory);
      Object[] syncs = {c.getConstructors()[0].newInstance(player), c.getConstructors()[0].newInstance(player)};
      Random r = new Random(5);
      for (int round = 0; round < 2000; round++) {
         if (items.size() < 40 && r.nextBoolean()) items.add(r.nextInt(4) == 0 ? LoopWorld.make(InventoryItem.class) : LoopWorld.make(Clothing.class));
         for (int i = r.nextInt(4) == 0 ? r.nextInt(6) : 0; i > 0 && !items.isEmpty(); i--) items.remove(r.nextInt(items.size()));
         Set<Object> want = new HashSet<>();
         for (InventoryItem item : items) if (item instanceof Clothing) want.add(item);
         for (int half = 0; half < 2; half++) {
            ours(r.nextInt(4) == 0 ? half == 0 : half == 1); // also an object that changes sides in mid run
            set(get(syncs[half], "updateLimit"), "last", 0L);
            syncs[half].getClass().getMethod("update").invoke(syncs[half]);
            Check.check(((HashMap<Object, Object>)get(syncs[half], "itemMap")).keySet().equals(want), "clothes known, round " + round);
         }
      }
   }
}
