package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.Inflater;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import zombie.characters.IsoGameCharacter;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoDepthHelper;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.weather.ClimateManager;

/**
 * realTrees: the game's trees as 3D models. All eleven kinds in all eight sizes, grown with TreeGen (github.com/SamG-Coder/ProcThreeTree, MIT) and fitted to the
 * game's own pictures in height, outline, trunk and colours (harness/realtrees; media/ui/pzopt/trees/PROVENANCE.txt).
 *
 * <p>Only the picture changes. The tree stays the game's IsoTree: growing, seasons, chopping, collision, saves. While a tree has a model it is never baked into a
 * chunk texture (FBORenderCell.isTreeRenderedEveryFrame); IsoTree.render hands it over here (add), and everything of a view is drawn, instanced, at the place in
 * the frame where the see-through things begin (begin). Depth is the game's, so walls, cars and people hide a tree and stand before it as they do with the pictures.
 *
 * <p>Trees move by pzopt.Air: the clock, the wind, its gusts and its shelter of the liquid blood, the rain, the hair and the grass. A stem is a damped spring
 * (step): slow when tall, slower when wet or under snow, pushed by the square of the wind's speed on what leaves it has. Boughs and leaves follow the same wind
 * at their own place on the GPU (RealTreesGlsl). An axe, a shove, somebody brushing past give it a push.
 *
 * <p>realBushes: the same for the game's bushes (f_bushes_1, NatureBush: sixteen kinds in two sizes), a setting and a pack of their own. A bush is a plain IsoObject:
 * FBORenderCell.calculateObjectRenderLayer keeps it out of the chunk textures (hasBush), FBORenderCell.renderTranslucent hands it over (bush). Whoever walks through
 * one bends it aside (passed), and it swings back.
 */
public final class RealTrees {
   private RealTrees() {
   }

   private static final String[] SPECIES = {"americanholly", "canadianhemlock", "virginiapine", "riverbirch", "cockspurhawthorn", "dogwood", "carolinasilverbell",
      "yellowwood", "easternredbud", "redmaple", "americanlinden"};
   private static final int EVERGREEN = 3; // the first three
   static final int STAGES = 8, SPRING = 2, SNOW = 1, SUMMER = 3, AUTUMN = 5;
   static final int TREE_MODELS = SPECIES.length * STAGES, BUSHES = 16, BUSH_MODELS = BUSHES * 2;
   static final int TURNS = 6;
   static final int CROP_MODELS = 22, CROP = 1000; // the fields' plants; what is added to the number of a vegetation_farm_01 sprite
   private static final float BUSH_FOOT = 0.11F; // squares: the pictures' bushes stand 7 px in front of the middle of theirs
   private static final int VERTEX = 20, FLOATS = 24; // bytes a vertex, floats an instance
   // harness/realtrees/glview.py TONE: the models' colours are fitted under this light
   private static final float[] KEY = {-0.45F, 0.25F, 0.86F, 0.6F}, TONE = {0.5F, 0.85F, 0.5F, 0.45F};

   /** One tree model: a kind in one of its sizes. */
   static final class Model {
      Kind kind;
      int species, stage;
      float size, height, reach, stem;
      final float[] bark = new float[3];
      int barkArt, leafArt, bloomArt;
      final float[] season = new float[24]; // colour and share of the leaves, six seasons
      final int[] lod = new int[12]; // first index, wood indices, leaf indices, base vertex, three levels
      float wide, from, trunk, cone; // for the liquid: how far most of its leaves reach, where they begin (of its height), its trunk's radius; its top third's width over the lowest third's
      final int[] words = new int[6]; // LiquidPlants.word by season, 0 not worked out yet
   }

   /** The files' contents. */
   static final class Pack {
      final Model[] models;
      ByteBuffer vertices, indices;
      int count;
      ByteBuffer art;
      int layers, artSize, artMips;

      Pack(int models) {
         this.models = new Model[models];
      }
   }

   /** Trees or bushes: a setting, a pack and its place on the graphics card. */
   static final class Kind {
      final String name, models, art;
      final int first, count, stages; // its models' place among all
      volatile Pack pack;
      volatile boolean ready, failed, loading; // ready: in the graphics card's memory
      boolean shown; // game thread: this frame they are models
      int vao, vbo, ibo, artTex;

      Kind(String name, String models, String art, int first, int count, int stages) {
         this.name = name;
         this.models = models;
         this.art = art;
         this.first = first;
         this.count = count;
         this.stages = stages;
      }

      /** Game thread, once a frame: the setting; true when it switched. */
      boolean turn(boolean setting) {
         boolean want = setting && Overrides.enabled() && !this.failed && !broken && !CoreGl.legacyGl();
         if (want && !this.ready) {
            load(this);
         }
         boolean now = want && this.ready;
         boolean switched = now != this.shown;
         this.shown = now;
         return switched;
      }
   }

   static final Kind TREES = new Kind("trees", "trees.bin", "treeart.bin", 0, TREE_MODELS, STAGES);
   static final Kind BUSH = new Kind("bushes", "bushes.bin", "bushart.bin", TREE_MODELS, BUSH_MODELS, 2);
   static final Kind CROPS = new Kind("crops", "crops.bin", null, TREE_MODELS + BUSH_MODELS, CROP_MODELS, 1);
   static final int PLANT_MODELS = 56, PLANT = 2000, FERN = 3000; // ferns and wild flowers; what is added to the number of a d_plants_1, a d_generic_1 sprite
   static final Kind PLANTS = new Kind("ferns and flowers", "plants.bin", null, TREE_MODELS + BUSH_MODELS + CROP_MODELS, PLANT_MODELS, 1);
   static final int FLOWERS = 40; // the first so many of the plants are flowers and shoots, the others ferns
   static final int GARDEN_MODELS = 36, HEDGES = 14, ORNAMENT = 4000; // hedges, clipped bushes, flowerbeds; the first so many are stiff; what is added to the number of a vegetation_ornamental_01 sprite
   static final Kind GARDEN = new Kind("garden plants", "garden.bin", null, TREE_MODELS + BUSH_MODELS + CROP_MODELS + PLANT_MODELS, GARDEN_MODELS, 1);
   static final int VINE_MODELS = 48; // bare, summer, autumn; four stages; two for a west wall, two for a north wall
   static final Kind VINES = new Kind("wall vines", "vines.bin", null, TREE_MODELS + BUSH_MODELS + CROP_MODELS + PLANT_MODELS + GARDEN_MODELS, VINE_MODELS, 1);
   static final int FARM_MODELS = 397, PLOT = 10000; // the player's crops, every stage; what is added to health * 1000 + sheet * 200 + the number of their pictures
   static final Kind FARM = new Kind("plot crops", "farm.bin", null, TREE_MODELS + BUSH_MODELS + CROP_MODELS + PLANT_MODELS + GARDEN_MODELS + VINE_MODELS, FARM_MODELS, 1);
   private static final Model[] MODELS = new Model[TREE_MODELS + BUSH_MODELS + CROP_MODELS + PLANT_MODELS + GARDEN_MODELS + VINE_MODELS + FARM_MODELS]; // of every kind that is ready

   /** What a tree sprite shows: model x 6 + season; -1 nothing of ours. */
   private static final ConcurrentHashMap<IsoSprite, Integer> LOOKS = new ConcurrentHashMap<>();
   private static final ConcurrentHashMap<IsoSprite, Integer> BUSH_SPRITES = new ConcurrentHashMap<>(); // the number of a f_bushes_1 sprite; -1 none
   private static volatile boolean broken; // drawing failed: all off for the session
   private static int epoch; // counts the switches (FBORenderCell re-bakes on one)

   // --------------------------------------------------------------------------------------------------------------- game thread

   /** FBORenderCell, the frame's start: the switch, the loading, the weather. */
   public static void frameStart(int playerIndex) {
      current = null;
      holding = false;
      if (playerIndex != 0) {
         return;
      }
      if (TREES.turn(Config.REAL_TREES) | BUSH.turn(Config.REAL_BUSHES) | CROPS.turn(Config.REAL_CROPS) | PLANTS.turn(Config.REAL_PLANTS) | GARDEN.turn(Config.REAL_GARDEN) | VINES.turn(Config.REAL_VINES) | FARM.turn(Config.REAL_CROPS)) {
         epoch++;
      }
      if (shown()) {
         weather();
      }
      if (lowShown()) {
         walkers();
      }
   }

   /** Changes whenever the trees switch between pictures and models: the chunk textures then hold too many or too few. */
   public static int epoch() {
      return epoch;
   }

   /** Is this tree drawn as a model this frame? */
   public static boolean has(IsoTree t) {
      return TREES.shown && state(t).look >= 0;
   }

   private static float wet; // rain on the trees, 0..1
   private static int batchFrame = -1, batchPlayer = -1;
   private static volatile Batch current; // (read by the threads that record the see-through pass)
   private static long batches;
   private static final ArrayList<Batch> FREE = new ArrayList<>();
   private static long frames, drawnTrees, drawnTriangles, faded, cleared, pushes, outlinesDrawn; // (stats)

   private static void weather() {
      ClimateManager cm = ClimateManager.getInstance();
      float rain = cm != null && cm.isRaining() ? cm.getRainIntensity() : 0F;
      wet = Math.max(0F, Math.min(1F, wet + Air.dt * (rain > 0F ? (0.02F + 0.1F * rain) * (1F - wet) : -0.004F)));
      liquidRain = Liquid.rainOn() && LiquidPlants.on();
      gusty = liquidRain && LiquidPlants.on() ? rain : 0F;
      LiquidPlants.rain(rain, Air.dt);
   }

   private static boolean liquidRain; // the falling rain is the liquid's: it wets what stands in the open, runs off the leaves, shakes light plants
   private static float gusty; // how hard it falls then

   /** Are any plants models now? */
   static boolean shown() {
      return TREES.shown || VINES.shown || lowShown();
   }

   /** Will some be, by the settings? */
   static boolean wanted() {
      return !broken && (Config.REAL_TREES || Config.REAL_BUSHES || Config.REAL_CROPS || Config.REAL_PLANTS || Config.REAL_GARDEN || Config.REAL_VINES);
   }

   /** What stands on a square of the ground floor, for the liquid (LiquidPlants.word): the tree, else the tallest plant, else a vine on its wall. 0: no model. */
   static int liquidWord(IsoGridSquare q) {
      int best = 0, vine = 0;
      for (int i = 0, n = q.getObjects().size(); i < n; i++) {
         IsoObject o = q.getObjects().get(i);
         if (o == null) {
            continue;
         }
         State s = o instanceof IsoTree t ? has(t) ? state(t) : null : hasBush(o) ? bushState(o) : null;
         if (s != null && s.look >= 0) {
            int w = word(MODELS[s.look / 6], s.look % 6);
            if (o instanceof IsoTree) {
               return w;
            }
            best = (w & 127) > (best & 127) ? w : best;
         } else if (hasVine(o)) {
            for (int k = 0; k < o.attachedAnimSprite.size(); k++) {
               int v = o.attachedAnimSprite.get(k) == null ? -1 : vineNumber(o.attachedAnimSprite.get(k).parentSprite);
               for (int side = 0; side < 2 && v >= 0; side++) {
                  if (vine(v, side) >= 0) {
                     Model m = MODELS[VINES.first + vine(v, side)];
                     int had = vine & 127, tall = Math.round(Math.min(2.45F, m.height) * 10F);
                     vine = vine & ~127 | LiquidPlants.word(Math.max(had, tall) * 0.1F, 0.5F, 0F, 0F, 5F, LiquidPlants.VINE) | (side == 0 ? LiquidPlants.NORTH : LiquidPlants.WEST);
                  }
               }
            }
         }
      }
      return best != 0 ? best : vine;
   }

   static int word(Model m, int season) {
      if (m == null) {
         return 0;
      }
      int w = m.words[season];
      if (w == 0) {
         float share = m.season[season * 4 + 3], dense = m.kind == TREES ? m.species < EVERGREEN ? 1.2F : 0.15F + 0.55F * share : m.kind == BUSH ? 0.35F + 1.65F * share : m.kind == GARDEN && m.species < HEDGES ? 5F : m.kind == CROPS || m.kind == FARM ? 1.2F : 2F;
         m.words[season] = w = LiquidPlants.word(m.height, m.wide, m.from, m.trunk, dense, m.kind == GARDEN && m.species < HEDGES ? LiquidPlants.STRAIGHT : m.cone < 0.6F ? LiquidPlants.CONE : LiquidPlants.ROUND);
      }
      return w;
   }

   /** FBORenderCell, before the threads that record the view's see-through objects start (tileRecordParallel): they hand their bushes over from then on. */
   public static void prepare(int playerIndex) {
      if (!TREES.shown && !lowShown() && !VINES.shown) {
         current = null;
         holding = false;
         return;
      }
      int frame = IsoWorld.instance.getFrameNo();
      if (frame == batchFrame && playerIndex == batchPlayer && current != null) {
         return;
      }
      batchFrame = frame;
      batchPlayer = playerIndex;
      again = null;
      holding = false;
      if (Config.PLANT_HOLD && holds(playerIndex)) {
         again = new Again(kept, playerIndex);
         holding = true;
         current = kept;
         heldFrames++;
         return;
      }
      Batch b;
      synchronized (FREE) {
         b = FREE.isEmpty() ? new Batch() : FREE.remove(FREE.size() - 1);
      }
      PLANT_SUN = PlantLight.on() && !PlantLight.failed && SunShadow.enabled();
      sunLeft = 120;
      b.set(playerIndex);
      b.serial = ++batches;
      current = b;
      frames++;
      if (Config.PLANT_HOLD) {
         b.users.set(1); // (ours)
         if (kept != null) {
            kept.leave();
         }
         kept = b;
         keptEpoch = epoch;
         keptNs = System.nanoTime();
      }
   }

   // ------------------------------------------------------------------------------------- plantHold: the list kept between two walks

   private static final long HOLD_NS = 1_000_000_000L / 60, HOLD_TOLERANCE_NS = 2_000_000L;
   static final float HOLD_REACH = 96F; // how far beyond the screen's edge a kept list goes (before the zoom: 16 ms at 120 km/h are 50)
   private static Batch kept; // the last walk's plants
   private static int keptEpoch;
   private static long keptNs;
   private static volatile boolean holding; // this frame draws them again
   private static Again again;
   private static double gone; // GameTime's multiplier summed since the last walk
   private static volatile float catchUp = 1F;
   private static long heldFrames;

