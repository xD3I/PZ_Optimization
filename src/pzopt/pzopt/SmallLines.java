package pzopt;

/**
 * loops=D2: the line coordinates that lie 1 to {@code range} squares past one of a few points, per axis. A line v is in the
 * set when some point p has p < v and p >= v - range, so a point adds v = p + 1 .. p + range. One 64-bit word holds the
 * coordinates near the first point; points further off (the mouse while aiming) are kept as intervals.
 */
public final class SmallLines {
   private static final int BACK = 24;
   private int baseX, baseY, n, far;
   private long bitsX, bitsY;
   private int[] farX = new int[8], farY = new int[8], farR = new int[8];

   public void clear() {
      this.n = 0;
      this.far = 0;
      this.bitsX = this.bitsY = 0L;
   }

   public void add(int x, int y, int range) {
      if (this.n++ == 0) {
         this.baseX = x - BACK;
         this.baseY = y - BACK;
      }
      int dx = x + 1 - this.baseX, dy = y + 1 - this.baseY;
      if (dx >= 0 && dx + range <= 64 && dy >= 0 && dy + range <= 64) {
         long run = (1L << range) - 1L;
         this.bitsX |= run << dx;
         this.bitsY |= run << dy;
         return;
      }
      if (this.far == this.farX.length) {
         this.farX = java.util.Arrays.copyOf(this.farX, this.far * 2);
         this.farY = java.util.Arrays.copyOf(this.farY, this.far * 2);
         this.farR = java.util.Arrays.copyOf(this.farR, this.far * 2);
      }
      this.farX[this.far] = x;
      this.farY[this.far] = y;
      this.farR[this.far++] = range;
   }

   public boolean hasX(int v) {
      return has(v, v - this.baseX, this.bitsX, this.farX);
   }

   public boolean hasY(int v) {
      return has(v, v - this.baseY, this.bitsY, this.farY);
   }

   private boolean has(int v, int at, long bits, int[] points) {
      if (this.n == 0) {
         return false;
      }
      if (at >= 0 && at < 64 && (bits >>> at & 1L) != 0L) {
         return true;
      }
      for (int i = 0; i < this.far; i++) {
         if (points[i] < v && points[i] >= v - this.farR[i]) {
            return true;
         }
      }
      return false;
   }
}
