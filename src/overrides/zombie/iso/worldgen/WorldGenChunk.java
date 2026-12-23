package zombie.iso.worldgen;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import se.krka.kahlua.vm.KahluaTable;
import zombie.ZomboidFileSystem;
import zombie.Lua.LuaManager;
import zombie.core.logger.ExceptionLogger;
import zombie.debug.DebugType;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMetaCell;
import zombie.iso.IsoMetaChunk;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.enums.ChunkGenerationStatus;
import zombie.iso.objects.IsoTree;
import zombie.iso.worldgen.biomes.Biome;
import zombie.iso.worldgen.biomes.BiomeNoise; // pzopt
import zombie.iso.worldgen.biomes.BiomeRegistry;
import zombie.iso.worldgen.biomes.Feature;
import zombie.iso.worldgen.biomes.FeatureType;
import zombie.iso.worldgen.biomes.IBiome;
import zombie.iso.worldgen.biomes.TileGroup;
import zombie.iso.worldgen.biomes.BiomeType.Bush;
import zombie.iso.worldgen.biomes.BiomeType.Hygrometry;
import zombie.iso.worldgen.biomes.BiomeType.Landscape;
import zombie.iso.worldgen.biomes.BiomeType.OreLevel;
import zombie.iso.worldgen.biomes.BiomeType.Plant;
import zombie.iso.worldgen.biomes.BiomeType.Temperature;
import zombie.iso.worldgen.blending.BlendDirection;
import zombie.iso.worldgen.enums.TileReplacement;
import zombie.iso.worldgen.enums.TileReplacementRetValue;
import zombie.iso.worldgen.maps.BiomeMap;
import zombie.iso.worldgen.maps.BiomeMapEntry;
import zombie.iso.worldgen.maps.BiomeMap.Type;
import zombie.iso.worldgen.roads.Road;
import zombie.iso.worldgen.roads.RoadConfig;
import zombie.iso.worldgen.roads.RoadGenerator;
import zombie.iso.worldgen.utils.ChunkCoord;
import zombie.iso.worldgen.utils.SquareCoord;
import zombie.iso.worldgen.veins.OreVein;
import zombie.iso.worldgen.veins.Veins;
import zombie.iso.worldgen.zones.WorldGenZone;
import zombie.randomizedWorld.RandomizedWorldBase;
import zombie.util.list.PZArrayList;

