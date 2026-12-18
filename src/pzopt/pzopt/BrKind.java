package pzopt;

/** Conditions pass (b8, B44): kind bits with the three counters they were computed at (load epoch, property flags, tile type); immutable. */
public final class BrKind {
   public final int epoch;
   public final int props;
   public final int type;
   public final int kind;

   public BrKind(int epoch, int props, int type, int kind) {
      this.epoch = epoch;
      this.props = props;
      this.type = type;
      this.kind = kind;
   }
}
