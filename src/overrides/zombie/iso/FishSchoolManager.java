package zombie.iso;

import gnu.trove.iterator.TLongIntIterator;
import gnu.trove.iterator.TLongObjectIterator;
import gnu.trove.map.hash.TLongIntHashMap;
import gnu.trove.map.hash.TLongObjectHashMap;
import gnu.trove.map.hash.TObjectByteHashMap;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Objects;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameProfiler;
import zombie.GameTime;
import zombie.SandboxOptions;
import zombie.UsedFromLua;
import zombie.ZomboidFileSystem;
import zombie.GameProfiler.ProfileArea;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.random.Rand;
import zombie.debug.DebugOptions;
import zombie.debug.LineDrawer;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.zones.Zone;
import zombie.network.GameClient;
import zombie.network.GameServer;

@UsedFromLua
public final class FishSchoolManager {
   private static final TLongIntHashMap noiseFishPointDisabler = new TLongIntHashMap();
   private static final TLongObjectHashMap<FishSchoolManager.ZoneData> zoneCache = new TLongObjectHashMap();
   private static final TLongObjectHashMap<FishSchoolManager.ChumData> chumPoints = new TLongObjectHashMap();
   private static final ArrayList<Zone> tempArrayList = new ArrayList<>();
   private int seed = -1;
   private int trashSeed = -1;
   private static final FishSchoolManager INSTANCE = new FishSchoolManager();
   private final ArrayList<int[]> noFishZones = new ArrayList<>();
   private final ArrayList<int[]> nearbyNoFishZones = new ArrayList<>();
   private final TObjectByteHashMap<IsoChunk> doneChunks = new TObjectByteHashMap();

   public static FishSchoolManager getInstance() {
      return INSTANCE;
   }

   public void generateSeed() {
      if (this.seed == -1) {
         this.seed = Rand.Next(100000);
      }

      if (this.trashSeed == -1) {
         this.trashSeed = Rand.Next(100000);
      }
   }

   public void updateSeed() {
      if (!GameClient.client) {
         noiseFishPointDisabler.clear();
         pzoptForgetNoise(); // pzopt
         zoneCache.clear();
         this.seed = Rand.Next(100000);
      }

      if (GameServer.server) {
         GameServer.transmitFishingData(this.seed, this.trashSeed, noiseFishPointDisabler, chumPoints);
      }
   }

   public void init() {
      noiseFishPointDisabler.clear();
      zoneCache.clear();
      chumPoints.clear();
      pzoptForgetNoise(); // pzopt
      this.trashSeed = -1;
      this.noFishZones.clear();
      this.load();
      if (GameClient.client) {
         GameClient.sendFishingDataRequest();
      } else {
         this.generateSeed();
      }
   }

   public void update() {
      if (!GameClient.client) {
         ProfileArea var1 = GameProfiler.getInstance().profile("Data");

         try {
            this.updateFishingData();
         } catch (Throwable var7) {
            if (var1 != null) {
               try {
                  var1.close();
               } catch (Throwable var5) {
                  var7.addSuppressed(var5);
               }
            }

            throw var7;
         }

         if (var1 != null) {
            var1.close();
         }
      }

      if (!GameServer.server) {
         ProfileArea var8 = GameProfiler.getInstance().profile("Splashes");

         try {
            pzopt.VisCensus.begin(pzopt.VisCensus.P_FISH); // pzopt: devVisCensus (mc-visible)
            this.generateSplashes();
            pzopt.VisCensus.end(pzopt.VisCensus.P_FISH); // pzopt: devVisCensus
         } catch (Throwable var6) {
            if (var8 != null) {
               try {
                  var8.close();
               } catch (Throwable var4) {
                  var6.addSuppressed(var4);
               }
            }

            throw var6;
         }

         if (var8 != null) {
            var8.close();
         }
      }
   }

   public void updateFishingData() {
      int currentTime = this.getCurrentGameTimeInMinutes();
      boolean needSendDataToClients = false;
      TLongIntIterator it = noiseFishPointDisabler.iterator();

      while (it.hasNext()) {
         it.advance();
         if (currentTime > it.value()) {
            it.remove();
            pzoptForgetNoise(); // pzopt
            needSendDataToClients = true;
         }
      }

      TLongObjectIterator<FishSchoolManager.ChumData> itx = chumPoints.iterator();

      while (itx.hasNext()) {
         itx.advance();
         if (currentTime > ((FishSchoolManager.ChumData)itx.value()).endTime) {
            itx.remove();
            pzoptForgetNoise(); // pzopt
            needSendDataToClients = true;
         }
      }

      if (GameServer.server && needSendDataToClients) {
         GameServer.transmitFishingData(this.seed, this.trashSeed, noiseFishPointDisabler, chumPoints);
      }

      TLongObjectIterator<FishSchoolManager.ZoneData> itxx = zoneCache.iterator();

      while (itxx.hasNext()) {
         itxx.advance();
         Zone zone = ((FishSchoolManager.ZoneData)itxx.value()).zone;
         if (zone != null && currentTime > zone.getLastActionTimestamp() + 7200) {
            zone.setName("0");
            zone.setLastActionTimestamp(this.getCurrentGameTimeInMinutes());
            if (GameServer.server) {
               GameServer.sendZone(zone);
            }
         }
      }
   }

