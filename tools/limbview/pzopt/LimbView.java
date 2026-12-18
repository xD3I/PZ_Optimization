package pzopt;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The wounds of ragdollLimbs without the game: the game's body and clothes meshes (.x, text) in the pose they were modelled in, cut by the same LimbCut.Shape the
 * game's palettes are built from, drawn by a small software renderer with the game's back-face culling. One row a part: the body from two sides, the limb from two.
 *   java -cp build/classes:<out> pzopt.LimbView out.png [Clothes/Bob_JacketPaddedDOWN.x ...]
 */
public final class LimbView {
   static final class Mesh {
      float[][] v, n;
      int[][] f;
      final Map<String, float[]> offset = new LinkedHashMap<>(); // bone -> matrix mesh to bone (rows of 4)
      final Map<String, int[]> at = new HashMap<>();
      final Map<String, float[]> w = new HashMap<>();
      boolean flip;
      int colour;
   }

   static final Map<String, String> PARENT = new HashMap<>();

   static Mesh load(Path p, int colour) throws Exception {
      String s = Files.readString(p, java.nio.charset.StandardCharsets.ISO_8859_1);
      if (PARENT.isEmpty()) {
         frames(s);
      }
      Mesh m = new Mesh();
      m.colour = colour;
      int i = s.indexOf("Mesh ", s.indexOf("SkinWeights {") > 0 ? s.indexOf("Frame Dummy01") < 0 ? 0 : s.indexOf("Frame Dummy01") : 0);
      while (!s.substring(i, s.indexOf('\n', i)).contains("{")) {
         i = s.indexOf("Mesh ", i + 5);
      }
      float[][] h = {null};
      Scan c = new Scan(s, s.indexOf('{', i) + 1);
      m.v = c.vectors();
      m.f = c.faces();
      c = new Scan(s, s.indexOf('{', s.indexOf("MeshNormals", i)) + 1);
      float[][] n = c.vectors();
      int[][] fn = c.faces();
      m.n = new float[m.v.length][3];
      for (int k = 0; k < m.f.length && k < fn.length; k++) {
         for (int q = 0; q < m.f[k].length; q++) {
            m.n[m.f[k][q]] = n[fn[k][q]];
         }
      }
      for (int k = s.indexOf("SkinWeights {", i); k > 0; k = s.indexOf("SkinWeights {", k + 10)) {
         c = new Scan(s, k + 13);
         String bone = c.string();
         int count = (int)c.number();
         int[] at = new int[count];
         float[] w = new float[count];
         for (int q = 0; q < count; q++) {
            at[q] = (int)c.number();
         }
         for (int q = 0; q < count; q++) {
            w[q] = c.number();
         }
         float[] r = new float[16];
         for (int q = 0; q < 16; q++) {
            r[q] = c.number();
         }
         m.offset.put(bone, new float[] {r[0], r[4], r[8], r[12], r[1], r[5], r[9], r[13], r[2], r[6], r[10], r[14]});
         m.at.put(bone, at);
         m.w.put(bone, w);
      }
      int out = 0;
      for (int[] f : m.f) {
         float[] g = cross(m.v[f[0]], m.v[f[1]], m.v[f[2]]), q = m.n[f[0]];
         out += g[0] * q[0] + g[1] * q[1] + g[2] * q[2] > 0F ? 1 : -1;
      }
      m.flip = out < 0;
      return m;
   }

   private static void frames(String s) {
      ArrayList<String> up = new ArrayList<>();
      int from = s.indexOf("Frame Dummy01");
      for (String line : s.substring(from).split("\n")) {
         String t = line.trim();
         if (t.startsWith("Mesh ")) {
            break;
         }
         if (t.startsWith("Frame ")) {
            String name = t.substring(6, t.indexOf('{')).trim(), top = "";
            for (String u : up) {
               top = u.isEmpty() ? top : u;
            }
            PARENT.put(name, top);
            up.add(name);
         } else {
            for (char ch : t.toCharArray()) {
               if (ch == '{') {
                  up.add("");
               } else if (ch == '}' && !up.isEmpty()) {
                  up.remove(up.size() - 1);
               }
            }
         }
      }
   }

   static float[] cross(float[] a, float[] b, float[] c) {
      float x = b[0] - a[0], y = b[1] - a[1], z = b[2] - a[2], u = c[0] - a[0], v = c[1] - a[1], w = c[2] - a[2];
      return new float[] {y * w - z * v, z * u - x * w, x * v - y * u};
   }

   static final class Scan {
      final String s;
      int i;

