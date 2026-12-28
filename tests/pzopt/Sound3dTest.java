package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import zombie.core.properties.PropertyContainer;
import zombie.iso.SpriteDetails.IsoFlagType;

/** The filter maths and small rules of sound3d: the shipped ear filters (time and level between the ears, symmetry, front against behind), the lift, the kinds of walls. */
public class Sound3dTest {
   private static final int L = 0, R = 1, C = 2, SL = 4, SR = 5, BL = 6, BR = 7, TFL = 8, TFR = 9, TBL = 10;

   public static void main(String[] args) throws Exception {
      Path repo = Path.of(System.getProperty("pzopt.repo", "."));
      for (String name : new String[]{"kemar", "ku100"}) {
         ears(name, Files.readAllBytes(repo.resolve("src/media/pzopt/sound3d/ears-" + name + ".bin")));
      }
      Check.check(EarStage.lift(-20) == 0 && EarStage.lift(0) == 0 && Math.abs(EarStage.lift(22.5F) - 0.5F) < 1e-6 && EarStage.lift(80) == 1, "lift");
      Check.check(EarStage.width(0) == 30 && EarStage.width(45) == 30 && EarStage.width(90) == 360, "width overhead");
      // a door on the edge x = 10 is heard from the listener's side, a sound inside a square stays where it is
      Check.check(SoundEngine.beside(10, 12) > 10 && SoundEngine.beside(10, 8.5F) < 10 && SoundEngine.beside(10.3F, 8) == 10.3F, "a sound in a wall");
      // what stands in an edge decides, the frame only when nothing does
      int wall = SoundMap.WALL_BRICK;
      Check.check(SoundMapScan.edge(0, 0, -1, -1) == SoundMap.OPEN && SoundMapScan.edge(1, wall, -1, -1) == wall, "open, wall");
      Check.check(SoundMapScan.edge(4, wall, -1, -1) == SoundMap.DOORWAY && SoundMapScan.edge(4, wall, -1, SoundMap.DOOR_METAL) == SoundMap.DOOR_METAL, "door frame");
      Check.check(SoundMapScan.edge(2, wall, -1, -1) == SoundMap.WINDOW_OPEN && SoundMapScan.edge(2, wall, SoundMap.GLASS, -1) == SoundMap.GLASS, "window frame");
      Check.check(SoundMapScan.material("MetalBars", wall) == SoundMap.OPEN && SoundMapScan.material("Brick", 0) == wall && SoundMapScan.material(null, 6) == 6, "materials");
      // the parapet of a roof lets sound over, a full wall does not, and inside a room nothing changes
      PropertyContainer corner = new PropertyContainer();
      corner.set(IsoFlagType.WallNW);
      Check.check(SoundMapScan.frame(corner, true, false) == 1 && SoundMapScan.frame(corner, false, false) == 1, "a full corner");
      corner.set(IsoFlagType.HoppableN);
      Check.check(SoundMapScan.frame(corner, true, false) == 0 && SoundMapScan.frame(corner, false, false) == 1, "low to the north only");
      Check.check(SoundMapScan.frame(corner, true, true) == 1, "a low wall in a room");
      PropertyContainer fence = new PropertyContainer();
      fence.set(IsoFlagType.WallW);
      fence.set(IsoFlagType.TallHoppableW);
      Check.check(SoundMapScan.frame(fence, false, false) == 1 && SoundMapScan.frame(fence, true, false) == 0, "a log wall is a wall");
      for (int k = 0; k < SoundMap.KINDS; k++) {
         Check.check(SoundMap.LOW[k] <= SoundMap.MID[k] && SoundMap.MID[k] <= SoundMap.HIGH[k], "a wall takes the high notes first: " + k);
      }
      System.out.println("Sound3dTest ok");
   }

