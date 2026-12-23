package pzopt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** liquidPersist: a page, a region and a body come back from the save as they went in; what is broken is left out and never throws. */
public class LiquidStoreTest {
   private static final long HERE = 1L << 9 | 1L << 63; // two of the page's blocks

   public static void main(String[] args) throws Exception {
      pages();
      store();
      bodies();
      System.out.println("LiquidStoreTest ok");
   }

   private static short[] texels(boolean wet, long seed) {
      Random r = new Random(seed);
      short[] t = new short[LiquidPage.SHORTS];
      for (int i = 0; i < LiquidPage.TEXELS; i++) {
         int b = i / 64 / 8 * 8 + i % 64 / 8;
         if ((HERE >>> b & 1L) != 0L) {
            float h = wet ? r.nextFloat() * 3F + 0.1F : 0F;
            t[i * 4] = Float.floatToFloat16(h);
            t[i * 4 + 1] = Float.floatToFloat16(h * 0.8F);
            t[i * 4 + 2] = Float.floatToFloat16(r.nextFloat() * 6F);
            t[i * 4 + 3] = Float.floatToFloat16(wet ? r.nextFloat() : 0F);
         }
      }
      return t;
   }

   private static void pages() {
      short[] in = texels(true, 1), out = new short[LiquidPage.SHORTS];
      LiquidPage p = new LiquidPage(10000, 9000, 1, 3);
      Check.check(p.encode(in.clone(), -1L) && p.wet() && p.m == HERE, "a wet page keeps its two blocks: " + Long.toHexString(p.m));
      Check.check(p.decode(out, 0.0, 0.0, 120F, 54F) && java.util.Arrays.equals(in, out), "a wet page comes back bit for bit");
      Check.check(p.decode(out, 3600.0, 0.0, 120F, 54F), "an hour later it is there");
      for (int i = 0; i < LiquidPage.TEXELS; i++) {
         float was = Float.float16ToFloat(in[i * 4 + 1]) + Float.float16ToFloat(in[i * 4 + 2]), st = Float.float16ToFloat(out[i * 4 + 2]);
         Check.check(out[i * 4] == 0 && out[i * 4 + 1] == 0 && Math.abs(st - Math.min(6F, was)) < 0.02F, "dried: its blood is a stain, " + was + " -> " + st);
      }
      in = texels(false, 2);
      p = new LiquidPage(0, 0, -1, 0);
      Check.check(p.encode(in.clone(), HERE) && !p.wet(), "a dry page");
      Check.check(p.decode(out, 1e7, 0.0, 120F, 54F), "a year later");
      for (int i = 0; i < LiquidPage.TEXELS; i++) {
         float a = Float.float16ToFloat(in[i * 4 + 2]), b = Float.float16ToFloat(out[i * 4 + 2]);
         Check.check(Math.abs(a - b) <= 0.03F, "a stain within a 255th: " + a + " " + b);
      }
      LiquidPage again = new LiquidPage(0, 0, -1, 0);
      again.encode(out.clone(), -1L);
      Check.check(java.util.Arrays.equals(p.data, again.data), "saving what was loaded changes nothing");
      Check.check(!p.decode(out, 0.0, 1000.0, 120F, 54F), "a meter of rain washes it off");
      Check.check(!new LiquidPage(0, 0, 0, 0).encode(new short[LiquidPage.SHORTS], -1L), "an empty page is none");
      short[] water = new short[LiquidPage.SHORTS];
      java.util.Arrays.fill(water, 0, 400, Float.floatToFloat16(0F));
      for (int i = 0; i < 100; i++) {
         water[i * 4] = Float.floatToFloat16(2F);
      }
      Check.check(!new LiquidPage(0, 0, 0, 0).encode(water, -1L), "clean water is not kept");
      short[] bad = texels(true, 3);
      bad[(9 / 8 * 8 * 64 + 8) * 4] = Float.floatToFloat16(Float.NaN);
      Check.check(p.encode(bad, -1L) && p.decode(out, 0.0, 0.0, 120F, 54F), "a NaN is left out");
      for (short s : out) {
         Check.check(Float.isFinite(Float.float16ToFloat(s)), "no NaN comes back");
      }
      p.data = java.util.Arrays.copyOf(p.data, p.data.length / 2);
      Check.check(!p.decode(out, 0.0, 0.0, 120F, 54F), "a torn page is nothing, not an exception");
   }

