package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;

/** realTrees: the shipped pack holds all 88 trees with sound meshes, every tree sprite's name is understood, stems swing as they should at any frame rate, the program links. */
public class RealTreesTest {
   public static void main(String[] args) throws Exception {
      String trees = pack(RealTrees.TREES), bushes = pack(RealTrees.BUSH), crops = pack(RealTrees.CROPS), plants = pack(RealTrees.PLANTS), garden = pack(RealTrees.GARDEN), vines = pack(RealTrees.VINES), plots = pack(RealTrees.FARM);
      names();
      bushes();
      swing();
      aside();
      link();
      System.out.println("RealTreesTest ok (trees: " + trees + "; bushes: " + bushes + "; crops: " + crops + "; ferns and flowers: " + plants + "; garden: " + garden + "; vines: " + vines + "; plots: " + plots + ")");
   }

   private static String pack(RealTrees.Kind kind) throws Exception {
      Path dir = Path.of("src/media/ui/pzopt/trees");
      boolean bush = kind == RealTrees.BUSH, crop = kind == RealTrees.CROPS || kind == RealTrees.PLANTS || kind == RealTrees.GARDEN || kind == RealTrees.VINES || kind == RealTrees.FARM, farm = kind == RealTrees.FARM;
      RealTrees.Pack p = RealTrees.read(kind, Files.readAllBytes(dir.resolve(kind.models)), kind.art == null ? null : Files.readAllBytes(dir.resolve(kind.art)));
      Check.check(p.count == kind.count, kind.name + ": models " + p.count);
      int nv = p.vertices.limit() / 20, ni = p.indices.limit() / 4;
      java.nio.ByteBuffer ix = p.indices, vx = p.vertices;
      ix.order(java.nio.ByteOrder.nativeOrder());
      vx.order(java.nio.ByteOrder.nativeOrder());
      for (int i = 0; i < p.models.length; i++) {
         RealTrees.Model m = p.models[i];
         Check.check(m != null && m.species * kind.stages + m.stage == i, "model " + i);
         String who = kind.name + " model " + i;
         Check.check(m.height > (farm ? 0.09F : 0.3F) && m.height < (bush ? 2F : kind == RealTrees.VINES || farm ? 3F : crop ? 2.5F : 14F) && m.size >= m.height * 0.9F && m.reach > 0.02F && m.reach < 8F, who + ": " + m.height + " high, " + m.reach + " wide, unit " + m.size);
         Check.check(crop || m.barkArt < p.layers && m.leafArt + (bush ? 1 : 0) < p.layers && m.bloomArt < p.layers, who + ": pictures");
         for (int s = 0; s < 6; s++) {
            float share = m.season[s * 4 + 3];
            Check.check(share >= 0F && share <= 1F && (farm ? s > 3 || share == 0.8F - 0.2F * s || Math.abs(share - 0.8F + 0.2F * s) < 1e-6F : crop ? share == 1F : bush ? s != 0 || share == 0F : m.species < 3 ? share == 1F : s > 1 || share == 0F), who + ": season " + s + " share " + share);
         }
         int last = Integer.MAX_VALUE;
         if (kind == RealTrees.TREES) {
            wood(m, vx, ix, who);
         }
         for (int l = 0; l < 3; l++) {
            int first = m.lod[l * 4], n = m.lod[l * 4 + 1] + m.lod[l * 4 + 2], base = m.lod[l * 4 + 3], wood = m.lod[l * 4 + 1];
            Check.check(n % 3 == 0 && first + n <= ni && wood > 0 != crop && n > wood, who + ": level " + l);
            Check.check(n < last, who + ": level " + l + " is not lighter");
            last = n;
            for (int k = 0; k < n; k++) {
               int v = base + ix.getInt((first + k) * 4);
               Check.check(v >= base && v < nv, who + ": index " + v + " of " + nv);
               Check.check(vx.getShort(v * 20 + 6) < 0 == k < wood, who + ": wood and leaves apart");
            }
         }
      }
      RealTrees.free(p);
      return p.count + " models, " + nv + " vertices, " + ni / 3 + " triangles";
   }

