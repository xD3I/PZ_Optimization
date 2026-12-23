package pzopt;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The chunk AO / sun kernel (pzopt.ChunkAo) in the three forms the game links (with the sun, AO_PASS, JOIN_PASS) links with the
 * real driver and with Mesa (llvmpipe), headless through /tmp/glslcheck (tools/hdr/glslcheck.c). Skipped without the checker.
 */
public class ChunkAoLinkTest {
   public static void main(String[] args) throws Exception {
      Path check = Path.of("/tmp/glslcheck");
      if (!Files.isExecutable(check)) {
         System.out.println("ChunkAoLinkTest skipped (no /tmp/glslcheck)");
         return;
      }
      Field f = ChunkAo.class.getDeclaredField("AO_FRAG");
      f.setAccessible(true);
      String src = (String)f.get(null);
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      int n = 0;
      for (String define : new String[] {"", "#define AO_PASS\n", "#define AO_PASS\n#define JOIN_PASS\n"}) {
         Path v = Files.writeString(Files.createTempFile("pzao", ".vert"), AmbientOcclusion.QUAD_VERT);
         Path k = Files.writeString(Files.createTempFile("pzao", ".frag"), src.replaceFirst("#version 140\n", "#version 140\n" + define));
         for (int m = 0; m < (Files.exists(mesa) ? 2 : 1); m++) {
            ProcessBuilder pb = new ProcessBuilder(check.toString(), v.toString(), k.toString());
            if (m == 1) {
               pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
               pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
            }
            String out = RipplesLinkTest.run(pb);
            Check.check(out.contains("link ok"), (define.isEmpty() ? "kernel" : define) + (m == 1 ? " with Mesa:\n" : " with the driver:\n") + out);
            n++;
         }
         Files.delete(v);
         Files.delete(k);
      }
      System.out.println("ChunkAoLinkTest OK (" + n + " links)");
   }
}
