package pzopt;

/**
 * The loop pass (2026-12-17): one switch per loop rewrite, so each can be measured alone. {@code loops} lists the items that
 * are on ({@code none}, {@code exact} ({@link #EXACT}), {@code all}, or a comma list such as {@code L6,L19,D1}; H1 is L13, H2 is L4).
 * <ul>
 * <li>{@code LoopAb.L6}: the item is on in this run. Code that keeps an item's extra state (a counter, an index, a flag)
 * tests this one, so the state stays true in both halves of an alternating run.</li>
 * <li>{@code LoopAb.on(LoopAb.I_L6)}: the item answers this frame. The same constant as above unless the item is listed in
 * {@code devGtAlternateKeys} as {@code loop:L6} ({@code loop:all}: every item that is on): then it follows GtAb's phase,
 * which flips at a frame start only. An item listed in {@code devLoopActionKeys} follows the state the harness's
 * {@code ui_script=loopab} asked for its current action ({@link LoopActionAb}), also applied at a frame start.</li>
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
   public static final int I_B2 = 95, I_B16 = 96, I_C15 = 97, I_D11 = 98, I_D12 = 99, I_D13 = 100, I_D15 = 101, I_D16 = 102;
   public static final int I_D17 = 103, I_D18 = 104, I_D25 = 105, I_F12 = 106, I_G3 = 107, I_G8 = 108, I_G10 = 109, I_G12 = 110;
   public static final int I_G13 = 111, I_N2 = 112, I_N3 = 113, I_N17 = 114, I_G5 = 115;
   // sixth round
   public static final int I_N1 = 116, I_G4 = 117, I_G11 = 118, I_D14 = 119, I_D19 = 120, I_D20 = 121, I_D21 = 122, I_D22 = 123, I_D23 = 124, I_D24 = 125;
   public static final int I_D26 = 126, I_E7 = 127, I_E8 = 128, I_E9 = 129, I_E10 = 130, I_E11 = 131, I_E12 = 132, I_F13 = 133, I_F14 = 134;
   // seventh round
   public static final int I_B53 = 135, I_B9 = 136, I_B375 = 137, I_B304 = 138, I_B48 = 139, I_B15 = 140, I_B400 = 141, I_B418 = 142, I_B310 = 143, I_B309 = 144, I_B284 = 145;
   public static final int I_B346 = 146, I_B75 = 147, I_B318 = 148, I_B592 = 149, I_B565 = 150, I_B574 = 151, I_B290 = 152, I_B1255 = 153;
   // eighth round
   public static final int I_B317 = 154, I_B507 = 155, I_B275 = 156, I_B521 = 157, I_B149 = 158, I_B153 = 159, I_B242 = 160, I_B1404 = 161, I_B1194 = 162, I_B215 = 163, I_B1237 = 164, I_B1097 = 165, I_B1087 = 166, I_B1102 = 167, I_B1107 = 168, I_B1090 = 169, I_B1105 = 170, I_B1258 = 171, I_B1104 = 172, I_S1 = 173, I_S2 = 174;
   // ninth round
   public static final int I_S3 = 175, I_S4 = 176, I_B1649 = 177, I_B1582 = 178, I_B1590 = 179, I_B1578 = 180, I_B1558 = 181, I_B1131 = 182, I_B1437 = 183, I_B1441 = 184, I_B1173 = 185, I_B1634 = 186, I_B1072 = 187, I_B1631 = 188, I_B1046 = 189, I_B1640 = 190, I_B1588 = 191, I_B1418 = 192, I_S5 = 193;
   public static final int I_B237 = 194, I_B1644 = 195, I_B1056 = 196, I_B654 = 197, I_R3 = 198, I_R6 = 199; // round 10
   // round 11 (2026-12-18): hot loops under the game's own C2 flags (iterators, forEach lambdas, shared helpers with lambdas)
   public static final int I_J1 = 200, I_J2 = 201, I_J3 = 202, I_J4 = 203, I_J5 = 204, I_J6 = 205, I_J7 = 206, I_J8 = 207, I_J9 = 208, I_J10 = 209, I_J11 = 210, I_J12 = 211, I_J13 = 212, I_J14 = 213, I_J15 = 214, I_J16 = 215, I_J17 = 216, I_J18 = 217, I_J19 = 218;
   // round 12 (2026-12-18): the loops round 11 left out (new overrides) and the shared helpers' pooled lambdas; no boolean constants (K0..K5 are the key words)
   public static final int I_K1 = 219, I_K2 = 220, I_K3 = 221, I_K4 = 222, I_K5 = 223, I_K6 = 224, I_K7 = 225, I_K8 = 226, I_K9 = 227, I_K10 = 228, I_K11 = 229, I_K12 = 230, I_K13 = 231, I_K14 = 232, I_K15 = 233, I_K16 = 234, I_K17 = 235, I_K18 = 236, I_K19 = 237, I_K20 = 238, I_K21 = 239, I_K22 = 240, I_K23 = 241, I_K24 = 242, I_K25 = 243, I_K26 = 244;
   // round 13 (2026-12-21, issue #160): crafting items from Zomboid Fixes' Java add-on; no boolean constants (Z1 is pull request #166, Z2 branch recipe-cache)
   public static final int I_Z3 = 245;

   private static final String[] IDS = {"L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8", "L9", "L10", "L11", "L12", "L13", "L14", "L15", "L16", "L17", "L18", "L19", "L20", "L21", "L22", "L23", "L24", "L25", "L26", "L27", "L28", "L29", "L30", "L31", "L32", "L33", "L34", "L35", "L36", "L37", "L38", "L40", "L41", "L42", "L43", "L44", "L45", "L46", "L47", "L48", "L49", "L50", "L51", "L52", "L53", "L54", "L55", "L56", "L57", "L58", "L59", "L60", "L61", "H5", "H6", "H13", "A1", "A2", "A5", "A6", "A7", "A8", "D1", "D2", "D3", "D4", "D5", "G15", "G17", "F1", "F2", "F3", "F4", "F5", "X1", "X2", "X3", "X4", "X5", "X6", "F6", "G1", "G6", "G7", "G9", "E6", "A16", "E5", "B2", "B16", "C15", "D11", "D12", "D13", "D15", "D16", "D17", "D18", "D25", "F12", "G3", "G8", "G10", "G12", "G13", "N2", "N3", "N17", "G5", "N1", "G4", "G11", "D14", "D19", "D20", "D21", "D22", "D23", "D24", "D26", "E7", "E8", "E9", "E10", "E11", "E12", "F13", "F14", "B53", "B9", "B375", "B304", "B48", "B15", "B400", "B418", "B310", "B309", "B284", "B346", "B75", "B318", "B592", "B565", "B574", "B290", "B1255", "B317", "B507", "B275", "B521", "B149", "B153", "B242", "B1404", "B1194", "B215", "B1237", "B1097", "B1087", "B1102", "B1107", "B1090", "B1105", "B1258", "B1104", "S1", "S2", "S3", "S4", "B1649", "B1582", "B1590", "B1578", "B1558", "B1131", "B1437", "B1441", "B1173", "B1634", "B1072", "B1631", "B1046", "B1640", "B1588", "B1418", "S5", "B237", "B1644", "B1056", "B654", "R3", "R6", "J1", "J2", "J3", "J4", "J5", "J6", "J7", "J8", "J9", "J10", "J11", "J12", "J13", "J14", "J15", "J16", "J17", "J18", "J19",
      "K1", "K2", "K3", "K4", "K5", "K6", "K7", "K8", "K9", "K10", "K11", "K12", "K13", "K14", "K15", "K16", "K17", "K18", "K19", "K20", "K21", "K22", "K23", "K24", "K25", "K26",
      "Z3"};

   /**
    * loops=exact (2026-12-18, the PZ OPTIMIZATION screen's "Exact only"): the 241 items whose old code ran beside the new one in the game
    * (devLoopCheck) or in unit tests without a difference; ~/pzopt-wt/loops-shared/loops-exact-ids.txt of loops-r12 build 53. Left out:
    * the approximate X5 (blob shadow corners within 0.0014 px), G17 (a sink's water from above a frame late), E8 (no path search past a
    * 2-square detour), and G13 (no caller in 42.23), G15 (never reached in a check run). "all" is every item. Z3 (issue #160) joined
    * on its unit test (LoopQueuedAmountTest).
    */
   static final String EXACT = "L1,L2,L3,L4,L5,L6,L7,L8,L9,L10,L11,L12,L13,L14,L15,L16,L17,L18,L19,L20,L21,L22,L23,L24,L25,L26,L27,L28,L29,"
         + "L30,L31,L32,L33,L34,L35,L36,L37,L38,L40,L41,L42,L43,L44,L45,L46,L47,L48,L49,L50,L51,L52,L53,L54,L55,L56,L57,"
         + "L58,L59,L60,L61,H5,H6,H13,A1,A2,A5,A6,A7,A8,D1,D2,D3,D4,D5,F1,F2,F3,F4,F5,X1,X2,X3,X4,X6,F6,G1,G6,G7,G9,E6,"
         + "A16,E5,B2,B16,C15,D11,D12,D13,D15,D16,D17,D18,D25,F12,G3,G8,G10,G12,N2,N3,N17,G5,N1,G4,G11,D14,D19,D20,D21,"
         + "D22,D23,D24,D26,E7,E9,E10,E11,E12,F13,F14,B53,B9,B375,B304,B48,B15,B400,B418,B310,B309,B284,B346,B75,B318,"
         + "B592,B565,B574,B290,B1255,B317,B507,B275,B521,B149,B153,B242,B1404,B1194,B215,B1237,B1097,B1087,B1102,B1107,"
         + "B1090,B1105,B1258,B1104,S1,S2,S3,S4,B1649,B1582,B1590,B1578,B1558,B1131,B1437,B1441,B1173,B1634,B1072,B1631,"
         + "B1046,B1640,B1588,B1418,S5,B237,B1644,B1056,B654,R3,R6,J1,J2,J3,J4,J5,J6,J7,J8,J9,J10,J11,J12,J13,J14,J15,J16,"
         + "J17,J18,J19,K1,K2,K3,K4,K5,K6,K7,K8,K9,K10,K11,K12,K13,K14,K15,K16,K17,K18,K19,K20,K21,K22,K23,K24,K25,K26,Z3";

   private static final int WORDS = 6; // 384 items
   private static final long[] KEYS = Overrides.enabled() ? parse(Config.LOOPS) : new long[WORDS];
   private static final long K0 = KEYS[0], K1 = KEYS[1], K2 = KEYS[2], K3 = KEYS[3], K4 = KEYS[4], K5 = KEYS[5];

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
   public static final boolean B2 = has(I_B2), B16 = has(I_B16), C15 = has(I_C15), D11 = has(I_D11), D12 = has(I_D12), D13 = has(I_D13), D15 = has(I_D15);
   public static final boolean D16 = has(I_D16), D17 = has(I_D17), D18 = has(I_D18), D25 = has(I_D25), F12 = has(I_F12), G3 = has(I_G3), G8 = has(I_G8), G10 = has(I_G10);
   public static final boolean G12 = has(I_G12), G13 = has(I_G13), N2 = has(I_N2), N3 = has(I_N3), N17 = has(I_N17), G5 = has(I_G5);
   public static final boolean N1 = has(I_N1), G4 = has(I_G4), G11 = has(I_G11), D14 = has(I_D14), D19 = has(I_D19), D20 = has(I_D20), D21 = has(I_D21), D22 = has(I_D22), D23 = has(I_D23), D24 = has(I_D24);
   public static final boolean D26 = has(I_D26), E7 = has(I_E7), E8 = has(I_E8), E9 = has(I_E9), E10 = has(I_E10), E11 = has(I_E11), E12 = has(I_E12), F13 = has(I_F13), F14 = has(I_F14);
   public static final boolean B53 = has(I_B53), B9 = has(I_B9), B375 = has(I_B375), B304 = has(I_B304), B48 = has(I_B48), B15 = has(I_B15), B400 = has(I_B400), B418 = has(I_B418), B310 = has(I_B310), B309 = has(I_B309), B284 = has(I_B284);
   public static final boolean B346 = has(I_B346), B75 = has(I_B75), B318 = has(I_B318), B592 = has(I_B592), B565 = has(I_B565), B574 = has(I_B574), B290 = has(I_B290), B1255 = has(I_B1255);
   public static final boolean B317 = has(I_B317), B507 = has(I_B507), B275 = has(I_B275), B521 = has(I_B521), B149 = has(I_B149), B153 = has(I_B153), B242 = has(I_B242), B1404 = has(I_B1404), B1194 = has(I_B1194), B215 = has(I_B215), B1237 = has(I_B1237), B1097 = has(I_B1097), B1087 = has(I_B1087), B1102 = has(I_B1102), B1107 = has(I_B1107), B1090 = has(I_B1090), B1105 = has(I_B1105), B1258 = has(I_B1258), B1104 = has(I_B1104), S1 = has(I_S1), S2 = has(I_S2);
   public static final boolean S3 = has(I_S3), S4 = has(I_S4), B1649 = has(I_B1649), B1582 = has(I_B1582), B1590 = has(I_B1590), B1578 = has(I_B1578), B1558 = has(I_B1558), B1131 = has(I_B1131), B1437 = has(I_B1437), B1441 = has(I_B1441), B1173 = has(I_B1173), B1634 = has(I_B1634), B1072 = has(I_B1072), B1631 = has(I_B1631), B1046 = has(I_B1046), B1640 = has(I_B1640), B1588 = has(I_B1588), B1418 = has(I_B1418), S5 = has(I_S5);
   public static final boolean B237 = has(I_B237), B1644 = has(I_B1644), B1056 = has(I_B1056), B654 = has(I_B654), R3 = has(I_R3), R6 = has(I_R6);
   public static final boolean J1 = has(I_J1), J2 = has(I_J2), J3 = has(I_J3), J4 = has(I_J4), J5 = has(I_J5), J6 = has(I_J6), J7 = has(I_J7), J8 = has(I_J8), J9 = has(I_J9), J10 = has(I_J10), J11 = has(I_J11), J12 = has(I_J12), J13 = has(I_J13), J14 = has(I_J14), J15 = has(I_J15), J16 = has(I_J16), J17 = has(I_J17), J18 = has(I_J18), J19 = has(I_J19);

   private static final long[] ALT1 = Config.DEV_GT_ALTERNATE > 0 ? parseAlternate(Config.DEV_GT_ALTERNATE_KEYS) : new long[WORDS];
   private static final long[] ALT2 = Config.DEV_GT_ALTERNATE2 > 0 ? parseAlternate(Config.DEV_GT_ALTERNATE_KEYS2) : new long[WORDS];
   /** devLoopActionKeys (2026-12-18): the items the harness switches per UI action (pzopt.LoopActionAb), not by time. Written once at class init. */
   static final long[] ACT = Config.DEV_LOOP_ACTION_KEYS.isEmpty() ? new long[WORDS] : parse(Config.DEV_LOOP_ACTION_KEYS);
   private static final boolean ANY = any(ALT1) || any(ALT2) || any(ACT);

   private static boolean any(long[] m) {
      for (long w : m) {
         if (w != 0L) {
            return true;
         }
      }
      return false;
   }

   /** Some item is on. With none the tests below are this constant: small enough to be inlined by both compilers at every place. */
   private static final boolean SOME = any(KEYS);

   /** The word of an item's bit; a constant id folds to one of the constants. */
   private static long word(int id) {
      return id < 64 ? K0 : id < 128 ? K1 : far(id);
   }

   private static long far(int id) {
      return id < 192 ? K2 : id < 256 ? K3 : id < 320 ? K4 : K5;
   }

   private static boolean has(int id) {
      return (word(id) & 1L << id) != 0L;
   }

   /** The item answers this frame ({@code id}: a constant of this class). */
   public static boolean on(int id) {
      return SOME && enabled(id) && !(Ds.ALL_SET && Ds.setOff); // -Dpzopt.allSet: off with dsSet's switch (merge-all)
   }

   private static boolean enabled(int id) {
      return (word(id) & 1L << id) != 0L && (!ANY || phase(id));
   }

   private static boolean phase(int id) {
      long bit = 1L << id;
      return ((ALT1[id >> 6] & bit) == 0L || !GtAb.offPhase1()) && ((ALT2[id >> 6] & bit) == 0L || !GtAb.offPhase2())
         && ((ACT[id >> 6] & bit) == 0L || (LoopActionAb.off[id >> 6] & bit) == 0L); // devLoopActionKeys: the state the harness set for this action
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

   /** The items of a {@code loops} value as 64-bit words. */
   static long[] parse(String keys) {
      long[] m = new long[WORDS];
      if (keys != null) {
         for (String k : keys.split(",")) {
            add(m, k.trim());
         }
      }
      return m;
   }

   static long[] parseAlternate(String keys) {
      long[] m = new long[WORDS];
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
      if (k.equalsIgnoreCase("exact")) {
         for (String e : EXACT.split(",")) {
            add(m, e);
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

   /** The item is on in this run's loops= (LoopActionAb: switching an item that is off does nothing). */
   static boolean inLoops(int id) {
      return id < IDS.length && has(id);
   }

   static String name(int id) {
      return IDS[id];
   }

   static int count() {
      return IDS.length;
   }

   /** The items that are on and alternating, and the check counts (run summary, console settings line). */
   public static String describe() {
      return names(KEYS) + (any(ALT1) || any(ALT2) ? " alternating " + names(ALT1) + " | " + names(ALT2) : "") + (any(ACT) ? " per action " + names(ACT) : "") + LoopCheck.describe();
   }
}
