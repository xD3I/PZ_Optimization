package pzopt;

/**
 * The loop pass (2026-12-17): one switch per loop rewrite, so each can be measured alone. {@code loops} lists the items that
 * are on ({@code none}, {@code all}, or a comma list such as {@code L6,L19,D1}; H1 is L13, H2 is L4).
 * <ul>
 * <li>{@code LoopAb.L6}: the item is on in this run. Code that keeps an item's extra state (a counter, an index, a flag)
 * tests this one, so the state stays true in both halves of an alternating run.</li>
 * <li>{@code LoopAb.on(LoopAb.I_L6)}: the item answers this frame. The same constant as above unless the item is listed in
 * {@code devGtAlternateKeys} as {@code loop:L6} ({@code loop:all}: every item that is on): then it follows GtAb's phase,
 * which flips at a frame start only.</li>
 * </ul>
 * Both fold to constants in compiled code. The names share GtAb bit 47 with the other passes' helpers.
 */
public final class LoopAb {
   private LoopAb() {
   }

   public static final int I_L1 = 0, I_L2 = 1, I_L3 = 2, I_L4 = 3, I_L5 = 4, I_L6 = 5, I_L7 = 6, I_L8 = 7;
   public static final int I_L9 = 8, I_L10 = 9, I_L11 = 10, I_L12 = 11, I_L13 = 12, I_L14 = 13, I_L15 = 14, I_L16 = 15;
   public static final int I_L17 = 16, I_L18 = 17, I_L19 = 18, I_L20 = 19, I_L21 = 20, I_L22 = 21, I_L23 = 22, I_L24 = 23;
   public static final int I_L25 = 24, I_L26 = 25, I_L27 = 26, I_L28 = 27, I_L29 = 28, I_L30 = 29, I_L31 = 30, I_L32 = 31;
   public static final int I_L33 = 32, I_L34 = 33, I_L35 = 34, I_L36 = 35, I_L37 = 36, I_L38 = 37, I_L40 = 38, I_L41 = 39;
   public static final int I_L42 = 40, I_L43 = 41, I_L44 = 42, I_L45 = 43, I_L46 = 44, I_L47 = 45, I_L48 = 46, I_L49 = 47;
   public static final int I_L50 = 48, I_L51 = 49, I_L52 = 50, I_L53 = 51, I_L54 = 52, I_L55 = 53, I_L56 = 54, I_L57 = 55;
   public static final int I_L58 = 56, I_L59 = 57, I_L60 = 58, I_L61 = 59, I_H5 = 60, I_H6 = 61, I_H13 = 62, I_A1 = 63;
   public static final int I_A2 = 64, I_A5 = 65, I_A6 = 66, I_A7 = 67, I_A8 = 68, I_D1 = 69, I_D2 = 70, I_D3 = 71;
   public static final int I_D4 = 72, I_D5 = 73, I_G15 = 74, I_G17 = 75, I_F1 = 76, I_F2 = 77, I_F3 = 78, I_F4 = 79;
   public static final int I_F5 = 80, I_X1 = 81, I_X2 = 82, I_X3 = 83, I_X4 = 84, I_X5 = 85, I_X6 = 86, I_F6 = 87;
   public static final int I_G1 = 88, I_G6 = 89, I_G7 = 90, I_G9 = 91, I_E6 = 92, I_A16 = 93, I_E5 = 94;

   private static final String[] IDS = {"L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8", "L9", "L10", "L11", "L12", "L13", "L14", "L15", "L16", "L17", "L18", "L19", "L20", "L21", "L22", "L23", "L24", "L25", "L26", "L27", "L28", "L29", "L30", "L31", "L32", "L33", "L34", "L35", "L36", "L37", "L38", "L40", "L41", "L42", "L43", "L44", "L45", "L46", "L47", "L48", "L49", "L50", "L51", "L52", "L53", "L54", "L55", "L56", "L57", "L58", "L59", "L60", "L61", "H5", "H6", "H13", "A1", "A2", "A5", "A6", "A7", "A8", "D1", "D2", "D3", "D4", "D5", "G15", "G17", "F1", "F2", "F3", "F4", "F5", "X1", "X2", "X3", "X4", "X5", "X6", "F6", "G1", "G6", "G7", "G9", "E6", "A16", "E5"};

   private static final long[] KEYS = Overrides.enabled() ? parse(Config.LOOPS) : new long[2];
   private static final long KEY_LO = KEYS[0], KEY_HI = KEYS[1];

