package pzopt;

/** Conditions pass (b8, B116): the far / front square depths of IsoSprite.startTileDepthShader for one input key; immutable (final fields), so any thread sees a whole record. */
public final class BrDepth {
   public final int cx;
   public final int cy;
   public final int x;
   public final int y;
   public final int z;
   public final float far;
   public final float front;

   public BrDepth(int cx, int cy, int x, int y, int z, float far, float front) {
      this.cx = cx;
      this.cy = cy;
      this.x = x;
      this.y = y;
      this.z = z;
      this.far = far;
      this.front = front;
   }
}
