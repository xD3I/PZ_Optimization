package zombie.entity;

import zombie.core.Core;
import zombie.entity.ComponentOperationHandler.OperationListener;
import zombie.entity.util.Array;
import zombie.entity.util.ImmutableArray;
import zombie.entity.util.ObjectSet;
import zombie.entity.util.SingleThreadPool;
import zombie.entity.util.SingleThreadPool.Poolable;

public final class EngineEntityManager {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.entity.EngineEntityManager"); // pzopt
   }

   private final EntityBucketManager bucketManager;
   private final Array<GameEntity> entities = new Array<>(false, 16);
   private final ObjectSet<GameEntity> entitySet = new ObjectSet<>();
   private final ImmutableArray<GameEntity> immutableEntities = new ImmutableArray<>(this.entities);
   private final Array<EngineEntityManager.EntityOperation> pendingOperations = new Array<>(false, 16);
   private final EngineEntityManager.EntityOperationPool entityOperationPool = new EngineEntityManager.EntityOperationPool();
   private final ComponentOperationHandler componentOperationHandler;
   private final IBooleanInformer delayed;
   private final IBucketInformer bucketsUpdating;
   private final Engine engine;

   protected EngineEntityManager(Engine engine, IBooleanInformer delayed) {
      this.engine = engine;
      this.bucketManager = new EntityBucketManager(this.immutableEntities);
      this.bucketsUpdating = this.bucketManager.getBucketsUpdatingInformer();
      this.delayed = delayed;
      this.componentOperationHandler = new ComponentOperationHandler(this.delayed, this.bucketsUpdating, new EngineEntityManager.ComponentOperationListener());
   }

   EntityBucketManager getBucketManager() {
      return this.bucketManager;
   }

   void addEntity(GameEntity entity) {
      if (!this.delayed.value() && !this.bucketsUpdating.value()) {
         this.addEntityInternal(entity);
      } else {
         if (entity.scheduledForEngineRemoval || entity.removingFromEngine) {
            throw new IllegalArgumentException("Entity is scheduled for removal.");
         }

         if (entity.isAddedOrScheduledForEngine()) {
            if (Core.debug) {
               throw new IllegalArgumentException("Entity has already been added to Engine.");
            }

            return;
         }

         entity.scheduledDelayedAddToEngine = true;
         EngineEntityManager.EntityOperation operation = this.entityOperationPool.obtain();
         operation.entity = entity;
         operation.type = EngineEntityManager.EntityOperation.Type.Add;
         this.pendingOperations.add(operation);
      }
   }

   void removeEntity(GameEntity entity) {
      if (entity.scheduledDelayedAddToEngine) {
         assert !entity.addedToEngine;

         for (int i = 0; i < this.pendingOperations.size; i++) {
            EngineEntityManager.EntityOperation operation = this.pendingOperations.get(i);
            if (operation.entity == entity) {
               this.pendingOperations.removeIndex(i--);
               this.entityOperationPool.free(operation);
            }
         }

         entity.scheduledDelayedAddToEngine = false;
      } else {
         if (!this.delayed.value() && !this.bucketsUpdating.value()) {
            this.removeEntityInternal(entity);
         } else {
            if (entity.scheduledForEngineRemoval) {
               return;
            }

            entity.scheduledForEngineRemoval = true;
            EngineEntityManager.EntityOperation operation = this.entityOperationPool.obtain();
            operation.entity = entity;
            operation.type = EngineEntityManager.EntityOperation.Type.Remove;
            this.pendingOperations.add(operation);
         }
      }
   }

   void removeAllEntities() {
      this.removeAllEntities(this.immutableEntities);
   }

   void removeAllEntities(ImmutableArray<GameEntity> entities) {
      if (!this.delayed.value() && !this.bucketsUpdating.value()) {
         while (entities.size() > 0) {
            this.removeEntityInternal(entities.first());
         }
      } else {
         for (GameEntity entity : entities) {
            entity.scheduledForEngineRemoval = true;
         }

         EngineEntityManager.EntityOperation operation = this.entityOperationPool.obtain();
         operation.type = EngineEntityManager.EntityOperation.Type.RemoveAll;
         operation.entities = entities;
         this.pendingOperations.add(operation);
      }
   }

   ImmutableArray<GameEntity> getEntities() {
      return this.immutableEntities;
   }

   boolean hasPendingOperations() {
      return this.pendingOperations.size > 0;
   }

   void processPendingOperations() {
      for (int i = 0; i < this.pendingOperations.size; i++) {
         EngineEntityManager.EntityOperation operation = this.pendingOperations.get(i);
         switch (operation.type) {
            case Add:
               this.addEntityInternal(operation.entity);
               break;
            case Remove:
               this.removeEntityInternal(operation.entity);
               break;
            case RemoveAll:
               while (operation.entities.size() > 0) {
                  this.removeEntityInternal(operation.entities.first());
               }
               break;
            default:
               throw new AssertionError("Unexpected EntityOperation type");
         }

         this.entityOperationPool.free(operation);
      }

      this.pendingOperations.clear();
   }

   void updateOperations() {
      while (this.componentOperationHandler.hasOperationsToProcess() || this.hasPendingOperations()) {
         this.componentOperationHandler.processOperations();
         this.processPendingOperations();
      }
   }

   void addEntityInternal(GameEntity entity) {
      if (this.entitySet.contains(entity)) {
         throw new IllegalArgumentException("Entity is already registered " + entity);
      }

      entity.scheduledDelayedAddToEngine = false;
      this.entities.add(entity);
      if (pzopt.LoopAb.L44) entity.pzoptPlace(0, this.entities.size - 1); // pzopt: loops=L44
      this.entitySet.add(entity);
      entity.setComponentOperationHandler(this.componentOperationHandler);
      entity.addedToEngine = true;
      this.bucketManager.updateBucketMembership(entity);
      this.engine.onEntityAdded(entity);
   }

   void removeEntityInternal(GameEntity entity) {
      boolean removed = this.entitySet.remove(entity);
      entity.scheduledForEngineRemoval = false;
      if (removed) {
         entity.removingFromEngine = true;
         if (pzopt.LoopAb.L44) entity.pzoptTakeOut(this.entities, 0); // pzopt: loops=L44
         else this.entities.removeValue(entity, true); // pzopt: loops=L44
         this.bucketManager.updateBucketMembership(entity);
         entity.setComponentOperationHandler(null);
         entity.removingFromEngine = false;
         entity.addedToEngine = false;
         this.engine.onEntityRemoved(entity);
      }
   }

   private class ComponentOperationListener implements OperationListener {
      @Override
      public void componentsChanged(GameEntity entity) {
         EngineEntityManager.this.bucketManager.updateBucketMembership(entity);
      }
   }

   private static class EntityOperation implements Poolable {
      EngineEntityManager.EntityOperation.Type type;
      GameEntity entity;
      ImmutableArray<GameEntity> entities;

      @Override
      public void reset() {
         this.entity = null;
      }

      public enum Type {
         Add,
         Remove,
         RemoveAll;
      }
   }

   private static class EntityOperationPool extends SingleThreadPool<EngineEntityManager.EntityOperation> {
      protected EngineEntityManager.EntityOperation newObject() {
         return new EngineEntityManager.EntityOperation();
      }
   }
}
