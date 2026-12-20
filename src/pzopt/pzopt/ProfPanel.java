package pzopt;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * The performance overlay's panels (2026-12-20), laid out into a list of rectangles and glyphs; {@link Overlay} measures, draws the
 * list and knows the game, this class does not (tools/OverlayHost.java and tests/pzopt/ProfPanelTest draw it offline).
 *
 * <p><b>The design</b> is the profiler of the sister project for Monster Hunter: World (MHW_Optimization, opt/profiler and
 * opt/overlay), which is itself docs/media-style.md: one face (Martian Mono, {@link ProfFont}), no hues, black blocks over the
 * game. White is the thing to read, grey what explains it. Where a colour used to mean something: "look here" is underlined, "this
 * is the problem" (and time spent waiting) is dark on a white block; frame bars and flame boxes are steps of one grey ladder.
 *
 * <p><b>The blocks.</b> The read-out (frame rate, frame time, p99), under it the statistics, the verdict and the frame graph, then
 * the game-thread tree and the thread table; in a second column the game-thread flame graph, the mod Lua table and the mod Lua
 * flame graph. A screen too narrow for two columns puts everything into one. Nothing is drawn past the screen: the frame graph
 * shows fewer frames, tables end in "... N more", flame graphs lose their top rows. Blocks keep the most rows they have shown
 * until the overlay is hidden, so the panel does not jump with every refresh.
 */
final class ProfPanel {
   // ---- the colour roles of docs/media-style.md, RRGGBBAA
   static final int WHITE = 0xF0F0F4FF, GREY = 0x96969CFF, CAPTION = 0xBEBEC4FF, DIM = 0x86868CFF, INK = 0x0B0B0EFF;
   static final int BLOCK = 0x000000C8, RULE = 0x3C3C42FF, PLOT = 0x0B0B0EE0, TRACK = 0x202025FF;
   /** The frame graph: under 1.1x the budget, under 2x, above; the GPU's share at the foot of each bar. */
   static final int BAR_OK = 0x6E6E74FF, BAR_LATE = 0xBEBEC4FF, BAR_SLOW = 0xFFFFFFFF, BAR_GPU = 0x3A3A40FF;

   // ---- flame graph box tones (steps of the grey ladder)
   static final int T_ROOT = 0, T_MOD = 1, T_EVENT = 2, T_MOD_FN = 3, T_GAME_FN = 4, T_JAVA = 5;
   static final int T_UPDATE = 6, T_RENDER = 7, T_LIGHTING = 8, T_PZOPT = 9, T_OTHER = 10;
   private static final int[] TONES = {0x96969C, 0xF0F0F4, 0xBEBEC4, 0x9C9CA2, 0x46464D, 0x2A2A30, 0x96969C, 0xBEBEC4, 0x6E6E74, 0xF0F0F4, 0x56565C};

   /** A flame graph box: its span in fractions of the width, its row (0 = the root, drawn at the bottom). */
   static final class Box {
      final float x0, x1;
      final int depth, tone;
      final String name;

      Box(float x0, float x1, int depth, String name, int tone) {
         this.x0 = x0;
         this.x1 = x1;
         this.depth = depth;
         this.name = name;
         this.tone = tone;
      }
   }

   /** The frame ring the graph reads while it is drawn (i = 1: the newest frame). */
   interface Frames {
      int count();

      float ms(int i);

      float gpuMs(int i);
   }

   /** Everything the panel shows, filled by {@link Overlay} at each refresh. */
   static final class Data {
      // what is switched on
      int stats; // 0 off, 1 the read-out, 2 + the frame-time tail, 3 + the loads
      int graph; // frames, 0 = off
      boolean tree, flame, flameWide, flameBelow, modFlame, threads;
      int mods, modFunctions, flameDepth;
      boolean right, bottom; // the corner
      // frame times
      boolean waiting; // no frame measured yet
      float fps, mean, p50, p99, p999, max, low1, jitter, budgetMs;
      int spikes, frames, seconds, cap;
      int fpsColor = WHITE;
      String capNote = "";
      // loads, per cent; gpu < 0 = not measured
      float gpu, game, render, process, machine, heapUsed, heapMax;
      int cores;
      String power = "";
      String verdict = "";
      int verdictTone; // 0 fine, 1 underlined, 2 inverted
      boolean fpsOnly; // overlayFpsOnly: the panel is the fps number alone
      int verdictColor; // 0 = monochrome (the tone); else overlayFpsColor's colour for the line, drawn plain
      // the game thread
      int stacks;
      float waitPct;
      List<GameThreadProfile.Row> rows = List.of();
      List<Box> flameBoxes = List.of();
      String[] threadNames = {};
      float[] threadLoads = {};
      // mods
      ModLuaLive.View lua;
      boolean modsEnabled; // some mod other than ours is on
   }

   /** The face in the sizes of the current screen; set by whoever draws the panel, replaced when the text size changes. */
   private static volatile ProfFont font;

   static void font(ProfFont f) {
      font = f;
   }

   static ProfFont font() {
      return font;
   }

   /** Whether the face can write a text (a mod's name); before it is loaded, whether the text is in the ranges it is built from. */
   static boolean writable(String s) {
      ProfFont f = font;
      return f != null ? f.covers(s) : s.codePoints().allMatch(cp -> cp == ' ' || ProfFont.inRanges(cp));
   }

   /** The body text's cell width for a screen height: 9 px at 1080, 18 at 2160, never under 8. */
   static int cellFor(int screenH, float scale) {
      return Math.max(8, Math.round(screenH / 1080F * 9F * scale));
   }

   // ------------------------------------------------------------------ the list: x, y, w, h, atlas u, v, w, h, RGBA

   static final int STRIDE = 9;
   int[] list = new int[STRIDE * 2048];
   int count;
   /** The panel's box on the screen (all blocks). */
   int x, y, w, h;
   /** The frame graph's plot; {@link #graphN} 0 = none. */
   int graphX, graphY, graphW, graphH, graphN, graphBar;
   float graphTop;
   private float budgetMs;

