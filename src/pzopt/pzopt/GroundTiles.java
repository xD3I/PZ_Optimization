package pzopt;

import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance;

/**
 * Ground and grass, shared part (2026-10-24): which sprites and squares are natural ground, and of what material.
 *
 * <p><b>What it gives.</b> {@link #of(IsoSprite)}: a sprite's ground code (material class in the low 4 bits, a tone /
 * variant in bits 4-7, flags above), looked up once by name and cached on the sprite ({@code IsoSprite.pzoptGround}): a
 * plain field read after the first call, safe from any thread (two threads that race compute the same value). {@link
 * #square(IsoGridSquare)}: the square's code (its floor's material, plus {@link #F_OVERLAY} when grass / erosion plants lie
 * on it, {@link #F_EXCLUDED} for farmland, dug soil and anything not ground), reads only; {@link #mapByte(int)} packs a code
 * into the byte {@link GroundBake}'s class map holds for the shaders.
 *
 * <p><b>The tile sheets</b> (B42.21, from the game's own rules: IsoGridSquare.hasSand / hasDirt, FMODFootstep,
 * ParameterVehicleRoadMaterial, ISWorldObjectContextMenuLogic's shovel table, NatureGeneric, FBORenderSnow):
 * <ul>
 *   <li>{@code blends_natural_01_N}: rows of 16 by material: 0-15 sand, 16-63 grass in three tones (16-31 light, 32-47
 *       medium, 48-63 dark; IsoChunk maps floors_exterior_natural_01_0/1/2 to 16/32/48), 64-79 dirt, 80-95 dark dirt, 96-111
 *       clay. In each row 0, 5, 6, 7 are whole squares ({@link #F_BASE}), the rest the alpha edge pieces that blend a
 *       material over its neighbour ({@link #F_BLEND}). Rows past 111 are left out (not ground we know).</li>
 *   <li>{@code floors_exterior_natural_01_N} (older maps): 0 / 1 / 2 grass tones, 13 gravel, 16-19 dirt, 24 sand.</li>
 *   <li>{@code blends_street_01_48 / 53 / 54 / 55}: gravel (the rest of the street sheet is road: not ground).</li>
 *   <li>{@code blends_grassoverlays_01}, {@code e_newgrass_1} (erosion grass), {@code d_generic_1} (erosion's dry plants),
 *       {@code vegetation_groundcover_01}: plants lying on a floor ({@link #GRASS_OVERLAY} / {@link #VEGETATION}, flag
 *       {@link #F_OVERLAY}).</li>
 *   <li>{@code e_newsnow_ground_1}: the snow pass's textures ({@link #SNOW}, overlay).</li>
 *   <li>{@code blends_natural_02}: water and shore: excluded (the water pass owns it).</li>
 *   <li>{@code vegetation_farm}, {@code farming_*}, a floor carrying {@code blends_natural_01_87} (dug soil): farmland,
 *       {@link #F_EXCLUDED} for the square. Player-built floors are other sheets and never ground.</li>
 * </ul>
 *
 * <p><b>How a feature uses it.</b> CPU rules: {@code int c = GroundTiles.square(sq); if (GroundTiles.natural(c)) ...
 * GroundTiles.material(c)}. Shaders: the class map ({@link GroundBake#GLSL_CLASS}, {@code pzgClassAt}) holds
 * {@link #mapByte} of every loaded square at level 0.
 */
public final class GroundTiles {
   private GroundTiles() {
   }

