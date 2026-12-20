package pzopt;

import java.util.Arrays;
import java.util.HashMap;

/**
 * The performance overlay's face: Martian Mono semi-wide regular (docs/media-style.md; media/ui/pzopt/fonts, OFL), rasterised here
 * at the exact pixel sizes the panel uses into one coverage atlas. Pure Java on purpose: the game's own UI fonts are bitmap fonts
 * in fixed sizes, its stb library needs a native on every platform and java.awt's font code needs fontconfig on Linux. A TrueType
 * outline is a handful of quadratic curves; {@link #raster} accumulates their signed area per pixel (the exact coverage, no
 * supersampling), which also fills overlapping contours.
 *
 * <p>The face is monospaced, so a size is named by its cell width in pixels (the em is 4/3 of it) and text measures
 * {@code characters * cell}: no width tables, no cache, and columns line up by counting. The heights are stretched by up to half a
 * pixel so the x-height is a whole number of pixels: small text stays sharp without hinting.
 *
 * <p>No game class is used: the panel's tests and its offline host (tools/OverlayHost.java) draw with the same atlas.
 */
final class ProfFont {
   static final int ATLAS = 1024;
   /** Characters rasterised: ASCII, Latin-1, Cyrillic (mod names), and the punctuation and arrows the panel writes. */
   private static final int[][] RANGES = {{33, 126}, {0xA1, 0xFF}, {0x401, 0x45F}, {0x2010, 0x2026}, {0x2190, 0x2193}, {0x2212, 0x2212}};

   /** The read-out's large size: a frame rate. */
   private static final int[][] FIGURES = {{'-', '-'}, {'0', '9'}};

   private final byte[] ttf;
   private final int glyf, hmtx, longMetrics, glyphs;
   private final int[] loca;
   private final HashMap<Integer, Integer> cmap = new HashMap<>();
   private final float em;

   /** Coverage, row-major, {@link #ATLAS} square; (1, 1) is inside a solid block: the texel every plain rectangle is drawn with. */
   final byte[] atlas = new byte[ATLAS * ATLAS];
   private int penX = 6, penY = 1, shelf = 4;

   /** The three sizes one panel is written in, for a body text of {@link #cell} pixels a character; null until {@link #forCell}. */
   int cell;
   Size body, small, big;

   /** The face rasterised for a panel (tens of milliseconds: never on the game thread). */
   static ProfFont forCell(byte[] ttf, int cell) {
      ProfFont f = new ProfFont(ttf);
      f.cell = cell;
      f.body = f.size(cell, RANGES);
      f.small = f.size(Math.max(7, Math.round(cell * 0.82F)), RANGES);
      f.big = f.size(cell * 2, FIGURES);
      return f;
   }

   /** One pixel size of the face. */
   static final class Size {
      final int cell;
      /** Pixels from the top of the line box to the baseline, and the line box's own height (ascender to descender). */
      final int ascent, height, cap;
      /** Per character: atlas x, atlas y, width, height, x offset from the cell's left, y offset from the baseline (up = negative). */
      private final HashMap<Integer, int[]> glyphs = new HashMap<>();

      Size(int cell, int ascent, int height, int cap) {
         this.cell = cell;
         this.ascent = ascent;
         this.height = height;
         this.cap = cap;
      }

      /** The glyph's box in the atlas, or null for a blank; a character the face lacks draws as '?'. */
      int[] glyph(int cp) {
         if (cp <= ' ' || cp == 0xA0) {
            return null;
         }
         int[] g = glyphs.get(cp);
         return g != null ? g : glyphs.get((int)'?');
      }

      int width(String s) {
         return s.codePointCount(0, s.length()) * cell;
      }
   }

