package pzopt;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import pzopt.ds.NameTable;

/**
 * lookupMemo (f8-resid 2026-10-15, exact): two game lookups that walk a {@code TreeMap} with
 * {@code String.CASE_INSENSITIVE_ORDER} (every compare folds the case of both strings char by char) get an exact-string hash
 * memo in front:
 * <ul>
 *   <li>{@code FileGuidTable.getFilePathFromGuid} / {@code getGuidFromFilePath}: ~12,000 guids; every clothing item of a
 *   zombie being dressed asks it (OutfitManager.getClothingItem), ~20 times a zombie. On the Louisville bench a spawn or
 *   model-add burst spent 8-20 ms a second there (asprof, run resid-diag1, route s1.5-3.2 and s10.4-10.9).</li>
 *   <li>{@code AnimationVariableHandlePool.getOrCreate}: every new character registers its animation variables by name
 *   (IsoGameCharacter.registerVariableCallbacks).</li>
 * </ul>
 * A memo entry maps the caller's exact string to what the tree returned for it; the tree is case-insensitive, so the
 * answer for one spelling never changes while the tree does not. FileGuidTable's trees change only in {@code loaded()} /
 * {@code clear()}, which drop the memo; the handle pool only grows (a name's handle, once made, is never replaced).
 * Dev check {@code devLookupMemoCheck}: every memo hit is compared with the tree's answer (log line, mismatches).
 */
public final class LookupMemo {
   private LookupMemo() {
   }

   public static final boolean ON = Config.LOOKUP_MEMO && Overrides.enabled();
   private static final boolean CHECK = Config.DEV_LOOKUP_MEMO_CHECK;
   /** ConcurrentHashMap takes no null values: a lookup that found nothing. */
   public static final String NONE = new String("<pzopt: none>");
   private static final AtomicLong hits = new AtomicLong(), misses = new AtomicLong(), checked = new AtomicLong(), bad = new AtomicLong();
   private static volatile long lastLogNs;

   /** AnimationVariableHandlePool: exact name -> its handle (handles are never replaced). */
   public static final ConcurrentHashMap<String, Object> HANDLES = new ConcurrentHashMap<>(1024);

   private static final NameTable<Object> HANDLE_TABLE = Ds.LOOKUP_MEMO ? new NameTable<>(512, false) : null; // dsLookupMemo
   private static final boolean NO_COUNT = Ds.LOOKUP_MEMO && Ds.variant(Ds.F_LOOKUP_MEMO, "nocount"); // the variant: the stock maps without the counters

   /** FileGuidTable's memo with dsLookupMemo: the table lookups read, written under this object's monitor; the map itself stays empty outside a check or an alternation. */
   private static final class StringMemo extends ConcurrentHashMap<String, String> {
      private static final long serialVersionUID = 1L;
      final transient NameTable<String> table = new NameTable<>(256, false);

      StringMemo() {
         super(Ds.KEEP || NO_COUNT ? 256 : 1);
      }
   }

   public static Map<String, String> newStringMemo() {
      return Ds.LOOKUP_MEMO ? new StringMemo() : new ConcurrentHashMap<>(256);
   }

   private static boolean tableOn() {
      return Ds.lookupMemoOn() && !NO_COUNT;
   }

   /** AnimationVariableHandlePool: the handle given out for exactly this name, or null. */
   public static Object handle(String name) {
      if (tableOn()) {
         Object h = HANDLE_TABLE.get(name);
         if (Ds.CHECK) {
            Ds.checkSame(Ds.F_LOOKUP_MEMO, HANDLES.get(name), h, name);
         }
         return h;
      }
      return HANDLES.get(name);
   }

   /** AnimationVariableHandlePool, under its lock. */
   public static void putHandle(String name, Object handle) {
      if (Ds.LOOKUP_MEMO && !NO_COUNT) {
         if (Ds.KEEP) { // the stock map first: a reader that finds the name in the table finds it there too (b13's check read one
            HANDLES.put(name, handle); // handle in between on another thread: stock null, ours the handle; a race of the check, not of the table)
            if (Ds.CHECK) {
               Ds.extra(Ds.F_LOOKUP_MEMO, 1);
            }
         }
         HANDLE_TABLE.put(name, handle);
         return;
      }
      HANDLES.put(name, handle);
   }

   private static String fromTable(StringMemo m, Map<String, String> tree, String key) {
      String v = m.table.get(key);
      if (v == null) {
         String t = tree.get(key);
         remember(m, key, t == null ? NONE : t);
         return t;
      }
      String r = v == NONE ? null : v;
      if (Ds.CHECK) {
         Ds.checkSame(Ds.F_LOOKUP_MEMO, tree.get(key), r, key);
      }
      return r;
   }

   private static void remember(StringMemo m, String key, String value) {
      synchronized (m) {
         m.table.put(key, value);
      }
      if (Ds.KEEP) {
         m.put(key, value);
      }
   }

   /** FileGuidTable: the memoised answer of {@code tree.get(key)}, or the tree's own. */
   public static String get(Map<String, String> memo, Map<String, String> tree, String key) {
      if (key == null) {
         return tree.get(key);
      }
      StringMemo m = Ds.LOOKUP_MEMO && !NO_COUNT && memo instanceof StringMemo s ? s : null;
      if (m != null && tableOn()) {
         return fromTable(m, tree, key);
      }
      String v = memo.get(key);
      if (v == null) {
         miss();
         String t = tree.get(key);
         if (m != null) {
            remember(m, key, t == null ? NONE : t);
         } else {
            memo.put(key, t == null ? NONE : t);
         }
         return t;
      }
      hit();
      String r = v == NONE ? null : v;
      if (CHECK) {
         check(r, tree.get(key));
      }
      return r;
   }

   /** Dev check: one memo answer against the tree's. */
   public static void check(Object memo, Object tree) {
      checked.incrementAndGet();
      if (memo != tree && (memo == null || !memo.equals(tree))) {
         bad.incrementAndGet();
      }
      long now = System.nanoTime();
      if (now - lastLogNs > 10_000_000_000L) {
         lastLogNs = now;
         Log.info("lookup memo: hits " + hits.get() + ", misses " + misses.get() + ", checked " + checked.get() + ", mismatches " + bad.get());
      }
   }

   public static void hit() {
      if (Ds.lookupMemoOn()) { // dsLookupMemo: no counter that every worker writes
         return;
      }
      hits.incrementAndGet();
   }

   public static void miss() {
      if (Ds.lookupMemoOn()) {
         return;
      }
      misses.incrementAndGet();
   }

   public static boolean checking() {
      return CHECK;
   }

   public static String describe() {
      return "lookup_memo=hits:" + hits.get() + ",misses:" + misses.get() + ",checked:" + checked.get() + ",mismatches:" + bad.get();
   }
}