      Scan(String s, int i) {
         this.s = s;
         this.i = i;
      }

      float number() {
         while ("+-.0123456789".indexOf(this.s.charAt(this.i)) < 0) {
            this.i++;
         }
         int a = this.i;
         while ("+-.0123456789eE".indexOf(this.s.charAt(this.i)) >= 0) {
            this.i++;
         }
         return Float.parseFloat(this.s.substring(a, this.i));
      }

      String string() {
         int a = this.s.indexOf('"', this.i) + 1, b = this.s.indexOf('"', a);
         this.i = b + 1;
         return this.s.substring(a, b);
      }

      float[][] vectors() {
         float[][] v = new float[(int)this.number()][3];
         for (float[] q : v) {
            for (int k = 0; k < 3; k++) {
               q[k] = this.number();
            }
         }
         return v;
      }

      int[][] faces() {
         int[][] f = new int[(int)this.number()][];
         for (int k = 0; k < f.length; k++) {
            f[k] = new int[(int)this.number()];
            for (int q = 0; q < f[k].length; q++) {
               f[k][q] = (int)this.number();
            }
         }
         return f;
      }
   }

   static boolean below(String bone, String top) {
      for (String b = bone; b != null && !b.isEmpty(); b = PARENT.get(b)) {
         if (b.equals(top)) {
            return true;
         }
      }
      return false;
   }

   static float[] place(Mesh body, String bone) {
      float[] b = LimbCut.inverse(body.offset.get(bone));
      return new float[] {b[3], b[7], b[11]};
   }

   /** The mesh skinned: {@code first} for the limb's first bone, {@code below} for the rest of it, {@code rest} for everything else; null = as modelled. */
   static float[][] skin(Mesh m, String top, float[] first, float[] below, float[] rest) {
      float[][] out = new float[m.v.length][3];
      float[] sum = new float[m.v.length];
      for (String bone : m.offset.keySet()) {
         float[] t = below(bone, top) ? bone.equals(top) ? first : below : rest;
         int[] at = m.at.get(bone);
         float[] w = m.w.get(bone);
         for (int i = 0; i < at.length; i++) {
            float[] v = m.v[at[i]];
            for (int k = 0; k < 3; k++) {
               out[at[i]][k] += w[i] * (t == null ? v[k] : t[k * 4] * v[0] + t[k * 4 + 1] * v[1] + t[k * 4 + 2] * v[2] + t[k * 4 + 3]);
            }
            sum[at[i]] += w[i];
         }
      }
      for (int i = 0; i < out.length; i++) {
         for (int k = 0; k < 3; k++) {
            out[i][k] = sum[i] > 0F ? out[i][k] / sum[i] : m.v[i][k];
         }
      }
      return out;
   }

   static final int W = 420;
   static BufferedImage image;
   static float[] depth;
   static int tileX, tileY;

