package lb;
import java.lang.reflect.*;
import java.util.*;
import org.openjdk.jmh.annotations.*;
/** Smoke check: runs every @Benchmark method of every class once per parameter value, compares the @Same groups. */
public class Check {
    static final String[] ALL = {"Trav","TravPoly","Calls","Body","Cold","FindLin","FindConst","Rem","RemOne","Sorts","Agg","Spatial","Grid","Rec","Flood","Str","Num","NumN","Look","Vec","Huge","Extra"};
    public static void main(String[] a) throws Exception {
        int bad = 0, n = 0;
        for (String c : a.length > 0 ? a : ALL) {
            Class<?> k = Class.forName("lb." + c);
            List<Field> ps = new ArrayList<>(); List<String[]> vs = new ArrayList<>();
            for (Field f : k.getFields()) { Param p = f.getAnnotation(Param.class); if (p != null) { ps.add(f); vs.add(p.value()); } }
            int combos = 1; for (String[] v : vs) combos *= v.length;
            for (int q = 0; q < combos; q++) {
                Object o = k.getDeclaredConstructor().newInstance(); int r = q; StringBuilder sb = new StringBuilder();
                for (int i = 0; i < ps.size(); i++) { String v = vs.get(i)[r % vs.get(i).length]; r /= vs.get(i).length; Field f = ps.get(i); if (f.getType() == int.class) f.setInt(o, Integer.parseInt(v)); else f.set(o, v); sb.append(f.getName()).append('=').append(v).append(' '); }
                for (Method m : k.getMethods()) if (m.isAnnotationPresent(Setup.class)) m.invoke(o);
                Map<String, Object> g = new HashMap<>(); Map<String, String> who = new HashMap<>();
                for (Method m : k.getMethods()) if (m.isAnnotationPresent(Benchmark.class)) {
                    n++; Object v;
                    for (Method s : k.getMethods()) if (s.getName().equals("reset")) s.invoke(o);
                    try { v = m.invoke(o); } catch (InvocationTargetException e) { System.out.println("THROW " + c + "." + m.getName() + " " + sb + e.getCause()); bad++; continue; }
                    Same s = m.getAnnotation(Same.class); if (s == null) continue;
                    if (v instanceof Number x && !(v instanceof Float) && !(v instanceof Double)) v = x.longValue();
                    if (g.containsKey(s.value())) { if (!g.get(s.value()).equals(v)) { System.out.println("DIFF " + c + " " + sb + m.getName() + "=" + v + " vs " + who.get(s.value()) + "=" + g.get(s.value())); bad++; } }
                    else { g.put(s.value(), v); who.put(s.value(), m.getName()); }
                }
            }
        }
        System.out.println("checked " + n + " calls, bad " + bad);
    }
}
