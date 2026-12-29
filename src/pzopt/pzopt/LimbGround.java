package pzopt;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.joml.Vector3f;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.SandboxOptions;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.SpriteRenderer;
import zombie.core.math.PZMath;
import zombie.core.skinnedmodel.DeadBodyAtlas;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.IHumanVisual;
import zombie.core.skinnedmodel.visual.ItemVisual;
import zombie.core.skinnedmodel.visual.ItemVisuals;
import zombie.core.textures.ColorInfo;
import zombie.iso.IsoCamera;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.Vector3;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderShadows;

/**
 * {@code ragdollLimbs}: torn-off limbs that have come to rest. Each is one text in the mod data of the square it lies on ({@link #KEY}), so it goes with the map
 * through saving, loading and leaving the area, and a game without the mod keeps it without looking at it. Drawn like the game's corpses, as one picture out of
 * the corpse atlas ({@link LimbCut.State#lone}). It goes when corpses rot away (the sandbox option) and when the blood of its square is cleaned up.
 */
public final class LimbGround {
   private LimbGround() {
   }

   private static final String KEY = "pzoptLimbs";
   private static final int VERSION = 1, MOST = 6, LONGEST = 24000, KEPT = 200; // limbs on a square, letters of one text, limbs in the loaded area: then the oldest goes
   private static final float LEVEL = 0.61237234F; // levels a model unit up (Model.vectorToWorldCoords)

   /** The looks of the body a limb came off, as they were when it did. */
   static final class Look implements IHumanVisual {
      final HumanVisual body = new HumanVisual(this);
      final ItemVisuals worn = new ItemVisuals();
      boolean female, skeleton;

      Look() {
      }

      Look(IsoZombie z, HumanVisual own, ItemVisuals items) {
         this.female = z.isFemale();
         this.skeleton = z.isSkeleton();
         this.body.copyFrom(own);
         for (int i = 0; i < items.size(); i++) {
            ItemVisual v = new ItemVisual();
            v.copyFrom((ItemVisual)items.get(i));
            this.worn.add(v);
         }
      }

      public HumanVisual getHumanVisual() {
         return this.body;
      }

      public void getItemVisuals(ItemVisuals out) {
         out.clear();
         out.addAll(this.worn);
      }

      public boolean isFemale() {
         return this.female;
      }

      public boolean isZombie() {
         return true;
      }

      public boolean isSkeleton() {
         return this.skeleton;
      }
   }

   private static final class Limb {
      int part;
      float x, y, angle, hours;
      Look look;
      float[] wet; // liquidBodies: the blood and rain on it; not saved, as its look is
      final Map<String, float[]> bones = new HashMap<>();
      IsoGridSquare square;
      String text;
      DeadBodyAtlas.BodyTexture picture;
      final Vector3f along = new Vector3f();
      float half;
      boolean there; // its square has joined the map: it is read before that, on the loading thread
      int waited;
   }

   private static final ArrayList<Limb> ALL = new ArrayList<>();
   private static final ConcurrentLinkedQueue<IsoGridSquare> LOADED = new ConcurrentLinkedQueue<>();
   private static final ColorInfo LIGHT = new ColorInfo();
   private static Object cell;
   private static long laid, loaded, drawn, frames;
   private static float checked;

   /** A limb that flew or lay beside its ragdoll stays. */
   static void lay(IsoGameCharacter c, AnimationPlayer player, LimbCut.State s, int part) {
      long t0 = System.nanoTime();
      put(c, player, s, part);
      long t = System.nanoTime() - t0;
      nsLay += t;
      nsFrame = layFrame == IsoCamera.frameState.frameCount ? nsFrame + t : t;
      layFrame = IsoCamera.frameState.frameCount;
      nsFrameMost = Math.max(nsFrameMost, nsFrame);
   }

   private static int layFrame = -1;
   private static long nsLay, nsFrame, nsFrameMost;

