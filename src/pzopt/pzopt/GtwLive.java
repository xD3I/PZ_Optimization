package pzopt;

/**
 * The game-thread wall pass's Performance keys apply while the game runs (2026-12-06, the maintainer's "make the new
 * optimizations work without a restart"): {@link UserOptions#set} saves the key, Config's live reload reads it again into
 * its volatile field, and this does the switch-overs that cannot wait for the class's own next read. Every class re-reads
 * its keys at a safe point, so a key turned off returns to stock from that point and one turned on starts clean:
 *
 * <ul>
 *   <li>waitWake: read at each ShortWait.arm; a waiter armed under the old value still disarms and is still signalled.
 *       waitTimerSlackNs: taken by each thread at its next ShortWait slice ({@link TimerSlack#apply}); back at 0 each thread
 *       that holds one of ours sets its own slack back at its next slice.</li>
 *   <li>batchInline, batchInlineUs, batchInlineTasks, batchInlineAsync: read per dispatch; batchInline switched (either way)
 *       forgets every call site's measured costs ({@link BatchStats#inlineChanged}), so it starts as at boot.</li>
 *   <li>batchJoinWake: read at each join's arm; the last task wakes an armed joiner whatever the key says now.
 *       batchWakeDirect: read per dispatch and per park; {@link FrameBatch#wakeModeChanged} gives every worker a permit so
 *       none stays parked alone after the key goes off.</li>
 *   <li>luaSilentCombined: read per entity-update flight (UpdateBatch). luaJitContain: read when a compiled run throws a
 *       LinkageError. luaJitExclude: {@link LuaJit#excludeChanged} takes the code of newly listed files away and lets the
 *       unlisted ones compile again.</li>
 *   <li>zombieLadder, zombieLadderTargetFps, zombieLadderNear, zombieLadderMaxDrop, zombieOffscreenMin, zombieOffscreenTier,
 *       zombieTierLatch, zombieRateFloor, zombieRateFloorHz, zombieSeparateScale, zombieGroupTick: taken at the next
 *       MovingObjectUpdateScheduler.startFrame (ZombieLadder.frame / liveEdges: controllers reset at a mode edge, a warm-up
 *       frame after everything was off, the 3D-model crossfades dropped when the ladder stops driving the model cap).</li>
 *   <li>animalLosSnapshot, animalLosSnapshotExact: read per frame (AnimalLosSnapshot.ensure); the cell's counting object set
 *       is installed whatever the keys (CellObjectSet.install).</li>
 *   <li>tileRecordParallel: read per frame by TileRecord; {@link TileRecord#keyChanged} keeps the TextureDraw clean-up on.</li>
 *   <li>simRateHz, simLockFps, simStepNominal, simInterp, extraFrames: read per frame at SimCap.frameStart / per step; a rate of 0 ends
 *       the cap at the next frame start (the frame steps as stock), SimInterp drops its tracks.
 *       simSlice: read when a step begins; a step already spread goes on to its end with its own values
 *       ({@link StepFiber#frame}, {@link StepFiber#finish}).</li>
 * </ul>
 *
 * A Performance category switch that gates one of these (GATED) keeps acting on the next launch: Config reads the switches
 * at their boot value (PERFORMANCE_MASTERS_AT_BOOT), so flipping catZombiesEnabled mid-game moves nothing until the restart
 * its prompt offers, and the gated keys' own changes then still apply live under the boot switch.
 */
final class GtwLive {
   private GtwLive() {
   }

   static final java.util.Set<String> KEYS = java.util.Set.of(
         "waitWake", "waitTimerSlackNs",
         "batchInline", "batchInlineUs", "batchInlineTasks", "batchInlineAsync", "batchJoinWake", "batchWakeDirect",
         "luaSilentCombined", "luaJitContain", "luaJitExclude",
         "zombieLadder", "zombieLadderTargetFps", "zombieLadderNear", "zombieLadderMaxDrop", "zombieOffscreenMin",
         "zombieOffscreenTier", "zombieTierLatch", "zombieRateFloor", "zombieRateFloorHz", "zombieSeparateScale", "zombieGroupTick",
         "animalLosSnapshot", "animalLosSnapshotExact", "tileRecordParallel",
         "simRateHz", "simLockFps", "simStepNominal", "simInterp", "simSlice", "extraFrames");

   static boolean owns(String key) {
      return KEYS.contains(key);
   }

   /** Game thread, after Config.reloadLive(key) changed the key's value. */
   static void apply(String key) {
      switch (key) {
         case "batchInline" -> BatchStats.inlineChanged();
         case "batchWakeDirect" -> FrameBatch.wakeModeChanged();
         case "luaJitExclude" -> LuaJit.excludeChanged();
         case "tileRecordParallel" -> TileRecord.keyChanged();
         default -> {
            if (key.startsWith("zombie")) {
               ZombieLadder.keyChanged();
            }
            // the others are read per frame, per dispatch or per wait
         }
      }
      Log.info("live: " + key + "=" + Config.value(key));
   }
}
