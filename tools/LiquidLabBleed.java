package pzopt;

/** liquidBleeding in the lab: scene=bleed (a body bleeds out), bleedwalk (somebody walks along, having lost lost=0..1 of his health), bodies=N (N of them, side by side). */
final class LiquidLabBleed {
   static float lost = 0.5F, all = 120F, ml = LiquidSeep.POOL_ML;
   static int bodies = 0;
   private static LiquidSeep.Pool[] pools;
   private static final LiquidSeep.Drip DRIP = new LiquidSeep.Drip();

   static void frame(LiquidGpu.Params q, String scene, double t, float dt, float much, float x, float y) {
      q.live = scene.equals("street") && t < 1.0;
      if (scene.equals("bleedwalk")) { // three rounds: 0.8 squares a second, then he stands
         float w = (float)Math.min(t * 0.8, 6.0), px = 1F + w, py = 4.5F;
         for (int n = DRIP.due(lost, dt, 1F); n > 0; n--) {
            LiquidSeep.drop(q, px + (LiquidSeep.RNG.f() - 0.5F) * 0.2F, py + (LiquidSeep.RNG.f() - 0.5F) * 0.2F, 0F, w < 6F ? 0.8F : 0F, 0F, LiquidSeep.Drip.ml(lost, 1F, much));
         }
         return;
      }
      if (pools == null) {
         pools = new LiquidSeep.Pool[Math.max(1, bodies)];
         for (int i = 0; i < pools.length; i++) {
            pools[i] = new LiquidSeep.Pool(0F, 0F, 0.4F, -0.4F, ml * much * (0.6F + 0.75F * LiquidSeep.RNG.f()), all);
         }
      }
      int row = (int)Math.ceil(Math.sqrt(pools.length));
      for (int i = 0; i < pools.length; i++) {
         if (pools[i].age < pools[i].all) {
            pools[i].step(q, x + (i % row) * 1.7F, y + (i / row) * 1.7F, 0F, dt, 0.15F);
         }
      }
   }
}
