package pzopt;

/** liquidBleeding: the less health the more blood; a body gives what it has, quickly at first, at every frame rate, and then nothing; the ring takes no more than it holds. */
public class LiquidSeepTest {
   private static float volume(LiquidGpu.Params q) {
      float v = 0F;
      for (int i = 0; i < q.nSeeps; i++) {
         int o = i * LiquidSeep.WORDS;
         float r = q.seeps[o + 8];
         v += 4.18879F * r * r * r * q.scale * q.seeps[o + 9] * 1e6F; // ml, as LiquidFilmGlsl.DEPOSIT works it out
      }
      return v;
   }

   public static void main(String[] args) {
      Check.check(LiquidSeep.drops(0F) == 0F && LiquidSeep.flow(0F) == 0F, "unhurt: nothing");
      for (int i = 1; i <= 100; i++) {
         float a = (i - 1) / 100F, b = i / 100F;
         Check.check(LiquidSeep.drops(b) > LiquidSeep.drops(a) && LiquidSeep.flow(b) > LiquidSeep.flow(a), "more at " + b);
         Check.check(i == 1 || LiquidSeep.flow(b) < LiquidSeep.flow(a) * 2F + 0.05F, "no jump at " + b);
      }
      Check.check(LiquidSeep.drops(0.1F) < 2F && LiquidSeep.drops(1F) > 15F, "drops, then a run");
      Check.check(LiquidSeep.out(0F, 120F) == 0F && Math.abs(LiquidSeep.out(120F, 120F) - 1F) < 1e-3F && LiquidSeep.out(500F, 120F) == LiquidSeep.out(120F, 120F), "all of it, and no more");
      Check.check(LiquidSeep.out(12F, 120F) > 0.24F && LiquidSeep.out(120F, 120F) - LiquidSeep.out(108F, 120F) < 0.03F, "quickly at first, then less");
      for (int fps : new int[] {20, 60, 240}) {
         LiquidSeep.Pool p = new LiquidSeep.Pool(0F, 0F, 0.4F, 0.2F, 500F, 60F);
         LiquidGpu.Params q = new LiquidGpu.Params();
         float ml = 0F, far = 0F;
         boolean more = true;
         for (int f = 0; f < 90 * fps && more; f++) {
            more = p.step(q, 0F, 0F, 0F, 1F / fps, 0.15F);
            ml += volume(q);
            for (int i = 0; i < q.nSeeps; i++) {
               far = Math.max(far, (float)Math.hypot(q.seeps[i * LiquidSeep.WORDS], q.seeps[i * LiquidSeep.WORDS + 1]));
            }
            q.nSeeps = 0;
         }
         Check.check(!more && ml > 480F && ml < 510F, "500 ml at " + fps + " fps: " + ml);
         Check.check(far > 0.25F && far < 1.2F, "the puddle stays by the body: " + far);
         LiquidSeep.Drip d = new LiquidSeep.Drip();
         int n = 0;
         for (int f = 0; f < 60 * fps; f++) {
            n += d.due(0.5F, 1F / fps, 1F);
         }
         float want = 60F * LiquidSeep.drops(0.5F);
         Check.check(Math.abs(n - want) < 0.25F * want, "drops at " + fps + " fps: " + n + " of " + want);
      }
      LiquidGpu.Params q = new LiquidGpu.Params();
      LiquidSeep.Pool back = new LiquidSeep.Pool(0F, 0F, 0.4F, 0.2F, 500F, 60F);
      back.age = 200F; // it bled while nobody was there
      back.step(q, 0F, 0F, 0F, 0.02F, 0.15F);
      Check.check(q.nSeeps > 10 && Math.abs(volume(q) - 500F) < 2F, "all of it at once when one comes back: " + volume(q));
      LiquidSeep.Pool drag = new LiquidSeep.Pool(0F, 0F, 0.4F, 0.2F, 500F, 60F);
      float laid = 0F, side = 0F;
      for (int f = 0; f < 1000; f++) { // dragged for a minute: all of it lies along the way
         q.nSeeps = 0;
         drag.smear(q, f * 0.054F, 0F, 0F, 0.06F, 0.054F, 0F);
         laid += volume(q);
         for (int i = 0; i < q.nSeeps; i++) {
            side = Math.max(side, Math.abs(q.seeps[i * LiquidSeep.WORDS + 1]));
         }
      }
      Check.check(laid > 400F && laid < 600F && side < 0.14F, "a streak: " + laid + " ml, " + side + " m to the side");
      q.nSeeps = 0;
      LiquidSeep.drop(q, 0F, 0F, 0F, 0F, 0F, 0.4F);
      LiquidSeep.well(q, 0F, 0F, 0F, 0.05F, 2F);
      Check.check(Math.abs(volume(q) - 2.4F) < 0.01F, "a drop's and a spot's own amount: " + volume(q));
      for (int i = 0; i < 2 * LiquidSeep.MOST; i++) {
         LiquidSeep.drop(q, 0F, 0F, 0F, 0F, 0F, 0.4F);
      }
      Check.check(q.nSeeps == LiquidSeep.MOST, "no more than fit");
      System.out.println("LiquidSeepTest ok");
   }
}
