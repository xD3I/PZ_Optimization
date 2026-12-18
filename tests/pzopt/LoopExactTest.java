package pzopt;

import java.util.Set;
import java.util.TreeSet;

/**
 * loops=exact (2026-12-18, the PZ OPTIMIZATION screen's "Exact only"): the alias names the 240 exact items, every one a known item,
 * and "all" adds exactly the five left out (the approximate X5, G17, E8 and the unreached G13, G15).
 */
public final class LoopExactTest {
   public static void main(String[] args) {
      long[] exact = LoopAb.parse("exact");
      long[] all = LoopAb.parse("all");
      Set<String> e = Set.of(LoopAb.names(exact).split(","));
      Check.check(e.size() == 240, "exact holds 240 items, not " + e.size());
      Check.check(LoopAb.EXACT.split(",").length == 240, "every EXACT id is a known item (an unknown one is dropped)");
      Check.check(LoopAb.names(LoopAb.parse("EXACT")).equals(LoopAb.names(exact)), "the alias ignores case");
      Set<String> rest = new TreeSet<>(Set.of(LoopAb.names(all).split(",")));
      rest.removeAll(e);
      Check.check(rest.equals(new TreeSet<>(Set.of("E8", "G13", "G15", "G17", "X5"))), "all minus exact: " + rest);
      Check.check(LoopAb.names(LoopAb.parse("exact,X5")).split(",").length == 241, "exact combines with a list");
      System.out.println("LoopExactTest OK: exact = " + e.size() + " items, all adds " + rest);
   }
}