   /**
    * plantHold: may this frame draw the plants of the last walk again, from where the camera is now? The walk (every see-through square of the view: light,
    * fading, the stems' motion, one row each) runs 60 times a second, in a frame without a game step where there is one; what the picture needs every frame,
    * the camera, the wind's clock and the trembling leaves, are the shaders' own. Anything that is not a plant is still drawn every frame.
    */
   private static boolean holds(int playerIndex) {
      float now = zombie.GameTime.getInstance().getMultiplier();
      gone += now;
      long age = System.nanoTime() - keptNs;
      Batch k = kept;
      boolean ok = k != null && zombie.characters.IsoPlayer.numPlayers == 1 && keptEpoch == epoch && age < HOLD_NS * 2 - HOLD_TOLERANCE_NS
         && (age < HOLD_NS - HOLD_TOLERANCE_NS || SimCap.stepNow() && ExtraFrame.keepsStepState())
         && k.zoom0 == Core.getInstance().getZoom(playerIndex) && k.screenW == IsoCamera.getScreenWidth(playerIndex) && k.screenH == IsoCamera.getScreenHeight(playerIndex)
         && Math.abs(k.offX0 - IsoCamera.getOffX()) < HOLD_REACH - 24F && Math.abs(k.offY0 - IsoCamera.getOffY()) < HOLD_REACH - 24F;
      if (!ok) {
         catchUp = now > 0F ? (float)Math.max(1.0, Math.min(16.0, gone / now)) : 1F;
         gone = 0.0;
      }
      return ok;
   }

   /** plantHold: this frame's plants are the last walk's (FBORenderCell leaves out what is nothing but plants, and asks for no other). */
   public static boolean holding() {
      return holding;
   }

   /** plantHold: how many frames' worth of fading this walk makes up for. */
   public static float catchUp() {
      return Config.PLANT_HOLD ? catchUp : 1F;
   }

   /** plantHold: does this object need nothing but its model (it is a plant, and it is one now)? */
   public static boolean onlyModel(IsoObject o) {
      if (o instanceof IsoTree t) {
         return has(t);
      }
      return o.getClass() == IsoObject.class && o.pzoptReal instanceof State s && s.look >= 0 && s.same(o) && MODELS[s.look / 6] != null && MODELS[s.look / 6].kind.shown;
   }

   /** The last walk's plants from where the camera is in this frame. */
   private static final class Again extends TextureDraw.GenericDrawer {
      private final Batch batch;
      private final float offX, offY, d0, windX, windY, clock, gustU, gustV;
      boolean queued, late;

      Again(Batch b, int playerIndex) {
         this.batch = b;
         this.offX = IsoCamera.getOffX();
         this.offY = IsoCamera.getOffY();
         this.d0 = IsoDepthHelper.getSquareDepthData((int)Math.floor(IsoCamera.frameState.camCharacterX), (int)Math.floor(IsoCamera.frameState.camCharacterY), b.ox, b.oy, 0F).depthStart;
         this.windX = Air.windX;
         this.windY = Air.windY;
         this.clock = (float)(Air.time % 512.0);
         this.gustU = Air.gust[0];
         this.gustV = Air.gust[1];
      }

      @Override
      public void render() {
         Batch b = this.batch;
         b.offX = this.offX;
         b.offY = this.offY;
         b.d0 = this.d0;
         b.windX = this.windX;
         b.windY = this.windY;
         b.clock = this.clock;
         b.gust[0] = this.gustU;
         b.gust[1] = this.gustV;
         b.render(false);
      }

      @Override
      public void postRender() {
         this.batch.leave();
      }
   }

   /** FBORenderCell, before a view's see-through objects: the trees and bushes of the view are drawn here, whatever is added until the frame ends. */
   public static void begin(int playerIndex) {
      prepare(playerIndex);
      Batch b = current;
      if (holding) {
         if (!again.queued) {
            again.queued = true;
            b.users.incrementAndGet();
            GpuSections.begin("realTrees");
            SpriteRenderer.instance.drawGeneric(again);
            GpuSections.end("realTrees");
         }
         return;
      }
      if (b == null || b.queued) {
         return;
      }
      b.queued = true;
      b.users.incrementAndGet();
      GpuSections.begin("realTrees");
      SpriteRenderer.instance.drawGeneric(b);
      GpuSections.end("realTrees");
   }

   /** FBORenderCell, after a view's last level: what is see-through of its trees, over everything that stands behind them (and hiding none of it). */
   public static void end(int playerIndex) {
      Batch b = current;
      if (holding) {
         if (again.queued && !again.late && b.see) {
            again.late = true;
            b.users.incrementAndGet();
            GpuSections.begin("realTreesFaded");
            SpriteRenderer.instance.drawGeneric(new Late(b));
            GpuSections.end("realTreesFaded");
         }
         return;
      }
      if (b == null || !b.queued || playerIndex != batchPlayer || b.late != null || batchFrame != IsoWorld.instance.getFrameNo()) {
         return;
      }
      b.late = new Late(b);
      b.users.incrementAndGet();
      GpuSections.begin("realTreesFaded");
      SpriteRenderer.instance.drawGeneric(b.late);
      GpuSections.end("realTreesFaded");
   }

   /**
    * IsoTree.render: this tree in this frame. False: it has no model, the game draws it.
    * @param stencil the round see-through part of the picture near the player applies to it: {@code fade} is its alpha in there
    * @param crown the alpha of its crown (a big tree's crown goes when the player aims or stands by a house), the stem stays
    */
   public static boolean add(IsoTree t, float x, float y, float z, ColorInfo c, boolean stencil, float fade, float crown, ColorInfo highlight) {
      Batch b = current;
      if (!TREES.shown || b == null) {
         return false;
      }
      State s = state(t);
      if (s.look < 0) {
         return false;
      }
      if (holding) {
         return true;
      }
      Model m = MODELS[s.look / 6];
      int season = s.look % 6;
      if (b.outside(m, x, y, z)) {
         return true;
      }
      if (stencil && (fade > 0.995F || !b.nearRound(m, x, y, z))) {
         stencil = false; // (the see-through round, an ellipse in the middle of its square, does not reach this one)
      }
      s.snow = s.snowed || t.isUseSnowSprite(); // (the game keeps the tree's sprite in the snow and puts the snowy one in its place as it draws)
      s.move(t, m, m.season[season * 4 + 3]);
      float px = m.height * 78.38F / b.zoom, near = s.lod == 0 ? 440F : 520F, mid = s.lod == 2 ? 200F : 170F;
      s.lod = px >= near ? 0 : px >= mid ? 1 : 2;
      boolean bloom = season == SPRING && m.bloomArt != m.leafArt;
      Item i = new Item();
      // where the player does not see it is black: an outline is all it needs
      boolean black = Math.max(c.r, Math.max(c.g, c.b)) < 0.02F;
      int dev = Config.DEV_REAL_TREES % 10;
      if (dev == 2 && black) {
         return true;
      }
      stencil &= dev != 3;
      int lod = dev == 5 ? 2 : black ? Math.max(s.lod, px >= 520F ? 1 : 2) : s.lod;
      i.group = group(s.look / 6, lod, bloom ? 1 : 0);
      i.faint = fade < 0.35F && dev != 6;
      i.veil = i.faint ? group(s.look / 6, 2, i.group & 3) : i.group; // (a twentieth of its colour is left in the round: the lightest level will do)
      i.order = x + y;
      i.stencil = stencil;
      i.fade = fade;
      i.clear = c.a * crown < 0.995F;
      float[] f = i.data;
      f[0] = x + 0.5F - b.ox;
      f[1] = y + 0.5F - b.oy;
      f[2] = z * 2.44949F;
      f[3] = s.turn * (6.2831855F / TURNS);
      i.outline = (s.look * TURNS) + s.turn;
      i.black = black && highlight == null && dev != 6;
      f[4] = c.r;
      f[5] = c.g;
      f[6] = c.b;
      f[7] = c.a * crown;
      f[8] = s.bx;
      f[9] = s.by;
      f[10] = s.shelter;
      f[11] = crown < 0.995F ? m.stem : 0F;
      System.arraycopy(m.season, season * 4, f, 12, 4);
      f[16] = s.wet();
      i.liquid(b, s, m, m.season[season * 4 + 3], x, y, z, black);
      f[17] = s.snow ? 1F : 0F;
      f[18] = highlight == null ? 0F : 0.5F;
      f[19] = s.shake;
      if (!black) {
         s.light(f, m, t.square, 0.35F * m.season[season * 4 + 3]);
      }
      if (highlight != null) {
         b.flat[0] = highlight.r;
         b.flat[1] = highlight.g;
         b.flat[2] = highlight.b;
      }
      b.add(i);
      return true;
   }

   /** IsoTree.WeaponHitEffects: an axe (or whatever it is) hits the stem. */
   public static void hit(IsoTree t, IsoGameCharacter by) {
      if (TREES.shown && by != null && t.square != null) {
         State s = state(t);
         if (s.look >= 0) {
            s.push(MODELS[s.look / 6], t.square.x + 0.5F - by.getX(), t.square.y + 0.5F - by.getY(), 0.30F, 5F);
         }
      }
   }

   /** What is drawn in one call: a model's level in one of four pictures (trees: 1 in blossom; bushes: 1 in bloom, 2 in full leaf). */
   private static int group(int model, int lod, int look) {
      return (model * 3 + lod) * 4 + look;
   }

   // ---------------------------------------------------------------------------------------------------------------- bushes

   /** FBORenderCell, what goes where in a chunk's bake: is this a bush that is drawn as a model (each frame, not baked)? */
   public static boolean hasBush(IsoObject o) {
      if (!lowShown() || o.sprite == null || o.square == null || o instanceof IsoTree) {
         return false;
      }
      int n = bushNumber(o.sprite);
      if (n < 0 || !(n >= PLOT ? FARM : n >= ORNAMENT ? GARDEN : n >= PLANT ? PLANTS : n >= CROP ? CROPS : BUSH).shown) {
         return false;
      }
      return !o.square.flattenGrassEtc && bushState(o).look >= 0;
   }

   /** FBORenderCell.renderTranslucent: could this one be ours? (cheap: only bushes have a state) */
   public static boolean isBush(IsoObject o) {
      return o.pzoptReal instanceof State && lowShown() && !(o instanceof IsoTree) && current != null;
   }

   /** tileRecordParallel: this plant is a model for certain, so a recording thread may take it (nothing of its picture is asked: whether that was ever drawn does not matter). */
   static boolean recordable(IsoObject o) {
      if (o.getClass() != IsoObject.class || !isBush(o) || !(o.pzoptReal instanceof State s) || s.look < 0 || !s.same(o)) {
         return false;
      }
      Model m = MODELS[s.look / 6];
      return m != null && m.kind.shown;
   }

   /** This bush in this frame, in the light of its square. False: the game draws it. */
   public static boolean bush(IsoObject o, ColorInfo c, float alpha, ColorInfo highlight) {
      Batch b = current;
      State s = bushState(o);
      if (b == null || s.look < 0) {
         return false;
      }
      Model m = MODELS[s.look / 6];
      if (m == null || !m.kind.shown) {
         return false;
      }
      if (holding) {
         return true;
      }
      boolean crop = m.kind == CROPS, solid = m.kind.art == null;
      IsoGridSquare q = o.square;
      if (alpha < 0.01F || b.outside(m, q.x, q.y, q.z)) {
         return true;
      }
      int season = s.look % 6, dev = Config.DEV_REAL_TREES % 10;
      boolean black = Math.max(c.r, Math.max(c.g, c.b)) < 0.02F;
      if (dev == 2 && black) {
         return true;
      }
      if (crop && hidden(q.x, q.y, (int)b.serial, black) && highlight == null) {
         return true;
      }
      if (s.in == b.serial) {
         return true; // (a recording that is done over asks again)
      }
      s.in = b.serial;
      s.snow = s.snowed || o.isUseSnowSprite();
      s.move(o, m, m.season[season * 4 + 3]);
      float px = m.height * 78.38F / b.zoom, near = s.lod == 0 ? 130F : 150F, mid = s.lod == 2 ? 62F : 54F;
      s.lod = solid ? b.zoom < 0.9F ? 0 : b.zoom < 1.85F ? 1 : 2 : px >= near ? 0 : px >= mid ? 1 : 2;
      Item i = new Item();
      i.group = i.veil = group(s.look / 6, black || dev == 5 ? 2 : s.lod, (s.flower ? 1 : 0) + (season == SUMMER ? 2 : 0));
      i.order = q.x + q.y;
      i.fade = 1F;
      i.clear = alpha < 0.995F;
      i.outline = -1; // (its lightest level is as light as an outline)
      float[] f = i.data;
      boolean garden = m.kind == GARDEN || m.kind == FARM; // (traced from their pictures: they stand as those do)
      float stiff = m.kind == FARM ? m.season[20] : garden && s.look / 6 < GARDEN.first + HEDGES ? 0.15F : 1F; // (a clipped hedge hardly gives, nor what is tied to stakes)
      float foot = solid ? 0.5F : 0.5F + BUSH_FOOT;
      f[0] = q.x + foot - b.ox;
      f[1] = q.y + foot - b.oy;
      f[2] = q.z * 2.44949F;
      f[3] = garden ? 0F : solid ? (s.turn & 1) * 3.1415927F : s.turn * (6.2831855F / TURNS); // (a crop's stalks are strips that face the camera)
      f[4] = c.r;
      f[5] = c.g;
      f[6] = c.b;
      f[7] = alpha;
      f[8] = s.bx * stiff;
      f[9] = s.by * stiff;
      f[10] = s.shelter;
      System.arraycopy(m.season, season * 4, f, 12, 4);
      f[16] = s.wet();
      i.liquid(b, s, m, 1F, q.x, q.y, q.z, black);
      f[17] = s.snow ? m.kind == GARDEN || m.kind == PLANTS && s.look / 6 >= PLANTS.first + FLOWERS ? 2F : 1F : 0F;
      f[19] = s.shake;
      if (!black) {
         s.light(f, m, q, m.kind == BUSH ? 1.4F / Math.max(m.reach, 0.3F) * m.season[season * 4 + 3] : 0F); // (a bush is small and as dark inside as a crown; what is solid shows its dark side by itself)
      }
      if (highlight != null) {
         f[18] = 0.5F;
         b.flat[0] = highlight.r;
         b.flat[1] = highlight.g;
         b.flat[2] = highlight.b;
      }
      b.add(i);
      return true;
   }

   // fields: when a crop on this square was last lit / black (a batch's number; one place for all squares 512 apart)
   private static final int[] LIT = new int[512 * 512], BLACK = new int[512 * 512];
   private static final int[] BEHIND = {1, 0, 0, 1, 1, 1, 2, 1, 1, 2, 2, 2, 2, 3, 3, 2, 3, 3};

   /**
    * A crop out of the player's sight that covers nothing but other black crops: black on black, not worth drawing. A crop is up to 2.3 squares tall, on the
    * screen that is over the squares up to three behind it. What stood there in the batches before this one decides, so whoever comes first does not matter.
    */
   private static boolean hidden(int x, int y, int now, boolean black) {
      (black ? BLACK : LIT)[(y & 511) << 9 | x & 511] = now;
      if (!black) {
         return false;
      }
      for (int i = 0; i < BEHIND.length; i += 2) {
         int k = (y - BEHIND[i + 1] & 511) << 9 | x - BEHIND[i] & 511;
         if (now - BLACK[k] > 4 || now - LIT[k] <= 4) {
            return false;
         }
      }
      return true;
   }

