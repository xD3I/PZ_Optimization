package pzpatch;

import java.io.*;
import java.util.*;

/** The bytes of a merged class as copies out of the jar's class and bytes of ours in between. */
final class Delta {
   static final int MIN = 6;
   record Op(int at, int insert, int from, int copy) { }   // insert bytes of the result at [at], then copy [copy] bytes from the stock class

   static List<Op> ops(byte[] s, byte[] r) {
      Map<Integer, int[]> idx = new HashMap<>();   // 4 bytes -> positions, the last 64 of them
      int[] next = new int[s.length]; Arrays.fill(next, -1);
      Map<Integer, Integer> head = new HashMap<>();
      for (int i = s.length - 4; i >= 0; i--) { Integer h = head.put(word(s, i), i); next[i] = h == null ? -1 : h; }
      List<Op> ops = new ArrayList<>();
      int from = 0, at = 0, expect = 0;
      while (at < r.length) {
         int best = 0, where = 0;
         if (at + 4 <= r.length) {
            int same = run(s, expect, r, at);
            if (same >= 4) { best = same + 2; where = expect; }
            Integer p = head.get(word(r, at));
            for (int i = p == null ? -1 : p, n = 0; i >= 0 && n < 4000; i = next[i], n++) { int l = run(s, i, r, at); if (l > best) { best = l; where = i; } }
            if (where == expect && same >= 4 && best == same + 2) best = same;
         }
         if (best >= MIN || best >= 4 && where == expect) { ops.add(new Op(from, at - from, where, best)); at += best; from = at; expect = where + best; }
         else { at++; expect++; }
      }
      if (from < r.length) ops.add(new Op(from, r.length - from, 0, 0));
      return ops;
   }

   private static int word(byte[] b, int i) { return b[i] << 24 | (b[i + 1] & 255) << 16 | (b[i + 2] & 255) << 8 | b[i + 3] & 255; }
   private static int run(byte[] s, int i, byte[] r, int j) { int n = 0; while (i >= 0 && i + n < s.length && j + n < r.length && s[i + n] == r[j + n]) n++; return n; }

   static byte[] write(List<Op> ops, byte[] r) throws IOException {
      ByteArrayOutputStream b = new ByteArrayOutputStream();
      int expect = 0;
      for (Op o : ops) { num(b, o.insert); b.write(r, o.at, o.insert); num(b, o.copy); if (o.copy > 0) { int d = o.from - expect; num(b, d << 1 ^ d >> 31); expect = o.from + o.copy; } }
      return b.toByteArray();
   }
   static void num(OutputStream b, int v) throws IOException { while ((v & ~127) != 0) { b.write(v & 127 | 128); v >>>= 7; } b.write(v); }
}
