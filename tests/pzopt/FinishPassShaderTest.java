package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The finish pass: the screen tail's matrix equals screen.frag's steps, and its programs (screen, cloud tile, cloud blend) link with the real driver, headless (/tmp/glslcheck, tools/hdr/glslcheck.c; skipped without it).
 */
public class FinishPassShaderTest {
   public static void main(String[] args) throws Exception {
      float[] m = new float[12];
      java.util.Random r = new java.util.Random(7);
      for (int i = 0; i < 2000; i++) {
         float des = r.nextFloat();
         float[] c = {r.nextFloat(), r.nextFloat(), r.nextFloat()};
         FinishPass.tail(des, m);
         float[] s = desaturate(desaturate(c, des), 0.1F);
         for (int k = 0; k < 3; k++) {
            float want = (s[k] - 0.4F) * 1.2F + 0.4F;
            float got = m[k] * c[0] + m[3 + k] * c[1] + m[6 + k] * c[2] + m[9 + k];
            Check.check(Math.abs(want - got) < 1e-5F, "tail " + want + " " + got);
         }
      }
      Path check = Path.of(System.getenv().getOrDefault("GLSLCHECK", "/tmp/glslcheck"));
      if (!Files.isExecutable(check)) {
         System.out.println("FinishPassShaderTest ok (no /tmp/glslcheck: programs not linked)");
         return;
      }
      String[][] p = {{"screen", FinishPass.SCREEN_VERT, FinishPass.screenFrag(false)}, {"screen1", FinishPass.SCREEN_VERT, FinishPass.screenFrag(true)},
         {"screenhdr", FinishPass.SCREEN_VERT, FinishPass.screenFragHdr(false)}, {"screenhdr1", FinishPass.SCREEN_VERT, FinishPass.screenFragHdr(true)}, {"hdrbright", Hdr.FULLSCREEN_VERT, Hdr.BRIGHT_FRAG},
         {"hdrgain", Hdr.QUAD120_VERT, Hdr.GAIN_ALPHA_FRAG}, {"hdrgainhue", Hdr.QUAD120_VERT, HueKeep.hdr(Hdr.GAIN_ALPHA_FRAG)},
         {"cloudtile", CloudLayer.TILE_VERT, CloudLayer.TILE_FRAG}, {"cloudblend", CloudLayer.BLEND_VERT, CloudLayer.BLEND_FRAG}};
      for (String[] q : p) {
         run(check, q[0], Files.writeString(Path.of("/tmp/pzfinish_" + q[0] + ".vert"), q[1]).toString(), Files.writeString(Path.of("/tmp/pzfinish_" + q[0] + ".frag"), q[2]).toString());
      }
      System.out.println("FinishPassShaderTest ok");
   }

   private static float[] desaturate(float[] c, float a) {
      float g = 0.2126F * c[0] + 0.7152F * c[1] + 0.0722F * c[2];
      return new float[] {c[0] + (g - c[0]) * a, c[1] + (g - c[1]) * a, c[2] + (g - c[2]) * a};
   }

   private static void run(Path check, String tag, String... files) throws Exception {
      String[] cmd = new String[files.length + 1];
      cmd[0] = check.toString();
      System.arraycopy(files, 0, cmd, 1, files.length);
      Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
      String out = new String(pr.getInputStream().readAllBytes());
      pr.waitFor();
      Check.check(out.contains("link ok"), tag + " links with the driver:\n" + out);
   }
}
