package pzopt;

/** Conditions pass (b8, B391): an int answer for one key compared by identity; immutable. */
public final class BrKeyInt {
   public final Object key;
   public final int value;

   public BrKeyInt(Object key, int value) {
      this.key = key;
      this.value = value;
   }
}