   private static State bushState(IsoObject o) {
      State s = o.pzoptReal instanceof State p ? p : null;
      if (s == null) {
         o.pzoptReal = s = new State();
      }
      if (!s.same(o)) {
         ArrayList<zombie.iso.sprite.IsoSpriteInstance> on = o.attachedAnimSprite;
         int n = on == null ? 0 : on.size();
         IsoSprite leaves = n > 0 ? on.get(0).parentSprite : null, flower = n > 1 ? on.get(1).parentSprite : null;
         IsoGridSquare q = o.square;
         s.sprite = o.sprite;
         s.leaves = leaves;
         s.flowers = flower;
         s.hung = n;
         int look = n > 2 ? -1 : bushLook(bushNumber(o.sprite), leaves == null ? -1 : bushNumber(leaves), flower == null ? -1 : bushNumber(flower), n);
         int crop = crop(bushNumber(o.sprite) - CROP);
         if (crop >= 0) {
            look = n > 0 ? -1 : (BUSH_MODELS + crop) * 12 + SUMMER * 2;
         }
         int plant = plant(bushNumber(o.sprite));
         if (plant >= 0) { // (its bloom hangs on it: the picture eight on)
            boolean bloom = n == 1 && plant >= 16 && leaves != null && bushNumber(leaves) == bushNumber(o.sprite) + 8 && plant < 40;
            look = n > 0 && !bloom ? -1 : (BUSH_MODELS + CROP_MODELS + plant) * 12 + SUMMER * 2 + (bloom ? 1 : 0);
         }
         int garden = garden(bushNumber(o.sprite));
         if (garden >= 0) {
            look = n > 0 ? -1 : (BUSH_MODELS + CROP_MODELS + PLANT_MODELS + garden) * 12 + SUMMER * 2 + 1; // (a bed's flowers are always there)
         }
         int plot = bushNumber(o.sprite) - PLOT;
         if (plot >= 0) { // (its season is its health)
            look = n > 0 ? -1 : (FARM.first - TREE_MODELS + farm(plot % 1000)) * 12 + plot / 1000 * 2 + 1;
         }
         s.look = look < 0 ? -1 : TREE_MODELS * 6 + (look >> 1);
         s.flower = (look & 1) != 0;
         s.snowed = false;
         s.place(q);
      }
      return s;
   }

   private static int bushNumber(IsoSprite s) {
      Integer n = BUSH_SPRITES.get(s);
      if (n == null) {
         BUSH_SPRITES.put(s, n = bushNumber(s.name));
      }
      return n;
   }

   /** The picture of a field (wheat 0-5, corn 32-39, soybeans 40-47) -> which of the crop models; -1 none (hay, straw). */
   static int crop(int n) {
      return n >= 0 && n < 6 ? n : n >= 32 && n < 48 ? n - 26 : -1;
   }

   /**
    * The number of a wild flower's picture (spring's shoots 0-7, what autumn leaves 8-15, the plants 16-23, 32-39, 48-55; their blooms, eight on, are none) or a
    * fern's (48-55, 80-87) -> which of the plants' models; -1 none.
    */
   static int plant(int n) {
      if (n >= FERN && n < ORNAMENT) {
         n -= FERN;
         return n >= 48 && n < 56 ? n - 8 : n >= 80 && n < 88 ? n - 32 : -1;
      }
      n -= PLANT;
      return n < 0 || n >= 56 ? -1 : n < 24 ? n : n / 8 % 2 == 0 ? n / 16 * 8 + n % 8 + 8 : -1;
   }

   /** The number of a garden plant's picture (hedges and clipped bushes 0-13, flowerbeds 16-23, 28-30, in autumn 16 on) -> which of the garden's models; -1 none (flamingos, gnomes). */
   static int garden(int n) {
      n -= ORNAMENT;
      if (n < 0 || n > 46 || n < 16) {
         return n >= 0 && n < HEDGES ? n : -1;
      }
      int k = n % 16;
      return k < 8 ? HEDGES + (n / 16 - 1) * 11 + k : k >= 12 && k < 15 ? HEDGES + (n / 16 - 1) * 11 + k - 4 : -1;
   }

   private static final String[] SHEETS = {"farming_", "01_", "farming_", "01b_", "farming_", "02_", "gardening_", "01_"}, HEALTH = {"", "unhealthy_", "dying_", "dead_"};

   /** vegetation_farming_dying_01b_40 -> 2240: health * 1000 + sheet * 200 + the picture's number; -1 none of the crops on a plot (trampled ones keep their picture). */
   static int farmNumber(String name) {
      if (name == null || !name.startsWith("vegetation_farming_") && !name.startsWith("vegetation_gardening_")) {
         return -1;
      }
      for (int h = 0; h < 4; h++) {
         for (int k = 0; k < 4; k++) {
            String head = "vegetation_" + SHEETS[k * 2] + HEALTH[h] + SHEETS[k * 2 + 1];
            if (name.startsWith(head)) {
               try {
                  int n = Integer.parseInt(name.substring(head.length()));
                  return n >= 0 && n < 200 && farm(k * 200 + n) >= 0 && (h == 0 || k > 0 || n > 2) ? h * 1000 + k * 200 + n : -1;
               } catch (NumberFormatException e) {
                  return -1;
               }
            }
         }
      }
      return -1;
   }

   /** sheet * 200 + number of a healthy crop's picture -> which of the plots' models (packfarm.py names); -1 none. */
   static int farm(int n) {
      int k = n % 200;
      return switch (n / 200) {
         case 0 -> k < 3 ? k : k >= 16 && k < 136 ? k - 13 : -1;
         case 1 -> k < 136 ? 123 + k : -1;
         case 2 -> k < 158 && k % 8 < 6 ? 259 + k / 8 * 6 + k % 8 : -1;
         case 3 -> k < 22 && k % 8 < 6 ? 379 + k / 8 * 6 + k % 8 : -1;
         default -> -1;
      };
   }

   // wall vines: the game hangs their picture on a wall, which is drawn into the ground's pictures. A side of a wall that stands is drawn without them and they are
   // models; a side that is cut away near the player keeps the game's picture of what is left of them.
   private static final ConcurrentHashMap<IsoSprite, Integer> VINE_SPRITES = new ConcurrentHashMap<>();

   private static final class Vine {
      final byte[] stands = new byte[4]; // for each player: the sides (1 north, 2 west) the wall was last drawn with that were not cut away, its vines left out
      State[] hung = new State[2]; // two (north, west) for each of its vines: a map's wall often has bare branches and the leaves over them
      IsoSprite sprite;
   }

   /** f_wallvines_1_43 -> 43; -1 no vine. */
   static int vineNumber(String name) {
      if (name == null || !name.startsWith("f_wallvines_1_")) {
         return -1;
      }
      try {
         int n = Integer.parseInt(name.substring(14));
         return n >= 0 && n < 72 ? n : -1;
      } catch (NumberFormatException e) {
         return -1;
      }
   }

   /** The model of a vine's picture on a side (0 north, 1 west) of its wall; -1: it has none there. A corner's picture is one of each. */
   static int vine(int n, int side) {
      int kind = n % 6;
      int k = kind > 3 ? kind - 4 + (side == 0 ? 2 : 0) : kind > 1 == (side == 0) ? kind : -1;
      return n < 0 || k < 0 ? -1 : n / 6 * 4 + k;
   }

   private static int vineNumber(IsoSprite s) {
      if (s == null) {
         return -1;
      }
      Integer n = VINE_SPRITES.get(s);
      if (n == null) {
         VINE_SPRITES.put(s, n = vineNumber(s.name));
      }
      return n;
   }

   private static IsoSprite vineOn(IsoObject wall) {
      ArrayList<zombie.iso.sprite.IsoSpriteInstance> on = wall.attachedAnimSprite;
      for (int i = 0, n = on == null ? 0 : on.size(); i < n; i++) {
         IsoSprite s = on.get(i) == null ? null : on.get(i).parentSprite;
         if (vineNumber(s) >= 0) {
            return s;
         }
      }
      return null;
   }

   /** Does a vine of ours hang on it? (FBORenderCell: its square is then looked at every frame) */
   public static boolean hasVine(IsoObject o) {
      return VINES.shown && !(o instanceof IsoTree) && o.attachedAnimSprite != null && vineOn(o) != null;
   }

   /** FBORenderCell.renderMinusFloor_DoorOrWall: this wall is about to be drawn, cut away on these sides (1 north, 2 west). Maybe on a recording thread. */
   public static void wallDrawn(IsoObject wall, int cut, int playerIndex) {
      if (wall.attachedAnimSprite == null || !VINES.shown && wall.pzoptReal == null) {
         return;
      }
      Vine v = wall.pzoptReal instanceof Vine o ? o : null;
      boolean ours = VINES.shown && vineOn(wall) != null;
      if (v == null && ours) {
         wall.pzoptReal = v = new Vine();
      }
      if (v != null) {
         v.stands[playerIndex] = (byte)(ours ? ~cut & 3 : 0);
      }
   }

   /** What hangs on a wall is being drawn: is this the vine of a side that is a model? {@code part}: RenderScratch.wallPart, what of the wall is being drawn. */
   public static boolean leftOut(IsoObject wall, IsoSprite s, int part) {
      if (!(wall.pzoptReal instanceof Vine v) || !VINES.shown) {
         return false;
      }
      int n = vineNumber(s);
      if (n < 0) {
         return false;
      }
      int player = IsoCamera.frameState.playerIndex, has = (vine(n, 0) >= 0 ? 1 : 0) | (vine(n, 1) >= 0 ? 2 : 0), side = has == 3 ? part & 3 : has;
      if (part > 3 && (part & side) != 0) { // (what is drawn as cut away is so, whatever its square says)
         v.stands[player] &= (byte)~side;
         return false;
      }
      return (v.stands[player] & side) == side;
   }

   /** FBORenderCell, once a frame for every wall in view with something moving on it: its vines, where it stands. */
   public static void vines(IsoObject wall, int playerIndex, ColorInfo c, float alpha) {
      if (!VINES.shown || !(wall.pzoptReal instanceof Vine v) || v.stands[playerIndex] == 0 || c == null || wall.square == null) {
         return;
      }
      ArrayList<zombie.iso.sprite.IsoSpriteInstance> on = wall.attachedAnimSprite;
      prepare(playerIndex);
      Batch b = current;
      if (on == null || b == null || holding) {
         return;
      }
      for (int j = 0, all = on.size() * 2; j < all; j++) {
         int side = j & 1, k = on.get(j >> 1) == null ? -1 : vine(vineNumber(on.get(j >> 1).parentSprite), side);
         if (k < 0 || (v.stands[playerIndex] & 1 << side) == 0) {
            continue;
         }
         if (j >= v.hung.length) {
            v.hung = java.util.Arrays.copyOf(v.hung, all);
         }
         State p = v.hung[j];
         if (p == null) {
            p = v.hung[j] = new State();
         }
         p.look = (VINES.first + k) * 6 + SUMMER;
         p.place(wall.square);
         Model m = MODELS[p.look / 6];
         IsoGridSquare q = wall.square;
         if (m == null || alpha < 0.01F || p.in == b.serial || b.outside(m, q.x, q.y, q.z)) {
            continue;
         }
         p.in = b.serial;
         p.move(wall, m, 1F);
         p.lod = b.zoom < 0.9F ? 0 : b.zoom < 1.85F ? 1 : 2;
         Item i = new Item();
         i.group = i.veil = group(p.look / 6, p.lod, 2);
         i.order = q.x + q.y;
         i.fade = 1F;
         i.clear = alpha < 0.995F;
         i.outline = -1;
         float[] f = i.data;
         f[0] = q.x + 0.5F - b.ox;
         f[1] = q.y + 0.5F - b.oy;
         f[2] = q.z * 2.44949F;
         f[4] = c.r;
         f[5] = c.g;
         f[6] = c.b;
         f[7] = alpha;
         f[10] = p.shelter;
         System.arraycopy(m.season, SUMMER * 4, f, 12, 4);
         f[16] = p.wet();
         i.liquid(b, p, m, 1F, q.x, q.y, q.z, false);
         p.light(f, m, q, 0F);
         b.add(i);
      }
   }

   /** Is anything lower than the trees a model this frame? */
   private static boolean lowShown() {
      return BUSH.shown || CROPS.shown || PLANTS.shown || GARDEN.shown || FARM.shown;
   }

   /** Does a plant of ours that gives way to people stand here? */
   private static boolean brushes(IsoGridSquare q) {
      if (q == null) {
         return false;
      }
      if (BUSH.shown && q.hasBush()) {
         return true;
      }
      if (CROPS.shown || PLANTS.shown || GARDEN.shown || FARM.shown) {
         for (int i = 0, n = q.getObjects().size(); i < n; i++) {
            IsoObject o = q.getObjects().get(i);
            if (o != null && o.pzoptReal instanceof State s && s.look >= CROPS.first * 6) {
               return true;
            }
         }
      }
      return false;
   }

   /** f_bushes_1_70 -> 70, vegetation_farm_01_33 -> 1033; -1 no plant of ours. */
   static int bushNumber(String name) {
      if (name != null && (name.startsWith("d_plants_1_") || name.startsWith("d_generic_1_"))) {
         try {
            boolean fern = name.charAt(2) == 'g';
            int n = Integer.parseInt(name.substring(fern ? 12 : 11));
            return n < 0 || n > 999 || fern && plant(FERN + n) < 0 ? -1 : (fern ? FERN : PLANT) + n;
         } catch (NumberFormatException e) {
            return -1;
         }
      }
      if (name != null && name.startsWith("vegetation_ornamental_01_")) {
         try {
            int n = Integer.parseInt(name.substring(25));
            return n >= 0 && garden(ORNAMENT + n) >= 0 ? ORNAMENT + n : -1;
         } catch (NumberFormatException e) {
            return -1;
         }
      }
      int plot = farmNumber(name);
      if (plot >= 0) {
         return PLOT + plot;
      }
      boolean farm = name != null && name.startsWith("vegetation_farm_01_");
      if (name == null || !farm && !name.startsWith("f_bushes_1_")) {
         return -1;
      }
      try {
         if (farm) {
            int n = Integer.parseInt(name.substring(19));
            return crop(n) >= 0 ? CROP + n : -1;
         }
         int n = Integer.parseInt(name.substring(11));
         return n >= 0 && n < 128 ? n : -1;
      } catch (NumberFormatException e) {
         return -1;
      }
   }

   /**
    * NatureBush's pictures: twigs 0-15 (eight shapes, small then large), under snow +16, with spring's leaves +32, autumn's +48; summer's leaves 64-79 and 96-111 (sixteen
    * kinds, small, large), the flowers and berries on them +16. The twigs, the leaves and the flowers hung on them -> (model x 6 + season) x 2 + in bloom; -1 something else.
    */
   static int bushLook(int base, int a, int b, int hung) {
      if (base < 0 || base > 15 || hung > 0 && a < 0 || hung > 1 && b < 0) {
         return -1;
      }
      int twigs = base % 8, large = base / 8, kind = twigs, season = 0, bloom = 0;
      for (int k = 0; k < hung; k++) {
         int n = k == 0 ? a : b;
         if (n >= 64) {
            int i = (n - 64) % 16;
            if (i % 8 != twigs || (n - 64) / 32 != large) {
               return -1;
            }
            kind = i;
            if ((n - 64) / 16 % 2 == 1) {
               bloom = 1;
            } else {
               season = SUMMER;
            }
         } else if (n >= 32 && n % 16 == base) {
            season = n < 48 ? SPRING : AUTUMN;
         } else {
            return -1;
         }
      }
      return ((kind * 2 + large) * 6 + season) * 2 + bloom;
   }

