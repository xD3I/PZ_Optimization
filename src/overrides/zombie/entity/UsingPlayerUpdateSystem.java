package zombie.entity;

import zombie.characters.IsoPlayer;
import zombie.entity.util.ImmutableArray;
import zombie.network.GameClient;

public class UsingPlayerUpdateSystem extends EngineSystem {
   static { // pzopt: override marker
      pzopt.Overrides.onClassLoadedQuiet("zombie.entity.UsingPlayerUpdateSystem"); // pzopt: override marker
   } // pzopt: override marker

   EntityBucket isoEntities;

   public UsingPlayerUpdateSystem(int updatePriority) {
      super(true, false, updatePriority);
   }

   @Override
   public void addedToEngine(Engine engine) {
      this.isoEntities = engine.getIsoObjectBucket();
   }

   @Override
   public void update() {
      if (!GameClient.client) {
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_L2) && GameEntity.pzoptUsing.get() == 0) { // pzopt: loops=L2, no entity has a using player: every one of them would be passed over
            if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck
               boolean none = true; // pzopt: devLoopCheck
               ImmutableArray<GameEntity> all = this.isoEntities.getEntities(); // pzopt: devLoopCheck
               for (int i = 0; i < all.size(); i++) none &= all.get(i).getUsingPlayer() == null; // pzopt: devLoopCheck
               pzopt.LoopCheck.count(pzopt.LoopAb.I_L2, none); // pzopt: devLoopCheck
            } // pzopt: devLoopCheck
            return; // pzopt: loops=L2
         } // pzopt: loops=L2
         ImmutableArray<GameEntity> entities = this.isoEntities.getEntities();

         for (int i = 0; i < entities.size(); i++) {
            GameEntity entity = entities.get(i);
            if (entity.isValidEngineEntity()) {
               IsoPlayer usingPlayer = entity.getUsingPlayer();
               if (entity.getUsingPlayer() != null) {
                  int distance = 10;
                  if (usingPlayer.getX() < entity.getX() - 10.0F
                     || usingPlayer.getX() > entity.getX() + 10.0F
                     || usingPlayer.getY() < entity.getY() - 10.0F
                     || usingPlayer.getY() > entity.getY() + 10.0F
                     || usingPlayer.getZ() != entity.getZ()
                     || usingPlayer.isDead()) {
                     entity.setUsingPlayer(null);
                  }
               }
            }
         }
      }
   }
}
