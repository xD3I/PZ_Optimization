package pzopt;

import java.util.HashMap;
import java.util.Locale;

/**
 * {@code devC2meCensus} (mc-c2me, 2026-12-05): what a chunk's hand-off costs the game thread, call by call.
 *
 * <p>{@code IsoChunk.doLoadGridsquare}'s parts ({@code pzoptLoadPre}, {@code pzoptLoadSquare}, {@code pzoptLoadMidPart},
 * {@code pzoptLoadLoot}, {@code pzoptLoadEnd}) call {@link #begin} at their start and {@link #mark} after each stage: the
 * time since the last mark goes to that stage (count, sum, max, over 0.25 / 1 / 4 ms, the three slowest with their chunk and
 * square, the game RNG's draws on the game thread inside the stage, read from {@link WorkerRand}). The square loop's
 * {@code addToWorld} calls are also summed by object class. With pzopt-gtab.out's rows on ({@code devFrameSections} or an
 * alternation) every stage's time also goes to its part's per-frame column (c2Pre, c2Squares, c2Mid, c2Loot, c2End), so a
 * slow frame can be split into its hand-off parts beside the unload, shift, bake and lighting columns.
 * The census restarts at the harness route start and is written to pzopt-c2me.out at the route end. Off: one static final
 * test a call site.
 */
public final class C2meCensus {
   private C2meCensus() {
   }

   public static final boolean ON = Config.DEV_C2ME_CENSUS;

   public static final int RECALC = 0, ANIMAL_ZONES = 1, ADD_VEHICLES = 2, ZONE_STORY = 3, RANCH_ANIMALS = 4, GRASS = 5, SURVIVOR = 6, CHUNK_UPDATE = 7,
      RAGDOLL_ETC = 8, CORPSES_BLOOD = 9, VEHICLES_WORLD = 10;
   public static final int SQ_ADD_TO_WORLD = 11, SQ_EROSION = 12, SQ_MAP_OBJECTS = 13, SQ_RATS = 14, SQ_LOAD_GRIDSQUARE = 15, SQ_STATIC = 16;
   public static final int MID_EROSION_GLOBAL = 17, MID_COLLISION = 18, MID_ANIMAL_POP = 19, MID_ZOMBIE_POP = 20, MID_PATHFIND = 21, MID_GENERATOR_LOOT = 22,
      MID_ROOM_LIGHTS = 23, MID_BUILDINGS = 24, MID_VISPOLY = 25;
   public static final int LOOT = 26, END_ADJACENT = 27, END_LOAD_CHUNK = 28;
   public static final int LIGHT_NEW = 29, LIGHT_OLD = 30; // not hand-off stages: LightingJNI.updateChunk of a never-lit / a lit chunk (light())
   public static final int ANIMAL_ZONE_GEN = 31; // mid: the census's own early call of IsoMetaCell.checkAnimalZonesGenerated (worldgen genAnimalsPath), split from mid.animalPopulation
   static final String[] NAMES = {"pre.recalc", "pre.animalZones", "pre.addVehicles", "pre.zoneStory", "pre.ranchAnimals", "pre.grass", "pre.survivor",
      "pre.chunkUpdate", "pre.ragdollCorpseFliesWalls", "pre.corpsesBlood", "pre.vehiclesToWorld", "sq.addToWorld", "sq.erosion", "sq.mapObjects", "sq.rats",
      "sq.loadGridsquare", "sq.staticMoving", "mid.erosionGlobalObjects", "mid.mapCollision", "mid.animalPopulation", "mid.zombiePopulation", "mid.pathfind",
      "mid.generatorLootRespawn", "mid.roomLights", "mid.randomizedBuildings", "mid.visibilityPolygon", "loot.fill", "end.adjacent", "end.loadChunk", "light.newChunk", "light.relit", "mid.animalZoneGen"};
   private static final int N = NAMES.length;
   private static final int TOP = 3;

   private static final long[] sum = new long[N], max = new long[N], cnt = new long[N], over250 = new long[N], over1000 = new long[N], over4000 = new long[N],
      draws = new long[N];
   private static final long[] topNs = new long[N * TOP], topAt = new long[N * TOP];
   private static final HashMap<Class<?>, long[]> byClass = new HashMap<>(); // addToWorld: n, sum, max
   private static long last, lastDraws, chunks;
   private static int wx, wy, sq;

   /** The game RNG's draws on the census thread (WorkerRand.next counts them while the census is on). */
   static long gtDraws;
   static volatile Thread thread;

   /** The part of a stage: 0 pre, 1 squares, 2 middle, 3 loot, 4 end. */
   static int part(int stage) {
      if (stage == ANIMAL_ZONE_GEN) {
         return 2;
      }
      return stage < SQ_ADD_TO_WORLD ? 0 : stage < MID_EROSION_GLOBAL ? 1 : stage < LOOT ? 2 : stage < END_ADJACENT ? 3 : 4;
   }