   // who is in the bushes: put down as they walk (any thread), looked at once a frame
   private static final java.util.concurrent.ConcurrentLinkedQueue<IsoMovingObject> PASSED = new java.util.concurrent.ConcurrentLinkedQueue<>();
   private static final java.util.concurrent.atomic.AtomicInteger PASSING = new java.util.concurrent.atomic.AtomicInteger();
   private static final ArrayList<IsoMovingObject> WALKERS = new ArrayList<>();
   private static final int MOST = 48;
   private static final float[] walker = new float[MOST * 5]; // x, y, z, radius, how fast (squares a second)
   private static int walking;
   private static long brushed;

   /** IsoMovingObject.getGlobalMovementMod: somebody moves. */
   public static void passed(IsoMovingObject o) {
      if (!lowShown() || o == null || PASSING.get() >= MOST) {
         return;
      }
      IsoGridSquare q = o.getCurrentSquare();
      if (brushes(q)) {
         PASSING.incrementAndGet();
         PASSED.add(o);
      }
   }

   private static void walkers() {
      IsoMovingObject o;
      PASSING.set(0);
      while ((o = PASSED.poll()) != null) {
         if (WALKERS.size() < MOST && !WALKERS.contains(o)) {
            WALKERS.add(o);
         }
      }
      walking = 0;
      for (int i = WALKERS.size() - 1; i >= 0; i--) {
         o = WALKERS.get(i);
         IsoGridSquare q = o.getCurrentSquare();
         if (!brushes(q)) { // (whoever stands still in one holds it aside, till they leave)
            WALKERS.remove(i);
            continue;
         }
         float dx = o.getX() - o.getLastX(), dy = o.getY() - o.getLastY();
         int k = walking++ * 5;
         walker[k] = o.getX();
         walker[k + 1] = o.getY();
         walker[k + 2] = o.getZ();
         walker[k + 3] = o instanceof zombie.vehicles.BaseVehicle ? 1.6F : 0.3F;
         walker[k + 4] = Air.dt > 0F ? Math.min(6F, (float)Math.sqrt(dx * dx + dy * dy) / Air.dt) : 0F;
      }
   }

   /** Where those walking through it want a bush's top: out of their way. {@code to}: x, y (squares), how much they shake it. */
   static void aside(float x, float y, float z, Model m, float[] who, int n, float[] to) {
      to[0] = to[1] = to[2] = 0F;
      for (int i = 0; i < n; i++) {
         float dx = x - who[i * 5], dy = y - who[i * 5 + 1], reach = who[i * 5 + 3] + 0.75F * m.reach + 0.1F, l = (float)Math.sqrt(dx * dx + dy * dy);
         if (l >= reach || Math.abs(who[i * 5 + 2] - z) > 0.5F) {
            continue;
         }
         float in = 1F - l / reach, far = 0.42F * m.height * in * Math.min(1F, l / 0.12F); // (no jump when somebody goes right through the middle)
         if (l > 1e-4F) {
            to[0] += dx / l * far;
            to[1] += dy / l * far;
         }
         to[2] = Math.max(to[2], in * 1.2F * who[i * 5 + 4]);
      }
   }

   // ---------------------------------------------------------------------------------------------------------------- one tree

   private static State state(IsoTree t) {
      State s = t.pzoptReal instanceof State o ? o : null;
      if (s == null) {
         t.pzoptReal = s = new State();
      }
      IsoSprite leaves = t.attachedAnimSprite == null || t.attachedAnimSprite.isEmpty() ? null : t.attachedAnimSprite.get(0).parentSprite;
      IsoGridSquare q = t.square;
      if (s.sprite != t.sprite || s.leaves != leaves || q != null && (s.x != q.x || s.y != q.y)) {
         s.set(t.sprite, leaves, q);
      }
      return s;
   }

   /** A sprite's name: e_redmaple_1_13, e_redmapleJUMBO_1_4, e_redmapleJUMBOXL_1_3, e_redmapleJUMBOXXL_1_0 -> species x 48 + stage x 6 + season, or -1. */
   static int look(String name) {
      if (name == null || !name.startsWith("e_")) {
         return -1;
      }
      int cut = name.indexOf("_1_");
      if (cut < 0) {
         return -1;
      }
      String kind = name.substring(2, cut);
      int size = kind.endsWith("JUMBOXXL") ? 3 : kind.endsWith("JUMBOXL") ? 2 : kind.endsWith("JUMBO") ? 1 : 0, n;
      kind = kind.substring(0, kind.length() - (size == 0 ? 0 : size == 1 ? 5 : size + 5)); // JUMBO, JUMBOXL, JUMBOXXL
      try {
         n = Integer.parseInt(name.substring(cut + 3));
      } catch (NumberFormatException e) {
         return -1;
      }
      int per = size == 0 ? 4 : size == 1 ? 2 : 1, season = n / per, stage = (size == 0 ? 0 : size == 1 ? 4 : size + 4) + n % per;
      if (n < 0 || season > 5) {
         return -1; // (stumps, stems and tops of their own)
      }
      for (int i = 0; i < SPECIES.length; i++) {
         if (SPECIES[i].equals(kind)) {
            return i * STAGES * 6 + stage * 6 + season;
         }
      }
      return -1;
   }

   private static int look(IsoSprite s) {
      if (s == null) {
         return -1;
      }
      Integer l = LOOKS.get(s);
      if (l == null) {
         LOOKS.put(s, l = look(s.name));
      }
      return l;
   }

   private static volatile boolean PLANT_SUN; // plantLight and sunShadows, this frame
   private static int sunLeft; // how many plants may look for the sun again this frame

   private static final class State {
      IsoSprite sprite, leaves, flowers;
      long in; // the last batch it went into
      int hung; // how many sprites hang on a bush
      boolean flower; // a bush in bloom
      int x = Integer.MIN_VALUE, y, look = -1, lod = 1;
      boolean snow, snowed; // it is under snow; its own sprite is the snowy one
      int turn; // which of TURNS ways it is turned round (few, so that trees share their outlines)
      float bx, by, vx, vy; // how far the top is out of place (squares), its speed
      float shake; // something shook it: as a wind of this speed, dying away
      float shelter = 1F;
      boolean open = true; // no roof over it
      int nudged; // the last blow it felt
      double at = -1.0, sheltered = -100.0; // Air.time of the last step, of the last look round
      Object effect;
      private final float[] wind = new float[3];

      void set(IsoSprite sp, IsoSprite lv, IsoGridSquare q) {
         sprite = sp;
         leaves = lv;
         int base = RealTrees.look(sp), top = lv == null ? -1 : RealTrees.look(lv);
         snowed = base >= 0 && base % 6 == SNOW;
         look = base;
         if (base >= 0 && top >= 0) {
            look = base - base % 6 + top % 6;
         } else if (base >= 0 && lv != null) {
            look = -1; // (something else hangs on it: the game's picture shows it)
         }
         this.place(q);
      }

      private final float[] sun = {-1F, 1F, 1F}; // plantLight: how much of the sun reaches its foot, its middle and its top
      private long sunStep;

      /** plantLight: the row's last four, from where the sun stands and what stands before it. {@code crown}: how much of a crown's leaves it has (0: nothing that shades itself). */
      void light(float[] f, Model m, IsoGridSquare q, float crown) {
         float k = SunShadow.dir[3];
         f[20] = f[21] = f[22] = 1F;
         if (!PLANT_SUN || k <= 0F || q == null || !q.isOutside()) {
            f[23] = -1F; // (it throws no shadow either)
            return;
         }
         long step = SunShadow.stepSerial();
         if (sun[0] < 0F || sunStep != step && sunLeft > 0) { // (the sun moved: some each frame)
            sunLeft--;
            sunStep = step;
            float cx = q.x + 0.5F, cy = q.y + 0.5F;
            if (m.height > 0.6F) { // (its top may stand in the sun over what shades its foot)
               sun[0] = SunShadow.open(cx, cy, q.z, Math.min(0.5F, 0.2F * m.height));
               sun[1] = SunShadow.open(cx, cy, q.z, 0.5F * m.height);
               sun[2] = SunShadow.open(cx, cy, q.z, 0.92F * m.height);
            } else {
               sun[0] = sun[1] = sun[2] = SunShadow.open(cx, cy, q.z, 0.3F);
            }
         }
         float cloud = CloudShadow.transmittanceAt(q.x + 0.5F, q.y + 0.5F, q.z);
         for (int i = 0; i < 3; i++) {
            f[20 + i] = 1F - k * (1F - sun[i] * cloud);
         }
         f[23] = crown;
      }

      /** Rain on it: where the liquid's falls, only on what stands in the open. */
      float wet() {
         return liquidRain && !open ? 0F : wet;
      }

      void place(IsoGridSquare q) {
         if (q != null && (x != q.x || y != q.y)) {
            x = q.x;
            y = q.y;
            int h = x * 73856093 ^ y * 19349663;
            turn = Math.floorMod(h ^ h >>> 13, TURNS);
            at = sheltered = -100.0;
            bx = by = vx = vy = shake = 0F;
            sun[0] = -1F;
            effect = null;
         }
      }

      void push(Model m, float dx, float dy, float far, float shake) {
         float l = (float)Math.sqrt(dx * dx + dy * dy);
         if (l < 0.01F) {
            dx = l = 1F;
         }
         // so hard that a one metre tree goes `far` squares over, a big one hardly
         float v = far / (1F + 0.7F * m.height) * omega(m.height, wet, snow);
         vx += dx / l * v;
         vy += dy / l * v;
         this.shake = Math.max(this.shake, shake / (1F + 0.12F * m.height));
         pushes++;
      }

      /** Is what this was made for still so: the plant's picture, what hangs on it and where it stands? */
      boolean same(IsoObject o) {
         ArrayList<zombie.iso.sprite.IsoSpriteInstance> on = o.attachedAnimSprite;
         int n = on == null ? 0 : on.size();
         IsoGridSquare q = o.square;
         return sprite == o.sprite && hung == n && leaves == (n > 0 ? on.get(0).parentSprite : null) && flowers == (n > 1 ? on.get(1).parentSprite : null) && (q == null || x == q.x && y == q.y);
      }

      /** Once a frame, however many views show it. */
      void move(IsoObject t, Model m, float leafy) {
         double now = Air.time;
         if (at == now) {
            return;
         }
         Object e = t.getObjectRenderEffects(); // the game shakes a tree that is hit and one somebody walks through
         if (e != effect) {
            effect = e;
            if (e != null) {
               push(m, x + 0.5F - IsoCamera.frameState.camCharacterX, y + 0.5F - IsoCamera.frameState.camCharacterY, 0.12F, 3.5F);
            }
         }
         if (Math.abs(now - sheltered) > 2.0 + (x * 7 + y * 13 & 15) * 0.06) { // (doors open, the wind turns)
            sheltered = now;
            float o = t.square == null ? 1F : Air.shelter(t.square, x + 0.5F, y + 0.5F);
            // a wall shelters what is not higher than it
            float over = Math.max(0F, Math.min(1F, (m.height - 2.5F) / 4F));
            shelter = t.square != null && o == 0F ? 0F : o + (1F - o) * over;
            open = t.square == null || t.square.has(zombie.iso.SpriteDetails.IsoFlagType.exterior);
         }
         if (m.height < 2.6F && m.kind != VINES) { // what is light gives a little to a jet of blood, and trembles in heavy rain
            int blow = LiquidPlants.last();
            if (blow != nudged) {
               if (LiquidPlants.push(x + 0.5F, y + 0.5F, nudged, wind)) {
                  push(m, wind[0], wind[1], 0.30F * wind[2], 1.6F * wind[2]);
               }
               nudged = blow;
            }
            shake = open ? Math.max(shake, 0.7F * gusty) : shake;
         }
         Air.at(x + 0.5, y + 0.5, 0.6F * m.height, shelter, wind);
         float dt = (float)(now - at);
         boolean fresh = at < 0.0 || dt > 0.5F || dt < 0F; // (it was out of sight: as the wind holds it)
         at = now;
         float[] s = {bx, by, vx, vy};
         float px = 0F, py = 0F;
         if (m.kind != TREES && m.kind != VINES && walking > 0 && t.square != null) {
            aside(x + 0.5F, y + 0.5F, t.square.z, m, walker, walking, wind);
            px = wind[0];
            py = wind[1];
            shake = Math.max(shake, wind[2]);
            brushed += px != 0F || py != 0F ? 1 : 0;
            Air.at(x + 0.5, y + 0.5, 0.6F * m.height, shelter, wind);
         }
         step(s, m.height, leafy, wet, snow, wind[0], wind[1], px, py, fresh ? -1F : dt);
         bx = s[0];
         by = s[1];
         vx = s[2];
         vy = s[3];
         shake = fresh ? 0F : shake * (float)Math.exp(-2.2F * dt);
      }
   }

   private static float omega(float h, float wet, boolean snow) {
      return 6.2832F * 2.2F / (float)Math.sqrt(Math.max(0.3F, h)) / (1F + 0.15F * wet + (snow ? 0.2F : 0F));
   }

   /**
    * A stem's top, b = {x, y out of place, their speed}: a spring held at the foot, pushed downwind by the air's drag on the crown (the square of the wind's speed
    * times what there is to push on), damped by its leaves. dt below 0: at rest in this wind.
    */
   static void step(float[] b, float h, float leafy, float wet, boolean snow, float wx, float wy, float dt) {
      step(b, h, leafy, wet, snow, wx, wy, 0F, 0F, dt);
   }

   /** The same with somebody in it who holds it (px, py) aside. */
   static void step(float[] b, float h, float leafy, float wet, boolean snow, float wx, float wy, float px, float py, float dt) {
      float u = (float)Math.sqrt(wx * wx + wy * wy), give = 0.0013F * (float)Math.sqrt(h) * (0.35F + 0.65F * leafy) * u;
      float tx = wx * give, ty = wy * give, l = (float)Math.sqrt(tx * tx + ty * ty), most = 0.22F * h;
      float k = l < 1e-6F ? 1F : most * (float)Math.tanh(l / most) / l; // (it streamlines: never flat on the ground)
      tx = tx * k + px;
      ty = ty * k + py;
      if (dt < 0F) {
         b[0] = tx;
         b[1] = ty;
         b[2] = b[3] = 0F;
         return;
      }
      float w = omega(h, wet, snow), z = 0.07F + 0.06F * leafy;
      int n = Math.max(1, (int)Math.ceil(dt * w / 0.25F));
      float d = dt / n, keep = 1F / (1F + 2F * z * w * d);
      for (int i = 0; i < n; i++) {
         b[2] = (b[2] + w * w * (tx - b[0]) * d) * keep;
         b[3] = (b[3] + w * w * (ty - b[1]) * d) * keep;
         b[0] += b[2] * d;
         b[1] += b[3] * d;
      }
      float r = (float)Math.sqrt(b[0] * b[0] + b[1] * b[1]), max = 0.3F * h;
      if (r > max) {
         b[0] *= max / r;
         b[1] *= max / r;
      }
   }

