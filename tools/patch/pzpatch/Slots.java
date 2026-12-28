package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.util.*;

/**
 * Our compiler puts a method's variables into other slots than the game's did, so equal code has other bytes. This gives each of our
 * variables the slot its twin has in the jar's method, where nothing else lives in it at the same time. Only slots change.
 *
 * A variable = the writes that reach a common read. What enters the method (this, parameters) keeps its slot.
 * same() proves the outcome: every read sees exactly the writes it saw before.
 */
final class Slots {
   final List<CodeElement> code = new ArrayList<>();
   private final int n, width;
   private final int[] slot, size, web;     // per element: its slot or -1; 1 or 2; the variable
   private final boolean[] read, write;
   private final int[][] next;
   private BitSet[] in;                     // definitions that reach an element: element index, or n + slot for what enters the method

   Slots(CodeModel c) {
      c.forEach(this.code::add);
      this.n = this.code.size();
      this.slot = new int[n]; this.size = new int[n]; this.web = new int[n]; this.read = new boolean[n]; this.write = new boolean[n]; this.next = new int[n][];
      Map<Label, Integer> at = new HashMap<>();
      for (int i = 0; i < n; i++) if (this.code.get(i) instanceof LabelTarget l) at.put(l.label(), i);
      List<int[]> handlers = new ArrayList<>();
      int max = 0;
      for (int i = 0; i < n; i++) {
         CodeElement e = this.code.get(i);
         this.slot[i] = -1; this.size[i] = 1;
         List<Integer> to = new ArrayList<>();
         boolean falls = true;
         switch (e) {
            case LoadInstruction l -> { slot[i] = l.slot(); size[i] = l.typeKind().slotSize(); read[i] = true; }
            case StoreInstruction l -> { slot[i] = l.slot(); size[i] = l.typeKind().slotSize(); write[i] = true; }
            case IncrementInstruction l -> { slot[i] = l.slot(); read[i] = write[i] = true; }
            case BranchInstruction b -> { to.add(at.get(b.target())); falls = b.opcode() != Opcode.GOTO && b.opcode() != Opcode.GOTO_W; }
            case TableSwitchInstruction s -> { to.add(at.get(s.defaultTarget())); s.cases().forEach(k -> to.add(at.get(k.target()))); falls = false; }
            case LookupSwitchInstruction s -> { to.add(at.get(s.defaultTarget())); s.cases().forEach(k -> to.add(at.get(k.target()))); falls = false; }
            case ReturnInstruction r -> falls = false;
            case ThrowInstruction r -> falls = false;
            case ExceptionCatch x -> handlers.add(new int[]{at.get(x.tryStart()), at.get(x.tryEnd()), at.get(x.handler())});
            case DiscontinuedInstruction d -> throw new IllegalStateException("jsr / ret");
            default -> { }
         }
         if (falls && i + 1 < n) to.add(i + 1);
         this.next[i] = to.stream().mapToInt(x -> x).toArray();
         if (slot[i] >= 0) max = Math.max(max, slot[i] + size[i]);
      }
      this.width = max;
      this.handlers = handlers;
      reach();
   }
   private final List<int[]> handlers;

   /** Forward: the writes that reach each element. A handler sees what held before and after every element of its range. */
   private void reach() {
      BitSet[] of = new BitSet[width];   // every definition that touches a slot
      for (int s = 0; s < width; s++) { of[s] = new BitSet(); of[s].set(n + s); }
      for (int i = 0; i < n; i++) if (write[i]) for (int s = 0; s < size[i]; s++) of[slot[i] + s].set(i);
      this.in = new BitSet[n];
      if (n == 0) return;
      in[0] = new BitSet(); in[0].set(n, n + width);
      ArrayDeque<Integer> work = new ArrayDeque<>(List.of(0)); BitSet queued = new BitSet(); queued.set(0);
      while (!work.isEmpty()) {
         int i = work.poll(); queued.clear(i);
         BitSet out = in[i];
         if (write[i]) { out = (BitSet)in[i].clone(); for (int s = 0; s < size[i]; s++) out.andNot(of[slot[i] + s]); out.set(i); }
         for (int t : next[i]) flow(out, t, work, queued);
         for (int[] h : handlers) if (i >= h[0] && i < h[1]) { flow(in[i], h[2], work, queued); if (out != in[i]) flow(out, h[2], work, queued); }
      }
   }
   private void flow(BitSet out, int t, ArrayDeque<Integer> work, BitSet queued) {
      if (in[t] == null) in[t] = (BitSet)out.clone();
      else { int c = in[t].cardinality(); in[t].or(out); if (in[t].cardinality() == c) return; }
      if (!queued.get(t)) { queued.set(t); work.add(t); }
   }

   /** The writes a read at [i] can see. */
   private BitSet seen(int i) {
      BitSet r = new BitSet();
      if (in[i] == null) return r;
      for (int d = in[i].nextSetBit(0); d >= 0; d = in[i].nextSetBit(d + 1)) {
         int s = d >= n ? d - n : slot[d], w = d >= n ? 1 : size[d];
         if (s < slot[i] + size[i] && slot[i] < s + w) r.set(d);
      }
      return r;
   }

