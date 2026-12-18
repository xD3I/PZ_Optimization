package pzopt;

/**
 * Conditions pass (b8): an immutable memo of one answer for a key read by identity and a source version, so a
 * reader on any thread sees the key, the version and the answer of one write together (final fields).
 */
public final class BrMemo {
   public final Object key;
   public final int version;
   public final boolean answer;

   public BrMemo(Object key, int version, boolean answer) {
      this.key = key;
      this.version = version;
      this.answer = answer;
   }
}
