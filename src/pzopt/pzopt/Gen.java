package pzopt;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * mc-gen (Fast Noise pass, 2026-12-05): the switches of the first-visit chunk generation fast paths and the regex
 * cache behind {@code genRegexCache}.
 *
 * Stock {@code WorldGenChunk.isProtected} and {@code cleanChunk} turn a glob into a regex and call
 * {@code String.matches}, which compiles a new Pattern on every call (per square, per feature type, per protected
 * glob). {@code String.matches(r)} is {@code Pattern.compile(r).matcher(s).matches()}; here the Pattern of the same
 * regex string is compiled once and kept, the match is the same call on it.
 */
public final class Gen {
   private Gen() {
   }

   private static final ConcurrentHashMap<String, Pattern> PATTERNS = new ConcurrentHashMap<>();

   /**
    * devGenVariants: the key set of the current first-visit chunk (bit 1 genSkipLater, 2 genNoiseMemo, 4 genRegexCache,
    * 8 genFastSimplex), cycled per chunk by IsoChunk.LoadBrandNew so that one run pairs every technique alone (and all
    * together) with devGenCheck's stock reference; -1 = the configured keys. Generation runs on one thread.
    */
   public static int variant = -1;
   public static final int[] VARIANTS = {1, 2, 4, 8, 15};
   private static long variantCount;

   /** LoadBrandNew: the next variant (devGenVariants), or -1. */
   public static int nextVariant() {
      return Config.DEV_GEN_VARIANTS ? VARIANTS[(int)(variantCount++ % VARIANTS.length)] : -1;
   }

   public static boolean skipLater() {
      return (variant >= 0 ? (variant & 1) != 0 : Config.GEN_SKIP_LATER) && Overrides.enabled();
   }

   public static boolean memo() {
      return (variant >= 0 ? (variant & 2) != 0 : Config.GEN_NOISE_MEMO) && Overrides.enabled();
   }

   public static boolean regex() {
      return (variant >= 0 ? (variant & 4) != 0 : Config.GEN_REGEX_CACHE) && Overrides.enabled();
   }

   public static boolean fastSimplex() {
      return (variant >= 0 ? (variant & 8) != 0 : Config.GEN_FAST_SIMPLEX) && Overrides.enabled() && GenParams.ready();
   }

   /** The key bits in effect (census rows). */
   public static int bits() {
      return (skipLater() ? 1 : 0) | (memo() ? 2 : 0) | (regex() ? 4 : 0) | (fastSimplex() ? 8 : 0);
   }

   /** The compiled Pattern of a regex string, compiled once. */
   public static Pattern pattern(String regex) {
      Pattern p = PATTERNS.get(regex);
      if (p == null) {
         p = Pattern.compile(regex);
         Pattern prev = PATTERNS.putIfAbsent(regex, p);
         if (prev != null) {
            p = prev;
         }
      }
      return p;
   }

   /** The stock glob -> regex rewrite of WorldGenChunk.isProtected / cleanChunk. */
   public static String globRegex(String glob) {
      String check = "^" + glob;
      check = check.replace(".", "\\.");
      check = check.replace("*", ".*");
      return check.replace("?", ".?");
   }

   private static final ConcurrentHashMap<String, Pattern> GLOBS = new ConcurrentHashMap<>();

   /** The Pattern of a glob after the stock rewrite, keyed by the glob itself (no rewrite strings per call). */
   public static Pattern globPattern(String glob) {
      if (glob == null) {
         return pattern(globRegex(null)); // "^null", as the stock concatenation
      }
      Pattern p = GLOBS.get(glob);
      if (p == null) {
         p = pattern(globRegex(glob));
         GLOBS.putIfAbsent(glob, p);
      }
      return p;
   }

   /** WorldGenChunk.isProtected with the compiled Patterns kept: the same globs tried in the same order. */
   public static boolean isProtected(List<String> protectedTiles, String tile) {
      for (int i = 0, n = protectedTiles.size(); i < n; i++) {
         if (globPattern(protectedTiles.get(i)).matcher(tile).matches()) {
            return true;
         }
      }
      return false;
   }
}