   private ProfFont.Size body, small, big;
   private int lh, sh, pad, gap, c, readoutW;
   private int clip; // the right edge of the open block: no character goes past it
   private final HashMap<String, Integer> steady = new HashMap<>();
   private int steadyW, steadyH, steadyCell;

   /** Forgets the rows the blocks have kept (the overlay was hidden, a setting changed). */
   void reset() {
      steady.clear();
   }

   /** The most rows a block has shown since {@link #reset}, at most {@code room}. */
   private int keep(String block, int rows, int room) {
      int kept = Math.max(rows, steady.getOrDefault(block, 0));
      steady.put(block, kept);
      return Math.max(0, Math.min(kept, room));
   }

   private void rect(int x, int y, int w, int h, int rgba) {
      if (w > 0 && h > 0) {
         put(x, y, w, h, 1, 1, 1, 1, rgba);
      }
   }

   private int put(int x, int y, int w, int h, int u, int v, int uw, int vh, int rgba) {
      int o = count++ * STRIDE;
      if (o + STRIDE > list.length) {
         list = Arrays.copyOf(list, list.length * 2);
      }
      list[o] = x;
      list[o + 1] = y;
      list[o + 2] = w;
      list[o + 3] = h;
      list[o + 4] = u;
      list[o + 5] = v;
      list[o + 6] = uw;
      list[o + 7] = vh;
      list[o + 8] = rgba;
      return o;
   }

   /** A text on the baseline {@code base}; returns its width. */
   private int text(ProfFont.Size f, int x, int base, String s, int rgba) {
      int at = x;
      for (int i = 0; i < s.length();) {
         int cp = s.codePointAt(i);
         i += Character.charCount(cp);
         int[] g = f.glyph(cp);
         if (g != null && at + f.cell <= clip) {
            put(at + g[4], base + g[5], g[2], g[3], g[0], g[1], g[2], g[3], rgba);
         }
         at += f.cell;
      }
      return at - x;
   }

   private void right(ProfFont.Size f, int xr, int base, String s, int rgba) {
      text(f, xr - f.width(s), base, s, rgba);
   }

   /** The text cut with "..." to a number of cells; empty when not even a few characters fit. */
   static String fit(String s, int cells) {
      if (s.length() <= cells) {
         return s;
      }
      if (cells < 5) {
         return "";
      }
      int cut = cells - 3;
      if (Character.isHighSurrogate(s.charAt(cut - 1))) {
         cut--;
      }
      return s.substring(0, cut).stripTrailing() + "...";
   }

   /** "Look here": the text underlined. */
   private int underlined(ProfFont.Size f, int x, int base, String s, int rgba) {
      int tw = text(f, x, base, s, rgba);
      rect(x, base + Math.max(2, f.cell / 5), Math.min(tw, clip - x), Math.max(1, f.cell / 10), rgba);
      return tw;
   }

   /** "The problem", and waits: dark on a white block. */
   private int inverted(ProfFont.Size f, int x, int base, String s) {
      int p = Math.max(1, f.cell / 4), tw = f.width(s);
      if (x + tw + p > clip) {
         return 0;
      }
      rect(x - p, base - f.cap - p - 1, tw + 2 * p, f.cap + 2 * p + 2 + f.cell / 4, WHITE);
      text(f, x, base, s, INK);
      return tw;
   }

   private static String n2(double v) {
      return String.format(Locale.ROOT, "%.2f", v);
   }

   private static String pc(double v) {
      return String.format(Locale.ROOT, v > 0 && v < 9.95 ? "%.1f %%" : "%.0f %%", v);
   }

   // ------------------------------------------------------------------ layout

   /** Lays the whole panel out for a screen; false = nothing to draw. */
   boolean layout(Data d, int screenW, int screenH) {
      count = 0;
      graphN = readoutW = 0;
      if (screenW != steadyW || screenH != steadyH || font.cell != steadyCell) {
         steadyW = screenW;
         steadyH = screenH;
         steadyCell = font.cell;
         steady.clear();
      }
      metrics();
      budgetMs = d.budgetMs;
      int margin = Math.max(8, c);
      int availW = screenW - 2 * margin, availH = screenH - 2 * margin;
      if (d.fpsOnly) {
         return fpsOnly(d, screenW, screenH, margin);
      }

      boolean mods = d.mods > 0 && d.lua != null && (d.modsEnabled || d.lua.modsRan > 0);
      boolean wantFlame = d.flame && !d.flameBoxes.isEmpty();
      boolean flameRight = wantFlame && !d.flameBelow;
      boolean modFlame = mods && d.modFlame && !d.lua.flame.isEmpty();
      int leftW = Math.min(availW, 84 * c + 2 * pad);
      int rightWant = (d.flameWide ? 130 : 96) * c + 2 * pad, rightMin = 58 * c + 2 * pad;
      int rightW = Math.min(rightWant, availW - leftW - gap);
      boolean second = flameRight || mods;
      boolean two = second && rightW >= rightMin;
      boolean left = d.stats > 0 || d.graph > 0 || !d.verdict.isEmpty() || !d.power.isEmpty() || d.tree || d.threads;
      if (!left) {
         two = false;
      }

      // everything is laid out from (0, 0) down, then moved into the corner
      int y1 = left ? leftColumn(d, 0, 0, leftW, two || !second ? availH : availH * 3 / 5, wantFlame && d.flameBelow) : 0;
      int x2 = two ? leftW + gap : 0, w2 = two ? rightW : leftW;
      int split = count;
      int y2 = second ? rightColumn(d, x2, two ? 0 : y1, w2, availH, flameRight, mods, modFlame) : 0;
      w = two ? leftW + gap + rightW : readoutW > 0 && y1 == list[3] + gap && !second ? readoutW : leftW; // the read-out alone: as wide as it is
      h = Math.min(availH, Math.max(y1, y2) - gap);
      if (count == 0 || h <= 0) {
         return false;
      }
      x = d.right ? screenW - margin - w : margin;
      y = d.bottom ? screenH - margin - h : margin;
      // a column shorter than the panel hangs from the corner's edge; on the right the first column is the outer one
      int dx1 = d.right && two ? rightW + gap : 0, dx2 = d.right && two ? -(leftW + gap) : 0;
      int dy1 = d.bottom && two ? h - (y1 - gap) : 0, dy2 = d.bottom && two ? h - (y2 - gap) : 0;
      for (int i = 0; i < count; i++) {
         int o = i * STRIDE;
         list[o] += x + (i < split ? dx1 : dx2);
         list[o + 1] += y + (i < split ? dy1 : dy2);
      }
      graphX += x + dx1;
      graphY += y + dy1;
      return true;
   }