   /** Materials (the low 4 bits of a code). NONE: not natural ground. */
   public static final int NONE = 0, GRASS = 1, DIRT = 2, SAND = 3, GRAVEL = 4, SNOW = 5, GRASS_OVERLAY = 6, VEGETATION = 7, CLAY = 8,
      DARK_DIRT = 9;
   public static final String[] MATERIAL_NAMES = {"none", "grass", "dirt", "sand", "gravel", "snow", "grassOverlay", "vegetation", "clay", "darkDirt"};
   /** Flags. */
   public static final int F_BASE = 1 << 8, F_BLEND = 1 << 9, F_OVERLAY = 1 << 10, F_EROSION = 1 << 11, F_EXCLUDED = 1 << 12, F_FARM = 1 << 13;
   /**
    * Paved floors (material {@link #NONE}: never natural ground): {@link #F_ROAD} asphalt road ({@code blends_street_01} past
    * its gravel pieces), {@link #F_WALK} sidewalk / pavement ({@code blends_street_01_64..79}, {@code floors_exterior_street},
    * {@code floors_exterior_tilesandstone}, sheets named {@code sidewalk}, {@code street_trafficlines}); wet-asphalt glints,
    * cover that keeps off the road. Upstreamed from ground cover's own name rules (2026-10-24).
    */
   public static final int F_ROAD = 1 << 14, F_WALK = 1 << 15;
   /** What a paved floor is made of, in the tone's bits (2026-12-29, pzopt.GroundNormals): 0 other (pavers, flagstones: joints of their own). */
   public static final int ASPHALT = 1, CONCRETE = 2, PEBBLES = 3;
   private static final int KNOWN = 1 << 30; // the cache's "looked up" bit
   // the sprite's surface by its FloorMaterial / FootstepMaterial property, memoised beside the code (bits 20-22, bit 23 known):
   // a city's built floors all take that path, two property lookups a square (gtr-lou3: 375 chunk surface reads, 3.5 us/frame)
   private static final int PROP_KNOWN = 1 << 23, PROP_SHIFT = 20, PROP_MASK = PROP_KNOWN | (7 << PROP_SHIFT);

   public static int material(int code) {
      return code & 15;
   }

   /** The tone / variant within the material (grass: 0 light, 1 medium, 2 dark; paved: {@link #ASPHALT}, {@link #CONCRETE}; else 0). */
   public static int tone(int code) {
      return (code >> 4) & 15;
   }

   /** 1 road, 2 sidewalk / pavement, 0 neither (see {@link #F_ROAD}). */
   public static int paved(int code) {
      return (code & F_ROAD) != 0 ? 1 : (code & F_WALK) != 0 ? 2 : 0;
   }

   /** A floor of natural ground that a feature may draw over (not excluded, not an overlay plant alone). */
   public static boolean natural(int code) {
      int m = code & 15;
      return m != NONE && m != GRASS_OVERLAY && m != VEGETATION && m != SNOW && (code & F_EXCLUDED) == 0;
   }

   public static long lookups;

   /** The sprite's ground code (cached on the sprite). */
   public static int of(IsoSprite s) {
      if (s == null) {
         return 0;
      }
      int c = s.pzoptGround;
      if (c == 0) {
         c = classify(s.name, s) | KNOWN;
         s.pzoptGround = c;
         lookups++;
      }
      return c & ~(KNOWN | PROP_MASK);
   }