   /** No bough far outside the tree, none folded out over the ground (river birch 5 as first shipped: 0.62 of its height, 2026-12-28); no leaf of rank 0, a bare tree would show it. */
   private static void wood(RealTrees.Model m, java.nio.ByteBuffer vx, java.nio.ByteBuffer ix, String who) {
      for (int l = 0; l < 3; l++) {
         for (int k = 0; k < m.lod[l * 4 + 1] + m.lod[l * 4 + 2]; k++) {
            int v = (m.lod[l * 4 + 3] + ix.getInt((m.lod[l * 4] + k) * 4)) * 20;
            if (k >= m.lod[l * 4 + 1]) {
               Check.check(vx.getShort(v + 6) > 0, who + ": a leaf of rank 0");
               continue;
            }
            float x = vx.getShort(v) / 32767F * m.size, y = vx.getShort(v + 2) / 32767F * m.size, z = vx.getShort(v + 4) / 32767F * m.size, r = (float)Math.sqrt(x * x + y * y) / m.height;
            Check.check(r < 0.36F && (z > 0.3F * m.height || r < 0.28F), who + ": wood " + r + " of its height from the stem, at " + z / m.height);
         }
      }
   }

   private static void names() {
      int crops = 0;
      for (int i = 0; i < 64; i++) {
         int n = RealTrees.bushNumber("vegetation_farm_01_" + i), c = RealTrees.crop(i);
         Check.check(c < 0 ? n == -1 : n == RealTrees.CROP + i && c == crops++, "field picture " + i);
      }
      Check.check(crops == RealTrees.CROP_MODELS && RealTrees.bushNumber("vegetation_farm_01_x") == -1, "crops " + crops);
      int plants = 0;
      for (int i = 0; i < 128; i++) {
         int n = RealTrees.bushNumber("d_plants_1_" + i), c = RealTrees.plant(n);
         Check.check(n == RealTrees.PLANT + i && (c < 0 || c == plants++) && c >= 0 == (i < 24 || i >= 32 && i < 40 || i >= 48 && i < 56), "plant picture " + i);
      }
      for (int i = 0; i < 128; i++) {
         int n = RealTrees.bushNumber("d_generic_1_" + i), c = RealTrees.plant(n);
         Check.check(c < 0 ? n == -1 : c == plants++, "fern picture " + i);
      }
      Check.check(plants == RealTrees.PLANT_MODELS && RealTrees.plant(-1) == -1 && RealTrees.plant(70) == -1 && RealTrees.plant(RealTrees.CROP + 33) == -1, "plants " + plants);
      int vines = 0;
      for (int i = 0; i < 72; i++) { // (packvines.py's order: season, stage, kind; a corner is one of each side)
         int n = RealTrees.vineNumber("f_wallvines_1_" + i), north = RealTrees.vine(n, 0), west = RealTrees.vine(n, 1), k = i % 6, first = i / 6 * 4;
         Check.check(n == i && west == (k < 2 ? first + k : k > 3 ? first + k - 4 : -1) && north == (k > 1 && k < 4 ? first + k : k > 3 ? first + k - 2 : -1), "vine picture " + i);
         vines += k < 4 ? 1 : 0;
      }
      Check.check(vines == RealTrees.VINE_MODELS && RealTrees.vineNumber("f_wallvines_1_72") == -1 && RealTrees.vineNumber("walls_1") == -1, "vines " + vines);
      int plots = 0;
      String[] sheets = {"farming_%s01_", "farming_%s01b_", "farming_%s02_", "gardening_%s01_"}, health = {"", "unhealthy_", "dying_", "dead_"};
      for (int k = 0; k < 4; k++) {
         for (int i = 0; i < 200; i++) {
            int c = RealTrees.farm(k * 200 + i);
            Check.check(c < 0 || c == plots++, "plot picture " + k + " " + i);
            for (int h = 0; h < 4; h++) {
               int n = RealTrees.bushNumber("vegetation_" + sheets[k].formatted(health[h]) + i);
               Check.check(n == (c < 0 || h > 0 && c < 3 ? -1 : RealTrees.PLOT + h * 1000 + k * 200 + i), "plot picture " + h + " " + k + " " + i + ": " + n);
            }
         }
      }
      Check.check(plots == RealTrees.FARM_MODELS && RealTrees.bushNumber("vegetation_farming_trampled_01_40") == -1 && RealTrees.farm(-1) == -1, "plots " + plots);
      int garden = 0;
      for (int i = 0; i < 64; i++) {
         int n = RealTrees.bushNumber("vegetation_ornamental_01_" + i), c = RealTrees.garden(n);
         Check.check(c < 0 ? n == -1 : n == RealTrees.ORNAMENT + i && c == garden++ && RealTrees.plant(n) == -1 && RealTrees.crop(n - RealTrees.CROP) == -1, "garden picture " + i);
      }
      Check.check(garden == RealTrees.GARDEN_MODELS && RealTrees.garden(-1) == -1 && RealTrees.garden(RealTrees.PLANT + 5) == -1, "garden " + garden);
      Check.check(RealTrees.look("e_americanholly_1_0") == 0, "holly 0");
      Check.check(RealTrees.look("e_redmaple_1_23") == 9 * 48 + 3 * 6 + 5, "maple, stage 3, autumn");
      Check.check(RealTrees.look("e_redmapleJUMBO_1_7") == 9 * 48 + 5 * 6 + 3, "maple, stage 5, early summer");
      Check.check(RealTrees.look("e_redmapleJUMBOXL_1_1") == 9 * 48 + 6 * 6 + 1, "maple, stage 6, snow");
      Check.check(RealTrees.look("e_americanlindenJUMBOXXL_1_4") == 10 * 48 + 7 * 6 + 4, "linden, stage 7, late summer");
      for (String s : new String[] {"e_redmapleJUMBO_1_12", "e_redmapleJUMBOXXL_1_6", "vegetation_trees_01_13", "e_oak_1_1", "e_redmaple_1_x", "e_newgrass_1_1", "", null}) {
         Check.check(RealTrees.look(s) == -1, "not a tree of ours: " + s);
      }
   }

