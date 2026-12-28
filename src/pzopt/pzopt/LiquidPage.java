package pzopt;

import java.io.ByteArrayOutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * One page of the film (a floor square, a wall's face, half of what stands on a square: 64 x 64 texels) as pzopt.LiquidStore
 * keeps it in memory and in the save. A texel is four half floats on the GPU (depth, blood in it, stain, how far it has set). A
 * page with nothing wet on it keeps the stain alone, a byte a texel; only the 8 x 8 blocks that hold something are kept.
 * No game classes, no OpenGL: the lab and the tests use it too.
 */
final class LiquidPage {
   static final int T = 64, TEXELS = T * T, SHORTS = TEXELS * 4;
   static final float MOST = 9F; // mm of stain: the most the film's step leaves
   static final float SEEN = 0.06F; // mm on a texel: from here on it is to be seen (LiquidDrawGlsl.FILM_F fades a stain out from 0.12 to 0.03)
   private static final int DRY = 0, WET = 1;

   final int x, y, level, face;
   long m;       // its blocks, a bit each
   byte[] data;  // deflated; the first byte: DRY or WET
   double hours; // the world's age when it was taken off the GPU
   double rain;  // mm that had fallen by then (LiquidStore.rain)
   double laid;  // the world's age when blood last came onto it
   float ml;     // blood and stain on it
   private float most = -1F; // of them on one texel, mm; -1: not looked for yet (it came from a save)

   // where it is now (LiquidKeep, game thread)
   static final int AWAY = 0, COMING = 1, THERE = 2;
   int state, order, chg; // THERE: since this errand; the page's own mark of its last change that this is the content of
   double takenAt;

   LiquidPage(int x, int y, int level, int face) {
      this.x = x;
      this.y = y;
      this.level = level;
      this.face = face;
   }

   static long key(int x, int y, int level, int face) {
      return x & 0xFFFFFL | (y & 0xFFFFFL) << 20 | (level + 64 & 0xFFL) << 40 | (long)face << 48;
   }

   long key() {
      return key(this.x, this.y, this.level, this.face);
   }

   /** The ml of a mm on one texel. */
   static double ml(int face) {
      return 1000.0 / TEXELS * (face == 1 || face == 2 ? 2.4494898 : face >= 3 ? 3.3 : 1.0);
   }

   boolean wet() {
      return this.data != null && this.data.length > 0 && this.data[0] == WET;
   }

   private static final ThreadLocal<Deflater> DEFLATE = ThreadLocal.withInitial(() -> new Deflater(5, true));
   private static final ThreadLocal<Inflater> INFLATE = ThreadLocal.withInitial(() -> new Inflater(true));

   /** From the GPU's texels (4 half floats each, row by row; only the blocks of {@code blocks} are looked at). False: nothing is left on it. */
   boolean encode(short[] t, long blocks) {
      long keep = 0L;
      boolean wet = false;
      double sum = 0.0;
      this.most = 0F;
      for (int b = 0; b < 64; b++) {
         if ((blocks >>> b & 1L) == 0L) {
            continue;
         }
         boolean any = false;
         for (int i = 0; i < 64; i++) {
            int o = at(b, i) * 4;
            float h = Float.float16ToFloat(t[o]), bl = Float.float16ToFloat(t[o + 1]), st = Float.float16ToFloat(t[o + 2]);
            if (!(h >= 0F && h < 1e4F && bl >= 0F && st >= 0F && st < 1e4F)) { // (never seen: a broken texel must not get into a save)
               t[o] = t[o + 1] = t[o + 2] = t[o + 3] = 0;
               continue;
            }
            any |= h > 0F || bl > 0F || st > 2e-4F;
            wet |= h > 0.01F || st > 0F && h <= 0F && Float.float16ToFloat(t[o + 3]) > 0.2F; // (on snow: it still creeps)
            sum += bl + st;
            this.most = Math.max(this.most, bl + st);
         }
         if (any) {
            keep |= 1L << b;
         }
      }
      this.m = keep;
      this.ml = (float)(sum * ml(this.face));
      if (keep == 0L || this.ml < 0.02F) { // (clean water that ran off a roof is not kept)
         this.data = null;
         return false;
      }
      int n = Long.bitCount(keep) * 64, k = 0;
      byte[] raw = new byte[wet ? n * 8 : n];
      for (int b = 0; b < 64; b++) {
         if ((keep >>> b & 1L) == 0L) {
            continue;
         }
         for (int i = 0; i < 64; i++, k++) {
            int o = at(b, i) * 4;
            if (wet) {
               for (int c = 0; c < 4; c++) { // the high and the low bytes of a channel together: they pack better
                  raw[k + n * c] = (byte)(t[o + c] >> 8);
                  raw[k + n * (4 + c)] = (byte)t[o + c];
               }
            } else {
               float st = Float.float16ToFloat(t[o + 1]) + Float.float16ToFloat(t[o + 2]);
               raw[k] = (byte)quantum(st);
            }
         }
      }
      Deflater d = DEFLATE.get();
      d.reset();
      d.setInput(raw);
      d.finish();
      ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 2 + 32);
      out.write(wet ? WET : DRY);
      byte[] buf = new byte[4096];
      while (!d.finished()) {
         out.write(buf, 0, d.deflate(buf));
      }
      this.data = out.toByteArray();
      return true;
   }

   /** Is any of it to be seen? A small drop is, and so is one of a wall full of them; what the rain left of a washed one is not. */
   boolean seen() {
      if (this.most < 0F) {
         short[] t = new short[SHORTS];
         this.most = 0F;
         if (this.decode(t, 0.0, 0.0, 1F, 1F)) {
            for (int i = 0; i < SHORTS; i += 4) {
               this.most = Math.max(this.most, Float.float16ToFloat(t[i + 1]) + Float.float16ToFloat(t[i + 2]));
            }
         }
      }
      return this.most >= SEEN;
   }

   static int quantum(float stain) {
      return stain < 2e-4F ? 0 : Math.max(1, Math.min(255, Math.round((float)Math.sqrt(stain / MOST) * 255F)));
   }

   static float stain(int quantum) {
      float q = quantum / 255F;
      return q * q * MOST;
   }

   private static int at(int block, int i) {
      return ((block >> 3) * 8 + (i >> 3)) * T + (block & 7) * 8 + (i & 7);
   }

   /**
    * Back to the GPU's texels, with what has happened to it meanwhile: {@code seconds} of drying ({@code dryS} and {@code setS} as in the
    * film's step), {@code washed} mm of rain on it. False: it is broken, or nothing is left of it.
    */
   boolean decode(short[] t, double seconds, double washed, float dryS, float setS) {
      java.util.Arrays.fill(t, (short)0);
      if (this.data == null || this.data.length < 2) {
         return false;
      }
      boolean wet = this.data[0] == WET;
      int n = Long.bitCount(this.m) * 64;
      byte[] raw = new byte[wet ? n * 8 : n];
      Inflater inf = INFLATE.get();
      inf.reset();
      inf.setInput(this.data, 1, this.data.length - 1);
      try {
         int got = 0;
         while (got < raw.length) {
            int r = inf.inflate(raw, got, raw.length - got);
            if (r <= 0) {
               return false;
            }
            got += r;
         }
      } catch (DataFormatException e) {
         return false;
      }
      float keep = (float)Math.exp(-0.035 * washed), thin = (float)Math.exp(-0.12 * washed), dry = (float)Math.exp(-Math.max(0.0, seconds) / Math.max(1F, dryS));
      boolean same = seconds < 1.0 && washed <= 0.0, any = false;
      int k = 0;
      for (int b = 0; b < 64; b++) {
         if ((this.m >>> b & 1L) == 0L) {
            continue;
         }
         for (int i = 0; i < 64; i++, k++) {
            int o = at(b, i) * 4;
            float h = 0F, bl = 0F, st, g = 0F;
            if (wet) {
               for (int c = 0; c < 4; c++) {
                  t[o + c] = (short)((raw[k + n * c] & 255) << 8 | raw[k + n * (4 + c)] & 255);
               }
               if (same) {
                  any = true;
                  continue;
               }
               h = Float.float16ToFloat(t[o]);
               bl = Float.float16ToFloat(t[o + 1]);
               st = Float.float16ToFloat(t[o + 2]);
               g = Float.float16ToFloat(t[o + 3]);
               if (h > 0F) {
                  float left = Math.max(0F, (h + 0.35F) * dry - 0.35F), c = Math.min(1F, bl / h);
                  st = Math.min(6F, st + (h - left) * c);
                  bl = left * c * thin;
                  h = left;
                  g = Math.min(1F, g + (float)(seconds / Math.max(1F, setS)) * 0.7F);
                  if (h <= 0.01F) {
                     st = Math.min(6F, st + bl);
                     h = bl = g = 0F;
                  }
               } else {
                  g = Math.max(0F, g - (float)seconds * 0.16F);
               }
            } else {
               st = stain(raw[k] & 255);
            }
            st *= keep;
            if (bl + st < 1e-3F && washed > 0.0) {
               h = bl = st = g = 0F;
            }
            any |= h > 0F || st > 0F;
            t[o] = Float.floatToFloat16(h);
            t[o + 1] = Float.floatToFloat16(bl);
            t[o + 2] = Float.floatToFloat16(st);
            t[o + 3] = Float.floatToFloat16(g);
         }
      }
      return any;
   }
}
