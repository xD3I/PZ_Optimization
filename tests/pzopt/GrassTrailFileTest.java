package pzopt;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The lawn's trails in the save: map -> file -> map of another session, with their ages. */
public final class GrassTrailFileTest {
   private static FloatBuffer blank() {
      FloatBuffer m = FloatBuffer.allocate(256 * 256 * 4);
      for (int i = 0; i < 256 * 256; i++) {
         m.put(-1e9F).put(-1e9F).put(-1F).put(0F);
      }
      return m.flip();
   }

   private static void stamp(FloatBuffer m, int hx, int hy, float trodden, float cut, float dir) {
      int o = ((hy & 255) * 256 + (hx & 255)) * 4;
      m.put(o, trodden).put(o + 1, cut).put(o + 2, (hx >> 8 & 255) + 256F * (hy >> 8 & 255)).put(o + 3, dir);
   }

   public static void main(String[] args) throws Exception {
      int wx = 1006, wy = -3, hx = wx * 16 + 5, hy = wy * 16 + 9;
      FloatBuffer a = blank();
      stamp(a, hx, hy, 90F, -1e9F, 1.25F);
      stamp(a, hx + 1, hy, 40F, 60F, 2F); // the tread older than its limit, the cut not
      stamp(a, hx + 256, hy + 1, 95F, -1e9F, 3F); // another chunk's, 16 chunks on
      GrassTrailFile.Chunk c = GrassTrailFile.take(a, wx, wy, 100F, 45F, 900F);
      c.trodden = 10F;
      c.cut = 40F;
      GrassTrailFile.Chunk far = GrassTrailFile.take(a, wx + 16, wy, 100F, 45F, 900F);
      Path f = Files.createTempDirectory("pzopt-trails").resolve("pzopt").resolve("trails").resolve("grass.bin");
      GrassTrailFile.write(f, List.of(far, c));
      List<GrassTrailFile.Chunk> back = GrassTrailFile.read(f);
      Check.check(back.size() == 2 && back.get(1).wx == wx && back.get(1).wy == wy && back.get(1).trodden == 10F && back.get(1).cut == 40F, "the chunks and their ages");
      FloatBuffer b = blank();
      for (GrassTrailFile.Chunk k : back) {
         GrassTrailFile.put(b, k, 3F);
      }
      int o = ((hy & 255) * 256 + (hx & 255)) * 4;
      Check.check(b.get(o) == 3F - 10F && b.get(o + 3) == 1.25F && b.get(o + 2) == a.get(o + 2), "a trail as old as it was, on another clock");
      Check.check(b.get(o + 1) == -1e9F, "not cut");
      Check.check(b.get(o + 4) == -1e9F && b.get(o + 5) == 3F - 40F, "stood up again, still cut");
      Check.check(b.get(o + 256 * 4) == 3F - 5F && b.get(o + 256 * 4 + 2) == a.get(o + 256 * 4 + 2), "a chunk that shares the texels keeps its own");
      Check.check(GrassTrailFile.holds(a, wx, wy, 100F, 45F, 900F) && GrassTrailFile.holds(a, wx + 1, wy - 1, 100F, 45F, 900F), "a chunk with a trail, and the one beside it");
      Check.check(!GrassTrailFile.holds(a, wx + 2, wy, 100F, 45F, 900F) && !GrassTrailFile.holds(a, wx + 32, wy, 100F, 45F, 900F), "nothing near; the same texels, another chunk's by now");
      Check.check(!GrassTrailFile.holds(a, wx, wy, 1100F, 45F, 900F), "all stood up and grown back");
      GrassTrailFile.write(f, List.of());
      Check.check(!Files.exists(f) && GrassTrailFile.read(f).isEmpty(), "nothing to keep, no file");
      Files.write(f, new byte[] {1, 2, 3});
      boolean thrown = false;
      try {
         GrassTrailFile.read(f);
      } catch (java.io.IOException e) {
         thrown = true;
      }
      Check.check(thrown, "a broken file says so");
      System.out.println("GrassTrailFileTest OK");
   }
}