   // ---------------------------------------------------------------------------------------------------------------- loading

   private static void load(Kind kind) {
      if (kind.loading) {
         return;
      }
      kind.loading = true;
      CutawayMask.prefetch();
      Thread t = new Thread(() -> {
         try {
            long t0 = System.nanoTime();
            Pack p = read(kind, Files.readAllBytes(GifTextures.resolve("media/ui/pzopt/trees/" + kind.models).toPath()), kind.art == null ? null : Files.readAllBytes(GifTextures.resolve("media/ui/pzopt/trees/" + kind.art).toPath()));
            Log.info("real " + kind.name + ": " + p.count + " models read in " + (System.nanoTime() - t0) / 1_000_000L + " ms");
            zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(() -> upload(kind, p));
         } catch (Throwable e) {
            kind.failed = true;
            Log.warn("real " + kind.name + ": not read, the pictures stay: " + e);
         }
      }, "pzopt-real-" + kind.name);
      t.setDaemon(true);
      t.start();
   }

   private static byte[] inflate(byte[] z) throws Exception {
      Inflater i = new Inflater();
      i.setInput(z);
      byte[] out = new byte[Math.max(1 << 20, z.length * 5)];
      int n = 0;
      while (!i.finished()) {
         int k = i.inflate(out, n, out.length - n);
         n += k;
         if (k == 0 && (i.needsInput() || i.needsDictionary())) {
            throw new IllegalStateException("cut short");
         }
         if (n == out.length) {
            out = java.util.Arrays.copyOf(out, out.length * 2);
         }
      }
      i.end();
      return java.util.Arrays.copyOf(out, n);
   }

   /** harness/realtrees/pack.py write(): the models, and their pictures. Off-heap buffers, freed after the upload. */
   static Pack read(Kind kind, byte[] trees, byte[] art) throws Exception {
      Pack p = new Pack(kind.count);
      byte[] b = inflate(trees);
      ByteBuffer d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
      if (d.getInt() != 0x52545A50 || d.getInt() != 1) { // "PZTR"
         throw new IllegalStateException("not a tree pack");
      }
      p.count = d.getInt();
      int nv = d.getInt(), ni = d.getInt();
      for (int i = 0; i < p.count; i++) {
         Model m = new Model();
         m.kind = kind;
         m.species = d.getInt();
         m.stage = d.getInt();
         m.size = d.getFloat();
         m.height = d.getFloat();
         m.reach = d.getFloat();
         for (int k = 0; k < 3; k++) {
            m.bark[k] = d.getFloat();
         }
         m.barkArt = d.getInt();
         m.leafArt = d.getInt();
         m.bloomArt = d.getInt();
         for (int k = 0; k < 24; k++) {
            m.season[k] = d.getFloat();
         }
         for (int k = 0; k < 12; k++) {
            m.lod[k] = d.getInt();
         }
         m.stem = 0.22F * m.height;
         p.models[m.species * kind.stages + m.stage] = m;
      }
      int at = d.position();
      p.vertices = MemoryUtil.memAlloc(nv * VERTEX);
      byte[] row = new byte[VERTEX];
      for (int i = 0; i < nv; i++) {
         for (int k = 0; k < VERTEX; k++) {
            row[k] = b[at + k * nv + i];
         }
         p.vertices.put(row);
      }
      p.vertices.flip();
      at += nv * VERTEX;
      p.indices = MemoryUtil.memAlloc(ni * 4);
      for (int i = 0, v = 0; i < ni; i++) {
         v += b[at + i] & 255 | (b[at + ni + i] & 255) << 8 | (b[at + 2 * ni + i] & 255) << 16 | b[at + 3 * ni + i] << 24;
         p.indices.putInt(v);
      }
      p.indices.flip();
      for (Model m : p.models) {
         if (m != null) {
            shape(m, p);
         }
      }
      if (art == null) { // (solid blades)
         p.art = MemoryUtil.memAlloc(4).limit(0);
         return p;
      }
      b = inflate(art);
      d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
      if (d.getInt() != 0x41545A50 || d.getInt() != 1) { // "PZTA"
         throw new IllegalStateException("not a tree picture pack");
      }
      p.layers = d.getInt();
      p.artSize = d.getInt();
      p.artMips = d.getInt();
      at = d.position();
      p.art = MemoryUtil.memAlloc(b.length - at);
      for (int l = 0; l < p.artMips; l++) {
         int w = Math.max(1, p.artSize >> l), n = p.layers * w * w;
         for (int i = 0; i < n; i++) {
            p.art.put(b[at + i]).put(b[at + n + i]).put(b[at + 2 * n + i]).put(b[at + 3 * n + i]);
         }
         at += n * 4;
      }
      p.art.flip();
      return p;
   }

   /** Model.wide, from, trunk, cone, from the middles of its triangles. */
   private static void shape(Model m, Pack p) {
      int wood = m.lod[1] / 3, n = wood + m.lod[2] / 3; // triangles of the finest level (the lightest one's cards are bigger than its leaves)
      boolean stems = m.kind.art != null; // (the others are blades and stalks throughout)
      float[] far = new float[n], high = new float[n], stem = new float[n], low = new float[n], top = new float[n];
      int all = 0, stemN = 0, lowN = 0, topN = 0;
      for (int k = 0; k < n; k++) {
         float x = 0F, y = 0F, z = 0F;
         for (int c = 0; c < 3; c++) {
            int v = (m.lod[3] + p.indices.getInt((m.lod[0] + k * 3 + c) * 4)) * VERTEX;
            x += p.vertices.getShort(v) / 98301F * m.size;
            y += p.vertices.getShort(v + 2) / 98301F * m.size;
            z += p.vertices.getShort(v + 4) / 98301F * m.size;
         }
         float r = (float)Math.sqrt(x * x + y * y);
         if (k < wood && stems) {
            if (m.kind == TREES && z > 0.02F * m.height && z < 0.12F * m.height) {
               stem[stemN++] = r;
            }
            continue;
         }
         far[all] = r;
         high[all++] = z / m.height;
      }
      java.util.Arrays.sort(stem, 0, stemN);
      m.trunk = m.kind != TREES ? 0F : stemN == 0 ? 0.015F * m.height : Math.max(0.008F, stem[stemN / 4]);
      if (all == 0) {
         m.wide = m.reach;
         m.cone = 1F;
         return;
      }
      float[] h = java.util.Arrays.copyOf(high, all);
      java.util.Arrays.sort(h);
      m.from = stems ? Math.max(0F, h[all / 20]) : 0F;
      float from = m.from, step = (1F - from) / 3F;
      for (int k = 0; k < all; k++) {
         if (high[k] < from + step) {
            low[lowN++] = far[k];
         } else if (high[k] > 1F - step) {
            top[topN++] = far[k];
         }
      }
      java.util.Arrays.sort(far, 0, all);
      java.util.Arrays.sort(low, 0, lowN);
      java.util.Arrays.sort(top, 0, topN);
      m.wide = Math.max(0.05F, far[all * 9 / 10]);
      m.cone = m.kind != TREES || lowN == 0 || topN == 0 ? 1F : top[topN * 9 / 10] / Math.max(0.05F, low[lowN * 9 / 10]);
   }

   static void free(Pack p) {
      MemoryUtil.memFree(p.vertices);
      MemoryUtil.memFree(p.indices);
      MemoryUtil.memFree(p.art);
      p.vertices = p.indices = p.art = null;
   }

   // ---------------------------------------------------------------------------------------------------------------- render thread

   private static int program, gustTex;
   private static final int RING = 3;
   private static final int OUTLINES = 224, OUTLINE_W = 192, OUTLINE_H = 384, OUTLINE_MIPS = 4; // 22 MB
   private static int outlineProgram, outlineVao, outlineTex, outlineFbo, outlinesMade;
   private static final String[] OUTLINE_UNIFORMS = {"uView", "uDepth", "uWind", "uArt"};
   private static final int[] ou = new int[OUTLINE_UNIFORMS.length];
   private static final java.util.HashMap<Integer, Integer> LAYERS = new java.util.HashMap<>(); // outline -> its layer
   private static final int[] layerOf = new int[OUTLINES]; // layer -> outline + 1, 0 free
   private static final long[] layerUsed = new long[OUTLINES];
   private static long drawn; // batches drawn, the layers' clock
   private static final int[] instances = new int[RING];
   private static int ring;
   private static final String[] UNIFORMS = {"gusts", "uAnchor", "uGust", "uWind", "uTree", "uView", "uDepth", "uLayers", "uArt", "uBark", "uKey", "uTone", "uFlat", "uFlower", "uBloom", "uHeart"};
   private static int cropProgram;
   private static final int[] u = new int[UNIFORMS.length], cu = new int[UNIFORMS.length]; // (the crops' program has its own places)

   static String head = PlantLight.PLAIN; // plantLight: which light the programs are made for

   static String vertexSource() {
      return head + RealTreesGlsl.WIND + RealTreesGlsl.VERTEX;
   }

   static String cropVertexSource() {
      return head + "#define CROP\n" + RealTreesGlsl.WIND + RealTreesGlsl.VERTEX;
   }

   static String cropFragmentSource() {
      return head + RealTreesGlsl.CROP_FRAGMENT;
   }

   static String fragmentSource() {
      return head + RealTreesGlsl.FRAGMENT;
   }

   // the same two with the blood on what they draw
   private static int bloodProgram, bloodCropProgram;
   private static boolean bloodFailed;
   private static final int[] bu = new int[UNIFORMS.length], bcu = new int[UNIFORMS.length];

   static String withBlood(String vertexOrFragment) {
      return vertexOrFragment.replaceFirst("(#version \\d+\n)", "$1#define BLOOD\n");
   }

   private static int program(boolean crop, boolean blood) {
      return crop ? blood ? bloodCropProgram : cropProgram : blood ? bloodProgram : program;
   }

   private static int[] places(boolean crop, boolean blood) {
      return crop ? blood ? bcu : cu : blood ? bu : u;
   }

   /** Render thread: made at world entry with the liquid's, else at the first need. */
   static boolean bloodPrograms() {
      if (bloodProgram != 0 || bloodFailed) {
         return !bloodFailed;
      }
      int a = AmbientOcclusion.link(withBlood(vertexSource()), withBlood(fragmentSource())), b = AmbientOcclusion.link(withBlood(cropVertexSource()), withBlood(cropFragmentSource()));
      if (a == 0 || b == 0) {
         bloodFailed = true;
         Log.warn("real trees: no blood on them: the shader did not compile");
         return false;
      }
      for (int i = 0; i < u.length; i++) {
         bu[i] = GL20.glGetUniformLocation(a, UNIFORMS[i]);
         bcu[i] = GL20.glGetUniformLocation(b, UNIFORMS[i]);
      }
      for (int p : new int[] {a, b}) {
         GL20.glUseProgram(p);
         GL20.glUniform1i(GL20.glGetUniformLocation(p, "plMap"), 3);
         GL20.glUniform1i(GL20.glGetUniformLocation(p, "plTab"), 4);
      }
      GL20.glUseProgram(0);
      bloodCropProgram = b;
      bloodProgram = a;
      return true;
   }

   private static int madeProgram;
   private static final int[] shade = new int[2]; // the plants laid down as shadows: with pictures, without (the crops)
   private static final int[][] SU = new int[2][UNIFORMS.length], SHADE_AT = new int[2][3];

   static String shadeSource(boolean crop, boolean vertex) {
      return PlantLight.PLAIN + "#define SHADOW\n" + (crop ? "#define CROP\n" : "") + (vertex ? RealTreesGlsl.WIND + RealTreesGlsl.VERTEX : RealTreesGlsl.SHADOW_FRAGMENT);
   }

   private static boolean shadePrograms() {
      if (shade[0] != 0 || !PlantAo.shades()) {
         return shade[0] > 0;
      }
      for (int c = 1; c >= 0; c--) {
         int p = AmbientOcclusion.link(shadeSource(c == 1, true), shadeSource(c == 1, false));
         if (p == 0) {
            shade[0] = -1;
            Log.warn("real trees: no shadows of low plants: the shader did not compile");
            return false;
         }
         for (int i = 0; i < UNIFORMS.length; i++) {
            SU[c][i] = GL20.glGetUniformLocation(p, UNIFORMS[i]);
         }
         SHADE_AT[c][0] = GL20.glGetUniformLocation(p, "uSun");
         SHADE_AT[c][1] = GL20.glGetUniformLocation(p, "Before");
         SHADE_AT[c][2] = GL20.glGetUniformLocation(p, "units");
         shade[c] = p;
      }
      return true;
   }

   /** The two programs for {@link #head} (those with the blood follow at their next use). */
   private static boolean programs() {
      int made = AmbientOcclusion.link(vertexSource(), fragmentSource()), crop = made == 0 ? 0 : AmbientOcclusion.link(cropVertexSource(), cropFragmentSource());
      if (crop == 0) {
         return false;
      }
      for (int i = 0; i < u.length; i++) {
         u[i] = GL20.glGetUniformLocation(made, UNIFORMS[i]);
         cu[i] = GL20.glGetUniformLocation(crop, UNIFORMS[i]);
      }
      cropProgram = crop;
      madeProgram = made;
      bloodProgram = bloodCropProgram = 0; // (the old ones stay with the driver: a setting was changed)
      return true;
   }

   // plantLight: what stood in the last frame, for the torch's shadow map (it is made before this frame's plants are here)
   private static final ArrayList<float[]> CAST_ROWS = new ArrayList<>();
   private static final ArrayList<int[]> CAST_DRAWS = new ArrayList<>();
   private static final float[] CAST_AIR = new float[5];
   private static int castOx, castOy, castBuffer;
   private static final int[] torch = new int[2]; // the programs: with pictures, without (the crops)
   private static final int[][] TU = new int[2][UNIFORMS.length], TORCH_AT = new int[2][3];
   private static ByteBuffer castData;

   private static void casters(Batch b) {
      CAST_ROWS.clear();
      CAST_ROWS.addAll(b.rows);
      CAST_DRAWS.clear();
      CAST_DRAWS.addAll(b.draws);
      castOx = b.ox;
      castOy = b.oy;
      CAST_AIR[0] = b.gust[0];
      CAST_AIR[1] = b.gust[1];
      CAST_AIR[2] = b.windX;
      CAST_AIR[3] = b.windY;
      CAST_AIR[4] = b.clock;
      long key = 1L; // (whatever order they are drawn in)
      for (int[] d : CAST_DRAWS) {
         if (casts(d)) {
            for (int i = d[2]; i < d[2] + d[3]; i++) {
               float[] r = CAST_ROWS.get(i);
               long h = (Math.round((r[0] + b.ox) * 16.0) * 73856093L ^ Math.round((r[1] + b.oy) * 16.0) * 19349663L ^ Math.round(r[2] * 16.0) * 83492791L) + d[1] / 12;
               h = (h ^ h >>> 29) * 0x9E3779B97F4A7C15L;
               key += h ^ h >>> 32;
            }
         }
      }
      castKey = key;
   }