   /** The code a sprite name gets (the cache's work; public for tests and the offline tools). */
   public static int classify(String name, IsoSprite s) {
      if (name == null) {
         return 0;
      }
      int us = name.lastIndexOf('_');
      int idx = -1;
      if (us > 0) {
         try {
            idx = Integer.parseInt(name.substring(us + 1));
         } catch (NumberFormatException e) {
            idx = -1;
         }
      }
      String sheet = us > 0 ? name.substring(0, us) : name;
      if (s != null) {
         try {
            if (s.getProperties().has(IsoFlagType.water)) {
               return F_EXCLUDED;
            }
         } catch (Throwable t) {
            // (no properties: the name decides)
         }
      }
      switch (sheet) {
         case "blends_natural_01": {
            if (idx < 0) {
               return 0;
            }
            int row = idx / 16, k = idx % 16;
            int base = (k == 0 || k == 5 || k == 6 || k == 7) ? F_BASE : F_BLEND;
            if (idx == 87) {
               return DARK_DIRT | F_BASE | F_FARM; // the dug-soil piece (IsoGridSquare.dirtStamp attaches it)
            }
            switch (row) {
               case 0:
                  return SAND | base;
               case 1:
               case 2:
               case 3:
                  return GRASS | ((row - 1) << 4) | base;
               case 4:
                  return DIRT | base;
               case 5:
                  return DARK_DIRT | base;
               case 6:
                  return CLAY | base;
               default:
                  return 0;
            }
         }
         case "floors_exterior_natural_01":
            if (idx >= 0 && idx <= 2) {
               return GRASS | (idx << 4) | F_BASE;
            }
            if (idx == 13) {
               return GRAVEL | F_BASE;
            }
            if (idx >= 16 && idx <= 19) {
               return DIRT | F_BASE;
            }
            if (idx == 24) {
               return SAND | F_BASE;
            }
            return 0;
         case "blends_street_01":
            return idx == 48 || idx == 53 || idx == 54 || idx == 55 ? GRAVEL | F_BASE : (idx >= 64 && idx < 80 ? F_WALK : F_ROAD)
               | (idx >= 96 && idx < 112 ? CONCRETE : idx >= 0 && idx < 16 || idx >= 32 && idx < 48 || idx >= 64 && idx < 96 ? ASPHALT : idx >= 16 && idx < 64 ? PEBBLES : 0) << 4;
         case "blends_grassoverlays_01":
            return GRASS_OVERLAY | F_OVERLAY;
         case "e_newgrass_1":
            return GRASS_OVERLAY | F_OVERLAY | F_EROSION;
         case "d_generic_1":
         case "vegetation_groundcover_01":
            return VEGETATION | F_OVERLAY | (sheet.charAt(0) == 'd' ? F_EROSION : 0);
         case "e_newsnow_ground_1":
            return SNOW | F_OVERLAY | F_EROSION;
         case "blends_natural_02":
            return F_EXCLUDED; // water, shore
         default:
            if (sheet.startsWith("vegetation_farm") || sheet.startsWith("farming_")) {
               return F_EXCLUDED | F_FARM;
            }
            if (sheet.equals("floors_exterior_street_01") && idx >= 0 && idx < 26 && idx != 18) {
               return F_WALK | (idx < 16 ? CONCRETE : ASPHALT) << 4; // (18 is a black square)
            }
            if (sheet.startsWith("floors_exterior_street") || sheet.startsWith("floors_exterior_tilesandstone") || sheet.contains("sidewalk")
               || sheet.startsWith("street_trafficlines")) {
               return F_WALK;
            }
            return 0;
      }
   }

   /**
    * The square's code: its floor's material and flags, {@link #F_OVERLAY} when plants lie on it, {@link #F_EXCLUDED} on
    * farmland or dug soil. 0 for a square without a natural floor. Reads only (any thread; the objects list may change under
    * a worker: a stale answer there only costs a re-bake).
    */
   public static int square(IsoGridSquare sq) {
      if (sq == null) {
         return 0;
      }
      IsoObject floor = sq.getFloor();
      if (floor == null) {
         return 0;
      }
      int code = of(floor.sprite);
      if ((code & 15) == NONE) {
         return code & (F_EXCLUDED | F_ROAD | F_WALK | 0xF0);
      }
      java.util.ArrayList<IsoSpriteInstance> att = floor.getAttachedAnimSprite();
      if (att != null) {
         for (int i = 0; i < att.size(); i++) {
            IsoSpriteInstance inst = att.get(i);
            int a = inst == null ? 0 : of(inst.parentSprite);
            if ((a & F_FARM) != 0) {
               code |= F_EXCLUDED | F_FARM;
            } else if ((a & F_OVERLAY) != 0) {
               code |= F_OVERLAY;
            }
         }
      }
      java.util.List<IsoObject> objs = sq.getObjects(); // 42.22: a List (PZArrayList is gone)
      int n = sq.getObjects().size();
      for (int i = 0; i < n; i++) {
         IsoObject o = objs.get(i);
         if (o == null || o == floor) {
            continue;
         }
         int a = of(o.sprite);
         if ((a & F_FARM) != 0) {
            code |= F_EXCLUDED | F_FARM;
         } else if ((a & F_OVERLAY) != 0) {
            code |= F_OVERLAY;
            if ((a & 15) == GRASS_OVERLAY && (a & F_EROSION) != 0) {
               code |= F_EROSION; // an erosion grass tuft stands here (the class map's G bit 16: rendered grass grows it as blades)
            }
         }
      }
      return code;
   }