   private void metrics() {
      ProfFont f = font;
      c = f.cell;
      body = f.body;
      small = f.small;
      big = f.big;
      lh = Math.round(c * 1.95F);
      sh = Math.round(small.cell * 1.95F);
      pad = Math.round(c * 0.9F);
      gap = Math.max(4, c / 2);
   }

   /** A message in the panel's corner instead of the panel: the first line underlined. */
   void notice(String[] lines, boolean right, boolean bottom, int screenW, int screenH) {
      count = 0;
      graphN = 0;
      metrics();
      int margin = Math.max(8, c), cells = 0;
      for (String l : lines) {
         cells = Math.max(cells, l.length());
      }
      w = Math.min(screenW - 2 * margin, cells * c + 2 * pad);
      h = lines.length * lh + 2 * pad;
      x = right ? screenW - margin - w : margin;
      y = bottom ? screenH - margin - h : margin;
      clip = x + w;
      rect(x, y, w, h, BLOCK);
      for (int i = 0; i < lines.length; i++) {
         String l = fit(lines[i], (w - 2 * pad) / c);
         int b = base(body, y + pad + i * lh, lh);
         if (i == 0) {
            underlined(body, x + pad, b, l, WHITE);
         } else {
            text(body, x + pad, b, l, CAPTION);
         }
      }
   }

   /** Opens a block: its background is sized by {@link #close}. Returns the slot. */
   private int open(int x, int y, int w) {
      clip = x + w;
      return put(x, y, w, 1, 1, 1, 1, 1, BLOCK);
   }

   private int close(int slot, int bottom) {
      list[slot + 3] = bottom - list[slot + 1];
      return bottom + gap;
   }

   /** The baseline of a text line whose box starts at {@code y} and is {@code line} high. */
   private static int base(ProfFont.Size f, int y, int line) {
      return y + (line + f.cap) / 2;
   }

   private int leftColumn(Data d, int x, int y, int w, int bottom, boolean flameBelow) {
      int ix = x + pad, iw = w - 2 * pad, cells = iw / c;
      if (d.stats > 0) {
         y = readout(d, x, y, w);
      }
      boolean block = d.stats > 1 || !d.verdict.isEmpty() || d.graph > 0 || !d.power.isEmpty();
      if (block) {
         int slot = open(x, y, w);
         y += pad;
         if (d.stats > 1 && !d.waiting) {
            int at = ix;
            at += text(body, at, base(body, y, lh), String.format(Locale.ROOT, "p50 %.2f   p99 %.2f   p99.9 %.2f   max %.1f ms", d.p50, d.p99, d.p999, d.max), WHITE);
            rest(at, ix + iw, y, String.format(Locale.ROOT, "   %d frames / %d s", d.frames, d.seconds));
            y += lh;
            at = ix + text(body, ix, base(body, y, lh), String.format(Locale.ROOT, "1 %%-low %.0f fps   ", d.low1), WHITE);
            String spikes = String.format(Locale.ROOT, "spikes %d", d.spikes);
            at += d.spikes > 0 ? underlined(body, at, base(body, y, lh), spikes, WHITE) : text(body, at, base(body, y, lh), spikes, WHITE);
            rest(at, ix + iw, y, String.format(Locale.ROOT, " (over 2x the median)   jitter %.2f ms", d.jitter));
            y += lh;
         }
         if (d.stats > 2 && !d.waiting) {
            text(body, ix, base(body, y, lh), fit(String.format(Locale.ROOT, "GPU %s   game thread %.0f %%   render thread %.0f %%",
                  d.gpu < 0 ? "not measured" : String.format(Locale.ROOT, "%.0f %%", d.gpu), d.game, d.render), cells), WHITE);
            y += lh;
            text(body, ix, base(body, y, lh), fit(String.format(Locale.ROOT, "process %.0f %% of %d cores   machine %.0f %%   heap %.1f / %.1f GB",
                  d.process, d.cores, d.machine, d.heapUsed, d.heapMax), cells), DIM);
            y += lh;
         }
         if (!d.power.isEmpty()) {
            text(body, ix, base(body, y, lh), fit(d.power.trim(), cells), DIM);
            y += lh;
         }
         if (!d.verdict.isEmpty()) {
            String v = fit(d.verdict, cells);
            int b = base(body, y, lh);
            if (d.verdictColor != 0) {
               text(body, ix, b, v, d.verdictColor); // colour-coded values (overlayFpsColor): the colour says it
            } else if (d.verdictTone == 2) {
               inverted(body, ix, b, v);
            } else if (d.verdictTone == 1) {
               underlined(body, ix, b, v, WHITE);
            } else {
               text(body, ix, b, v, WHITE);
            }
            y += lh;
         }
         if (d.graph > 0) {
            y = graph(d, ix, y + (d.stats > 1 ? lh / 4 : 0), iw);
         }
         y = close(slot, y + pad);
      }
      int threads = d.threads ? Math.min(8, d.threadNames.length) : 0;
      int threadH = threads > 0 ? keep("threads", threads, 8) * lh + sh + lh / 2 + 2 * pad + gap : 0;
      if (d.tree && !d.rows.isEmpty()) {
         y = tree(d, x, y, w, bottom - threadH);
      }
      if (threads > 0 && y + threadH <= bottom + gap) {
         y = threads(d, x, y, w, threads);
      }
      if (flameBelow) {
         y = flame("flameBelow", d.flameBoxes, FLAME_TITLE, FLAME_NOTE, x, y, w, Math.min(d.flameDepth, (bottom - y - 2 * pad - sh) / frow()));
      }
      return y;
   }