   /** NatureBush.init's own numbers: every bush in every season is understood, nothing else is. */
   private static void bushes() {
      Check.check(RealTrees.bushNumber("f_bushes_1_70") == 70 && RealTrees.bushNumber("f_bushes_2_10") == -1 && RealTrees.bushNumber("f_bushes_1_x") == -1 && RealTrees.bushNumber(null) == -1, "bush names");
      for (int i = 0; i < 16; i++) {
         for (int g = 0; g < 2; g++) {
            int base = i % 8 + 8 * g, summer = 64 + i + 32 * g, bloom = summer + 16;
            String who = "bush " + i + " size " + g;
            Check.check(RealTrees.bushLook(base, -1, -1, 0) == ((i % 8 * 2 + g) * 6) * 2, who + ": bare");
            Check.check(RealTrees.bushLook(base, base + 32, -1, 1) == ((i % 8 * 2 + g) * 6 + 2) * 2, who + ": spring");
            Check.check(RealTrees.bushLook(base, base + 48, -1, 1) == ((i % 8 * 2 + g) * 6 + 5) * 2, who + ": autumn");
            Check.check(RealTrees.bushLook(base, summer, -1, 1) == ((i * 2 + g) * 6 + 3) * 2, who + ": summer");
            Check.check(RealTrees.bushLook(base, summer, bloom, 2) == ((i * 2 + g) * 6 + 3) * 2 + 1, who + ": in bloom");
            Check.check(RealTrees.bushLook(base, base + 32, bloom, 2) == ((i * 2 + g) * 6 + 2) * 2 + 1, who + ": in bloom in spring");
            Check.check(RealTrees.bushLook(base, 64 + (i + 1) % 16 + 32 * g, -1, 1) == -1 && RealTrees.bushLook(base, -1, -1, 1) == -1 && RealTrees.bushLook(summer, -1, -1, 0) == -1, who + ": something else on it");
         }
      }
   }

