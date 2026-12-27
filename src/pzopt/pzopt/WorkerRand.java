package pzopt;

import java.util.Random;
import org.uncommons.maths.random.CellularAutomatonRNG;

/**
 * One random stream per frame worker ({@code randPerWorker}, zombie redesign round 3, 2026-10-13, f8-zomb3).
 *
 * <p>The game's {@code Rand} draws everything from one {@code CellularAutomatonRNG}, whose {@code next} takes a fair
 * {@code ReentrantLock}. In the entity flight eight workers draw from it for every zombie every frame (the sheet-rope damage
 * roll, the sound response, the idle and wander states): on the Louisville horde it was ~7 % of the flight's samples, most
 * of it the lock hand-off between workers (run zomb2-prof5). The game's instance is wrapped: the game thread (and every
 * other thread) still draws from the game's own generator, bit for bit the same values in the same order as long as no
 * worker draws ({@code next} delegates); a frame worker draws from its own generator of the same kind, seeded from the
 * game's at its first draw. Which zombie gets which number was already decided by the workers' scheduling since the flight
 * went parallel; what changes is that the workers' draws no longer advance the game thread's stream: a statistically
 * identical game, not a bit-identical one (reported, off by default).
 */
public final class WorkerRand extends Random {
   private final Random main;
   private final CellularAutomatonRNG mainCa;

   private WorkerRand(Random main) {
      super(0L);
      this.main = main;
      this.mainCa = main instanceof CellularAutomatonRNG ca ? ca : null;
   }

   private static final boolean ENABLED = Config.RAND_PER_WORKER || Config.HANDOFF_CHUNK_RAND || Config.DEV_C2ME_CENSUS; // mc-c2me: the wrapper also serves handoffChunkRand and the census's draw counter
   private static java.lang.reflect.Field field;
   private static Object wrappedOf;
   public static long installs, workerDraws;
   static volatile Thread countThread; // devAnimalLosSkipCheck: count this thread's draws
   static long counted;

   /** True when the game's generator is wrapped (every draw passes next()). */
   static boolean installed() {
      return wrappedOf != null && field != null;
   }

   /** Game thread, before a parallel batch: wrap RandStandard's generator (again after the game replaced it). */
   static void ensure() {
      if (!ENABLED) {
         return;
      }
      try {
         if (field == null) {
            field = zombie.core.random.RandAbstract.class.getDeclaredField("rand");
            field.setAccessible(true);
         }
         Object cur = field.get(zombie.core.random.RandStandard.INSTANCE);
         if (cur == null || cur instanceof WorkerRand) {
            return;
         }
         if (cur == wrappedOf) {
            return;
         }
         field.set(zombie.core.random.RandStandard.INSTANCE, new WorkerRand((Random) cur));
         wrappedOf = cur;
         installs++;
         buildAhead();
         Log.info("randPerWorker: the frame workers draw from their own generators (" + cur.getClass().getSimpleName() + " wrapped)");
      } catch (ReflectiveOperationException | RuntimeException e) {
         Log.warn("randPerWorker: could not wrap the game's generator, off: " + e);
         field = null;
         wrappedOf = new Object();
      }
   }

   @Override
   protected int next(int bits) {
      if (Config.RAND_PER_WORKER && Thread.currentThread() instanceof FrameBatch.Worker w && ZombAb.on(ZombAb.RAND_WORKER)) {
         Random r = w.rng;
         if (r == null) {
            r = ahead.poll(); // randWorkerAhead: built on the background thread
            if (r == null) {
               r = seeded();
               lateBuilds++;
            }
            w.rng = r;
         }
         return r.nextInt() >>> (32 - bits);
      }
      if (countThread == Thread.currentThread()) {
         counted++; // devAnimalLosSkipCheck: the draws of one thread, the game thread's alone
      }
      if (C2meCensus.ON && Thread.currentThread() == C2meCensus.thread) {
         C2meCensus.gtDraws++; // devC2meCensus (mc-c2me): the game thread's draws, split by hand-off stage
      }
      Random cr = ChunkRand.active;
      if (cr != null && Thread.currentThread() == ChunkRand.thread) { // handoffChunkRand (mc-c2me): inside a chunk's hand-off the game thread draws from the chunk's generator
         ChunkRand.draws++;
         return cr.nextInt() >>> (32 - bits);
      }
      if (this.mainCa != null) {
         return this.mainCa.next(bits); // the game's generator, its own value for this width
      }
      return this.main.nextInt() >>> (32 - bits);
   }

   private static final java.util.concurrent.ConcurrentLinkedQueue<Random> ahead = new java.util.concurrent.ConcurrentLinkedQueue<>();
   public static volatile long lateBuilds; // generators a worker had to build itself

   /**
    * randWorkerAhead: CellularAutomatonRNG's constructor evolves its automaton for ~10 ms before the first number. Each frame
    * worker built its generator at its first draw, inside a batch the game thread waits for: one 10 ms frame per worker (8 in
    * the first seconds after the first zombies update). A background thread builds one per worker when the generator is wrapped.
    */
   private static void buildAhead() {
      if (!Config.RAND_WORKER_AHEAD || !Config.RAND_PER_WORKER || !ahead.isEmpty()) {
         return;
      }
      final int n = FrameBatch.workers();
      final int[] seeds = new int[n];
      java.util.SplittableRandom sr = new java.util.SplittableRandom(); // the game's own stream is not advanced
      for (int i = 0; i < n; i++) {
         seeds[i] = sr.nextInt();
      }
      Thread t = new Thread(() -> {
         for (int s : seeds) {
            ahead.add(generator(s));
         }
      }, "pzopt-rand-ahead");
      t.setDaemon(true);
      t.setPriority(Thread.MIN_PRIORITY);
      t.start();
   }

   private Random seeded() {
      return generator(this.main.nextInt() ^ (int) System.nanoTime());
   }

   private static Random generator(int s) {
      return new CellularAutomatonRNG(new byte[]{(byte) (s >>> 24), (byte) (s >>> 16), (byte) (s >>> 8), (byte) s});
   }

   @Override
   public void setSeed(long seed) {
      if (this.main != null) {
         this.main.setSeed(seed); // Random's constructor calls this before main is set
      }
   }
}
