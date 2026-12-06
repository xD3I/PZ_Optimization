package pzopt;

import java.util.Random;
import zombie.iso.IsoChunk;

/**
 * {@code handoffChunkRand} (mc-c2me, 2026-12-05; C2ME's per-thread checked random, as one stream per chunk).
 *
 * <p>A chunk's hand-off draws from the game's one generator ({@code Rand}: zone stories, corpses and blood, vehicles, erosion,
 * rats, randomized buildings, the loot fill). Since the hand-off is time-sliced (pzopt.LuaStream) whole frames run between
 * its steps, so which numbers a stage gets depends on everything else that drew in between (every zombie, every weather
 * particle); and a stage could only move to another thread if its draws did not come from the shared stream. With the key on
 * the hand-off of a chunk draws from the chunk's own generator, seeded with ONE draw of the game's at the hand-off's start
 * (mixed with the chunk's coordinates): the game's stream advances once a chunk whatever the stages draw, and the chunk's
 * stages see the same numbers whatever runs between their slices.
 *
 * <p>Scope: the game thread, inside {@code IsoChunk.doLoadGridsquare} and inside each of pzopt.LuaStream's steps of that
 * chunk; draws through {@code RandStandard} only (Lua's {@code ZombRand} has its own generator and is untouched). The
 * world is statistically the same and not bit-identical to stock's for the same generator state: the precedent is
 * {@code randPerWorker}.
 */
public final class ChunkRand {
   private ChunkRand() {
   }

   static final boolean KEY = Config.HANDOFF_CHUNK_RAND;
   /** The generator the game thread's draws come from right now (null = the game's own); read by WorkerRand.next. */
   static Random active;
   static Thread thread;
   private static final Random[] stack = new Random[8];
   private static int depth;
   public static long chunks, draws;

   /** Game thread: a hand-off of {@code c} starts ({@code fresh}) or one of its steps runs; pair with {@link #end}. */
   public static void begin(IsoChunk c, boolean fresh) {
      if (!KEY) {
         return;
      }
      if (depth < stack.length) {
         stack[depth] = active;
      }
      depth++;
      if (c == null) {
         active = null;
         return;
      }
      if (fresh) {
         c.pzoptRand = null;
         if (C2meAb.on(C2meAb.CHUNK_RAND) && Overrides.enabled() && !zombie.network.GameClient.client && !zombie.network.GameServer.server) {
            WorkerRand.ensure();
            if (WorkerRand.installed()) {
               active = null; // the seed is a draw of the game's own stream
               thread = Thread.currentThread();
               c.pzoptRand = new Random(seed(zombie.core.random.Rand.Next(Integer.MAX_VALUE), c.wx, c.wy));
               chunks++;
            }
         }
      }
      active = c.pzoptRand;
   }

   /** The chunk generator's seed from one draw of the game's stream and the chunk's coordinates (a 64-bit mix). */
   static long seed(int draw, int wx, int wy) {
      long z = ((long)draw << 32) ^ (wx * 0x9E3779B97F4A7C15L) ^ (wy * 0xC2B2AE3D27D4EB4FL);
      z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
      z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
      return z ^ (z >>> 31);
   }

   /** Game thread: the scope of the matching {@link #begin} ends. */
   public static void end() {
      if (!KEY) {
         return;
      }
      if (depth > 0) {
         depth--;
      }
      active = depth < stack.length ? stack[depth] : null;
      if (depth < stack.length) {
         stack[depth] = null;
      }
   }
}
