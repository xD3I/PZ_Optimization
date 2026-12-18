package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import zombie.characters.HairOutfitDefinitions;
import zombie.characters.animals.AnimalZone;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.population.HairStyle;
import zombie.erosion.categories.NatureTrees;
import zombie.iso.BentFences;
import zombie.iso.IsoWaterGeometry;
import zombie.iso.fboRenderChunk.FBORenderShadows;
import zombie.iso.zones.ZoneGeometryType;
import zombie.ui.UIElement;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

/** The loop pass' third round and the second round's read-only items, with the items and their checks on. */
public class LoopRoundThreeTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L20,L22,L25,L29,L31,L49,L51,L52,L55,L56,F2,F6");
      System.setProperty("pzopt.devLoopCheck", "true");
      Check.check(LoopAb.on(LoopAb.I_L22) && LoopCheck.ON, "items and checks on");
      arrayCopies();
      blanks();
      bones();
      corners();
      waterTiles();
      fences();
      hair();
      styles();
      names();
      trees();
      line();
      children();
      parts();
      for (int id : new int[] {LoopAb.I_L20, LoopAb.I_L25, LoopAb.I_L29, LoopAb.I_L51, LoopAb.I_L55, LoopAb.I_L56, LoopAb.I_F2, LoopAb.I_F6}) {
         Check.check(LoopCheck.checks(id) > 0L && LoopCheck.diffs(id) == 0L, LoopAb.name(id) + ":" + LoopCheck.describe());
      }
      System.out.println("LoopRoundThreeTest: ok");
   }

   private static zombie.vehicles.VehiclePart part(String id, String... functions) {
      zombie.vehicles.VehiclePart part = new zombie.vehicles.VehiclePart(null);
      zombie.scripting.objects.VehicleScript.Part script = new zombie.scripting.objects.VehicleScript.Part();
      script.id = id;
      if (functions.length > 0) {
         script.luaFunctions = new gnu.trove.map.hash.THashMap<>();
         for (String f : functions) {
            script.luaFunctions.put(f, "Test." + f);
         }
      }
      part.setScriptPart(script);
      return part;
   }

   /** F6: the part array against a plain map (first part of a name wins, names that are no id, clear). F2: the kept function names. */
   private static void parts() throws Exception {
      var ids = zombie.scripting.objects.VehiclePart.values();
      for (var id : ids) {
         Check.check(PartIds.of(id.toString()) == id.ordinal() && PartIds.of(new String(id.toString())) == id.ordinal(), "number of " + id);
         Check.check(PartIds.of(id + "x") == -1 && PartIds.of(id.toString().toUpperCase()) == -1, "not a name: " + id);
      }
      Check.check(PartIds.of("") == -1, "empty name");
      for (String wheel : new String[] {"FrontLeft", "FrontRight", "RearLeft", "RearRight", "MiddleLeft", "", null}) {
         Check.check(PartIds.tire(wheel).equals("Tire" + wheel) && PartIds.suspension(wheel).equals("Suspension" + wheel), "wheel " + wheel);
      }
      Random r = new Random(11);
      var parts = new zombie.vehicles.VehicleParts();
      HashMap<String, zombie.vehicles.VehiclePart> map = new HashMap<>();
      String[] other = {"ModRack", "tirefrontleft", "Battery2", "", " "};
      for (int round = 0; round < 200; round++) {
         parts.clear();
         map.clear();
         for (int i = r.nextInt(60); i > 0; i--) {
            String name = r.nextInt(4) == 0 ? other[r.nextInt(other.length)] : ids[r.nextInt(ids.length)].toString();
            var part = part(new String(name));
            parts.add(part);
            if (!name.isBlank()) {
               map.putIfAbsent(name, part);
            }
         }
         for (var id : ids) {
            Check.check(parts.getPartByPartId(id) == map.get(id.toString()) && parts.getPartById(id.toString()) == map.get(id.toString()), "part " + id);
         }
         for (String name : other) {
            Check.check(parts.getPartById(name) == map.get(name), "part " + name);
         }
         Check.check(parts.getPartById(null) == null && parts.getPartByPartId(null) == null, "no name");
      }

      Method fns = zombie.vehicles.VehicleParts.class.getDeclaredMethod("pzoptFns", int.class, zombie.vehicles.VehiclePart.class);
      fns.setAccessible(true);
      parts.clear();
      var one = part("Tire", "update");
      var two = part("Engine", "checkEngine", "update");
      var none = part("Seat");
      for (var p : new zombie.vehicles.VehiclePart[] {one, two, none}) {
         parts.add(p);
      }
      for (int round = 0; round < 3; round++) {
         Check.check(fns.invoke(parts, 0, one).toString().contains("update=Test.update, checkEngine=null"), "functions of one");
         Check.check(fns.invoke(parts, 1, two).toString().contains("update=Test.update, checkEngine=Test.checkEngine"), "functions of two");
         Check.check(fns.invoke(parts, 2, none).toString().contains("update=null, checkEngine=null"), "functions of none");
         Check.check(fns.invoke(parts, 0, two).toString().contains("checkEngine=Test.checkEngine"), "another part at the same place");
      }
   }

   private static void arrayCopies() {
      Random r = new Random(5);
      int threw = 0, fine = 0;
      for (int c = 0; c < 200000; c++) {
         int nf = r.nextInt(6), nt = r.nextInt(6), s = r.nextInt(9) - 2, e = r.nextInt(9) - 2;
         float[] from = new float[nf], a = new float[nt], b = new float[nt];
         int[] fi = new int[nf], ai = new int[nt], bi = new int[nt];
         String[] fo = new String[nf], ao = new String[nt], bo = new String[nt];
         for (int i = 0; i < nf; i++) {
            from[i] = i + 1;
            fi[i] = i + 1;
            fo[i] = "" + i;
         }
         Class<?> want = null, got = null, goti = null, goto_ = null;
         try {
            for (int i = s; i < e; i++) {
               b[i] = from[i];
               bi[i] = fi[i];
               bo[i] = fo[i];
            }
         } catch (RuntimeException x) {
            want = x.getClass();
         }
         try {
            Check.check(PZArrayUtil.arrayCopy(a, from, s, e) == a, "returns the target");
         } catch (RuntimeException x) {
            got = x.getClass();
         }
         try {
            PZArrayUtil.arrayCopy(ai, fi, s, e);
         } catch (RuntimeException x) {
            goti = x.getClass();
         }
         try {
            PZArrayUtil.arrayCopy(ao, fo, s, e);
         } catch (RuntimeException x) {
            goto_ = x.getClass();
         }
         Check.check(want == got && want == goti && want == goto_, "same error, " + nf + " " + nt + " " + s + " " + e + ": " + want + " " + got + " " + goti + " " + goto_);
         Check.check(Arrays.equals(a, b) && Arrays.equals(ai, bi) && Arrays.equals(ao, bo), "same elements written, " + nf + " " + nt + " " + s + " " + e);
         if (want == null) fine++;
         else threw++;
      }
      Check.check(fine > 10000 && threw > 10000, "both cases: " + fine + " / " + threw);
      int[] self = {1, 2, 3, 4};
      Check.check(PZArrayUtil.arrayCopy(self, self, 0, 4) == self && self[3] == 4, "onto itself");
   }

   private static void blanks() throws Exception {
      Method m = Class.forName("zombie.characters.action.ActionStateContainer").getDeclaredMethod("pzoptBlank", String.class);
      m.setAccessible(true);
      String[] fixed = {null, "", " ", "\t", "\n x", " idle", "idle", "\u00a0", "\u2003", "\u2003a", "\u007f", "\u0085", "\u001f", "\u3000", "a ", "\u00e9t"};
      for (String s : fixed) Check.check((boolean)m.invoke(null, s) == StringUtils.isNullOrWhitespace(s), "blank: " + s);
      for (int c = 0; c < 65536; c++) {
         String s = String.valueOf((char)c);
         Check.check((boolean)m.invoke(null, s) == StringUtils.isNullOrWhitespace(s), "blank: char " + c);
      }
   }

   private static void bones() {
      Random r = new Random(9);
      for (int c = 0; c < 200; c++) {
         int n = 1 + r.nextInt(70);
         List<org.lwjgl.util.vector.Matrix4f> m = new ArrayList<>();
         List<Integer> parents = new ArrayList<>();
         HashMap<String, Integer> names = new HashMap<>();
         for (int i = 0; i < n; i++) {
            m.add(new org.lwjgl.util.vector.Matrix4f());
            parents.add(i == 0 ? -1 : r.nextInt(i));
            names.put("bone" + i, i);
         }
         SkinningData data = new SkinningData(new HashMap<>(), m, m, m, parents, names);
         int[][] order = BoneMaps.order(data);
         Check.check(order != null && order[0].length == n, "an order for " + n + " bones");
         for (int i = 1; i < n; i++) {
            SkinningBone bone = data.getBoneAt(i);
            Check.check(order[0][i] == bone.index && order[1][i] == bone.parent.index && order[1][i] < i, "bone " + i);
         }
      }
   }

   /** The quads' corners in float against the shader's product in double, in pixels at 1,920 to a unit. */
   private static void corners() {
      Matrix4f m = new Matrix4f().scaling(1.0F);
      m.rotate((float)(Math.PI / 6), 1.0F, 0.0F, 0.0F).rotate((float)(Math.PI * 3.0 / 4.0), 0.0F, 1.0F, 0.0F);
      Random r = new Random(3);
      Vector3f p = new Vector3f();
      double most = 0.0;
      for (int c = 0; c < 1000000; c++) {
         Matrix4f at = new Matrix4f(m);
         at.translateLocal(r.nextFloat() * 4.0F - 2.0F, r.nextFloat() * 4.0F - 2.0F, 0.0F);
         float x = r.nextFloat() * 8.0F - 4.0F, z = r.nextFloat() * 8.0F - 4.0F;
         at.transformPosition(x, 0.0F, z, p);
         most = Math.max(most, FBORenderShadows.pzoptOff(at, x, z, p));
      }
      System.out.println("LoopRoundThreeTest: shadow corners, largest difference " + most + " px");
      Check.check(most > 0.0 && most < 0.01, "corners within a hundredth of a pixel: " + most);
   }

   private static void waterTiles() {
      for (String sheet : new String[] {"blends_natural_02", "blends_natural_01", "blends_natural_02b", "x"}) {
         for (String end : new String[] {"", "_", "0", "_0", "_01", "_00", "_x3", "_113", "x12", "_012"}) tile(sheet + end);
         for (int i = 0; i < 300; i++) {
            tile(sheet + "_" + i);
            tile(sheet + i);
            tile(sheet + "_a_" + i);
         }
      }
   }

   private static void tile(String s) {
      boolean stock = false;
      for (int i = 0; i <= 12; i++) stock |= s.endsWith("_" + i);
      Check.check(IsoWaterGeometry.pzoptHides(s) == (stock && s.startsWith("blends_natural_02")), "water tile " + s);
   }

   @SuppressWarnings("unchecked")
   private static void fences() throws Exception {
      Random r = new Random(4);
      Constructor<?> make = BentFences.Entry.class.getDeclaredConstructor();
      make.setAccessible(true);
      Field stages = field(BentFences.Entry.class, "stages"), of = field(BentFences.Entry.class, "pzoptStageOf");
      Method build = BentFences.Entry.class.getDeclaredMethod("pzoptStages");
      build.setAccessible(true);
      for (int c = 0; c < 2000; c++) {
         Object entry = make.newInstance();
         HashMap<Integer, ArrayList<String>> map = (HashMap<Integer, ArrayList<String>>)stages.get(entry);
         boolean gap = c % 10 == 0;
         for (int i = 0; i < 4; i++) {
            ArrayList<String> tiles = new ArrayList<>();
            for (int k = 0; k < 4; k++) tiles.add("fence_" + r.nextInt(20));
            map.put(gap && i == 3 ? 7 : i, tiles);
         }
         build.invoke(entry);
         HashMap<String, Integer> made = (HashMap<String, Integer>)of.get(entry);
         Check.check((made == null) == gap, "a gap leaves the game's walk");
         for (int n = 0; !gap && n < 22; n++) {
            int stock = -1;
            for (int i = 0; stock < 0 && i < map.size(); i++) if (map.get(i).contains("fence_" + n)) stock = i;
            Check.check(stock == made.getOrDefault("fence_" + n, -1), "stage of fence_" + n);
         }
      }
   }

   private static void hair() throws Exception {
      Random r = new Random(6);
      HairOutfitDefinitions h = HairOutfitDefinitions.instance;
      h.dirty = false;
      Method of = HairOutfitDefinitions.class.getDeclaredMethod("pzoptFor", String.class);
      of.setAccessible(true);
      for (int c = 0; c < 400; c++) {
         h.outfitDefinition.add(new HairOutfitDefinitions.HaircutOutfitDefinition("outfit" + r.nextInt(30), null, null, null, null, null));
         h.haircutDefinition.add(new HairOutfitDefinitions.HaircutDefinition("style" + r.nextInt(30), 0, new ArrayList<>(List.of("outfit" + r.nextInt(30)))));
         for (int k = 0; k < 10; k++) {
            String outfit = k == 0 ? null : "outfit" + r.nextInt(32), style = k == 1 ? null : "style" + r.nextInt(32);
            ArrayList<Object> stock = new ArrayList<>();
            for (HairOutfitDefinitions.HaircutOutfitDefinition d : h.outfitDefinition) if (d.outfit.equals(outfit)) stock.add(d);
            Check.check(stock.equals(of.invoke(null, outfit)), "definitions of " + outfit);
            boolean others = false;
            for (HairOutfitDefinitions.HaircutDefinition d : h.haircutDefinition) others |= d.hairStyle.equals(style) && !d.onlyFor.contains(outfit);
            boolean any = h.haircutDefinition.stream().anyMatch(d -> d.hairStyle.equals(style));
            if (outfit != null && (others && !allowedFirst(h, style, outfit) || !any)) { // the others ask the world's age
               Check.check(h.isHaircutValid(outfit, style) == !others, "style " + style + " for " + outfit);
            }
         }
      }
      h.haircutDefinition.clear();
      h.outfitDefinition.clear();
      h.dirty = true;
   }

   private static boolean allowedFirst(HairOutfitDefinitions h, String style, String outfit) {
      for (HairOutfitDefinitions.HaircutDefinition d : h.haircutDefinition) if (d.hairStyle.equals(style)) return d.onlyFor.contains(outfit);
      return false;
   }

   private static void styles() {
      ArrayList<HairStyle> a = new ArrayList<>(), b = new ArrayList<>();
      Random r = new Random(8);
      for (int c = 0; c < 300; c++) {
         ArrayList<HairStyle> list = r.nextBoolean() ? a : b;
         HairStyle s = new HairStyle();
         s.name = r.nextInt(12) == 0 ? "Bald" : "Style" + r.nextInt(60);
         list.add(s);
         for (int k = 0; k < 20; k++) {
            String name = k == 0 ? "" : k == 1 ? "bald" : k % 2 == 0 ? "STYLE" + r.nextInt(70) : "Style" + r.nextInt(70);
            ArrayList<HairStyle> asked = r.nextBoolean() ? a : b;
            HairStyle stock = null;
            for (HairStyle x : asked) {
               if (x.name.equalsIgnoreCase(name) || "".equals(name) && x.name.equalsIgnoreCase("bald")) {
                  stock = x;
                  break;
               }
            }
            Check.check(StyleNames.find(asked, name) == stock, "hair style " + name);
         }
      }
   }

   private static void names() {
      NameIndex x = new NameIndex(new String[] {"a", "b", "c"}, 7);
      String b = "b";
      for (int i = 0; i < 3; i++) {
         Check.check(x.of(b) == 1 && x.of(b) == 1 && x.of(new String("c")) == 2 && x.of("z") == 7 && x.of("z") == 7 && x.of(null) == 7 && x.of("a") == 0, "names");
      }
   }

   private static void trees() throws Exception {
      NatureTrees t = new NatureTrees();
      Method of = NatureTrees.class.getDeclaredMethod("pzoptTree", String.class);
      of.setAccessible(true);
      Object[] kinds = (Object[])field(NatureTrees.class, "trees").get(t);
      ArrayList<String[]> sheets = new ArrayList<>();
      for (Object k : kinds) {
         String[] s = new String[4];
         int i = 0;
         for (String f : new String[] {"tilesetName", "jumboTilesetName", "jumboXLTilesetName", "jumboXXLTilesetName"}) s[i++] = (String)field(k.getClass(), f).get(k);
         sheets.add(s);
      }
      ArrayList<String> ask = new ArrayList<>(List.of("", "e_", "walls_exterior_01_3", "e_newgrass_1_4", "e_riverbirch_"));
      for (String[] s : sheets) for (String n : s) ask.addAll(List.of(n, n + "_3", n + "2_1", "x" + n, n.substring(1)));
      for (int twice = 0; twice < 2; twice++) {
         for (String n : ask) {
            int stock = 0;
            while (stock < kinds.length && Arrays.stream(sheets.get(stock)).noneMatch(n::startsWith)) stock++;
            Check.check((int)of.invoke(t, n) == stock, "tree kind of " + n);
         }
      }
   }

   private static void line() {
      Random r = new Random(12);
      for (int c = 0; c < 3000; c++) {
         AnimalZone z = new AnimalZone();
         z.geometryType = ZoneGeometryType.Polyline;
         int n = r.nextInt(12);
         for (int i = 0; i < n * 2; i++) z.points.add(r.nextInt(c % 3 == 0 ? 4 : 300)); // points on one another: pieces of no length
         for (int k = 0; k < 20; k++) {
            if (k == 10) {
               z.points.add(r.nextInt(300));
               z.points.add(r.nextInt(300));
            }
            z.getClosestPointOnPolyline(r.nextFloat() * 300.0F, r.nextFloat() * 300.0F, new Vector2f(1.0F, 2.0F));
         }
      }
   }

   @SuppressWarnings("unchecked")
   private static void children() throws Exception {
      Random r = new Random(13);
      UIElement top = new UIElement();
      Method raise = UIElement.class.getDeclaredMethod("addBringToTop", UIElement.class);
      raise.setAccessible(true);
      ArrayList<UIElement> want = new ArrayList<>();
      for (int i = 0; i < 12; i++) {
         UIElement child = new UIElement();
         top.getControls().add(child);
         want.add(child);
      }
      for (int c = 0; c < 2000; c++) {
         ArrayList<UIElement> front = new ArrayList<>();
         for (int k = r.nextInt(4) - 1; k > 0; k--) {
            UIElement child = want.get(r.nextInt(want.size()));
            raise.invoke(top, child);
            if (!front.contains(child)) front.add(child);
         }
         ArrayList<UIElement> order = new ArrayList<>();
         for (UIElement e : want) if (!front.contains(e)) order.add(e);
         for (UIElement e : want) if (front.contains(e)) order.add(e);
         want = order;
         top.update();
         Check.check(new ArrayList<>(top.getControls()).equals(want), "children in order, round " + c);
      }
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }
}
