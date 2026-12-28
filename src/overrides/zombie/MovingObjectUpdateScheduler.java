package zombie;

import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.math.PZMath;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;
import zombie.popman.ZombieCountOptimiser;
import zombie.util.list.PZArrayUtil;

public final class MovingObjectUpdateScheduler {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoaded("zombie.MovingObjectUpdateScheduler");
   }

   public static final MovingObjectUpdateScheduler instance = new MovingObjectUpdateScheduler();
   private final MovingObjectUpdateSchedulerUpdateBucket[] simulationLevels;
   private long frameCounter;
   private final int[] pzoptLevelCount = new int[5]; // pzopt: instrument
   private boolean isEnabled = true;

   private MovingObjectUpdateScheduler() {
      this.simulationLevels = new MovingObjectUpdateSchedulerUpdateBucket[UpdateSchedulerSimulationLevel.numValues()];

      for (UpdateSchedulerSimulationLevel simulationLevel : UpdateSchedulerSimulationLevel.allValues()) {
         this.simulationLevels[simulationLevel.getUpdateOrderIndex()] = new MovingObjectUpdateSchedulerUpdateBucket(simulationLevel);
      }
   }

   public long getFrameCounter() {
      return this.frameCounter;
   }

   private boolean pzoptSeparateBatch; // pzopt: separateParallel, this frame's zombies are being collected

   public void startFrame() {
      long pzoptT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
      try { // pzopt
         this.pzoptStartFrame(); // pzopt
         if (this.pzoptSeparateBatch) { // pzopt: separateAsync (zombie redesign, f8-zomb2)
            pzopt.SeparateBatch.dispatchAsync(); // pzopt: separateAsync -- the computes start on the workers now and are joined at the top of update()
         } // pzopt: separateAsync
         this.pzoptStartFrameEnd = pzopt.ZombTiming.begin(); // pzopt: zombie redesign timers, the cell's pre-phases (startFrame end -> update start)
      } finally { // pzopt
         pzopt.GtAb.end(pzopt.GtAb.S_START_FRAME, pzoptT); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptStartFrame() { // pzopt: the stock body of startFrame
      this.frameCounter++;
      pzopt.ZombieLadder.frame(this.frameCounter); // pzopt: zombieLadder / zombieRateFloor controllers, devLadderCensus row (gtw-ladder)
      if (pzopt.Config.INSTRUMENT && this.frameCounter % 600L == 0L) { // pzopt: instrument, zombies classified per level over the last 600 frames
         pzopt.Log.info("sim levels (zombies a frame, 1/16 1/8 1/4 1/2 full): " + this.pzoptLevelCount[0] / 600 + " " + this.pzoptLevelCount[1] / 600 + " " + this.pzoptLevelCount[2] / 600 + " " + this.pzoptLevelCount[3] / 600 + " " + this.pzoptLevelCount[4] / 600); // pzopt
         java.util.Arrays.fill(this.pzoptLevelCount, 0); // pzopt
      } // pzopt
      pzopt.Calm.frame(this.frameCounter); // pzopt: calmZombies, the rows that wake are full zombies from here on
      pzopt.SeparateBatch.clear(); // pzopt: separateParallel, anything a previous frame left uncollected
      this.pzoptSeparateBatch = pzopt.SeparateBatch.enabled();
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K23)) { // pzopt: loops=K23, PZArrayUtil.forEach(E[]) written out: a direct clear per level (a final array, never empty)
         for (MovingObjectUpdateSchedulerUpdateBucket pzoptLevel : this.simulationLevels) pzoptLevel.clear(); // pzopt: loops=K23
      } else // pzopt: loops=K23
      PZArrayUtil.forEach(this.simulationLevels, MovingObjectUpdateSchedulerUpdateBucket::clear);
      float averageFps = GameWindow.averageFPS;
      if (GameServer.server) {
         ZombieCountOptimiser.prepareZombiesForDeletion();

         for (IsoPlayer isoPlayer : GameServer.IDToPlayerMap.values()) {
            isoPlayer.getStats().numChasingZombies = 0;
         }
      }

      if (!GameServer.server && this.isEnabled && pzopt.SchedulerClassify.enabled()) { // pzopt: schedulerClassifyParallel
         pzopt.SchedulerClassify.run(this, IsoWorld.instance.getCell().getObjectList(), averageFps); // pzopt: the loop below, classified on the frame workers
         return; // pzopt
      } // pzopt

      for (IsoMovingObject isoMovingObject : IsoWorld.instance.getCell().getObjectList()) {
         if (GameServer.server && isoMovingObject instanceof IsoZombie isoZombie) {
            if (isoZombie.target instanceof IsoPlayer isoPlayer && !isoPlayer.isAnimal()) {
               isoPlayer.getStats().numChasingZombies++;
            }

            if (GameServer.guiCommandline) {
               isoZombie.updateForServerGui();
            }
         } else {
            if (isoMovingObject.getCurrentSquare() == null) {
               isoMovingObject.setCurrentSquareFromPosition();
            }

            UpdateSchedulerSimulationLevel sim = this.getUpdateSchedulerSimulationLevelForObject(isoMovingObject, averageFps);
            if (pzopt.SimSlice.hold(isoMovingObject, sim, pzoptDue(isoMovingObject, sim))) { // pzopt: simSlice, updated on one of the next frames
               continue; // pzopt
            } // pzopt
            this.simulationLevels[sim.getUpdateOrderIndex()].add(isoMovingObject);
            pzopt.ZombieLadder.fill(isoMovingObject, sim, this.frameCounter); // pzopt: gtw-ladder, the tier this zombie is filed under (latch, census)
            // pzopt: separateParallel. The bucket a level holds this frame is the one whose index matches the object's
            // id, so this is exactly the set update() will walk; their separation is computed on the workers first.
            if (pzoptSeparateBatch && isoMovingObject instanceof IsoZombie zombieForSeparate) {
               int frameMod = sim.getFrameMod();
               if (isoMovingObject.getID() % frameMod == (int)(this.frameCounter % (long)frameMod)) {
                  pzopt.SeparateBatch.add(zombieForSeparate);
               }
            }
         }
      }
   }

   /**
    * pzopt: schedulerClassifyParallel, a frame worker: this object's simulation level as the loop in startFrame computes
    * it, or null when computing it here could write (a character whose animation player the body-model check would
    * replace): the game thread classifies that one itself.
    */
   public UpdateSchedulerSimulationLevel pzoptClassify(IsoMovingObject isoMovingObject, float averageFps) { // pzopt
      if (isoMovingObject instanceof zombie.characters.IsoGameCharacter chr && chr.pzoptAnimPlayerStale()) { // pzopt
         return null; // pzopt
      } // pzopt
      return this.getUpdateSchedulerSimulationLevelForObject(isoMovingObject, averageFps); // pzopt
   } // pzopt

   /** pzopt: schedulerClassifyParallel, game thread: the stock loop's classification of one object. */
   public UpdateSchedulerSimulationLevel pzoptClassifySerial(IsoMovingObject isoMovingObject, float averageFps) { // pzopt
      return this.getUpdateSchedulerSimulationLevelForObject(isoMovingObject, averageFps); // pzopt
   } // pzopt

   /** pzopt: schedulerClassifyParallel, game thread, in the loop's order: the rest of the stock loop body for one object. */
   public void pzoptAdd(IsoMovingObject isoMovingObject, UpdateSchedulerSimulationLevel sim) { // pzopt
      if (pzopt.SimSlice.hold(isoMovingObject, sim, pzoptDue(isoMovingObject, sim))) { // pzopt: simSlice, updated on one of the next frames
         return; // pzopt
      } // pzopt
      this.simulationLevels[sim.getUpdateOrderIndex()].add(isoMovingObject); // pzopt
      pzopt.ZombieLadder.fill(isoMovingObject, sim, this.frameCounter); // pzopt: gtw-ladder (latch, census)
      if (pzopt.Config.INSTRUMENT && isoMovingObject instanceof IsoZombie) { // pzopt: instrument, zombies per simulation level
         this.pzoptLevelCount[sim.ordinal()]++; // pzopt
      } // pzopt
      if (pzoptSeparateBatch && isoMovingObject instanceof IsoZombie zombieForSeparate) { // pzopt: separateParallel, as in startFrame
         int frameMod = sim.getFrameMod(); // pzopt
         if (isoMovingObject.getID() % frameMod == (int)(this.frameCounter % (long)frameMod)) { // pzopt
            pzopt.SeparateBatch.add(zombieForSeparate); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: schedulerFillParallel (f9-los), game thread, in the set's order: pzoptAdd with the object reads the classification task made. */
   public void pzoptAddTail(IsoMovingObject isoMovingObject, UpdateSchedulerSimulationLevel sim, int index, boolean inPlace, boolean zombie, boolean due) { // pzopt
      if (zombie && pzopt.SimSlice.hold(isoMovingObject, sim, due)) { // pzopt: simSlice, updated on one of the next frames
         return; // pzopt
      } // pzopt
      this.simulationLevels[sim.getUpdateOrderIndex()].pzoptAddAt(isoMovingObject, index, inPlace); // pzopt: the bucket add with the worker's reads
      if (zombie) { // pzopt: gtw-ladder (latch, census)
         pzopt.ZombieLadder.fill(isoMovingObject, sim, this.frameCounter); // pzopt
      } // pzopt
      if (pzopt.Config.INSTRUMENT && zombie) { // pzopt: instrument, zombies per simulation level
         this.pzoptLevelCount[sim.ordinal()]++; // pzopt
      } // pzopt
      if (pzoptSeparateBatch && zombie && due) { // pzopt: separateParallel, as in startFrame
         pzopt.SeparateBatch.add((IsoZombie)isoMovingObject); // pzopt
      } // pzopt
   } // pzopt

   private boolean pzoptDue(IsoMovingObject isoMovingObject, UpdateSchedulerSimulationLevel sim) { // pzopt: simSlice, this frame updates the object
      int frameMod = sim.getFrameMod(); // pzopt
      return isoMovingObject.getID() % frameMod == (int)(this.frameCounter % (long)frameMod); // pzopt
   } // pzopt

   /** pzopt: simSlice, game thread: empty buckets for a share of the step's zombies (pzoptAdd files them, update and postupdate run them). */
   public void pzoptBeginSlice() { // pzopt
      pzopt.SeparateBatch.clear(); // pzopt
      this.pzoptSeparateBatch = pzopt.SeparateBatch.enabled(); // pzopt
      PZArrayUtil.forEach(this.simulationLevels, MovingObjectUpdateSchedulerUpdateBucket::clear); // pzopt
   } // pzopt

   /** pzopt: devSchedFillCheck (f9-los), the bucket of one simulation level. */
   public MovingObjectUpdateSchedulerUpdateBucket pzoptLevelBucket(int order) { // pzopt
      return this.simulationLevels[order]; // pzopt
   } // pzopt

   private UpdateSchedulerSimulationLevel getUpdateSchedulerSimulationLevelForObject(IsoMovingObject isoMovingObject, float averageFps) {
      if (this.isEnabled && !GameServer.server && pzopt.ZombieLadder.tiersOn()) { // pzopt: gtw-ladder, the "zombieTiers" alternation's off half takes stock's tiers-off answer
         UpdateSchedulerSimulationLevel minSim = isoMovingObject.getMinimumSimulationLevel();
         if (minSim == UpdateSchedulerSimulationLevel.FULL) {
            return minSim;
         }

         if (isoMovingObject.getDoRender() && !isoMovingObject.isSceneCulled()) {
            float distance = 1.0E8F;
            int levelSeparation = Integer.MAX_VALUE;
            float alpha = 0.0F;
            float targetAlpha = 0.0F;

            for (int playerIndex = 0; playerIndex < IsoPlayer.numPlayers; playerIndex++) {
               IsoPlayer player = IsoPlayer.players[playerIndex];
               if (player != null) {
                  if (player == isoMovingObject) {
                     return UpdateSchedulerSimulationLevel.FULL;
                  }

                  distance = PZMath.min(isoMovingObject.DistTo(player), distance);
                  levelSeparation = PZMath.min(PZMath.abs(isoMovingObject.getZi() - player.getZi()), levelSeparation);
                  alpha = PZMath.max(isoMovingObject.getAlpha(playerIndex), alpha);
                  targetAlpha = PZMath.max(isoMovingObject.getTargetAlpha(playerIndex), targetAlpha);
               }
            }

            UpdateSchedulerSimulationLevel sim = UpdateSchedulerSimulationLevel.FULL;
            float minAlpha = 0.25F;
            if (alpha < 0.25F && targetAlpha < 0.25F) {
               sim = sim.less();
               if (distance > 10.0F) {
                  sim = sim.less();
               }

               if (levelSeparation > 1) {
                  sim = minSim;
               }
            }

            if (distance > 30.0F) {
               sim = sim.less();
            }

            if (distance > 60.0F) {
               sim = sim.less();
               if (averageFps < 20.0F) {
                  sim = sim.less();
               }

               if (averageFps < 10.0F) {
                  sim = sim.less();
               }
            }

            if (distance > 80.0F) {
               sim = sim.less();
               if (averageFps < 20.0F) {
                  sim = sim.less();
               }
            }

            if (averageFps > 25.0F) {
               sim = sim.more();
            }

            if (averageFps > 35.0F) {
               sim = sim.more();
            }

            if (averageFps > 45.0F) {
               sim = sim.more();
            }

            if (averageFps > 55.0F) {
               sim = sim.more();
            }

            // pzopt: zombieSimLodTiles. Stock already drops a visible object's simulation level a step at 30, 60 and
            // 80 tiles from the nearest player; this is the same mechanism with one more step at a closer distance,
            // for zombies only, as an A/B of "simulate fewer of the horde per frame" (default 0 = stock).
            if (pzopt.Config.ZOMBIE_SIM_LOD_TILES > 0 && isoMovingObject instanceof IsoZombie && pzopt.Overrides.enabled() && pzopt.GtAb.on(pzopt.GtAb.SIM_LOD)) {
               for (int step = 0; step < pzopt.Config.ZOMBIE_SIM_LOD_STEPS; step++) {
                  if (distance <= (float)(pzopt.Config.ZOMBIE_SIM_LOD_TILES << step)) {
                     break; // each further step doubles the distance, like stock's own 30 / 60 / 80 ladder
                  }

                  sim = sim.less();
               }
            }

            return pzopt.ZombieLadder.adjust(isoMovingObject, sim.max(minSim), minSim, true, distance, this.frameCounter); // pzopt: zombieLadder / zombieRateFloor / zombieOffscreenMin (stock's answer when all are off)
         } else {
            return pzopt.ZombieLadder.adjust(isoMovingObject, minSim, minSim, false, 0.0F, this.frameCounter); // pzopt: zombieTierLatch (minSim when off)
         }
      } else if (this.isEnabled && !GameServer.server) { // pzopt: only in the "zombieTiers" alternation's off half (dev A/B): full, through zombieTierLatch's exact switch
         return pzopt.ZombieLadder.adjust(isoMovingObject, UpdateSchedulerSimulationLevel.FULL, isoMovingObject.getMinimumSimulationLevel(), false, 0.0F, this.frameCounter); // pzopt
      } else {
         return UpdateSchedulerSimulationLevel.FULL;
      }
   }

   public void update() {
      long pzoptT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
      try { // pzopt
         this.pzoptUpdate(); // pzopt
      } finally { // pzopt
         pzopt.GtAb.end(pzopt.GtAb.S_SCHED_UPDATE, pzoptT); // pzopt
      } // pzopt
   } // pzopt

   private long pzoptStartFrameEnd; // pzopt: zombie redesign timers

   private void pzoptUpdate() { // pzopt: the stock body of update
      pzopt.ZombTiming.end(pzopt.ZombTiming.X0, this.pzoptStartFrameEnd); // pzopt: zombie redesign timers, the runway of separateAsync
      this.pzoptStartFrameEnd = 0L; // pzopt
      pzopt.FrameTick.next(); // pzopt: the frame stamp of the simulation memos (separateFast, allPlayersAsleep)
      pzopt.AnimalLosSkip.updateStart(); // pzopt: animalLosSkip (f8-zomb3), this frame's zombie positions (built at the first animal) before the collection
      boolean pzoptCombined = pzopt.UpdateBatch.latchFrameFromConfig(); // pzopt: entityUpdatePipeline -- the frame's shape, latched ONCE (a devPipelineAlternate flip then lands on a frame boundary instead of mixing one frame's buckets)
      if (this.pzoptSeparateBatch) {
         pzopt.SeparateBatch.run(); // pzopt: separateParallel, this frame's separations computed on the workers
      }

      if (pzoptCombined) { // pzopt: entityUpdateStream, the frame's in-place entities (players, vehicles) and its entity total
         int pzoptInPlace = 0; // pzopt
         int pzoptTotal = 0; // pzopt
         for (MovingObjectUpdateSchedulerUpdateBucket simulation : this.simulationLevels) { // pzopt
            pzoptInPlace += simulation.pzoptInPlaceCount((int)this.frameCounter); // pzopt
            pzoptTotal += simulation.getBucket((int)this.frameCounter).size(); // pzopt
         } // pzopt
         if (pzopt.UpdateBatch.hoistFrame()) { // pzopt: entityUpdateStreamHoist, the players and vehicles first, then the stream opens at once
            long pzoptHt = pzopt.ZombTiming.begin(); // pzopt: zombie redesign timers
            for (MovingObjectUpdateSchedulerUpdateBucket simulation : this.simulationLevels) { // pzopt
               simulation.pzoptHoist((int)this.frameCounter); // pzopt
            } // pzopt
            pzopt.ZombTiming.end(pzopt.ZombTiming.HOIST, pzoptHt); // pzopt
            pzoptInPlace = 0; // pzopt
         } // pzopt
         pzopt.UpdateBatch.beginStreamFrame(pzoptInPlace, pzoptTotal); // pzopt
      } // pzopt: entityUpdateStream
      pzopt.ZombieStats.begin(); // pzopt: zombieStatsFold, the zombies' distance statistics accumulated through the loop
      try { // pzopt
      try { // pzopt: entityUpdatePipeline -- see the finally: nothing may leave this method with a flight airborne or with queued entities unrun
         long pzoptCt = pzopt.ZombTiming.begin(); // pzopt: zombie redesign timers, the buckets' collection loop
         int pzoptLv = 0; // pzopt: devLadderCensus, the bucket's update order index
         for (MovingObjectUpdateSchedulerUpdateBucket simulation : this.simulationLevels) {
            long pzoptLt = pzopt.ZombieLadder.t0(); // pzopt
            simulation.update((int)this.frameCounter);
            pzopt.ZombieLadder.bucketDone(false, pzoptLv++, pzoptLt); // pzopt
         }
         pzopt.ZombTiming.end(pzopt.ZombTiming.COLLECT, pzoptCt); // pzopt
      } finally { // pzopt: entityUpdatePipeline
         try { // pzopt: entityUpdatePipeline
            if (pzoptCombined) { // pzopt: entityUpdatePipeline (combined dispatch, spec 2026-09-27)
               pzopt.UpdateBatch.dispatchCombined(); // pzopt: entityUpdatePipeline -- one workers-only flight for the whole frame
               pzopt.UpdateBatch.runInlinePhase(); // pzopt: entityUpdatePipeline -- the player, vehicles and animals on the game thread WHILE that flight is airborne: this is the runway the per-bucket shape never had
            } // pzopt: entityUpdatePipeline
         } finally { // pzopt: entityUpdatePipeline
            pzopt.UpdateBatch.joinPending(); // pzopt: entityUpdatePipeline -- the batch is still airborne and nothing past this line may see a half-updated entity, so land it here before postupdate and the render read anything (the inner finally: a throwing inline entity must not leave a flight up for updateZombieVocals, which reads every zombie)
         } // pzopt: entityUpdatePipeline
      } // pzopt: entityUpdatePipeline
      } finally { // pzopt
         pzopt.AnimalLosSkip.frameEnd(); // pzopt: animalLosSkip (f8-zomb3)
         pzopt.ZombieStats.end(); // pzopt: zombieStatsFold, written back after the batch landed, the achievement check once per statistic
      } // pzopt
   }

   public void postupdate() {
      if (GameServer.server) {
         ZombieCountOptimiser.deleteZombies();
      }

      // pzopt: two batches ride on this loop (Config.actionEvalParallel, Config.animBonesParallel). The eligible zombies stop
      // their postUpdateAnimating after the turning flags and queue in pzopt.ActionEval; after the loop their transition
      // evaluation runs on the frame workers and the rest of their postUpdateAnimating runs here in loop order, which
      // queues their bone math in pzopt.AnimBatch; that batch runs last, joined before anything reads a bone.
      boolean pzoptBatch = !GameServer.server && pzopt.Overrides.enabled();
      if (pzoptBatch) {
         pzopt.AnimBatch.begin();
         pzopt.ActionEval.begin();
      }
      long pzoptPu = pzopt.GtAb.begin(); // pzopt: Louisville 120 plan B census, the bucket loop and the flush timed apart
      if (pzoptBatch) { // pzopt: postupdateParallel
         pzopt.PostupdateBatch.prepass(this.simulationLevels, (int)this.frameCounter); // pzopt: postupdateParallel — the eligible zombies' movement on the workers, committed in the loop
         pzopt.GtAb.end(pzopt.GtAb.S_PU_MOVE, pzoptPu); // pzopt: Louisville 120 plan B census
         pzoptPu = pzopt.GtAb.begin(); // pzopt: Louisville 120 plan B census
      } // pzopt: postupdateParallel
      try {
         int pzoptLv = 0; // pzopt: devLadderCensus, the bucket's update order index
         for (MovingObjectUpdateSchedulerUpdateBucket simulation : this.simulationLevels) {
            long pzoptLt = pzopt.ZombieLadder.t0(); // pzopt
            simulation.postupdate((int)this.frameCounter);
            pzopt.ZombieLadder.bucketDone(true, pzoptLv++, pzoptLt); // pzopt
         }
      } finally {
         if (pzoptBatch) { // pzopt: postupdateParallel
            pzopt.PostupdateBatch.finish(); // pzopt: postupdateParallel — a computed zombie the loop never reached is put back
         } // pzopt: postupdateParallel
         pzopt.GtAb.end(pzopt.GtAb.S_PU_LOOP, pzoptPu); // pzopt: Louisville 120 plan B census
         pzoptPu = pzopt.GtAb.begin(); // pzopt: Louisville 120 plan B census
         if (pzoptBatch) {
            try {
               pzopt.ActionEval.flush();
            } finally {
               if (!pzopt.ZombieLate.holdsBoneFlush()) { // pzopt: zombieLateApply (f8-zomb3), the bones start after the held apply
                  pzopt.AnimBatch.flush();
               } // pzopt
            }
         }
         pzopt.GtAb.end(pzopt.GtAb.S_PU_FLUSH, pzoptPu); // pzopt: Louisville 120 plan B census
      }
      if (pzoptBatch) { // pzopt: devCleanSkipCheck (f8-cleanfix)
         pzopt.PostupdateBatch.skipCheck(); // pzopt: the zombies the bucket loop never reached, against their state before it
      } // pzopt

      if (pzopt.SimChecksum.ENABLED) {
         pzopt.SimChecksum.frameDone(); // pzopt: devSimChecksum, the per-frame hash of every zombie's state
      }
   }

   public boolean isEnabled() {
      return this.isEnabled;
   }

   public void setEnabled(boolean enabled) {
      this.isEnabled = enabled;
   }

   public void removeObject(IsoMovingObject object) {
      pzopt.SimSlice.removed(object); // pzopt: simSlice
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K23)) { // pzopt: loops=K23, PZArrayUtil.forEach(E[], P, BiConsumer) written out
         for (MovingObjectUpdateSchedulerUpdateBucket pzoptLevel : this.simulationLevels) pzoptLevel.removeObject(object); // pzopt: loops=K23
         return; // pzopt: loops=K23
      } // pzopt: loops=K23
      PZArrayUtil.forEach(this.simulationLevels, object, MovingObjectUpdateSchedulerUpdateBucket::removeObject);
   }

   /** pzopt: B212, the level as a number: no table read and no comparator a step. */
   private UpdateSchedulerSimulationLevel pzoptBr212_getUpdateSchedulerSimulationLevelForObject(IsoMovingObject isoMovingObject, float averageFps) { // pzopt
      if (this.isEnabled && !GameServer.server && pzopt.ZombieLadder.tiersOn()) { // pzopt: gtw-ladder, the "zombieTiers" alternation's off half takes stock's tiers-off answer
         UpdateSchedulerSimulationLevel minSim = isoMovingObject.getMinimumSimulationLevel(); // pzopt
         if (minSim == UpdateSchedulerSimulationLevel.FULL) { // pzopt
            return minSim; // pzopt
         } // pzopt

         if (isoMovingObject.getDoRender() && !isoMovingObject.isSceneCulled()) { // pzopt
            float distance = 1.0E8F; // pzopt
            int levelSeparation = Integer.MAX_VALUE; // pzopt
            float alpha = 0.0F; // pzopt
            float targetAlpha = 0.0F; // pzopt

            for (int playerIndex = 0; playerIndex < IsoPlayer.numPlayers; playerIndex++) { // pzopt
               IsoPlayer player = IsoPlayer.players[playerIndex]; // pzopt
               if (player != null) { // pzopt
                  if (player == isoMovingObject) { // pzopt
                     return UpdateSchedulerSimulationLevel.FULL; // pzopt
                  } // pzopt

                  distance = PZMath.min(isoMovingObject.DistTo(player), distance); // pzopt
                  levelSeparation = PZMath.min(PZMath.abs(isoMovingObject.getZi() - player.getZi()), levelSeparation); // pzopt
                  alpha = PZMath.max(isoMovingObject.getAlpha(playerIndex), alpha); // pzopt
                  targetAlpha = PZMath.max(isoMovingObject.getTargetAlpha(playerIndex), targetAlpha); // pzopt
               } // pzopt
            } // pzopt

            int s = 4; // pzopt
            float minAlpha = 0.25F; // pzopt
            if (alpha < 0.25F && targetAlpha < 0.25F) { // pzopt
               s = s > 0 ? s - 1 : 0; // pzopt
               if (distance > 10.0F) { // pzopt
                  s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt

               if (levelSeparation > 1) { // pzopt
                  s = minSim.ordinal(); // pzopt
               } // pzopt
            } // pzopt

            if (distance > 30.0F) { // pzopt
               s = s > 0 ? s - 1 : 0; // pzopt
            } // pzopt

            if (distance > 60.0F) { // pzopt
               s = s > 0 ? s - 1 : 0; // pzopt
               if (averageFps < 20.0F) { // pzopt
                  s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt

               if (averageFps < 10.0F) { // pzopt
                  s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt
            } // pzopt

            if (distance > 80.0F) { // pzopt
               s = s > 0 ? s - 1 : 0; // pzopt
               if (averageFps < 20.0F) { // pzopt
                  s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt
            } // pzopt

            if (averageFps > 25.0F) { // pzopt
               s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            if (averageFps > 35.0F) { // pzopt
               s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            if (averageFps > 45.0F) { // pzopt
               s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            if (averageFps > 55.0F) { // pzopt
               s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            // pzopt: zombieSimLodTiles. Stock already drops a visible object's simulation level a step at 30, 60 and
            // 80 tiles from the nearest player; this is the same mechanism with one more step at a closer distance, // pzopt
            // for zombies only, as an A/B of "simulate fewer of the horde per frame" (default 0 = stock). // pzopt
            if (pzopt.Config.ZOMBIE_SIM_LOD_TILES > 0 && isoMovingObject instanceof IsoZombie && pzopt.Overrides.enabled() && pzopt.GtAb.on(pzopt.GtAb.SIM_LOD)) { // pzopt
               for (int step = 0; step < pzopt.Config.ZOMBIE_SIM_LOD_STEPS; step++) { // pzopt
                  if (distance <= (float)(pzopt.Config.ZOMBIE_SIM_LOD_TILES << step)) { // pzopt
                     break; // each further step doubles the distance, like stock's own 30 / 60 / 80 ladder // pzopt
                  } // pzopt

                  s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt
            } // pzopt

            return pzopt.ZombieLadder.adjust(isoMovingObject, UpdateSchedulerSimulationLevel.allValues()[Math.max(s, minSim.ordinal())], minSim, true, distance, this.frameCounter); // pzopt: zombieLadder / zombieRateFloor / zombieOffscreenMin (stock's answer when all are off)
         } else { // pzopt
            return pzopt.ZombieLadder.adjust(isoMovingObject, minSim, minSim, false, 0.0F, this.frameCounter); // pzopt: zombieTierLatch (minSim when off)
         } // pzopt
      } else if (this.isEnabled && !GameServer.server) { // pzopt: only in the "zombieTiers" alternation's off half (dev A/B): full, through zombieTierLatch's exact switch
         return pzopt.ZombieLadder.adjust(isoMovingObject, UpdateSchedulerSimulationLevel.FULL, isoMovingObject.getMinimumSimulationLevel(), false, 0.0F, this.frameCounter); // pzopt
      } else { // pzopt
         return UpdateSchedulerSimulationLevel.FULL; // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: check, both ladders side by side; the answer is the game's own call (ZombieLadder.adjust keeps state, once only). */
   private UpdateSchedulerSimulationLevel pzoptBr212c_getUpdateSchedulerSimulationLevelForObject(IsoMovingObject isoMovingObject, float averageFps) { // pzopt
      if (this.isEnabled && !GameServer.server && pzopt.ZombieLadder.tiersOn()) { // pzopt: gtw-ladder, the "zombieTiers" alternation's off half takes stock's tiers-off answer
         UpdateSchedulerSimulationLevel minSim = isoMovingObject.getMinimumSimulationLevel(); // pzopt
         if (minSim == UpdateSchedulerSimulationLevel.FULL) { // pzopt
            return minSim; // pzopt
         } // pzopt

         if (isoMovingObject.getDoRender() && !isoMovingObject.isSceneCulled()) { // pzopt
            float distance = 1.0E8F; // pzopt
            int levelSeparation = Integer.MAX_VALUE; // pzopt
            float alpha = 0.0F; // pzopt
            float targetAlpha = 0.0F; // pzopt

            for (int playerIndex = 0; playerIndex < IsoPlayer.numPlayers; playerIndex++) { // pzopt
               IsoPlayer player = IsoPlayer.players[playerIndex]; // pzopt
               if (player != null) { // pzopt
                  if (player == isoMovingObject) { // pzopt
                     return UpdateSchedulerSimulationLevel.FULL; // pzopt
                  } // pzopt

                  distance = PZMath.min(isoMovingObject.DistTo(player), distance); // pzopt
                  levelSeparation = PZMath.min(PZMath.abs(isoMovingObject.getZi() - player.getZi()), levelSeparation); // pzopt
                  alpha = PZMath.max(isoMovingObject.getAlpha(playerIndex), alpha); // pzopt
                  targetAlpha = PZMath.max(isoMovingObject.getTargetAlpha(playerIndex), targetAlpha); // pzopt
               } // pzopt
            } // pzopt

            UpdateSchedulerSimulationLevel sim = UpdateSchedulerSimulationLevel.FULL; int s = 4; // pzopt
            float minAlpha = 0.25F; // pzopt
            if (alpha < 0.25F && targetAlpha < 0.25F) { // pzopt
               sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               if (distance > 10.0F) { // pzopt
                  sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt

               if (levelSeparation > 1) { // pzopt
                  sim = minSim; s = minSim.ordinal(); // pzopt
               } // pzopt
            } // pzopt

            if (distance > 30.0F) { // pzopt
               sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
            } // pzopt

            if (distance > 60.0F) { // pzopt
               sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               if (averageFps < 20.0F) { // pzopt
                  sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt

               if (averageFps < 10.0F) { // pzopt
                  sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt
            } // pzopt

            if (distance > 80.0F) { // pzopt
               sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               if (averageFps < 20.0F) { // pzopt
                  sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt
            } // pzopt

            if (averageFps > 25.0F) { // pzopt
               sim = sim.more(); s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            if (averageFps > 35.0F) { // pzopt
               sim = sim.more(); s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            if (averageFps > 45.0F) { // pzopt
               sim = sim.more(); s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            if (averageFps > 55.0F) { // pzopt
               sim = sim.more(); s = s < 4 ? s + 1 : 4; // pzopt
            } // pzopt

            // pzopt: zombieSimLodTiles. Stock already drops a visible object's simulation level a step at 30, 60 and
            // 80 tiles from the nearest player; this is the same mechanism with one more step at a closer distance, // pzopt
            // for zombies only, as an A/B of "simulate fewer of the horde per frame" (default 0 = stock). // pzopt
            if (pzopt.Config.ZOMBIE_SIM_LOD_TILES > 0 && isoMovingObject instanceof IsoZombie && pzopt.Overrides.enabled() && pzopt.GtAb.on(pzopt.GtAb.SIM_LOD)) { // pzopt
               for (int step = 0; step < pzopt.Config.ZOMBIE_SIM_LOD_STEPS; step++) { // pzopt
                  if (distance <= (float)(pzopt.Config.ZOMBIE_SIM_LOD_TILES << step)) { // pzopt
                     break; // each further step doubles the distance, like stock's own 30 / 60 / 80 ladder // pzopt
                  } // pzopt

                  sim = sim.less(); s = s > 0 ? s - 1 : 0; // pzopt
               } // pzopt
            } // pzopt

            pzopt.Br.check(212, sim.max(minSim).ordinal(), Math.max(s, minSim.ordinal())); // pzopt
               return this.pzoptStock_getUpdateSchedulerSimulationLevelForObject(isoMovingObject, averageFps); // pzopt
         } else { // pzopt
            return pzopt.ZombieLadder.adjust(isoMovingObject, minSim, minSim, false, 0.0F, this.frameCounter); // pzopt: zombieTierLatch (minSim when off)
         } // pzopt
      } else if (this.isEnabled && !GameServer.server) { // pzopt: only in the "zombieTiers" alternation's off half (dev A/B): full, through zombieTierLatch's exact switch
         return pzopt.ZombieLadder.adjust(isoMovingObject, UpdateSchedulerSimulationLevel.FULL, isoMovingObject.getMinimumSimulationLevel(), false, 0.0F, this.frameCounter); // pzopt
      } else { // pzopt
         return UpdateSchedulerSimulationLevel.FULL; // pzopt
      } // pzopt
   } // pzopt

   private UpdateSchedulerSimulationLevel pzoptStock_getUpdateSchedulerSimulationLevelForObject(IsoMovingObject isoMovingObject, float averageFps) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