   /**
    * Grass edges (rendered grass, 2026-12-21): where on the square the grass of its attached {@code blends_natural_01} grass
    * pieces lies, as shape bits over the square's ground (f = the point's place in the square, 0..1; the shapes measured from
    * the 2x art's alpha): 1 north half (fx + fy < 1, pieces k = 1), 2 south half (k 2), 4 west half (fy > fx, k 3), 8 east half
    * (fx > fy, k 4), 16 a strip along the -y edge (k 8 / 12), 32 along -x (k 9 / 13), 64 along +x (k 10 / 14), 128 along +y
    * (k 11 / 15), 256 the whole square (k 0, 5, 6, 7), bits 9-10 the pieces' tone (0 light .. 2 dark); 0 none. Any floor (a road's too). Reads only (any thread).
    */
   public static int grassPieces(IsoGridSquare sq) {
      IsoObject floor = sq == null ? null : sq.getFloor();
      java.util.ArrayList<IsoSpriteInstance> att = floor == null ? null : floor.getAttachedAnimSprite();
      if (att == null) {
         return 0;
      }
      int bits = 0;
      for (int i = 0; i < att.size(); i++) {
         IsoSpriteInstance inst = att.get(i);
         IsoSprite s = inst == null ? null : inst.parentSprite;
         if (s == null || (of(s) & 15) != GRASS || s.name == null || !s.name.startsWith("blends_natural_01_")) {
            continue;
         }
         int k = Integer.parseInt(s.name.substring(18)) % 16; // (of() already parsed it once; this runs per bake square with a piece only)
         bits |= switch (k) {
            case 1 -> 1;
            case 2 -> 2;
            case 3 -> 4;
            case 4 -> 8;
            case 8, 12 -> 16;
            case 9, 13 -> 32;
            case 10, 14 -> 64;
            case 11, 15 -> 128;
            default -> 256;
         };
         bits = bits & ~0x600 | Math.min((of(s) >> 4) & 15, 2) << 9;
      }
      return bits;
   }

   /** Surfaces for what presses into the ground (GroundState's cells, the tracks' rules): 0 none, then as named. */
   public static final int SURF_NONE = 0, SURF_GRASS = 1, SURF_DIRT = 2, SURF_SAND = 3, SURF_GRAVEL = 4, SURF_SNOW = 5;

   /**
    * The square's surface at level 0 for tracks: its natural floor's material (grass; dirt, dark dirt and clay as dirt; sand;
    * gravel), else its floor's FloorMaterial / FootstepMaterial property (Grass, Dirt, Clay, Sand, Gravel: grass sheets the
    * name rules do not know); water, farmland and built floors (road, pavement, planks) none. Under drawn snow ({@code snow},
    * FBORenderSnow.gridSquareIsSnow) see {@link #underSnow}.
    */
   public static int surface(IsoGridSquare sq, boolean snow) {
      int code = square(sq);
      int s = surfaceFrom(code, sq);
      return snow ? underSnow(s, code, s == SURF_NONE && raised(sq)) : s;
   }