   /** Somebody walks through: the bush goes out of their way to both sides without a jump, and stands up again after them. */
   private static void aside() {
      RealTrees.Model m = new RealTrees.Model();
      m.height = 1.3F;
      m.reach = 0.6F;
      float[] who = {0F, 0F, 0F, 0.3F, 1.5F}, to = new float[3], b = new float[4];
      float last = 0F, most = 0F;
      for (int i = 0; i < 400; i++) {
         who[0] = -2F + i * 0.01F;
         RealTrees.aside(0F, 0.02F, 0F, m, who, 1, to);
         Check.check(Math.abs(to[0] - last) < 0.06F, "a jump at " + who[0] + ": " + last + " to " + to[0]);
         Check.check(to[0] * who[0] <= 0F, "it leans away from them at " + who[0]);
         last = to[0];
         RealTrees.step(b, m.height, 1F, 0F, false, 0F, 0F, to[0], to[1], 0.007F);
         most = Math.max(most, Math.abs(b[0]));
      }
      Check.check(most > 0.08F && most < 0.4F, "bent aside by " + most);
      for (int i = 0; i < 600; i++) {
         RealTrees.step(b, m.height, 1F, 0F, false, 0F, 0F, 0F, 0F, 0.01F);
      }
      Check.check(Math.abs(b[0]) < 0.003F, "upright again: " + b[0]);
      who[0] = 0.2F;
      who[2] = 1F;
      RealTrees.aside(0F, 0F, 0F, m, who, 1, to);
      Check.check(to[0] == 0F && to[2] == 0F, "a floor higher is not in it");
   }

   /** Let go after a storm: it swings back past the middle, slower when tall, and ends where the wind holds it; the same at 30 and at 500 pictures a second. */
   private static void swing() {
      float[] heights = {0.8F, 5F, 12F};
      double lastPeriod = 0;
      for (float h : heights) {
         float[] rest = new float[4], calm = new float[4], bare = new float[4], gale = new float[4];
         RealTrees.step(rest, h, 1F, 0F, false, 6F, 0F, -1F);
         RealTrees.step(bare, h, 0F, 0F, false, 6F, 0F, -1F);
         RealTrees.step(gale, h, 1F, 0F, false, 60F, 0F, -1F);
         RealTrees.step(calm, h, 1F, 0F, false, 0F, 0F, -1F);
         Check.check(rest[0] > 0F && rest[1] == 0F && calm[0] == 0F, h + ": leans downwind, stands in a calm");
         Check.check(bare[0] < rest[0] * 0.6F, h + ": bare trees catch less wind");
         Check.check(gale[0] <= 0.23F * h, h + ": a gale does not lay it flat, " + gale[0]);
         float[] end = new float[2];
         for (int r = 0; r < 2; r++) {
            int hz = r == 0 ? 30 : 500;
            float[] b = rest.clone();
            double period = 0, most = 0;
            int crossings = 0;
            for (int i = 0; i < hz * 40; i++) {
               float before = b[0];
               RealTrees.step(b, h, 1F, 0F, false, 0F, 0F, 1F / hz);
               most = Math.max(most, Math.abs(b[0]));
               if (before > 0F != b[0] > 0F && ++crossings == 3) {
                  period = i / (double)hz;
               }
               end[r] = Math.max(end[r], i == hz * 2 ? Math.abs(b[0]) : 0F);
            }
            Check.check(crossings >= 3 && most <= rest[0] * 1.001F, h + " at " + hz + ": swings and does not grow, " + most);
            Check.check(Math.abs(b[0]) < 0.002F * h && Math.abs(b[2]) < 0.01F, h + " at " + hz + ": comes to rest, " + b[0]);
            if (r == 1) {
               Check.check(period > lastPeriod, h + ": the taller the slower, " + period);
               lastPeriod = period;
            }
         }
         float[] steady = {0F, 0F, 0F, 0F};
         for (int i = 0; i < 6000; i++) {
            RealTrees.step(steady, h, 1F, 1F, true, 6F, 0F, 0.01F);
         }
         Check.check(Math.abs(steady[0] - rest[0]) < 0.01F * rest[0], h + ": a steady wind holds it where the rest is");
      }
   }

