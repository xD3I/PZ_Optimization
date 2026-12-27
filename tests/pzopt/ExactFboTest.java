package pzopt;

import static pzopt.Check.check;

/**
 * exactFramebuffers: which textures it touches, and that a 1:1 composite still reads the same texel. The screen quad's
 * coordinate goes from x / 8192 (exact in a float) to x / 5120 (rounded): the error must stay under half of the GPU's 1/256
 * texel filter step, so the bilinear weights of a pixel centre still round to the one texel.
 */
public class ExactFboTest {
   public static void main(String[] args) {
      check(ExactFbo.pow2(5120) == 8192 && ExactFbo.pow2(2160) == 4096 && ExactFbo.pow2(1024) == 1024 && ExactFbo.pow2(1) == 1, "pow2");
      check(ExactFbo.savedMb(5120, 2160) == 179, "5120x2160 saves " + ExactFbo.savedMb(5120, 2160) + " MB a buffer");
      check(ExactFbo.savedMb(1024, 1024) == 0, "a power of two saves nothing");
      check(!ExactFbo.matches(16, 5120, 2160), "before the world buffer nothing matches");
      check(!ExactFbo.scene(5120, 2160) && !ExactFbo.matches(16, 5120, 2160), "the key is off by default");

      ExactFbo.sceneW = 5120;
      ExactFbo.sceneH = 2160; // as scene() leaves them with the key on
      check(!ExactFbo.matches(16, 5120, 2160), "a buffer nobody announced (the outlines) keeps the rounding");
      ExactFbo.next();
      check(ExactFbo.matches(16, 5120, 2160) && !ExactFbo.matches(16, 5120, 2160), "the announced one, once");
      ExactFbo.next();
      check(!ExactFbo.matches(16, 1280, 540) && !ExactFbo.matches(16, 5120, 2160), "another size (a scaled rain mask) keeps the rounding and spends the call");
      ExactFbo.next();
      check(!ExactFbo.matches(0, 5120, 2160), "not a framebuffer");
      // the vision cone's pass: pixel / visionSize x the depth texture's rounded size = half a texel a pixel, as with the rounded world buffer
      int[][] screens = {{5120, 2160}, {1920, 1080}, {2560, 1440}, {1366, 768}, {2048, 1024}};
      for (int[] s : screens) {
         ExactFbo.sceneW = s[0];
         ExactFbo.sceneH = s[1];
         check(ExactFbo.pow2(s[0] / 2) * 2 == ExactFbo.visionSize(s[0]) && ExactFbo.pow2(s[1] / 2) * 2 == ExactFbo.visionSize(s[1]),
            "two pixels a texel of the cone's depth at " + s[0] + "x" + s[1]);
      }
      ExactFbo.sceneW = ExactFbo.sceneH = 0;
      check(ExactFbo.visionSize(8192) == 8192 && ExactFbo.visionSize(1000) == 1000, "with the key off the size stays what the game says");

      double worst = 0;
      int[][] sizes = {{1920, 1080}, {1280, 800}, {2560, 1440}, {2880, 1800}, {3440, 1440}, {3840, 2160}, {5120, 2160}, {1366, 768}, {2560, 1600}};
      for (int[] s : sizes) {
         for (int n : s) {
            float u1 = (float)n / (float)n; // Texture.rendershader2: (x + w) / widthHW
            for (int p = 0; p < n; p++) {
               float u = 0.0F + ((float)p + 0.5F) / (float)n * u1; // the interpolated coordinate of a pixel centre
               double texel = (double)u * n - 0.5;
               worst = Math.max(worst, Math.abs(texel - p));
            }
         }
      }
      check(worst < 1.0 / 512.0, "worst texel error " + worst + " of a 1:1 composite stays under half a filter step");
      System.out.println("ExactFboTest: worst texel error " + worst + " (limit " + 1.0 / 512 + ")");
   }
}
