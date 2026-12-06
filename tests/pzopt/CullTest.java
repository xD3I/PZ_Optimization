package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * compositeCull (2026-12-05, pzopt.Cull): the entry parser, the cycle index, the mask atlas layout, and the composite / mask /
 * census programs linking on the real driver headless (/tmp/glslcheck; text checks only without it).
 */
public class CullTest {
   public static void main(String[] args) throws Exception {
      Cull.Entry e = Cull.parse("cells+rev+consz");
      Check.check(e != null && e.flags == (Cull.F_CELLS | Cull.F_REV | Cull.F_CONSZ), "cells+rev+consz parses");
      Check.check(Cull.parse("plain").flags == 0, "plain is the bare drawer");
      Check.check(Cull.parse("cells+rows") == null, "cells and rows exclude each other");
      Check.check(Cull.parse("stock+cells") == null, "stock stands alone");
      Check.check(Cull.parse("bogus") == null, "unknown token refused");
      Check.check(Cull.parse("blk") == null && Cull.parse("cells+blk") != null && Cull.parse("mdisc+blk") != null, "the black flag needs a mask geometry");
      Check.check(Cull.parse("cells+mdisc") == null && Cull.parse("mdisc+consz") != null, "one geometry an entry");
      Cull.Entry[] l = Cull.parseList("stock, plain ,cells+consz,");
      Check.check(l != null && l.length == 3 && l[2].slot == 2 && (l[0].flags & Cull.F_STOCK) != 0, "list parses with slots");
      Check.check(Cull.parseList("plain,nope") == null, "a bad list entry refuses the list");
      Check.check(Cull.entryIndex(0, 5, 3) == 0 && Cull.entryIndex(4, 5, 3) == 0 && Cull.entryIndex(5, 5, 3) == 1 && Cull.entryIndex(15, 5, 3) == 0,
         "entries rotate every period");
      Check.check(Cull.atlasX(Cull.ATLAS_SIDE + 1) == Cull.GRID && Cull.atlasY(Cull.ATLAS_SIDE + 1) == Cull.GRID, "atlas slot layout");
      Check.check(Cull.atlasY(Cull.MAX_IDX - 1) + Cull.GRID == Cull.ATLAS_SIDE * Cull.GRID, "the last slot fits the atlas");
      String d = Cull.defined(Cull.FRAG, Cull.defines(Cull.F_CONSZ | Cull.F_DISC));
      Check.check(d.startsWith("#version 330\n#define CONS_DEPTH\n#define VERTEX_Z\n#define DISCARD_EMPTY\n"), "defines follow the version line: " + d.substring(0, 80));
      Check.check(!Cull.ON, "off without compositeCull");
      Path check = Path.of(System.getenv().getOrDefault("GLSLCHECK", "/tmp/glslcheck"));
      if (!Files.isExecutable(check)) {
         System.out.println("CullTest ok (text only: no /tmp/glslcheck)");
         return;
      }
      int[] variants = {0, Cull.F_CELLS, Cull.F_ROWS, Cull.F_CONSZ, Cull.F_CELLS | Cull.F_CONSZ, Cull.F_ROWS | Cull.F_CONSZ, Cull.F_DISC, Cull.F_FLAT,
         Cull.F_CELLS | Cull.F_FLAT, Cull.F_PREPASS, Cull.F_CELLS | Cull.F_PREPASS | Cull.F_CONSZ, Cull.F_CELLS | Cull.F_BLACK, Cull.F_CELLS | Cull.F_BLACK | Cull.F_CONSZ | Cull.F_DISC, Cull.F_MDISC, Cull.F_MDISC | Cull.F_CONSZ, Cull.F_MDISC | Cull.F_EDISC, Cull.F_MDISC | Cull.F_BLACK, Cull.F_MDISC | Cull.F_BLACK | Cull.F_EDISC};
      for (int v : variants) {
         String[] def = Cull.defines(v);
         link(check, "composite " + v, Cull.defined(Cull.VERT, def), Cull.defined(Cull.FRAG, def));
      }
      link(check, "census", Cull.defined(Cull.VERT), Cull.CENSUS_FRAG);
      link(check, "mask A", Cull.TRI_VERT, Cull.MASK_A_FRAG);
      link(check, "mask B", Cull.TRI_VERT, Cull.MASK_B_FRAG);
      link(check, "count", Cull.TRI_VERT, Cull.COUNT_FRAG);
      System.out.println("CullTest ok (linked)");
   }

   private static void link(Path check, String name, String vert, String frag) throws Exception {
      Path v = Files.writeString(Files.createTempFile("pzcull", ".vert"), vert);
      Path f = Files.writeString(Files.createTempFile("pzcull", ".frag"), frag);
      Process p = new ProcessBuilder(check.toString(), v.toString(), f.toString()).redirectErrorStream(true).start();
      String log = new String(p.getInputStream().readAllBytes());
      int rc = p.waitFor();
      Check.check(rc == 0, name + " links: " + log);
      Files.deleteIfExists(v);
      Files.deleteIfExists(f);
   }
}