   ProfFont(byte[] ttf) {
      this.ttf = ttf;
      HashMap<String, Integer> tables = new HashMap<>();
      for (int i = 0, n = u16(4); i < n; i++) {
         int r = 12 + 16 * i;
         tables.put(new String(ttf, r, 4, java.nio.charset.StandardCharsets.US_ASCII), i32(r + 8));
      }
      int head = tables.get("head"), maxp = tables.get("maxp"), hhea = tables.get("hhea"), locaAt = tables.get("loca");
      this.glyf = tables.get("glyf");
      this.hmtx = tables.get("hmtx");
      this.em = u16(head + 18);
      this.longMetrics = u16(hhea + 34);
      this.glyphs = u16(maxp + 4);
      boolean longLoca = u16(head + 50) != 0;
      this.loca = new int[glyphs + 1];
      for (int i = 0; i <= glyphs; i++) {
         loca[i] = longLoca ? i32(locaAt + 4 * i) : 2 * u16(locaAt + 2 * i);
      }
      readCmap(tables.get("cmap"));
      for (int y = 0; y < 4; y++) {
         Arrays.fill(atlas, y * ATLAS, y * ATLAS + 4, (byte)255);
      }
   }

   /** The ranges' characters at this cell width, packed into the atlas. */
   private Size size(int cell, int[][] ranges) {
      float px = cell / (advance(cmap.get((int)'0')) / em); // the em in pixels
      float sx = px / em;
      float xh = height('x') * sx;
      float sy = sx * Math.max(1, Math.round(xh)) / xh;
      int cap = Math.round(height('H') * sy);
      int ascent = Math.round(px * 0.98f), height = Math.round(px * 1.22f);
      Size s = new Size(cell, ascent, height, cap);
      for (int[] r : ranges) {
         for (int cp = r[0]; cp <= r[1]; cp++) {
            Integer g = cmap.get(cp);
            if (g != null) {
               int[] box = raster(g, sx, sy);
               if (box != null) {
                  s.glyphs.put(cp, box);
               }
            }
         }
      }
      return s;
   }

   /** Whether every character of the text has a glyph (a Chinese mod name has not: the panel then shows the mod's id). */
   boolean covers(String s) {
      return s.codePoints().allMatch(cp -> cp == ' ' || inRanges(cp) && cmap.containsKey(cp));
   }

   static boolean inRanges(int cp) {
      for (int[] r : RANGES) {
         if (cp >= r[0] && cp <= r[1]) {
            return true;
         }
      }
      return false;
   }

   // ------------------------------------------------------------------ the file

   private int u16(int at) {
      return (ttf[at] & 255) << 8 | ttf[at + 1] & 255;
   }

   private int s16(int at) {
      return (short)u16(at);
   }

   private int i32(int at) {
      return u16(at) << 16 | u16(at + 2);
   }

   private int advance(int glyph) {
      return u16(hmtx + 4 * Math.min(glyph, longMetrics - 1));
   }

   private float height(char c) {
      int at = glyf + loca[cmap.get((int)c)];
      return s16(at + 8);
   }

   private void readCmap(int at) {
      for (int i = 0, n = u16(at + 2); i < n; i++) {
         int t = at + i32(at + 4 + 8 * i + 4);
         if (u16(t) == 4) {
            int segs = u16(t + 6) / 2;
            for (int k = 0; k < segs; k++) {
               int end = u16(t + 14 + 2 * k), start = u16(t + 16 + 2 * segs + 2 * k), delta = u16(t + 16 + 4 * segs + 2 * k);
               int roAt = t + 16 + 6 * segs + 2 * k, ro = u16(roAt);
               for (int c = start; c <= end && c != 0xFFFF; c++) {
                  int g = ro == 0 ? c + delta & 0xFFFF : u16(roAt + ro + 2 * (c - start));
                  if (ro != 0 && g != 0) {
                     g = g + delta & 0xFFFF;
                  }
                  if (g != 0 && g < glyphs) {
                     cmap.putIfAbsent(c, g);
                  }
               }
            }
         }
      }
   }

   // ------------------------------------------------------------------ outlines to coverage

   private interface Line {
      void to(float x0, float y0, float x1, float y1);
   }