   /** The end of a line in dim, cut to what is left of it. */
   private void rest(int at, int end, int y, String s) {
      text(body, at, base(body, y, lh), fit(s, (end - at) / c), DIM);
   }

   /** Frame rate, frame time and p99 in a small block of their own: all there is with {@code overlayStats=fps}. */
   /** {@code overlayFpsOnly}: "NNN fps" in a block of its own in the corner, nothing else. */
   private boolean fpsOnly(Data d, int screenW, int screenH, int margin) {
      String fps = d.waiting ? "-" : String.format(Locale.ROOT, "%.0f", d.fps);
      int bw = Math.max(3, fps.length()) * big.cell + c / 2 + body.width("fps") + 2 * pad; // three digits wide at least: no jumping
      int bh = big.cap + 2 * pad;
      w = Math.min(bw, screenW - 2 * margin);
      h = bh;
      x = d.right ? screenW - margin - w : margin;
      y = d.bottom ? screenH - margin - h : margin;
      int slot = open(x, y, w);
      int b = y + pad + big.cap;
      int at = x + pad + text(big, x + pad, b, fps, d.fpsColor);
      text(body, at + c / 2, b, "fps", d.fpsColor);
      close(slot, y + h);
      return true;
   }

   private int readout(Data d, int x, int y, int w) {
      int slot = open(x, y, w), ix = x + pad;
      int b = y + pad + Math.max(big.cap, body.cap + small.cap + c * 2 / 3);
      String fps = d.waiting ? "-" : String.format(Locale.ROOT, "%.0f", d.fps);
      int at = ix;
      at += text(big, at, b, fps, d.fpsColor);
      at += text(body, at + c / 2, b, "fps", d.fpsColor) + c / 2;
      at = Math.max(at, ix + 4 * big.cell + c / 2 + 3 * c) + 3 * c; // room for four digits: the right half does not move
      String ms = d.waiting ? "waiting for frames" : n2(d.mean) + " ms";
      text(body, at, y + pad + body.cap, ms, WHITE);
      if (!d.waiting) {
         text(small, at, b, "p99 " + n2(d.p99) + " ms", DIM);
      }
      at += 13 * c;
      text(small, at, y + pad + body.cap, d.cap > 0 ? "cap " + d.cap + " fps, " + n2(d.budgetMs) + " ms" : "no frame cap", DIM);
      String note = d.capNote.trim();
      text(small, at, b, note, DIM);
      at += Math.max(22, note.length()) * small.cell;
      list[slot + 2] = readoutW = Math.min(w, at - x + pad);
      return close(slot, b + pad);
   }

   private static float top(float budget) {
      return budget * 2.5F;
   }

   private int graph(Data d, int x, int y, int w) {
      int axis = 8 * small.cell, plotH = lh * 4;
      int gx = x + axis, gw = w - axis;
      int n = Math.min(d.graph, gw), bar = Math.max(1, Math.min(gw / n, Math.max(1, c / 4)));
      gw = n * bar;
      int gy = y + sh / 2;
      graphX = gx;
      graphY = gy;
      graphW = gw;
      graphH = plotH;
      graphN = n;
      graphBar = bar;
      graphTop = top(d.budgetMs);
      rect(gx, gy, gw, plotH, PLOT);
      for (int i = 0; i < 3; i++) {
         int ly = line(i);
         rect(gx, ly, gw, 1, i == 1 ? GREY : RULE);
         right(small, gx - small.cell, ly + small.cap / 2, i == 0 ? "0" : n2(d.budgetMs * i), DIM);
      }
      y = gy + plotH + sh / 3;
      int at = gx, b = base(small, y, sh);
      at += text(small, at, b, "last " + n + " frames, ms", DIM) + 2 * small.cell;
      String budget = n2(d.budgetMs);
      at = swatch(at, b, BAR_OK, "near " + budget);
      at = swatch(at, b, BAR_LATE, "over 1.1x");
      at = swatch(at, b, BAR_SLOW, "over 2x");
      swatch(at, b, BAR_GPU, "GPU");
      return y + sh;
   }

   /** The plot's line at 0, 1 or 2 budgets. */
   int line(int budgets) {
      return graphY + graphH - Math.round(graphH * budgetMs * budgets / graphTop);
   }

   private int swatch(int x, int base, int rgba, String s) {
      int a = small.cap;
      if (x + a + small.cell / 2 + small.width(s) > clip) {
         return x; // no room for this one
      }
      rect(x, base - a, a, a, rgba);
      if (rgba == BAR_GPU) { // dark on black: a ring
         rect(x, base - a, a, 1, GREY);
         rect(x, base - 1, a, 1, GREY);
         rect(x, base - a, 1, a, GREY);
         rect(x + a - 1, base - a, 1, a, GREY);
      }
      int tw = text(small, x + a + small.cell / 2, base, s, DIM);
      return x + a + small.cell / 2 + tw + 2 * small.cell;
   }

   /** The frame graph's bars from the ring, into {@code out} as the list's records (moved by -ox, -oy); returns how many. */
   int bars(Frames f, int[] out, int ox, int oy) {
      int n = Math.min(graphN, f.count()), k = 0;
      for (int i = n; i >= 1; i--) {
         float ms = f.ms(i);
         int bx = graphX + (graphN - i) * graphBar - ox, bottom = graphY + graphH - oy;
         int bh = Math.max(1, Math.min(graphH, Math.round(graphH * ms / graphTop)));
         int bw = graphBar > 2 ? graphBar - 1 : graphBar;
         k = bar(out, k, bx, bottom - bh, bw, bh, ms <= budgetMs * 1.1F ? BAR_OK : ms <= budgetMs * 2F ? BAR_LATE : BAR_SLOW);
         float g = f.gpuMs(i);
         if (g > 0F) {
            int gh = Math.min(bh, Math.max(1, Math.round(graphH * g / graphTop)));
            k = bar(out, k, bx, bottom - gh, bw, gh, BAR_GPU);
         }
      }
      return k;
   }