   private static void put(IsoGameCharacter c, AnimationPlayer player, LimbCut.State s, int part) {
      Limb l = new Limb();
      l.part = part;
      l.look = s.look;
      l.wet = LiquidBody.now(c);
      l.angle = player.getRenderedAngle();
      l.hours = (float)GameTime.getInstance().getWorldAgeHours();
      LimbDraw.where(player, s, part, l.bones);
      float[] joint = l.bones.get(LimbCut.BONE[part]);
      if (joint == null) {
         return;
      }
      Vector3 v = new Vector3(joint[3], 0F, joint[11]);
      zombie.core.skinnedmodel.model.Model.vectorToWorldCoords(c.getX(), c.getY(), c.getZ(), l.angle, v);
      l.x = v.x;
      l.y = v.y;
      float low = Float.MAX_VALUE;
      for (float[] b : l.bones.values()) {
         low = Math.min(low, b[7]);
      }
      int z = PZMath.fastfloor(c.getZ() + low * LEVEL + 0.2F);
      IsoGridSquare sq = c.getCell().getGridSquare(l.x, l.y, z);
      for (int i = 0; i < 4 && (sq == null || !sq.hasFloor()) && z > -32; i++) {
         sq = c.getCell().getGridSquare(l.x, l.y, --z);
      }
      if (sq == null || !sq.hasFloor() && z != 0) {
         return;
      }
      float ground = sq.getApparentZ(l.x - sq.getX(), l.y - sq.getY()), up = (c.getZ() - ground) / LEVEL, jx = joint[3], jz = joint[11];
      up += Math.max(0F, 0.03F - low - up) + Math.min(0F, 0.1F - low - up); // the bones 5 to 15 cm over the floor: neither in the air nor in the ground
      for (float[] b : l.bones.values()) {
         b[3] -= jx;
         b[7] += up + (ground - z) / LEVEL;
         b[11] -= jz;
      }
      l.square = sq;
      l.there = true;
      try {
         l.text = write(l);
      } catch (IOException | RuntimeException e) {
         Log.warn("ragdollLimbs: a limb could not be kept: " + e);
      }
      Object had = sq.getModData().rawget(KEY);
      String[] old = had instanceof String t ? t.split(";") : new String[0];
      if (l.text != null && l.text.length() <= LONGEST && old.length < MOST) {
         sq.getModData().rawset(KEY, old.length == 0 ? l.text : had + ";" + l.text);
      } else {
         l.text = null; // lies there until the area is left
      }
      axis(l);
      ALL.add(l);
      laid++;
      while (ALL.size() > KEPT) {
         int oldest = 0;
         for (int i = 1; i < ALL.size(); i++) {
            oldest = ALL.get(i).hours < ALL.get(oldest).hours ? i : oldest;
         }
         forget(ALL.remove(oldest));
      }
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info(String.format(java.util.Locale.ROOT, "ragdollLimbs: part %d lies at %.2f,%.2f,%.2f, %d letters", part, l.x, l.y, ground, l.text == null ? -1 : l.text.length()));
      }
   }

   /** For its shadow. */
   private static void axis(Limb l) {
      float far = 0F;
      for (float[] b : l.bones.values()) {
         Vector3 v = new Vector3(b[3], 0F, b[11]);
         zombie.core.skinnedmodel.model.Model.vectorToWorldCoords(0F, 0F, 0F, l.angle, v);
         float d = (float)Math.hypot(v.x, v.y);
         if (d > far) {
            far = d;
            l.along.set(v.x / d, v.y / d, 0F);
         }
      }
      if (far < 0.01F) {
         l.along.set(1F, 0F, 0F);
      }
      l.half = far / 2F;
   }

   private static String write(Limb l) throws IOException {
      ByteBuffer b = ByteBuffer.allocate(65536);
      b.put((byte)VERSION);
      b.putInt(IsoWorld.getWorldVersion());
      b.put((byte)l.part);
      b.put((byte)((l.look.female ? 1 : 0) | (l.look.skeleton ? 2 : 0)));
      b.putFloat(l.x);
      b.putFloat(l.y);
      b.putFloat(l.angle);
      b.putFloat(l.hours);
      b.put((byte)l.bones.size());
      for (Map.Entry<String, float[]> e : l.bones.entrySet()) {
         GameWindow.WriteString(b, e.getKey());
         for (float f : e.getValue()) {
            b.putFloat(f);
         }
      }
      l.look.body.save(b);
      l.look.worn.save(b);
      byte[] raw = new byte[b.position()];
      b.flip();
      b.get(raw);
      var out = new java.io.ByteArrayOutputStream();
      try (var zip = new java.util.zip.DeflaterOutputStream(out)) {
         zip.write(raw);
      }
      return Base64.getEncoder().encodeToString(out.toByteArray());
   }

   private static Limb read(String text) throws IOException {
      byte[] raw;
      try (var zip = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(text)))) {
         raw = zip.readNBytes(65536);
      }
      ByteBuffer b = ByteBuffer.wrap(raw);
      if (b.get() != VERSION) {
         return null;
      }
      int world = b.getInt();
      Limb l = new Limb();
      l.text = text;
      l.part = b.get();
      if (l.part < LimbCut.FIRST || l.part >= LimbCut.PARTS) {
         return null;
      }
      int flags = b.get();
      l.look = new Look();
      l.look.female = (flags & 1) != 0;
      l.look.skeleton = (flags & 2) != 0;
      l.x = b.getFloat();
      l.y = b.getFloat();
      l.angle = b.getFloat();
      l.hours = b.getFloat();
      for (int n = b.get(); n > 0; n--) {
         String name = GameWindow.ReadString(b);
         float[] m = new float[12];
         for (int i = 0; i < 12; i++) {
            m[i] = b.getFloat();
         }
         l.bones.put(name, m);
      }
      l.look.body.load(b, world);
      l.look.worn.load(b, world);
      axis(l);
      return l;
   }

   /** IsoGridSquare.load, any thread: its mod data is there. */
   public static void loaded(IsoGridSquare square, se.krka.kahlua.vm.KahluaTable t) {
      if (Config.RAGDOLL_LIMBS && t.rawget(KEY) != null) {
         LOADED.add(square);
      }
   }

   /** IsoGridSquare.removeBlood: cleaned up. */
   public static void clean(IsoGridSquare square) {
      if (square.hasModData() && square.getModData().rawget(KEY) != null) {
         square.getModData().rawset(KEY, null);
      }
      for (int i = ALL.size() - 1; i >= 0; i--) {
         if (ALL.get(i).square == square) {
            ALL.remove(i);
         }
      }
   }

   private static void forget(Limb l) {
      if (l.text == null || !(l.square.getModData().rawget(KEY) instanceof String all)) {
         return;
      }
      StringBuilder rest = new StringBuilder();
      for (String t : all.split(";")) {
         if (!t.equals(l.text)) {
            rest.append(rest.isEmpty() ? "" : ";").append(t);
         }
      }
      l.square.getModData().rawset(KEY, rest.isEmpty() ? null : rest.toString());
   }

   /** Game thread, once a frame: limbs of squares that came in, and those whose area is gone or whose time is up. */
   private static void update() {
      if (cell != IsoWorld.instance.currentCell) {
         cell = IsoWorld.instance.currentCell;
         ALL.clear();
      }
      for (IsoGridSquare sq; (sq = LOADED.poll()) != null;) {
         if (!sq.hasModData() || !(sq.getModData().rawget(KEY) instanceof String all)) {
            continue;
         }
         for (String t : all.split(";")) {
            try {
               Limb l = read(t);
               if (l != null) {
                  l.square = sq;
                  ALL.add(l);
                  loaded++;
                  LimbDraw.textures();
               }
            } catch (IOException | RuntimeException e) {
               Log.warn("ragdollLimbs: a limb on " + sq.getX() + "," + sq.getY() + " could not be read: " + e);
            }
         }
      }
      if (ALL.isEmpty()) {
         return;
      }
      float now = (float)GameTime.getInstance().getWorldAgeHours(), most = (float)SandboxOptions.instance.hoursForCorpseRemoval.getValue();
      boolean old = most > 0F && Math.abs(now - checked) > 0.2F;
      if (old) {
         checked = now;
      }
      for (int i = ALL.size() - 1; i >= 0; i--) {
         Limb l = ALL.get(i);
         if (l.square.getChunk() == null || IsoWorld.instance.currentCell.getGridSquare(l.square.getX(), l.square.getY(), l.square.getZ()) != l.square) {
            if (l.there || ++l.waited > 20000) {
               ALL.remove(i);
            }
         } else if (old && now - l.hours > most) {
            forget(l);
            ALL.remove(i);
         } else {
            l.there = true;
         }
      }
   }

   private static int lastFrame = -1;

   /** Where the limbs to draw lie, for FBORenderCell's own test of what is on the screen. */
   public static int count() {
      if (!Config.RAGDOLL_LIMBS) {
         return 0;
      }
      if (lastFrame != IsoCamera.frameState.frameCount) {
         lastFrame = IsoCamera.frameState.frameCount;
         update();
      }
      return ALL.size();
   }

   public static IsoGridSquare square(int i) {
      return ALL.get(i).square;
   }

   /** As IsoDeadBody.render. */
   public static void draw(int i) {
      Limb l = ALL.get(i);
      int player = IsoCamera.frameState.playerIndex;
      if (l.picture == null) {
         l.picture = DeadBodyAtlas.instance.pzoptLimb(l.text == null ? null : l.text.length() + "_" + l.text.hashCode() + "_" + l.square.getX() + "_" + l.square.getY(), l.look, l.part, l.bones, l.angle - (float)(Math.PI / 2), l.x, l.y, l.square, l.wet);
         DeadBodyAtlas.instance.render(); // the angle: the animation player adds the quarter turn again
      }
      float z = l.square.getZ(), zoom = IsoCamera.frameState.zoom;
      float sx = IsoUtils.XToScreen(l.x, l.y, z, 0) - IsoCamera.frameState.offX + IsoCamera.cameras[player].fixJigglyModelsX * zoom;
      float sy = IsoUtils.YToScreen(l.x, l.y, z, 0) - IsoCamera.frameState.offY + IsoCamera.cameras[player].fixJigglyModelsY * zoom;
      ColorInfo c = l.square.getLightInfo(player);
      LIGHT.set(c.r, c.g, c.b, c.a);
      l.square.interpolateLight(LIGHT, l.x - l.square.getX(), l.y - l.square.getY());
      if (FBORenderCell.instance.isBlackedOutBuildingSquare(l.square)) {
         LIGHT.set(0F, 0F, 0F, LIGHT.a);
      }
      l.picture.render(l.x, l.y, z, sx, sy, LIGHT.r, LIGHT.g, LIGHT.b, LIGHT.a);
      drawn++;
   }

   public static void shadow(int i) {
      Limb l = ALL.get(i);
      if (l.square.HasStairs()) {
         return;
      }
      ColorInfo c = l.square.getLightInfo(IsoCamera.frameState.playerIndex);
      FBORenderShadows.getInstance().addShadow(l.x + l.along.x * l.half, l.y + l.along.y * l.half, l.square.getZ(), l.along, 0.2F, l.half + 0.12F, l.half + 0.12F, c.r, c.g, c.b, 0.8F, true);
   }

   static String stats() {
      return " laid=" + laid + " loaded=" + loaded + " lying=" + ALL.size() + " drawn=" + drawn + " lay_ms=" + nsLay / 1000000F + " lay_frame_max_ms=" + nsFrameMost / 1000000F;
   }
}
