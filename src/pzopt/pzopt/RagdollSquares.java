package pzopt;

import java.lang.invoke.MethodHandles;
import zombie.GameWindow;
import zombie.characters.IsoGameCharacter;
import zombie.core.physics.RagdollController;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoUtils;
import zombie.util.IPooledObject;
import zombie.util.Pool;

/**
 * dsRagdollSquares: "does a ragdoll lie on this closed door's square" (RagdollController.checkForActiveRagdoll), asked by IsoChunk.calcPhysics for every closed
 * door of a chunk level. Stock walks the in-use set of the ragdoll pool each time. Here the first door of a level collects the ragdolls within reach of the
 * chunk (none for most), the others test that list: the 64 squares of a level are computed in one go, nothing moves between them.
 */
public final class RagdollSquares {
   private static final Pool<?> POOL = pool();
   private static Thread open; // the thread inside updatePhysicsForLevel
   private static boolean collected;
   private static float[] near = new float[32];
   private static int size;

   private RagdollSquares() {
   }

   private static Pool<?> pool() {
      try {
         return (Pool<?>)MethodHandles.privateLookupIn(RagdollController.class, MethodHandles.lookup())
            .findStaticVarHandle(RagdollController.class, "ragdollControllerPool", Pool.class)
            .get();
      } catch (ReflectiveOperationException e) {
         Log.warn("dsRagdollSquares: no access to the ragdoll pool, the game's own test stays: " + e);
         return null;
      }
   }

   /** IsoChunk.updatePhysicsForLevel starts. */
   public static void begin() {
      open = POOL != null && Ds.ragdollSquaresOn() && Thread.currentThread() == GameWindow.gameThread ? GameWindow.gameThread : null;
      collected = false;
   }

   public static void end() {
      open = null;
   }

   public static boolean check(IsoChunk chunk, IsoGridSquare square) {
      if (open != Thread.currentThread()) {
         return RagdollController.checkForActiveRagdoll(square);
      }
      if (!collected) {
         if (!collect(chunk)) {
            open = null;
            return RagdollController.checkForActiveRagdoll(square);
         }
         collected = true;
      }
      boolean r = false;
      for (int i = 0; i < size && !r; i += 2) {
         r = IsoUtils.DistanceTo(square.x + 0.5F, square.y + 0.5F, near[i], near[i + 1]) < 1.0F; // IsoGridSquare.DistToProper
      }
      if (Ds.CHECK) {
         Ds.check(Ds.F_RAGDOLL_SQUARES, RagdollController.checkForActiveRagdoll(square), r, "ragdoll on a door");
      }
      return r;
   }

   private static boolean collect(IsoChunk chunk) {
      float x0 = chunk.wx * 8 - 1, y0 = chunk.wy * 8 - 1; // a square's centre is at least half a square inside the chunk
      int n = 0;
      for (IPooledObject o : POOL.getPoolStacks().get().getInUse()) {
         if (o instanceof RagdollController r) {
            IsoGameCharacter c = r.getGameCharacterObject();
            if (c == null) {
               return false; // the game's test would throw here
            }
            float x = c.getX(), y = c.getY();
            if (x >= x0 && x <= x0 + 10.0F && y >= y0 && y <= y0 + 10.0F) {
               if (n + 2 > near.length) {
                  near = java.util.Arrays.copyOf(near, n * 2);
               }
               near[n++] = x;
               near[n++] = y;
            }
         }
      }
      size = n;
      return true;
   }
}
