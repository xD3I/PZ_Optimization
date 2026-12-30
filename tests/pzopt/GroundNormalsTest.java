package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The streets' relief map (pzopt.GroundNormals): which sprites are asphalt and concrete, a map without seams whose slopes stay in a
 * byte, and the two programs that read it linked with the real driver and with Mesa (skipped without glslcheck).
 */
public class GroundNormalsTest {
   public static void main(String[] args) throws Exception {
      surface("blends_street_01_80", GroundTiles.ASPHALT);
      surface("blends_street_01_0", GroundTiles.ASPHALT);
      surface("blends_street_01_96", GroundTiles.CONCRETE);
      surface("floors_exterior_street_01_3", GroundTiles.CONCRETE);
      surface("floors_exterior_street_01_16", GroundTiles.ASPHALT);
      surface("floors_exterior_street_01_18", 0);
      surface("floors_exterior_tilesandstone_01_5", 0);
      surface("blends_street_01_48", 0); // gravel: natural ground (the shader takes it by its material)
      surface("blends_street_01_16", GroundTiles.PEBBLES);
      Check.check(GroundTiles.GRAVEL == 4, "the shader's number for gravel");
      Check.check(GroundTiles.paved(GroundTiles.classify("blends_street_01_80", null)) == 1, "asphalt is still a road");
      Check.check(GroundTiles.paved(GroundTiles.classify("floors_exterior_street_01_3", null)) == 2, "a sidewalk is still one");

      int n = GroundNormals.N;
      for (int l = 0; l < GroundNormals.LAYERS; l++) {
         byte[] b = GroundNormals.layer(l);
         double kept = 0, sum = 0, edge = 0, inner = 0;
         int full = 0, dark = 0;
         for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
               int at = (j * n + i) * 4, gx = (b[at] & 255) - 127;
               sum += gx;
               full += Math.abs(gx) >= 127 ? 1 : 0;
               double keep = (b[at + 2] & 255) / 255.0 * GroundNormals.KEEP;
               kept += keep;
               dark += keep < 0.9 ? 1 : 0;
            }
            // across the map's edge the slow channel steps no more than inside
            edge += Math.abs((b[j * n * 4 + 3] & 255) - (b[(j * n + n - 1) * 4 + 3] & 255));
            inner += Math.abs((b[(j * n + n / 2) * 4 + 3] & 255) - (b[(j * n + n / 2 - 1) * 4 + 3] & 255));
         }
         Check.check(Math.abs(sum / (n * n)) < 1.0, "layer " + l + ": the slopes sum to a level street, mean " + sum / (n * n));
         Check.check(full < n * n / 1000, "layer " + l + ": slopes past the byte's range: " + full);
         boolean base = l < 2 || l == 5;
         Check.check(base ? Math.abs(kept / (n * n) - 1) < 0.01 : kept / (n * n) < 1, "layer " + l + ": the street stays as bright on the whole: " + kept / (n * n));
         Check.check(dark > n * n / 1000 && dark < n * n * 0.4, "layer " + l + ": hollows, cracks, joints: " + dark);
         Check.check(edge / n < 2.0 && inner / n < 2.0, "layer " + l + ": seam " + edge / n + " inside " + inner / n);
      }

      // the amount: the share of the ground above the threshold, 100 half of it, 200 all, 0 none
      byte[] wear = GroundNormals.layer(0);
      GroundNormals.quantiles(wear);
      for (int pct : new int[] {0, 50, 100, 150, 200}) {
         float t = GroundNormals.threshold(pct);
         double sum = 0;
         for (int i = 3; i < wear.length; i += 4) {
            double x = Math.max(0, Math.min(1, ((wear[i] & 255) / 255.0 - t) / (2 * GroundNormals.CRACK_EDGE) + 0.5));
            sum += x * x * (3 - 2 * x);
         }
         Check.check(Math.abs(sum / (n * n) - pct / 200.0) < 0.03, "cracks " + pct + " %: on " + sum / (n * n) + " of the ground");
      }

      Path check = Path.of("/tmp/glslcheck");
      if (!Files.isExecutable(check)) {
         System.out.println("GroundNormalsTest ok, links skipped (no /tmp/glslcheck)");
         return;
      }
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      Path v = Files.writeString(Files.createTempFile("pzgn", ".vert"), ReliefAux.VERT);
      int links = 0;
      for (String src : new String[] {ReliefAux.ENCODE_FRAG, ReliefAux.encodeGround(), GroundNormals.CAVITY_FRAG}) {
         Path f = Files.writeString(Files.createTempFile("pzgn", ".frag"), src);
         for (int m = 0; m < (Files.exists(mesa) ? 2 : 1); m++) {
            ProcessBuilder pb = new ProcessBuilder(check.toString(), v.toString(), f.toString());
            if (m == 1) {
               pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
               pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
            }
            String out = RipplesLinkTest.run(pb);
            Check.check(out.contains("link ok"), "program " + links / 2 + (m == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
            links++;
         }
         Files.delete(f);
      }
      Files.delete(v);
      System.out.println("GroundNormalsTest ok (" + links + " links)");
   }

   private static void surface(String sprite, int want) {
      int code = GroundTiles.classify(sprite, null);
      int got = GroundTiles.paved(code) != 0 ? GroundTiles.toneByte(code) & 15 : 0;
      Check.check(got == want, sprite + ": surface " + got + ", expected " + want);
   }
}