   /**
    * The surface of a square with snow drawn on it (2026-12-23): snow, whatever floor it lies on: a road, a pavement or a
    * paved yard under snow takes tracks as a lawn does (before, prints stopped at the kerb although the picture shows one
    * sheet of snow). Not farmland (its furrows stand on top of the snow), and not a built floor raised a third or two thirds
    * of a level: its snow is drawn that much higher, the tracks' plane is the level's.
    */
   static int underSnow(int surface, int code, boolean raised) {
      if (surface == SURF_NONE && ((code & F_EXCLUDED) != 0 || raised || !Config.DEV_GROUND_TRACKS_SNOW_ROADS)) {
         return SURF_NONE;
      }
      return SURF_SNOW;
   }

   private static boolean raised(IsoGridSquare sq) {
      return sq.getProperties().has(IsoFlagType.FloorHeightOneThird) || sq.getProperties().has(IsoFlagType.FloorHeightTwoThirds);
   }

   /** {@link #surface} without snow from a {@link #square} code already read (pzopt ground-tracks 2026-10-24: the bake's). */
   public static int surfaceFrom(int code, IsoGridSquare sq) {
      if ((code & F_EXCLUDED) != 0) {
         return SURF_NONE;
      }
      int s;
      switch (code & 15) {
         case GRASS:
            s = SURF_GRASS;
            break;
         case DIRT:
         case DARK_DIRT:
         case CLAY:
            s = SURF_DIRT;
            break;
         case SAND:
            s = SURF_SAND;
            break;
         case GRAVEL:
            s = SURF_GRAVEL;
            break;
         default:
            s = sq == null ? SURF_NONE : byProperty(sq.getFloor());
            break;
      }
      return s;
   }

   private static int byProperty(IsoObject floor) {
      if (floor == null || floor.sprite == null) {
         return SURF_NONE;
      }
      IsoSprite spr = floor.sprite;
      of(spr); // (classified first: the memo's bits must not stand in for the "looked up" one)
      int c = spr.pzoptGround;
      if ((c & PROP_KNOWN) != 0) {
         return (c >> PROP_SHIFT) & 7;
      }
      int r = byPropertyLookup(floor);
      spr.pzoptGround = c | PROP_KNOWN | (r << PROP_SHIFT);
      return r;
   }

   private static int byPropertyLookup(IsoObject floor) {
      try {
         zombie.core.properties.PropertyContainer p = floor.getProperties();
         String fm = p == null ? null : p.get(zombie.core.properties.IsoPropertyType.FLOOR_MATERIAL);
         if (fm == null && p != null) {
            fm = p.get(zombie.core.properties.IsoPropertyType.FOOTSTEP_MATERIAL);
         }
         if (fm == null) {
            return SURF_NONE;
         }
         switch (fm) {
            case "Grass":
               return SURF_GRASS;
            case "Dirt":
            case "Clay":
               return SURF_DIRT;
            case "Sand":
               return SURF_SAND;
            case "Gravel":
               return SURF_GRAVEL;
            default:
               return SURF_NONE;
         }
      } catch (Throwable t) {
         return SURF_NONE;
      }
   }

   /** The class map's byte of a code: material (4 bits), base (bit 4), blend (bit 5), overlay (bit 6), excluded (bit 7). */
   /** The class map's second byte: the tone (low 4 bits), 16 erosion, 32 farm, 64 road, 128 sidewalk (GLSL pzgToneAt / pzgToneByteAt). */
   public static int toneByte(int code) {
      return ((code >> 4) & 15) | ((code & F_EROSION) != 0 ? 16 : 0) | ((code & F_FARM) != 0 ? 32 : 0) | ((code & F_ROAD) != 0 ? 64 : 0)
         | ((code & F_WALK) != 0 ? 128 : 0);
   }

   public static int mapByte(int code) {
      return (code & 15) | ((code & F_BASE) != 0 ? 16 : 0) | ((code & F_BLEND) != 0 ? 32 : 0) | ((code & F_OVERLAY) != 0 ? 64 : 0)
         | ((code & F_EXCLUDED) != 0 ? 128 : 0);
   }
}
