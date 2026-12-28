package pzopt;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Trees swaying across the edge of two chunk textures (pzopt.Sway, 2026-12-27): the chunk quad reaches past an edge a tree
 * stands at at least as far as the shader can lean that tree over it, and the patched composite links with the driver and
 * with Mesa (headless through /tmp/glslcheck, skipped without it).
 */
public class SwaySeamTest {
   public static void main(String[] args) throws Exception {
      Check.check(Sway.pad(0F, true, 0.5F, 0.5F, 0.16F) == 0F, "no tree at the edge: the quad keeps its size");
      java.util.Random rnd = new java.util.Random(7);
      for (int i = 0; i < 200000; i++) {
         float wind = rnd.nextFloat(), w = 0.08F + 0.92F * wind;
         float lean = (float)Math.pow(w, 1.3) * 0.55F, osc = 0.12F + 0.38F * w, flutter = 0.06F + 0.1F * wind; // Sway.beforeComposite
         float amp = rnd.nextFloat(), g = rnd.nextFloat();
         // pzSwDk, a tree's texel of full weight, downwind to the right
         double x = amp * 32.0 * (lean * (0.3 + 0.7 * g) + osc * (0.45 + 0.55 * g) * (rnd.nextFloat() * 2.0 - 1.0)) + amp * 32.0 * flutter * (0.3 + g) * (rnd.nextFloat() * 2.0 - 1.0);
         float right = Sway.pad(amp, true, lean, osc, flutter), left = Sway.pad(amp, false, lean, osc, flutter);
         Check.check(x <= right && -x <= left, "the pad holds the sway: " + x + " in -" + left + ".." + right);
         Check.check(right <= 32F * 1.4F + 2F && left <= right, "the pad stays small: " + left + ", " + right);
      }
      File jar = new File(zombie.core.Core.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      Path shaders = jar.toPath().getParent().resolve("media/shaders");
      String vert = Sway.patchVertex(Files.readString(shaders.resolve("chunkShader.vert"))), frag = Sway.patchComposite(Files.readString(shaders.resolve("chunkShader.frag")), false);
      Check.check(vert.contains("uniform vec4 pzSwPad") && Sway.patchVertex(vert).equals(vert), "the composite's vertex shader takes the pad, once");
      Check.check(Sway.patchVertex(PixelLight.CHUNK_BASE_VERT).contains("uniform vec4 pzSwPad"), "pixelLight's composites take it too");
      Check.check(!Sway.patchComposite(Files.readString(shaders.resolve("chunkShader.frag")), false, false).contains("pzSwBack"), "no wider quad: the fragment shader keeps the texture's edges");
      Check.check(frag.contains("+ pzSwBack") && frag.contains("discard;"), "the composite's fragment shader draws past the edge");
      Path check = Path.of("/tmp/glslcheck"), mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      if (!Files.isExecutable(check)) {
         System.out.println("SwaySeamTest ok (not linked: no /tmp/glslcheck)");
         return;
      }
      Path vp = Files.writeString(Files.createTempFile("pzsw", ".vert"), vert), fp = Files.writeString(Files.createTempFile("pzsw", ".frag"), frag);
      for (int k = 0; k < (Files.exists(mesa) ? 2 : 1); k++) {
         ProcessBuilder pb = new ProcessBuilder(check.toString(), vp.toString(), fp.toString());
         if (k == 1) {
            pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
            pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
         }
         String out = RipplesLinkTest.run(pb);
         Check.check(out.contains("link ok"), (k == 1 ? "Mesa" : "driver") + ":\n" + out);
      }
      System.out.println("SwaySeamTest ok");
   }
}
