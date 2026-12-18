package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import se.krka.kahlua.vm.Coroutine;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import zombie.core.WordsFilter;
import zombie.iso.areas.isoregion.data.DataChunk;
import zombie.iso.areas.isoregion.regions.IsoWorldRegion;
import zombie.scripting.ScriptParser;
import zombie.ui.UIElement;
import zombie.worldMap.WorldMapBinary;
import zombie.worldMap.WorldMapProperties;

/**
 * The loop pass' tenth round: tests for two items of the coverage list that had none (H13, L43) and for the round's new items
 * B237, B1644, B1056, R3, R6. The items are on and alternate (GtAb's phase), so each test asks the same code in the game's form
 * and in ours; the items' own checks run beside it. B654 needs dressed characters and the item scripts: game only.
 */
public class LoopRoundTenTest {
   private static sun.misc.Unsafe unsafe;
   private static final List<String> failed = new ArrayList<>();

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "H13,L43,B237,B1644,B1056,B654,R3,R6");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      ours(false);
      Check.check(!LoopAb.on(LoopAb.I_R3), "off half");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_R3) && LoopAb.on(LoopAb.I_B237) && LoopAb.R6 && LoopCheck.ON, "items and checks on");
      part("tables", LoopRoundTenTest::tables);
      part("frames", LoopRoundTenTest::frames);
      part("scripts", LoopRoundTenTest::scripts);
      part("headers", LoopRoundTenTest::headers);
      part("mapProperties", LoopRoundTenTest::mapProperties);
      part("words", LoopRoundTenTest::words);
      part("absolute", LoopRoundTenTest::absolute);
      part("regions", LoopRoundTenTest::regions);
      for (int id : new int[] {LoopAb.I_B237, LoopAb.I_B1644, LoopAb.I_B1056, LoopAb.I_R3}) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundTenTest: ok");
   }

   private interface Part {
      void run() throws Exception;
   }

   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         System.out.println("LoopRoundTenTest part " + name + " failed");
         e.printStackTrace(System.out);
         failed.add(name + ": " + e);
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

   private static void put(Object o, Class<?> c, String name, Object value) throws Exception {
      unsafe.putObject(o, unsafe.objectFieldOffset(c.getDeclaredField(name)), value);
   }

   /** The answer of a call, or the class and message of what it threw. */
   private interface Ask {
      Object ask() throws Exception;
   }

   private static String answer(Ask a) {
      try {
         return String.valueOf(a.ask());
      } catch (InvocationTargetException e) {
         return "threw " + e.getCause().getClass().getName() + ": " + e.getCause().getMessage();
      } catch (Exception | StackOverflowError e) {
         return "threw " + e.getClass().getName() + ": " + e.getMessage();
      }
   }

   /** H13: tableget on a plain table, a missing key, __index tables two deep, an __index function, and a non-table. */
   private static void tables() {
      se.krka.kahlua.j2se.J2SEPlatform platform = new se.krka.kahlua.j2se.J2SEPlatform();
      KahluaThread t = new KahluaThread(platform, platform.newTable());
      KahluaTable plain = platform.newTable(), top = platform.newTable(), middle = platform.newTable(), bottom = platform.newTable();
      KahluaTable meta1 = platform.newTable(), meta2 = platform.newTable(), withFn = platform.newTable(), metaFn = platform.newTable();
      plain.rawset("a", 1.0);
      plain.rawset(2.0, "two");
      bottom.rawset("deep", "found");
      meta2.rawset("__index", bottom);
      middle.setMetatable(meta2);
      middle.rawset("mid", 3.0);
      meta1.rawset("__index", middle);
      top.setMetatable(meta1);
      top.rawset("own", 4.0);
      JavaFunction fn = (frame, n) -> {
         frame.push("fn:" + frame.get(1));
         return 1;
      };
      metaFn.rawset("__index", fn);
      withFn.setMetatable(metaFn);
      Object[][] asks = {
         {plain, "a"}, {plain, 2.0}, {plain, "missing"}, {top, "own"}, {top, "mid"}, {top, "deep"}, {top, "nowhere"},
         {middle, "deep"}, {withFn, "k"}, {"a string", "len"}, {7.0, "x"}
      };
      int compared = 0;
      for (Object[] q : asks) {
         ours(false);
         String stock = answer(() -> t.tableget(q[0], q[1]));
         ours(true);
         String mine = answer(() -> t.tableget(q[0], q[1]));
         Check.check(stock.equals(mine), "tableget " + q[1] + ": game " + stock + ", ours " + mine);
         compared++;
      }
      Check.check(compared == asks.length && !answer(() -> t.tableget(top, "deep")).startsWith("threw"), "tables asked");
   }

   /** L43: lowering the call frame top clears closure and Java function of every frame above it, nothing below. */
   private static void frames() throws Exception {
      se.krka.kahlua.j2se.J2SEPlatform platform = new se.krka.kahlua.j2se.J2SEPlatform();
      Field stack = field(Coroutine.class, "callFrameStack"), top = field(Coroutine.class, "callFrameTop");
      Random r = new Random(43);
      LuaClosure closure = (LuaClosure)unsafe.allocateInstance(LuaClosure.class);
      JavaFunction fn = (frame, n) -> 0;
      for (int round = 0; round < 2000; round++) {
         String[] states = new String[2];
         long seed = r.nextLong();
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            Random s = new Random(seed);
            Coroutine c = new Coroutine(platform, platform.newTable());
            int n = 1 + s.nextInt(150);
            c.setCallFrameStackTop(n);
            LuaCallFrame[] frames = (LuaCallFrame[])stack.get(c);
            for (int i = 0; i < n; i++) {
               if (s.nextInt(5) == 0) {
                  frames[i] = null;
                  continue;
               }
               frames[i] = new LuaCallFrame(c);
               frames[i].closure = s.nextBoolean() ? closure : null;
               frames[i].javaFunction = s.nextBoolean() ? fn : null;
            }
            int to = s.nextInt(n + 1);
            c.setCallFrameStackTop(to);
            StringBuilder b = new StringBuilder().append(top.getInt(c)).append(':');
            for (int i = 0; i < n; i++) {
               LuaCallFrame cf = frames[i];
               b.append(cf == null ? 'n' : (cf.closure != null ? 'c' : '-')).append(cf == null ? 'n' : (cf.javaFunction != null ? 'j' : '-'));
               if (i >= to && cf != null) Check.check(cf.closure == null && cf.javaFunction == null, "frame " + i + " above the top kept a function");
            }
            states[half] = b.toString();
         }
         Check.check(states[0].equals(states[1]), "frames: game " + states[0] + ", ours " + states[1]);
      }
   }

   /** B237: every script file of the game parsed in the game's form and in ours gives the same block tree. */
   private static void scripts() throws Exception {
      Path dir = Path.of(System.getenv().getOrDefault("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid"), "media", "scripts");
      List<Path> files;
      try (Stream<Path> s = Files.walk(dir)) {
         files = s.filter(p -> p.toString().endsWith(".txt")).sorted().toList();
      }
      long blocks = 0;
      for (Path p : files) {
         String text = ScriptParser.stripComments(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
         ours(false);
         ScriptParser.Block stock = ScriptParser.parse(text);
         ours(true);
         ScriptParser.Block mine = ScriptParser.parse(text);
         StringBuilder a = new StringBuilder(), b = new StringBuilder();
         blocks += dump(stock, a);
         dump(mine, b);
         Check.check(a.toString().equals(b.toString()), "block tree of " + p);
      }
      Check.check(files.size() > 200 && blocks > 20000, "scripts read: " + files.size() + " files, " + blocks + " blocks");
   }

   private static Field uid;

   private static int dump(ScriptParser.Block block, StringBuilder out) throws Exception {
      if (uid == null) uid = field(ScriptParser.Block.class, "uid");
      int n = 1;
      out.append('{').append(block.type).append('|').append(block.id).append('|').append(uid.get(block)).append('|');
      for (ScriptParser.BlockElement e : block.elements) {
         if (e instanceof ScriptParser.Block child) {
            n += dump(child, out);
         } else {
            out.append('<').append(((ScriptParser.Value)e).string).append('>');
         }
      }
      out.append('}').append(block.children.size()).append('/').append(block.values.size());
      return n;
   }

   /** B237: block headers with every white space of the regex \s, other control characters and none at all. */
   private static void headers() throws Exception {
      Method header = method(ScriptParser.class, "pzoptHeader", ScriptParser.Block.class, String.class);
      char[] alphabet = {'a', 'B', '_', '.', ' ', '\t', '\n', '\u000b', '\f', '\r', '\u0001', '\u001c', '\u00a0', '\u2003', ':', '='};
      Random r = new Random(237);
      for (int round = 0; round < 200000; round++) {
         StringBuilder b = new StringBuilder();
         int n = r.nextInt(12);
         for (int i = 0; i < n; i++) b.append(alphabet[r.nextInt(alphabet.length)]);
         String h = b.toString().trim();
         String[] ss = h.split("\\s+");
         ScriptParser.Block mine = new ScriptParser.Block();
         header.invoke(null, mine, h);
         String id = ss.length > 1 ? ss[1] : null;
         Check.check(ss[0].equals(mine.type) && java.util.Objects.equals(id, mine.id), "header '" + h + "': " + ss[0] + "/" + id + " vs " + mine.type + "/" + mine.id);
      }
   }

   /** B1644: the shared property set handed out for a sequence of features is the same one (same place in the list) both ways. */
   @SuppressWarnings("unchecked")
   private static void mapProperties() throws Exception {
      Method get = method(WorldMapBinary.class, "getOrCreateProperties", WorldMapProperties.class);
      Field shared = field(WorldMapBinary.class, "sharedProperties");
      Random r = new Random(1644);
      for (int file = 0; file < 20; file++) {
         WorldMapBinary stockReader = new WorldMapBinary(), ourReader = new WorldMapBinary();
         for (int feature = 0; feature < 3000; feature++) {
            WorldMapProperties props = new WorldMapProperties();
            int n = r.nextInt(4);
            for (int i = 0; i < n; i++) props.put("k" + r.nextInt(4), "v" + r.nextInt(3));
            ours(false);
            WorldMapProperties a = (WorldMapProperties)get.invoke(stockReader, props);
            ours(true);
            WorldMapProperties b = (WorldMapProperties)get.invoke(ourReader, props);
            int ia = indexOf((ArrayList<WorldMapProperties>)shared.get(stockReader), a), ib = indexOf((ArrayList<WorldMapProperties>)shared.get(ourReader), b);
            Check.check(ia == ib && ia >= 0 && a.equals(props) && b.equals(props), "feature " + feature + ": set " + ia + " vs " + ib);
         }
      }
   }

   private static int indexOf(ArrayList<WorldMapProperties> list, WorldMapProperties p) {
      for (int i = 0; i < list.size(); i++) if (list.get(i) == p) return i;
      return -1;
   }

   /** B1056: bad words found at the same places, also where lower case changes the length of the text. */
   private static void words() {
      WordsFilter filter = new WordsFilter();
      filter.buildTree(List.of("bad", "worse", "darn", "heck", "ab"), WordsFilter.WordType.Bad);
      filter.buildTree(List.of("badminton", "abc"), WordsFilter.WordType.Good);
      String alphabet = "abdkchenrswoiBADHEC *@#$.!\u0130";
      Random r = new Random(1056);
      for (int round = 0; round < 20000; round++) {
         StringBuilder b = new StringBuilder();
         int n = r.nextInt(40);
         for (int i = 0; i < n; i++) b.append(alphabet.charAt(r.nextInt(alphabet.length())));
         String text = b.toString();
         ours(false);
         String stock = found(filter.searchText(text)) + filter.detectBadWords(text);
         ours(true);
         String mine = found(filter.searchText(text)) + filter.detectBadWords(text);
         Check.check(stock.equals(mine), "'" + text + "': game " + stock + ", ours " + mine);
      }
   }

   private static String found(List<WordsFilter.SearchResult> list) {
      StringBuilder b = new StringBuilder();
      for (WordsFilter.SearchResult s : list) b.append(s.startPosition).append('-').append(s.endPosition).append(',');
      return b.toString();
   }

   /** R3: absolute positions of elements in random parent chains, scrolled and not, with fractional offsets. */
   private static void absolute() {
      Random r = new Random(3);
      for (int round = 0; round < 20000; round++) {
         int depth = 1 + r.nextInt(9);
         UIElement e = null;
         for (int i = 0; i < depth; i++) {
            UIElement child = new UIElement();
            child.setX(r.nextInt(4000) - 1000 + (r.nextBoolean() ? r.nextFloat() : 0.0F));
            child.setY(r.nextInt(4000) - 1000 + (r.nextBoolean() ? r.nextFloat() : 0.0F));
            child.setScrollChildren(r.nextBoolean());
            child.setScrollWithParent(r.nextBoolean());
            child.setXScroll(r.nextInt(3000) - 1500 + r.nextDouble());
            child.setYScroll(r.nextInt(3000) - 1500 + r.nextDouble());
            child.setParent(e);
            e = child;
         }
         ours(false);
         double sx = e.getAbsoluteX(), sy = e.getAbsoluteY();
         ours(true);
         double ox = e.getAbsoluteX(), oy = e.getAbsoluteY();
         Check.check(sx == ox && sy == oy, "depth " + depth + ": game " + sx + "," + sy + ", ours " + ox + "," + oy);
      }
   }

   /** R6: the regions are visited in the recursion's order (a LinkedHashSet as the done set keeps it), and a long chain does not overflow. */
   @SuppressWarnings("unchecked")
   private static void regions() throws Exception {
      Method clear = method(DataChunk.class, "clearBuildingDefs", IsoWorldRegion.class, ArrayList.class, HashSet.class);
      DataChunk chunk = (DataChunk)unsafe.allocateInstance(DataChunk.class);
      Random r = new Random(6);
      for (int round = 0; round < 500; round++) {
         int n = 1 + r.nextInt(80);
         IsoWorldRegion[] regions = new IsoWorldRegion[n];
         for (int i = 0; i < n; i++) {
            regions[i] = (IsoWorldRegion)unsafe.allocateInstance(IsoWorldRegion.class);
            put(regions[i], IsoWorldRegion.class, "neighbors", new ArrayList<IsoWorldRegion>());
         }
         for (int i = 0; i < n; i++) {
            int k = r.nextInt(5);
            for (int j = 0; j < k; j++) regions[i].getNeighbors().add(regions[r.nextInt(n)]);
         }
         String[] orders = new String[2];
         long seed = r.nextLong();
         for (int half = 0; half < 2; half++) {
            ours(half == 1);
            Random s = new Random(seed);
            LinkedHashSet<IsoWorldRegion> done = new LinkedHashSet<>();
            int pre = s.nextInt(3);
            for (int i = 0; i < pre; i++) done.add(regions[s.nextInt(n)]);
            int starts = 1 + s.nextInt(3);
            for (int i = 0; i < starts; i++) clear.invoke(chunk, regions[s.nextInt(n)], new ArrayList<>(), done);
            StringBuilder b = new StringBuilder();
            for (IsoWorldRegion w : done) b.append(java.util.Arrays.asList(regions).indexOf(w)).append(',');
            orders[half] = b.toString();
         }
         Check.check(orders[0].equals(orders[1]), "visit order: game " + orders[0] + ", ours " + orders[1]);
      }
      int n = 200000;
      IsoWorldRegion[] chain = new IsoWorldRegion[n];
      for (int i = 0; i < n; i++) {
         chain[i] = (IsoWorldRegion)unsafe.allocateInstance(IsoWorldRegion.class);
         put(chain[i], IsoWorldRegion.class, "neighbors", new ArrayList<IsoWorldRegion>());
         if (i > 0) {
            chain[i - 1].getNeighbors().add(chain[i]);
            chain[i].getNeighbors().add(chain[i - 1]);
         }
      }
      ours(true);
      HashSet<IsoWorldRegion> done = new HashSet<>();
      clear.invoke(chunk, chain[0], new ArrayList<>(), done);
      Check.check(done.size() == n, "a chain of " + n + " regions: " + done.size() + " visited");
   }
}