   private int[] up;
   private int root(int x) { while (up[x] != x) x = up[x] = up[up[x]]; return x; }

   /** New slot of every element, or null: nothing to gain. [twin]: element -> the slot its equal has in the jar's method, or -1. */
   int[] assign(int[] twin, int params) {
      up = new int[n + width]; for (int i = 0; i < up.length; i++) up[i] = i;
      BitSet[] sees = new BitSet[n];
      for (int i = 0; i < n; i++) if (read[i]) {
         sees[i] = seen(i);
         int first = sees[i].nextSetBit(0);
         if (first < 0) { if (in[i] == null) continue; throw new IllegalStateException("a read of nothing"); }
         for (int d = first; d >= 0; d = sees[i].nextSetBit(d + 1)) up[root(d)] = root(first);
         if (write[i]) up[root(i)] = root(first);
      }
      int[] of = new int[n];
      for (int i = 0; i < n; i++) of[i] = slot[i] < 0 || in[i] == null ? -1 : read[i] ? root(sees[i].nextSetBit(0)) : root(i);
      // live variables, backwards
      BitSet[] live = new BitSet[n];   // live before the element
      for (int i = 0; i < n; i++) live[i] = new BitSet();
      for (boolean more = true; more; ) {
         more = false;
         for (int i = n - 1; i >= 0; i--) {
            if (in[i] == null) continue;
            BitSet l = after(i, live);
            if (of[i] >= 0) { if (write[i] && !read[i]) l.clear(of[i]); if (read[i]) l.set(of[i]); }
            for (int[] h : handlers) if (i >= h[0] && i < h[1]) l.or(live[h[2]]);
            if (!l.equals(live[i])) { live[i] = l; more = true; }
         }
      }
      Map<Integer, BitSet> clash = new HashMap<>(); Map<Integer, Integer> wide = new HashMap<>(), old = new HashMap<>();
      Map<Integer, Map<Integer, Integer>> votes = new HashMap<>();
      for (int i = 0; i < n; i++) {
         if (of[i] < 0) continue;
         wide.merge(of[i], size[i], Math::max); old.putIfAbsent(of[i], slot[i]);
         if (old.get(of[i]) != slot[i]) throw new IllegalStateException("one variable in two slots");
         if (twin[i] >= 0) votes.computeIfAbsent(of[i], k -> new HashMap<>()).merge(twin[i], 1, Integer::sum);
         if (write[i]) { BitSet l = after(i, live); for (int[] h : handlers) if (i >= h[0] && i < h[1]) l.or(live[h[2]]); l.clear(of[i]); join(clash, of[i], l); }
      }
      BitSet enter = in.length > 0 ? (BitSet)live[0].clone() : new BitSet();
      for (int v = enter.nextSetBit(0); v >= 0; v = enter.nextSetBit(v + 1)) { BitSet l = (BitSet)enter.clone(); l.clear(v); join(clash, v, l); }
      Set<Integer> fixed = new HashSet<>();
      for (int s = 0; s < width; s++) fixed.add(root(n + s));
      Map<Integer, Integer> now = new HashMap<>();
      List<Integer> vars = new ArrayList<>(wide.keySet());
      for (int v : vars) if (fixed.contains(v)) now.put(v, old.get(v));
      Comparator<Integer> most = Comparator.comparingInt(v -> -votes.getOrDefault(v, Map.of()).values().stream().mapToInt(x -> x).max().orElse(0));
      vars.sort(most.thenComparing(old::get).thenComparing(v -> v));
      for (int v : vars) if (!now.containsKey(v)) {
         List<Integer> want = new ArrayList<>(votes.getOrDefault(v, Map.of()).entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).map(Map.Entry::getKey).toList());
         want.add(old.get(v));
         for (int s = params; s < width + 2 * vars.size() + 2; s++) want.add(s);
         for (int s : want) if (free(v, s, now, clash, wide)) { now.put(v, s); break; }
      }
      int[] r = new int[n];
      for (int i = 0; i < n; i++) r[i] = of[i] < 0 ? slot[i] : now.get(of[i]);
      return r;
   }
   private BitSet after(int i, BitSet[] live) { BitSet l = new BitSet(); for (int t : next[i]) l.or(live[t]); return l; }
   private static void join(Map<Integer, BitSet> clash, int v, BitSet with) {
      clash.computeIfAbsent(v, k -> new BitSet()).or(with);
      for (int o = with.nextSetBit(0); o >= 0; o = with.nextSetBit(o + 1)) clash.computeIfAbsent(o, k -> new BitSet()).set(v);
   }
   private static boolean free(int v, int s, Map<Integer, Integer> now, Map<Integer, BitSet> clash, Map<Integer, Integer> wide) {
      BitSet c = clash.get(v);
      if (c != null) for (int o = c.nextSetBit(0); o >= 0; o = c.nextSetBit(o + 1)) { Integer t = now.get(o); if (t != null && s < t + wide.getOrDefault(o, 1) && t < s + wide.get(v)) return false; }
      return true;
   }

   static CodeElement moved(CodeElement e, int s) {
      return switch (e) {
         case LoadInstruction l when l.slot() != s -> LoadInstruction.of(l.typeKind(), s);
         case StoreInstruction l when l.slot() != s -> StoreInstruction.of(l.typeKind(), s);
         case IncrementInstruction l when l.slot() != s -> IncrementInstruction.of(s, l.constant());
         default -> e;
      };
   }

   /** Do [a] and [b], the same instructions one for one, hand every read the same writes? */
   static boolean same(Slots a, Slots b) {
      List<Integer> ia = a.insns(), ib = b.insns();
      if (ia.size() != ib.size()) return false;
      Map<Integer, Integer> to = new HashMap<>();
      for (int i = 0; i < ia.size(); i++) to.put(ia.get(i), ib.get(i));
      for (int i = 0; i < ia.size(); i++) {
         int x = ia.get(i), y = ib.get(i);
         if (!Carried.norm((Instruction)a.code.get(x)).equals(Carried.norm((Instruction)b.code.get(y)))) return false;
         if (!a.read[x] || a.in[x] == null) continue;
         BitSet p = a.seen(x), q = b.seen(y), m = new BitSet();
         for (int d = p.nextSetBit(0); d >= 0; d = p.nextSetBit(d + 1)) m.set(d >= a.n ? b.n + d - a.n : to.get(d));
         if (!m.equals(q)) return false;
      }
      return true;
   }
   private List<Integer> insns() { List<Integer> l = new ArrayList<>(); for (int i = 0; i < n; i++) if (code.get(i) instanceof Instruction && in[i] != null) l.add(i); return l; }

   /** [ours] with the jar's slots where that is possible; the elements to write. */
   static List<CodeElement> like(MethodModel ours, CodeModel stock) {
      Slots o = new Slots(ours.code().get());
      int[] twin = new int[o.n]; Arrays.fill(twin, -1);
      List<Integer> oi = new ArrayList<>(); List<String> on = new ArrayList<>(), sn = new ArrayList<>(); List<Integer> ss = new ArrayList<>();
      for (int i = 0; i < o.n; i++) if (o.code.get(i) instanceof Instruction x) { oi.add(i); on.add(Carried.norm(x)); }
      for (CodeElement e : stock) if (e instanceof Instruction x) { sn.add(Carried.norm(x)); ss.add(x instanceof LoadInstruction l ? l.slot() : x instanceof StoreInstruction l ? l.slot() : x instanceof IncrementInstruction l ? l.slot() : -1); }
      for (int[] p : align(on, sn)) twin[oi.get(p[0])] = ss.get(p[1]);
      int params = (ours.flags().flagsMask() & ClassFile.ACC_STATIC) != 0 ? 0 : 1;
      for (var t : ours.methodTypeSymbol().parameterList()) params += TypeKind.from(t).slotSize();
      int[] s = o.assign(twin, params);
      List<CodeElement> r = new ArrayList<>();
      for (int i = 0; i < o.n; i++) r.add(o.slot[i] < 0 ? o.code.get(i) : moved(o.code.get(i), s[i]));
      return r;
   }

   /** The longest common sequence; for very long pairs only the common start and end. */
   static List<int[]> align(List<String> a, List<String> b) {
      int lo = 0, x = a.size(), y = b.size();
      List<int[]> r = new ArrayList<>();
      while (lo < x && lo < y && a.get(lo).equals(b.get(lo))) { r.add(new int[]{lo, lo}); lo++; }
      while (x > lo && y > lo && a.get(x - 1).equals(b.get(y - 1))) { x--; y--; r.add(new int[]{x, y}); }
      int n = x - lo, m = y - lo;
      if (n == 0 || m == 0 || (long)n * m > 400_000_000L) return r;
      Map<String, Integer> id = new HashMap<>(); int[] p = new int[n], q = new int[m];
      for (int i = 0; i < n; i++) { p[i] = id.computeIfAbsent(a.get(lo + i), k -> id.size()); }
      for (int i = 0; i < m; i++) { q[i] = id.computeIfAbsent(b.get(lo + i), k -> id.size()); }
      byte[][] way = new byte[n + 1][m + 1]; int[] row = new int[m + 1], old = new int[m + 1];
      for (int i = n - 1; i >= 0; i--) {
         int[] t = old; old = row; row = t; row[m] = 0;
         for (int j = m - 1; j >= 0; j--) {
            if (p[i] == q[j] && old[j + 1] + 1 >= Math.max(old[j], row[j + 1])) { row[j] = old[j + 1] + 1; way[i][j] = 1; }
            else if (old[j] >= row[j + 1]) { row[j] = old[j]; way[i][j] = 2; } else { row[j] = row[j + 1]; way[i][j] = 3; }
         }
      }
      for (int i = 0, j = 0; i < n && j < m; ) switch (way[i][j]) { case 1 -> r.add(new int[]{lo + i++, lo + j++}); case 2 -> i++; default -> j++; }
      return r;
   }
}
