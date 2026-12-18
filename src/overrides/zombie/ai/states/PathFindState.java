package zombie.ai.states;

import zombie.UsedFromLua;
import zombie.ai.State;
import zombie.ai.State.Param;
import zombie.ai.astar.AStarPathFinder.PathFindProgress;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.math.PZMath;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.iso.IsoChunk;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.pathfind.PolygonalMap2;
import zombie.pathfind.PathFindBehavior2.BehaviorResult;
import zombie.pathfind.nativeCode.PathfindNative;

@UsedFromLua
public final class PathFindState extends State {
   private static final PathFindState INSTANCE = new PathFindState();
   public static final Param<Long> TICK_COUNT = Param.ofLong("tick_count", 0L);

   public static PathFindState instance() {
      return INSTANCE;
   }

   private PathFindState() {
      super(false, false, false, false);
   }

   @Override
   public void enter(IsoGameCharacter owner) {
      owner.setVariable("bPathfind", true);
      owner.setVariable("bMoving", false);
      if (owner instanceof IsoZombie isoZombie) {
         isoZombie.getNetworkCharacterAI().extraUpdate();
      }

      owner.set(TICK_COUNT, 0L);
   }

   @Override
   public void execute(IsoGameCharacter owner) {
      BehaviorResult result = owner.getPathFindBehavior2().update();
      if (result == BehaviorResult.Failed) {
         owner.setPathFindIndex(-1);
         owner.setVariable("bPathfind", false);
         owner.setVariable("bMoving", false);
      } else if (result == BehaviorResult.Succeeded) {
         int tx = PZMath.fastfloor(owner.getPathFindBehavior2().getTargetX());
         int ty = PZMath.fastfloor(owner.getPathFindBehavior2().getTargetY());
         IsoChunk chunk = GameServer.server ? ServerMap.instance.getChunk(tx / 8, ty / 8) : IsoWorld.instance.currentCell.getChunkForGridSquare(tx, ty, 0);
         if (chunk == null) {
            owner.setVariable("bPathfind", false);
            owner.setVariable("bMoving", true);
         } else {
            owner.setVariable("bPathfind", false);
            owner.setVariable("bMoving", false);
            owner.setPath2(null);
         }
      } else {
         if (owner instanceof IsoZombie isoZombie) {
            long tickCount = owner.get(TICK_COUNT);
            if (tickCount == 2L) {
               isoZombie.parameterZombieState.setState(zombie.audio.parameters.ParameterZombieState.State.Idle);
            }

            owner.set(TICK_COUNT, pzopt.AllocAb.boxing() ? pzopt.Boxes.ofLong(tickCount + 1L) : Long.valueOf(tickCount + 1L)); // pzopt: allocBoxing (mc-alloc) -- the same tick count from a shared box table instead of a new Long per update
            if (isoZombie.isUseless()) {
               return;
            }

            isoZombie.getNetworkCharacterAI().mindSync.zombieIdleUpdate();
         }
      }
   }

   @Override
   public void exit(IsoGameCharacter owner) {
      if (owner instanceof IsoZombie isoZombie) {
         isoZombie.getNetworkCharacterAI().extraUpdate();
         isoZombie.allowRepathDelay = 0.0F;
      }

      owner.setVariable("bPathfind", false);
      owner.setVariable("bMoving", false);
      owner.setVariable("ShouldBeCrawling", false);
      if (PathfindNative.useNativeCode) {
         PathfindNative.instance.cancelRequest(owner);
      } else {
         PolygonalMap2.instance.cancelRequest(owner);
      }

      owner.getFinder().progress = PathFindProgress.notrunning;
      owner.setPath2(null);
   }

   @Override
   public void animEvent(IsoGameCharacter owner, AnimLayer layer, AnimationTrack track, AnimEvent event) {
   }

   @Override
   public boolean isMoving(IsoGameCharacter owner) {
      return owner.isMoving();
   }

   /** pzopt: B555, the tick counter stops at 3 (it is only compared with 2). */
   public void pzoptBr555_execute(IsoGameCharacter owner) {
      BehaviorResult result = owner.getPathFindBehavior2().update(); // pzopt
      if (result == BehaviorResult.Failed) { // pzopt
         owner.setPathFindIndex(-1); // pzopt
         owner.setVariable("bPathfind", false); // pzopt
         owner.setVariable("bMoving", false); // pzopt
      } else if (result == BehaviorResult.Succeeded) { // pzopt
         int tx = PZMath.fastfloor(owner.getPathFindBehavior2().getTargetX()); // pzopt
         int ty = PZMath.fastfloor(owner.getPathFindBehavior2().getTargetY()); // pzopt
         IsoChunk chunk = GameServer.server ? ServerMap.instance.getChunk(tx / 8, ty / 8) : IsoWorld.instance.currentCell.getChunkForGridSquare(tx, ty, 0); // pzopt
         if (chunk == null) { // pzopt
            owner.setVariable("bPathfind", false); // pzopt
            owner.setVariable("bMoving", true); // pzopt
         } else { // pzopt
            owner.setVariable("bPathfind", false); // pzopt
            owner.setVariable("bMoving", false); // pzopt
            owner.setPath2(null); // pzopt
         } // pzopt
      } else { // pzopt
         if (owner instanceof IsoZombie isoZombie) { // pzopt
            long tickCount = owner.get(TICK_COUNT); // pzopt
            if (tickCount == 2L) { // pzopt
               isoZombie.parameterZombieState.setState(zombie.audio.parameters.ParameterZombieState.State.Idle); // pzopt
            } // pzopt

            if (tickCount <= 2L) owner.set(TICK_COUNT, pzopt.AllocAb.boxing() ? pzopt.Boxes.ofLong(tickCount + 1L) : Long.valueOf(tickCount + 1L)); // pzopt: allocBoxing (mc-alloc) -- the same tick count from a shared box table instead of a new Long per update
            if (isoZombie.isUseless()) { // pzopt
               return; // pzopt
            } // pzopt

            isoZombie.getNetworkCharacterAI().mindSync.zombieIdleUpdate(); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

}