   private static void link() throws Exception {
      Path check = Path.of("/tmp/glslcheck"), mesa = Path.of("/usr/share/glvnd/egl_vendor.d/50_mesa.json");
      if (!Files.exists(check)) {
         System.out.println("RealTreesTest: programs not linked (no /tmp/glslcheck)");
         return;
      }
      Path v = Files.createTempFile("trees", ".vert"), f = Files.createTempFile("trees", ".frag");
      java.util.List<String[]> all = new java.util.ArrayList<>();
      all.add(new String[] {"outline", "#version 330\n" + RealTreesGlsl.OUTLINE_VERTEX, "#version 330\n" + RealTreesGlsl.OUTLINE_FRAGMENT});
      all.add(new String[] {"shadows", RealTrees.shadeSource(false, true), RealTrees.shadeSource(false, false)});
      all.add(new String[] {"crops' shadows", RealTrees.shadeSource(true, true), RealTrees.shadeSource(true, false)});
      all.add(new String[] {"torch", RealTrees.torchSource(false, true), RealTrees.torchSource(false, false)});
      all.add(new String[] {"crops' torch", RealTrees.torchSource(true, true), RealTrees.torchSource(true, false)});
      for (String ao : new String[] {PlantAo.KEEP, PlantAo.SIGN, PlantAo.AO, PlantAo.BLUR, PlantAo.APPLY}) {
         all.add(new String[] {"plantAo", PlantAo.VERT, ao});
      }
      // plantLight: without, and with every mixture of what the plants take their light from
      for (int k = -1; k < 6; k++) {
         String h = k < 0 ? PlantLight.PLAIN : PlantLight.head(k > 1, k > 3, (k & 1) != 0);
         RealTrees.head = h;
         for (int b = 0; b < 2; b++) {
            String who = h.replace("\n", " ") + (b == 1 ? "blood" : "");
            String[] t = {RealTrees.vertexSource(), RealTrees.fragmentSource(), RealTrees.cropVertexSource(), RealTrees.cropFragmentSource()};
            for (int i = 0; b == 1 && i < 4; i++) {
               t[i] = RealTrees.withBlood(t[i]);
            }
            all.add(new String[] {"trees " + who, t[0], t[1]});
            all.add(new String[] {"crops " + who, t[2], t[3]});
         }
      }
      RealTrees.head = PlantLight.PLAIN;
      for (String[] p : all) {
         Files.writeString(v, p[1]);
         Files.writeString(f, p[2]);
         for (int i = 0; i < (Files.exists(mesa) ? 2 : 1); i++) {
            ProcessBuilder pb = new ProcessBuilder(check.toString(), v.toString(), f.toString());
            if (i == 1) {
               pb.environment().put("__EGL_VENDOR_LIBRARY_FILENAMES", mesa.toString());
               pb.environment().put("LIBGL_ALWAYS_SOFTWARE", "1");
            }
            String out = RipplesLinkTest.run(pb);
            Check.check(out.contains("link ok"), p[0] + (i == 0 ? ", the driver:\n" : ", Mesa:\n") + out);
         }
      }
      Files.delete(v);
      Files.delete(f);
   }
}