public class WorldGenChunk {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.worldgen.WorldGenChunk"); // pzopt
   }

   private boolean pzoptStock; // pzopt: devGenCheck, true while the dual check regenerates a block the stock way (every gen key ignored)
   private final WorldGenSimplexGenerator simplex;
   private final WorldGenTile wgTile;
   private final RandomizedWorldBase randomizedWorldBase;
   private final Map<String, Biome> biomes;
   private final Map<String, Biome> biomesMap;
   private final long seed;
   private final Map<Landscape, List<Double>> landscape;
   private final Map<Plant, List<Double>> plant;
   private final Map<Bush, List<Double>> bush;
   private final Map<Temperature, List<Double>> temperature;
   private final Map<Hygrometry, List<Double>> hygrometry;
   private final Map<OreLevel, List<Double>> oreLevel;
   private final List<StaticModule> staticModules;
   private final Veins veins;
   private final Map<String, Double> priorities;
   private final Map<String, RoadConfig> roadsConfig;
   private final List<RoadGenerator> roadGenerators;

   public WorldGenChunk(long seed) {
      this.seed = seed;
      this.simplex = new WorldGenSimplexGenerator(seed);
      this.wgTile = new WorldGenTile();
      this.randomizedWorldBase = new RandomizedWorldBase();
      this.runLuaOverride();
      KahluaTable worldgenTable = (KahluaTable)LuaManager.env.rawget("worldgen");
      String biomes = worldgenTable.rawget("biomes_override") == null ? "biomes" : "biomes_override";
      WorldGenReader wgReader = new WorldGenReader();
      this.biomes = wgReader.loadBiomes(worldgenTable, biomes)
         .entrySet()
         .stream()
         .filter(e -> ((Biome)e.getValue()).generate())
         .collect(Collectors.toMap(Entry::getKey, Entry::getValue));
      this.biomesMap = wgReader.loadBiomes(worldgenTable, "biomes_map")
         .entrySet()
         .stream()
         .filter(e -> ((Biome)e.getValue()).generate())
         .collect(Collectors.toMap(Entry::getKey, Entry::getValue));
      String selection = worldgenTable.rawget("selection_override") == null ? "selection" : "selection_override";
      this.landscape = wgReader.loadSelection(Landscape.NONE, worldgenTable, selection);
      this.plant = wgReader.loadSelection(Plant.NONE, worldgenTable, selection);
      this.bush = wgReader.loadSelection(Bush.NONE, worldgenTable, selection);
      this.temperature = wgReader.loadSelection(Temperature.NONE, worldgenTable, selection);
      this.hygrometry = wgReader.loadSelection(Hygrometry.NONE, worldgenTable, selection);
      this.oreLevel = wgReader.loadSelection(OreLevel.NONE, worldgenTable, selection);
      this.staticModules = wgReader.loadStaticModules(worldgenTable, "static_modules");
      this.veins = new Veins(wgReader.loadVeinsConfig(worldgenTable, "veins"));
      this.priorities = wgReader.loadPriorities(worldgenTable, "priorities");
      this.roadsConfig = wgReader.loadRoadConfig(worldgenTable, "roads");
      this.roadGenerators = new ArrayList<>();
      int offset = 1000;

      for (RoadConfig roadConfig : this.roadsConfig.values()) {
         this.roadGenerators.add(new RoadGenerator(this.seed, roadConfig, offset));
         offset += 1000;
      }
   }

   public WorldGenSimplexGenerator pzoptSimplex() { // pzopt: genNoiseGpu reads the generator's parameters
      return this.simplex; // pzopt
   } // pzopt

   public List<RoadGenerator> getRoadGenerators() {
      return this.roadGenerators;
   }

   private void runLuaOverride() {
      String[] worldNames = IsoWorld.instance.getMap().split(";");

      for (String name : worldNames) {
         String filename = ZomboidFileSystem.instance.getString("media/maps/" + name + "/WorldGenOverride.lua");
         File fo = new File(filename);
         if (fo.exists()) {
            LuaManager.RunLua(filename);
         }
      }
   }

   public void generateChunks(ChunksCache chunks) {
      EnumMap<FeatureType, String[]> toBeDone = new EnumMap<>(FeatureType.class);

      for (FeatureType featureType : FeatureType.values()) {
         toBeDone.put(featureType, new String[256]);
      }

      for (int x = chunks.getMinChunkX(); x < chunks.getMinChunkX() + 2; x++) {
         for (int y = chunks.getMinChunkY(); y < chunks.getMinChunkY() + 2; y++) {
            IsoChunk ch = (IsoChunk)chunks.get(new ChunkCoord(x, y));
            if (ch.hasEmptySquaresOnLevelZero()) {
               IsoWorld.instance.getWgChunk().genRandomChunk(IsoWorld.instance.currentCell, chunks, ch, toBeDone);
            } else {
               IsoWorld.instance.getWgChunk().genMapChunk(IsoWorld.instance.currentCell, chunks, ch, toBeDone);
               IsoWorld.instance.getWgChunk().cleanChunk(ch, "Sand", "vegetation_groundcover_01");
               IsoWorld.instance.getWgChunk().cleanChunk(ch, "Road_*", "vegetation_groundcover_01");
            }
         }
      }
   }

   // pzopt: genSkipLater / devGenCensus / devGenCheck (mc-gen, 2026-12-05). generateChunks as stock, plus: with a
   // target chunk it stops after the target (stock order (0,0) (0,1) (1,0) (1,1); a chunk's generation reads the later
   // chunks only in their loaded state and writes pending features only forward, so the chunks after the target never
   // change it, and LoadBrandNew throws them away); stock=true runs every gen key off (the dual check's reference);
   // the census times each chunk by kind.
   public void pzoptGenerateChunks(ChunksCache chunks, IsoChunk target, boolean stock) { // pzopt
      boolean prevStock = this.pzoptStock; // pzopt
      this.pzoptStock = stock; // pzopt
      boolean census = pzopt.GenCensus.ON; // pzopt
      try { // pzopt
         EnumMap<FeatureType, String[]> toBeDone = new EnumMap<>(FeatureType.class); // pzopt
         for (FeatureType featureType : FeatureType.values()) { // pzopt
            toBeDone.put(featureType, new String[256]); // pzopt
         } // pzopt
         for (int x = chunks.getMinChunkX(); x < chunks.getMinChunkX() + 2; x++) { // pzopt
            for (int y = chunks.getMinChunkY(); y < chunks.getMinChunkY() + 2; y++) { // pzopt
               IsoChunk ch = (IsoChunk)chunks.get(new ChunkCoord(x, y)); // pzopt
               long t0 = census ? System.nanoTime() : 0L; // pzopt
               long t1 = 0L; // pzopt
               boolean random = ch.hasEmptySquaresOnLevelZero(); // pzopt
               if (random) { // pzopt
                  IsoWorld.instance.getWgChunk().genRandomChunk(IsoWorld.instance.currentCell, chunks, ch, toBeDone); // pzopt
               } else { // pzopt
                  IsoWorld.instance.getWgChunk().genMapChunk(IsoWorld.instance.currentCell, chunks, ch, toBeDone); // pzopt
                  t1 = census ? System.nanoTime() : 0L; // pzopt
                  IsoWorld.instance.getWgChunk().cleanChunk(ch, "Sand", "vegetation_groundcover_01"); // pzopt
                  IsoWorld.instance.getWgChunk().cleanChunk(ch, "Road_*", "vegetation_groundcover_01"); // pzopt
               } // pzopt
               if (census) { // pzopt
                  long t2 = System.nanoTime(); // pzopt
                  pzopt.GenCensus.genChunk(random, t2 - t0, random ? 0L : t2 - t1); // pzopt
               } // pzopt
               if (target != null && !stock && ch == target) { // pzopt: genSkipLater, the chunks after the target are discarded by LoadBrandNew
                  return; // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } finally { // pzopt
         this.pzoptStock = prevStock; // pzopt
      } // pzopt
   } // pzopt

   private void genRandomChunk(IsoCell cell, ChunksCache chunks, IsoChunk ch, EnumMap<FeatureType, String[]> toBeDone) {
      ch.setMinMaxLevel(0, 0);
      ch.setBlendingDoneFull(true);
      ch.setBlendingDonePartial(false);
      ch.setAttachmentsDoneFull(false);

      for (int i = 0; i < 5; i++) {
         ch.setAttachmentsState(i, false);
      }

      ch.addModded(ChunkGenerationStatus.WORLDGEN);
      Set<Road> roads = new HashSet<>();

      for (RoadGenerator generator : this.roadGenerators) {
         roads = generator.getRoads(ch.wx, ch.wy);
      }

      roads.stream().forEach(k -> DebugType.WorldGen.debugln(String.format("Generating road %s", k)));
      int minTileX = ch.wx * 8;
      int minTileY = ch.wy * 8;
      int maxTileX = (ch.wx + 1) * 8;
      int maxTileY = (ch.wy + 1) * 8;

      try {
         for (int x = minTileX; x < maxTileX; x++) {
            for (int y = minTileY; y < maxTileY; y++) {
               this.genRandomSquare(cell, chunks, ch, x, minTileX, y, minTileY, roads, toBeDone);
            }
         }
      } catch (Exception ex) {
         DebugType.WorldGen.error("Failed to load chunk, blocking out area");
         ExceptionLogger.logException(ex);

         for (int x = minTileX; x < maxTileX; x++) {
            for (int y = minTileY; y < maxTileY; y++) {
               for (int z = 0; z < ch.maxLevel + 1; z++) {
                  ch.setSquare(x - minTileX, y - minTileY, z, null);
               }
            }
         }
      }
   }

   /** pzopt: loops=D13, the first module over the square (the rest of the list is never asked) as a list of one, or an empty list. */
   private List<StaticModule> pzoptModuleAt(int x, int y) { // pzopt: loops=D13
      List<StaticModule> modules = this.staticModules; // pzopt: loops=D13
      StaticModule found = null; // pzopt: loops=D13
      for (int i = 0, n = modules.size(); i < n && found == null; i++) { // pzopt: loops=D13
         StaticModule m = modules.get(i); // pzopt: loops=D13
         if (x >= m.xmin() && x <= m.xmax() && y >= m.ymin() && y <= m.ymax()) found = m; // pzopt: loops=D13
      } // pzopt: loops=D13
      if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_D13, found == modules.stream().filter(m -> x >= m.xmin() && x <= m.xmax() && y >= m.ymin() && y <= m.ymax()).findFirst().orElse(null)); // pzopt: loops=D13
      return found == null ? List.of() : List.of(found); // pzopt: loops=D13
   } // pzopt: loops=D13

   private void genRandomSquare(
      IsoCell cell, ChunksCache chunks, IsoChunk ch, int x, int minTileX, int y, int minTileY, Set<Road> roads, EnumMap<FeatureType, String[]> toBeDone
   ) {
      int z = 0;
      int tileX = x - minTileX;
      int tileY = y - minTileY;
      int ccTileX = x - chunks.getMinTileX();
      int ccTileY = y - chunks.getMinTileY();
      int tileZ = 0;
      IsoGridSquare square = ch.getGridSquare(tileX, tileY, 0);
      if (square != null && !square.getObjects().isEmpty()) {
         ch.setBlendingDoneFull(false);
         ch.setBlendingDonePartial(true);
         ch.setModifDepth(BlendDirection.NORTH, Math.min(tileY, ch.getModifDepth(BlendDirection.NORTH)));
         ch.setModifDepth(BlendDirection.SOUTH, Math.max(tileY, ch.getModifDepth(BlendDirection.SOUTH)));
         ch.setModifDepth(BlendDirection.WEST, Math.min(tileX, ch.getModifDepth(BlendDirection.WEST)));
         ch.setModifDepth(BlendDirection.EAST, Math.max(tileX, ch.getModifDepth(BlendDirection.EAST)));
      } else {
         if (square == null) {
            square = IsoGridSquare.getNew(cell, null, x, y, 0);
            ch.setSquare(tileX, tileY, 0, square);
         }

         square.setRoomID(-1L);
         square.ResetIsoWorldRegion();
         List<StaticModule> tmpStaticModules = pzopt.LoopAb.on(pzopt.LoopAb.I_D13) ? this.pzoptModuleAt(x, y) : this.staticModules // pzopt: loops=D13
            .stream()
            .filter(smx -> x >= smx.xmin() && x <= smx.xmax() && y >= smx.ymin() && y <= smx.ymax())
            .collect(Collectors.toList());
         Random rnd = WorldGenParams.INSTANCE.getRandom(ch.wx * 8 + x, ch.wy * 8 + y);
         if (tmpStaticModules.isEmpty()) {
            boolean placedRoad = false;
            Random rndRoad = WorldGenParams.INSTANCE.getRandom(ch.wx * 8 + x, ch.wy * 8 + y);

            for (Road road : roads) {
               if (x >= Math.min(road.getA().x, road.getB().x)
                  && x <= Math.max(road.getA().x, road.getB().x)
                  && y >= Math.min(road.getA().y, road.getB().y)
                  && y <= Math.max(road.getA().y, road.getB().y)
                  && rndRoad.nextDouble() < road.getProbability()) {
                  this.placeRoad(road, cell, square, x, y, 0, ccTileX, ccTileY, 0, toBeDone, rndRoad);
                  placedRoad = true;
               }
            }

            if (!placedRoad) {
               this.genRandomTiles(cell, chunks, ch, x, y, this.getBiome(x, y), toBeDone, ccTileY, ccTileX, square, 0, rnd, 0);
            }
         } else {
            StaticModule sm = tmpStaticModules.get(0);
            if (sm.biome() != null) {
               this.genRandomTiles(cell, chunks, ch, x, y, sm.biome(), toBeDone, ccTileY, ccTileX, square, 0, rnd, 0);
            } else {
               if (sm.prefab() == null) {
                  throw new RuntimeException("Need at least one of 'biome' or 'prefab' in WorldGenOverride.lua/worlgen.static_modules");
               }

               IBiome biome = this.getBiome(x, y);
               PrefabStructure prefab = sm.prefab();
               this.applyPrefab(
                  prefab, biome, cell, chunks, ch, square, x, y, 0, ccTileX, ccTileY, 0, toBeDone, sm.xmin(), sm.xmax(), sm.ymin(), sm.ymax(), rnd
               );
            }
         }
      }
   }

   private void genRandomTiles(
      IsoCell cell,
      ChunksCache chunks,
      IsoChunk ch,
      int x,
      int y,
      IBiome biome,
      EnumMap<FeatureType, String[]> toBeDone,
      int ccTileY,
      int ccTileX,
      IsoGridSquare square,
      int z,
      Random rnd,
      int tileZ
   ) {
      Map<FeatureType, IBiome> subBiomes = new HashMap<>();
      this.doPending(cell, ch, x, y, toBeDone, ccTileY, ccTileX, square, biome, biome, subBiomes, z, rnd);

      for (FeatureType type : pzoptTypes()) { // pzopt: loops=D14
         biome = !subBiomes.isEmpty() && subBiomes.get(type) != null ? subBiomes.get(type) : biome;
         TileReplacementRetValue retval = this.applyBiome(biome, type, cell, chunks, ch, square, x, y, z, ccTileX, ccTileY, tileZ, toBeDone, rnd);
         if (retval.retval() == TileReplacement.PENDING) {
            this.doPending(cell, ch, x, y, toBeDone, ccTileY, ccTileX, square, biome, biome, subBiomes, z, rnd);
            biome = !subBiomes.isEmpty() && subBiomes.get(type) != null ? subBiomes.get(type) : biome;
            retval = this.applyBiome(biome, type, cell, chunks, ch, square, x, y, z, ccTileX, ccTileY, tileZ, toBeDone, rnd);
         }
      }

      this.applyOreVeins(cell, square, x, y, z, ccTileX, ccTileY, tileZ, toBeDone, rnd);
   }

   private void genMapChunk(IsoCell cell, ChunksCache chunks, IsoChunk ch, EnumMap<FeatureType, String[]> toBeDone) {
      BiomeMap map = IsoWorld.instance.getBiomeMap();
      int[] biomes = map.getZones(ch.wx, ch.wy, Type.BIOME);
      if (biomes != null) {
         int minTileX = ch.wx * 8;
         int minTileY = ch.wy * 8;
         int maxTileX = (ch.wx + 1) * 8;
         int maxTileY = (ch.wy + 1) * 8;

         for (int x = minTileX; x < maxTileX; x++) {
            for (int y = minTileY; y < maxTileY; y++) {
               this.genMapSquare(cell, chunks, ch, x, minTileX, y, minTileY, map, biomes, toBeDone);
            }
         }
      }
   }

   private void genMapSquare(
      IsoCell cell,
      ChunksCache chunks,
      IsoChunk ch,
      int x,
      int minTileX,
      int y,
      int minTileY,
      BiomeMap map,
      int[] biomes,
      EnumMap<FeatureType, String[]> toBeDone
   ) {
      int z = 0;
      int tileX = x - minTileX;
      int tileY = y - minTileY;
      int ccTileX = x - chunks.getMinTileX();
      int ccTileY = y - chunks.getMinTileY();
      int tileZ = 0;
      this.replaceSquare(cell, chunks, ch, x, minTileX, y, minTileY, map, biomes);
      WorldGenZone worldgenZone = this.getWorldGenZoneAt(x, y, 0);
      boolean rocks = true;
      if (worldgenZone != null) {
         rocks = worldgenZone.getRocks();
      }

      IsoGridSquare square = ch.getGridSquare(tileX, tileY, 0);
      if (square != null) {
         IsoObject floor = square.getFloor();
         if (floor != null) {
            BiomeMapEntry lookup = map.getEntry(biomes[tileY * 8 + tileX]);
            if (lookup != null) {
               if (Objects.equals(lookup.biome(), "$random")) {
                  IsoWorld.instance.getAttachmentsHandler().resetAttachments(ch);
                  square.discard();
                  square = IsoGridSquare.getNew(cell, null, x, y, 0);
                  ch.setSquare(tileX, tileY, 0, square);
                  this.genRandomSquare(cell, chunks, ch, x, minTileX, y, minTileY, new HashSet<>(), toBeDone);
               } else {
                  Random rnd = WorldGenParams.INSTANCE.getRandom(ch.wx * 8 + x, ch.wy * 8 + y);
                  Map<FeatureType, IBiome> subBiomes = new HashMap<>();
                  IBiome lookupBiome = this.getMapBiome(x, y, lookup.biome());
                  IBiome lookupOre = this.getMapBiome(x, y, lookup.ore());
                  this.doPending(cell, ch, x, y, toBeDone, ccTileY, ccTileX, square, lookupBiome, lookupOre, subBiomes, 0, rnd);
                  String floorName = floor.getSprite().getName();
                  Map<FeatureType, IsoObject> currentTiles = pzoptTiles(square); // pzopt: loops=D14

                  for (FeatureType type : pzoptTypes()) { // pzopt: loops=D14
                     if (currentTiles.get(type) != null && currentTiles.get(type).sprite != null) {
                        IBiome biome = !subBiomes.isEmpty() && subBiomes.get(type) != null ? subBiomes.get(type) : this.getMapBiome(x, y, lookup.biome());
                        if (biome == null) {
                           return;
                        }

                        if (!this.isProtected(biome.protectedList(), currentTiles.get(type).sprite.name)) {
                           if (!WorldGenUtils.INSTANCE.canPlace((List)biome.placements().get(type), floorName)) {
                              square.DeleteTileObject(currentTiles.get(type));
                           } else {
                              TileReplacementRetValue retval = this.applyBiome(
                                 biome, type, cell, chunks, ch, square, x, y, 0, ccTileX, ccTileY, 0, toBeDone, rnd
                              );
                              if (retval.retval() == TileReplacement.PENDING) {
                                 this.doPending(cell, ch, x, y, toBeDone, ccTileY, ccTileX, square, lookupBiome, lookupOre, subBiomes, 0, rnd);
                                 biome = !subBiomes.isEmpty() && subBiomes.get(type) != null ? subBiomes.get(type) : this.getMapBiome(x, y, lookup.biome());
                                 retval = this.applyBiome(biome, type, cell, chunks, ch, square, x, y, 0, ccTileX, ccTileY, 0, toBeDone, rnd);
                              }

                              if (retval.retval() == TileReplacement.SUCCESS) {
                                 for (int i = 1; i < square.getObjects().size(); i++) {
                                    IsoObject obj = (IsoObject)square.getObjects().get(i);
                                    if (obj.sprite != retval.placed() && (obj instanceof IsoTree || obj.isBush() || obj.isGrassLike())) {
                                       square.DeleteTileObject(obj);
                                    }
                                 }
                              }

                              if (retval.retval() == TileReplacement.DELETE) {
                                 for (int i = 1; i < square.getObjects().size(); i++) {
                                    IsoObject obj = (IsoObject)square.getObjects().get(i);
                                    if (obj instanceof IsoTree || obj.isBush() || obj.isOres() || obj.isGrassLike()) {
                                       square.DeleteTileObject(obj);
                                    }
                                 }
                              }
                           }
                        }
                     }
                  }

                  List<IsoObject> grasses = square.getGrassLike();
                  if (square.getObjects().size() - grasses.size() == 1) {
                     IBiome biome = !subBiomes.isEmpty() && subBiomes.get(FeatureType.ORE) != null
                        ? subBiomes.get(FeatureType.ORE)
                        : this.getMapBiome(x, y, lookup.ore());
                     if (biome == null) {
                        return;
                     }

                     if (!WorldGenUtils.INSTANCE.canPlace((List)biome.placements().get(FeatureType.ORE), floorName)) {
                        return;
                     }

                     if (rocks) {
                        TileReplacementRetValue retval = this.applyBiome(
                           biome, FeatureType.ORE, cell, chunks, ch, square, x, y, 0, ccTileX, ccTileY, 0, toBeDone, rnd
                        );
                        if (retval.retval() == TileReplacement.PENDING) {
                           this.doPending(cell, ch, x, y, toBeDone, ccTileY, ccTileX, square, lookupBiome, lookupOre, subBiomes, 0, rnd);
                           biome = !subBiomes.isEmpty() && subBiomes.get(FeatureType.ORE) != null
                              ? subBiomes.get(FeatureType.ORE)
                              : this.getMapBiome(x, y, lookup.biome());
                           retval = this.applyBiome(biome, FeatureType.ORE, cell, chunks, ch, square, x, y, 0, ccTileX, ccTileY, 0, toBeDone, rnd);
                        }

                        if (retval.retval() == TileReplacement.SUCCESS) {
                           for (int i = 0; i < grasses.size(); i++) {
                              square.DeleteTileObject(grasses.get(i));
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static final FeatureType[] PZOPT_TYPES = FeatureType.values(); // pzopt: loops=D14, read only

   private static FeatureType[] pzoptTypes() { // pzopt: loops=D14
      return pzopt.LoopAb.on(pzopt.LoopAb.I_D14) ? PZOPT_TYPES : FeatureType.values(); // pzopt: loops=D14
   } // pzopt: loops=D14

   /** pzopt: loops=D14, the square's tree, bush and plant. */
   private static Map<FeatureType, IsoObject> pzoptTiles(IsoGridSquare square) { // pzopt: loops=D14
      Map<FeatureType, IsoObject> currentTiles = pzopt.LoopAb.on(pzopt.LoopAb.I_D14) ? new EnumMap<>(FeatureType.class) : new HashMap<>(); // pzopt: loops=D14
      currentTiles.put(FeatureType.TREE, square.getTree()); // pzopt: loops=D14
      currentTiles.put(FeatureType.BUSH, square.getBush()); // pzopt: loops=D14
      currentTiles.put(FeatureType.PLANT, square.getGrass()); // pzopt: loops=D14
      return currentTiles; // pzopt: loops=D14
   } // pzopt: loops=D14

   /** pzopt: loops=D14, the features' probabilities added up from the first to the last. */
   private static float pzoptSum(List<Feature> features) { // pzopt: loops=D14
      if (!pzopt.LoopAb.on(pzopt.LoopAb.I_D14)) return features.stream().reduce(0.0F, (subtotal, featurex) -> subtotal + featurex.probability().getValue(), Float::sum); // pzopt: loops=D14
      float sum = 0.0F; // pzopt: loops=D14
      for (int i = 0, n = features.size(); i < n; i++) sum = sum + features.get(i).probability().getValue(); // pzopt: loops=D14
      return sum; // pzopt: loops=D14
   } // pzopt: loops=D14

   private void doPending(
      IsoCell cell,
      IsoChunk ch,
      int x,
      int y,
      EnumMap<FeatureType, String[]> toBeDone,
      int ccTileY,
      int ccTileX,
      IsoGridSquare square,
      IBiome lookupBiome,
      IBiome lookupOre,
      Map<FeatureType, IBiome> subBiomes,
      int z,
      Random rnd
   ) {
      label77:
      for (FeatureType featureType : pzoptTypes()) { // pzopt: loops=D14
         String tile = toBeDone.get(featureType)[ccTileY * 16 + ccTileX];
         if (tile != null && !tile.equals("$any")) {
            Map<FeatureType, IsoObject> currentTiles = pzopt.LoopAb.on(pzopt.LoopAb.I_D14) && tile.equals("$subbiome") ? null : pzoptTiles(square); // pzopt: loops=D14, a sub-biome looks at no tile
            switch (tile) {
               case "$subbiome":
                  Random rnd2 = WorldGenParams.INSTANCE.getRandom(ch.wx * 8 + x, ch.wy * 8 + y);
                  Map<FeatureType, Map<FeatureType, List<IBiome>>> tmpBiomes;
                  if (featureType != FeatureType.ORE && lookupBiome != null) {
                     tmpBiomes = lookupBiome.subBiomes();
                  } else if (featureType == FeatureType.ORE && lookupOre != null) {
                     tmpBiomes = lookupOre.subBiomes();
                  } else {
                     tmpBiomes = null;
                  }

                  if (tmpBiomes != null && !tmpBiomes.isEmpty()) {
                     for (FeatureType subType : pzoptTypes()) { // pzopt: loops=D14
                        if (tmpBiomes.get(subType) != null) {
                           subBiomes.put(subType, tmpBiomes.get(subType).get(featureType).get(rnd2.nextInt(0, tmpBiomes.size())));
                           continue label77;
                        }
                     }
                  }
                  break;
               case "$no_tree":
                  square.DeleteTileObject(currentTiles.get(FeatureType.TREE));
                  break;
               case "$no_bush":
                  square.DeleteTileObject(currentTiles.get(FeatureType.BUSH));
                  break;
               case "$no_grass":
                  square.DeleteTileObject(currentTiles.get(FeatureType.PLANT));
                  break;
               default:
                  square.DeleteTileObject(currentTiles.get(FeatureType.TREE));
                  square.DeleteTileObject(currentTiles.get(FeatureType.BUSH));
                  square.DeleteTileObject(currentTiles.get(FeatureType.PLANT));
                  this.wgTile.applyTile(tile, square, cell, x, y, z, rnd);
            }
         } else {
            toBeDone.get(featureType)[ccTileY * 16 + ccTileX] = null;
         }
      }
   }

   public void replaceTiles(IsoCell cell, ChunksCache chunks, IsoChunk ch, int chunkX, int chunkY) {
      IsoMetaGrid metaGrid = IsoWorld.instance.getMetaGrid();
      IsoMetaChunk metaChunk = metaGrid.getChunkData(chunkX, chunkY);
      BiomeMap map = IsoWorld.instance.getBiomeMap();
      int minTileX = chunkX * 8;
      int minTileY = chunkY * 8;
      int maxTileX = (chunkX + 1) * 8;
      int maxTileY = (chunkY + 1) * 8;
      int[] biomes = map.getZones(ch.wx, ch.wy, Type.BIOME);
      if (biomes != null) {
         for (int x = minTileX; x < maxTileX; x++) {
            for (int y = minTileY; y < maxTileY; y++) {
               this.replaceSquare(cell, chunks, ch, x, minTileX, y, minTileY, map, biomes);
            }
         }
      }
   }

   private void replaceSquare(IsoCell cell, ChunksCache chunks, IsoChunk ch, int x, int minTileX, int y, int minTileY, BiomeMap map, int[] biomes) {
      int z = 0;
      int tileX = x - minTileX;
      int tileY = y - minTileY;
      int ccTileX = x - chunks.getMinTileX();
      int ccTileY = y - chunks.getMinTileY();
      int tileZ = 0;
      BiomeMapEntry lookup = map.getEntry(biomes[tileY * 8 + tileX]);
      if (lookup != null) {
         IBiome biome = this.getMapBiome(x, y, lookup.biome());
         if (biome != null) {
            Map<String, List<Feature>> replacements = biome.getReplacements();
            if (replacements != null && !replacements.isEmpty()) {
               IsoGridSquare square = ch.getGridSquare(tileX, tileY, 0);
               if (square != null) {
                  Random rnd = WorldGenParams.INSTANCE.getRandom(ch.wx * 8 + x, ch.wy * 8 + y);
                  PZArrayList<IsoObject> objects = square.getObjects();

                  for (int i = 0; i < objects.size(); i++) {
                     IsoObject object = objects.get(i);
                     if (replacements.containsKey(object.getSprite().getName())) {
                        List<Feature> features = replacements.get(object.getSprite().getName());
                        float prefilterProba = pzoptSum(features); // pzopt: loops=D14
                        Feature feature = this.wgTile.findFeature(features, prefilterProba, prefilterProba, rnd);
                        if (feature != null && feature.probability().getValue() != 0.0) {
                           square.DeleteTileObject(object);
                           List<TileGroup> tileGroups = feature.tileGroups();
                           TileGroup tileGroup = tileGroups.get(rnd.nextInt(tileGroups.size()));
                           String tile = (String)tileGroup.tiles().get(0);
                           this.wgTile.applyTile(tile, square, cell, x, y, 0, rnd);
                           IsoWorld.instance.getAttachmentsHandler().resetAttachments(ch);
                           ch.setAttachmentsPartial(new SquareCoord(x, y, 0));
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private WorldGenZone getWorldGenZoneAt(int squareX, int squareY, int squareZ) {
      IsoMetaCell metaCell = IsoWorld.instance.metaGrid.getCellData(squareX / 256, squareY / 256);
      if (metaCell != null && metaCell.worldGenZones != null) {
         ArrayList<WorldGenZone> zones = metaCell.worldGenZones;

         for (int i = 0; i < zones.size(); i++) {
            WorldGenZone zone = zones.get(i);
            if (zone.contains(squareX, squareY, squareZ)) {
               return zone;
            }
         }

         return null;
      } else {
         return null;
      }
   }

   private void placeRoad(
      Road road, IsoCell cell, IsoGridSquare square, int x, int y, int z, int tileX, int tileY, int tileZ, EnumMap<FeatureType, String[]> done, Random rnd
   ) {
      this.wgTile.setTile(road, square, cell, x, y, z, tileX, tileY, tileZ, done, rnd);
   }

   private TileReplacementRetValue applyBiome(
      IBiome biome,
      FeatureType type,
      IsoCell cell,
      ChunksCache chunks,
      IsoChunk ch,
      IsoGridSquare square,
      int x,
      int y,
      int z,
      int tileX,
      int tileY,
      int tileZ,
      EnumMap<FeatureType, String[]> done,
      Random rnd
   ) {
      TileReplacementRetValue retval = this.wgTile.setTiles(biome, type, square, chunks, ch, cell, x, y, z, tileX, tileY, tileZ, done, rnd);
      if (retval.retval() == TileReplacement.SUCCESS) {
         square.FixStackableObjects();
         this.generateZombies(biome.zombies(), square, rnd);
      }

      return retval;
   }

   /** pzopt: loops=B1404, the veins of the 21 x 21 cells around a cell in the game's order, and those of them that can reach one chunk. */
   private static final class PzoptVeins { // pzopt: loops=B1404
      final int cellX, cellY, chunkX, chunkY; // pzopt: loops=B1404
      final OreVein[] all, near; // pzopt: loops=B1404

      PzoptVeins(int cellX, int cellY, int chunkX, int chunkY, OreVein[] all) { // pzopt: loops=B1404
         this.cellX = cellX; // pzopt: loops=B1404
         this.cellY = cellY; // pzopt: loops=B1404
         this.chunkX = chunkX; // pzopt: loops=B1404
         this.chunkY = chunkY; // pzopt: loops=B1404
         this.all = all; // pzopt: loops=B1404
         java.util.ArrayList<OreVein> near = new java.util.ArrayList<>(); // pzopt: loops=B1404
         for (OreVein vein : all) { // pzopt: loops=B1404
            if (vein.pzoptCanReach(chunkX << 3, chunkY << 3, (chunkX << 3) + 7, (chunkY << 3) + 7)) near.add(vein); // pzopt: loops=B1404
         } // pzopt: loops=B1404
         this.near = near.toArray(new OreVein[0]); // pzopt: loops=B1404
      } // pzopt: loops=B1404
   } // pzopt: loops=B1404

   private volatile PzoptVeins pzoptVeins; // the last chunk's, read and replaced whole // pzopt: loops=B1404

   /** pzopt: devLoopCheck, the veins that can reach this square, from the game's own walk, all in the chunk's list and in its order. */
   private void pzoptCheckVeins(PzoptVeins now, IsoCell cell, int x, int y) { // pzopt: devLoopCheck
      int at = 0; // pzopt: devLoopCheck
      boolean same = true; // pzopt: devLoopCheck
      for (int px = -10; px <= 10; px++) { // pzopt: devLoopCheck
         for (int py = -10; py <= 10; py++) { // pzopt: devLoopCheck
            for (OreVein vein : this.veins.get(cell.getWorldX() + px, cell.getWorldY() + py)) { // pzopt: devLoopCheck
               if (at < now.near.length && now.near[at] == vein) at++; // pzopt: devLoopCheck
               else same &= !vein.pzoptCanReach(x, y, x, y); // pzopt: devLoopCheck
            } // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
      } // pzopt: devLoopCheck
      pzopt.LoopCheck.count(pzopt.LoopAb.I_B1404, same && at == now.near.length); // pzopt: devLoopCheck
   } // pzopt: devLoopCheck

   private PzoptVeins pzoptVeinsFor(int cellX, int cellY, int x, int y) { // pzopt: loops=B1404
      PzoptVeins last = this.pzoptVeins; // pzopt: loops=B1404
      boolean sameCell = last != null && last.cellX == cellX && last.cellY == cellY; // pzopt: loops=B1404
      if (sameCell && last.chunkX == x >> 3 && last.chunkY == y >> 3) return last; // pzopt: loops=B1404
      OreVein[] all; // pzopt: loops=B1404
      if (sameCell) { // pzopt: loops=B1404
         all = last.all; // pzopt: loops=B1404
      } else { // pzopt: loops=B1404
         java.util.ArrayList<OreVein> found = new java.util.ArrayList<>(); // pzopt: loops=B1404
         for (int px = -10; px <= 10; px++) { // pzopt: loops=B1404
            for (int py = -10; py <= 10; py++) { // pzopt: loops=B1404
               found.addAll(this.veins.get(cellX + px, cellY + py)); // pzopt: loops=B1404
            } // pzopt: loops=B1404
         } // pzopt: loops=B1404
         all = found.toArray(new OreVein[0]); // pzopt: loops=B1404
      } // pzopt: loops=B1404
      last = new PzoptVeins(cellX, cellY, x >> 3, y >> 3, all); // pzopt: loops=B1404
      this.pzoptVeins = last; // pzopt: loops=B1404
      return last; // pzopt: loops=B1404
   } // pzopt: loops=B1404

   private void applyOreVeins(
      IsoCell cell, IsoGridSquare square, int x, int y, int z, int tileX, int tileY, int tileZ, EnumMap<FeatureType, String[]> done, Random rnd
   ) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1404)) { // pzopt: loops=B1404
         PzoptVeins pzoptNow = this.pzoptVeinsFor(cell.getWorldX(), cell.getWorldY(), x, y); // pzopt: loops=B1404
         if (pzopt.LoopCheck.ON) this.pzoptCheckVeins(pzoptNow, cell, x, y); // pzopt: devLoopCheck
         for (OreVein oreVein : pzoptNow.near) { // pzopt: loops=B1404
            if (oreVein.isValid(x, y, rnd)) { // pzopt: loops=B1404
               this.wgTile.setTile(oreVein, square, cell, x, y, z, tileX, tileY, tileZ, done, rnd); // pzopt: loops=B1404
            } // pzopt: loops=B1404
         } // pzopt: loops=B1404
         return; // pzopt: loops=B1404
      } // pzopt: loops=B1404

      for (int px = -10; px <= 10; px++) {
         for (int py = -10; py <= 10; py++) {
            int targetCellX = cell.getWorldX() + px;
            int targetCellY = cell.getWorldY() + py;

            for (OreVein oreVein : this.veins.get(targetCellX, targetCellY)) {
               if (oreVein.isValid(x, y, rnd)) {
                  this.wgTile.setTile(oreVein, square, cell, x, y, z, tileX, tileY, tileZ, done, rnd);
               }
            }
         }
      }
   }

   private void applyPrefab(
      PrefabStructure prefab,
      IBiome biome,
      IsoCell cell,
      ChunksCache chunks,
      IsoChunk ch,
      IsoGridSquare square,
      int x,
      int y,
      int z,
      int tileX,
      int tileY,
      int tileZ,
      EnumMap<FeatureType, String[]> done,
      int xmin,
      int xmax,
      int ymin,
      int ymax,
      Random rnd
   ) {
      int prefabX = Math.abs(x - xmin) % prefab.getX();
      int prefabY = Math.abs(y - ymin) % prefab.getY();

      for (String category : prefab.getCategories()) {
         if (prefab.hasCategory(category)) {
            int tileRef = prefab.getTileRef(category, prefabX, prefabY);
            if (tileRef == 0) {
               if (category.equals("Floor")) {
                  this.wgTile.setTiles(biome, FeatureType.GROUND, square, chunks, ch, cell, x, y, z, tileX, tileY, tileZ, done, rnd);
               }
            } else {
               String tileName = prefab.getTile(tileRef - 1);
               this.wgTile.applyTile(tileName, square, cell, x, y, z, rnd);
            }
         }
      }

      square.FixStackableObjects();
      this.generateZombies(prefab.getZombies(), square, rnd);
   }

   private void generateZombies(float zombiesRnd, IsoGridSquare square, Random rnd) {
      if (rnd.nextFloat() < zombiesRnd) {
         square.chunk.proceduralZombieSquares.add(square);
      }
   }

   public void addZombieToSquare(IsoGridSquare square) {
      try {
         this.randomizedWorldBase.addZombiesOnSquare(1, null, 50, square);
      } catch (Exception ex) {
         DebugType.WorldGen.error("Failed to load zombie");
         ExceptionLogger.logException(ex);
      }
   }

   // pzopt: genNoiseMemo / devGenCensus. The square's seven simplex values from pzopt.GenNoise (computed once per square,
   // the generator's own calls on a miss) and the census's call count with one call in 16 timed.
   private BiomeNoise pzoptNoise(int x, int y, double[] selectorOut) { // pzopt
      long t = pzopt.GenCensus.ON ? pzopt.GenCensus.noiseStart() : 0L; // pzopt
      BiomeNoise n; // pzopt
      if (pzopt.Gen.memo() && !this.pzoptStock) { // pzopt
         pzopt.GenNoise m = pzopt.GenNoise.get(); // pzopt
         n = m.noise(this.simplex, x, y); // pzopt
         selectorOut[0] = m.selector(this.simplex, x, y); // pzopt
      } else if (pzopt.Gen.fastSimplex() && !this.pzoptStock) { // pzopt: genFastSimplex without the memo
         n = pzopt.GenParams.biomeNoise(this.simplex, x, y); // pzopt
         selectorOut[0] = pzopt.GenParams.selector(this.simplex, x, y); // pzopt
      } else { // pzopt
         n = this.simplex.noise(x, y); // pzopt
         selectorOut[0] = this.simplex.selector(x, y); // pzopt
      } // pzopt
      if (t != 0L) { // pzopt
         pzopt.GenCensus.noiseEnd(t); // pzopt
      } // pzopt
      return n; // pzopt
   } // pzopt

   private final double[] pzoptSel = new double[1]; // pzopt: selector out-parameter (generation runs on one thread at a time, as stock's BiomeRegistry caches assume)

   public IBiome getBiome(int x, int y) {
      if (pzopt.GenCensus.ON || pzopt.Gen.memo() || pzopt.Gen.fastSimplex()) { // pzopt
         BiomeNoise pzoptN = this.pzoptNoise(x, y, this.pzoptSel); // pzopt
         return BiomeRegistry.instance.get(this.biomes, pzoptN, this.pzoptSel[0], this.landscape, this.plant, this.bush, this.temperature, this.hygrometry, this.oreLevel); // pzopt
      } // pzopt
      return BiomeRegistry.instance
         .get(
            this.biomes,
            this.simplex.noise(x, y),
            this.simplex.selector(x, y),
            this.landscape,
            this.plant,
            this.bush,
            this.temperature,
            this.hygrometry,
            this.oreLevel
         );
   }

   public IBiome getMapBiome(int x, int y, String filter) {
      if (pzopt.GenCensus.ON || pzopt.Gen.memo() || pzopt.Gen.fastSimplex()) { // pzopt: as getBiome
         BiomeNoise pzoptN = this.pzoptNoise(x, y, this.pzoptSel); // pzopt
         return BiomeRegistry.instance.get(this.biomesMap, filter, pzoptN, this.pzoptSel[0], this.bush, this.oreLevel); // pzopt
      } // pzopt
      return BiomeRegistry.instance.get(this.biomesMap, filter, this.simplex.noise(x, y), this.simplex.selector(x, y), this.bush, this.oreLevel);
   }

   public boolean priority(String tile, String tileRemote) {
      return this.priorities.get(tile) != null && this.priorities.get(tileRemote) != null ? this.priorities.get(tile) < this.priorities.get(tileRemote) : false;
   }

   public boolean isProtected(List<String> protectedTiles, String tile) {
      if (pzopt.Gen.regex() && !this.pzoptStock) { // pzopt: genRegexCache, the same globs as compiled Patterns kept
         return pzopt.Gen.isProtected(protectedTiles, tile); // pzopt
      } // pzopt
      for (String check : protectedTiles) {
         check = "^" + check;
         check = check.replace(".", "\\.");
         check = check.replace("*", ".*");
         check = check.replace("?", ".?");
         if (tile.matches(check)) {
            return true;
         }
      }

      return false;
   }

   public void cleanChunk(IsoChunk chunk, String material, String filter) {
      int cleaned = 0;
      int z = 0;
      String mat = "^" + material;
      mat = mat.replace(".", "\\.");
      mat = mat.replace("*", ".*");
      mat = mat.replace("?", ".?");
      List<IsoObject> toRemove = new ArrayList<>();
      List<IsoObject> pzoptGone = pzopt.LoopCheck.ON && pzopt.LoopAb.on(pzopt.LoopAb.I_D15) ? new ArrayList<>() : null; // pzopt: devLoopCheck, loops=D15: what earlier squares gave up
      java.util.regex.Pattern pzoptMat = pzopt.Gen.regex() && !this.pzoptStock ? pzopt.Gen.pattern(mat) : null; // pzopt: genRegexCache, mat compiled once instead of per square

      for (int x = 0; x < 8; x++) {
         for (int y = 0; y < 8; y++) {
            IsoGridSquare square = chunk.getGridSquare(x, y, 0);
            if (square != null) {
               IsoObject floor = square.getFloor();
               if (floor != null) {
                  String floorMaterial = floor.getSprite().getProperties().get("FloorMaterial");
                  if (floorMaterial != null && (pzoptMat != null ? pzoptMat.matcher(floorMaterial).matches() : floorMaterial.matches(mat))) { // pzopt
                     for (int i = 0; i < square.getObjects().size(); i++) {
                        IsoObject object = (IsoObject)square.getObjects().get(i);
                        if (object.getSprite().getName().startsWith(filter)) {
                           toRemove.add(object);
                           cleaned++;
                        }
                     }
                  }

                  if (pzoptGone != null) { // pzopt: devLoopCheck, loops=D15
                     for (IsoObject object : pzoptGone) pzopt.LoopCheck.count(pzopt.LoopAb.I_D15, !square.getObjects().contains(object)); // pzopt: devLoopCheck
                     pzoptGone.addAll(toRemove); // pzopt: devLoopCheck
                  } // pzopt: devLoopCheck
                  for (IsoObject object : toRemove) {
                     square.DeleteTileObject(object);
                  }
                  if (pzopt.LoopAb.on(pzopt.LoopAb.I_D15)) toRemove.clear(); // pzopt: loops=D15, the other squares do not hold these objects
               }
            }
         }
      }

      if (cleaned > 0) {
         DebugType.WorldGen.debugln("%s | %s > Cleaned %s tiles", new Object[]{material, filter, cleaned});
      }
   }
}
