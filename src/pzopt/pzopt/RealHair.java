package pzopt;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import zombie.ZomboidFileSystem;
import zombie.core.Core;
import zombie.core.opengl.RenderThread;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel.AnimatedModelInstanceRenderData;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.skinnedmodel.shader.Shader;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureID;

/**
 * realHair: the game's hair and beard styles as hair cards (strips of strands) instead of a smooth helmet.
 *
 * <p>The card models are made offline from the game's own hair models (harness/realhair, with the MIT-licensed mesh-2-hair:
 * strands traced over the vanilla hair, laid out as cards with the vanilla skin weights) and ship as one packed file. In the
 * game the style stays the vanilla one: a hair model instance keeps its vanilla model, name, tint, palette and bone indices,
 * and only the vertex buffer, the texture and the culling are swapped where the draw is made (Model.DrawChar, HordeBatch,
 * AnimatedModel). Saves, multiplayer, hats, growth, dye and the hair of every character therefore work as before. The swap
 * follows the zoom: the full cards close up and in the UI, a lighter version farther out (from realHairNearPct on) and in dead
 * bodies' kept pictures, the vanilla mesh past realHairFarPct (the default is every zoom). Everybody has them: players, zombies, mannequins, the dead.
 * A style whose vanilla file was replaced by a mod (its CRC differs) or that has no cards, and every hair a mod adds, keeps its own mesh and picture; with realHairMods (the default) that mesh swings
 * too: a copy of it with new bone weights, made from what the game loaded (pzopt.HairMesh).
 *
 * <p>The shading is a branch in the game's basicEffect program (and the horde batch's copy), patched in only when the key is
 * on at launch: strand highlights along the cards (Kajiya-Kay), darker roots and depths, a sharpened soft edge.
 */
public final class RealHair {
   private RealHair() {
   }

   /** As at launch: the model programs carry the hair branch and the draws may be swapped. */
   public static final boolean BOOT = Config.REAL_HAIR_BOOT && Overrides.enabled() && !HdrMac.MAC && !zombie.network.GameServer.server;

   /** One style: the cards of a vanilla one, or a moving copy of a mod's own mesh. */
   public static final class Style {
      final String name;
      final int crc;
      final long offset;
      final int packed;
      final int size;
      String file; // the vanilla model as the game resolves it now, null = a mod brings its own format
      final int place; // in the pack: its lock map's number
      volatile int state; // 0 = not asked for, 1 = loading, 2 = ready, 3 = stays vanilla
      final VertexBufferObject[] lod = new VertexBufferObject[2];
      volatile HairPhysics.Rig rig; // realHairPhysics: its locks, null = nothing of it hangs free
      volatile boolean own; // no cards: its own mesh, moving (realHairMods)
      volatile VertexBufferObject of; // own: the game's buffer it was made from

      Style(String name, int place, int crc, long offset, int packed, int size) {
         this.name = name;
         this.place = place;
         this.crc = crc;
         this.offset = offset;
         this.packed = packed;
         this.size = size;
      }
   }

   private static HashMap<String, Style> styles; // game thread
   private static File pack;
   private static volatile Texture texture;
   private static volatile boolean textureAsked;
   private static final java.util.concurrent.atomic.LongAdder NEAR = new java.util.concurrent.atomic.LongAdder(), FAR = new java.util.concurrent.atomic.LongAdder(); // hairs given cards, for the run's summary
   private static ExecutorService loader;
   private static volatile int loaded, vanilla, swinging, stiff; // styles with cards / without; hair that keeps its own mesh and moves / has nothing to move
   private static final java.util.concurrent.atomic.LongAdder OWN = new java.util.concurrent.atomic.LongAdder();

   // ------------------------------------------------------------------------------------------------------- which style

   /** Game thread, PopTemplateManager.addHeadHairItem: the style of a hair / beard model (its cards, or its own mesh to be moved), or null. */
   public static Style style(String model) {
      if (!BOOT || CoreGl.legacyGl() || model == null) {
         return null;
      }
      if (styles == null) {
         styles = open();
      }
      String name = model.replace('\\', '/').toLowerCase(Locale.ENGLISH);
      Style s = styles.get(name);
      if (s == null) {
         s = new Style(name, -1, 0, 0L, 0, 0);
         s.own = true;
         styles.put(name, s);
      }
      return s;
   }

