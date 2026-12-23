package pzopt;

import java.util.Random;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.SpriteDetails.IsoFlagType;

/**
 * EdgeFast.isBlockedTo against the loaded game's own IsoGridSquare.isBlockedTo, over squares with random wall and window flags.
 * What counts as a wall with a window in it changed in 42.23 (WindowN / WindowW instead of windowN / windowW), so a version
 * branch that takes the other form in a merge fails here.
 */
public class EdgeFastTest {
   private static final IsoFlagType[] FLAGS = {
      IsoFlagType.collideN, IsoFlagType.collideW, IsoFlagType.windowN, IsoFlagType.windowW, IsoFlagType.WindowN, IsoFlagType.WindowW
   };

   public static void main(String[] args) {
      LoopWorld world = new LoopWorld(0, 0);
      for (int i = 0; i < 64; i++) {
         LoopWorld.put(world.square(i & 7, i >> 3, 0), "objects", new ObjectList(2)); // the list our IsoGridSquare makes
      }
      Random random = new Random(42);
      int blocked = 0;
      int calls = 0;
      for (int round = 0; round < 200; round++) {
         for (int i = 0; i < 64; i++) {
            PropertyContainer p = new PropertyContainer();
            for (IsoFlagType flag : FLAGS) {
               if (random.nextInt(3) == 0) {
                  p.set(flag);
               }
            }
            LoopWorld.put(world.square(i & 7, i >> 3, 0), "properties", p);
         }
         for (int y = 1; y < 7; y++) {
            for (int x = 1; x < 7; x++) {
               IsoGridSquare a = world.square(x, y, 0);
               for (int d = 0; d < 9; d++) {
                  IsoGridSquare b = world.square(x + d % 3 - 1, y + d / 3 - 1, 0);
                  boolean game = a.isBlockedTo(b);
                  Check.check(EdgeFast.isBlockedTo(a, b) == game, "round " + round + ": " + x + "," + y + " to " + b.x + "," + b.y + ", the game says " + game);
                  calls++;
                  blocked += game ? 1 : 0;
               }
            }
         }
      }
      Check.check(blocked > calls / 10 && blocked < calls * 9 / 10, "both answers occur: " + blocked + " of " + calls);
      System.out.println("EdgeFastTest: ok, " + calls + " calls, " + blocked + " blocked");
   }
}
