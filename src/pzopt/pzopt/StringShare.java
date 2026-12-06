package pzopt;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * mc-ferrite (FerriteCore's string instance reduction, 2026-12-05, key {@code ferriteSlotKeys}): every character builds
 * its animation variable slots with keys lower-cased per slot, so the Louisville horde holds 226,703 Bool slot keys with
 * 108 distinct texts (12.5 MB of String + byte[]), plus the Float, String, Enum and Int slots (about 21 MB in all at the
 * end of the route). One String per text is handed out instead. The text is exactly what the stock expression computes
 * ({@code key.toLowerCase().trim()}); only the identity is shared. Bounded: past {@link #MAX} distinct inputs (a mod
 * that names variables dynamically) the stock expression runs uncached.
 */
public final class StringShare {
   public static final boolean SLOT_KEYS = Config.FERRITE_SLOT_KEYS;
   private static final int MAX = 16384;
   private static final ConcurrentHashMap<String, String> LOWER = new ConcurrentHashMap<>();
   private static final ConcurrentHashMap<String, String> VALUES = new ConcurrentHashMap<>();
   private static final AtomicLong CALLS = new AtomicLong();

   private StringShare() {
   }

   /** {@code key.toLowerCase().trim()}, one shared instance per resulting text. */
   public static String lowerTrim(String key) {
      CALLS.incrementAndGet();
      String r = LOWER.get(key);
      if (r != null) {
         return r;
      }
      String v = key.toLowerCase().trim();
      if (LOWER.size() >= MAX) {
         return v;
      }
      String shared = VALUES.putIfAbsent(v, v);
      if (shared == null) {
         shared = v;
      }
      LOWER.putIfAbsent(key, shared);
      return shared;
   }

   /** "calls=N inputs=M texts=K" since boot, for the census. */
   public static String summary() {
      return "calls=" + CALLS.get() + " inputs=" + LOWER.size() + " texts=" + VALUES.size();
   }
}