   private static HashMap<String, Style> open() {
      HashMap<String, Style> m = new HashMap<>();
      pack = GifTextures.resolve("media/ui/pzopt/hair/hair.bin");
      try (RandomAccessFile f = new RandomAccessFile(pack, "r")) {
         byte[] b = new byte[(int)Math.min(f.length(), 64 << 10)];
         f.readFully(b);
         read(b, m);
         Log.info("real hair: " + m.size() + " styles");
      } catch (Exception e) {
         Log.warn("real hair: " + pack + " not read, the hair stays as it is: " + e);
         m.clear();
      }
      return m;
   }

   /** The pack's directory. */
   static void read(byte[] b, HashMap<String, Style> to) {
      ByteBuffer d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
      if (d.getInt() != 0x52485A50 || d.getInt() != 2) { // "PZHR"
         throw new IllegalStateException("not a hair pack");
      }
      int n = d.getInt();
      ArrayList<Object[]> rows = new ArrayList<>();
      for (int i = 0; i < n; i++) {
         byte[] s = new byte[d.getShort()];
         d.get(s);
         rows.add(new Object[] {new String(s, StandardCharsets.UTF_8), d.getInt(), d.getInt(), d.getInt(), d.getInt()});
         d.get(); // (free)
      }
      long base = d.position();
      for (Object[] r : rows) {
         to.put((String)r[0], new Style((String)r[0], to.size(), (Integer)r[1], base + (Integer)r[2], (Integer)r[3], (Integer)r[4]));
      }
   }

   // ------------------------------------------------------------------------------------------------------ which draws

   /**
    * A character's draw list is complete: each hair draw gets its cards for this zoom (null = the vanilla mesh), and the hair goes
    * to the end of the list, so that its soft edges blend over the clothes and not over what stood behind them.
    * @param level the level of detail, -1 = by the player's zoom
    */
   public static void slot(ArrayList<? extends AnimatedModelInstanceRenderData> list, int level, int player) {
      if (BOOT) {
         slot0(list, level, player);
      }
   }

   @SuppressWarnings("unchecked")
   private static void slot0(ArrayList<? extends AnimatedModelInstanceRenderData> list, int level, int player) {
      boolean on = Config.REAL_HAIR && GtAb.on(GtAb.REAL_HAIR);
      int lod = level;
      if (on && level < 0) {
         float zoom = Core.getInstance().getZoom(player) * 100.0F;
         lod = zoom <= Config.REAL_HAIR_NEAR_PCT ? 0 : zoom <= Config.REAL_HAIR_FAR_PCT ? 1 : 2;
      }
      int n = list.size(), found = 0;
      for (int i = 0; i < n; i++) {
         AnimatedModelInstanceRenderData d = list.get(i);
         d.pzoptHair = null;
         if (on && lod < 2 && d.modelInstance != null && d.modelInstance.pzoptHair != null && d.modelInstance.pzoptHair.own) {
            // a kept picture and hair that must not move are the game's own mesh as it is; no other place in the list: it is drawn as the game draws it
            Style own = d.modelInstance.pzoptHair;
            if (level <= 0 && Config.REAL_HAIR_MODS && Config.REAL_HAIR_PHYSICS && GtAb.on(GtAb.REAL_HAIR_PHYSICS)) {
               VertexBufferObject vb = moving(own, d.modelInstance.model);
               HairPhysics.Rig rig = own.rig;
               if (vb != null && rig != null && HairPhysics.apply(d, rig, d.modelInstance.character, false, level < 0)) {
                  d.pzoptHair = vb;
                  d.pzoptHairOwn = true;
                  OWN.increment();
               }
            }
         } else if (on && patched && lod < 2 && d.modelInstance != null && d.modelInstance.pzoptHair != null) {
            d.pzoptHairOwn = false;
            d.pzoptHair = cards(d.modelInstance.pzoptHair, d.modelInstance.model, lod);
            HairPhysics.Rig rig = d.pzoptHair == null ? null : d.modelInstance.pzoptHair.rig;
            if (rig != null && !HairPhysics.apply(d, rig, d.modelInstance.character, level > 0 || !Config.REAL_HAIR_PHYSICS || !GtAb.on(GtAb.REAL_HAIR_PHYSICS), level < 0)) { // (its joints are bones of this draw's palette)
               d.pzoptHair = null;
            }
            if (d.pzoptHair != null && i < n - 1) {
               ArrayList<AnimatedModelInstanceRenderData> l = (ArrayList<AnimatedModelInstanceRenderData>)list;
               l.remove(i);
               l.add(d);
               i--;
               n--;
            }
            if (d.pzoptHair != null) {
               found++;
            }
         }
      }
      if (found > 0) {
         (lod == 0 ? NEAR : FAR).add(found);
      }
   }