   /** The plot without its bars as the list's records (a block, the plot, the budget lines): what {@link #bars} go over. */
   int plot(int[] out, int ox, int oy) {
      int gx = graphX - ox, gy = graphY - oy;
      int k = bar(out, 0, gx, gy, graphW, graphH, BLOCK);
      k = bar(out, k, gx, gy, graphW, graphH, PLOT);
      for (int i = 0; i < 3; i++) {
         k = bar(out, k, gx, line(i) - oy, graphW, 1, i == 1 ? GREY : RULE);
      }
      return k;
   }

   private static int bar(int[] out, int k, int x, int y, int w, int h, int rgba) {
      int o = k * STRIDE;
      out[o] = x;
      out[o + 1] = y;
      out[o + 2] = w;
      out[o + 3] = h;
      out[o + 4] = out[o + 5] = out[o + 6] = out[o + 7] = 1;
      out[o + 8] = rgba;
      return k + 1;
   }

   private void share(int x, int y, double part, int rgba) {
      int bw = 6 * c, bh = Math.max(3, body.cap * 4 / 5), by = y + (lh - bh) / 2;
      rect(x, by, bw, bh, TRACK);
      rect(x, by, Math.max(1, (int)Math.round(bw * Math.max(0, Math.min(1, part)))), bh, rgba);
   }

   private int tree(Data d, int x, int y, int w, int bottom) {
      int ix = x + pad, iw = w - 2 * pad, slot = open(x, y, w), top = y;
      y += pad;
      int room = (bottom - y - pad - lh - sh) / lh;
      if (room < 2) {
         count = slot / STRIDE;
         return top;
      }
      int b = base(body, y, lh);
      int at = ix + text(body, ix, b, "game thread " + n2(d.mean) + " ms per frame", WHITE);
      String stacks = "   " + d.stacks + " stacks / " + d.seconds + " s", waiting = "waiting " + pc(d.waitPct);
      if (at + (stacks.length() + waiting.length() + 4) * c <= ix + iw) {
         at += text(body, at, b, stacks, DIM);
      }
      inverted(body, at + 3 * c, b, waiting);
      y += lh;
      boolean waits = iw >= 50 * c;
      int name = ix + 7 * c, cMs = name + Math.max(16, Math.min(36, iw / c - (waits ? 24 : 15))) * c, cPct = cMs + 8 * c, cWait = cPct + 9 * c, hint = cWait + 2 * c;
      int sb = base(small, y, sh);
      right(small, cMs, sb, "ms", DIM);
      right(small, cPct, sb, "share", DIM);
      if (waits) {
         right(small, cWait, sb, "waiting", DIM);
      }
      text(small, hint, sb, "hottest methods", DIM);
      y += sh;
      int rows = keep("tree", d.rows.size(), room), shown = Math.min(d.rows.size(), rows);
      boolean more = shown < d.rows.size();
      for (int i = 0; i < (more ? shown - 1 : shown); i++) {
         GameThreadProfile.Row r = d.rows.get(i);
         int ry = y + i * lh, rb = base(body, ry, lh);
         boolean wait = r.waitPct > r.pct * 0.6F;
         share(ix, ry, r.pct / 100F, r.depth == 0 ? WHITE : GREY);
         int nx = name + 2 * c * r.depth;
         String nm = fit(r.name, (cMs - 6 * c - nx) / c);
         if (wait) {
            inverted(body, nx, rb, nm);
         } else {
            text(body, nx, rb, nm, r.depth == 0 ? WHITE : CAPTION);
         }
         right(body, cMs, rb, n2(d.mean * r.pct / 100F), WHITE);
         right(body, cPct, rb, pc(r.pct), DIM);
         if (waits && r.waitPct >= 0.5F) {
            right(body, cWait, rb, pc(r.waitPct), wait ? WHITE : DIM);
         }
         text(small, hint, rb, fit(r.hint, (ix + iw - hint) / small.cell), DIM);
      }
      if (more) {
         text(body, name, base(body, y + (shown - 1) * lh, lh), "... " + (d.rows.size() - shown + 1) + " more rows", DIM);
      }
      return close(slot, y + rows * lh + pad);
   }

   private int threads(Data d, int x, int y, int w, int n) {
      int ix = x + pad, slot = open(x, y, w);
      y += pad;
      int at = ix + text(body, ix, base(body, y, lh), "threads over 2 % of a core", WHITE);
      rest(at, x + w - pad, y, "   (share of one core, the game's Java threads)");
      y += lh;
      int rows = keep("threads", n, 8);
      for (int i = 0; i < n; i++) {
         int b = base(body, y + i * lh, lh);
         String load = String.format(Locale.ROOT, "%.0f %%", d.threadLoads[i]);
         if (d.threadLoads[i] >= 90F) {
            underlined(body, ix + 6 * c - body.width(load), b, load, WHITE);
         } else {
            right(body, ix + 6 * c, b, load, WHITE);
         }
         text(body, ix + 8 * c, b, fit(d.threadNames[i], (w - 2 * pad) / c - 8), DIM);
      }
      return close(slot, y + rows * lh + pad);
   }

   // ------------------------------------------------------------------ the second column

   private static final String FLAME_TITLE = "game thread, last 5 s";
   private static final String FLAME_NOTE = "root at the bottom, width = share of its time, biggest first";
   private static final String MOD_FLAME_TITLE = "mod Lua, last 5 s";
   private static final String MOD_FLAME_NOTE = "mod, event, functions, Java; dark = the game's code the mod calls";

   /** A flame graph row: the small face and a little air. */
   private int frow() {
      return Math.round(small.cell * 1.75F);
   }

