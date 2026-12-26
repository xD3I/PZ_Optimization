package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Rendered grass (pzopt.GrassReal): the field knobs, and (with glslcheck, tools/hdr/glslcheck.c) the carpet's floor
 * variants linking with the driver and with Mesa llvmpipe: the grass floor (piece 0), the natural blend pieces (1) and the
 * other attached pieces (2).
 */
public class GrassRealTest {
   public static void main(String[] args) throws Exception {
      float[] k = GrassReal.fieldKnobs();
      Check.check(k[0] >= 4 && k[0] <= 24, "lattice side in range");
      Check.check(k[7] > 2F * k[6] * 0.99F && k[8] > 0F, "the march reaches every blade top");
      // every floor patch that can share a variant claims its own texture units (2026-12-21: the raster's 59 / 61-63 on top of
      // GroundTilingPatch's 60-63 drew every tiled floor black with groundHexTiling on)
      java.util.List<String> clash = GroundBake.unitClashes(java.util.List.of(GrassReal.CARPET, GrassRaster.PATCH,
         GroundTilingPatch.INSTANCE, GroundTracks.PATCH, GroundTracks.GRASS));
      Check.check(clash.isEmpty(), "floor patch sampler units: " + clash);
      // the colour that tells grass art from the rest (means of the game's 2x art, 42.23): the three grass tones and a
      // darker edge piece pass; sand, cream paving (blends_street_01_16..27, 48..59), dirt, road do not
      float[][] grass = {{0.308F, 0.360F, 0.115F}, {0.370F, 0.374F, 0.137F}, {0.434F, 0.391F, 0.160F}, {0.426F, 0.383F, 0.156F}};
      float[][] other = {{0.785F, 0.697F, 0.532F}, {0.578F, 0.549F, 0.465F}, {0.422F, 0.401F, 0.343F}, {0.626F, 0.597F, 0.517F},
         {0.356F, 0.246F, 0.078F}, {0.403F, 0.291F, 0.199F}, {0.516F, 0.506F, 0.471F}, {0.491F, 0.491F, 0.491F}};
      for (float[] c : grass) {
         Check.check(GrassReal.grassArt(c[0], c[1], c[2]), "grass art is grass: " + java.util.Arrays.toString(c));
      }
      for (float[] c : other) {
         Check.check(!GrassReal.grassArt(c[0], c[1], c[2]), "not grass: " + java.util.Arrays.toString(c));
      }
      int n = 0;
      Path check = Path.of("build/glslcheck");
      if (!Files.exists(check)) {
         check = Path.of("/tmp/glslcheck");
      }
      Path game = GroundCommonTest.gameShaders();
      if (!Files.exists(check) || game == null) {
         System.out.println("GrassRealTest: no glslcheck or game shaders, the programs skipped");
      } else {
         Path mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
         for (String prog : new String[] {"tileWithDepth", "opaqueWithDepth"}) {
            String vert = Files.readString(game.resolve(prog + ".vert"));
            String frag = Files.readString(game.resolve(prog + ".frag"));
            Path vp = Files.writeString(Files.createTempFile("pzgr", ".vert"), vert);
            // the stock source and foliage sway's patched one (the carpet then writes the blades' wind attributes)
            String swayed = Sway.patchTile(frag);
            Check.check(swayed != null && swayed.contains("PZ_SW_TEX"), "sway-patched " + prog);
            for (int piece : new int[] {0, 1, 2, 4}) {
               for (int sw = 0; sw < 2; sw++) {
                  java.util.List<GroundBake.FloorPatch> ps = new java.util.ArrayList<>();
                  ps.add(GrassReal.CARPET);
                  String v = GroundBake.variantSource(sw == 0 ? frag : swayed, ps, 0, piece);
                  Check.check(v != null, "carpet variant source " + prog + " piece " + piece);
                  Check.check(sw == 0 || v.contains("pzSwTexQ = grDomQ"), "carpet writes the wind attribute " + prog);
                  Path fp = Files.writeString(Files.createTempFile("pzgr", ".frag"), v);
                  n += link(check, mesa, "carpet " + prog + " piece " + piece + (sw == 1 ? " (sway)" : ""), vp.toString(), fp.toString());
                  // the rasterized far field's floor variant (grassRealFar=raster): the scratch read instead of the march
                  java.util.List<GroundBake.FloorPatch> rs = new java.util.ArrayList<>();
                  rs.add(GrassRaster.PATCH);
                  String rv = GroundBake.variantSource(sw == 0 ? frag : swayed, rs, 0, piece);
                  Check.check(rv != null && !rv.contains("grCarpet(pzgW"), "raster variant source " + prog + " piece " + piece);
                  Check.check(sw == 0 || rv.contains("pzSwTexQ = q"), "raster variant writes the wind attribute " + prog);
                  Path rp = Files.writeString(Files.createTempFile("pzgr", ".frag"), rv);
                  n += link(check, mesa, "raster floor " + prog + " piece " + piece + (sw == 1 ? " (sway)" : ""), vp.toString(), rp.toString());
               }
            }
         }
         // the chunk composite's sway twin (2026-12-22: a use before its declaration left the whole lawn still, only a warning in the
         // console): the game's own composite, and any composite a run dumped (devSwayDumpDir) in build/composites
         java.util.List<Path> comps = new java.util.ArrayList<>();
         comps.add(game.resolve("chunkShader.frag"));
         Path dumps = Path.of("build/composites");
         if (Files.isDirectory(dumps)) {
            try (java.util.stream.Stream<Path> st = Files.list(dumps)) {
               st.filter(f -> f.toString().endsWith("-base.frag")).sorted().forEach(comps::add);
            }
         }
         for (Path c : comps) {
            String twin = Sway.patchComposite(Files.readString(c), false);
            Check.check(twin != null && twin.contains("pzSwLawn(") && twin.contains("pzSwTr"), "sway twin of " + c.getFileName());
            Check.check(twin.contains("if (pzSwFr > 0.0) c = mix(c, "), "the blend between two texels and the trail tint reach " + c.getFileName()); // (else whole-pixel steps, no tint)
            Path cv = c.getFileName().toString().startsWith("chunkShader") ? game.resolve("chunkShader.vert") : c.resolveSibling(c.getFileName().toString().replace("-base.frag", ".vert"));
            Path cp = Files.writeString(Files.createTempFile("pzgr", ".frag"), twin);
            n += link(check, twin.contains("GL_ARB_bindless_texture") ? null : mesa, "sway composite " + c.getFileName(), cv.toString(), cp.toString()); // (llvmpipe has no bindless textures)
         }
         // the trail and cut map's stamp
         Path tp = Files.writeString(Files.createTempFile("pzgr", ".comp"), GrassTrails.STAMP);
         n += link(check, mesa, "trail stamp", tp.toString());
         // the raster pass: the blades of a bake's region, the scan, the scatter, the draw into the scratch
         Path rg = Files.writeString(Files.createTempFile("pzgr", ".comp"), GrassRaster.genSource());
         n += link(check, mesa, "raster blades", rg.toString());
         for (int pass = 1; pass <= 2; pass++) {
            Path rsp = Files.writeString(Files.createTempFile("pzgr", ".comp"), GrassRaster.sortSource(pass));
            n += link(check, mesa, "raster sort pass " + pass, rsp.toString());
         }
         Path rdv = Files.writeString(Files.createTempFile("pzgr", ".vert"), GrassRaster.vertSource());
         Path rdf = Files.writeString(Files.createTempFile("pzgr", ".frag"), GrassRaster.fragSource());
         n += link(check, mesa, "raster draw", rdv.toString(), rdf.toString());
         // the colour calibration (compute over a uniform lawn)
         Path cp = Files.writeString(Files.createTempFile("pzgr", ".comp"), GrassReal.calSource());
         n += link(check, mesa, "colour calibration", cp.toString());
      }
      System.out.println("GrassRealTest ok (" + n + " programs)");
   }

   static int link(Path check, Path mesa, String tag, String... units) throws Exception {
      String[] cmd = new String[units.length + 1];
      cmd[0] = check.toString();
      System.arraycopy(units, 0, cmd, 1, units.length);
      String out = RipplesLinkTest.run(new ProcessBuilder(cmd));
      Check.check(out.contains("link ok"), tag + " with the driver:\n" + out);
      int n = 1;
      if (mesa != null && Files.exists(mesa)) {
         ProcessBuilder pb = new ProcessBuilder(cmd);
         pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
         pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
         out = RipplesLinkTest.run(pb);
         Check.check(out.contains("link ok"), tag + " with Mesa (llvmpipe):\n" + out);
         n++;
      }
      return n;
   }
}