   /** The glyph's outline as straight segments in font units, composites resolved ({@code a b c d e f}: their placement). */
   private void outline(int g, float a, float b, float c, float d, float e, float f, Line out, int depth) {
      if (g < 0 || g >= glyphs || loca[g] == loca[g + 1] || depth > 4) {
         return;
      }
      int at = glyf + loca[g], contours = s16(at);
      int p = at + 10;
      if (contours < 0) {
         int flags;
         do {
            flags = u16(p);
            int part = u16(p + 2);
            p += 4;
            float dx, dy;
            if ((flags & 1) != 0) {
               dx = s16(p);
               dy = s16(p + 2);
               p += 4;
            } else {
               dx = ttf[p];
               dy = ttf[p + 1];
               p += 2;
            }
            if ((flags & 2) == 0) {
               dx = dy = 0F; // matched points: not used by this face
            }
            float pa = 1F, pb = 0F, pc = 0F, pd = 1F;
            if ((flags & 8) != 0) {
               pa = pd = s16(p) / 16384F;
               p += 2;
            } else if ((flags & 0x40) != 0) {
               pa = s16(p) / 16384F;
               pd = s16(p + 2) / 16384F;
               p += 4;
            } else if ((flags & 0x80) != 0) {
               pa = s16(p) / 16384F;
               pb = s16(p + 2) / 16384F;
               pc = s16(p + 4) / 16384F;
               pd = s16(p + 6) / 16384F;
               p += 8;
            }
            outline(part, a * pa + c * pb, b * pa + d * pb, a * pc + c * pd, b * pc + d * pd, a * dx + c * dy + e, b * dx + d * dy + f, out, depth + 1);
         } while ((flags & 0x20) != 0);
         return;
      }
      int n = u16(p + 2 * contours - 2) + 1;
      int ends = p;
      p += 2 * contours;
      p += 2 + u16(p);
      int[] fl = new int[n];
      for (int i = 0; i < n;) {
         int v = ttf[p++] & 255, times = (v & 8) != 0 ? (ttf[p++] & 255) + 1 : 1;
         while (times-- > 0 && i < n) {
            fl[i++] = v;
         }
      }
      int[] xs = new int[n], ys = new int[n];
      p = coordinates(p, fl, xs, 2, 16);
      coordinates(p, fl, ys, 4, 32);
      float[] px = new float[n], py = new float[n];
      for (int i = 0; i < n; i++) {
         px[i] = a * xs[i] + c * ys[i] + e;
         py[i] = b * xs[i] + d * ys[i] + f;
      }
      for (int k = 0, first = 0; k < contours; k++) {
         int last = u16(ends + 2 * k);
         contour(fl, px, py, first, last, out);
         first = last + 1;
      }
   }

   private int coordinates(int p, int[] fl, int[] out, int shortBit, int sameBit) {
      int v = 0;
      for (int i = 0; i < out.length; i++) {
         if ((fl[i] & shortBit) != 0) {
            int d = ttf[p++] & 255;
            v += (fl[i] & sameBit) != 0 ? d : -d;
         } else if ((fl[i] & sameBit) == 0) {
            v += s16(p);
            p += 2;
         }
         out[i] = v;
      }
      return p;
   }

   private static void contour(int[] fl, float[] x, float[] y, int first, int last, Line out) {
      int n = last - first + 1;
      if (n < 2) {
         return;
      }
      // the start: an on-curve point, or the middle of two off-curve ones
      float sx, sy;
      int from;
      if ((fl[first] & 1) != 0) {
         sx = x[first];
         sy = y[first];
         from = 1;
      } else if ((fl[last] & 1) != 0) {
         sx = x[last];
         sy = y[last];
         from = 0;
      } else {
         sx = (x[first] + x[last]) / 2F;
         sy = (y[first] + y[last]) / 2F;
         from = 0;
      }
      float cx = sx, cy = sy, qx = 0F, qy = 0F;
      boolean control = false;
      for (int i = from; i < n; i++) {
         int k = first + i;
         if ((fl[k] & 1) != 0) {
            if (control) {
               curve(cx, cy, qx, qy, x[k], y[k], out);
            } else {
               out.to(cx, cy, x[k], y[k]);
            }
            cx = x[k];
            cy = y[k];
            control = false;
         } else {
            if (control) {
               float mx = (qx + x[k]) / 2F, my = (qy + y[k]) / 2F;
               curve(cx, cy, qx, qy, mx, my, out);
               cx = mx;
               cy = my;
            }
            qx = x[k];
            qy = y[k];
            control = true;
         }
      }
      if (control) {
         curve(cx, cy, qx, qy, sx, sy, out);
      } else {
         out.to(cx, cy, sx, sy);
      }
   }

