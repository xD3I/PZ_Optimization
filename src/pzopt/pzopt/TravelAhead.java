package pzopt;

/**
 * {@code bakeAheadMs} (mc-c2me, 2026-12-05; C2ME's scheduling priority by direction of travel): the point the camera
 * character reaches in {@code bakeAheadMs} at its current velocity. pzopt.BakeScheduler grants "nearest first" within a
 * class; measured from the chunk the character stands in, the levels behind a moving car rank the same as the ones ahead
 * of it at the same distance, although the ones behind leave the screen first. With the key on the distance is measured
 * from the look-ahead chunk. One tracker per player, fed once a frame from the bake plan (game thread). A jump of more
 * than 200 squares a second is a teleport and no motion; a standing character looks ahead of itself by nothing.
 */
public final class TravelAhead {
   private static final TravelAhead[] players = new TravelAhead[4];
   private double x, y, vx, vy; // squares, squares / ns
   private long ns;

   public static TravelAhead get(int playerIndex) {
      TravelAhead t = players[playerIndex];
      if (t == null) {
         t = players[playerIndex] = new TravelAhead();
      }
      return t;
   }

   /** Once a frame: the character stands at (px, py) at {@code nowNs}. */
   public void update(double px, double py, long nowNs) {
      if (this.ns != 0L && nowNs > this.ns) {
         double dt = nowNs - this.ns;
         double nvx = (px - this.x) / dt, nvy = (py - this.y) / dt;
         if (Math.abs(nvx) * 1e9 < 200.0 && Math.abs(nvy) * 1e9 < 200.0) {
            double w = Math.min(1.0, dt / 100e6); // time constant 100 ms, whatever the frame rate
            this.vx += (nvx - this.vx) * w;
            this.vy += (nvy - this.vy) * w;
         } else {
            this.vx = 0.0;
            this.vy = 0.0;
         }
      }
      this.x = px;
      this.y = py;
      this.ns = nowNs;
   }

   /** The chunk x of the point reached in {@code aheadMs}. */
   public int chunkX(int aheadMs) {
      return (int)Math.floor((this.x + this.vx * aheadMs * 1e6) / 8.0);
   }

   public int chunkY(int aheadMs) {
      return (int)Math.floor((this.y + this.vy * aheadMs * 1e6) / 8.0);
   }
}
