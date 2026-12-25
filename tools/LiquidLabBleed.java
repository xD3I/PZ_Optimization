package pzopt;

/** liquidBleeding in the lab: scene=bleed (a body bleeds out), bleedwalk (somebody walks along, having lost lost=0..1 of his health), bodies=N (N of them, side by side), bleeddrag (a corpse is dragged round two corners and let go). */
final class LiquidLabBleed {
   static float lost = 0.5F, all = 120F, ml = LiquidSeep.POOL_ML;
   static int bodies = 0;
   private static float visit, atX, atY;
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
      if (scene.equals("bleeddrag")) { // it lies for 3 s, then 4 squares at 0.9 a second, twice round a corner, then it lies again
         if (pools == null) {
            pools = new LiquidSeep.Pool[] {new LiquidSeep.Pool(0F, 0F, 0.4F, -0.4F, ml * much, all)};
         }
         visit -= dt;
         if (visit > 0F) {
            return;
         }
         float w = (float)Math.max(0.0, Math.min((t - 3.0) * 0.9, 9.0)), px = x - 1.5F + Math.min(w, 3.5F) - Math.max(0F, Math.min(w - 5F, 4F)), py = y - 0.5F + Math.max(0F, Math.min(w - 3.5F, 1.5F)), step = 0.06F - visit;
         visit = 0.06F;
         if (Math.hypot(px - atX, py - atY) > 0.001 && atX > 0F) {
            pools[0].smear(q, px, py, 0F, step, px - atX, py - atY);
         } else {
            pools[0].step(q, px, py, 0F, step, 0.2F);
         }
         atX = px;
         atY = py;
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
