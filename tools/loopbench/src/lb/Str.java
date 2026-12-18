package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Strings in loops: building, and dispatch on a name among "n" names (8 / 32, query uniformly random, 1 in 5 unknown). */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Str {
    @Param({"8", "32"}) public int n;
    static final String[] NAMES = {"Weight", "Type", "DisplayName", "Icon", "MinDamage", "MaxDamage", "ConditionMax", "SwingSound", "HitSound", "DoorDamage", "TreeDamage", "Categories", "MaxRange", "MinRange", "AttachmentType", "Tooltip", "Tags", "WorldStaticModel", "StaticModel", "UseDelta", "Alcoholic", "Poison", "HungerChange", "ThirstChange", "BodyLocation", "ClothingItem", "Insulation", "WindResist", "FabricType", "RunSpeed", "StompPower", "BloodLocation"};
    enum E { A, B, C, D, E, F, G, H }
    String[] q = new String[1024], qi = new String[1024]; int k; String[] parts; StringBuilder sb = new StringBuilder(); HashMap<String, Integer> exact = new HashMap<>(), lower = new HashMap<>(); TreeMap<String, Integer> ci = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); String csv; ArrayList<String> out = new ArrayList<>(); E[] eq = new E[1024]; EnumMap<E, Integer> em = new EnumMap<>(E.class); HashMap<E, Integer> ehm = new HashMap<>(); int[] eArr = new int[8];
    @Setup public void setup() { Random r = new Random(1); parts = new String[n]; for (int i = 0; i < n; i++) { parts[i] = NAMES[i]; exact.put(NAMES[i], i); lower.put(NAMES[i].toLowerCase(Locale.ROOT), i); ci.put(NAMES[i], i); } for (int i = 0; i < 1024; i++) { String s = r.nextInt(5) == 0 ? "Unknown" + r.nextInt(9) : NAMES[r.nextInt(n)]; q[i] = new String(s); qi[i] = s.intern(); eq[i] = E.values()[r.nextInt(8)]; } csv = String.join(";", parts); for (E e : E.values()) { em.put(e, e.ordinal()); ehm.put(e, e.ordinal()); eArr[e.ordinal()] = e.ordinal(); } }
    int nx() { return k = (k + 1) & 1023; } public void reset() { k = 0; }
    @Benchmark @Same("b") public String build_plusEquals() { String s = ""; for (String p : parts) s += p + ","; return s; }
    @Benchmark @Same("b") public String build_newBuilder() { StringBuilder b = new StringBuilder(); for (String p : parts) b.append(p).append(','); return b.toString(); }
    @Benchmark @Same("b") public String build_newBuilderPresized() { StringBuilder b = new StringBuilder(n * 16); for (String p : parts) b.append(p).append(','); return b.toString(); }
    @Benchmark @Same("b") public String build_reusedBuilder() { StringBuilder b = sb; b.setLength(0); for (String p : parts) b.append(p).append(','); return b.toString(); }
    @Benchmark @Same("b") public String build_builderConcatInside() { StringBuilder b = new StringBuilder(); for (String p : parts) b.append(p + ","); return b.toString(); }
    @Benchmark @Same("b") public String build_joining() { return String.join(",", parts) + ","; }
    @Benchmark @Same("fm") public String one_format() { return String.format("%s:%d", q[nx()], k); }
    @Benchmark @Same("fm") public String one_concat() { return q[nx()] + ":" + k; }
    @Benchmark @Same("s") public int name_equalsIgnoreCaseChain() { String s = q[nx()]; for (int i = 0; i < n; i++) if (NAMES[i].equalsIgnoreCase(s)) return i; return -1; }
    @Benchmark @Same("s") public int name_equalsChain() { String s = q[nx()]; for (int i = 0; i < n; i++) if (NAMES[i].equals(s)) return i; return -1; }
    @Benchmark @Same("s") public int name_internedIdentityChain() { String s = qi[nx()]; for (int i = 0; i < n; i++) if (NAMES[i] == s) return i; return -1; }
    @Benchmark @Same("s") public int name_hashMapExact() { Integer i = exact.get(q[nx()]); return i == null ? -1 : i; }
    @Benchmark @Same("s") public int name_toLowerCaseHashMap() { Integer i = lower.get(q[nx()].toLowerCase(Locale.ROOT)); return i == null ? -1 : i; }
    @Benchmark @Same("s") public int name_caseInsensitiveTreeMap() { Integer i = ci.get(q[nx()]); return i == null ? -1 : i; }
    @Benchmark @Same("s") public int name_switch() { int r = switch (q[nx()]) { case "Weight" -> 0; case "Type" -> 1; case "DisplayName" -> 2; case "Icon" -> 3; case "MinDamage" -> 4; case "MaxDamage" -> 5; case "ConditionMax" -> 6; case "SwingSound" -> 7; case "HitSound" -> 8; case "DoorDamage" -> 9; case "TreeDamage" -> 10; case "Categories" -> 11; case "MaxRange" -> 12; case "MinRange" -> 13; case "AttachmentType" -> 14; case "Tooltip" -> 15; case "Tags" -> 16; case "WorldStaticModel" -> 17; case "StaticModel" -> 18; case "UseDelta" -> 19; case "Alcoholic" -> 20; case "Poison" -> 21; case "HungerChange" -> 22; case "ThirstChange" -> 23; case "BodyLocation" -> 24; case "ClothingItem" -> 25; case "Insulation" -> 26; case "WindResist" -> 27; case "FabricType" -> 28; case "RunSpeed" -> 29; case "StompPower" -> 30; case "BloodLocation" -> 31; default -> -1; }; return r < n ? r : -1; }
    @Benchmark @Same("sp") public int split_stringSplit() { int c = 0; for (String s : csv.split(";")) c += s.length(); return c; }
    @Benchmark @Same("sp") public int split_indexOfSubstring() { int c = 0, i = 0, j; String s = csv; while ((j = s.indexOf(';', i)) >= 0) { c += s.substring(i, j).length(); i = j + 1; } return c + s.substring(i).length(); }
    @Benchmark @Same("ev") public int enum_valuesLoop() { int s = 0; for (E e : E.values()) s += eArr[e.ordinal()]; return s; }
    static final E[] EV = E.values();
    @Benchmark @Same("ev") public int enum_cachedValuesLoop() { int s = 0; for (E e : EV) s += eArr[e.ordinal()]; return s; }
    @Benchmark @Same("eg") public int enum_enumMapGet() { return em.get(eq[nx()]); }
    @Benchmark @Same("eg") public int enum_hashMapGet() { return ehm.get(eq[nx()]); }
    @Benchmark @Same("eg") public int enum_ordinalArray() { return eArr[eq[nx()].ordinal()]; }
}
