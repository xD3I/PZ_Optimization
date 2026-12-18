package pzopt;

/** Conditions pass (b8, B540): an int answer with the change counter and the alias-map generation it was read at; immutable. */
public final class BrIntMemo {
   public final int mod;
   public final int gen;
   public final int value;

   public BrIntMemo(int mod, int gen, int value) {
      this.mod = mod;
      this.gen = gen;
      this.value = value;
   }
}
