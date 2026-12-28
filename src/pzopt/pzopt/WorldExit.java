package pzopt;

/**
 * worldExitClean (2026-12-11): IsoWorld.KillCell, the game thread's teardown when a game is quit to the menu, after its last
 * rendered frame. Drops what pzopt holds for that world's objects; before it nothing in pzopt ran at that point.
 */
public final class WorldExit {
   private static int exits;

   private WorldExit() {
   }

   public static void run() {
      exits++;
      ObjectKinds.clear(); // loops=L3
      Calm.clear(); // calmZombies
      BoneMaps.clear(); // pzopt: loops=L16, L31
      PassIndex.clear(); // loops=L1, L23
      ItemsByType.clear(); // pzopt: loops=B1097
      if (LoopAb.B1649) step("map filter", () -> zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(MapFilter::clear)); // pzopt: loops=B1649
      if (LoopAb.B1578) step("menu widths", zombie.ui.ISUIWrapper.ISContextMenuWrapper::pzoptForget); // pzopt: loops=B1578
      MenuWidth.worldExit(); // pzopt: contextMenuFast
      if (!Config.WORLD_EXIT_CLEAN || !Overrides.enabled()) {
         return;
      }
      long[] ao = ChunkAo.census();
      step("chunk ao", ChunkAo::worldExit);
      step("bake mips", BakeMips::worldExit);
      step("far lod", FarLod::worldExit);
      step("bake same", BakeSame::worldExit);
      step("animator", AnimParallel::worldExit);
      Log.info("world exit " + exits + ": dropped chunk ao terms " + ao[0] + " (kept textures " + ao[1] + ", resident " + ao[2] + ")");
   }

   /** The quit must go on whatever happens here. */
   private static void step(String what, Runnable r) {
      try {
         r.run();
      } catch (Throwable t) {
         Log.warn("world exit: " + what + ": " + t);
      }
   }
}