   /** Game thread: a hand-off part of the chunk at (cx, cy) starts; {@code square} packs the square the part works on (or -1). */
   public static void begin(int cx, int cy, int square) {
      if (!ON) {
         return;
      }
      if (thread == null) {
         thread = Thread.currentThread();
         WorkerRand.ensure(); // the draw counter sits in the wrapper
      }
      wx = cx;
      wy = cy;
      sq = square;
      last = System.nanoTime();
      lastDraws = gtDraws;
   }

   /** Packs a square of the chunk for the top list. */
   public static int square(int x, int y, int z) {
      return (z + 32) << 8 | x << 4 | y;
   }

   /** Game thread: a new chunk's hand-off starts (the per-frame count). */
   public static void started() {
      if (!ON) {
         return;
      }
      chunks++;
      if (GtAb.TIMING) {
         GtAb.add(GtAb.C_C2_STARTED, 1L);
      }
   }

   /** Game thread: the time since the last mark (or begin) belongs to {@code stage}. */
   public static void mark(int stage) {
      if (!ON) {
         return;
      }
      long now = System.nanoTime();
      long ns = now - last;
      long d = gtDraws - lastDraws;
      last = now;
      lastDraws = gtDraws;
      cnt[stage]++;
      sum[stage] += ns;
      draws[stage] += d;
      if (ns > max[stage]) {
         max[stage] = ns;
      }
      if (ns > 250_000L) {
         over250[stage]++;
         if (ns > 1_000_000L) {
            over1000[stage]++;
            if (ns > 4_000_000L) {
               over4000[stage]++;
            }
         }
      }
      int b = stage * TOP;
      if (ns > topNs[b + TOP - 1]) { // insertion into the three slowest
         int i = b + TOP - 1;
         while (i > b && topNs[i - 1] < ns) {
            topNs[i] = topNs[i - 1];
            topAt[i] = topAt[i - 1];
            i--;
         }
         topNs[i] = ns;
         topAt[i] = ((long)wx & 0xFFFFFL) << 36 | ((long)wy & 0xFFFFFL) << 16 | (sq & 0xFFFFL);
      }
      if (GtAb.TIMING) {
         GtAb.add(GtAb.S_C2_PRE + part(stage), ns);
         if (d != 0L) {
            GtAb.add(GtAb.C_C2_DRAWS, d);
         }
      }
   }

   private static boolean light(int stage) {
      return stage == LIGHT_NEW || stage == LIGHT_OLD;
   }

   /**
    * Game thread, the middle's animal part (census only): the animal cell's zone generation (worldgen ZoneGenerator.genAnimalsPath,
    * its own seeded generator) run and timed just before AnimalPopulationManager.addChunkToWorld, which would run it inside
    * AnimalCell.load; a no-op once the cell's zones exist. The only change the census makes to the order of game code.
    */
   public static void animalZones(int wx, int wy) {
      if (!ON || zombie.network.GameClient.client || zombie.network.GameServer.server) {
         return;
      }
      zombie.iso.IsoMetaCell mc = zombie.iso.IsoWorld.instance.getMetaGrid().getCellData(Math.floorDiv(wx, 32), Math.floorDiv(wy, 32));
      if (mc != null) {
         mc.checkAnimalZonesGenerated(Math.floorDiv(wx, 32) * 32, Math.floorDiv(wy, 32) * 32);
      }
      mark(ANIMAL_ZONE_GEN);
   }

   /** Game thread, LightingJNI's pass: one chunk's upload to the lighting engine took {@code ns}; {@code fresh} = never lit yet (an arrival). */
   public static void light(boolean fresh, long ns) {
      int st = fresh ? LIGHT_NEW : LIGHT_OLD;
      cnt[st]++;
      sum[st] += ns;
      if (ns > max[st]) {
         max[st] = ns;
      }
      if (ns > 250_000L) {
         over250[st]++;
         if (ns > 1_000_000L) {
            over1000[st]++;
            if (ns > 4_000_000L) {
               over4000[st]++;
            }
         }
      }
      if (GtAb.TIMING) {
         GtAb.add(fresh ? GtAb.S_C2_LIGHT_NEW : GtAb.S_C2_LIGHT_OLD, ns);
      }
   }

   /** Game thread, the square loop: one object's addToWorld took {@code ns} (the caller timed it). */
   public static void object(Object o, long ns) {
      long[] a = byClass.get(o.getClass());
      if (a == null) {
         a = new long[3];
         byClass.put(o.getClass(), a);
      }
      a[0]++;
      a[1] += ns;
      if (ns > a[2]) {
         a[2] = ns;
      }
   }

