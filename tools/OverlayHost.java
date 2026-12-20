package pzopt;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * The performance overlay's panel with made-up numbers, drawn to a PNG without the game: to look at the design at any
 * resolution and text size after a change to pzopt.ProfPanel / ProfFont.
 *
 * <pre>javac -cp build/classes:$PZ_DIR/projectzomboid.jar -d /tmp/ovh tools/OverlayHost.java tests/pzopt/OverlaySample.java
 * java -cp /tmp/ovh:build/classes:$PZ_DIR/projectzomboid.jar pzopt.OverlayHost out.png 2560x1440 [scale=1.25] [bg=shot.png]
 *      [corner=br] [only=fps|default] [mods=40] [nomods] [below] [wide]</pre>
 */
public class OverlayHost {
   public static void main(String[] a) throws Exception {
      System.setProperty("java.awt.headless", "true");
      String[] wh = a[1].split("x");
      int w = Integer.parseInt(wh[0]), h = Integer.parseInt(wh[1]), mods = 14;
      float scale = 1F;
      BufferedImage bg = null;
      String corner = "tl", only = "";
      boolean below = false, wide = false, colour = false, fpsOnly = false;
      String recorder = ""; // card | cardprev | badge: the recorder's result card (with the previous one) or its badge
      for (int i = 2; i < a.length; i++) {
         String v = a[i].substring(a[i].indexOf('=') + 1);
         if (a[i].startsWith("scale=")) scale = Float.parseFloat(v);
         else if (a[i].startsWith("bg=")) bg = ImageIO.read(new File(v));
         else if (a[i].startsWith("corner=")) corner = v;
         else if (a[i].startsWith("only=")) only = v;
         else if (a[i].startsWith("mods=")) mods = Integer.parseInt(v);
         else if (a[i].equals("nomods")) mods = 0;
         else if (a[i].equals("below")) below = true;
         else if (a[i].equals("wide")) wide = true;
         else if (a[i].equals("color")) colour = true;
         else if (a[i].equals("fpsonly")) fpsOnly = true;
         else if (a[i].equals("card") || a[i].equals("cardprev") || a[i].equals("badge")) recorder = a[i];
      }
      byte[] ttf = Files.readAllBytes(Path.of("src/media/ui/pzopt/fonts/MartianMono-sWdRg.ttf"));
      long t0 = System.nanoTime();
      ProfFont font = ProfFont.forCell(ttf, ProfPanel.cellFor(h, scale));
      ProfPanel.font(font);
      long t1 = System.nanoTime();
      ProfPanel.Data d = OverlaySample.sample(mods);
      d.right = corner.endsWith("r");
      d.bottom = corner.startsWith("b");
      d.flameBelow = below;
      d.flameWide = wide;
      d.fpsOnly = fpsOnly;
      if (colour) { // overlayFpsColor: the default tiers
         d.fpsColor = 0x73FF73FF;
         d.verdictColor = d.verdictTone == 0 ? 0x73FF73FF : d.verdictTone == 1 ? 0xFFCC4DFF : 0xFF7373FF;
      }
      if (only.equals("fps")) {
         d.stats = 1;
         d.graph = 0;
         d.tree = d.flame = d.threads = false;
         d.mods = 0;
         d.verdict = d.power = "";
      } else if (only.equals("default")) {
         d.stats = 2;
         d.flame = d.threads = false;
      }
      ProfPanel p = new ProfPanel();
      if (recorder.equals("badge")) {
         p.layout(d, w, h);
         p.badge("recording 0:12 / 1:00", w, h, new int[] {p.x, p.y, p.w, p.h});
      } else if (!recorder.isEmpty()) {
         OverlayRecorder.Summary now = OverlaySample.recording(1, mods > 0), before = recorder.equals("cardprev") ? OverlaySample.recording(2, mods > 0) : null;
         p.card(now, before, "Zomboid/pzopt/recordings", "F8", w, h);
      } else {
         p.layout(d, w, h);
      }
      long t2 = System.nanoTime();
      System.out.printf("font %.1f ms, layout %.1f ms, %d records, panel %d,%d %dx%d of %dx%d%n", (t1 - t0) / 1e6, (t2 - t1) / 1e6, p.count, p.x, p.y, p.w, p.h, w, h);
      BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
      for (int y = 0; y < h; y++) {
         for (int x = 0; x < w; x++) {
            im.setRGB(x, y, bg != null ? bg.getRGB(x * bg.getWidth() / w, y * bg.getHeight() / h) : 0x4A5A3A + ((x / 40 + y / 40) % 2) * 0x0A0A0A);
         }
      }
      draw(im, font, p.list, p.count);
      if (p.graphN > 0) {
         Random r = new Random(7);
         float[] ms = new float[p.graphN + 1];
         for (int i = 0; i < ms.length; i++) ms[i] = r.nextInt(40) == 0 ? 11F : r.nextInt(12) == 0 ? 6.2F : 4.1F + r.nextFloat() * 0.4F;
         int[] bars = new int[(p.graphN * 2 + 8) * ProfPanel.STRIDE];
         int n = p.bars(new ProfPanel.Frames() {
            public int count() { return p.graphN; }
            public float ms(int i) { return ms[i]; }
            public float gpuMs(int i) { return 1.9F; }
         }, bars, 0, 0);
         draw(im, font, bars, n);
      }
      ImageIO.write(im, "png", new File(a[0]));
   }

   private static void draw(BufferedImage im, ProfFont f, int[] q, int n) {
      for (int i = 0, o = 0; i < n; i++, o += ProfPanel.STRIDE) {
         int c = q[o + 8];
         for (int y = 0; y < q[o + 3]; y++) {
            for (int x = 0; x < q[o + 2]; x++) {
               int px = q[o] + x, py = q[o + 1] + y;
               if (px < 0 || py < 0 || px >= im.getWidth() || py >= im.getHeight()) {
                  throw new IllegalStateException("drawn off the screen: " + px + "," + py);
               }
               int u = q[o + 4] + (q[o + 6] == 1 ? 0 : x), v = q[o + 5] + (q[o + 7] == 1 ? 0 : y);
               float al = (f.atlas[v * ProfFont.ATLAS + u] & 255) / 255F * (c & 255) / 255F;
               int b = im.getRGB(px, py), out = 0;
               for (int s = 16; s >= 0; s -= 8) {
                  out |= Math.round((b >> s & 255) * (1 - al) + (c >>> s + 8 & 255) * al) << s;
               }
               im.setRGB(px, py, out);
            }
         }
      }
   }
}