   private int rightColumn(Data d, int x, int y, int w, int bottom, boolean flame, boolean mods, boolean modFlame) {
      int fr = frow(), chrome = 2 * pad + sh + gap;
      if (flame) {
         int room = ((mods ? (bottom - y) * 2 / 5 : bottom - y) - chrome) / fr;
         y = flame("flame", d.flameBoxes, FLAME_TITLE, FLAME_NOTE, x, y, w, Math.min(d.flameDepth, room));
      }
      if (mods) {
         // the mod flame graph keeps room for up to 12 rows under the table
         int depth = 0;
         if (modFlame) {
            for (Box b : d.lua.flame) {
               depth = Math.max(depth, b.depth + 1);
            }
            depth = Math.min(d.flameDepth, depth);
         }
         int reserve = depth > 0 ? chrome + Math.min(12, depth) * fr : 0;
         if (bottom - y - reserve < 12 * lh) {
            reserve = 0;
         }
         y = mods(d, x, y, w, bottom - reserve);
         if (depth > 0) {
            y = flame("modFlame", d.lua.flame, MOD_FLAME_TITLE, MOD_FLAME_NOTE, x, y, w, Math.min(d.flameDepth, (bottom - y - chrome + gap) / fr));
         }
      }
      return y;
   }

   /** What each mod's Lua costs, biggest first, and under each the functions the time goes to. */
   private int mods(Data d, int x, int y, int w, int bottom) {
      ModLuaLive.View v = d.lua;
      int ix = x + pad, end = x + w - pad, slot = open(x, y, w), top = y;
      y += pad;
      int room = (bottom - y - pad - lh - 2 * sh) / lh;
      if (room < 2) {
         count = slot / STRIDE;
         return top;
      }
      double frame = Math.max(0.001, v.frameMs);
      int at = ix + text(body, ix, base(body, y, lh), "mod Lua " + n2(v.modsMs) + " ms per frame", WHITE);
      rest(at, end, y, String.format(Locale.ROOT, "   %s of the frame   %d %s ran", pc(100 * v.modsMs / frame), v.modsRan, v.modsRan == 1 ? "mod" : "mods"));
      y += lh;
      // columns from the right; a narrow panel drops the last ones first
      String[] heads = {"own ms", "share", "with game", "slow 1 %", "worst", "calls"};
      int[] width = {8, 8, 10, 10, 9, 9};
      int name = ix + 7 * c, cols = heads.length;
      while (cols > 2 && (end - name) / c - sum(width, cols) < 30) {
         cols--;
      }
      int[] cx = new int[cols];
      int cr = end;
      for (int i = cols - 1; i >= 0; i--) {
         cx[i] = cr;
         cr -= width[i] * c;
      }
      int nameEnd = cr, sb = base(small, y, sh);
      for (int i = 0; i < cols; i++) {
         right(small, cx[i], sb, heads[i], DIM);
      }
      y += sh;

      // how many rows: the mods asked for, their functions, then the game's and our own Lua
      int listed = 0, hidden = 0;
      double hiddenMs = 0;
      java.util.ArrayList<Object[]> rows = new java.util.ArrayList<>(); // {Mod} or {Mod, Func}
      java.util.ArrayList<Object[]> tail = new java.util.ArrayList<>();
      for (ModLuaLive.Mod m : v.origins) {
         if (!m.mod) {
            tail.add(new Object[] {m});
         } else if (listed < d.mods && (m.own >= 0.0005 || listed == 0)) {
            listed++;
            rows.add(new Object[] {m});
            int n = 0;
            for (ModLuaLive.Func f : m.functions) {
               if (n++ >= d.modFunctions || f.ms < 0.0005 || n > 1 && f.ms < m.own * 0.02) {
                  break;
               }
               rows.add(new Object[] {m, f});
            }
         } else {
            hidden++;
            hiddenMs += m.own;
         }
      }
      int lines = keep("mods", rows.size() + tail.size() + (hidden > 0 || rows.isEmpty() ? 1 : 0), room);
      int forMods = Math.max(0, lines - tail.size());
      if (rows.size() > forMods || hidden > 0 && rows.size() == forMods) { // not every row fits: the last line counts what is left out
         while (rows.size() > Math.max(0, forMods - 1)) {
            Object[] r = rows.remove(rows.size() - 1);
            if (r.length == 1) {
               hidden++;
               hiddenMs += ((ModLuaLive.Mod)r[0]).own;
            }
         }
      }
      int ry = y;
      for (Object[] r : rows) {
         ModLuaLive.Mod m = (ModLuaLive.Mod)r[0];
         if (r.length == 1) {
            modRow(m, ix, name, nameEnd, ry, cx, frame, WHITE);
         } else {
            function((ModLuaLive.Func)r[1], name + 2 * c, nameEnd, end, ry, cx, frame);
         }
         ry += lh;
      }
      if (hidden > 0 || rows.isEmpty()) {
         String s = rows.isEmpty() && hidden == 0 ? "no mod ran Lua in the last 5 s"
               : String.format(Locale.ROOT, "... %d more mods, %s ms", hidden, n2(hiddenMs));
         text(body, name, base(body, ry, lh), s, DIM);
         ry += lh;
      }
      for (Object[] r : tail) {
         if (ry + lh > y + lines * lh) {
            break;
         }
         modRow((ModLuaLive.Mod)r[0], ix, name, nameEnd, ry, cx, frame, DIM);
         ry += lh;
      }
      y += lines * lh;
      String foot = String.format(Locale.ROOT, "own: its code and the Java it calls. slow 1 %%: in the %d slowest of %d frames (%s ms each). worst: one frame",
            v.slowFrames, v.frames, n2(v.slowFrameMs));
      if (!v.counted) {
         foot = "events and calls unknown: a Java mod patches the methods they are counted in. " + foot;
      }
      text(small, ix, base(small, y, sh), fit(foot, (end - ix) / small.cell), DIM);
      return close(slot, y + sh + pad);
   }

   private static int sum(int[] a, int n) {
      int s = 0;
      for (int i = 0; i < n; i++) {
         s += a[i];
      }
      return s;
   }

