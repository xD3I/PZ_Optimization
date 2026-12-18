package zombie.ai.states;

import zombie.audio.parameters.ParameterZombieState;
import zombie.UsedFromLua;
import zombie.ai.State;
import zombie.ai.State.Param;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.math.PZMath;
import zombie.core.random.Rand;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.iso.objects.RainManager;

@UsedFromLua
public final class ZombieIdleState extends State {
   private static final ZombieIdleState INSTANCE = new ZombieIdleState();
   public static final Param<Long> TICK_COUNT = Param.ofLong("tick_count", 0L);

   public static ZombieIdleState instance() {
      return INSTANCE;
   }

   private ZombieIdleState() {
      super(false, false, false, false);
   }

   @Override
   public void enter(IsoGameCharacter owner) {
      IsoZombie zombie = (IsoZombie)owner;
      zombie.soundSourceTarget = null;
      zombie.soundAttract = 0.0F;
      zombie.movex = 0.0F;
      zombie.movey = 0.0F;
      zombie.setStateEventDelayTimer(this.pickRandomWanderInterval());
      owner.set(TICK_COUNT, 0L);
   }

   @Override
   public void execute(IsoGameCharacter owner) {
      IsoZombie zombie = (IsoZombie)owner;
      zombie.movex = 0.0F;
      zombie.movey = 0.0F;
      if (!zombie.isReanimatedForGrappleOnly()) {
         if (zombie.crawling) {
            zombie.setOnFloor(true);
         } else {
            zombie.setOnFloor(false);
         }
      }

      long tickCount = owner.get(TICK_COUNT);
      if (tickCount == 2L) {
         zombie.parameterZombieState.setState(ParameterZombieState.State.Idle); // pzopt: decompiler fix -- Vineflower wrote the class fully qualified, which the local named zombie shadows
      }

      owner.set(TICK_COUNT, pzopt.AllocAb.boxing() ? pzopt.Boxes.ofLong(tickCount + 1L) : Long.valueOf(tickCount + 1L)); // pzopt: allocBoxing (mc-alloc) -- the same tick count from a shared box table instead of a new Long per update
      if (!zombie.indoorZombie) {
         if (!zombie.isUseless()) {
            if (!zombie.isReanimatedForGrappleOnly() && zombie.getStateEventDelayTimer() <= 0.0F) {
               zombie.setStateEventDelayTimer(this.pickRandomWanderInterval());
               int x = PZMath.fastfloor(zombie.getX()) + Rand.Next(8) - 4;
               int y = PZMath.fastfloor(zombie.getY()) + Rand.Next(8) - 4;
               if (zombie.getCell().getGridSquare(x, y, zombie.getZ()) != null && zombie.getCell().getGridSquare(x, y, zombie.getZ()).isFree(true)) {
                  zombie.pathToLocation(x, y, PZMath.fastfloor(zombie.getZ()));
                  zombie.allowRepathDelay = 200.0F;
               }
            }

            zombie.getNetworkCharacterAI().mindSync.zombieIdleUpdate();
         }
      }
   }

   @Override
   public void exit(IsoGameCharacter owner) {
   }

   @Override
   public void animEvent(IsoGameCharacter owner, AnimLayer layer, AnimationTrack track, AnimEvent event) {
   }

   private float pickRandomWanderInterval() {
      float interval = Rand.Next(400, 1000);
      if (!RainManager.isRaining()) {
         interval *= 1.5F;
      }

      return interval;
   }

   /** pzopt: B474, the tick counter stops at 3 (it is only compared with 2), grapple flag and square asked once. */
   public void pzoptBr474_execute(IsoGameCharacter owner) {
      IsoZombie zombie = (IsoZombie)owner; // pzopt
      zombie.movex = 0.0F; // pzopt
      zombie.movey = 0.0F; // pzopt
      boolean grapple = zombie.isReanimatedForGrappleOnly(); // pzopt
      if (!grapple) { // pzopt
         if (zombie.crawling) { // pzopt
            zombie.setOnFloor(true); // pzopt
         } else { // pzopt
            zombie.setOnFloor(false); // pzopt
         } // pzopt
      } // pzopt

      long tickCount = owner.get(TICK_COUNT); // pzopt
      if (tickCount == 2L) { // pzopt
         zombie.parameterZombieState.setState(ParameterZombieState.State.Idle); // pzopt: decompiler fix -- Vineflower wrote the class fully qualified, which the local named zombie shadows
      } // pzopt

      if (tickCount <= 2L) owner.set(TICK_COUNT, pzopt.AllocAb.boxing() ? pzopt.Boxes.ofLong(tickCount + 1L) : Long.valueOf(tickCount + 1L)); // pzopt: allocBoxing (mc-alloc) -- the same tick count from a shared box table instead of a new Long per update
      if (!zombie.indoorZombie) { // pzopt
         if (!zombie.isUseless()) { // pzopt
            if (!grapple && zombie.getStateEventDelayTimer() <= 0.0F) { // pzopt
               zombie.setStateEventDelayTimer(this.pickRandomWanderInterval()); // pzopt
               int x = PZMath.fastfloor(zombie.getX()) + Rand.Next(8) - 4; // pzopt
               int y = PZMath.fastfloor(zombie.getY()) + Rand.Next(8) - 4; // pzopt
               var square = zombie.getCell().getGridSquare(x, y, zombie.getZ()); // pzopt
               if (square != null && square.isFree(true)) { // pzopt
                  zombie.pathToLocation(x, y, PZMath.fastfloor(zombie.getZ())); // pzopt
                  zombie.allowRepathDelay = 200.0F; // pzopt
               } // pzopt
            } // pzopt

            zombie.getNetworkCharacterAI().mindSync.zombieIdleUpdate(); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

}