   private static void ears(String name, byte[] file) {
      ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
      int rate = b.getInt(8), speakers = b.getInt(12), taps = b.getInt(16);
      Check.check(rate == 32000 && speakers == 11 && file.length == 20 + speakers * taps * 4, name + ": " + rate + " Hz, " + speakers + " speakers, " + taps + " taps");
      double[][][] h = new double[12][2][taps];
      int at = 20;
      for (int s = 0; s < 12; s++) {
         if (s == 3) {
            continue;
         }
         for (int i = 0; i < taps; i++) {
            for (int e = 0; e < 2; e++, at += 2) {
               h[s][e][i] = b.getShort(at) / 32768.0;
            }
         }
      }
      double ms = delay(h[SR][0], h[SR][1]) * 1000 / rate, db = 10 * Math.log10(energy(h[SR][1]) / energy(h[SR][0]));
      Check.check(ms > 0.5 && ms < 1.0, name + ": the left ear hears the right side " + ms + " ms later");
      Check.check(db > 8 && db < 22, name + ": and " + db + " dB quieter");
      Check.check(Math.abs(delay(h[C][0], h[C][1])) <= 1, name + ": the front reaches both ears together");
      for (int[] pair : new int[][]{{L, R}, {SL, SR}, {BL, BR}, {TFL, TFR}}) {
         double d = 0, sum = 0;
         for (int i = 0; i < taps; i++) {
            d += Math.pow(h[pair[0]][0][i] - h[pair[1]][1][i], 2);
            sum += Math.pow(h[pair[0]][0][i], 2);
         }
         Check.check(d < 0.05 * sum, name + ": left and right mirror each other, speakers " + pair[0] + ", " + pair[1] + ": " + d / sum);
      }
      double front = shape(h[L], rate, 8000, 15000), behind = shape(h[BL], rate, 8000, 15000), above = shape(h[TFL], rate, 5000, 8000) - shape(h[L], rate, 5000, 8000);
      Check.check(front - behind > 2, name + ": behind is duller than in front by " + (front - behind) + " dB");
      Check.check(above > 3, name + ": above is brighter at 5-8 kHz than in front by " + above + " dB");
   }

   private static double energy(double[] x) {
      double s = 0;
      for (double v : x) {
         s += v * v;
      }
      return s;
   }

   /** How many samples x comes after y, by what is below 1.5 kHz (above it the filters only carry the level). */
   private static double delay(double[] x, double[] y) {
      double best = 0, most = -1e9;
      for (double d = -40; d <= 40; d += 0.25) {
         double s = 0;
         for (double f = 100; f < 1500; f += 50) {
            double[] a = at(x, f), b = at(y, f);
            double re = a[0] * b[0] + a[1] * b[1], im = a[1] * b[0] - a[0] * b[1], t = 2 * Math.PI * f * d / 32000;
            s += re * Math.cos(t) - im * Math.sin(t);
         }
         if (s > most) {
            most = s;
            best = d;
         }
      }
      return best;
   }

   private static double[] at(double[] x, double f) {
      double re = 0, im = 0;
      for (int i = 0; i < x.length; i++) {
         re += x[i] * Math.cos(2 * Math.PI * f * i / 32000);
         im -= x[i] * Math.sin(2 * Math.PI * f * i / 32000);
      }
      return new double[]{re, im};
   }

   /** Level of a band against 800-2500 Hz, both ears, dB. */
   private static double shape(double[][] h, int rate, double lo, double hi) {
      return 10 * Math.log10(band(h, rate, lo, hi) / band(h, rate, 800, 2500));
   }

   private static double band(double[][] h, int rate, double lo, double hi) {
      double sum = 0;
      int n = 0;
      for (double f = lo; f < hi; f += 100, n++) {
         for (double[] x : h) {
            double re = 0, im = 0;
            for (int i = 0; i < x.length; i++) {
               re += x[i] * Math.cos(2 * Math.PI * f * i / rate);
               im += x[i] * Math.sin(2 * Math.PI * f * i / rate);
            }
            sum += re * re + im * im;
         }
      }
      return sum / n;
   }
}