   private static long castKey;

   /** Every plant once, see-through or not: a tree keeps its shadow while the player is behind it. */
   private static boolean casts(int[] d) {
      return d[1] >= 0 && (d[0] == Batch.SOLID || d[0] == Batch.OUTSIDE || d[0] == Batch.VEIL || d[0] == Batch.OUTSIDE_VEIL);
   }

   /** Render thread: which plants the torch's shadow map would show now; another number: a kept map is out of date. */
   static long torchKey() {
      return broken || program == 0 || !PlantLight.on() || PlantLight.failed || torch[0] < 0 || PlantLight.night() <= 0F ? 0L : castKey; // (by day a torch lights nothing worth a shadow)
   }

   static String torchSource(boolean crop, boolean vertex) {
      return PlantLight.PLAIN + "#define TORCH\n" + (crop ? "#define CROP\n" : "") + (vertex ? RealTreesGlsl.WIND + RealTreesGlsl.VERTEX : RealTreesGlsl.TORCH_FRAGMENT);
   }

   private static boolean torchPrograms() {
      if (torch[0] != 0) {
         return torch[0] > 0;
      }
      for (int c = 1; c >= 0; c--) {
         int p = AmbientOcclusion.link(torchSource(c == 1, true), torchSource(c == 1, false));
         if (p == 0) {
            torch[0] = -1;
            Log.warn("real trees: no torch shadows of the plants: the shader did not compile");
            return false;
         }
         for (int i = 0; i < UNIFORMS.length; i++) {
            TU[c][i] = GL20.glGetUniformLocation(p, UNIFORMS[i]);
         }
         TORCH_AT[c][0] = GL20.glGetUniformLocation(p, "uLight");
         TORCH_AT[c][1] = GL20.glGetUniformLocation(p, "size");
         TORCH_AT[c][2] = GL20.glGetUniformLocation(p, "uCone");
         torch[c] = p;
      }
      castBuffer = GL15.glGenBuffers();
      return true;
   }

