package pzopt;

import java.util.Set;
import java.util.TreeSet;

/**
 * loops=exact (2026-12-18, the PZ OPTIMIZATION screen's "Exact only"): the alias names the 239 exact items, every one a known item,
 * and "all" adds exactly the six left out (L59, which needs 42.22's ArrayList squares, the approximate X5, G17, E8 and the unreached G13, G15).
 */
public final class LoopExactTest {
   public static void main(String[] args) {
      long[] exact = LoopAb.parse("exact");
      long[] all = LoopAb.parse("all");
      Set<String> e = Set.of(LoopAb.names(exact).split(","));
      Check.check(e.size() == 239, "exact holds 239 items, not " + e.size());
      Check.check(LoopAb.EXACT.split(",").length == 239, "every EXACT id is a known item (an unknown one is dropped)");
      Check.check(LoopAb.names(LoopAb.parse("EXACT")).equals(LoopAb.names(exact)), "the alias ignores case");
      Set<String> rest = new TreeSet<>(Set.of(LoopAb.names(all).split(",")));
      rest.removeAll(e);
      Check.check(rest.equals(new TreeSet<>(Set.of("E8", "G13", "G15", "G17", "L59", "X5"))), "all minus exact: " + rest);
      Check.check(LoopAb.names(LoopAb.parse("exact,X5")).split(",").length == 240, "exact combines with a list");
      System.out.println("LoopExactTest OK: exact = " + e.size() + " items, all adds " + rest);
   }
}
