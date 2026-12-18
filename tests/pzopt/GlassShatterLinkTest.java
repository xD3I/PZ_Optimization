package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * glassShatter's program links and validates with the real driver and with Mesa (llvmpipe), headless through /tmp/glslcheck
 * (tools/hdr/glslcheck.c). Skipped without the checker. Also: one colour output at location 0 (an AMD driver on Windows
 * needs it with the alpha test on) and nothing above OpenGL 4.1.
 */
public class GlassShatterLinkTest {
   public static void main(String[] args) throws Exception {
      Check.check(GlassShatter.FRAG.contains("out vec4 fragColor;"), "a colour output");
      for (String s : new String[] {GlassShatter.VERT, GlassShatter.FRAG}) {
         Check.check(s.startsWith("#version 330\n"), "GLSL 3.30: runs in a 4.1 core context");
         Check.check(!s.contains("buffer ") && !s.contains("image2D") && !s.contains("binding"), "nothing above 4.1");
      }
      Path check = Path.of("/tmp/glslcheck");
      if (!Files.isExecutable(check)) {
         System.out.println("GlassShatterLinkTest: link part skipped (no /tmp/glslcheck)");
         return;
      }
      Path vp = Files.writeString(Files.createTempFile("pzglass", ".vert"), GlassShatter.VERT);
      Path fp = Files.writeString(Files.createTempFile("pzglass", ".frag"), GlassShatter.FRAG);
      String out = RipplesLinkTest.run(new ProcessBuilder(check.toString(), vp.toString(), fp.toString()));
      Check.check(out.contains("link ok") && out.contains("validate ok"), "with the driver:\n" + out);
      Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      int n = 1;
      if (Files.exists(mesa)) {
         ProcessBuilder pb = new ProcessBuilder(check.toString(), vp.toString(), fp.toString());
         pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
         pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
         out = RipplesLinkTest.run(pb);
         Check.check(out.contains("link ok") && out.contains("validate ok"), "with Mesa (llvmpipe):\n" + out);
         n++;
      }
      System.out.println("GlassShatterLinkTest ok (" + n + " drivers)");
   }
}