   private void modRow(ModLuaLive.Mod m, int ix, int name, int nameEnd, int y, int[] cx, double frame, int rgba) {
      int b = base(body, y, lh);
      share(ix, y, m.own / frame, m.mod ? WHITE : BAR_OK);
      text(body, name, b, fit(m.name, (nameEnd - name) / c - 1), rgba);
      right(body, cx[0], b, n2(m.own), rgba);
      right(body, cx[1], b, pc(100 * m.own / frame), DIM);
      if (cx.length > 2 && m.mod) {
         right(body, cx[2], b, n2(m.with), DIM);
      }
      if (cx.length > 3) {
         String s = n2(m.slow);
         if (m.mod && m.slow - m.own > Math.max(0.25, m.own * 0.5)) { // heavier in the slow frames than on average
            underlined(body, cx[3] - body.width(s), b, s, WHITE);
         } else {
            right(body, cx[3], b, s, DIM);
         }
      }
      if (cx.length > 4) {
         right(body, cx[4], b, String.format(Locale.ROOT, "%.1f", m.max), DIM);
      }
      if (cx.length > 5 && m.calls > 0) {
         right(body, cx[5], b, String.format(Locale.ROOT, m.calls < 9.95 ? "%.1f" : "%.0f", m.calls), DIM);
      }
   }

   /** A function under its mod: where it is and the event it ran in go into the mod's other columns when there are some. */
   private void function(ModLuaLive.Func f, int x, int nameEnd, int end, int y, int[] cx, double frame) {
      int b = base(body, y, lh);
      String where = f.file + "  " + f.event;
      if (cx.length > 3) {
         text(body, x, b, fit(f.name, (nameEnd - x) / c - 1), CAPTION);
         text(small, cx[1] + 3 * c, b, fit(where, (end - cx[1] - 3 * c) / small.cell), DIM);
      } else {
         String n = fit(f.name, (nameEnd - x) / c - 1);
         int at = x + text(body, x, b, n, CAPTION) + c;
         text(small, at, b, fit(where, (nameEnd - c - at) / small.cell), DIM);
      }
      right(body, cx[0], b, n2(f.ms), CAPTION);
      right(body, cx[1], b, pc(100 * f.ms / frame), DIM);
   }

   private int flame(String id, List<Box> boxes, String title, String note, int x, int y, int w, int room) {
      int depth = 0;
      for (Box b : boxes) {
         depth = Math.max(depth, b.depth + 1);
      }
      int rows = keep(id, depth, room);
      if (rows < 3) {
         return y;
      }
      int ix = x + pad, iw = w - 2 * pad, slot = open(x, y, w), fr = frow();
      y += pad;
      int sb = base(small, y, sh);
      int at = ix + text(small, ix, sb, title, WHITE) + 2 * small.cell;
      text(small, at, sb, fit(note, (ix + iw - at) / small.cell), DIM);
      y += sh;
      int bottom = y + rows * fr;
      for (Box b : boxes) {
         if (b.depth >= rows) {
            continue;
         }
         int bx = ix + Math.round(b.x0 * iw), bw = ix + Math.round(b.x1 * iw) - bx;
         if (bw < 2) {
            continue;
         }
         int by = bottom - (b.depth + 1) * fr, rgb = shade(TONES[b.tone], b.name);
         rect(bx, by, bw - 1, fr - 1, rgb << 8 | 255);
         int cells = (bw - 1 - small.cell) / small.cell;
         String s = cells >= 3 && b.name.length() <= cells ? b.name : fit(b.name, cells);
         text(small, bx + small.cell / 2, by + (fr - 1 + small.cap) / 2, s, (rgb >> 8 & 255) > 0x70 ? INK : CAPTION);
      }
      return close(slot, bottom + pad);
   }

   /** A step darker by the name, so neighbours of one kind stay apart. */
   private static int shade(int rgb, String name) {
      float k = 0.86F + 0.14F * ((name.hashCode() * 0x9E3779B1 >>> 24) / 255F);
      return Math.round((rgb >> 16 & 255) * k) << 16 | Math.round((rgb >> 8 & 255) * k) << 8 | Math.round((rgb & 255) * k);
   }

   // ------------------------------------------------------------------ the recorder (OverlayRecorder)

   /**
    * Appends a small block at the top of the screen, in the middle: "recording 0:12 / 1:00"; under (or else over) the
    * panel {@code avoid} = {x, y, w, h} when they would overlap.
    */
   void badge(String text, int screenW, int screenH, int[] avoid) {
      metrics();
      int bw = body.width(text) + 2 * pad + c + c / 2, bh = lh + pad, bx = (screenW - bw) / 2, by = Math.max(8, c);
      if (avoid != null && bx < avoid[0] + avoid[2] && bx + bw > avoid[0] && by < avoid[1] + avoid[3] && by + bh > avoid[1]) {
         int under = avoid[1] + avoid[3] + gap;
         by = under + bh <= screenH ? under : Math.max(0, avoid[1] - gap - bh);
      }
      clip = screenW;
      rect(bx, by, bw, bh, BLOCK);
      int b = base(body, by + pad / 2, lh);
      rect(bx + pad, b - body.cap, c, body.cap, WHITE); // the mark: a square, as MangoHud's dot
      text(body, bx + pad + c + c / 2, b, text, WHITE);
   }

   private static final String[][] CARD_ROWS = {
      {"average fps", "fps", "1"}, {"1 % low", "fps", "1"}, {"0.1 % low", "fps", "1"}, {"frame time", "ms", "-1"}, {"p99", "ms", "-1"},
      {"p99.9", "ms", "-1"}, {"longest frame", "ms", "-1"}, {"spikes", "", "-1"}, {"GPU load", "%", "0"}, {"game thread", "%", "0"},
      {"render thread", "%", "0"}, {"power", "W", "-1"}, {"mod Lua", "ms", "-1"}};