   private static void store() throws Exception {
      Path save = Files.createTempDirectory("pzliq"), dir = save.resolve("pzopt").resolve("liquid");
      LiquidStore s = new LiquidStore(dir);
      s.rain = 12.5;
      s.state("bodies", new byte[] {1, 2, 3});
      LiquidPage p = new LiquidPage(10007, 9001, -2, 8);
      p.encode(texels(true, 4), -1L);
      p.hours = 77.25;
      p.laid = 70.0;
      p.rain = 3.0;
      s.put(p);
      s.hold(10007 >> 3, 9001 >> 3, Float.floatToRawIntBits(70.123F));
      s.save();
      s.settle();
      s.close();
      LiquidStore t = new LiquidStore(dir);
      Check.check(t.page(10007, 9001, -2, 8) == null, "nothing before its region is read");
      t.around(10000, 9000, 64, true);
      LiquidPage q = t.page(10007, 9001, -2, 8);
      Check.check(q != null && q.hours == 77.25 && q.laid == 70.0 && q.rain == 3.0 && q.m == p.m && q.ml == p.ml && java.util.Arrays.equals(q.data, p.data) && q.state == LiquidPage.AWAY, "the page is back");
      Check.check(t.rain == 12.5 && t.state("bodies").length == 3, "the state is back");
      Check.check(t.chunk(10007 >> 3, 9001 >> 3).born.contains(Float.floatToRawIntBits(70.123F)), "the splats it stands for");
      // cleaned: its file goes when nothing is left
      Check.check(t.remove(10007, 9001, -2, 8), "it was there");
      t.chunk(10007 >> 3, 9001 >> 3).born.clear();
      t.save();
      t.settle();
      try (var l = Files.list(dir)) {
         Check.check(l.noneMatch(f -> f.getFileName().toString().startsWith("r_")), "an empty region has no file");
      }
      // a torn file
      t.put(p);
      t.save();
      t.settle();
      t.close();
      Path f;
      try (var l = Files.list(dir)) {
         f = l.filter(x -> x.getFileName().toString().startsWith("r_")).findFirst().orElseThrow();
      }
      byte[] b = Files.readAllBytes(f);
      b[b.length / 2] ^= 0x55;
      Files.write(f, b);
      LiquidStore u = new LiquidStore(dir);
      u.around(10000, 9000, 64, true);
      Check.check(u.page(10007, 9001, -2, 8) == null, "a torn file is left out");
      u.close();
      // the save is gone (a new character): nothing is made again
      LiquidStore v = new LiquidStore(dir);
      try (var l = Files.walk(save)) {
         l.sorted(java.util.Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
      }
      v.put(p);
      v.save();
      v.settle();
      v.close();
      Check.check(!Files.exists(save), "a deleted save stays deleted");
   }

   private static void bodies() throws Exception {
      LiquidBody.State a = new LiquidBody.State();
      a.soak = 0.7F;
      a.n = 3;
      for (int i = 0; i < 3; i++) {
         a.at[i * 3] = i + 0.5F;
         a.run[i * 3 + 1] = i;
         a.out3[i * 4 + 3] = i;
         a.r[i] = 0.05F;
         a.amount[i] = i == 1 ? 0.04F : 0.9F;
         a.age[i] = i == 1 ? Config.LIQUID_DRY_S * 2F : 1F;
         a.bone[i] = i * 7;
      }
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      LiquidBodySave.write(new DataOutputStream(o), a);
      LiquidBody.State b = LiquidBodySave.read(new DataInputStream(new ByteArrayInputStream(o.toByteArray())), true);
      Check.check(b.n == 3 && b.soak == 0.7F && b.at[6] == 2.5F && b.run[7] == 2F && b.out3[11] == 2F && b.bone[2] == 14 && b.amount[2] == 0.9F, "a body's wet and blood");
      Check.check(LiquidBodySave.dry(b, 10F) && b.n == 2 && b.bone[1] == 14 && b.at[3] == 2.5F, "the driest patch has gone, the rest moved up");
      Check.check(!LiquidBodySave.dry(b, 1e6F) && b.n == 0 && b.soak == 0F, "days later it is dry and clean");
   }
}