   public static final boolean L1 = has(I_L1), L2 = has(I_L2), L3 = has(I_L3), L4 = has(I_L4), L5 = has(I_L5), L6 = has(I_L6), L7 = has(I_L7), L8 = has(I_L8);
   public static final boolean L9 = has(I_L9), L10 = has(I_L10), L11 = has(I_L11), L12 = has(I_L12), L13 = has(I_L13), L14 = has(I_L14), L15 = has(I_L15), L16 = has(I_L16);
   public static final boolean L17 = has(I_L17), L18 = has(I_L18), L19 = has(I_L19), L20 = has(I_L20), L21 = has(I_L21), L22 = has(I_L22), L23 = has(I_L23), L24 = has(I_L24);
   public static final boolean L25 = has(I_L25), L26 = has(I_L26), L27 = has(I_L27), L28 = has(I_L28), L29 = has(I_L29), L30 = has(I_L30), L31 = has(I_L31), L32 = has(I_L32);
   public static final boolean L33 = has(I_L33), L34 = has(I_L34), L35 = has(I_L35), L36 = has(I_L36), L37 = has(I_L37), L38 = has(I_L38), L40 = has(I_L40), L41 = has(I_L41);
   public static final boolean L42 = has(I_L42), L43 = has(I_L43), L44 = has(I_L44), L45 = has(I_L45), L46 = has(I_L46), L47 = has(I_L47), L48 = has(I_L48), L49 = has(I_L49);
   public static final boolean L50 = has(I_L50), L51 = has(I_L51), L52 = has(I_L52), L53 = has(I_L53), L54 = has(I_L54), L55 = has(I_L55), L56 = has(I_L56), L57 = has(I_L57);
   public static final boolean L58 = has(I_L58), L59 = has(I_L59), L60 = has(I_L60), L61 = has(I_L61), H5 = has(I_H5), H6 = has(I_H6), H13 = has(I_H13), A1 = has(I_A1);
   public static final boolean A2 = has(I_A2), A5 = has(I_A5), A6 = has(I_A6), A7 = has(I_A7), A8 = has(I_A8), D1 = has(I_D1), D2 = has(I_D2), D3 = has(I_D3);
   public static final boolean D4 = has(I_D4), D5 = has(I_D5), G15 = has(I_G15), G17 = has(I_G17), F1 = has(I_F1), F2 = has(I_F2), F3 = has(I_F3), F4 = has(I_F4);
   public static final boolean F5 = has(I_F5), X1 = has(I_X1), X2 = has(I_X2), X3 = has(I_X3), X4 = has(I_X4), X5 = has(I_X5), X6 = has(I_X6), F6 = has(I_F6);
   public static final boolean G1 = has(I_G1), G6 = has(I_G6), G7 = has(I_G7), G9 = has(I_G9), E6 = has(I_E6), A16 = has(I_A16), E5 = has(I_E5);

   private static final long[] ALT1 = Config.DEV_GT_ALTERNATE > 0 ? parseAlternate(Config.DEV_GT_ALTERNATE_KEYS) : new long[2];
   private static final long[] ALT2 = Config.DEV_GT_ALTERNATE2 > 0 ? parseAlternate(Config.DEV_GT_ALTERNATE_KEYS2) : new long[2];
   private static final long ALT1_LO = ALT1[0], ALT1_HI = ALT1[1], ALT2_LO = ALT2[0], ALT2_HI = ALT2[1];
   private static final boolean ANY = (ALT1_LO | ALT1_HI | ALT2_LO | ALT2_HI) != 0L;

   private static boolean has(int id) {
      return ((id < 64 ? KEY_LO : KEY_HI) & 1L << id) != 0L;
   }

   /** The item answers this frame ({@code id}: a constant of this class). */
   public static boolean on(int id) {
      return ((id < 64 ? KEY_LO : KEY_HI) & 1L << id) != 0L && (!ANY || phase(id));
   }

   private static boolean phase(int id) {
      long bit = 1L << id;
      return (((id < 64 ? ALT1_LO : ALT1_HI) & bit) == 0L || !GtAb.offPhase1()) && (((id < 64 ? ALT2_LO : ALT2_HI) & bit) == 0L || !GtAb.offPhase2());
   }

   /** GtAb.parse: a name of this pass ({@code loop:<id>}, {@code loop:all}) shares GtAb bit 47 (timers on); 0 for any other name. */
   static long bit(String name) {
      return name.startsWith("loop:") ? 1L << 47 : 0L;
   }

   private static int index(String id) {
      String n = id.equalsIgnoreCase("H1") ? "L13" : id.equalsIgnoreCase("H2") ? "L4" : id;
      for (int i = 0; i < IDS.length; i++) {
         if (IDS[i].equalsIgnoreCase(n)) {
            return i;
         }
      }
      return -1;
   }

   /** The items of a {@code loops} value as two 64-bit words. */
   static long[] parse(String keys) {
      long[] m = new long[2];
      if (keys != null) {
         for (String k : keys.split(",")) {
            add(m, k.trim());
         }
      }
      return m;
   }

   static long[] parseAlternate(String keys) {
      long[] m = new long[2];
      if (keys != null) {
         for (String k : keys.split(",")) {
            k = k.trim();
            if (k.startsWith("loop:")) {
               add(m, k.substring(5));
            } else if (k.equals("all")) {
               add(m, k);
            }
         }
      }
      return m;
   }

   private static void add(long[] m, String k) {
      if (k.isEmpty() || k.equalsIgnoreCase("none")) {
         return;
      }
      if (k.equalsIgnoreCase("all")) {
         for (int i = 0; i < IDS.length; i++) {
            m[i >> 6] |= 1L << i;
         }
         return;
      }
      int i = index(k);
      if (i < 0) {
         System.err.println("[pzopt] loops: no item " + k); // not the game's log: an early class may be the first to ask
         return;
      }
      m[i >> 6] |= 1L << i;
   }

   static String names(long[] m) {
      StringBuilder b = new StringBuilder();
      for (int i = 0; i < IDS.length; i++) {
         if ((m[i >> 6] & 1L << i) != 0L) {
            b.append(b.isEmpty() ? "" : ",").append(IDS[i]);
         }
      }
      return b.isEmpty() ? "none" : b.toString();
   }

   static String name(int id) {
      return IDS[id];
   }

   static int count() {
      return IDS.length;
   }

   /** The items that are on and alternating, and the check counts (run summary, console settings line). */
   public static String describe() {
      return names(KEYS) + (ANY ? " alternating " + names(ALT1) + " | " + names(ALT2) : "") + LoopCheck.describe();
   }
}
