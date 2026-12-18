package pzopt;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * The switches of the data-structure pass (2026-12-17): one family per replaced container, each with its Config key, all of
 * them with the umbrella {@code dsFast}. A family's constant ({@link #POOL} ...) says whether the replacement is kept up to date
 * at all and folds to a constant; its {@code ...On()} says whether this frame reads it, which only differs while
 * {@code devGtAlternate} alternates the key ({@code devGtAlternateKeys=dsPool,...} or {@code dsFast} for all of them).
 *
 * <p>{@code devDsCheck}: the stock container stays beside the replacement and every answer is compared ({@link #check}); the
 * first differences of each family go to the console, the totals to {@code pzopt-bench.out} ({@code ds_check=}).
 */
public final class Ds {
   private Ds() {
   }

   private static final String[] NAMES = {"dsSnapshot", "dsEcs", "dsReused", "dsMoveMember", "dsActionStack", "dsPool", "dsTraits", "dsStats", "dsObjectList", "dsLevelData", "dsVocals", "dsItemTags", "dsProgramId", "dsRingOps", "dsSplash", "dsSpriteFlags", "dsBuckets", "dsShaderParams", "dsUniforms", "dsTileProps", "dsLuaFunction", "dsOwn", "dsChunkLists", "dsShaderById", "dsKeyBindings", "dsScriptBucket", "dsObjectPools", "dsMatrixStacks", "dsStreamPools", "dsKeyframes", "dsStateParams", "dsTileProperties", "dsSharedTextures", "dsActionTags", "dsActionEvents", "dsAnimEvents", "dsTracks", "dsAnimNodes", "dsSharedChunks", "dsMetaRooms", "dsModules", "dsSeparateWalk", "dsScriptNames", "dsLookupMemo", "dsListeners", "dsSquareObjects", "dsChunkSounds", "dsStaticNames", "dsReplay", "dsBoneMaps", "dsMoodles", "dsRagdollSquares", "dsSorts", "dsSubModels", "dsLampWalk"};

   private static final boolean ALL = Overrides.enabled() && Config.DS_FAST;
   private static final boolean EN = Overrides.enabled();
   public static final int F_SNAPSHOT = 0;
   public static final int F_ECS = 1;
   public static final int F_REUSED = 2;
   public static final int F_MOVE_MEMBER = 3;
   public static final int F_ACTION_STACK = 4;
   public static final int F_POOL = 5;
   public static final int F_TRAITS = 6;
   public static final int F_STATS = 7;
   public static final int F_OBJECT_LIST = 8;
   public static final int F_LEVEL_DATA = 9;
   public static final int F_VOCALS = 10;
   public static final int F_ITEM_TAGS = 11;
   public static final int F_PROGRAM_ID = 12;
   public static final int F_RING_OPS = 13;
   public static final int F_SPLASH = 14;
   public static final int F_SPRITE_FLAGS = 15;
   public static final int F_BUCKETS = 16;
   public static final int F_SHADER_PARAMS = 17;
   public static final int F_UNIFORMS = 18;
   public static final int F_TILE_PROPS = 19;
   public static final int F_LUA_FUNCTION = 20;
   public static final int F_OWN = 21;
   public static final int F_CHUNK_LISTS = 22;
   public static final int F_SHADER_BY_ID = 23;
   public static final int F_KEY_BINDINGS = 24;
   public static final int F_SCRIPT_BUCKET = 25;
   public static final int F_OBJECT_POOLS = 26;
   public static final int F_MATRIX_STACKS = 27;
   public static final int F_STREAM_POOLS = 28;
   public static final int F_KEYFRAMES = 29;
   public static final int F_STATE_PARAMS = 30;
   public static final int F_TILE_PROPERTIES = 31;
   public static final int F_SHARED_TEXTURES = 32;
   public static final int F_ACTION_TAGS = 33;
   public static final int F_ACTION_EVENTS = 34;
   public static final int F_ANIM_EVENTS = 35;
   public static final int F_TRACKS = 36;
   public static final int F_ANIM_NODES = 37;
   public static final int F_SHARED_CHUNKS = 38;
   public static final int F_META_ROOMS = 39;
   public static final int F_MODULES = 40;
   public static final int F_SEPARATE_WALK = 41;
   public static final int F_SCRIPT_NAMES = 42;
   public static final int F_LOOKUP_MEMO = 43;
   public static final int F_LISTENERS = 44;
   public static final int F_SQUARE_OBJECTS = 45;
   public static final int F_CHUNK_SOUNDS = 46;
   public static final int F_STATIC_NAMES = 47;
   public static final int F_REPLAY = 48;
   public static final int F_BONE_MAPS = 49;
   public static final int F_MOODLES = 50;
   public static final int F_RAGDOLL_SQUARES = 51;
   public static final int F_SORTS = 52;
   public static final int F_SUB_MODELS = 53;
   public static final int F_LAMP_WALK = 54;

   /** The replacement is maintained (key or umbrella on, the build matches, the master switch is on). */
   public static final boolean SNAPSHOT = ALL || EN && Config.DS_SNAPSHOT;
   public static final boolean ECS = ALL || EN && Config.DS_ECS;
   public static final boolean REUSED = ALL || EN && Config.DS_REUSED;
   public static final boolean MOVE_MEMBER = ALL || EN && Config.DS_MOVE_MEMBER;
   public static final boolean ACTION_STACK = ALL || EN && Config.DS_ACTION_STACK;
   public static final boolean POOL = ALL || EN && Config.DS_POOL;
   public static final boolean TRAITS = ALL || EN && Config.DS_TRAITS;
   public static final boolean STATS = ALL || EN && Config.DS_STATS;
   public static final boolean OBJECT_LIST = ALL || EN && Config.DS_OBJECT_LIST;
   public static final boolean LEVEL_DATA = ALL || EN && Config.DS_LEVEL_DATA;
   public static final boolean VOCALS = ALL || EN && Config.DS_VOCALS;
   public static final boolean ITEM_TAGS = ALL || EN && Config.DS_ITEM_TAGS;
   public static final boolean PROGRAM_ID = ALL || EN && Config.DS_PROGRAM_ID;
   public static final boolean RING_OPS = ALL || EN && Config.DS_RING_OPS;
   public static final boolean SPLASH = ALL || EN && Config.DS_SPLASH;
   public static final boolean SPRITE_FLAGS = ALL || EN && Config.DS_SPRITE_FLAGS;
   public static final boolean BUCKETS = ALL || EN && Config.DS_BUCKETS;
   public static final boolean SHADER_PARAMS = ALL || EN && Config.DS_SHADER_PARAMS;
   public static final boolean UNIFORMS = ALL || EN && Config.DS_UNIFORMS;
   public static final boolean TILE_PROPS = ALL || EN && Config.DS_TILE_PROPS;
   public static final boolean LUA_FUNCTION = ALL || EN && Config.DS_LUA_FUNCTION;
   public static final boolean OWN = ALL || EN && Config.DS_OWN;
   public static final boolean CHUNK_LISTS = ALL || EN && Config.DS_CHUNK_LISTS;
   public static final boolean SHADER_BY_ID = ALL || EN && Config.DS_SHADER_BY_ID;
   public static final boolean KEY_BINDINGS = ALL || EN && Config.DS_KEY_BINDINGS;
   public static final boolean SCRIPT_BUCKET = ALL || EN && Config.DS_SCRIPT_BUCKET;
   public static final boolean OBJECT_POOLS = ALL || EN && Config.DS_OBJECT_POOLS;
   public static final boolean MATRIX_STACKS = ALL || EN && Config.DS_MATRIX_STACKS;
   public static final boolean STREAM_POOLS = ALL || EN && Config.DS_STREAM_POOLS;
   public static final boolean KEYFRAMES = ALL || EN && Config.DS_KEYFRAMES;
   public static final boolean STATE_PARAMS = ALL || EN && Config.DS_STATE_PARAMS;
   public static final boolean TILE_PROPERTIES = ALL || EN && Config.DS_TILE_PROPERTIES;
   public static final boolean SHARED_TEXTURES = ALL || EN && Config.DS_SHARED_TEXTURES;
   public static final boolean ACTION_TAGS = ALL || EN && Config.DS_ACTION_TAGS;
   public static final boolean ACTION_EVENTS = ALL || EN && Config.DS_ACTION_EVENTS;
   public static final boolean ANIM_EVENTS = ALL || EN && Config.DS_ANIM_EVENTS;
   public static final boolean TRACKS = ALL || EN && Config.DS_TRACKS;
   public static final boolean ANIM_NODES = ALL || EN && Config.DS_ANIM_NODES;
   public static final boolean SHARED_CHUNKS = ALL || EN && Config.DS_SHARED_CHUNKS;
   public static final boolean META_ROOMS = ALL || EN && Config.DS_META_ROOMS;
   public static final boolean MODULES = ALL || EN && Config.DS_MODULES;
   public static final boolean SEPARATE_WALK = ALL || EN && Config.DS_SEPARATE_WALK;
   public static final boolean SCRIPT_NAMES = ALL || EN && Config.DS_SCRIPT_NAMES;
   public static final boolean LOOKUP_MEMO = ALL || EN && Config.DS_LOOKUP_MEMO;
   public static final boolean LISTENERS = ALL || EN && Config.DS_LISTENERS;
   public static final boolean SQUARE_OBJECTS = ALL || EN && Config.DS_SQUARE_OBJECTS;
   public static final boolean CHUNK_SOUNDS = ALL || EN && Config.DS_CHUNK_SOUNDS;
   public static final boolean STATIC_NAMES = ALL || EN && Config.DS_STATIC_NAMES;
   public static final boolean REPLAY = ALL || EN && Config.DS_REPLAY;
   public static final boolean BONE_MAPS = ALL || EN && Config.DS_BONE_MAPS;
   public static final boolean MOODLES = ALL || EN && Config.DS_MOODLES;
   public static final boolean RAGDOLL_SQUARES = ALL || EN && Config.DS_RAGDOLL_SQUARES;
   public static final boolean SORTS = ALL || EN && Config.DS_SORTS;
   public static final boolean SUB_MODELS = ALL || EN && Config.DS_SUB_MODELS;
   public static final boolean LAMP_WALK = ALL || EN && Config.DS_LAMP_WALK;

   /** The structure chosen for a family (devDsVariants), "" = the first one. Read once per site into a constant. */
   public static String variant(int family) {
      for (String e : Config.DS_VARIANTS.split(",")) {
         int i = e.indexOf(':');
         if (i > 0 && e.substring(0, i).trim().equals(NAMES[family])) {
            return e.substring(i + 1).trim();
         }
      }
      return "";
   }

   public static boolean variant(int family, String name) {
      return variant(family).equals(name);
   }

   /** devDsCheck: the stock container is kept too and every answer compared. */
   public static final boolean CHECK = Config.DEV_DS_CHECK;

   private static long own(String name) {
      if (name.equals("dsFast") || name.equals("dsEach") || name.equals("dsSet")) { // dsEach: every family on its own random switch; dsSet: all on one
         return (1L << NAMES.length) - 1L;
      }
      for (int i = 0; i < NAMES.length; i++) {
         if (NAMES[i].equals(name)) {
            return 1L << i;
         }
      }
      return 0L;
   }

   /** GtAb.parse: a name of this pass shares GtAb bit 47 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 47 : 0L;
   }

   private static long parse(String keys) {
      long m = 0L;
      if (keys == null || keys.isEmpty()) {
         return 0L;
      }
      for (String k : keys.split(",")) {
         m |= own(k.trim());
      }
      return m;
   }

   private static final long MASK1 = Config.DEV_GT_ALTERNATE > 0 ? parse(Config.DEV_GT_ALTERNATE_KEYS) : 0L;
   private static final long MASK2 = Config.DEV_GT_ALTERNATE2 > 0 ? parse(Config.DEV_GT_ALTERNATE_KEYS2) : 0L;
   /** A ds key alternates in this run: the stock containers are kept too. */
   public static final boolean ALT = (MASK1 | MASK2) != 0L;
   /** The stock container has to stay beside the replacement (a check or an alternation reads it). */
   public static final boolean KEEP = CHECK || ALT;

   /** The variants that choose a structure inside an overridden class; here, so that the pure form (tools/replace/Purify.java) folds them like every other switch. */
   public static final boolean V_REUSED_IDSET = REUSED && variant(F_REUSED, "idset");
   public static final boolean V_REUSED_COUNT = REUSED && variant(F_REUSED, "count");
   public static final boolean V_PROGRAM_SOLO = PROGRAM_ID && variant(F_PROGRAM_ID, "solo") && !KEEP;
   public static final boolean V_RING_INLINE = variant(F_RING_OPS, "inline");
   public static final boolean V_POOL_IDSET = POOL && variant(F_POOL, "idset");
   public static final boolean V_FIND_ITEM = MODULES && variant(F_MODULES, "finditem");

   /**
    * devGtAlternateKeys=dsEach: every family switches by itself, all in one run. Time goes in pairs of slots of devGtAlternate ms: a
    * random half of the families on, then exactly the other half, so a pair holds each family on and off next to each other and the
    * other families weigh on it with a random sign. pzopt-dseach.out: start ms, end ms, frames, families on (hex), one line a slot.
    * Two controls in the same number: the bits from NAMES.length to 60 switch nothing (what the reader shows for them is its noise), bit 62 switches a
    * delay of 20 us a frame in {@link #controlFrame}, bit 61 one of 60 us in {@link #controlFrame60} (the reader has to find both at their size).
    * Read with ds-shared/tools/replace/DsProf.java beside CPU samples (run.sh --asprof).
    */
   private static final boolean EACH = Config.DEV_GT_ALTERNATE > 0 && ("," + Config.DEV_GT_ALTERNATE_KEYS.replace(" ", "") + ",").contains(",dsEach,");
   private static volatile long each;

   /**
    * devGtAlternateKeys=dsSet: the whole set on one switch, devGtAlternate counts frames here: pairs of slots of that many frames, the order inside a pair
    * drawn (a whole run's frames cost 1 % of their own spread this way, ms slots 2 %: tools/replace/grouptest.py). A second switch, drawn by itself, is a delay
    * of 500 us a frame the reader has to find. Column "on" of pzopt-gtab.out: bit 0 the set, bit 1 the delay. Read with tools/replace/setread.py.
    */
   static final boolean SET = Config.DEV_GT_ALTERNATE > 0 && ("," + Config.DEV_GT_ALTERNATE_KEYS.replace(" ", "") + ",").contains(",dsSet,");
   static boolean setOff, setDelayOff; // game thread
   /** -Dpzopt.allSet=true (merge-all, 2026-12-18): the loops pass (LoopAb.on) and the conditions pass (Br switch mode) follow dsSet's switch too, so one
    * run measures all three passes together against all three off, with dsSet's 500 us control. Items read as static finals (loops E7 ...) stay as set. */
   static final boolean ALL_SET = SET && Boolean.getBoolean("pzopt.allSet");
   private static int setFrame;

   /** Game thread, a frame starts. */
   static void setFrame() {
      int at = setFrame++ % (2 * Config.DEV_GT_ALTERNATE);
      if (at == 0) {
         int draw = java.util.concurrent.ThreadLocalRandom.current().nextInt(4);
         setOff = (draw & 1) == 0;
         setDelayOff = (draw & 2) == 0;
      } else if (at == Config.DEV_GT_ALTERNATE) {
         setOff = !setOff;
         setDelayOff = !setDelayOff;
      }
      if (ALL_SET) {
         Br.setAll(!setOff);
      }
      if (!setDelayOff) {
         control(500000L);
      }
   }

   private static long eachStart, eachSlot = Long.MIN_VALUE;
   private static int eachFrames;
   private static final long[][] FAMILY_FRAMES = new long[2][NAMES.length];
   private static final StringBuilder EACH_LOG = new StringBuilder("# start_ms end_ms frames families_on_hex (bit = number in NAMES: ").append(String.join(" ", NAMES)).append(")\n");


   private static void control(long ns) {
      long end = System.nanoTime() + ns;
      while (System.nanoTime() < end) {
      }
   }

   private static void controlFrame() {
      if ((each >>> 62 & 1L) != 0L) {
         control(20000L);
      }
   }

   private static void controlFrame60() {
      if ((each >>> 61 & 1L) != 0L) {
         control(60000L);
      }
   }

   /** Game thread, a frame starts. */
   private static void eachFrame() {
      long now = System.currentTimeMillis();
      if (eachSlot == Long.MIN_VALUE) {
         eachStart = now;
         eachSlot = 0L;
         each = java.util.concurrent.ThreadLocalRandom.current().nextLong();
      }
      if (now - eachStart >= Config.DEV_GT_ALTERNATE) {
         EACH_LOG.append(eachStart).append(' ').append(now).append(' ').append(eachFrames).append(' ').append(Long.toHexString(each)).append('\n');
         eachStart = now;
         eachFrames = 0;
         each = (++eachSlot & 1L) == 1L ? ~each : java.util.concurrent.ThreadLocalRandom.current().nextLong();
      }
      eachFrames++;
      controlFrame();
      controlFrame60();
      if (live) {
         long m = each;
         for (int i = 0; i < NAMES.length; i++) {
            FAMILY_FRAMES[(int)(m >>> i & 1L)][i]++;
         }
      }
   }

   private static void writeEach(java.io.File dir) {
      if (EACH) {
         try {
            java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-dseach.out").toPath(), EACH_LOG.toString());
         } catch (java.io.IOException e) {
            Log.warn("ds: could not write pzopt-dseach.out: " + e);
         }
      }
   }

   private static boolean phase(int family) {
      if (EACH) {
         return (each >>> family & 1L) != 0L;
      }
      long bit = 1L << family;
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }

   public static boolean snapshotOn() {
      return SNAPSHOT && (!ALT || phase(F_SNAPSHOT));
   }

   public static boolean ecsOn() {
      return ECS && (!ALT || phase(F_ECS));
   }

   public static boolean reusedOn() {
      return REUSED && (!ALT || phase(F_REUSED));
   }

   public static boolean moveMemberOn() {
      return MOVE_MEMBER && (!ALT || phase(F_MOVE_MEMBER));
   }

   public static boolean actionStackOn() {
      return ACTION_STACK && (!ALT || phase(F_ACTION_STACK));
   }

   public static boolean poolOn() {
      return POOL && (!ALT || phase(F_POOL));
   }

   public static boolean traitsOn() {
      return TRAITS && (!ALT || phase(F_TRAITS));
   }

   public static boolean statsOn() {
      return STATS && (!ALT || phase(F_STATS));
   }

   public static boolean objectListOn() {
      return OBJECT_LIST && (!ALT || phase(F_OBJECT_LIST));
   }

   public static boolean levelDataOn() {
      return LEVEL_DATA && (!ALT || phase(F_LEVEL_DATA));
   }

   public static boolean vocalsOn() {
      return VOCALS && (!ALT || phase(F_VOCALS));
   }

   public static boolean itemTagsOn() {
      return ITEM_TAGS && (!ALT || phase(F_ITEM_TAGS));
   }

   public static boolean programIdOn() {
      return PROGRAM_ID && (!ALT || phase(F_PROGRAM_ID));
   }

   public static boolean ringOpsOn() {
      return RING_OPS && (!ALT || phase(F_RING_OPS));
   }

   public static boolean splashOn() {
      return SPLASH && (!ALT || phase(F_SPLASH));
   }

   public static boolean spriteFlagsOn() {
      return SPRITE_FLAGS && (!ALT || phase(F_SPRITE_FLAGS));
   }

   public static boolean bucketsOn() {
      return BUCKETS && (!ALT || phase(F_BUCKETS));
   }

   public static boolean shaderParamsOn() {
      return SHADER_PARAMS && (!ALT || phase(F_SHADER_PARAMS));
   }

   public static boolean uniformsOn() {
      return UNIFORMS && (!ALT || phase(F_UNIFORMS));
   }

   public static boolean tilePropsOn() {
      return TILE_PROPS && (!ALT || phase(F_TILE_PROPS));
   }

   public static boolean luaFunctionOn() {
      return LUA_FUNCTION && (!ALT || phase(F_LUA_FUNCTION));
   }

   public static boolean ownOn() {
      return OWN && (!ALT || phase(F_OWN));
   }

   public static boolean chunkListsOn() {
      return CHUNK_LISTS && (!ALT || phase(F_CHUNK_LISTS));
   }

   public static boolean shaderByIdOn() {
      return SHADER_BY_ID && (!ALT || phase(F_SHADER_BY_ID));
   }

   public static boolean keyBindingsOn() {
      return KEY_BINDINGS && (!ALT || phase(F_KEY_BINDINGS));
   }

   public static boolean scriptBucketOn() {
      return SCRIPT_BUCKET && (!ALT || phase(F_SCRIPT_BUCKET));
   }

   public static boolean objectPoolsOn() {
      return OBJECT_POOLS && (!ALT || phase(F_OBJECT_POOLS));
   }

   public static boolean matrixStacksOn() {
      return MATRIX_STACKS && (!ALT || phase(F_MATRIX_STACKS));
   }

   public static boolean streamPoolsOn() {
      return STREAM_POOLS && (!ALT || phase(F_STREAM_POOLS));
   }

   public static boolean keyframesOn() {
      return KEYFRAMES && (!ALT || phase(F_KEYFRAMES));
   }

   public static boolean stateParamsOn() {
      return STATE_PARAMS && (!ALT || phase(F_STATE_PARAMS));
   }

   public static boolean tilePropertiesOn() {
      return TILE_PROPERTIES && (!ALT || phase(F_TILE_PROPERTIES));
   }

   public static boolean sharedTexturesOn() {
      return SHARED_TEXTURES && (!ALT || phase(F_SHARED_TEXTURES));
   }

   public static boolean actionTagsOn() {
      return ACTION_TAGS && (!ALT || phase(F_ACTION_TAGS));
   }

   public static boolean actionEventsOn() {
      return ACTION_EVENTS && (!ALT || phase(F_ACTION_EVENTS));
   }

   public static boolean animEventsOn() {
      return ANIM_EVENTS && (!ALT || phase(F_ANIM_EVENTS));
   }

   public static boolean tracksOn() {
      return TRACKS && (!ALT || phase(F_TRACKS));
   }

   public static boolean animNodesOn() {
      return ANIM_NODES && (!ALT || phase(F_ANIM_NODES));
   }

   public static boolean sharedChunksOn() {
      return SHARED_CHUNKS && (!ALT || phase(F_SHARED_CHUNKS));
   }

   public static boolean modulesOn() {
      return MODULES && (!ALT || phase(F_MODULES));
   }

   public static boolean metaRoomsOn() {
      return META_ROOMS && (!ALT || phase(F_META_ROOMS));
   }

   public static boolean separateWalkOn() {
      return SEPARATE_WALK && (!ALT || phase(F_SEPARATE_WALK));
   }

   public static boolean scriptNamesOn() {
      return SCRIPT_NAMES && (!ALT || phase(F_SCRIPT_NAMES));
   }

   public static boolean lookupMemoOn() {
      return LOOKUP_MEMO && (!ALT || phase(F_LOOKUP_MEMO));
   }

   public static boolean listenersOn() {
      return LISTENERS && (!ALT || phase(F_LISTENERS));
   }

   public static boolean squareObjectsOn() {
      return SQUARE_OBJECTS && (!ALT || phase(F_SQUARE_OBJECTS));
   }

   public static boolean chunkSoundsOn() {
      return CHUNK_SOUNDS && (!ALT || phase(F_CHUNK_SOUNDS));
   }

   public static boolean staticNamesOn() {
      return STATIC_NAMES && (!ALT || phase(F_STATIC_NAMES));
   }

   public static boolean replayOn() {
      return REPLAY && (!ALT || phase(F_REPLAY));
   }

   public static boolean boneMapsOn() {
      return BONE_MAPS && (!ALT || phase(F_BONE_MAPS));
   }

   public static boolean moodlesOn() {
      return MOODLES && (!ALT || phase(F_MOODLES));
   }

   public static boolean ragdollSquaresOn() {
      return RAGDOLL_SQUARES && (!ALT || phase(F_RAGDOLL_SQUARES));
   }

   public static boolean sortsOn() {
      return SORTS && (!ALT || phase(F_SORTS));
   }

   public static boolean subModelsOn() {
      return SUB_MODELS && (!ALT || phase(F_SUB_MODELS));
   }

   public static boolean lampWalkOn() {
      return LAMP_WALK && (!ALT || phase(F_LAMP_WALK));
   }

   /** The phase of a family chosen at run time (containers that serve several families). */
   public static boolean on(int family) {
      return !ALT || phase(family);
   }

   private static final boolean[] MAINTAINED = new boolean[NAMES.length];

   static {
      for (int i = 0; i < NAMES.length; i++) {
         MAINTAINED[i] = constant(i);
      }
   }

   private static boolean constant(int family) {
      return switch (family) {
         case F_SNAPSHOT -> SNAPSHOT;
         case F_ECS -> ECS;
         case F_REUSED -> REUSED;
         case F_MOVE_MEMBER -> MOVE_MEMBER;
         case F_ACTION_STACK -> ACTION_STACK;
         case F_POOL -> POOL;
         case F_TRAITS -> TRAITS;
         case F_STATS -> STATS;
         case F_OBJECT_LIST -> OBJECT_LIST;
         case F_LEVEL_DATA -> LEVEL_DATA;
         case F_VOCALS -> VOCALS;
         case F_ITEM_TAGS -> ITEM_TAGS;
         case F_PROGRAM_ID -> PROGRAM_ID;
         case F_RING_OPS -> RING_OPS;
         case F_SPLASH -> SPLASH;
         case F_SPRITE_FLAGS -> SPRITE_FLAGS;
         case F_BUCKETS -> BUCKETS;
         case F_SHADER_PARAMS -> SHADER_PARAMS;
         case F_UNIFORMS -> UNIFORMS;
         case F_TILE_PROPS -> TILE_PROPS;
         case F_LUA_FUNCTION -> LUA_FUNCTION;
         case F_OWN -> OWN;
         case F_CHUNK_LISTS -> CHUNK_LISTS;
         case F_SHADER_BY_ID -> SHADER_BY_ID;
         case F_KEY_BINDINGS -> KEY_BINDINGS;
         case F_SCRIPT_BUCKET -> SCRIPT_BUCKET;
         case F_OBJECT_POOLS -> OBJECT_POOLS;
         case F_MATRIX_STACKS -> MATRIX_STACKS;
         case F_STREAM_POOLS -> STREAM_POOLS;
         case F_KEYFRAMES -> KEYFRAMES;
         case F_STATE_PARAMS -> STATE_PARAMS;
         case F_TILE_PROPERTIES -> TILE_PROPERTIES;
         case F_SHARED_TEXTURES -> SHARED_TEXTURES;
         case F_ACTION_TAGS -> ACTION_TAGS;
         case F_ACTION_EVENTS -> ACTION_EVENTS;
         case F_ANIM_EVENTS -> ANIM_EVENTS;
         case F_TRACKS -> TRACKS;
         case F_ANIM_NODES -> ANIM_NODES;
         case F_SHARED_CHUNKS -> SHARED_CHUNKS;
         case F_META_ROOMS -> META_ROOMS;
         case F_MODULES -> MODULES;
         case F_SEPARATE_WALK -> SEPARATE_WALK;
         case F_SCRIPT_NAMES -> SCRIPT_NAMES;
         case F_LOOKUP_MEMO -> LOOKUP_MEMO;
         case F_LISTENERS -> LISTENERS;
         case F_SQUARE_OBJECTS -> SQUARE_OBJECTS;
         case F_CHUNK_SOUNDS -> CHUNK_SOUNDS;
         case F_STATIC_NAMES -> STATIC_NAMES;
         case F_REPLAY -> REPLAY;
         case F_BONE_MAPS -> BONE_MAPS;
         case F_MOODLES -> MOODLES;
         case F_RAGDOLL_SQUARES -> RAGDOLL_SQUARES;
         case F_SORTS -> SORTS;
         case F_SUB_MODELS -> SUB_MODELS;
         case F_LAMP_WALK -> LAMP_WALK;
         default -> false;
      };
   }

   /** Whether a family chosen at run time is maintained (its key or the umbrella is on). */
   public static boolean maintained(int family) {
      return MAINTAINED[family];
   }

   // ---- devDsCheck ----

   private static final AtomicLongArray CHECKED = new AtomicLongArray(NAMES.length), DIFFS = new AtomicLongArray(NAMES.length);
   private static final int LOG_MAX = 8;

   /** One answer compared. {@code what} is a constant; the two answers are only printed when they differ. */
   public static void check(int family, boolean same, String what, Object stock, Object ours) {
      CHECKED.incrementAndGet(family);
      if (!same) {
         long n = DIFFS.incrementAndGet(family);
         if (n <= LOG_MAX) {
            Log.warn("ds check: " + NAMES[family] + " differs (" + what + "): stock " + stock + ", ours " + ours + " on " + Thread.currentThread().getName());
            if (n == 1L) {
               new Throwable("ds check " + NAMES[family]).printStackTrace();
            }
         }
      }
   }

   public static void check(int family, boolean stock, boolean ours, String what) {
      check(family, stock == ours, what, stock, ours);
   }

   public static void checkSame(int family, Object stock, Object ours, String what) {
      check(family, stock == ours, what, stock, ours);
   }

   static long diffs() {
      long d = 0L;
      for (int i = 0; i < NAMES.length; i++) {
         d += DIFFS.get(i);
      }
      return d;
   }

   private static final java.util.concurrent.atomic.AtomicLongArray EXTRA = new java.util.concurrent.atomic.AtomicLongArray(64);

   /** devDsCheck: n writes a family makes beside the stock container's own, with the key constantly on (the KEEP forms of a check or an alternation are not counted), in the route. */
   public static void extra(int family, int n) {
      if (routeOn) {
         EXTRA.addAndGet(family, n);
      }
   }

   private static final java.util.concurrent.atomic.LongAdder poolAsked = new java.util.concurrent.atomic.LongAdder(), poolEmpty = new java.util.concurrent.atomic.LongAdder(), poolSum = new java.util.concurrent.atomic.LongAdder();

   /** devDsCheck: one question whether a zombie waits in the reuse pool, with the pool's size at that moment (from load to the report). */
   public static void poolAsked(int size) {
      poolAsked.increment();
      poolSum.add(size);
      if (size == 0) {
         poolEmpty.increment();
      }
   }

   /** pzopt-bench.out's ds_check line. */
   public static String describe() {
      StringBuilder b = new StringBuilder();
      b.append(CHECK ? "on" : "off").append(", diffs ").append(diffs());
      if (!Config.DS_VARIANTS.isEmpty()) {
         b.append(", variants ").append(Config.DS_VARIANTS);
      }
      for (int i = 0; i < NAMES.length; i++) {
         if (CHECKED.get(i) != 0L) {
            b.append(", ").append(NAMES[i]).append(' ').append(CHECKED.get(i)).append('/').append(DIFFS.get(i));
         }
      }
      if (CHECK) {
         b.append(" | extra writes in the route");
         for (int i = 0; i < NAMES.length; i++) {
            if (EXTRA.get(i) != 0L) {
               b.append(", ").append(NAMES[i]).append(' ').append(EXTRA.get(i));
            }
         }
      }
      long asked = poolAsked.sum();
      if (asked != 0L) {
         b.append(" | reuse pool asked ").append(asked).append(" empty ").append(poolEmpty.sum()).append(" mean size ").append(poolSum.sum() / asked);
      }
      return b.toString();
   }

   // ---- devDsCost: what one call of each site costs, stock and replaced, in the running game ----
   // Every site is wrapped in costBegin / costEnd. Calls are counted per thread; every 64th call of a site on a thread is timed
   // (System.nanoTime round it; an empty pair's cost is measured at the report and printed beside it, the difference between
   // the two arms does not contain it). The arm is the family's phase at the call, so one run with devGtAlternateKeys=dsFast
   // prices every site both ways. Samples above 20 us (a descheduled thread, a GC pause) are counted apart.

   public static final boolean COST = Config.DEV_DS_COST;
   public static final int S_SNAPSHOT_GET = 0;
   public static final int S_SNAPSHOT_FILL = 1;
   public static final int S_STATE_CLEAN = 2;
   public static final int S_ECS = 3;
   public static final int S_REUSED = 4;
   public static final int S_MOVE_MEMBER = 5;
   public static final int S_ACTION_STACK = 6;
   public static final int S_POOL_ALLOC = 7;
   public static final int S_POOL_RELEASE = 8;
   public static final int S_TRAITS = 9;
   public static final int S_STATS_GET = 10;
   public static final int S_STATS_SET = 11;
   public static final int S_OBJECT_LIST = 12;
   public static final int S_LEVEL_DATA = 13;
   public static final int S_VOCALS = 14;
   public static final int S_ITEM_TAGS = 15;
   public static final int S_PROGRAM_ID = 16;
   public static final int S_RING_ADD = 17;
   public static final int S_RING_RUN = 18;
   public static final int S_SPLASH = 19;
   public static final int S_SPRITE_FLAGS = 20;
   public static final int S_TILE_WHY = 21;
   public static final int S_BUCKET_ADD = 22;
   public static final int S_SHADER_SET = 23;
   public static final int S_SHADER_COPY = 24;
   public static final int S_UNIFORMS = 25;
   public static final int S_TILE_PROPS = 26;
   public static final int S_LUA_FUNCTION = 27;
   public static final int S_OWN_HORDE = 28;
   public static final int S_OWN_PPL = 29;
   public static final int S_OWN_SCHED = 30;
   public static final int S_CHUNK_LISTS = 31;
   public static final int S_SHADER_BY_ID = 32;
   public static final int S_KEY_BINDINGS = 33;
   public static final int S_SCRIPT_BUCKET = 34;
   public static final int S_OBJECT_POOLS = 35;
   public static final int S_MATRIX_STACKS = 36;
   public static final int S_STREAM_POOLS = 37;
   public static final int S_STATE_PARAMS = 38;
   public static final int S_TILE_PROPERTIES = 39;
   public static final int S_SHARED_TEXTURES = 40;
   public static final int S_ACTION_TAGS = 41;
   public static final int S_ACTION_EVENTS = 42;
   public static final int S_ANIM_EVENTS = 43;
   public static final int S_TRACKS = 44;
   public static final int S_ANIM_NODES = 45;
   public static final int S_SHARED_CHUNKS = 46;
   public static final int S_META_ROOMS = 47;
   public static final int S_KEYFRAMES = 48;
   public static final int S_MODULES = 49;
   public static final int S_FIND_ITEM = 50;
   public static final int S_SCRIPT_FULL = 51;
   public static final int S_SCRIPT_CLOTHING = 52;
   public static final int S_FENCES = 53;
   public static final int S_TEXTS = 54;
   public static final int S_ANIMAL_DEFS = 55;
   private static final String[] SITES = {"snapshot.get", "snapshot.fill", "snapshot.cleanState", "ecs.tryGet", "reused.isReused", "moveMember.contains", "actionStack.isEmpty", "pool.alloc", "pool.release", "traits.get", "stats.get", "stats.set", "objectList.walk", "levelData.get", "vocals.add", "itemTags.has", "programId.get", "ringOps.add", "ringOps.walk", "splash.ask", "spriteFlags.onFloor", "spriteFlags.why", "buckets.add", "shaderParams.set", "shaderParams.copy", "uniforms.get", "tileProps.id", "luaFunction.get", "own.horde", "own.ppl", "own.sched", "chunkLists.add", "shaderById.get", "keyBindings.get", "scriptBucket.get", "objectPools.alloc", "matrixStacks.push", "streamPools.take", "stateParams.get", "tileProperties.get", "sharedTextures.get", "actionTags.overlap", "actionEvents.contains", "animEvents.listeners", "liveTracks.clear", "animState.nodes", "sharedChunks", "metaCell.rooms", "keyframes.byBone", "modules.getModule", "modules.findItem", "script_full_type", "script_clothing", "bent_fences", "translations", "animal_defs"};
   private static final int[] SITE_FAMILY = {F_SNAPSHOT, F_SNAPSHOT, F_SNAPSHOT, F_ECS, F_REUSED, F_MOVE_MEMBER, F_ACTION_STACK, F_POOL, F_POOL, F_TRAITS, F_STATS, F_STATS, F_OBJECT_LIST, F_LEVEL_DATA, F_VOCALS, F_ITEM_TAGS, F_PROGRAM_ID, F_RING_OPS, F_RING_OPS, F_SPLASH, F_SPRITE_FLAGS, F_SPRITE_FLAGS, F_BUCKETS, F_SHADER_PARAMS, F_SHADER_PARAMS, F_UNIFORMS, F_TILE_PROPS, F_LUA_FUNCTION, F_OWN, F_OWN, F_OWN, F_CHUNK_LISTS, F_SHADER_BY_ID, F_KEY_BINDINGS, F_SCRIPT_BUCKET, F_OBJECT_POOLS, F_MATRIX_STACKS, F_STREAM_POOLS, F_STATE_PARAMS, F_TILE_PROPERTIES, F_SHARED_TEXTURES, F_ACTION_TAGS, F_ACTION_EVENTS, F_ANIM_EVENTS, F_TRACKS, F_ANIM_NODES, F_SHARED_CHUNKS, F_META_ROOMS, F_KEYFRAMES, F_MODULES, F_MODULES, F_SCRIPT_NAMES, F_SCRIPT_NAMES, F_STATIC_NAMES, F_STATIC_NAMES, F_STATIC_NAMES};
   private static final int EVERY = 64;
   private static volatile boolean live; // the route window

   private static final class Cost {
      final String thread = Thread.currentThread().getName();
      final long[] calls = new long[SITES.length * 2], timed = new long[SITES.length * 2], ns = new long[SITES.length * 2], slow = new long[SITES.length * 2];
      int tick = (int)(System.nanoTime() & 63L);

      Cost() {
         COSTS.add(this);
      }
   }

   private static final java.util.concurrent.ConcurrentLinkedQueue<Cost> COSTS = new java.util.concurrent.ConcurrentLinkedQueue<>();
   private static final ThreadLocal<Cost> COST_TL = ThreadLocal.withInitial(Cost::new);
   private static long frames0, frames1; // route frames with the first alternation group on / off

   /** A call of {@code site} starts: 0 when it is not timed. */
   public static long costBegin(int site) {
      if (!live) {
         return 0L;
      }
      Cost c = COST_TL.get();
      c.calls[site * 2 + (phase(SITE_FAMILY[site]) ? 1 : 0)]++;
      return (++c.tick & EVERY - 1) == 0 ? System.nanoTime() : 0L;
   }

   public static void costEnd(int site, long t) {
      if (t == 0L) {
         return;
      }
      long d = System.nanoTime() - t;
      Cost c = COST_TL.get();
      int k = site * 2 + (phase(SITE_FAMILY[site]) ? 1 : 0);
      if (d > (site == S_OBJECT_LIST ? 2000000L : 20000L)) {
         c.slow[k]++;
      } else {
         c.timed[k]++;
         c.ns[k] += d;
      }
   }

   /** Game thread, GtAb.frame: {@code on} = the first alternation group's phase of the frame that starts. */
   static void costFrame(boolean on) {
      if (EACH) {
         eachFrame();
      }
      if (live) {
         if (on) {
            frames1++;
         } else {
            frames0++;
         }
      }
   }

   // dsRingOps alternating: the render thread's time for one frame's world draws (build + runs), per frame, with the form it used
   private static int[] ringUs10 = new int[0];
   private static boolean[] ringForm = new boolean[0];
   private static int ringFrames;

   /** Render thread, RingStats.end of the world state. */
   static void ringFrame(long ns) {
      if (!RING_OPS || !ALT || !routeOn || ringFrames >= 200000) {
         return;
      }
      if (ringFrames == ringUs10.length) {
         ringUs10 = java.util.Arrays.copyOf(ringUs10, Math.max(8192, ringFrames * 2));
         ringForm = java.util.Arrays.copyOf(ringForm, ringUs10.length);
      }
      ringUs10[ringFrames] = (int)(ns / 100L);
      ringForm[ringFrames++] = ringNow;
   }

   /** Render thread: the form of the buffer that begins (SpriteRenderer.RingBuffer.begin). */
   public static boolean ringForm() {
      return ringNow = ringOpsOn();
   }

   private static boolean ringNow;
   private static volatile boolean routeOn;

   private static void writeRing(java.io.File dir) {
      int n = ringFrames;
      if (n == 0) {
         return;
      }
      StringBuilder b = new StringBuilder("# one line a frame: form (1 = replaced) and the world draws' render-thread time, 0.1 us\n");
      for (int i = 0; i < n; i++) {
         b.append(ringForm[i] ? '1' : '0').append(' ').append(ringUs10[i]).append('\n');
      }
      try {
         java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-dsring.out").toPath(), b.toString());
      } catch (java.io.IOException e) {
         Log.warn("ds: could not write pzopt-dsring.out: " + e);
      }
   }

   /** Harness: the route starts / ends. */
   static void route(boolean on) {
      live = on && COST;
      routeOn = on;
      if (TRACE) {
         pzopt.ds.Traced.route = on;
      }
   }

   private static final boolean TRACE = System.getProperty("pzopt.dsRewrite", "").contains(":trace");

   private static double emptyPair() {
      long sum = 0L;
      for (int r = 0; r < 20; r++) {
         sum = 0L;
         for (int i = 0; i < 20000; i++) {
            long t = System.nanoTime();
            sum += System.nanoTime() - t;
         }
      }
      return sum / 20000.0;
   }

   /** pzopt-ds.out: site, arm, calls a frame, ns a call (timer included), timed samples, slow samples. */
   static void writeCost(java.io.File dir) {
      writeRing(dir);
      writeEach(dir);
      if (!COST) {
         return;
      }
      int n = SITES.length * 2;
      StringBuilder b = new StringBuilder();
      b.append("# empty timer pair ").append(String.format(java.util.Locale.ROOT, "%.1f", emptyPair())).append(" ns; frames stock ").append(frames0).append(" replaced ").append(frames1).append('\n');
      b.append("thread\tsite\tarm\tcalls\tcalls_per_frame\tns_per_call_raw\ttimed\tslow\n");
      java.util.TreeMap<String, long[][]> by = new java.util.TreeMap<>();
      for (Cost c : COSTS) {
         String name = c.thread.replaceAll("[0-9]+", "#");
         for (String key : new String[] {name, "ALL"}) {
            long[][] t = by.computeIfAbsent(key, k -> new long[4][n]);
            for (int i = 0; i < n; i++) {
               t[0][i] += c.calls[i];
               t[1][i] += c.timed[i];
               t[2][i] += c.ns[i];
               t[3][i] += c.slow[i];
            }
         }
      }
      for (java.util.Map.Entry<String, long[][]> e : by.entrySet()) {
         long[][] t = e.getValue();
         for (int i = 0; i < n; i++) {
            if (t[0][i] != 0L) {
               long f = EACH ? FAMILY_FRAMES[i & 1][SITE_FAMILY[i / 2]] : (i & 1) == 1 ? frames1 : frames0;
               b.append(e.getKey()).append('\t').append(SITES[i / 2]).append('\t').append((i & 1) == 1 ? "replaced" : "stock").append('\t').append(t[0][i]).append('\t')
                  .append(f == 0L ? "-" : String.format(java.util.Locale.ROOT, "%.1f", (double)t[0][i] / f)).append('\t')
                  .append(t[1][i] == 0L ? "-" : String.format(java.util.Locale.ROOT, "%.2f", (double)t[2][i] / t[1][i])).append('\t').append(t[1][i]).append('\t').append(t[3][i]).append('\n');
            }
         }
      }
      try {
         java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-ds.out").toPath(), b.toString());
      } catch (java.io.IOException e) {
         Log.warn("ds: could not write pzopt-ds.out: " + e);
      }
   }
}