   private static double cardValue(OverlayRecorder.Summary s, int row) {
      return switch (row) {
         case 0 -> s.fps;
         case 1 -> s.low1;
         case 2 -> s.low01;
         case 3 -> s.mean;
         case 4 -> s.p99;
         case 5 -> s.p999;
         case 6 -> s.max;
         case 7 -> s.spikes;
         case 8 -> s.gpu;
         case 9 -> s.game;
         case 10 -> s.render;
         case 11 -> s.watts;
         default -> s.modsMs;
      };
   }

   private static String cardText(double v, int row) {
      return row <= 2 || row >= 7 && row <= 11 ? String.format(Locale.ROOT, "%.0f", v) : n2(v); // fps, counts, %, W: whole numbers
   }

   /**
    * The result of a recording (and the one before it): the figures, the change, the run's frame times as a graph, the
    * heaviest mods. In the middle of the screen; replaces the list.
    */
   void card(OverlayRecorder.Summary s, OverlayRecorder.Summary before, String folder, String key, int screenW, int screenH) {
      count = 0;
      graphN = 0;
      metrics();
      int cells = 64, cw = Math.min(screenW - 2 * c, cells * c + 2 * pad);
      int ix0 = pad, iw = cw - 2 * pad;
      int slot = open(0, 0, cw);
      int y = pad;
      int at = ix0 + text(body, ix0, base(body, y, lh), "recorded " + String.format(Locale.ROOT, "%.0f s, %,d frames", s.seconds, s.frames), WHITE);
      rest(at, ix0 + iw, y, "   " + s.file);
      y += lh;
      // the table: figure | this run | before | change
      int cNow = ix0 + 30 * c, cBefore = cNow + 11 * c, cChange = cBefore + 12 * c;
      boolean cmp = before != null && cChange <= ix0 + iw;
      int sb = base(small, y, sh);
      right(small, cNow, sb, "this run", DIM);
      if (cmp) {
         right(small, cBefore, sb, "previous", DIM);
         right(small, cChange, sb, "change", DIM);
      }
      y += sh;
      for (int row = 0; row < CARD_ROWS.length; row++) {
         double v = cardValue(s, row);
         if ((row == 11 || row == 12) && v <= 0 || row == 8 && v <= 0) {
            continue; // not measured on this machine / no mods
         }
         int b = base(body, y, lh);
         text(body, ix0, b, CARD_ROWS[row][0], row == 0 ? WHITE : CAPTION);
         String unit = CARD_ROWS[row][1];
         right(body, cNow, b, cardText(v, row) + (unit.isEmpty() ? "" : " " + unit), WHITE);
         if (cmp) {
            double p = cardValue(before, row);
            right(body, cBefore, b, cardText(p, row) + (unit.isEmpty() ? "" : " " + unit), GREY);
            int better = Integer.parseInt(CARD_ROWS[row][2]);
            if (p > 0 && better != 0) {
               double d = 100 * (v - p) / p;
               String ch = String.format(Locale.ROOT, "%+.1f %%", d);
               boolean good = d * better > 0, notable = Math.abs(d) >= 3;
               if (notable && !good) {
                  inverted(body, cChange - body.width(ch), b, ch); // worse: the problem
               } else if (notable) {
                  underlined(body, cChange - body.width(ch), b, ch, WHITE);
               } else {
                  right(body, cChange, b, ch, DIM);
               }
            }
         }
         y += lh;
      }
      // the whole run's frame times: each column a slice of the run, its mean as the bar, its worst frame as the tick above
      y += lh / 3;
      int gh = 3 * lh, n = s.sliceMean.length, gx = ix0 + 6 * small.cell, gw = iw - 6 * small.cell;
      if (n > 0 && gw > 40) {
         float top = (float)Math.max(Math.max(s.budgetMs * 2, 1), Math.min(s.max, s.p999 * 1.5) * 1.05); // a lone hitch may go past the top
         rect(gx, y, gw, gh, PLOT);
         int ly = y + gh - Math.round(gh * (float)s.budgetMs / top);
         rect(gx, ly, gw, 1, GREY);
         right(small, gx - small.cell, ly + small.cap / 2, n2(s.budgetMs), DIM);
         right(small, gx - small.cell, y + small.cap, n2(top), DIM);
         for (int k = 0; k < gw; k++) {
            int i = Math.min(n - 1, k * n / gw);
            float mean = s.sliceMean[i], max = s.sliceMax[i];
            int mh = Math.max(1, Math.min(gh, Math.round(gh * mean / top))), xh = Math.max(1, Math.min(gh, Math.round(gh * max / top)));
            rect(gx + k, y + gh - mh, 1, mh, mean <= s.budgetMs * 1.1 ? BAR_OK : mean <= s.budgetMs * 2 ? BAR_LATE : BAR_SLOW);
            if (xh > mh + 1) {
               rect(gx + k, y + gh - xh, 1, 1, max <= s.budgetMs * 2 ? BAR_LATE : BAR_SLOW);
            }
         }
         y += gh + sh / 3;
         text(small, gx, base(small, y, sh), fit("start to end: mean frame time, dot = longest frame, line = the cap", (ix0 + iw - gx) / small.cell), DIM);
         y += sh;
      }
      if (!s.mods.isEmpty()) {
         y += lh / 3;
         text(body, ix0, base(body, y, lh), "heaviest mods (Lua, ms a frame)", WHITE);
         y += lh;
         for (String[] m : s.mods) {
            int b = base(body, y, lh);
            text(body, ix0 + 2 * c, b, fit(m[0], (cNow - ix0) / c - 9), CAPTION);
            right(body, cNow, b, m[1], WHITE);
            y += lh;
         }
      }
      y += lh / 3;
      text(small, ix0, base(small, y, sh), fit(key + " records again. Files: " + folder, iw / small.cell), DIM);
      y += sh;
      close(slot, y + pad);
      w = cw;
      h = y + pad;
      x = (screenW - w) / 2;
      this.y = Math.max(0, (screenH - h) / 2);
      for (int i = 0; i < count; i++) {
         list[i * STRIDE] += x;
         list[i * STRIDE + 1] += this.y;
      }
      list[slot + 8] = 0x000000FF; // the card stands over the game and the overlay: opaque
   }
}
