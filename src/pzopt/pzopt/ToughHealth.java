package pzopt;

import zombie.characters.BodyDamage.BodyPart;

/**
 * A character saved with more than 100 health in a body part keeps it. The game loads the saved number as it is, but its first damage to a part caps the part at 100, and
 * a bleeding wound damages every part. Only the harness' own save copy (harness/tough-save.py) has such parts; for a part at 100 or less this is the game's own call.
 */
public final class ToughHealth {
   private ToughHealth() {
   }

   public static void reduce(BodyPart part, float val) {
      final float h = part.getHealth();
      if (h > 100.0F) {
         part.SetHealth(Math.max(0.0F, h - val));
      } else {
         part.ReduceHealth(val);
      }
   }
}
