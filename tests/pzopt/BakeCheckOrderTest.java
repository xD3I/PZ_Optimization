package pzopt;

/**
 * devBakeRecordCheck's light undo order (gtw-record, 2026-12-04). LightTrace in bake mode keys every square a bake recorder
 * refreshed by its unit and pass; the stock re-run of unit k undoes every refresh whose key is at or after
 * {@code bakeKey(k, true)}: unit k's own draws and every later unit, never an earlier unit or unit k's render-info pass (stock
 * ran both before unit k's draws). The tile check's key ({@code key(z, floor)}) keeps its own order.
 */
public final class BakeCheckOrderTest {
   private static int failures;

   private static void check(boolean ok, String what) {
      if (!ok) {
         failures++;
         System.out.println("FAIL " + what);
      }
   }

   public static void main(String[] args) {
      for (int k = 0; k < 64; k++) {
         int draw = LightTrace.bakeKey(k, true);
         check(LightTrace.bakeKey(k, false) < draw, "unit " + k + ": its info pass comes before its draws");
         check(LightTrace.bakeKey(k + 1, false) >= draw, "unit " + k + ": the next unit's info pass is undone for its re-run");
         check(LightTrace.bakeKey(k + 1, true) > draw, "unit " + k + ": the next unit's draws are undone for its re-run");
         if (k > 0) {
            check(LightTrace.bakeKey(k - 1, true) < draw, "unit " + k + ": the previous unit's draws are kept");
         }
      }
      for (int z = 0; z < 8; z++) {
         check(LightTrace.key(z, true) < LightTrace.key(z, false), "level " + z + ": the floor pass before the object pass");
         check(LightTrace.key(z, false) < LightTrace.key(z + 1, true), "level " + z + ": before the next level");
      }
      if (failures > 0) {
         System.out.println("BakeCheckOrderTest: " + failures + " failures");
         System.exit(1);
      }
      System.out.println("BakeCheckOrderTest: ok");
   }
}