   private static void curve(float x0, float y0, float qx, float qy, float x1, float y1, Line out) {
      float px = x0, py = y0;
      for (int i = 1; i <= 8; i++) {
         float t = i / 8F, u = 1F - t;
         float nx = u * u * x0 + 2F * u * t * qx + t * t * x1, ny = u * u * y0 + 2F * u * t * qy + t * t * y1;
         out.to(px, py, nx, ny);
         px = nx;
         py = ny;
      }
   }

   /** Rasterises one glyph into the atlas; its box as {@link Size#glyphs} holds it, null for an empty outline or a full atlas. */
   private int[] raster(int g, float sx, float sy) {
      float[] b = {1e9F, 1e9F, -1e9F, -1e9F};
      outline(g, sx, 0F, 0F, -sy, 0F, 0F, (x0, y0, x1, y1) -> {
         b[0] = Math.min(b[0], Math.min(x0, x1));
         b[1] = Math.min(b[1], Math.min(y0, y1));
         b[2] = Math.max(b[2], Math.max(x0, x1));
         b[3] = Math.max(b[3], Math.max(y0, y1));
      }, 0);
      if (b[2] <= b[0]) {
         return null;
      }
      int ox = (int)Math.floor(b[0]), oy = (int)Math.floor(b[1]);
      int w = (int)Math.ceil(b[2]) - ox, h = (int)Math.ceil(b[3]) - oy;
      if (penX + w + 2 > ATLAS) {
         penX = 1;
         penY += shelf + 2;
         shelf = 0;
      }
      if (penY + h + 1 > ATLAS) {
         return null;
      }
      float[] acc = new float[(w + 2) * (h + 1)];
      int stride = w + 2;
      outline(g, sx, 0F, 0F, -sy, -ox, -oy, (x0, y0, x1, y1) -> accumulate(acc, stride, h, x0, y0, x1, y1), 0);
      for (int y = 0; y < h; y++) {
         float sum = 0F;
         for (int x = 0; x < w; x++) {
            sum += acc[y * stride + x];
            atlas[(penY + y) * ATLAS + penX + x] = (byte)Math.round(255F * Math.min(1F, Math.abs(sum)));
         }
      }
      int[] box = {penX, penY, w, h, ox, oy};
      penX += w + 2;
      shelf = Math.max(shelf, h);
      return box;
   }

   /** Adds one edge's signed area to the accumulation buffer: a running sum along a row is then the coverage. */
   private static void accumulate(float[] acc, int stride, int h, float x0, float y0, float x1, float y1) {
      if (y0 == y1) {
         return;
      }
      float dir = 1F;
      if (y0 > y1) {
         dir = -1F;
         float t = x0;
         x0 = x1;
         x1 = t;
         t = y0;
         y0 = y1;
         y1 = t;
      }
      float dxdy = (x1 - x0) / (y1 - y0), x = x0;
      for (int y = Math.max(0, (int)y0); y < Math.min(h, (int)Math.ceil(y1)); y++) {
         int row = y * stride;
         float dy = Math.min(y + 1, y1) - Math.max(y, y0);
         float next = x + dxdy * dy, d = dy * dir;
         float l = Math.max(0F, Math.min(x, next)), r = Math.max(0F, Math.max(x, next));
         int li = Math.min((int)l, stride - 2), ri = Math.min((int)Math.ceil(r), stride - 1);
         if (ri <= li + 1) {
            float mid = (l + r) / 2F - li;
            acc[row + li] += d - d * mid;
            acc[row + li + 1] += d * mid;
         } else {
            float s = 1F / (r - l), lf = l - li, a0 = 0.5F * s * (1F - lf) * (1F - lf), rf = r - ri + 1F, am = 0.5F * s * rf * rf;
            acc[row + li] += d * a0;
            if (ri == li + 2) {
               acc[row + li + 1] += d * (1F - a0 - am);
            } else {
               float a1 = s * (1.5F - lf);
               acc[row + li + 1] += d * (a1 - a0);
               for (int xi = li + 2; xi < ri - 1; xi++) {
                  acc[row + xi] += d * s;
               }
               float a2 = a1 + (ri - li - 3) * s;
               acc[row + ri - 1] += d * (1F - a2 - am);
            }
            acc[row + ri] += d * am;
         }
         x = next;
      }
   }
}
