package pzopt;

/** pplClipBase: the light under a torch, against the native's own sum. */
public class UnderTorchTest {
   private static final float[] NONE = {0, 0, 0};

   public static void main(String[] args) {
      float[] torch = {1.0F, 0.82F, 0.71F};
      // noon: nothing under the torch is darker than the day, whatever was remembered (nothing, black, the night)
      for (int share : new int[] {-1, 0, UnderTorch.share(0.3F, 0.3F, 0.3F, new float[] {1, 1, 1})}) {
         for (float k : new float[] {0.05F, 0.4F, 1.0F}) {
            check("noon", run(new float[] {1, 1, 1}, scale(torch, k), new float[] {1, 1, 1}, true, share), 1, 1, 1);
         }
      }
      // any hour outdoors, any torch strength, no memory: exactly the ambient
      for (float a = 0.1F; a <= 1.0F; a += 0.1F) {
         for (float k = 0.1F; k <= 1.0F; k += 0.1F) {
            float[] amb = {a, a * 0.95F, Math.min(1, a * 1.03F)};
            check("ambient " + a + " torch " + k, run(amb, scale(torch, k), amb, true, -1), amb[0], amb[1], amb[2]);
         }
      }
      // a street lamp at night: its light stays under the torch
      float[] lamp = {0.27F, 0.26F, 0.28F};
      UnderTorch.lamp(lamp, 1.0F, 0.627F, 0.157F, 5.0F, 16.0F);
      check("the lamp's falloff", lamp, 0.6875F, 0.431F, 0.28F);
      check("street lamp", run(lamp, torch, lamp, true, -1), lamp[0], lamp[1], lamp[2]);
      // a wall keeps half of a lamp away: remembered, and still right after the lamp dims or the hour changes
      int half = UnderTorch.share(0.5F, 0.45F, 0.4F, new float[] {1.0F, 0.9F, 0.8F});
      check("half the lamp", run(new float[] {0.5F, 0.45F, 0.4F}, torch, new float[] {1.0F, 0.9F, 0.8F}, false, half), 0.5F, 0.45F, 0.4F);
      check("half of a dimmer lamp", run(new float[] {0.4F, 0.36F, 0.32F}, torch, new float[] {0.8F, 0.72F, 0.64F}, false, half), 0.4F, 0.36F, 0.32F);
      // no memory: a channel under 1 tells the others (red cut off, blue not)
      check("told by blue", run(new float[] {0.3F, 0.3F, 0.2F}, new float[] {0.9F, 0.75F, 0.6F}, new float[] {0.6F, 0.6F, 0.4F}, false, -1), 0.3F, 0.3F, 0.2F);
      // beside a street lamp, blue under 1 and all ambient, the game's own ambient half of what arrives: the lamp's colour, not yellow
      float[] by = new float[3];
      UnderTorch.base(by, new float[] {1, 1, 0.859F}, new float[] {0.812F, 0.667F, 0.573F}, NONE, new float[] {0.86F, 0.54F, 0.15F}, new float[] {0.86F, 0.54F, 0.286F}, new float[] {0.278F, 0.27F, 0.286F}, -1);
      check("beside a street lamp", by, 0.86F, 0.54F, 0.286F);
      // a headlight the torch outshone comes back; one brighter than the torch: the torch was never added
      float[] out = new float[3];
      UnderTorch.base(out, new float[] {1, 1, 1}, new float[] {1, 0.9F, 0.8F}, new float[] {0.4F, 0.4F, 0.4F}, new float[] {0.3F, 0.3F, 0.3F}, new float[] {0.3F, 0.3F, 0.3F}, new float[] {0.3F, 0.3F, 0.3F}, -1);
      check("headlight outshone", out, 0.7F, 0.7F, 0.7F);
      UnderTorch.base(out, new float[] {1, 1, 1}, NONE, NONE, new float[] {0.3F, 0.3F, 0.3F}, new float[] {0.3F, 0.3F, 0.3F}, new float[] {0.3F, 0.3F, 0.3F}, 0);
      check("headlight brighter", out, 1, 1, 1);
      // a torch listed behind a wall: nothing of it is in the light, and nothing may be taken out; a real one is seen
      float[] weak = scale(torch, 0.2F);
      for (int share : new int[] {-1, UnderTorch.share(lamp[0], lamp[1], lamp[2], lamp)}) {
         yes("behind a wall", !UnderTorch.added(lamp, weak, lamp, share, true));
         yes("in the beam", UnderTorch.added(new float[] {lamp[0] + weak[0], lamp[1] + weak[1], lamp[2] + weak[2]}, weak, lamp, share, true));
      }
      yes("a room never seen without a torch", UnderTorch.added(lamp, weak, new float[] {0.9F, 0.9F, 0.9F}, -1, false));
      yes("all cut off: cannot be told", UnderTorch.added(new float[] {1, 1, 1}, torch, lamp, -1, true));
      // a wall: own light 70, floor corners 200, ceiling corners 60: down to 60, not to 0; a plain gradient stays
      yes("wall over headlights", (PixelLight.wallFloor(128 - 70, 70, 60) & 0xFF) == 128 - 5);
      yes("plain wall", (PixelLight.wallFloor(128 - 20, 200, 160) & 0xFF) == 128 - 20);
      yes("brighter towards the ceiling", (PixelLight.wallFloor(128 + 30, 100, 160) & 0xFF) == 128 + 30);
      System.out.println("UnderTorchTest: ok");
   }

   /** The native's sum of base and torch, cut off at 1, taken apart again. */
   private static float[] run(float[] base, float[] torch, float[] model, boolean outside, int share) {
      float[] out = new float[3], light = new float[3];
      for (int i = 0; i < 3; i++) {
         light[i] = Math.min(1.0F, base[i] + torch[i]);
      }
      UnderTorch.base(out, light, torch, NONE, model, model, outside ? model : NONE, share);
      return out;
   }

   private static float[] scale(float[] v, float k) {
      return new float[] {v[0] * k, v[1] * k, v[2] * k};
   }

   private static void yes(String what, boolean ok) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }

   private static void check(String what, float[] v, float r, float g, float b) {
      if (Math.abs(v[0] - r) > 0.006F || Math.abs(v[1] - g) > 0.006F || Math.abs(v[2] - b) > 0.006F) {
         throw new AssertionError(what + ": " + v[0] + " " + v[1] + " " + v[2] + ", expected " + r + " " + g + " " + b);
      }
   }
}
