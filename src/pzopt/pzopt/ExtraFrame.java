package pzopt;

/**
 * A frame drawn between two steps of the game ({@code extraFrames}, 2026-12-27, docs/brief-extra-frames.md). {@link SimCap} decides
 * which frames step; {@link SimInterp} and {@link VehicleSmooth} put what moves where this frame shows it. This says what the
 * drawing of such a frame may take over from the last step's frame instead of working it out again: what only a step can change.
 */
public final class ExtraFrame {
   private ExtraFrame() {
   }

   /** This frame is drawn without a step of its own (game thread, or a thread the game thread handed work of this frame to). */
   public static boolean now() {
      return SimCap.extra() && !SimCap.stepNow() && !Config.DEV_EXTRA_FULL;
   }

   /** Frames without a step will follow: the step's frame leaves them what they start from. */
   public static boolean keepsStepState() {
      return SimCap.extra() && !Config.DEV_EXTRA_FULL;
   }

   public static volatile long polygonsFromStep; // the thread that computes the vision cone's polygons

   // ---- devExtraCheck=N: every Nth such frame works the vision cone's walls out again and compares them with the step's
   public static boolean checking; // the thread that computes the polygons
   private static int asked;
   private static long checked, wallsNow, wallsMissing, wallsGone;
   private static float nearestMissing = Float.MAX_VALUE;

   public static boolean checkWalls() {
      checking = Config.DEV_EXTRA_CHECK > 0 && ++asked % Config.DEV_EXTRA_CHECK == 0;
      return checking;
   }

   /** {@code q}: this frame's walls (four floats each) with their {@code keep} flags; {@code step}: the ones the frame would have used. */
   public static void compareWalls(gnu.trove.list.array.TFloatArrayList q, int n, boolean[] keep, gnu.trove.list.array.TFloatArrayList step, float px, float py) {
      checking = false;
      java.util.HashSet<java.util.List<Float>> have = new java.util.HashSet<>(), want = new java.util.HashSet<>();
      for (int i = 0; i + 3 < step.size(); i += 4) {
         have.add(java.util.List.of(step.getQuick(i), step.getQuick(i + 1), step.getQuick(i + 2), step.getQuick(i + 3)));
      }
      for (int i = 0; i < n; i++) {
         if (keep[i]) {
            java.util.List<Float> w = java.util.List.of(q.getQuick(i * 4), q.getQuick(i * 4 + 1), q.getQuick(i * 4 + 2), q.getQuick(i * 4 + 3));
            if (want.add(w) && !have.contains(w)) {
               wallsMissing++;
               nearestMissing = Math.min(nearestMissing, (float)Math.hypot((w.get(0) + w.get(2)) / 2F - px, (w.get(1) + w.get(3)) / 2F - py));
            }
         }
      }
      wallsNow += want.size();
      have.removeAll(want);
      wallsGone += have.size();
      if (++checked % 500 == 0) {
         Log.info("extra frames check: " + checked + " vision cones, " + wallsNow + " walls; not among the step's " + wallsMissing + " (nearest " + nearestMissing
            + " tiles away), the step's no longer needed " + wallsGone);
      }
   }

   /** For SimCap's console line. */
   static String describe() {
      return "extra frames: " + polygonsFromStep + " vision cones from the step's walls";
   }
}