   private static VertexBufferObject cards(Style s, Model model, int lod) {
      int st = s.state;
      if (st == 2) {
         return texture == null ? null : s.lod[lod];
      }
      if (st == 0 && model != null && model.isReady() && model.tag instanceof SkinningData sk) {
         ask(s, sk);
      }
      return null;
   }

   /** The moving copy of a mesh that has no cards; null: not made yet, or nothing of it moves. */
   private static VertexBufferObject moving(Style s, Model model) {
      if (model == null || !model.isReady() || model.mesh == null || model.mesh.vb == null) {
         return null;
      }
      if ((s.state == 0 || s.state != 1 && s.of != model.mesh.vb) && model.tag instanceof SkinningData sk) { // (another buffer: the game has loaded it anew, for other mods)
         synchronized (s) { // (the draws are prepared on several threads)
            if (s.state == 0 || s.state != 1 && s.of != model.mesh.vb) {
               s.state = 1;
               s.of = model.mesh.vb;
               read(s, model.mesh.vb, sk);
            }
         }
      }
      return s.state == 2 ? s.lod[0] : null;
   }

   private static void read(Style s, VertexBufferObject vb, SkinningData sk) {
      HashMap<String, Integer> bones = new HashMap<>(sk.boneIndices);
      java.util.List<org.lwjgl.util.vector.Matrix4f> offsets = new ArrayList<>(sk.boneOffset);
      RenderThread.queueInvokeOnRenderContext(() -> {
         Mesh in = null;
         try {
            in = Model.pzoptMeshRead(vb);
         } catch (Exception e) {
            Log.warn("real hair: " + s.name + " could not be read: " + e);
         }
         if (in == null) { // (a layout of its own)
            s.state = 3;
            stiff++;
            return;
         }
         Mesh m = in;
         loader().execute(() -> {
            HairMesh.Made made = null;
            try {
               made = HairMesh.make(s.name, m.vertices(), m.elements(), bones, offsets);
            } catch (Exception e) {
               Log.warn("real hair: " + s.name + " does not move: " + e);
            }
            if (made == null) {
               s.state = 3;
               stiff++;
               return;
            }
            HairMesh.Made k = made;
            Log.info("real hair: " + s.name + " keeps its mesh and moves: " + k.rig().locks + " locks, " + m.vertices().numVertices + " -> " + k.mesh().vertices().numVertices + " vertices");
            RenderThread.queueInvokeOnRenderContext(() -> {
               s.lod[0] = new VertexBufferObject(k.mesh().vertices(), k.mesh().elements(), false);
               s.rig = k.rig();
               swinging++;
               s.state = 2;
            });
         });
      });
   }

   // ----------------------------------------------------------------------------------------------------------- loading

