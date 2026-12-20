package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** The overlay's face rasterises and packs; the panel fits every screen, corner and set of elements, and stays steady. */
public class ProfPanelTest {
   public static void main(String[] args) throws Exception {
      byte[] ttf = Files.readAllBytes(Path.of("src/media/ui/pzopt/fonts/MartianMono-sWdRg.ttf"));
      int records = 0;
      for (int cell = 8; cell <= 27; cell++) {
         ProfFont f = ProfFont.forCell(ttf, cell);
         for (char c : "AZaz09%.,:()/-Жя—…→é".toCharArray()) {
            for (ProfFont.Size s : new ProfFont.Size[] {f.body, f.small}) {
               int[] g = s.glyph(c);
               Check.check(g != null && (c == '?' || g != s.glyph('?')), "cell " + cell + ": no glyph for " + c);
               Check.check(g[0] >= 1 && g[0] + g[2] <= ProfFont.ATLAS && g[1] + g[3] <= ProfFont.ATLAS, "cell " + cell + ": " + c + " outside the atlas");
            }
         }
         for (char c = '0'; c <= '9'; c++) {
            Check.check(f.big.glyph(c) != null, "cell " + cell + ": no big " + c);
         }
         // ink: an l is mostly full pixels, a full stop has some, a blank none
         int[] l = f.body.glyph('H');
         int most = 0;
         for (int y = 0; y < l[3]; y++) {
            for (int x = 0; x < l[2]; x++) {
               most = Math.max(most, f.atlas[(l[1] + y) * ProfFont.ATLAS + l[0] + x] & 255);
            }
         }
         Check.check(most > 200, "cell " + cell + ": H is faint, " + most);
         Check.check(f.body.glyph(' ') == null && (f.atlas[ProfFont.ATLAS + 1] & 255) == 255, "blank and the solid texel");
      }
      ProfPanel.font(ProfFont.forCell(ttf, 9));
      Check.check(ProfPanel.writable("Мод погоды - Café") && !ProfPanel.writable("汽车模组"), "what the face can write");
      Check.check(ProfPanel.fit("abcdefgh", 6).equals("abc...") && ProfPanel.fit("abc", 3).equals("abc") && ProfPanel.fit("abcdefgh", 4).isEmpty(), "fit");

      int[][] screens = {{640, 480}, {800, 600}, {1280, 720}, {1280, 800}, {1920, 1080}, {3440, 1440}, {5120, 2160}, {1080, 1920}};
      Random r = new Random(1);
      for (int[] s : screens) {
         for (float scale : new float[] {0.8F, 1F, 1.5F}) {
            ProfPanel.font(ProfFont.forCell(ttf, ProfPanel.cellFor(s[1], scale)));
            for (int i = 0; i < 60; i++) {
               ProfPanel.Data d = OverlaySample.random(r);
               ProfPanel p = new ProfPanel();
               String what = s[0] + "x" + s[1] + " scale " + scale + " case " + i;
               if (!p.layout(d, s[0], s[1])) {
                  continue;
               }
               records++;
               inside(p.list, p.count, p, s, what);
               if (p.graphN > 0) {
                  int[] bars = new int[(p.graphN * 2 + 8) * ProfPanel.STRIDE];
                  int n = p.bars(OverlaySample.frames(p.graphN, r), bars, 0, 0);
                  inside(bars, n, p, s, what + " bars");
                  inside(bars, p.plot(bars, 0, 0), p, s, what + " plot");
               }
               int w = p.w, h = p.h;
               d.rows = d.rows.subList(0, Math.min(2, d.rows.size())); // fewer rows: the panel keeps its size
               p.layout(d, s[0], s[1]);
               Check.check(d.rows.isEmpty() || p.w == w && p.h == h, what + ": steady " + w + "x" + h + " -> " + p.w + "x" + p.h);
            }
         }
      }
      Check.check(records > 1000, "laid out " + records);
      System.out.println("ProfPanelTest ok, " + records + " panels");
   }

   private static void inside(int[] q, int n, ProfPanel p, int[] s, String what) {
      for (int i = 0; i < n; i++) {
         int o = i * ProfPanel.STRIDE;
         Check.check(q[o] >= 0 && q[o + 1] >= 0 && q[o] + q[o + 2] <= s[0] && q[o + 1] + q[o + 3] <= s[1], what + ": record " + i + " off the screen " + q[o] + "," + q[o + 1] + " " + q[o + 2] + "x" + q[o + 3]);
         Check.check(q[o] >= p.x - 2 && q[o + 1] >= p.y - 2 && q[o] + q[o + 2] <= p.x + p.w + 2 && q[o + 1] + q[o + 3] <= p.y + p.h + 2, what + ": record " + i + " outside the panel " + q[o] + "," + q[o + 1] + " " + q[o + 2] + "x" + q[o + 3] + " of " + p.x + "," + p.y + " " + p.w + "x" + p.h);
      }
   }
}