   /** Game thread, once a frame (IsoChunkMap.updateInternal): the hand-off queue's length for the frame's row. */
   public static void frame(int queued) {
      if (ON && GtAb.TIMING) {
         GtAb.add(GtAb.C_C2_QUEUE, queued);
      }
   }

   /** Harness route start: the census counts the route only. */
   public static void routeStart() {
      if (!ON) {
         return;
      }
      java.util.Arrays.fill(sum, 0L);
      java.util.Arrays.fill(max, 0L);
      java.util.Arrays.fill(cnt, 0L);
      java.util.Arrays.fill(over250, 0L);
      java.util.Arrays.fill(over1000, 0L);
      java.util.Arrays.fill(over4000, 0L);
      java.util.Arrays.fill(draws, 0L);
      java.util.Arrays.fill(topNs, 0L);
      java.util.Arrays.fill(topAt, 0L);
      byClass.clear();
      chunks = 0L;
   }

   private static String at(long packed) {
      int x = (int)(packed >>> 36 & 0xFFFFFL), y = (int)(packed >>> 16 & 0xFFFFFL), s = (int)(packed & 0xFFFFL);
      if (s == 0xFFFF) {
         return x + "," + y;
      }
      return x + "," + y + "@" + (s >> 4 & 15) + "," + (s & 15) + "," + ((s >> 8) - 32);
   }

   /** Harness route end: pzopt-c2me.out (tab-separated: the stages, then the addToWorld classes) and a console summary. */
   public static void write(java.io.File dir) {
      if (!ON) {
         return;
      }
      long total = 0L;
      for (int i = 0; i < N; i++) {
         if (!light(i)) {
            total += sum[i];
         }
      }
      long[] partNs = new long[5];
      try (java.io.PrintWriter w = new java.io.PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(dir, "pzopt-c2me.out"))))) {
         w.println("# chunks " + chunks + " total_us " + total / 1000);
         w.println("stage\tcalls\tsum_us\tmean_us\tmax_us\tover250us\tover1ms\tover4ms\trng_draws\ttop1\ttop2\ttop3");
         for (int i = 0; i < N; i++) {
            if (!light(i)) {
               partNs[part(i)] += sum[i];
            }
            StringBuilder b = new StringBuilder(NAMES[i]).append('\t').append(cnt[i]).append('\t').append(sum[i] / 1000).append('\t')
               .append(String.format(Locale.ROOT, "%.1f", cnt[i] == 0 ? 0.0 : sum[i] / 1000.0 / cnt[i])).append('\t').append(max[i] / 1000).append('\t')
               .append(over250[i]).append('\t').append(over1000[i]).append('\t').append(over4000[i]).append('\t').append(draws[i]);
            for (int k = 0; k < TOP; k++) {
               b.append('\t');
               if (topNs[i * TOP + k] > 0L) {
                  b.append(topNs[i * TOP + k] / 1000).append("us:").append(at(topAt[i * TOP + k]));
               }
            }
            w.println(b);
         }
         w.println("class\tcalls\tsum_us\tmean_us\tmax_us");
         java.util.ArrayList<java.util.Map.Entry<Class<?>, long[]>> list = new java.util.ArrayList<>(byClass.entrySet());
         list.sort((p, q) -> Long.compare(q.getValue()[1], p.getValue()[1]));
         for (java.util.Map.Entry<Class<?>, long[]> e : list) {
            long[] a = e.getValue();
            w.println(e.getKey().getSimpleName() + '\t' + a[0] + '\t' + a[1] / 1000 + '\t' + String.format(Locale.ROOT, "%.2f", a[1] / 1000.0 / a[0]) + '\t' + a[2] / 1000);
         }
      } catch (Throwable t) {
         Log.warn("c2me census: could not write pzopt-c2me.out: " + t);
      }
      Log.info("c2me census: " + chunks + " chunks, " + total / 1000 + " us of hand-off stages (" + (chunks == 0 ? 0 : total / chunks / 1000) + " us a chunk): pre "
         + partNs[0] / 1000 + " squares " + partNs[1] / 1000 + " mid " + partNs[2] / 1000 + " loot " + partNs[3] / 1000 + " end " + partNs[4] / 1000 + " us; RNG draws "
         + java.util.Arrays.stream(draws).sum() + "; lighting uploads: new chunks " + cnt[LIGHT_NEW] + " / " + sum[LIGHT_NEW] / 1000 + " us, lit chunks " + cnt[LIGHT_OLD] + " / "
         + sum[LIGHT_OLD] / 1000 + " us (held far re-uploads " + zombie.iso.LightingJNI.pzoptRelitDeferred + ")");
   }
}