   static void draw(Mesh m, float[][] v, int colour, float yaw, float pitch, float[] centre, float scale) {
      float cy = (float)Math.cos(yaw), sy = (float)Math.sin(yaw), cp = (float)Math.cos(pitch), sp = (float)Math.sin(pitch);
      float[][] s = new float[v.length][3];
      for (int i = 0; i < v.length; i++) {
         float x = v[i][0] - centre[0], y = v[i][1] - centre[1], z = v[i][2] - centre[2], a = x * cy + z * sy, b = -x * sy + z * cy;
         s[i][0] = W / 2F + a * scale;
         s[i][1] = W / 2F - (y * cp - b * sp) * scale;
         s[i][2] = y * sp + b * cp; // towards the camera
      }
      for (int[] f : m.f) {
         for (int q = 2; q < f.length; q++) {
            float[] a = s[f[0]], b = s[f[q - 1]], c = s[f[q]];
            float area = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]); // y down
            if (m.flip ? area <= 0F : area >= 0F) {
               continue;
            }
            float[] g = cross(v[f[0]], v[f[q - 1]], v[f[q]]);
            float n = (float)Math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]), light = n < 1.0E-12F ? 0.7F : 0.55F + 0.45F * Math.abs(g[1] * 0.75F + g[0] * 0.45F + g[2] * 0.48F) / n;
            int rgb = (int)((colour >> 16 & 255) * light) << 16 | (int)((colour >> 8 & 255) * light) << 8 | (int)((colour & 255) * light);
            int x0 = Math.max(0, (int)Math.min(a[0], Math.min(b[0], c[0]))), x1 = Math.min(W - 1, (int)Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))));
            int y0 = Math.max(0, (int)Math.min(a[1], Math.min(b[1], c[1]))), y1 = Math.min(W - 1, (int)Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))));
            for (int y = y0; y <= y1; y++) {
               for (int x = x0; x <= x1; x++) {
                  float px = x + 0.5F, py = y + 0.5F;
                  float u = ((b[0] - px) * (c[1] - py) - (b[1] - py) * (c[0] - px)) / area, w = ((c[0] - px) * (a[1] - py) - (c[1] - py) * (a[0] - px)) / area, t = 1F - u - w;
                  if (u < 0F || w < 0F || t < 0F) {
                     continue;
                  }
                  float d = u * a[2] + w * b[2] + t * c[2];
                  if (d > depth[y * W + x]) {
                     depth[y * W + x] = d;
                     image.setRGB(tileX + x, tileY + y, rgb);
                  }
               }
            }
         }
      }
   }

   public static void main(String[] args) throws Exception {
      Path dir = Path.of(System.getProperty("pz", "/games/steamapps/common/ProjectZomboid/projectzomboid"), "media/models_X/Skinned");
      List<Mesh> all = new ArrayList<>();
      all.add(load(dir.resolve("MaleBody.x"), 0xC9A890));
      int[] dye = {0x5070A0, 0x607050, 0x907050, 0x505050};
      for (int i = 1; i < args.length; i++) {
         all.add(load(dir.resolve(args[i]), dye[(i - 1) % dye.length]));
      }
      Mesh body = all.get(0);
      int[] parts = {2, 7, 8, 3, 4};
      image = new BufferedImage(W * 4, W * parts.length, BufferedImage.TYPE_INT_RGB);
      for (int r = 0; r < parts.length; r++) {
         int p = parts[r];
         String top = LimbCut.BONE[p];
         float[] j = place(body, top), to = LimbCut.NEXT[p] == null ? place(body, LimbCut.STUMP[p]) : place(body, LimbCut.NEXT[p]);
         if (LimbCut.NEXT[p] == null) {
            for (int k = 0; k < 3; k++) {
               to[k] = 2F * j[k] - to[k];
            }
         }
         float end = 0.15F;
         for (String b : body.offset.keySet()) {
            if (below(b, top)) {
               float[] q = place(body, b);
               end = Math.max(end, (float)Math.sqrt((q[0] - j[0]) * (q[0] - j[0]) + (q[1] - j[1]) * (q[1] - j[1]) + (q[2] - j[2]) * (q[2] - j[2])));
            }
         }
         if (r == 0) {
            System.out.println("neck " + java.util.Arrays.toString(place(body, "Bip01_Neck")));
         }
         System.out.println(top + " joint " + java.util.Arrays.toString(j) + " next " + java.util.Arrays.toString(to) + " end " + end);
         LimbCut.Shape s = new LimbCut.Shape(p, j, to, end);
         float[] none = null;
         for (int c = 0; c < 4; c++) {
            tileX = c * W;
            tileY = r * W;
            depth = new float[W * W];
            java.util.Arrays.fill(depth, -1.0E9F);
            for (int y = 0; y < W; y++) {
               for (int x = 0; x < W; x++) {
                  image.setRGB(tileX + x, tileY + y, 0x7C8278);
               }
            }
            float yaw = (float)Math.toRadians(c % 2 == 0 ? 35 : 215), pitch = (float)Math.toRadians(30), scale = W * Float.parseFloat(System.getProperty("zoom", "1.3"));
            if (c < 2) {
               for (Mesh m : all) {
                  draw(m, skin(m, top, s.first, s.below, none), m.colour, yaw, pitch, j, scale);
               }
               draw(body, skin(body, top, s.capBody[0], s.capBody[1], s.restBody), 0x7A1410, yaw, pitch, j, scale);
               draw(body, skin(body, top, s.boneBody[0], s.boneBody[1], s.restBody), 0xE0CDB0, yaw, pitch, j, scale);
            } else {
               for (Mesh m : all) {
                  draw(m, skin(m, top, none, none, s.rest), m.colour, yaw, pitch, j, scale);
               }
               draw(body, skin(body, top, s.capLimb[0], s.capLimb[1], s.restLimb), 0x7A1410, yaw, pitch, j, scale);
               draw(body, skin(body, top, s.boneLimb[0], s.boneLimb[1], s.restLimb), 0xE0CDB0, yaw, pitch, j, scale);
            }
         }
      }
      javax.imageio.ImageIO.write(image, "png", new java.io.File(args[0]));
   }
}
