package pzopt;

/**
 * pixelLight (pplClipBase): the light a square has without the handheld torch on it.
 *
 * <p>The native hands out one colour per square: max(ambient, lamp colour x (1 - distance / reach) of every lamp) + the
 * brightest torch or vehicle light, cut off at 1 (measured 2026-12-29, harness {@code devAmbientTrace}). The composite wants
 * the torch apart. A channel under 1 gives the rest exactly (light - torch). One cut off at 1 has lost it: it is worked out
 * from the ambient and the lamps the native lists there ({@code model}), times the share of that model the square had when
 * it was last seen without a torch (walls, windows: what the model does not know).
 */
final class UnderTorch {
   private static final float CUT = 0.999F;

   private UnderTorch() {
   }

   /** The share of the model a square's own light is, 10 bits a channel (0 .. 4); -1 where nothing can be told. */
   static int share(float r, float g, float b, float[] model) {
      if (model[0] < 0.02F || model[1] < 0.02F || model[2] < 0.02F) {
         return -1;
      }
      return share1(r, model[0]) | share1(g, model[1]) << 10 | share1(b, model[2]) << 20;
   }

   private static int share1(float light, float model) {
      return Math.max(0, Math.min(1023, Math.round(light / model * 256.0F)));
   }

   /**
    * @param light the native's light, {@code torch} what the torch added to it (0: hidden, or a headlight outshone it),
    *        {@code outshone} a vehicle light the torch outshone (it comes back on top)
    * @param model the ambient outdoors and the lamps, {@code guess} what to take when nothing is known of the square
    * @param floor the least a cut off channel can have (outdoors the ambient, else 0)
    * @param share {@link #share}, -1 unknown
    */
   static void base(float[] out, float[] light, float[] torch, float[] outshone, float[] model, float[] guess, float[] floor, int share) {
      float told = 0.0F;
      int exact = 0;
      for (int i = 0; i < 3; i++) {
         if (!cut(light[i], torch[i]) && guess[i] >= 0.02F) {
            told += Math.min(4.0F, Math.max(0.0F, light[i] - torch[i]) / guess[i]); // (of the guess: the model's ambient is the game's, not what arrives)
            exact++;
         }
      }
      for (int i = 0; i < 3; i++) {
         float least = Math.max(0.0F, light[i] - torch[i]);
         float v = least;
         if (cut(light[i], torch[i])) {
            float s = share >= 0 ? (share >> 10 * i & 1023) / 256.0F : -1.0F;
            // the square's memory first, then what its channels under 1 say, then the guess
            v = Math.max(Math.max(least, floor[i]), s >= 0.0F ? model[i] * s : exact > 0 ? guess[i] * told / exact : guess[i]);
         }
         out[i] = Math.min(light[i], v + outshone[i]);
      }
   }

   /**
    * Whether the native added the torch it lists for a square: behind a wall it lists it and adds nothing, and where a lamp
    * lights the square its brightness does not show that. False only when the square's light fits the ambient and the lamps
    * better as it is than with the torch taken out (a lit bush outside the window went dark when a torch came on indoors).
    */
   static boolean added(float[] light, float[] torch, float[] model, int share, boolean outside) {
      if (share < 0 && !outside) {
         return true; // (a room's light is only known from memory)
      }
      float with = 0.0F, without = 0.0F;
      for (int i = 0; i < 3; i++) {
         if (!cut(light[i], torch[i])) {
            float own = share >= 0 ? model[i] * ((share >> 10 * i & 1023) / 256.0F) : model[i];
            with += Math.abs(light[i] - torch[i] - own);
            without += Math.abs(light[i] - own);
         }
      }
      return with <= without;
   }

   static boolean cut(float light, float torch) {
      return light >= CUT || torch >= 0.99F;
   }

   /** A lamp's light at a distance joins a square's model. */
   static void lamp(float[] model, float r, float g, float b, float distance, float reach) {
      float k = 1.0F - distance / reach;
      if (k > 0.0F) {
         model[0] = Math.max(model[0], r * k);
         model[1] = Math.max(model[1], g * k);
         model[2] = Math.max(model[2], b * k);
      }
   }
}
