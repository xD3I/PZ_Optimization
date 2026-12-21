package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * visConeFast's programs (the one-depth shadow pass, the screen pass with the vision depth plane in its full-screen and
 * tile forms, the blur-sum compute pass) compile and link with the real driver, headless (/tmp/glslcheck,
 * tools/hdr/glslcheck.c). Skipped without the checker.
 */
public class VisConeShaderTest {
   public static void main(String[] args) throws Exception {
      Path check = Path.of(System.getenv().getOrDefault("GLSLCHECK", "/tmp/glslcheck"));
      if (!Files.isExecutable(check)) {
         System.out.println("VisConeShaderTest skipped (no /tmp/glslcheck)");
         return;
      }
      String[][] programs = {
         {"poly", VisCone.POLY_VERT, VisCone.POLY_FRAG},
         {"screen-420", VisCone.screenVert(), VisCone.screenFrag(true)},
         {"screen-330", VisCone.screenVert(), VisCone.screenFrag(false)},
         {"tile-420", VisCone.TILE_VERT, VisCone.screenFrag(true, true)},
         {"tile-330", VisCone.TILE_VERT, VisCone.screenFrag(false, true)}};
      int n = 0;
      for (String[] p : programs) {
         Path vp = Files.writeString(Path.of("/tmp/pzviscone_" + p[0] + ".vert"), p[1]);
         Path fp = Files.writeString(Path.of("/tmp/pzviscone_" + p[0] + ".frag"), p[2]);
         n += run(check, p[0], vp.toString(), fp.toString());
      }
      Path cp = Files.writeString(Path.of("/tmp/pzviscone_reduce.comp"), VisCone.REDUCE_COMP);
      n += run(check, "reduce", cp.toString());
      System.out.println("VisConeShaderTest ok (" + n + " programs)");
   }

   private static int run(Path check, String tag, String... files) throws Exception {
      String[] cmd = new String[files.length + 1];
      cmd[0] = check.toString();
      System.arraycopy(files, 0, cmd, 1, files.length);
      Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
      String out = new String(pr.getInputStream().readAllBytes());
      pr.waitFor();
      Check.check(out.contains("link ok"), tag + " links with the driver:\n" + out);
      return 1;
   }
}