   /** Render thread, inside TorchShadowMap.build (its target, viewport and depth state): the plants in the beam and its reach, never in their finest level. */
   static void torchCasters(TorchShadowMap.Casters c) {
      if (broken || program == 0 || CAST_DRAWS.isEmpty() || !PlantLight.on() || PlantLight.failed || PlantLight.night() <= 0F || !torchPrograms()) {
         return;
      }
      float dx = castOx - PixelLight.lightX(), dy = castOy - PixelLight.lightY();
      if (castData == null || castData.capacity() < CAST_ROWS.size() * FLOATS * 16) {
         castData = org.lwjgl.BufferUtils.createByteBuffer(Math.max(256, CAST_ROWS.size() * 3 / 2) * FLOATS * 16); // (up to four copies of a plant)
      }
      castData.clear();
      ArrayList<int[]> all = new ArrayList<>(); // {how near its nearest leaf is, group, leaves, row, quarter}
      for (int[] d : CAST_DRAWS) {
         if (!casts(d)) {
            continue;
         }
         Model m = MODELS[d[1] / 12];
         if (m == null || m.kind == VINES) { // (flat on their wall, which casts)
            continue;
         }
         for (int i = d[2]; i < d[2] + d[3]; i++) {
            float[] r = CAST_ROWS.get(i);
            float x = r[0] + dx - c.lx, y = r[1] + dy - c.ly, z = r[2] - c.lz, far = (float)Math.sqrt(x * x + y * y);
            if (far > c.range + m.reach || z > 1F || z + m.height < -2.5F || c.coneSin != 0F && x * c.coneX + y * c.coneY < far * c.coneCos - m.reach - 1F) {
               continue;
            }
            int group = d[1] / 12 * 12 + (far > CAST_NEAR ? 2 : Math.max(1, d[1] / 4 % 3)) * 4 + d[1] % 4;
            // a crown over one of the map's folds (above the torch) goes into the quarters on both sides
            float wide = z + m.height > 0F ? m.reach * 1.2F : 0F;
            for (int q = 0; q < 4; q++) {
               if (q == (x < 0F ? 1 : 0) + (y < 0F ? 2 : 0) || x * ((q & 1) == 0 ? 1F : -1F) > -wide && y * ((q & 2) == 0 ? 1F : -1F) > -wide) {
                  all.add(new int[] {Math.round((far - m.reach) * 64F), group, d[4], i, q});
               }
            }
         }
      }
      all.sort((g, h) -> g[0] != h[0] ? Integer.compare(g[0], h[0]) : Integer.compare(g[1], h[1])); // nearest first: what it hides is not drawn
      ArrayList<int[]> runs = new ArrayList<>(); // {group, first row, rows, leaves}
      int n = all.size();
      for (int i = 0; i < n; i++) {
         int[] g = all.get(i), last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
         float[] r = CAST_ROWS.get(g[3]);
         Kind of = MODELS[g[1] / 12].kind;
         float share = of == TREES || of == BUSH ? 0.5F : 1F; // (their leaves lie many deep: half of them hold back nearly all the light)
         for (int v = 0; v < FLOATS; v++) {
            castData.putFloat(v == 20 ? ((g[4] & 1) == 0 ? 1F : -1F) : v == 21 ? ((g[4] & 2) == 0 ? 1F : -1F) : v == 22 ? share : r[v]);
         }
         if (last != null && last[0] == g[1] && last[3] == g[2]) {
            last[2]++;
         } else {
            runs.add(new int[] {g[1], i, 1, g[2]});
         }
      }
      if (n == 0) {
         return;
      }
      castData.flip();
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, castBuffer);
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, castData, GL15.GL_STREAM_DRAW);
      for (int k = 0; k < 2; k++) {
         int[] u = TU[k];
         GL20.glUseProgram(torch[k]);
         GL20.glUniform1i(u[0], 1);
         GL20.glUniform1i(u[8], 0);
         GL20.glUniform2i(u[1], castOx, castOy);
         GL20.glUniform4f(u[2], CAST_AIR[0], CAST_AIR[1], 0F, 0F);
         GL20.glUniform4f(u[3], CAST_AIR[2], CAST_AIR[3], 0F, CAST_AIR[4]);
         GL20.glUniform4f(u[11], TONE[0], TONE[1], TONE[2], TONE[3]);
         GL20.glUniform4f(TORCH_AT[k][0], c.lx - dx, c.ly - dy, c.lz, 1F / c.range);
         GL20.glUniform1f(TORCH_AT[k][1], TorchShadowMap.texW);
         boolean beam = c.coneSin != 0F && c.coneCos > 0F; // (wider than a half turn, or a lantern: all of it)
         GL20.glUniform4f(TORCH_AT[k][2], c.coneX, c.coneY, beam ? c.coneCos : 0F, beam ? c.coneSin : 0F);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gustTex);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL33.glBindSampler(0, 0);
      GL33.glBindSampler(1, 0);
      GL11.glEnable(GL30.GL_CLIP_DISTANCE0);
      GL11.glEnable(GL30.GL_CLIP_DISTANCE0 + 1);
      Kind kind = null;
      for (int[] r : runs) {
         Model m = MODELS[r[0] / 12];
         int k = m.kind.art == null ? 1 : 0;
         if (m.kind != kind) {
            kind = m.kind;
            GL20.glUseProgram(torch[k]);
            GL30.glBindVertexArray(kind.vao);
            GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, kind.artTex);
         }
         Batch.model(r[0], TU[k]);
         Batch.pointers(r[1]);
         Batch.mesh(r[0], r[3] != 0, r[2]);
      }
      GL11.glDisable(GL30.GL_CLIP_DISTANCE0);
      GL11.glDisable(GL30.GL_CLIP_DISTANCE0 + 1);
      GL30.glBindVertexArray(0);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      torchPlants += n;
      torchMaps++;
   }

   private static final float CAST_NEAR = 1.5F; // squares: the nearer ones in their middle level, the others in the coarsest
   private static long torchPlants, torchMaps;

   /** Render thread: a setting changed which light there is. */
   private static void relight() {
      String now = PlantLight.head();
      if (now.equals(head)) {
         return;
      }
      String was = head;
      head = now;
      if (programs()) {
         program = madeProgram;
      } else {
         Log.warn("real trees: the shaders with the world's light did not compile; the plants keep the light of their square");
         PlantLight.failed = true;
         head = was;
      }
   }

   /** What trees and bushes share: the programs, the outlines, the rows' buffers, the gusts. */
   private static void shared() {
      head = PlantLight.head();
      if (!programs() && !PlantLight.PLAIN.equals(head)) {
         Log.warn("real trees: the shaders with the world's light did not compile; the plants keep the light of their square");
         PlantLight.failed = true;
         head = PlantLight.PLAIN;
         programs();
      }
      if (madeProgram == 0) {
         throw new IllegalStateException("the shader did not compile");
      }
      outlineProgram = AmbientOcclusion.link("#version 330\n" + RealTreesGlsl.OUTLINE_VERTEX, "#version 330\n" + RealTreesGlsl.OUTLINE_FRAGMENT);
      if (outlineProgram == 0) {
         throw new IllegalStateException("the outlines' shader did not compile");
      }
      for (int i = 0; i < ou.length; i++) {
         ou[i] = GL20.glGetUniformLocation(outlineProgram, OUTLINE_UNIFORMS[i]);
      }
      outlineVao = GL30.glGenVertexArrays();
      GL30.glBindVertexArray(outlineVao);
      for (int i = 4; i < 9; i++) {
         GL20.glEnableVertexAttribArray(i);
         GL33.glVertexAttribDivisor(i, 1);
      }
      GL30.glBindVertexArray(0);
      outlineTex = GL11.glGenTextures();
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, outlineTex);
      for (int l = 0; l < OUTLINE_MIPS; l++) {
         GL12.glTexImage3D(GL30.GL_TEXTURE_2D_ARRAY, l, GL30.GL_R8, OUTLINE_W >> l, OUTLINE_H >> l, OUTLINES, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
      }
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_NEAREST);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_MAX_LEVEL, OUTLINE_MIPS - 1);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
      outlineFbo = GL30.glGenFramebuffers();
      for (int i = 0; i < RING; i++) {
         instances[i] = GL15.glGenBuffers();
      }
      GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
      gustTex = GL11.glGenTextures();
      ByteBuffer g = MemoryUtil.memAlloc(1024);
      Air.gustTexture(g);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gustTex);
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, 32, 32, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, g);
      MemoryUtil.memFree(g);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      program = madeProgram;
   }

   private static void upload(Kind kind, Pack p) {
      try {
         if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL33) {
            throw new IllegalStateException("needs OpenGL 3.3");
         }
         if (program == 0) {
            shared();
         }
         kind.vbo = GL15.glGenBuffers();
         kind.ibo = GL15.glGenBuffers();
         kind.vao = GL30.glGenVertexArrays();
         GL30.glBindVertexArray(kind.vao);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, kind.vbo);
         GL15.glBufferData(GL15.GL_ARRAY_BUFFER, p.vertices, GL15.GL_STATIC_DRAW);
         GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, kind.ibo);
         GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, p.indices, GL15.GL_STATIC_DRAW);
         GL20.glVertexAttribPointer(0, 4, GL11.GL_SHORT, true, VERTEX, 0L);
         GL20.glVertexAttribPointer(1, 4, GL11.GL_BYTE, true, VERTEX, 8L);
         GL20.glVertexAttribPointer(2, 2, GL11.GL_SHORT, false, VERTEX, 12L);
         GL20.glVertexAttribPointer(3, 4, GL11.GL_UNSIGNED_BYTE, true, VERTEX, 16L);
         for (int i = 0; i < 10; i++) {
            GL20.glEnableVertexAttribArray(i);
            if (i > 3) {
               GL33.glVertexAttribDivisor(i, 1);
            }
         }
         GL30.glBindVertexArray(0);
         if (p.layers > 0) {
         kind.artTex = GL11.glGenTextures();
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, kind.artTex);
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
         for (int l = 0, at = 0; l < p.artMips; l++) {
            int w = Math.max(1, p.artSize >> l), n = p.layers * w * w * 4;
            GL12.glTexImage3D(GL30.GL_TEXTURE_2D_ARRAY, l, GL11.GL_RGBA8, w, w, p.layers, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, p.art.slice(at, n));
            at += n;
         }
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_MAX_LEVEL, p.artMips - 1);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
         }
         Log.info(String.format(java.util.Locale.ROOT, "real " + kind.name + ": ready, %.0f MB of video memory", (p.vertices.limit() + p.indices.limit() + p.art.limit()) / 1048576.0));
         kind.pack = p;
         System.arraycopy(p.models, 0, MODELS, kind.first, kind.count);
         kind.ready = true;
      } catch (Throwable e) {
         kind.failed = true;
         Log.warn("real " + kind.name + ": " + e + "; the pictures stay");
      } finally {
         GL30.glBindVertexArray(0);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
         GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
         SpriteRenderer.ringBuffer.restoreVbos = true;
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
         free(p);
      }
   }

   private static final class Item {
      int group, veil; // RealTrees.group; the same for the see-through round
      float order, fade;
      boolean stencil, clear, faint;
      boolean black; // out of the player's sight
      int outline; // which outline is this tree's (look x TURNS + turn)
      boolean blood; // some may be on it (LiquidPlants)
      Model drips; // rain runs off its leaves
      float falls; // how much, 0..1

      void liquid(Batch b, State s, Model m, float share, float x, float y, float z, boolean black) {
         this.blood = z == 0F && !black && LiquidPlants.near((int)x, (int)y);
         float d = LiquidPlants.drips();
         if (d > 0.01F && s.open && !s.snow && !black && m.height > 0.7F && m.kind != VINES && b.zoom < 1.9F) {
            this.drips = m;
            this.falls = d * (m.kind == TREES ? 0.35F + 0.65F * share : 0.8F);
         }
      }

      final float[] data = new float[FLOATS];
   }

   private static final class Late extends TextureDraw.GenericDrawer {
      private final Batch batch;

      Late(Batch batch) {
         this.batch = batch;
      }

      @Override
      public void render() {
         this.batch.render(true);
      }

      @Override
      public void postRender() {
         this.batch.leave();
      }
   }

   /** The trees of one view in one frame. */
   private static final class Batch extends TextureDraw.GenericDrawer {
      private final ArrayList<Item> items = new ArrayList<>();
      int ox, oy;
      float zoom, screenW, screenH, offX, offY, d0, windX, windY, clock;
      final float[] gust = new float[2], flat = new float[3];

      void set(int playerIndex) {
         this.gather();
         this.items.clear();
         this.late = null;
         this.queued = false;
         this.ox = (int)Math.floor(IsoCamera.frameState.camCharacterX);
         this.oy = (int)Math.floor(IsoCamera.frameState.camCharacterY);
         this.zoom = Core.getInstance().getZoom(playerIndex);
         this.screenW = IsoCamera.getScreenWidth(playerIndex);
         this.screenH = IsoCamera.getScreenHeight(playerIndex);
         this.offX = this.offX0 = IsoCamera.getOffX();
         this.offY = this.offY0 = IsoCamera.getOffY();
         this.zoom0 = this.zoom;
         this.see = false;
         this.built = false;
         this.users.set(0);
         this.d0 = IsoDepthHelper.getSquareDepthData(this.ox, this.oy, this.ox, this.oy, 0F).depthStart;
         this.windX = Air.windX;
         this.windY = Air.windY;
         this.clock = (float)(Air.time % 512.0);
         this.round = CutawayMask.frameBoxes();
         this.gust[0] = Air.gust[0];
         this.gust[1] = Air.gust[1];
      }

      /** Is any of the tree in this part of the screen (before the zoom)? From many threads at once, for every plant: no lock, nothing kept. */
      private boolean within(Model m, float x, float y, float z, float grow, float left, float top, float right, float bottom) {
         float sx = (x - y) * 64F - this.offX, sy = (x + y + 1F) * 32F - z * 192F - this.offY, r = (m.reach + 0.12F * m.height) * 90.5F + grow;
         return sx + r >= left && sx - r <= right && sy + 0.5F * r >= top && sy - m.height * 82F - 0.5F * r <= bottom;
      }

      private int[] round; // the boxes of the see-through round on the screen; null: not known

      boolean outside(Model m, float x, float y, float z) {
         return !this.within(m, x, y, z, Config.PLANT_HOLD ? HOLD_REACH + 32F : 32F, 0F, 0F, this.screenW * this.zoom, this.screenH * this.zoom);
      }

      boolean nearRound(Model m, float x, float y, float z) {
         if (this.round == null) {
            return true;
         }
         for (int i = 0; i < this.round.length; i += 4) {
            if (this.within(m, x, y, z, Config.PLANT_HOLD ? HOLD_REACH + 16F : 16F, this.round[i], this.round[i + 1], this.round[i + 2], this.round[i + 3])) {
               return true;
            }
         }
         return false;
      }

      // tileRecordParallel: from several threads, a field hands over thousands a frame: each takes the next free place, only what no longer fits queues for the lock
      private final Item[] slots = new Item[1 << 14];
      private final java.util.concurrent.atomic.AtomicInteger taken = new java.util.concurrent.atomic.AtomicInteger();

      void add(Item i) {
         if (i.stencil || i.clear) {
            this.see = true;
         }
         int k = this.taken.getAndIncrement();
         if (k < this.slots.length) {
            this.slots[k] = i;
         } else {
            synchronized (this) {
               this.items.add(i);
            }
         }
      }

      /** Everything is handed over: into one list, in the order it came. */
      private void gather() {
         int n = Math.min(this.taken.getAndSet(0), this.slots.length);
         for (int k = 0; k < n; k++) {
            this.items.add(this.slots[k]);
            this.slots[k] = null;
         }
      }

      float offX0, offY0, zoom0; // plantHold: where the walk's camera was (offX.. are the render thread's: the drawn frame's)
      volatile boolean see; // something of it may be see-through
      private boolean built;
      boolean queued; // the sprite renderer has it
      long serial;
      Late late; // what draws its see-through part

      @Override
      public void render() {
         this.render(false);
      }

      void render(boolean faded) {
         if (!this.built) {
            this.gather();
         }
         if (this.items.isEmpty() || broken) {
            return;
         }
         try {
            relight();
            if (!faded && !this.built) {
               this.build();
               this.built = Config.PLANT_HOLD; // (plantHold: its rows stay as they are for the frames that show them again)
            }
            if (faded) {
               this.draw(true);
            } else {
               PlantAo.before();
               if (shadePrograms() && PlantAo.beginShades()) {
                  this.shades();
                  PlantAo.endShades();
               }
               this.draw(false);
               PlantAo.after(90.50967F / this.zoom, this.offX / this.zoom, this.offY / this.zoom, this.screenW);
            }
         } catch (Throwable e) {
            broken = true;
            Log.warn("real trees and bushes: " + e + "; off for the rest of the session");
         }
      }

      @Override
      public void postRender() {
         this.leave();
      }

      final java.util.concurrent.atomic.AtomicInteger users = new java.util.concurrent.atomic.AtomicInteger(); // the drawers that will still show it, and the game thread while it may draw it again

      void leave() {
         if (this.users.decrementAndGet() == 0) {
            this.free();
         }
      }

      private void free() {
         this.items.clear();
         this.draws.clear();
         synchronized (FREE) {
            FREE.add(this);
         }
      }

      private final ArrayList<float[]> rows = new ArrayList<>();
      private final ArrayList<int[]> draws = new ArrayList<>(); // {state, model group or -1 for outlines, first row, rows, leaves or not, may have blood on it}
      private boolean bloody; // some of them do
      private static final int SOLID = 0, OUTSIDE = 1, INSIDE = 2, VEIL = 3, INSIDE_FAINT = 4, OUTSIDE_VEIL = 5; // no stencil; not in the round; in it, see-through; see-through everywhere; in it, outline; see-through outside it

      private int buffer; // its rows

      private static boolean faded(int state) {
         return state != SOLID && state != OUTSIDE;
      }

      private void build() {
         drawn++;
         // the solid ones, the nearest rows first (what they hide is not shaded), by model; then those that are see-through somewhere, the farthest first
         this.items.sort((a, b) -> {
            boolean x = a.stencil || a.clear, y = b.stencil || b.clear;
            if (x || y) {
               return x != y ? (x ? 1 : -1) : Float.compare(a.order, b.order);
            }
            if (a.black != b.black) {
               return a.black ? 1 : -1;
            }
            int m = (int)Math.floor(a.order / 8F), o = (int)Math.floor(b.order / 8F);
            return m != o ? Integer.compare(o, m) : a.group != b.group ? Integer.compare(a.group, b.group) : Boolean.compare(a.blood, b.blood);
         });
         this.rows.clear();
         this.draws.clear();
         this.bloody = false;
         int made = outlinesMade;
         int[] back = null;
         for (Item i : this.items) {
            boolean solid = !i.stencil && !i.clear;
            if (i.outline >= 0 && (i.black || i.stencil && i.faint)) {
               if (!LAYERS.containsKey(i.outline) && outlinesMade - made < 32) {
                  if (back == null) {
                     back = this.beginOutlines();
                  }
                  this.makeOutline(i.outline);
               }
            }
            Integer layer = i.outline < 0 ? null : LAYERS.get(i.outline);
            if (layer != null) {
               layerUsed[layer] = drawn;
            }
            int kind = solid ? SOLID : !i.stencil ? VEIL : i.clear ? OUTSIDE_VEIL : OUTSIDE;
            if (i.black && layer != null) {
               this.put(kind, -1, this.outline(i, layer, i.data[7]), true, false);
            } else {
               this.put(kind, i.group, i.data, i.data[15] > 0F, i.blood);
            }
            if (i.stencil) {
               float a = Math.min(i.data[7], i.fade);
               if (i.faint && layer != null) {
                  this.put(INSIDE_FAINT, -1, this.outline(i, layer, a), true, false);
               } else {
                  float[] d = i.data.clone();
                  d[7] = a;
                  d[11] = 0F;
                  this.put(INSIDE, i.veil, d, d[15] > 0F, i.blood);
               }
            }
            faded += solid ? 0 : 1;
            cleared += i.clear ? 1 : 0;
         }
         if (back != null) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, back[0]);
            GL11.glViewport(back[1], back[2], back[3], back[4]);
         }
         ByteBuffer data = MemoryUtil.memAlloc(this.rows.size() * FLOATS * 4);
         for (float[] r : this.rows) {
            for (float v : r) {
               data.putFloat(v);
            }
         }
         data.flip();
         this.fall();
         ring = (ring + 1) % RING;
         this.buffer = instances[ring];
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.buffer);
         GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
         MemoryUtil.memFree(data);
         if (TorchShadowMap.ENABLED && PlantLight.on()) {
            casters(this);
         }
         drawnTrees += this.items.size();
      }

      private ByteBuffer falls; // LiquidPlantsGlsl.DRIP_V's rows
      private int falling;

      /** What the rain left on the crowns falls off them. */
      private void fall() {
         this.falling = 0;
         for (Item i : this.items) {
            if (i.drips == null || i.clear) {
               continue;
            }
            Model m = i.drips;
            float much = m.wide * m.wide * 1.2F;
            int n = Math.max(1, Math.min(5, Math.round(much)));
            if (this.falls == null || this.falls.capacity() < (this.falling + n) * LiquidPlantsGpu.DRIP * 4) {
               ByteBuffer more = org.lwjgl.BufferUtils.createByteBuffer(Math.max(256, (this.falling + n) * 2) * LiquidPlantsGpu.DRIP * 4);
               if (this.falls != null) {
                  more.put(0, this.falls, 0, this.falling * LiquidPlantsGpu.DRIP * 4);
               }
               this.falls = more;
            }
            float[] f = i.data;
            this.falls.clear().position(this.falling * LiquidPlantsGpu.DRIP * 4);
            for (int k = 0; k < n; k++) {
               this.falls.putFloat(f[0]).putFloat(f[1]).putFloat(f[2]).putFloat(m.height).putFloat(m.wide).putFloat(m.from * m.height).putFloat(i.falls * Math.min(1F, 0.15F + much)).putFloat(0F).putFloat(f[4]).putFloat(f[5]).putFloat(f[6]).putFloat(f[7]);
               this.falls.putFloat(this.falls.position() - 20, ((int)Math.floor(f[0]) + this.ox & 255) + ((int)Math.floor(f[1]) + this.oy & 255) * 256F + k * 0.125F);
            }
            this.falling += n;
         }
         if (this.falling > 0) {
            this.falls.position(0).limit(this.falling * LiquidPlantsGpu.DRIP * 4);
         }
      }

      private void draw(boolean faded) {
         if (faded || !PlantLayer.use(this.serial, this.offX, this.offY, this.zoom, this.screenW, this.screenH)) {
            this.draw(faded, EVERY, this.screenW, this.screenH);
            return;
         }
         if (PlantLayer.stale(this.serial, this.offX, this.offY, this.zoom)) {
            PlantLayer.begin(this.serial, this.offX, this.offY, this.d0);
            this.draw(false, SOLIDS, PlantLayer.width(), PlantLayer.height());
            PlantLayer.end();
            this.clock0 = this.clock;
            this.gustU0 = this.gust[0];
            this.gustV0 = this.gust[1];
            this.windX0 = this.windX;
            this.windY0 = this.windY;
         }
         PlantLayer.show(this.d0);
         if (PlantLayer.checkNow()) {
            this.check();
         }
         this.draw(false, REST, this.screenW, this.screenH);
      }

      private float clock0, gustU0, gustV0, windX0, windY0; // plantLayer: the air its picture was drawn with

      /** Dev: the solid plants again from where the camera is now, in the picture's air. */
      private void check() {
         float c = this.clock, u = this.gust[0], v = this.gust[1], x = this.windX, y = this.windY;
         this.clock = this.clock0;
         this.gust[0] = this.gustU0;
         this.gust[1] = this.gustV0;
         this.windX = this.windX0;
         this.windY = this.windY0;
         PlantLayer.checkBegin();
         this.draw(false, SOLIDS, PlantLayer.width(), PlantLayer.height());
         PlantLayer.checkEnd(this.d0);
         this.clock = c;
         this.gust[0] = u;
         this.gust[1] = v;
         this.windX = x;
         this.windY = y;
      }

      private static final int EVERY = 0, SOLIDS = 1, REST = 2; // plantLayer: what a pass draws of the plants that hide what is behind them

      /** {@code viewW} x {@code viewH}: the target's size, the screen or the larger picture of plantLayer with the screen in its middle. */
      private void draw(boolean faded, int part, float viewW, float viewH) {
         boolean any = !faded; // (the first part always: it puts the sprite renderer's state back after build)
         for (int[] d : this.draws) {
            any |= faded(d[0]) == faded;
         }
         if (!any) {
            return;
         }
         float sx = 128F / (this.zoom * viewW), sy = 128F / (this.zoom * viewH);
         float cx = (float)(((this.ox - this.oy) * 64.0 - this.offX) * 2.0 / (this.zoom * viewW) - this.screenW / viewW), cy = (float)(this.screenH / viewH - ((this.ox + this.oy) * 32.0 - this.offY) * 2.0 / (this.zoom * viewH));
         float dxy = -(float)PixelLight.DEPTH_PER_XY, dz = -0.8164966F * (float)PixelLight.DEPTH_PER_XY;
         GL20.glUseProgram(outlineProgram);
         GL20.glUniform4f(ou[0], sx, -sy, cx, cy);
         GL20.glUniform4f(ou[1], this.d0, dxy, dz, 0F);
         GL20.glUniform4f(ou[2], this.windX, this.windY, 0F, this.clock);
         GL20.glUniform1i(ou[3], 2);
         boolean blood = this.bloody && LiquidPlantsGpu.made() && bloodPrograms();
         for (int k = 0; k < (blood ? 4 : 2); k++) {
            int[] u = places(k == 0 || k == 3, k > 1);
            GL20.glUseProgram(program(k == 0 || k == 3, k > 1));
            GL20.glUniform1i(u[0], 1);
            GL20.glUniform2i(u[1], this.ox, this.oy);
            GL20.glUniform4f(u[2], this.gust[0], this.gust[1], 0F, 0F);
            GL20.glUniform4f(u[3], this.windX, this.windY, 0F, this.clock);
            GL20.glUniform4f(u[5], sx, -sy, cx, cy);
            GL20.glUniform4f(u[6], this.d0, dxy, dz, 0F);
            this.light(u);
            if (!PlantLight.PLAIN.equals(head)) {
               PlantLight.uniforms(program(k == 0 || k == 3, k > 1), this.ox, this.oy, this.zoom / 90.50967F);
            }
            GL20.glUniform3f(u[12], this.flat[0], this.flat[1], this.flat[2]);
         }
         this.textures();
         if (blood) {
            LiquidPlantsGpu.look(true);
         }
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         boolean none = Config.DEV_REAL_TREES % 10 == 4;
         if (none) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, 0, 1, 1);
         }
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glDisable(GL11.GL_CULL_FACE);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glEnable(GL11.GL_DEPTH_TEST);
         GL11.glDepthFunc(GL11.GL_LEQUAL);
         GL11.glDepthMask(true);
         GL11.glColorMask(true, true, true, true);
         GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
         int state = SOLID, bound = Integer.MIN_VALUE;
         Kind kind = null; // whose buffers and pictures are bound
         boolean on = false; // the programs with the blood are the ones in use
         for (int[] d : this.draws) {
            if (faded(d[0]) != faded || part != EVERY && (d[0] == SOLID) != (part == SOLIDS)) {
               continue;
            }
            if (d[0] != state) {
               boolean round = d[0] != SOLID && d[0] != VEIL;
               if (round) {
                  GL11.glEnable(GL11.GL_STENCIL_TEST);
                  GL11.glStencilFunc(d[0] == OUTSIDE || d[0] == OUTSIDE_VEIL ? GL11.GL_NOTEQUAL : GL11.GL_EQUAL, 128, 128);
               } else {
                  GL11.glDisable(GL11.GL_STENCIL_TEST);
               }
               state = d[0];
            }
            boolean red = blood && d[5] != 0;
            if (d[1] != bound || red != on) {
               boolean other = red != on;
               on = red;
               if (d[1] < 0 != bound < 0 || bound == Integer.MIN_VALUE || other) {
                  GL20.glUseProgram(d[1] < 0 ? outlineProgram : program(MODELS[d[1] / 12].kind.art == null, red));
                  GL30.glBindVertexArray(d[1] < 0 ? outlineVao : MODELS[d[1] / 12].kind.vao);
                  GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.buffer);
               }
               bound = d[1];
               if (bound >= 0) {
                  if (MODELS[bound / 12].kind != kind) {
                     kind = MODELS[bound / 12].kind;
                     GL20.glUseProgram(program(kind.art == null, red));
                     this.bind(kind);
                  }
                  this.model(bound, places(kind.art == null, red));
               }
            }
            if (state == VEIL || state == INSIDE || state == OUTSIDE_VEIL) {
               this.veiled(d);
            } else if (state == INSIDE_FAINT) {
               GL11.glEnable(GL11.GL_BLEND);
               GL11.glDepthMask(false);
               this.instances(d);
               GL11.glDepthMask(true);
               GL11.glDisable(GL11.GL_BLEND);
            } else {
               this.instances(d);
            }
         }
         GL11.glStencilFunc(GL11.GL_ALWAYS, 255, 255);
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         if (blood) {
            LiquidPlantsGpu.look(false);
         }
         if (!faded && part != SOLIDS && this.falling > 0) {
            LiquidPlantsGpu.drawDrips(this.falls, this.falling, new float[] {sx, -sy, cx, cy}, new float[] {this.d0, dxy, dz}, this.windX, this.windY, this.clock, 64F / this.zoom);
         }
         // back to the sprite renderer's state
         if (none) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
         }
         GL30.glBindVertexArray(0);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
         GL20.glUseProgram(0);
         GL13.glActiveTexture(GL13.GL_TEXTURE2);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL11.glEnable(GL11.GL_BLEND);
         GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
         GLStateRenderThread.restore();
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         SpriteRenderer.ringBuffer.restoreVbos = true;
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      }

      /** plantLight: the low plants' shadows on the ground (a tree's is in the ground's pictures). */
      private void shades() {
         float sx = 128F / (this.zoom * this.screenW), sy = 128F / (this.zoom * this.screenH);
         float cx = (float)(((this.ox - this.oy) * 64.0 - this.offX) * 2.0 / (this.zoom * this.screenW) - 1.0), cy = (float)(1.0 - ((this.ox + this.oy) * 32.0 - this.offY) * 2.0 / (this.zoom * this.screenH));
         float dxy = -(float)PixelLight.DEPTH_PER_XY, dz = -0.8164966F * (float)PixelLight.DEPTH_PER_XY;
         float[] sun = SunShadow.world;
         float k = 1F / Math.max(sun[2], 0.05F), l = (float)Math.hypot(sun[0], sun[1]) * k;
         k *= Math.min(1F, 2.5F / Math.max(l, 0.01F)); // (a low sun's end two and a half times as long as the plant is high)
         for (int c = 0; c < 2; c++) {
            int[] u = SU[c];
            GL20.glUseProgram(shade[c]);
            GL20.glUniform1i(u[0], 1);
            GL20.glUniform2i(u[1], this.ox, this.oy);
            GL20.glUniform4f(u[2], this.gust[0], this.gust[1], 0F, 0F);
            GL20.glUniform4f(u[3], this.windX, this.windY, 0F, this.clock);
            GL20.glUniform4f(u[5], sx, -sy, cx, cy);
            GL20.glUniform4f(u[6], this.d0, dxy, dz, 0F);
            this.light(u);
            GL20.glUniform4f(SHADE_AT[c][0], sun[0] * k, sun[1] * k, 0F, SunShadow.dir[3]);
            GL20.glUniform1i(SHADE_AT[c][1], 2);
            GL20.glUniform1f(SHADE_AT[c][2], AmbientOcclusion.UNITS_PER_DEPTH);
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gustTex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL33.glBindSampler(0, 0);
         GL33.glBindSampler(1, 0);
         Kind kind = null;
         int bound = -1;
         for (int[] d : this.draws) {
            Model m = d[1] < 0 ? null : MODELS[d[1] / 12];
            if (d[0] != SOLID || m == null || m.kind == TREES || m.kind == VINES) {
               continue;
            }
            int group = d[1] / 12 * 12 + Math.max(1, d[1] / 4 % 3) * 4 + d[1] % 4; // (never its finest)
            if (group != bound) {
               bound = group;
               int c = m.kind.art == null ? 1 : 0;
               if (m.kind != kind) {
                  kind = m.kind;
                  GL20.glUseProgram(shade[c]);
                  GL30.glBindVertexArray(kind.vao);
                  GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.buffer);
                  GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, kind.artTex);
               }
               this.model(group, SU[c]);
            }
            this.pointers(d[2]);
            this.mesh(group, d[4] != 0, d[3]);
         }
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
      }

      private void light(int[] u) {
         float l = (float)Math.sqrt(KEY[0] * KEY[0] + KEY[1] * KEY[1] + KEY[2] * KEY[2]);
         GL20.glUniform1i(u[8], 0);
         GL20.glUniform4f(u[10], KEY[0] / l, KEY[1] / l, KEY[2] / l, KEY[3]);
         GL20.glUniform4f(u[11], TONE[0], TONE[1], TONE[2], TONE[3]);
      }

      private void textures() {
         GL13.glActiveTexture(GL13.GL_TEXTURE2);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, outlineTex);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gustTex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL33.glBindSampler(0, 0);
         GL33.glBindSampler(1, 0);
         GL33.glBindSampler(2, 0);
      }

      /** One more row; joins the draw before it when that is of the same kind (never where the order counts: see-through). */
      private void put(int state, int group, float[] row, boolean leaves, boolean blood) {
         this.bloody |= blood;
         int[] last = this.draws.isEmpty() ? null : this.draws.get(this.draws.size() - 1);
         this.rows.add(row);
         if (last != null && state == SOLID && last[0] == SOLID && last[1] == group && last[5] == (blood ? 1 : 0)) {
            last[3]++;
            last[4] |= leaves ? 1 : 0;
         } else {
            this.draws.add(new int[] {state, group, this.rows.size() - 1, 1, leaves ? 1 : 0, blood ? 1 : 0});
         }
      }

      /** One see-through tree: its nearest surface first, then that alone in colour (or every leaf behind a leaf would show). */
      private void veiled(int[] d) {
         GL11.glColorMask(false, false, false, false);
         this.instances(d);
         GL11.glColorMask(true, true, true, true);
         GL11.glDepthFunc(GL11.GL_EQUAL);
         GL11.glEnable(GL11.GL_BLEND);
         this.instances(d);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDepthFunc(GL11.GL_LEQUAL);
      }

      private void bind(Kind k) {
         GL30.glBindVertexArray(k.vao);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, k.artTex); // (unit 0 is the active one)
      }

      private static void model(int group, int[] u) {
         Model m = MODELS[group / 12];
         if (m.kind.art == null) {
            int[] cu = u;
            GL20.glUniform4i(cu[7], m.kind == FARM ? 1 : 0, 0, 0, 0);
            GL20.glUniform4f(cu[14], m.season[16], m.season[17], m.season[18], (group & 1) != 0 ? 1F : 0F);
            GL20.glUniform3f(cu[15], m.season[20], m.season[21], m.season[22]);
            GL20.glUniform4f(cu[4], m.size, m.height, m.reach, 0F);
            GL20.glUniform3f(cu[13], m.bark[0], m.bark[1], m.bark[2]);
            return;
         }
         GL20.glUniform4f(u[4], m.size, m.height, m.reach, m.kind == BUSH ? 1F : 0F);
         if (m.kind == BUSH) {
            boolean bloom = (group & 1) != 0;
            GL20.glUniform4i(u[7], m.barkArt, m.leafArt + ((group & 2) != 0 ? 0 : 1), m.bloomArt, bloom ? 1 : 0); // (the picture after the leaves': the few of spring and autumn)
            GL20.glUniform3f(u[13], m.season[4], m.season[5], m.season[6]);
         } else {
            GL20.glUniform4i(u[7], m.barkArt, (group & 1) != 0 ? m.bloomArt : m.leafArt, 0, 0);
         }
         GL20.glUniform3f(u[9], m.bark[0], m.bark[1], m.bark[2]);
      }

      private void instances(int[] d) {
         this.pointers(d[2]);
         if (d[1] < 0) {
            GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 18, d[3]);
            drawnTriangles += 16L * d[3];
            outlinesDrawn += d[3];
         } else {
            this.mesh(d[1], d[4] != 0 && Config.DEV_REAL_TREES % 10 != 1, d[3]);
         }
      }

      private static void pointers(int first) {
         for (int i = 0; i < 6; i++) {
            GL20.glVertexAttribPointer(4 + i, 4, GL11.GL_FLOAT, false, FLOATS * 4, (first * FLOATS + i * 4) * 4L);
         }
      }

      private static void mesh(int group, boolean leaves, int count) {
         Model m = MODELS[group / 12];
         int l = group / 4 % 3 * 4, k = m.lod[l + 1] + (leaves ? m.lod[l + 2] : 0);
         GL32.glDrawElementsInstancedBaseVertex(GL11.GL_TRIANGLES, k, GL11.GL_UNSIGNED_INT, m.lod[l] * 4L, count, m.lod[l + 3]);
         drawnTriangles += (long)k / 3 * count;
      }

      // ------------------------------------------------------------------------------------------------------------- the outlines

      private static float halfWidth(Model m) {
         return (m.reach * 1.3F + 0.15F) * 1.41421356F;
      }

      private static float top(Model m) {
         return -m.height * 1.2247449F * 1.06F - 0.1F;
      }

      private static float bottom(Model m) {
         return Math.min(0.5F, 0.12F + 0.05F * m.height);
      }

      /** This tree's row for the outlines' shader. */
      private float[] outline(Item i, int layer, float alpha) {
         Model m = MODELS[i.outline / TURNS / 6];
         float[] d = i.data, o = new float[FLOATS];
         boolean bare = d[15] < 0.05F;
         System.arraycopy(d, 0, o, 0, 3);
         o[3] = layer;
         for (int k = 0; k < 3; k++) { // (about what its leaves come to under the key light)
            float c = (bare ? m.bark[k] : d[12 + k]) * 0.42F;
            o[4 + k] = d[4 + k] * (c + (0.7F - c) * 0.5F * d[17]);
         }
         o[7] = alpha;
         System.arraycopy(d, 8, o, 8, 3);
         o[12] = halfWidth(m);
         o[13] = top(m);
         o[14] = bottom(m);
         o[16] = m.height;
         o[19] = d[19];
         return o;
      }

      private int[] beginOutlines() {
         int[] v = new int[4];
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, v); // (only in a frame that makes some)
         int[] back = {GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING), v[0], v[1], v[2], v[3]};
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outlineFbo);
         GL20.glUseProgram(program);
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glDisable(GL11.GL_CULL_FACE);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDisable(GL11.GL_DEPTH_TEST);
         GL11.glColorMask(true, true, true, true);
         GL20.glUniform1i(u[0], 1);
         GL20.glUniform4f(u[3], 0F, 0F, 0F, 0F);
         GL20.glUniform4f(u[6], 0.5F, 0F, 0F, 0F);
         GL20.glUniform3f(u[12], 1F, 1F, 1F);
         this.light(u);
         if (!PlantLight.PLAIN.equals(head)) {
            PlantLight.none(program);
         }
         this.textures();
         return back;
      }

      private void makeOutline(int outline) {
         int layer = -1;
         for (int i = 0; i < OUTLINES; i++) { // a free one, or the one not used for longest
            if (layerOf[i] == 0) {
               layer = i;
               break;
            }
            if (layerUsed[i] < drawn - 4 && (layer < 0 || layerUsed[i] < layerUsed[layer])) {
               layer = i;
            }
         }
         if (layer < 0) {
            return; // (all in this view: its model then)
         }
         if (layerOf[layer] != 0) {
            LAYERS.remove(layerOf[layer] - 1);
         }
         int look = outline / TURNS, season = look % 6;
         Model m = MODELS[look / 6];
         float[] row = new float[FLOATS];
         row[3] = outline % TURNS * (6.2831855F / TURNS);
         row[4] = row[5] = row[6] = row[7] = row[18] = row[20] = row[21] = row[22] = 1F;
         System.arraycopy(m.season, season * 4, row, 12, 4);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, instances[(ring + 2) % RING]);
         GL15.glBufferData(GL15.GL_ARRAY_BUFFER, row, GL15.GL_STREAM_DRAW);
         this.bind(TREES);
         this.pointers(0);
         int group = group(look / 6, 1, season == SPRING && m.bloomArt != m.leafArt ? 1 : 0); // the middle level
         this.model(group, u);
         float w = halfWidth(m), t = top(m), b = bottom(m);
         GL20.glUniform4f(u[5], 1F / w, 2F / (t - b), 0F, -1F - 2F * b / (t - b)); // the bottom in the picture's first row
         for (int l = 0; l < OUTLINE_MIPS; l++) {
            GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, outlineTex, l, layer);
            GL11.glViewport(0, 0, OUTLINE_W >> l, OUTLINE_H >> l);
            GL11.glClearColor(0F, 0F, 0F, 0F);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            this.mesh(group, row[15] > 0F, 1);
         }
         layerOf[layer] = outline + 1;
         layerUsed[layer] = drawn;
         LAYERS.put(outline, layer);
         outlinesMade++;
      }
   }

   static String stats() {
      long f = Math.max(1L, frames);
      return PlantAo.stats() + ", plant_light=" + (PlantLight.failed ? "FAILED" : PlantLight.PLAIN.equals(head) ? "off" : head.replace("\n", " ").replace("#define ", "")) + ", torch_plants=" + torchPlants / Math.max(1L, torchMaps) + " in " + torchMaps + " maps, real_trees=" + (broken ? "BROKEN" : word(TREES) + ", " + word(BUSH) + ", " + word(CROPS) + ", " + word(PLANTS) + ", " + word(GARDEN) + ", " + word(VINES) + ", " + word(FARM)) + ", frames " + frames + ", a frame " + drawnTrees / f + " plants, " + drawnTriangles / f + " triangles, see-through ones " + faded / f + " (whole crowns " + cleared / f + ")" + ", outlines " + outlinesDrawn / f + " (made " + outlinesMade + "), pushes " + pushes + ", bushes held aside " + brushed;
   }

   private static String word(Kind k) {
      return k.name + " " + (k.ready ? k.count + " models" : k.failed ? "FAILED" : "not loaded");
   }
}
