package pzopt;

/** Conditions pass (b8): three numbers computed once for one logic frame (FrameTick.frame()); immutable, so threads never see a torn record. */
public final class BrFrame {
   public final int frame;
   public final float a;
   public final float b;
   public final float c;

   public BrFrame(int frame, float a, float b, float c) {
      this.frame = frame;
      this.a = a;
      this.b = b;
      this.c = c;
   }
}
