package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/** chunkShrink's halving program (pzopt.FarLod) links with the real driver and with Mesa, headless through /tmp/glslcheck; skipped without it. */
public class ChunkShrinkLinkTest {
   public static void main(String[] args) throws Exception {
      Path check = Path.of("/tmp/glslcheck");
      if (!Files.isExecutable(check)) {
         System.out.println("ChunkShrinkLinkTest skipped (no /tmp/glslcheck)");
         return;
      }
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      Path v = Files.writeString(Files.createTempFile("pzcs", ".vert"), FarLod.HALVE_VERT);
      int n = 0;
      Path f = Files.writeString(Files.createTempFile("pzcs", ".frag"), FarLod.HALVE_FRAG);
      for (int m = 0; m < (Files.exists(mesa) ? 2 : 1); m++) {
         ProcessBuilder pb = new ProcessBuilder(check.toString(), v.toString(), f.toString());
         if (m == 1) {
            pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
            pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
         }
         String out = RipplesLinkTest.run(pb);
         Check.check(out.contains("link ok"), (m == 1 ? "with Mesa:\n" : "with the driver:\n") + out);
         n++;
      }
      Files.delete(f);
      Files.delete(v);
      System.out.println("ChunkShrinkLinkTest OK (" + n + " links)");
   }
}