   private static synchronized ExecutorService loader() {
      if (loader == null) {
         loader = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "pzopt-hair");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY + 1);
            return t;
         });
      }
      return loader;
   }

   private static synchronized void ask(Style s, SkinningData sk) {
      if (s.state != 0) {
         return;
      }
      s.state = 1;
      s.file = vanillaFile(s.name);
      HashMap<String, Integer> bones = sk.boneIndices;
      java.util.List<org.lwjgl.util.vector.Matrix4f> offsets = new ArrayList<>(sk.boneOffset);
      if (!textureAsked) {
         textureAsked = true;
         loader().execute(RealHair::loadTexture);
      }
      loader().execute(() -> load(s, bones, offsets));
   }

   /** The file the game would load for this model name (fbx, glb, x in this order), null unless it is a .x. */
   private static String vanillaFile(String name) {
      ZomboidFileSystem fs = ZomboidFileSystem.instance;
      for (String ext : new String[] {".fbx", ".glb"}) {
         if (new File(fs.getString("media/models_X/" + name + ext)).exists()) {
            return null;
         }
      }
      return fs.getString("media/models_X/" + name + ".x");
   }

   private static void load(Style s, HashMap<String, Integer> bones, java.util.List<org.lwjgl.util.vector.Matrix4f> offsets) {
      try {
         if (s.file == null || !new File(s.file).exists()) {
            throw new IllegalStateException("a mod brings its own model");
         }
         CRC32 crc = new CRC32();
         crc.update(Files.readAllBytes(new File(s.file).toPath()));
         if ((int)crc.getValue() != s.crc) {
            throw new IllegalStateException("its model is not the game's (a mod, or a game update)");
         }
         byte[] in = new byte[s.packed];
         try (RandomAccessFile f = new RandomAccessFile(pack, "r")) {
            f.seek(s.offset);
            f.readFully(in);
         }
         Mesh[] m = meshes(inflate(in, s.size), bones, s.place);
         s.rig = HairPhysics.rig(s.name, m, bones, offsets);
         RenderThread.queueInvokeOnRenderContext(() -> {
            for (int i = 0; i < m.length; i++) {
               s.lod[i] = new VertexBufferObject(m[i].vertices, m[i].elements, false);
            }
            loaded++;
            s.state = 2;
         });
      } catch (Exception e) {
         vanilla++;
         Log.info("real hair: " + s.name + " keeps its own mesh: " + e.getMessage());
         s.rig = null;
         s.own = true; // (from the next frame on: moving)
         s.state = 0;
      }
   }

   static byte[] inflate(byte[] in, int size) throws java.util.zip.DataFormatException {
      Inflater z = new Inflater();
      z.setInput(in);
      byte[] out = new byte[size];
      int n = 0, k;
      while (n < size && (k = z.inflate(out, n, size - n)) > 0) {
         n += k;
      }
      z.end();
      if (n != size) {
         throw new java.util.zip.DataFormatException("short");
      }
      return out;
   }

   public record Mesh(VertexBufferObject.VertexArray vertices, int[] elements) {
   }

   /** A style's levels of detail as the game's skinned vertex layout (the one its own .x models load as). */
   static Mesh[] meshes(byte[] raw, HashMap<String, Integer> bones, int place) {
      ByteBuffer d = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
      int[] bone = new int[d.get()];
      for (int i = 0; i < bone.length; i++) {
         byte[] b = new byte[d.get()];
         d.get(b);
         String name = new String(b, StandardCharsets.UTF_8);
         Integer k = bones.get(name);
         if (k == null) {
            throw new IllegalStateException("no bone " + name);
         }
         bone[i] = k;
      }
      Mesh[] out = new Mesh[d.get()];
      for (int l = 0; l < out.length; l++) {
         int n = d.getInt(), e = d.getInt();
         VertexBufferObject.VertexFormat f = new VertexBufferObject.VertexFormat(5);
         f.setElement(0, VertexBufferObject.VertexType.VertexArray, 12);
         f.setElement(1, VertexBufferObject.VertexType.NormalArray, 12);
         f.setElement(2, VertexBufferObject.VertexType.BlendWeightArray, 16);
         f.setElement(3, VertexBufferObject.VertexType.BlendIndexArray, 16);
         f.setElement(4, VertexBufferObject.VertexType.TextureCoordArray, 8);
         f.calculate();
         VertexBufferObject.VertexArray v = new VertexBufferObject.VertexArray(f, n);
         for (int i = 0; i < n; i++) {
            v.setElement(i, 0, d.getShort() / 20000.0F, d.getShort() / 20000.0F, d.getShort() / 20000.0F);
            v.setElement(i, 1, d.get() / 127.0F, d.get() / 127.0F, d.get() / 127.0F);
            int a = d.get() & 255;
            float tu = (d.getShort() & 65535) / 65535.0F, tv = (d.getShort() & 65535) / 65535.0F;
            int whole = d.get() & 255, b = d.get() & 255, c = d.get() & 255;
            float wb = (d.get() & 255) / 255.0F, wc = (d.get() & 255) / 255.0F;
            d.get();
            v.setElement(i, 2, 1.0F - wb - wc, wb, wc, 0.0F);
            v.setElement(i, 3, bone[a], bone[b], bone[c], 0.0F);
            v.setElement(i, 4, tu + (whole >> 4) + 16 * (place & 7), tv * 0.5F + (whole & 15) + 4 * (place >> 3)); // (lockmap.place)
         }
         int[] el = new int[e];
         for (int i = 0; i < e; i++) {
            el[i] = d.getShort() & 65535;
         }
         out[l] = new Mesh(v, el);
      }
      return out;
   }

   /** The strand texture: grey and alpha, with a mip chain whose strands keep their share of each card (made offline); below the strands the styles' lock maps. */
   private static void loadTexture() {
      try {
         byte[] z = Files.readAllBytes(GifTextures.resolve("media/ui/pzopt/hair/strands.bin").toPath());
         Inflater i = new Inflater();
         i.setInput(z);
         byte[] raw = new byte[8 << 20];
         int n = 0, k;
         while (n < raw.length && (k = i.inflate(raw, n, raw.length - n)) > 0) {
            n += k;
         }
         i.end();
         ByteBuffer b = org.lwjgl.system.MemoryUtil.memAlloc(n);
         b.put(raw, 0, n).flip();
         int width = b.getInt(0), height = b.getInt(4), levels = b.getInt(8);
         TextureID id = new TextureID(width, height, 16, GL11.GL_RGBA, GL11.GL_RGBA8); // (no pixels: its render-thread job makes the texture, ours below fills it)
         RenderThread.queueInvokeOnRenderContext(() -> {
            id.bind();
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            int at = 12;
            for (int l = 0, w = width, h = height; l < levels; l++, w = Math.max(1, w >> 1), h = Math.max(1, h >> 1)) {
               b.position(at).limit(at + w * h * 2);
               GL11.glTexImage2D(GL11.GL_TEXTURE_2D, l, GL30.GL_RG8, w, h, 0, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, b);
               at += w * h * 2;
               b.clear();
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, levels - 1);
            GL11.glTexParameteriv(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, new int[] {GL11.GL_RED, GL11.GL_RED, GL11.GL_RED, GL11.GL_GREEN});
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, 0x84FE, 4.0F); // TEXTURE_MAX_ANISOTROPY: the cards are seen at every angle
            id.setMinFilter(GL11.GL_LINEAR_MIPMAP_LINEAR);
            id.setMagFilter(GL11.GL_LINEAR);
            Texture.lastTextureID = -1;
            org.lwjgl.system.MemoryUtil.memFree(b);
            texture = new Texture(id, "pzopt-hair");
         });
      } catch (Exception e) {
         Log.warn("real hair: no strand texture, the hair stays as it is: " + e);
      }
   }

   // ---------------------------------------------------------------------------------------------------------- drawing

   public static Texture texture() {
      return texture;
   }

   private static int[] loc = new int[256];

   /** Render thread, the program is bound: the next draw is a hair (hard = its edge cut, for a picture kept with alpha). */
   public static void bind(Shader effect, boolean hard) {
      set(effect, hard ? 2.0F : 1.0F);
   }

   public static void unbind(Shader effect) {
      set(effect, 0.0F);
   }

   /** Render thread, Model.DrawSolid: a character's hair, with the occluded outline's stencil codes when it has them. */
   public static void draw(VertexBufferObject vb, boolean own, Shader effect) {
      if (!own) {
         bind(effect, false);
      }
      if (!OccludedOutline.drawVb(vb, effect)) {
         vb.Draw(effect);
      }
      if (!own) {
         unbind(effect);
      }
   }

   private static void set(Shader effect, float v) {
      if (effect == null || effect.getID() < 0) {
         return;
      }
      int id = effect.getID();
      if (id >= loc.length) {
         loc = java.util.Arrays.copyOf(loc, Math.max(id + 1, loc.length * 2));
      }
      if (loc[id] == 0) {
         int l = GL20.glGetUniformLocation(id, "pzHair");
         loc[id] = l < 0 ? -1 : l + 1;
      }
      if (loc[id] > 0) {
         GL20.glUniform1f(loc[id] - 1, v);
      }
   }

   public static String line() {
      return BOOT ? loaded + " styles loaded, " + vanilla + " kept, drawn full " + NEAR.sum() + " lighter " + FAR.sum() + "; own mesh: " + swinging + " styles move, " + stiff + " have nothing to move, drawn " + OWN.sum() : null;
   }

   // ---------------------------------------------------------------------------------------------------------- shaders

   private static final java.util.Set<String> VERT_OK = java.util.concurrent.ConcurrentHashMap.newKeySet();
   private static volatile boolean patched, hordePatched; // the plain program / the horde batch's shade hair

   /** Whether the horde batch's program shades hair (else a zombie with cards is drawn on its own). */
   public static boolean inBatch() {
      return hordePatched;
   }

   static boolean noCompileCheck; // the unit test's: no GL context
   private static final Pattern VERSION = Pattern.compile("#version\\s+(\\d+)[^\\n]*\\n");

   static final String VERT_DECL = "out vec3 pzHp; out vec3 pzHq; flat out vec3 pzHv; // pzopt: realHair, the skinned vertex, the one of the rest pose (metres) and the way to the eye\n";
   static final String VERT_BODY = "pzHp = positionScaled.xyz; pzHq = vertex.xyz; { vec3 r0 = vec3(ModelViewProjection[0].x, ModelViewProjection[1].x, ModelViewProjection[2].x), r1 = vec3(ModelViewProjection[0].y, ModelViewProjection[1].y, ModelViewProjection[2].y),"
      + " r2 = vec3(ModelViewProjection[0].z, ModelViewProjection[1].z, ModelViewProjection[2].z), v = normalize(cross(r0, r1)); pzHv = dot(v, r2) > 0.0 ? -v : v; }\n\t";

   /**
    * The hair's functions (the offline viewer, harness/realhair/hairglsl.py, reads them from here). The texture coordinates' whole parts are the card's: u its shade (0-15) and v its depth (0-3), above
    * those the style's place in the pack, which is its lock map's place in the picture's lower half (harness/realhair/lockmap.py: the light and dark of the locks, painted by the game's own hair picture,
    * by the direction round the head and the way down from the crown). From the world's closest zoom outwards a pixel is wider than a strand and shows the locks, not the single cards.
    */
   static final String FRAG_FUNCS = """
      float pzHn; // how much of the strands a pixel can show: 1 close up, 0 where a card is a few pixels wide
      float pzHm; // the card's shade, root and depth
      vec3 pzHt; // along the strands
      float pzHc; // the highlight's share
      // the hair's own grey, alpha and normal in place of the texture's
      void pzHairSurface(inout vec4 tex, inout vec3 n, vec2 uv, vec3 p, vec3 q, vec3 v, float kind, sampler2D pic) {
         vec3 dx = dFdx(p), dy = dFdy(p); vec2 ux = dFdx(uv), uy = dFdy(uv);
         pzHt = dy * ux.x - dx * uy.x; float l = dot(pzHt, pzHt); pzHt = l > 1e-24 ? pzHt * inversesqrt(l) : vec3(0.0, 1.0, 0.0);
         vec3 qx = dFdx(q), qy = dFdy(q);
         float px = sqrt(min(dot(qx, qx), dot(qy, qy))); pzHn = 1.0 - smoothstep(0.0009, 0.0026, px); // metres a pixel: the world's closest zoom is 0.0027
         vec2 whole = floor(uv), style = floor(whole / vec2(16.0, 4.0)), card = whole - style * vec2(16.0, 4.0); float tile = fract(uv.x); // (5/8 to 7/8: the picture's curls)
         pzHc = 1.0; pzHm = (1.0 - card.y * mix(0.0, 0.10, pzHn)) * mix(1.0, mix(0.80, 1.03, smoothstep(0.0, 0.40, fract(uv.y) * 2.0)), pzHn)
            * (1.0 + (card.x / 15.0 - 0.5) * mix(0.05, 0.24, pzHn));
         if (pzHn < 1.0) {
            vec3 d = q - vec3(0.0, 0.875, 0.02); float r = length(d.xz), down = d.y > 0.0 ? atan(r, d.y) * 0.11 : 0.1728 - d.y, lod = clamp(log2(px / 0.0045), 0.0, 2.0), e = 0.5 / 128.0 * exp2(lod);
            float lock = textureLod(pic, vec2((style.x + clamp(atan(d.x, d.z) * 0.15915494 + 0.5, e, 1.0 - e)) / 8.0, 0.5 + (style.y + clamp(down / 0.48, 0.0, 0.98)) / 32.0), lod).x * 2.0;
            pzHm *= mix(1.0 + (lock - 1.0) * 1.2, 1.0, pzHn); pzHc = pzHn; // no highlight from here: a pixel wide, it is a speck; the lock map has the painted one
         }
         if (pzHn < 1.0 && tile < 0.9375) { // a strip's normals fan out to its edges: seen as strands close up, as felt from here: taken back
            vec3 t = dx * uy.y - dy * ux.y; t *= (ux.x * uy.y - uy.x * ux.y) < 0.0 ? -1.0 : 1.0; l = dot(t, t);
            float c = tile > 0.875 ? (tile - 0.875) * 32.0 - 1.0 : fract(tile * 8.0) * 2.0 - 1.0; n = normalize(n + t * (l > 1e-24 ? inversesqrt(l) : 0.0) * c * 0.12 * (1.0 - pzHn));
         }
         n = normalize(n + v * max(0.15 - dot(n, v), 0.0)); // what faces away (past the rim, inside the hair) takes the rim's light
         // (far out nearly cut: a half see-through pixel hides the locks behind it and shows the skin)
         float a = smoothstep(mix(0.04, 0.12, pzHn), mix(0.10, 0.55, pzHn), tex.w);
         if (tile > 0.9375) a = mix(smoothstep(0.0, 0.02, tex.w), a, pzHn); // the cap under the strips: closed up to its border
         bool curl = tile > 0.625 && tile < 0.875;
         // the game's hair pictures: a little blue, the curls' darker and neutral; the same dye must read the same with the cards
         vec3 base = curl ? vec3(0.80) : tile > 0.875 && tile < 0.9375 ? vec3(1.08, 1.12, 1.15) : vec3(0.92, 0.955, 0.98);
         tex = vec4(base * mix(1.06, 1.0, pzHn) * mix(0.24, 1.02, mix(0.66, tex.x, mix(0.4, 1.0, pzHn))), kind > 1.5 ? step(0.5, a) : a);
      }
      void pzHairSpec(vec3 n, vec3 v, float grey, vec3 l, vec3 c, inout vec2 s, inout vec3 sum) {
         l = normalize(l + vec3(0.0, 1e-6, 0.0)); vec3 h = normalize(l + v); float shift = (grey - 0.75) * 0.4 * pzHn - 0.10;
         float a = dot(normalize(pzHt + n * shift), h), b = dot(normalize(pzHt + n * (shift + 0.22)), h), w = smoothstep(-0.2, 0.5, dot(n, l));
         s = vec2(pow(max(1.0 - a * a, 0.0), 44.0) * 0.16, pow(max(1.0 - b * b, 0.0), 14.0) * 0.22) * w * pzHc; sum += c * s.x;
      }
      // (max of vectors does not exist here: the game's util/math declares max(float, float), which hides the built-in ones)
      // the lit, tinted colour with the strands' highlights: a white one near the surface, one in the hair's colour deeper in
      vec3 pzHairColour(vec3 col, vec3 tint, float grey, vec3 light, vec3 n, vec3 v, vec3 l0, vec3 c0, vec3 l1, vec3 c1, vec3 l2, vec3 c2, vec3 l3, vec3 c3, vec3 l4, vec3 c4) {
         vec3 s1 = vec3(0.0), s2 = vec3(0.0); vec2 s = vec2(0.0); if (pzHc < 0.01) return col * pzHm;
         if (c0.x + c0.y + c0.z > 0.0) { pzHairSpec(n, v, grey, l0, c0, s, s1); s2 += c0 * s.y; }
         if (c1.x + c1.y + c1.z > 0.0) { pzHairSpec(n, v, grey, l1, c1, s, s1); s2 += c1 * s.y; }
         if (c2.x + c2.y + c2.z > 0.0) { pzHairSpec(n, v, grey, l2, c2, s, s1); s2 += c2 * s.y; }
         if (c3.x + c3.y + c3.z > 0.0) { pzHairSpec(n, v, grey, l3, c3, s, s1); s2 += c3 * s.y; }
         if (c4.x + c4.y + c4.z > 0.0) { pzHairSpec(n, v, grey, l4, c4, s, s1); s2 += c4 * s.y; }
         return (col + (s1 + s2 * mix(tint, sqrt(abs(tint)), 0.35)) * grey * min(light * 1.5, vec3(1.0))) * pzHm;
      }
      """;

   /** The game's model programs with the hair branch (off: untouched). */
   public static String patchShader(String fileName, String code) {
      if (fileName == null || code == null || !noCompileCheck && !BOOT) {
         return code;
      }
      String base = fileName.substring(fileName.replace('\\', '/').lastIndexOf('/') + 1);
      if (!base.matches("(basicEffect|pzopt_hordeu?)(_static)?\\.(vert|frag)")) {
         return code;
      }
      Matcher v = VERSION.matcher(code);
      if (!v.find()) {
         return changed(base, code);
      }
      int version = Integer.parseInt(v.group(1)), main = code.indexOf("void main()");
      String c, program = base.substring(0, base.lastIndexOf('.')).replace("_static", "");
      if (base.endsWith(".vert")) {
         String a = "gl_Position = o;";
         int at = code.indexOf(a);
         if (version < 330 || main < 0 || at < main || !code.contains("mat4 ModelViewProjection") || !code.contains("vec4 positionScaled")) {
            return changed(base, code);
         }
         c = code.substring(0, main) + VERT_DECL + code.substring(main, at) + VERT_BODY + code.substring(at);
      } else {
         String a = "vec3 col = texSample.xyz;", b = "vec4 fragCol = vec4(";
         int ia = code.indexOf(a), ib = code.indexOf(b);
         boolean horde = base.startsWith("pzopt_horde");
         if (!VERT_OK.contains(program) || main < 0 || ia < main || ib < ia || !code.contains("vec3 normal = normalize(vertNormal);") || !code.contains("vec3 lighting = ") || !code.contains("vec3 tintColour")
            || horde && !code.substring(main, ia).contains("pzoptLoad();")) {
            return changed(base, code);
         }
         String to = code.substring(main, ia);
         if (horde) { // a draw's values come from its record: the free third number of ibase says hair
            to = to.replaceFirst("pzoptLoad\\(\\);", "pzoptLoad(); pzHair = float(pzoptDraws[pzoptDraw].ibase.z);");
         }
         c = (version < 330 ? "#version 330 compatibility\n" : v.group()) + code.substring(v.end(), main) + "in vec3 pzHp; in vec3 pzHq; flat in vec3 pzHv; " + (horde ? "float" : "uniform float") + " pzHair; // pzopt: realHair\n" + FRAG_FUNCS
            + to + "if (pzHair > 0.5) { pzHairSurface(texSample, normal, texCoords, pzHp, pzHq, pzHv, pzHair, Texture); if (texSample.w < 0.2) discard; } // pzopt: realHair\n\t" + code.substring(ia, ib)
            + "if (pzHair > 0.5) col = pzHairColour(col, tintColour, texSample.x, lighting, normal, pzHv, Light0Direction, Light0Colour, Light1Direction, Light1Colour, Light2Direction, Light2Colour, Light3Direction, Light3Colour, Light4Direction, Light4Colour); // pzopt: realHair\n\t"
            + code.substring(ib);
      }
      if (!noCompileCheck) {
         int t = GL20.glCreateShader(base.endsWith(".vert") ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER);
         GL20.glShaderSource(t, c);
         GL20.glCompileShader(t);
         boolean ok = GL20.glGetShaderi(t, GL20.GL_COMPILE_STATUS) != GL11.GL_FALSE;
         String log = ok ? "" : GL20.glGetShaderInfoLog(t, 2048);
         GL20.glDeleteShader(t);
         if (!ok) {
            Log.warn("real hair: " + base + " does not compile, stays as it was: " + log);
            return code;
         }
         Log.info("real hair: " + base + " shades hair");
      }
      if (base.endsWith(".vert")) {
         VERT_OK.add(program);
      } else if (program.equals("basicEffect")) {
         patched = true;
      } else {
         hordePatched = true;
      }
      return c;
   }

   private static String changed(String base, String code) {
      Log.warn("real hair: " + base + " has changed shape, not patched");
      return code;
   }
}
