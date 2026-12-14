package pzopt;

import java.util.List;
import zombie.ZomboidFileSystem;
import zombie.gameStates.ChooseGameInfo;
import zombie.seams.SeamManager;
import zombie.seating.SeatingManager;
import zombie.tileDepth.TileDepthTextureAssignmentManager;
import zombie.tileDepth.TileGeometryManager;

/**
 * bootParseAsync (2026-12-11): four text files of the boot (tileGeometry.txt 6.4 MB, tileDepthTextureAssignments.txt 1.8 MB,
 * seams.txt, seating.txt, and the mods' own) parsed by the game's own init calls on one thread from the top of
 * GameWindow.initShared, while the main thread loads the UI packs, the item scripts and the clothing; GameWindow joins it
 * where stock parses them. The four managers are touched by nothing else in between, and the parse is plain Java
 * (ScriptParser.stripComments' shared builder is a local one in the override).
 *
 * <p>bootSpecsAsync: the console's "System specs" block (MainScreenState.printSpecs, OSHI) on its own thread.
 */
public final class BootParse {
   private static Thread thread;
   private static volatile Throwable failure;
   private static volatile long tookNs;
   private static boolean done;

   private BootParse() {
   }

   /** Main thread, the mods and their folders known. */
   public static void start() {
      if (!Config.BOOT_PARSE_ASYNC || !Overrides.enabled() || thread != null) {
         return;
      }
      List<String> mods = ZomboidFileSystem.instance.getModIDs();
      for (int i = 0; i < mods.size(); i++) {
         ChooseGameInfo.getAvailableModDetails(mods.get(i)); // into its cache here, so the thread only reads it
      }
      thread = new Thread(() -> {
         long t0 = System.nanoTime();
         try {
            parse();
         } catch (Throwable t) {
            failure = t;
         }
         tookNs = System.nanoTime() - t0;
      }, "pzopt-boot-parse");
      thread.setDaemon(true);
      thread.start();
   }

   /** Stock's order (the assignments look tiles up in the geometry). */
   static void parse() {
      TileGeometryManager.getInstance().init();
      TileDepthTextureAssignmentManager.getInstance().init();
      SeamManager.getInstance().init();
      SeatingManager.getInstance().init();
   }

   /** Main thread: true when the files are parsed (waits for the thread), false when stock has to parse them. */
   public static boolean join() {
      if (thread == null) {
         return false;
      }
      if (!done) {
         long w = System.nanoTime();
         boolean interrupted = false;
         while (true) {
            try {
               thread.join();
               break;
            } catch (InterruptedException e) {
               interrupted = true;
            }
         }
         if (interrupted) {
            Thread.currentThread().interrupt();
         }
         done = true;
         Log.info(String.format(java.util.Locale.ROOT, "boot parse: %.0f ms on its thread, the main thread waited %.0f ms", tookNs / 1e6, (System.nanoTime() - w) / 1e6));
         if (failure != null) {
            throw new RuntimeException("boot parse", failure); // as stock's own call here would have thrown
         }
      }
      return true;
   }

   /** Main thread: the system specs on their own thread. */
   public static void specs(Runnable print) {
      Thread t = new Thread(() -> {
         long t0 = System.nanoTime();
         print.run();
         Log.info(String.format(java.util.Locale.ROOT, "boot specs: %.0f ms on their own thread", (System.nanoTime() - t0) / 1e6));
      }, "pzopt-boot-specs");
      t.setDaemon(true);
      t.start();
   }
}