   private int getCurrentGameTimeInMinutes() {
      return (int)(GameTime.instance.getCalender().getTimeInMillis() / 60000L);
   }

   private int pzoptSplashPass; // pzopt: dsSplash

   /** pzopt: dsSplash. True the first time a chunk comes up in this pass (doneChunks.containsKey + put, keyed by the chunk's identity). */
   private boolean pzoptFirstVisit(IsoChunk chunk, boolean stamp, int pass) { // pzopt
      long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_SPLASH) : 0L; // pzopt: devDsCost
      boolean first; // pzopt
      if (stamp) { // pzopt
         first = chunk.pzoptSplashPass != pass; // pzopt
         chunk.pzoptSplashPass = pass; // pzopt
      } else { // pzopt
         first = !this.doneChunks.containsKey(chunk); // pzopt
         if (first) this.doneChunks.put(chunk, (byte)1); // pzopt
      } // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_SPLASH, t); // pzopt
      if (stamp && pzopt.Ds.CHECK) { // pzopt: devDsCheck
         pzopt.Ds.check(pzopt.Ds.F_SPLASH, !this.doneChunks.containsKey(chunk), first, "first visit"); // pzopt
         this.doneChunks.put(chunk, (byte)1); // pzopt
      } // pzopt
      return first; // pzopt
   } // pzopt

   // pzopt: loops=L5. Which squares of a chunk are fish points depends only on their position and the seed, so the 64 answers
   // are kept as one bit mask per chunk in a direct-mapped table (the seed is part of the entry, nothing has to be cleared).
   private static final int PZOPT_FISH_SLOTS = 4096; // pzopt: loops=L5
   private record PzoptFish(int wx, int wy, int seed, long mask) { // pzopt: loops=L5
   } // pzopt: loops=L5

   private final PzoptFish[] pzoptFish = pzopt.LoopAb.L5 || pzopt.LoopAb.B1173 ? new PzoptFish[PZOPT_FISH_SLOTS] : null; // pzopt: loops=L5, each entry is one immutable record in one write: zombies on the frame workers ask too (WorldSound.init), not only the game thread

   /** pzopt: loops=L5, the fish points of a chunk (bit x + 8 y), without the no-fish zones. Any thread. */
   private long pzoptFishPoints(int wx, int wy) { // pzopt: loops=L5
      int slot = wx * 73 + wy & PZOPT_FISH_SLOTS - 1; // pzopt: loops=L5
      PzoptFish kept = this.pzoptFish[slot]; // pzopt: loops=L5
      int seed = this.seed; // pzopt: loops=L5
      if (kept != null && kept.wx == wx && kept.wy == wy && kept.seed == seed) return kept.mask; // pzopt: loops=L5
      long mask = 0L; // pzopt: loops=L5
      for (int i = 0; i < 64; i++) { // pzopt: loops=L5
         if (this.procedureRandomFloat(wx * 8 + (i & 7), wy * 8 + (i >> 3), seed) > 0.995F) { // pzopt: loops=L5
            mask |= 1L << i; // pzopt: loops=L5
         } // pzopt: loops=L5
      } // pzopt: loops=L5
      this.pzoptFish[slot] = new PzoptFish(wx, wy, seed, mask); // pzopt: loops=L5
      return mask; // pzopt: loops=L5
   } // pzopt: loops=L5

   /** pzopt: loops=L5, one chunk of generateSplashes when no chum lies anywhere: only a fish point can draw a number or splash. */
   private void pzoptChunkSplashes(IsoChunk chunk) { // pzopt: loops=L5
      long mask = this.pzoptFishPoints(chunk.wx, chunk.wy); // pzopt: loops=L5
      if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck
         long stock = 0L; // pzopt: devLoopCheck
         IsoGridSquare[] all = chunk.getSquaresForLevel(0); // pzopt: devLoopCheck
         for (int i = 0; i < all.length; i++) { // pzopt: devLoopCheck
            if (all[i] == null) stock |= mask & 1L << i; // pzopt: devLoopCheck
            else if (this.procedureRandomFloat(all[i].x, all[i].y, this.seed) > 0.995F) stock |= 1L << i; // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
         pzopt.LoopCheck.count(pzopt.LoopAb.I_L5, stock == mask); // pzopt: devLoopCheck
      } // pzopt: devLoopCheck
      if (mask == 0L) { // pzopt: loops=L5
         return; // pzopt: loops=L5
      } // pzopt: loops=L5
      IsoGridSquare[] squares = chunk.getSquaresForLevel(0); // pzopt: loops=L5
      for (; mask != 0L; mask &= mask - 1L) { // pzopt: loops=L5, ascending: the stock order, so the same squares draw the same numbers
         IsoGridSquare square = squares[Long.numberOfTrailingZeros(mask)]; // pzopt: loops=L5
         if (square != null && square.getProperties().has(IsoFlagType.water)) { // pzopt: loops=L5
            int x = square.x; // pzopt: loops=L5
            int y = square.y; // pzopt: loops=L5
            if (!noiseFishPointDisabler.containsKey(this.coordsToHash(x, y)) && !this.isNoFishZone(x, y, this.nearbyNoFishZones)) { // pzopt: loops=L5
               int fishNum = this.getNumberOfFishInPoint(x, y); // pzopt: loops=L5
               if (fishNum > 0 && Rand.Next(Math.max(12 + (30 - fishNum) * 2, 1)) == 0) { // pzopt: loops=L5
                  this.generateSplashInRadius(x, y, this.getFishPointRadius(x, y)); // pzopt: loops=L5
               } // pzopt: loops=L5
            } // pzopt: loops=L5
         } // pzopt: loops=L5
      } // pzopt: loops=L5
   } // pzopt: loops=L5

   private void generateSplashes() {
      IsoCell cell = IsoCell.getInstance();
      boolean pzoptPoints = pzopt.LoopAb.on(pzopt.LoopAb.I_L5) && chumPoints.isEmpty() && !(Core.debug && DebugOptions.instance.debugDrawFishingZones.getValue()); // pzopt: loops=L5
      boolean pzoptOne = pzoptPoints && IsoPlayer.numPlayers == 1; // pzopt: loops=L5, one chunk map holds a chunk once: no set needed
      boolean pzoptStamp = pzopt.Ds.splashOn(); // pzopt: dsSplash, the chunks seen this pass carry its number instead of entering a map
      int pzoptPass = ++this.pzoptSplashPass; // pzopt: dsSplash
      if (!pzoptStamp || pzopt.Ds.CHECK) // pzopt: dsSplash
      this.doneChunks.clear();

      for (int playerIndex = 0; playerIndex < IsoPlayer.numPlayers; playerIndex++) {
         IsoChunkMap chunkMap = cell.getChunkMap(playerIndex);
         if (!chunkMap.ignore) {
            this.initNearbyNoFishZones(chunkMap, this.nearbyNoFishZones);

            for (int cy = 0; cy < IsoChunkMap.chunkGridWidth; cy++) {
               for (int cx = 0; cx < IsoChunkMap.chunkGridWidth; cx++) {
                  IsoChunk chunk = chunkMap.getChunk(cx, cy);
                  if (pzoptOne) { // pzopt: loops=L5
                     if (chunk != null && 0 >= chunk.minLevel && 0 <= chunk.maxLevel && chunk.getNumberOfWaterTiles() != 0 && (PerformanceSettings.fboRenderChunk ? chunk.getRenderLevels(playerIndex).isOnScreen(0) : chunk.IsOnScreen(true))) { // pzopt: loops=L5
                        this.pzoptChunkSplashes(chunk); // pzopt: loops=L5
                     } // pzopt: loops=L5
                     continue; // pzopt: loops=L5
                  } // pzopt: loops=L5
                  if (chunk != null && this.pzoptFirstVisit(chunk, pzoptStamp, pzoptPass)) { // pzopt: dsSplash
                     if (0 >= chunk.minLevel
                        && 0 <= chunk.maxLevel
                        && chunk.getNumberOfWaterTiles() != 0
                        && (!PerformanceSettings.fboRenderChunk || chunk.getRenderLevels(playerIndex).isOnScreen(0))
                        && (PerformanceSettings.fboRenderChunk || chunk.IsOnScreen(true))) {
                        if (pzoptPoints) { // pzopt: loops=L5
                           this.pzoptChunkSplashes(chunk); // pzopt: loops=L5
                           continue; // pzopt: loops=L5
                        } // pzopt: loops=L5
                        IsoGridSquare[] squares = chunk.getSquaresForLevel(0);

                        for (IsoGridSquare square : squares) {
                           if (square != null && square.getProperties().has(IsoFlagType.water)) {
                              int x = square.x;
                              int y = square.y;
                              if (Core.debug && DebugOptions.instance.debugDrawFishingZones.getValue()) {
                                 this.drawDebugFishingZones(x, y);
                              }

                              long coordsHash = this.coordsToHash(x, y);
                              if (!noiseFishPointDisabler.containsKey(coordsHash)) {
                                 if (this.isFishPoint(x, y, this.nearbyNoFishZones)) {
                                    int fishNum = this.getNumberOfFishInPoint(x, y);
                                    if (fishNum > 0 && Rand.Next(Math.max(12 + (30 - fishNum) * 2, 1)) == 0) {
                                       this.generateSplashInRadius(x, y, this.getFishPointRadius(x, y));
                                    }
                                 }

                                 FishSchoolManager.ChumData chData = (FishSchoolManager.ChumData)chumPoints.get(coordsHash);
                                 if (chData != null && Rand.Next(Math.max(5, chData.maxForceTime - this.getCurrentGameTimeInMinutes()) * 2 + 60) == 0) {
                                    this.generateSplashInRadius(x, y, 0.3F);
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private void initNearbyNoFishZones(IsoChunkMap chunkMap, ArrayList<int[]> noFishZones1) {
      noFishZones1.clear();
      int minX = chunkMap.getWorldXMinTiles();
      int minY = chunkMap.getWorldYMinTiles();
      int maxX = chunkMap.getWorldXMaxTiles();
      int maxY = chunkMap.getWorldYMaxTiles();

      for (int i = 0; i < this.noFishZones.size(); i++) {
         int[] zone = this.noFishZones.get(i);
         if (maxX >= zone[0] && minX < zone[2] && maxY >= zone[1] && minY <= zone[3]) {
            noFishZones1.add(zone);
         }
      }
   }

   private boolean isNoFishZone(int x, int y, ArrayList<int[]> noFishZones1) {
      for (int i = 0; i < noFishZones1.size(); i++) {
         int[] zone = noFishZones1.get(i);
         if (x >= zone[0] && x <= zone[2] && y >= zone[1] && y <= zone[3]) {
            return true;
         }
      }

      return false;
   }

   private boolean isNoFishZone(int x, int y) {
      if (this.noFishZones.isEmpty()) {
         KahluaTable tbl = (KahluaTable)LuaManager.getTableObject("Fishing.NoFishZones");
         if (tbl == null) {
            return true;
         }

         for (int i = 0; i < tbl.size(); i++) {
            KahluaTable zoneTbl = (KahluaTable)tbl.rawget(i);
            if (zoneTbl != null) {
               Double x1 = (Double)zoneTbl.rawget("x1");
               Double y1 = (Double)zoneTbl.rawget("y1");
               Double x2 = (Double)zoneTbl.rawget("x2");
               Double y2 = (Double)zoneTbl.rawget("y2");
               int[] arr = new int[]{x1.intValue(), y1.intValue(), x2.intValue(), y2.intValue()};
               this.noFishZones.add(arr);
            }
         }
      }

      for (int i = 0; i < this.noFishZones.size(); i++) {
         int[] zone = this.noFishZones.get(i);
         if (x >= zone[0] && x <= zone[2] && y >= zone[1] && y <= zone[3]) {
            return true;
         }
      }

      return false;
   }

   private boolean isFishPoint(int x, int y) {
      return this.isNoFishZone(x, y) ? false : this.procedureRandomFloat(x, y, this.seed) > 0.995F;
   }

   private boolean isFishPoint(int x, int y, ArrayList<int[]> noFishZones1) {
      return this.isNoFishZone(x, y, noFishZones1) ? false : this.procedureRandomFloat(x, y, this.seed) > 0.995F;
   }

   private float getFishPointRadius(int x, int y) {
      return this.procedureRandomFloat(x, y, this.seed + 6599);
   }

   private boolean isTrashPoint(int x, int y) {
      return this.procedureRandomFloat(x, y, this.trashSeed + 9281) > 0.99F;
   }

   private float getTrashPointRadius(int x, int y) {
      return this.procedureRandomFloat(x, y, this.trashSeed + 8573);
   }

   private long coordsToHash(int x, int y) {
      long x1 = x >= 0 ? 2L * x : -2L * x - 1L;
      long y1 = y >= 0 ? 2L * y : -2L * y - 1L;
      long c = (x1 >= y1 ? x1 * x1 + x1 + y1 : x1 + y1 * y1) / 2L;
      return (x >= 0 || y >= 0) && (x < 0 || y < 0) ? -c - 1L : c;
   }

   private float procedureRandomFloat(long x, long y, long seed) {
      x = x << 13 ^ x;
      y = y << 13 ^ y;
      seed = seed << 13 ^ seed;
      long t = x * 790169L
         + x * x * x * 15731L
         + y * 789221L
         + y * y * y * 16057L
         + seed * 788317L
         + seed * seed * seed * 15401L
         + x * y * 209123L
         + y * seed * 209581L
         + x * seed * 208501L
         + x * y * seed * 15749L
         + 1376312588L;
      return (float)(((double)(t % 1073741824L) / 5.36870912E8 + 2.0) / 4.0); // pzopt: decompiler fix, the jar divides in double (Vineflower rendered a float divide)
   }

   private int getNumberOfFishInPoint(int x, int y) {
      int defaultNumber = (int)(this.procedureRandomFloat(x, y, this.seed + 7297) * 40.0F * (SandboxOptions.instance.fishAbundance.getValue() / 5.0));
      long pzoptKey = this.coordsToHash(x, y); // pzopt: dsSplash, one hash and one probe per question
      FishSchoolManager.ZoneData pzoptZone = (FishSchoolManager.ZoneData)zoneCache.get(pzoptKey); // pzopt
      if (pzopt.Ds.splashOn() && pzoptZone != null) { // pzopt
         return defaultNumber - pzoptZone.getCatchedFishNum(); // pzopt
      } // pzopt
      if (pzoptZone == null) { // pzopt
         Zone zone = null;
         tempArrayList.clear();
         ArrayList<Zone> zones = IsoWorld.instance.metaGrid.getZonesAt(x, y, 0, tempArrayList);

         for (int i = 0; i < zones.size(); i++) {
            if (Objects.equals(zones.get(i).type, "Fishing")) {
               zone = zones.get(i);
               break;
            }
         }

         zoneCache.put(this.coordsToHash(x, y), new FishSchoolManager.ZoneData(zone));
      }

      return defaultNumber - ((FishSchoolManager.ZoneData)zoneCache.get(this.coordsToHash(x, y))).getCatchedFishNum();
   }

   private void generateSplashInRadius(int x, int y, float radiusCoeff) {
      float radius = 0.5F * radiusCoeff + 1.0F;
      float sqX = Rand.Next(x - radius, x + radius);
      float sqY = Rand.Next(y - radius, y + radius);
      if (!(this.dist(x, y, sqX, sqY) > radius)) {
         IsoGridSquare sq = IsoCell.getInstance().getGridSquare(sqX, sqY, 0.0);
         if (sq != null && sq.getProperties().has(IsoFlagType.water)) {
            sq.startWaterSplash(false);
         }
      }
   }

   private double dist(float x1, float y1, float x2, float y2) {
      float dx = x2 - x1;
      float dy = y2 - y1;
      return Math.sqrt(dx * dx + dy * dy);
   }

   // pzopt: Config.WORLD_SOUND_FAST. A repeat of a call with the same centre, radius and game minute writes the same
   // keys with the same expiry as the previous one, so it is a no-op: the last few calls are remembered and skipped
   // (the house alarm adds its 600-radius sound every frame for ~49 s, i.e. this (r/3)^2 square walk per frame). The
   // memo is dropped whenever either map is cleared, purged, received from the server or a chum point is added.
   private static final int NOISE_MEMO = 8; // pzopt
   private static final long[] noiseMemo = new long[NOISE_MEMO]; // pzopt: (x, y, radius, minute) packed
   private static int noiseMemoCount; // pzopt
   private static int noiseMemoNext; // pzopt

   private static void pzoptForgetNoise() { // pzopt
      noiseMemoCount = 0; // pzopt
      noiseMemoNext = 0; // pzopt
   }

   public void addSoundNoise(int x, int y, int radius) {
      long memoKey = 0L; // pzopt
      boolean memo = pzopt.Config.WORLD_SOUND_FAST && pzopt.Overrides.enabled() && radius >= 8 && radius < 65536 && x >= 0 && x < 65536 && y >= 0 && y < 65536; // pzopt: packable, and only walks worth it: the game adds ~10k tiny sounds a second which would flush the ring
      if (memo) { // pzopt
         memoKey = ((long)x << 48) | ((long)y << 32) | ((long)radius << 16) | (long)(this.getCurrentGameTimeInMinutes() & 0xFFFF); // pzopt
         for (int n = 0; n < noiseMemoCount; n++) { // pzopt
            if (noiseMemo[n] == memoKey) { // pzopt: identical call this game minute: every put would rewrite the same value
               return; // pzopt
            }
         }
      }

      if (pzopt.Config.WORLD_SOUND_FAST && pzopt.Overrides.enabled()) { // pzopt: the same walk, exact, without the per-square zone scan and sqrt
         this.pzoptWalkNoise(x, y, radius); // pzopt
      } else {
      for (int i = x - radius; i <= x + radius; i++) {
         for (int j = y - radius; j <= y + radius; j++) {
            if (this.dist(x, y, i, j) <= radius && (this.isFishPoint(i, j) || chumPoints.containsKey(this.coordsToHash(i, j)))) {
               noiseFishPointDisabler.put(this.coordsToHash(i, j), this.getCurrentGameTimeInMinutes() + 180);
            }
         }
      }
      } // pzopt

      if (memo) { // pzopt: remember this call
         noiseMemo[noiseMemoNext] = memoKey; // pzopt
         noiseMemoNext = (noiseMemoNext + 1) % NOISE_MEMO; // pzopt
         if (noiseMemoCount < NOISE_MEMO) { // pzopt
            noiseMemoCount++; // pzopt
         }
      }
   }

   private final ArrayList<int[]> pzoptZonesInBox = new ArrayList<>(); // pzopt

   // pzopt: Config.WORLD_SOUND_FAST. Stock tests every square of the (2r+1)² box against all 14 no-fish rectangles, takes a
   // square root for the disc test and probes the chum map; here the rectangles meeting the box are selected once (none,
   // almost always), the disc test is integer, the chum probe only runs when chum points exist, and a missing
   // Fishing.NoFishZones table (stock: every square is a no-fish zone) leaves only the chum points. Same keys, same values.
   private void pzoptWalkNoise(int x, int y, int radius) { // pzopt
      boolean allNoFish = false; // pzopt
      if (this.noFishZones.isEmpty()) { // pzopt
         this.isNoFishZone(x, y); // pzopt: stock's lazy load of the table
         if (this.noFishZones.isEmpty() && LuaManager.getTableObject("Fishing.NoFishZones") == null) { // pzopt
            allNoFish = true; // pzopt
         }
      }
      this.pzoptZonesInBox.clear(); // pzopt
      for (int n = 0; n < this.noFishZones.size(); n++) { // pzopt
         int[] zone = this.noFishZones.get(n); // pzopt
         if (x + radius >= zone[0] && x - radius <= zone[2] && y + radius >= zone[1] && y - radius <= zone[3]) { // pzopt
            this.pzoptZonesInBox.add(zone); // pzopt
         }
      }
      boolean chum = !chumPoints.isEmpty(); // pzopt
      if (allNoFish && !chum) { // pzopt: nothing in the box can be a fish or chum point
         return; // pzopt
      }
      int expiry = this.getCurrentGameTimeInMinutes() + 180; // pzopt: stock reads the clock per hit; it cannot change within the call
      double r2 = (double)radius * radius; // pzopt: exact
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L5) && !chum) { // pzopt: loops=L5, the chunks' fish points instead of every square (same keys and values)
         for (int wy = y - radius >> 3, wy1 = y + radius >> 3; wy <= wy1; wy++) { // pzopt: loops=L5
            for (int wx = x - radius >> 3, wx1 = x + radius >> 3; wx <= wx1; wx++) { // pzopt: loops=L5
               for (long m = this.pzoptFishPoints(wx, wy); m != 0L; m &= m - 1L) { // pzopt: loops=L5
                  int b = Long.numberOfTrailingZeros(m); // pzopt: loops=L5
                  int i = wx * 8 + (b & 7); // pzopt: loops=L5
                  int j = wy * 8 + (b >> 3); // pzopt: loops=L5
                  float fdx = (float)i - (float)x; // pzopt: loops=L5
                  float fdy = (float)j - (float)y; // pzopt: loops=L5
                  if (i >= x - radius && i <= x + radius && j >= y - radius && j <= y + radius // pzopt: loops=L5
                        && !((double)(fdx * fdx + fdy * fdy) > r2) && !this.isNoFishZone(i, j, this.pzoptZonesInBox)) { // pzopt: loops=L5
                     noiseFishPointDisabler.put(this.coordsToHash(i, j), expiry); // pzopt: loops=L5
                  } // pzopt: loops=L5
               } // pzopt: loops=L5
            } // pzopt: loops=L5
         } // pzopt: loops=L5
         return; // pzopt: loops=L5
      } // pzopt: loops=L5
      for (int i = x - radius; i <= x + radius; i++) { // pzopt
         float fdx = (float)i - (float)x; // pzopt: the same float arithmetic as stock's dist()
         float dx2 = fdx * fdx; // pzopt
         for (int j = y - radius; j <= y + radius; j++) { // pzopt
            float fdy = (float)j - (float)y; // pzopt
            if ((double)(dx2 + fdy * fdy) > r2) { // pzopt: sqrt is monotonic and correctly rounded, so sqrt(s) <= r  <=>  s <= r²
               continue; // pzopt
            }
            boolean fish = false; // pzopt
            if (!allNoFish) { // pzopt
               boolean inZone = false; // pzopt
               for (int n = 0; n < this.pzoptZonesInBox.size(); n++) { // pzopt
                  int[] zone = this.pzoptZonesInBox.get(n); // pzopt
                  if (i >= zone[0] && i <= zone[2] && j >= zone[1] && j <= zone[3]) { // pzopt
                     inZone = true; // pzopt
                     break; // pzopt
                  }
               }
               fish = !inZone && this.procedureRandomFloat(i, j, this.seed) > 0.995F; // pzopt
            }
            if (fish || chum && chumPoints.containsKey(this.coordsToHash(i, j))) { // pzopt
               noiseFishPointDisabler.put(this.coordsToHash(i, j), expiry); // pzopt
            }
         }
      }
   }

   public void addChum(int x, int y, int force) {
      int currentTime = this.getCurrentGameTimeInMinutes();
      chumPoints.put(this.coordsToHash(x, y), new FishSchoolManager.ChumData(currentTime + 100, currentTime + 100 + force));
      pzoptForgetNoise(); // pzopt: a new chum point may lie inside a remembered call
   }

   public void catchFish(int x, int y) {
      Zone zone = this.getOrCreateFishingZone(x, y);
      int numberOfFish = Integer.parseInt(zone.getName());
      zone.setName(String.valueOf(numberOfFish + 1));
      zone.setOriginalName(String.valueOf(numberOfFish + 1));
      zone.setLastActionTimestamp(this.getCurrentGameTimeInMinutes());
      if (GameClient.client) {
         zone.sendToServer();
      }

      boolean pzoptMasks = pzopt.LoopAb.on(pzopt.LoopAb.I_B1173); // pzopt: loops=B1173
      if (pzoptMasks && this.noFishZones.isEmpty()) this.isNoFishZone(x - 20, y - 20); // pzopt: loops=B1173

      for (int i = x - 20; i <= x + 20; i++) {
         for (int j = y - 20; j <= y + 20; j++) {
            if (pzoptMasks ? this.pzoptIsFishPoint(i, j) : this.isFishPoint(i, j)) { // pzopt: loops=B1173
               zoneCache.put(this.coordsToHash(i, j), new FishSchoolManager.ZoneData(zone));
            }
         }
      }
   }

   private Zone getOrCreateFishingZone(int x, int y) {
      Zone zone = null;
      tempArrayList.clear();
      ArrayList<Zone> zones = IsoWorld.instance.metaGrid.getZonesAt(x, y, 0, tempArrayList);

      for (int i = 0; i < zones.size(); i++) {
         if (Objects.equals(zones.get(i).type, "Fishing")) {
            zone = zones.get(i);
            break;
         }
      }

      if (zone == null) {
         zone = IsoWorld.instance.registerZone("0", "Fishing", x - 20, y - 20, 0, 40, 40);
         zone.setLastActionTimestamp(this.getCurrentGameTimeInMinutes());
      }

      return zone;
   }

   /** pzopt: loops=B1173, isFishPoint from the chunk's mask; the no-fish zones are walked for the one square in 200 that is a point. */
   private boolean pzoptIsFishPoint(int x, int y) { // pzopt: loops=B1173
      boolean point = (this.pzoptFishPoints(x >> 3, y >> 3) >>> ((x & 7) + ((y & 7) << 3)) & 1L) != 0L && !this.isNoFishZone(x, y); // pzopt: loops=B1173
      if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B1173, point == this.isFishPoint(x, y)); // pzopt: devLoopCheck
      return point; // pzopt: loops=B1173
   } // pzopt: loops=B1173

   public double getFishAbundance(int x, int y) {
      int result = 0;
      boolean pzoptMasks = pzopt.LoopAb.on(pzopt.LoopAb.I_B1173); // pzopt: loops=B1173
      if (pzoptMasks && this.noFishZones.isEmpty()) this.isNoFishZone(x - 6, y - 6); // pzopt: loops=B1173, the stock loop reads the zones from Lua at its first square
      boolean pzoptNoChum = pzoptMasks && chumPoints.isEmpty(); // pzopt: loops=B1173

      for (int i = -6; i <= 6; i++) {
         for (int j = -6; j <= 6; j++) {
            if ((pzoptMasks ? this.pzoptIsFishPoint(x + i, y + j) : this.isFishPoint(x + i, y + j)) && !noiseFishPointDisabler.containsKey(this.coordsToHash(x + i, y + j))) { // pzopt: loops=B1173
               double d = this.dist(x, y, x + i, y + j);
               double r = this.getFishPointRadius(x + i, y + j) + 2.0F;
               if (d <= r) {
                  result += this.getNumberOfFishInPoint(x + i, y + j);
               } else if (d <= r + 1.5) {
                  result = (int)(result + this.getNumberOfFishInPoint(x + i, y + j) * 0.5);
               }
            }

            if (pzoptNoChum) continue; // pzopt: loops=B1173
            FishSchoolManager.ChumData chum = (FishSchoolManager.ChumData)chumPoints.get(this.coordsToHash(x + i, y + j));
            if (chum != null && !noiseFishPointDisabler.containsKey(this.coordsToHash(x + i, y + j))) {
               double d = this.dist(x, y, x + i, y + j);
               if (this.getCurrentGameTimeInMinutes() > chum.maxForceTime) {
                  if (d <= 3.0) {
                     result += 15;
                  } else if (d <= 4.5) {
                     result += 7;
                  }
               } else if (d <= 3.0) {
                  result += 15 * (100 - (chum.maxForceTime - this.getCurrentGameTimeInMinutes())) / 100;
               } else if (d <= 4.5) {
                  result += 7 * (100 - (chum.maxForceTime - this.getCurrentGameTimeInMinutes())) / 100;
               }
            }
         }
      }

      if (result < 0) {
         result = 0;
      }

      return Math.floor(result);
   }

   public double getTrashAbundance(int x, int y) {
      for (int i = -6; i <= 6; i++) {
         for (int j = -6; j <= 6; j++) {
            if (this.isTrashPoint(x + i, y + j) && this.dist(x, y, x + i, y + j) < 4.0F * this.getTrashPointRadius(x + i, y + j) + 2.0F) {
               return this.procedureRandomFloat(x + i, y + j, this.trashSeed + 9601) / 2.0 + 0.05;
            }
         }
      }

      return 0.05;
   }

   public void setFishingData(ByteBufferWriter bb) {
      bb.putInt(this.seed);
      bb.putInt(this.trashSeed);
      bb.putInt(noiseFishPointDisabler.size());
      noiseFishPointDisabler.forEachKey(key -> {
         bb.putLong(key);
         return true;
      });
      bb.putInt(chumPoints.size());
      chumPoints.forEachEntry((key, chumData) -> {
         bb.putLong(key);
         bb.putInt(chumData.maxForceTime);
         return true;
      });
   }

   public void receiveFishingData(ByteBufferReader bb) {
      this.seed = bb.getInt();
      this.trashSeed = bb.getInt();
      noiseFishPointDisabler.clear();
      chumPoints.clear();
      pzoptForgetNoise(); // pzopt
      int size = bb.getInt();

      for (int i = 0; i < size; i++) {
         noiseFishPointDisabler.put(bb.getLong(), 0);
      }

      size = bb.getInt();

      for (int i = 0; i < size; i++) {
         chumPoints.put(bb.getLong(), new FishSchoolManager.ChumData(bb.getInt(), 0));
      }
   }

   public void load() {
      File file = new File(ZomboidFileSystem.instance.getFileNameInCurrentSave("fishingData.bin"));

      try (
         FileInputStream fis = new FileInputStream(file);
         BufferedInputStream bis = new BufferedInputStream(fis);
      ) {
         synchronized (SliceY.SliceBufferLock) {
            ByteBuffer bb = SliceY.SliceBuffer;
            bb.clear();
            int numBytes = bis.read(bb.array());
            bb.limit(numBytes);
            this.seed = bb.getInt();
            this.trashSeed = bb.getInt();
            int size = bb.getInt();

            for (int i = 0; i < size; i++) {
               chumPoints.put(bb.getLong(), new FishSchoolManager.ChumData(bb.getInt(), bb.getInt()));
            }
         }
      } catch (FileNotFoundException var15) {
      } catch (Throwable t) {
         ExceptionLogger.logException(t);
      }
   }

   public void save() {
      if (!Core.getInstance().isNoSave()) {
         File file = new File(ZomboidFileSystem.instance.getFileNameInCurrentSave("fishingData.bin"));

         try (
            FileOutputStream fos = new FileOutputStream(file);
            BufferedOutputStream bos = new BufferedOutputStream(fos);
         ) {
            synchronized (SliceY.SliceBufferLock) {
               ByteBuffer bb = SliceY.SliceBuffer;
               bb.clear();
               bb.putInt(this.seed);
               bb.putInt(this.trashSeed);
               bb.putInt(chumPoints.size());
               chumPoints.forEachEntry((key, chumData) -> {
                  bb.putLong(key);
                  bb.putInt(chumData.maxForceTime);
                  bb.putInt(chumData.endTime);
                  return true;
               });
               bos.write(bb.array(), 0, bb.position());
            }
         } catch (Throwable t) {
            ExceptionLogger.logException(t);
         }
      }
   }

   private void drawDebugFishingZones(int x, int y) {
      long coordsHash = this.coordsToHash(x, y);
      if (this.isFishPoint(x, y)) {
         if (this.getNumberOfFishInPoint(x, y) > 0 && !noiseFishPointDisabler.containsKey(coordsHash)) {
            LineDrawer.DrawIsoCircle(x, y, 0.0F, this.getFishPointRadius(x, y) + 1.0F, 16, 1.0F, 0.0F, 0.0F, 1.0F);
         } else {
            LineDrawer.DrawIsoCircle(x, y, 0.0F, this.getFishPointRadius(x, y) + 1.0F, 16, 1.0F, 0.6F, 0.0F, 0.6F);
         }
      }

      if (chumPoints.get(coordsHash) != null) {
         if (noiseFishPointDisabler.containsKey(coordsHash)) {
            LineDrawer.DrawIsoCircle(x, y, 0.0F, 1.6F, 16, 1.0F, 1.0F, 0.0F, 0.6F);
         } else {
            LineDrawer.DrawIsoCircle(x, y, 0.0F, 1.6F, 16, 0.4F, 0.25F, 0.15F, 1.0F);
         }
      }
   }

   public static class ChumData {
      public int maxForceTime;
      public int endTime;

      public ChumData(int maxForceTime, int endTime) {
         this.maxForceTime = maxForceTime;
         this.endTime = endTime;
      }
   }

   public static class ZoneData {
      public Zone zone;

      public ZoneData(Zone zone) {
         this.zone = zone;
      }

      public int getCatchedFishNum() {
         return this.zone == null ? 0 : PZMath.tryParseInt(this.zone.getName(), 0);
      }
   }
}
