package pzopt;

import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.core.SpriteRenderer;
import zombie.iso.IsoMovingObject;
import zombie.vehicles.BaseVehicle;

/**
 * The characters' draw submission (gtw-chars, 2026-12-04): the profile of the moving-objects pass
 * ({@code devCharDrawTiming}).
 *
 * <p>{@code devCharDrawTiming=1}: {@code FBORenderCell.renderMovingObjects}'s per-object loop (the charDrawPrep path) is
 * timed per object and classified by what the object's draw took: a zombie through the flat atlas-sprite path, a zombie
 * through the flat model path (draw data prepared by {@link CharDraw}), a zombie through the stock virtual chain, an animal,
 * a vehicle, anything else, or nothing (the square tests failed). Per kind: objects, ns, sprite-list entries written; the
 * shadow calls separately; the joins before the loop and the release after it. {@code =2} adds sub-timers inside the flat
 * zombie path (atlas texture lookup, sprite draw, the item updaters). One "char timing:" line per periodic log.
 */
public final class CharRecord {
   private CharRecord() {
   }

   public static final int TIMING = Config.DEV_CHAR_DRAW_TIMING;
   public static final boolean TIMING2 = TIMING >= 2;

   public static final int K_SKIP = 0, K_ATLAS = 1, K_MODEL = 2, K_ZSTOCK = 3, K_ANIMAL = 4, K_VEHICLE = 5, K_OTHER = 6, KINDS = 7;
   private static final String[] KIND_NAMES = {"skip", "atlas", "model", "zstock", "animal", "vehicle", "other"};

   /** FBORenderCell.pzoptRenderOnScreenObject (timing only): 0 = square tests failed, 1 = the flat zombie path drew it, 2 = the stock chain. */
   public static int devPath;

   private static final long[] kindN = new long[KINDS], kindNs = new long[KINDS], kindEntries = new long[KINDS];
   private static long frames, objects, loopNs, joinNs, finishNs, shadowN, shadowNs, shadowEntries;
   // TIMING2: inside IsoZombie.pzoptRenderFlat
   public static long subBodyTexNs, subBodyTexN, subSpriteNs, subSpriteN, subItemsNs, subItemsN, subModelNs, subModelN;

   /** devCharDrawSkip (dev oracle): this frame's moving-objects loop leaves the zombies out. */
   public static boolean skipZombies() {
      return Config.DEV_CHAR_DRAW_SKIP && CharAb.on(CharAb.SKIP);
   }

   public static long now() {
      return TIMING > 0 ? System.nanoTime() : 0L;
   }

   public static int entries() {
      return SpriteRenderer.instance.states.getPopulatingActiveState().numSprites;
   }

   /** Game thread, renderMovingObjects: the joins before the loop took {@code ns}. */
   public static void devJoin(long ns) {
      frames++;
      joinNs += ns;
   }

   /** Game thread, after one object of the loop: classify it by the path it took and add its time and entries. */
   public static void devObject(IsoMovingObject o, long t0, int e0) {
      long dt = System.nanoTime() - t0;
      int de = entries() - e0;
      int k;
      if (devPath == 0) {
         k = K_SKIP;
      } else if (o instanceof IsoZombie z) {
         k = devPath == 1 ? (z.legsSprite != null && z.legsSprite.hasActiveModel() ? K_MODEL : K_ATLAS) : K_ZSTOCK;
      } else if (o instanceof IsoAnimal) {
         k = K_ANIMAL;
      } else if (o instanceof BaseVehicle) {
         k = K_VEHICLE;
      } else {
         k = K_OTHER;
      }
      kindN[k]++;
      kindNs[k] += dt;
      kindEntries[k] += de;
      objects++;
      loopNs += dt;
      devPath = 0;
   }

   /** Game thread: one shadow call of the loop. */
   public static void devShadow(long t0, int e0) {
      shadowNs += System.nanoTime() - t0;
      shadowEntries += entries() - e0;
      shadowN++;
   }

   public static void devFinish(long ns) {
      finishNs += ns;
   }

   private static String us(long ns, long f) {
      return String.format(java.util.Locale.ROOT, "%.1f", ns / 1000.0 / f);
   }

   private static String per(long n, long f) {
      return String.format(java.util.Locale.ROOT, "%.1f", (double)n / f);
   }

   /** One line for the periodic FBORenderCell log (empty when the timing is off); the counters restart. */
   public static String describe() {
      if (TIMING <= 0 || frames == 0) {
         return "";
      }
      long f = frames;
      StringBuilder sb = new StringBuilder(" | char timing: frames=").append(f).append(" objects/f=").append(per(objects, f)).append(" loop us/f=").append(us(loopNs, f))
         .append(" join us/f=").append(us(joinNs, f)).append(" finish us/f=").append(us(finishNs, f));
      for (int k = 0; k < KINDS; k++) {
         if (kindN[k] > 0) {
            sb.append(' ').append(KIND_NAMES[k]).append("=").append(per(kindN[k], f)).append('/').append(us(kindNs[k], f)).append("us/")
               .append(per(kindEntries[k], f)).append('e');
         }
      }
      sb.append(" shadow=").append(per(shadowN, f)).append('/').append(us(shadowNs, f)).append("us/").append(per(shadowEntries, f)).append('e');
      if (TIMING2) {
         sb.append(" sub bodytex=").append(per(subBodyTexN, f)).append('/').append(us(subBodyTexNs, f)).append("us sprite=").append(per(subSpriteN, f)).append('/')
            .append(us(subSpriteNs, f)).append("us model=").append(per(subModelN, f)).append('/').append(us(subModelNs, f)).append("us items=")
            .append(per(subItemsN, f)).append('/').append(us(subItemsNs, f)).append("us");
      }
      java.util.Arrays.fill(kindN, 0L);
      java.util.Arrays.fill(kindNs, 0L);
      java.util.Arrays.fill(kindEntries, 0L);
      frames = objects = loopNs = joinNs = finishNs = shadowN = shadowNs = shadowEntries = 0L;
      subBodyTexNs = subBodyTexN = subSpriteNs = subSpriteN = subItemsNs = subItemsN = subModelNs = subModelN = 0L;
      return sb.toString();
   }
}
