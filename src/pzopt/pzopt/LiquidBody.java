package pzopt;

import java.nio.FloatBuffer;
import java.util.HashSet;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.vector.Matrix4f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.IsoAnimal;
import zombie.core.skinnedmodel.shader.Shader;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.ModelInstanceRenderData;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;

/**
 * liquidBodies: people, zombies and animals get wet and drip (2026-12-22). Rain soaks who stands in it from the top down
 * (darker, shinier cloth and hair) and dries off again under a roof. A blow's blood is traced from the wound against the
 * bones of the bodies round it: where a drop meets one it leaves a patch that is kept in the body's rest pose (the space
 * its vertices are in before the bones move them), so it stays on its place on skin and clothes alike, runs down with
 * gravity as the limb hangs at the time, thins in the rain and dries. What is too much falls off as drops of pzopt.Liquid
 * from the hands, the chin, the knees.
 *
 * <p>Game thread: {@link #update}, {@link #blow}. Render thread: {@link #bind} ahead of a model draw (Model), which reads
 * the last published copy of a body's state. The model programs (basicEffect, animalEffect) carry the code when the key is
 * on at launch.
 */
public final class LiquidBody {
   static final int PATCHES = 24, VEC4 = 1 + PATCHES * 3;
   private static final float LEVEL = Liquid.LEVEL, UNIT = 1.5F; // a model unit in metres (squares)
   private static final double NEAR = 40.0;

   /** What one body carries (IsoGameCharacter.pzoptLiquid). */
   static final class State {
      float soak;     // 0 dry .. 1 dripping wet, by rain
      float drip, bloodDrip; // drops owed
      int n;
      final float[] at = new float[PATCHES * 3], run = new float[PATCHES * 3], out3 = new float[PATCHES * 4], r = new float[PATCHES], amount = new float[PATCHES], age = new float[PATCHES];
      final int[] bone = new int[PATCHES];
      final int[] on = new int[PATCHES], part = new int[PATCHES]; // pzopt.LiquidWash, a player: the garment it lies on (item id, 0 the skin, -1 not asked yet), the BloodBodyPartType (-1 likewise)
      State under; // a player: what is on the skin below the clothes
      float scale = 1F, level; // level: a held item's own blood as last seen
      long seen;
      private final float[][] out = new float[4][VEC4 * 4];
      private int turn;
      volatile float[] shown; // render thread: a finished copy (null: nothing to show)

      /**
       * Room for a patch of radius r at (x, y, z): one that lies there already takes it up (-1: done), else a free place, else
       * that of the faintest.
       */
      int room(float x, float y, float z, float r, float add, int on) {
         int worst = 0;
         float least = Float.MAX_VALUE;
         for (int i = 0; i < this.n; i++) {
            float dx = this.at[i * 3] - x, dy = this.at[i * 3 + 1] - y, dz = this.at[i * 3 + 2] - z, near = 0.55F * Math.max(this.r[i], r);
            if (this.on[i] == on && dx * dx + dy * dy + dz * dz < near * near) {
               float most = 0.2F / (UNIT * this.scale);
               this.r[i] = Math.max(this.r[i], Math.min(most, (float)Math.sqrt(this.r[i] * this.r[i] + 0.4F * r * r)));
               this.amount[i] = Math.min(1F, this.amount[i] + 0.6F * add);
               this.age[i] *= 0.3F;
               return -1;
            }
            float w = this.amount[i] * this.r[i] * (1F - 0.5F * Math.min(1F, this.age[i] / Math.max(1F, Config.LIQUID_DRY_S)));
            if (w < least) {
               least = w;
               worst = i;
            }
         }
         return this.n < PATCHES ? this.n++ : worst;
      }

      /** Patch i is gone: the last one takes its place. */
      void remove(int i) {
         copy(this, --this.n, this, i);
      }

      static void copy(State a, int i, State b, int k) {
         System.arraycopy(a.at, i * 3, b.at, k * 3, 3);
         System.arraycopy(a.run, i * 3, b.run, k * 3, 3);
         System.arraycopy(a.out3, i * 4, b.out3, k * 4, 4);
         b.r[k] = a.r[i];
         b.amount[k] = a.amount[i];
         b.age[k] = a.age[i];
         b.bone[k] = a.bone[i];
         b.on[k] = a.on[i];
         b.part[k] = a.part[i];
      }

      void publish() {
         if (this.soak < 0.004F && this.n == 0) {
            this.shown = null;
            return;
         }
         float[] o = this.out[this.turn = this.turn + 1 & 3];
         o[0] = this.soak;
         o[1] = this.n;
         o[2] = o[3] = 0F;
         for (int i = 0; i < this.n; i++) {
            int a = 4 + i * 12;
            o[a] = this.at[i * 3];
            o[a + 1] = this.at[i * 3 + 1];
            o[a + 2] = this.at[i * 3 + 2];
            o[a + 3] = this.r[i];
            o[a + 4] = this.run[i * 3];
            o[a + 5] = this.run[i * 3 + 1];
            o[a + 6] = this.run[i * 3 + 2];
            float dry = Math.min(0.99F, this.age[i] / Math.max(1F, Config.LIQUID_DRY_S));
            o[a + 7] = (float)Math.floor(Math.min(1F, this.amount[i]) * 255F) + dry; // how much, and how dry
            System.arraycopy(this.out3, i * 4, o, a + 8, 4);
         }
         this.shown = o;
      }
   }

   /**
    * What a hand holds (IsoGameCharacter.pzoptHeld): its wet and blood lie in the item's own mesh space. The render thread
    * leaves the matrix it drew the item with; the game thread reads it a frame later.
    */
   static final class Held {
      final float[] m = new float[12], end = new float[6]; // mesh to model, rows of 4; both ends of its long side, the one far from the grip last
      volatile boolean drawn;
      zombie.core.skinnedmodel.model.ModelInstance inst;
      zombie.inventory.InventoryItem item;
      State s = new State();
      boolean tool; // an action's own thing in the hand
      float size = 1F; // a mesh unit in model units

      /** The ends in metres round the character. */
      boolean ends(float ang, float scale, float[] o, int at) {
         if (!this.drawn) {
            return false;
         }
         for (int k = 0; k < 2; k++) {
            float x = this.end[k * 3], y = this.end[k * 3 + 1], z = this.end[k * 3 + 2];
            float[] q = this.m;
            toWorld(ang, scale, q[0] * x + q[1] * y + q[2] * z + q[3], q[4] * x + q[5] * y + q[6] * z + q[7], q[8] * x + q[9] * y + q[10] * z + q[11], o, at + k * 3);
         }
         return true;
      }
   }

   static final java.util.WeakHashMap<zombie.inventory.InventoryItem, State> ITEMS = new java.util.WeakHashMap<>(); // an item put away keeps its blood

   /** What the character's hands hold, made on first use; null: empty hands. */
   private static Held[] held(IsoGameCharacter c) {
      if (c.primaryHandModel == null && c.secondaryHandModel == null) {
         return null;
      }
      boolean tool = !c.getCharacterActions().isEmpty() && c.getCharacterActions().firstElement().overrideHandModels; // soap and a cloth, a hammer: not the item the hand holds
      Held[] h = c.pzoptHeld instanceof Held[] q ? q : null;
      if (h == null) {
         c.pzoptHeld = h = new Held[2];
      }
      for (int i = 0; i < 2; i++) {
         zombie.core.skinnedmodel.model.ModelInstance mi = i == 0 ? c.primaryHandModel : c.secondaryHandModel;
         if (mi == null) {
            h[i] = null;
            continue;
         }
         if (h[i] != null && h[i].inst == mi && h[i].tool == tool) {
            continue;
         }
         zombie.core.skinnedmodel.model.ModelMesh mesh = mi.model == null ? null : mi.model.mesh;
         if (mesh == null || !mesh.isReady() || mesh.minXyz.x > mesh.maxXyz.x) {
            h[i] = null;
            continue;
         }
         Held n = new Held();
         n.inst = mi;
         n.tool = tool;
         n.item = tool ? null : i == 0 ? c.getPrimaryHandItem() : c.getSecondaryHandItem();
         if (n.item != null) {
            State s = ITEMS.get(n.item);
            if (s == null) {
               s = LiquidBodySave.item(n.item);
               boolean was = s != null; // (what was seen on it when it was saved: washed since then, it comes clean)
               ITEMS.put(n.item, s = was ? s : new State());
               s.level = was ? s.level : Math.max(0F, LiquidWash.level(n.item));
            }
            n.s = s;
         }
         org.joml.Vector3f a = mesh.minXyz, b = mesh.maxXyz;
         float dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z, mx = (a.x + b.x) / 2F, my = (a.y + b.y) / 2F, mz = (a.z + b.z) / 2F;
         float[] e = n.end;
         e[0] = e[3] = mx;
         e[1] = e[4] = my;
         e[2] = e[5] = mz;
         int k = dx >= dy && dx >= dz ? 0 : dy >= dz ? 1 : 2;
         float lo = k == 0 ? a.x : k == 1 ? a.y : a.z, hi = k == 0 ? b.x : k == 1 ? b.y : b.z;
         boolean up = Math.abs(hi) >= Math.abs(lo);
         e[k] = up ? lo : hi;
         e[3 + k] = up ? hi : lo;
         h[i] = n;
      }
      return h;
   }

   private static final float[] ENDS = new float[6];

   /** What is held gets wet with its holder, loses its blood downwards and drips from the end that hangs. True: it is still wet. */
   private static boolean stepHeld(IsoGameCharacter c, State s, float rain, float dt, boolean close) {
      Held[] h = held(c);
      if (h == null) {
         return false;
      }
      boolean any = false;
      AnimationPlayer p = null;
      for (Held w : h) {
         if (w == null) {
            continue;
         }
         State g = w.s;
         g.soak = s.soak;
         g.scale = s.scale * w.size;
         float blood = run(g, null, w.drawn ? w.m : null, rain, dt);
         any |= g.n > 0;
         if (close && Liquid.on() && w.drawn && (blood > 0F || g.soak > 0.45F) && (p != null || (p = player(c)) != null) && w.ends(p.getRenderedAngle(), s.scale, ENDS, 0)) {
            g.bloodDrip += dt * Math.min(6F, blood * 3F);
            g.drip += dt * Math.max(0F, g.soak - 0.45F) * (rain > 0F ? 5F * rain : 1.5F);
            int k = ENDS[2] < ENDS[5] ? 0 : 3; // the end that hangs lower
            for (int b = 0; b < 2; b++) {
               if ((b == 0 ? g.bloodDrip : g.drip) >= 1F) {
                  if (b == 0) {
                     g.bloodDrip -= 1F;
                  } else {
                     g.drip -= 1F;
                  }
                  heldDrips++;
                  float t = 0.12F * RNG.f() * RNG.f(), u = 1F - t;
                  int o = 3 - k;
                  Liquid.drop(b == 0, c.getX() + ENDS[k] * u + ENDS[o] * t, c.getY() + ENDS[k + 1] * u + ENDS[o + 1] * t, c.getZ(), Math.max(0.03F, ENDS[k + 2] * u + ENDS[o + 2] * t - 0.02F), 0.0035F + 0.003F * RNG.f());
               }
            }
         }
         g.publish();
      }
      return any;
   }

   /** The game put blood on what somebody strikes with: it lies on the end that struck. */
   private static void struck(IsoGameCharacter c, Held w, float add) {
      int n = 2 + (int)(3F * Math.min(1F, add * 6F));
      for (int i = 0; i < n; i++) {
         float t = 0.45F * RNG.f() * RNG.f(), u = 1F - t;
         float[] e = w.end;
         put(c, w.s, w.size, e[3] * u + e[0] * t, e[4] * u + e[1] * t, e[5] * u + e[2] * t, 0.05F + 0.05F * RNG.f(), 0.7F + 0.3F * RNG.f());
      }
   }

   /** A patch on what is held, its place in the item's mesh; it goes all round, such a thing being thin. */
   private static void put(IsoGameCharacter c, State g, float size, float x, float y, float z, float r, float amount) {
      State s = c.pzoptLiquid instanceof State q ? q : null;
      if (s == null) {
         c.pzoptLiquid = s = new State();
      }
      if (!wet.contains(c)) {
         wet.add(c);
      }
      g.scale = s.scale * size;
      heldPatches++;
      LiquidWash.markHeld(c, g);
      int i = g.room(x, y, z, r / (UNIT * g.scale), amount, 0);
      if (i < 0) {
         return;
      }
      g.at[i * 3] = x;
      g.at[i * 3 + 1] = y;
      g.at[i * 3 + 2] = z;
      g.run[i * 3] = g.run[i * 3 + 1] = g.run[i * 3 + 2] = 0F;
      g.out3[i * 4] = g.out3[i * 4 + 1] = g.out3[i * 4 + 2] = g.out3[i * 4 + 3] = 0F;
      g.r[i] = r / (UNIT * g.scale);
      g.amount[i] = Math.min(1F, amount);
      g.age[i] = 0F;
      g.bone[i] = -1;
   }

   static long heldDrips, heldPatches;

   static boolean on() {
      return Config.LIQUID_BODIES && (Config.LIQUID_BLOOD || Config.LIQUID_RAIN > 0) && Overrides.enabled() && !HdrMac.MAC && !CoreGl.legacyGl() && !zombie.network.GameServer.server;
   }

   // ------------------------------------------------------------------------------------------------------- game thread

   private static final GlassShards.Rng RNG = new GlassShards.Rng(0xB0D1);
   private static long lastNs;
   private static double time;
   static final java.util.ArrayList<IsoGameCharacter> wet = new java.util.ArrayList<>();
   private static final java.util.ArrayList<IsoGameCharacter> nowWet = new java.util.ArrayList<>();
   static long patches, drips, bodies;

   /** Liquid.frameStart: the bodies near the camera soak, dry, run and drip. */
   static void update(zombie.iso.IsoCell cell, float rain) {
      if (cell == null || !on()) {
         if (!wet.isEmpty()) {
            for (IsoGameCharacter c : wet) {
               c.pzoptLiquid = null;
            }
            wet.clear();
            LiquidWash.off();
         }
         return;
      }
      long t = System.nanoTime();
      float dt = lastNs == 0L ? 0F : Math.min(0.1F, (t - lastNs) * 1e-9F);
      lastNs = t;
      dt = zombie.GameTime.isGamePaused() ? 0F : dt * Math.min(4F, Math.max(0F, zombie.GameTime.getInstance().getTrueMultiplier()));
      time += dt;
      boolean soaks = rain > 0.02F && Config.LIQUID_RAIN > 0;
      LiquidBodySave.update(cell, time);
      corpses(soaks ? rain : 0F);
      for (int i = 0; i < 4 && dt > 0F; i++) {
         IsoGameCharacter me = Near.me(i);
         Held[] mine = me == null ? null : held(me);
         if (mine == null) {
            continue;
         }
         for (Held w : mine) {
            if (w == null || w.item == null) {
               continue;
            }
            float now = LiquidWash.level(w.item);
            if (now > w.s.level + 0.001F && w.item instanceof zombie.inventory.types.HandWeapon) {
               if (!w.drawn) {
                  continue;
               }
               struck(me, w, now - w.s.level);
            }
            LiquidWash.level(w.s, now);
         }
      }
      if (dt > 0F) {
         LiquidWash.update(time, dt);
      }
      if (!soaks && wet.isEmpty() || dt <= 0F) {
         return;
      }
      nowWet.clear();
      if (soaks) {
         for (IsoMovingObject o : cell.getObjectList()) {
            if (o instanceof IsoGameCharacter c && Near.away(c) < NEAR) {
               step(c, rain, dt);
            }
         }
      }
      for (int i = 0; i < wet.size(); i++) { // the rest of those still wet
         IsoGameCharacter c = wet.get(i);
         if (c.pzoptLiquid instanceof State s && s.seen != t) {
            step(c, soaks ? rain : 0F, dt);
         }
      }
      wet.clear();
      wet.addAll(nowWet);
      bodies = wet.size();
   }

   private static void step(IsoGameCharacter c, float rain, float dt) {
      State s = c.pzoptLiquid instanceof State q ? q : null;
      IsoGridSquare sq = c.getCurrentSquare();
      boolean out = rain > 0F && sq != null && sq.isOutside() && c.getVehicle() == null;
      if (s == null) {
         if (!out) {
            return;
         }
         c.pzoptLiquid = s = new State();
      }
      if (s.seen == lastNs) {
         return;
      }
      s.seen = lastNs;
      if (c instanceof IsoAnimal a && a.getData() != null) {
         s.scale = a.getData().getSize();
      }
      s.soak = out ? Math.min(1F, s.soak + dt * (0.25F + 0.75F * rain) * rain / 25F) : Math.max(0F, s.soak - dt / 150F);
      boolean close = Near.away(c) < 16.0;
      AnimationPlayer p = s.n > 0 || close && s.soak > 0.45F ? player(c) : null;
      float blood = run(s, p, null, out ? rain : 0F, dt);
      if (p != null && close && Liquid.on()) {
         s.bloodDrip += dt * Math.min(5F, blood * 2.2F);
         s.drip += dt * Math.max(0F, s.soak - 0.45F) * (out ? 7F * rain : 2.5F);
         if (s.bloodDrip >= 1F) {
            s.bloodDrip -= 1F;
            drop(c, p, s, true);
         }
         if (s.drip >= 1F) {
            s.drip -= 1F;
            drop(c, p, s, false);
         }
      }
      boolean heldWet = stepHeld(c, s, out ? rain : 0F, dt, close);
      if (s.n > 0 || s.soak > 0F || heldWet || s.under != null) {
         s.publish();
         nowWet.add(c);
      } else {
         c.pzoptLiquid = null;
      }
   }

   /** The patches run down, thin and dry. Returns how much of them is still loose enough to fall. */
   private static float run(State s, AnimationPlayer p, float[] own, float rain, float dt) {
      float loose = 0F, dry = Math.max(1F, Config.LIQUID_DRY_S), wash = rain * Config.LIQUID_WASH_PCT / 100F;
      for (int i = 0; i < s.n; i++) {
         s.age[i] += dt * (rain > 0F ? 0.3F : 1F);
         s.amount[i] -= dt * (wash / 45F + (s.age[i] > dry ? 0.5F / dry : 0F));
         if (s.amount[i] < 0.03F) {
            s.remove(i--);
            continue;
         }
         float a = Math.min(1F, s.amount[i]), wet = Math.max(0F, 1F - s.age[i] / (0.35F * dry)), v = 0.10F * a * a * wet * wet + 0.05F * wash * a; // m/s
         if (v > 0.002F && (p != null || own != null)) {
            float[] m = own != null ? own : SKIN;
            if (own != null || skin(p, s.bone[i], m)) { // down, as the bone hangs now, in the rest pose
               float gx = -m[4], gy = -m[5], gz = -m[6], l = (float)Math.sqrt(gx * gx + gy * gy + gz * gz), len = (float)Math.sqrt(s.run[i * 3] * s.run[i * 3] + s.run[i * 3 + 1] * s.run[i * 3 + 1] + s.run[i * 3 + 2] * s.run[i * 3 + 2]);
               float k = v * dt / (UNIT * s.scale * Math.max(1e-4F, l)) * Math.max(0F, 1F - len * UNIT / (0.20F + 0.45F * a)); // it thins as it goes
               s.run[i * 3] += gx * k;
               s.run[i * 3 + 1] += gy * k;
               s.run[i * 3 + 2] += gz * k;
            }
            loose += a * wet;
         }
      }
      return loose;
   }

   static AnimationPlayer player(IsoGameCharacter c) {
      AnimationPlayer p = c.getAnimationPlayer();
      return p != null && p.isReady() && p.getSkinningData() != null ? p : null;
   }

   // ---- bones: ends of capsules, metres round the body (CapsuleShadow's)
   private static final String[] BONES = {"Bip01_Pelvis", "Bip01_Neck", "Bip01_Head", "Bip01_L_Thigh", "Bip01_L_Calf", "Bip01_L_Foot", "Bip01_R_Thigh",
      "Bip01_R_Calf", "Bip01_R_Foot", "Bip01_L_UpperArm", "Bip01_L_Forearm", "Bip01_L_Hand", "Bip01_R_UpperArm", "Bip01_R_Forearm", "Bip01_R_Hand"}; // (CapsuleShadow.BONES)
   private static final int[][] LIMBS = {{0, 1}, {1, 2}, {3, 4}, {4, 5}, {6, 7}, {7, 8}, {9, 10}, {10, 11}, {12, 13}, {13, 14}};
   private static final float[] THICK = {0.17F, 0.12F, 0.10F, 0.075F, 0.10F, 0.075F, 0.065F, 0.055F, 0.065F, 0.055F};
   private static final int[] DRIP_FROM = {11, 14, 11, 14, 2, 10, 13, 4, 7, 0};
   private static final float[] SKIN = new float[12], PT = new float[BONES.length * 3], HIT = new float[3], AXIS = new float[3];
   private static final int[] IDX = new int[BONES.length];
   private static final java.util.IdentityHashMap<Object, int[]> INDEX = new java.util.IdentityHashMap<>();
   private static final float[][] CPT = new float[8][BONES.length * 3];
   private static final int[][] CIDX = new int[8][];
   private static final float[][] CEND = new float[8][12];

   /** Whom a blow may reach (a class of its own: the tests run without the game's characters). */
   private static final class Near {
      static final AnimationPlayer[] CAND = new AnimationPlayer[8];
      static final IsoGameCharacter[] CHR = new IsoGameCharacter[8];
      static final Held[][] HELD = new Held[8][];

      /** The players at this machine (split screen: up to four), null where there is none. */
      static IsoGameCharacter me(int i) {
         return zombie.characters.IsoPlayer.players[i];
      }

      /** How far the nearest of them is, in squares along x and y together. */
      static double away(IsoGameCharacter c) {
         double d = 1e9;
         for (int i = 0; i < 4; i++) {
            IsoGameCharacter p = me(i);
            if (p != null) {
               d = Math.min(d, Math.abs(c.getX() - p.getX()) + Math.abs(c.getY() - p.getY()));
            }
         }
         return d;
      }
   }

   private static int[] index(AnimationPlayer p) {
      Object sd = p.getSkinningData();
      int[] x = INDEX.get(sd);
      if (x == null) {
         if (INDEX.size() > 256) {
            INDEX.clear();
         }
         x = new int[BONES.length];
         for (int i = 0; i < x.length; i++) {
            x[i] = p.getSkinningBoneIndex(BONES[i], -1);
         }
         INDEX.put(sd, x);
      }
      return x;
   }

   /** Skeleton units to metres round the character (ShadowPrep.boneToWorld) and back. */
   static void toWorld(float ang, float scale, float x, float y, float z, float[] o, int at) {
      double c = Math.cos(ang), s = Math.sin(ang);
      float a = -x, u = (float)(a * c - z * s), w = (float)(a * s + z * c), k = UNIT * scale;
      o[at] = u * k;
      o[at + 1] = w * k;
      o[at + 2] = y * k;
   }

   static void toModel(float ang, float scale, float wx, float wy, float wz, float[] o) {
      double c = Math.cos(ang), s = Math.sin(ang);
      float k = 1F / (UNIT * scale), u = wx * k, w = wy * k;
      o[0] = -(float)(u * c + w * s);
      o[1] = wz * k;
      o[2] = (float)(-u * s + w * c);
   }

   /** The bone's skinning matrix, rest pose to model: rows of 4 in {@code o}. */
   static boolean skin(AnimationPlayer p, int bone, float[] o) {
      SkinningData sd = p.getSkinningData();
      if (bone < 0 || bone >= p.getModelTransformsCount() || sd.boneOffset == null || bone >= sd.boneOffset.size() || sd.boneOffset.get(bone) == null) {
         return false;
      }
      mul(p.getModelTransformAt(bone), sd.boneOffset.get(bone), o);
      return true;
   }

   /** Where a limb is in the rest pose, from t0 to t1 of its way: both ends and how thick (0.6 of it). */
   static boolean rest(AnimationPlayer p, int limb, float t0, float t1, float[] o) {
      int[] x = index(p);
      for (int e = 0; e < 2; e++) {
         int bone = x[LIMBS[limb][e]];
         if (!skin(p, bone, SKIN)) {
            return false;
         }
         Matrix4f m = p.getModelTransformAt(bone);
         HIT[0] = m.m03;
         HIT[1] = m.m13;
         HIT[2] = m.m23;
         if (!solve(SKIN, HIT, HIT)) {
            return false;
         }
         System.arraycopy(HIT, 0, o, e * 3, 3);
      }
      for (int j = 0; j < 3; j++) {
         float a = o[j], d = o[3 + j] - a;
         o[j] = a + d * t0;
         o[3 + j] = a + d * t1;
      }
      o[6] = 0.6F * THICK[limb] / UNIT;
      return true;
   }

   /** A · B of the game's matrices (m of row, column: their translation is m03, m13, m23), the upper three rows. */
   static void mul(Matrix4f a, Matrix4f b, float[] o) {
      o[0] = a.m00 * b.m00 + a.m01 * b.m10 + a.m02 * b.m20;
      o[1] = a.m00 * b.m01 + a.m01 * b.m11 + a.m02 * b.m21;
      o[2] = a.m00 * b.m02 + a.m01 * b.m12 + a.m02 * b.m22;
      o[3] = a.m00 * b.m03 + a.m01 * b.m13 + a.m02 * b.m23 + a.m03;
      o[4] = a.m10 * b.m00 + a.m11 * b.m10 + a.m12 * b.m20;
      o[5] = a.m10 * b.m01 + a.m11 * b.m11 + a.m12 * b.m21;
      o[6] = a.m10 * b.m02 + a.m11 * b.m12 + a.m12 * b.m22;
      o[7] = a.m10 * b.m03 + a.m11 * b.m13 + a.m12 * b.m23 + a.m13;
      o[8] = a.m20 * b.m00 + a.m21 * b.m10 + a.m22 * b.m20;
      o[9] = a.m20 * b.m01 + a.m21 * b.m11 + a.m22 * b.m21;
      o[10] = a.m20 * b.m02 + a.m21 * b.m12 + a.m22 * b.m22;
      o[11] = a.m20 * b.m03 + a.m21 * b.m13 + a.m22 * b.m23 + a.m23;
   }

   /** x with m x = v. False: the matrix is flat. */
   static boolean solve(float[] m, float[] v, float[] o) {
      float a = v[0] - m[3], b = v[1] - m[7], c = v[2] - m[11];
      float c0 = m[5] * m[10] - m[6] * m[9], c1 = m[6] * m[8] - m[4] * m[10], c2 = m[4] * m[9] - m[5] * m[8], det = m[0] * c0 + m[1] * c1 + m[2] * c2;
      if (Math.abs(det) < 1e-9F) {
         return false;
      }
      float x = (c0 * a + (m[2] * m[9] - m[1] * m[10]) * b + (m[1] * m[6] - m[2] * m[5]) * c) / det;
      float y = (c1 * a + (m[0] * m[10] - m[2] * m[8]) * b + (m[2] * m[4] - m[0] * m[6]) * c) / det;
      float z = (c2 * a + (m[1] * m[8] - m[0] * m[9]) * b + (m[0] * m[5] - m[1] * m[4]) * c) / det;
      o[0] = x;
      o[1] = y;
      o[2] = z;
      return true;
   }

   private static void points(AnimationPlayer p, int[] idx, float scale, float[] o) {
      float ang = p.getRenderedAngle();
      int count = p.getModelTransformsCount();
      for (int i = 0; i < idx.length; i++) {
         if (idx[i] < 0 || idx[i] >= count) {
            o[i * 3] = Float.NaN;
            continue;
         }
         Matrix4f m = p.getModelTransformAt(idx[i]);
         toWorld(ang, scale, m.m03, m.m13, m.m23, o, i * 3);
      }
   }

   /** liquidBleeding: hips and neck of a body that lies there, metres from its place. */
   static boolean trunk(IsoGameCharacter c, float[] o) {
      AnimationPlayer p = player(c);
      if (p == null) {
         return false;
      }
      points(p, index(p), 1F, PT);
      if (Float.isNaN(PT[0]) || Float.isNaN(PT[3])) {
         return false;
      }
      o[0] = PT[0];
      o[1] = PT[1];
      o[2] = PT[3];
      o[3] = PT[4];
      return true;
   }

   /** liquidBleeding: a drop falls from the wound (limb of LIMBS; 15: from where there is blood on him). False: he lies, or has no bones. */
   static boolean fall(IsoGameCharacter c, int limb, float r) {
      AnimationPlayer p = player(c);
      if (p == null) {
         return false;
      }
      int[] idx = index(p);
      points(p, idx, 1F, PT);
      int from = limb < LIMBS.length ? LIMBS[limb][1] : DRIP_FROM[(int)(RNG.f() * 9.99F)];
      if (limb >= LIMBS.length && c.pzoptLiquid instanceof State s && s.n > 0) {
         int i = (int)(RNG.f() * s.n * 0.999F);
         for (int[] e : LIMBS) {
            from = idx[e[0]] == s.bone[i] ? e[1] : from;
         }
      }
      if (from == 1 || from == 2) { // off the trunk it falls beside him
         from = RNG.f() < 0.5F ? 0 : from;
      }
      if (Float.isNaN(PT[from * 3]) || PT[from * 3 + 2] < 0.12F) {
         return false;
      }
      Liquid.drip(c.getX() + PT[from * 3] + scatter(), c.getY() + PT[from * 3 + 1] + scatter(), c.getZ(), Math.max(0.05F, PT[from * 3 + 2] - 0.05F), r);
      return true;
   }

   /** liquidBleeding: more blood on a body: out of a player's wound (limb, at of its way), for a zombie where it is wet with it already. */
   static void ooze(IsoGameCharacter c, int limb, float at, float lost) {
      if (!on() || c.isOnFloor()) {
         return;
      }
      if (limb >= LIMBS.length) {
         if (c.pzoptLiquid instanceof State s && s.n > 0) {
            int k = 0;
            for (int i = 1; i < s.n; i++) {
               k = s.amount[i] * s.r[i] > s.amount[k] * s.r[k] ? i : k;
            }
            s.amount[k] = Math.min(1F, s.amount[k] + 0.25F * lost);
            s.age[k] *= 1F - 0.6F * lost;
         }
         return;
      }
      AnimationPlayer p = player(c);
      if (p == null) {
         return;
      }
      Near.CAND[0] = p;
      Near.CHR[0] = c;
      CIDX[0] = index(p);
      points(p, CIDX[0], 1F, CPT[0]);
      int a = LIMBS[limb][0] * 3, b = LIMBS[limb][1] * 3;
      float[] o = CPT[0];
      if (!Float.isNaN(o[a]) && !Float.isNaN(o[b])) {
         float z = c.getZ() - (float)Math.floor(c.getZ()), out = 0.7F * THICK[limb], fx = c.getForwardDirectionX(), fy = c.getForwardDirectionY();
         land(1, c.getX() + o[a] + (o[b] - o[a]) * at + fx * out, c.getY() + o[a + 1] + (o[b + 1] - o[a + 1]) * at + fy * out, (int)Math.floor(c.getZ()), o[a + 2] + (o[b + 2] - o[a + 2]) * at + z * LEVEL, 0.05F, 0.03F + 0.05F * lost, 0.2F + 0.5F * lost);
      }
      Near.CAND[0] = null;
      Near.CHR[0] = null;
   }

   /**
    * Liquid.giblet: a wound opens at (x, y), h metres over the floor of level {@code l}, blood goes (dx, dy). Drops are
    * followed through the air in steps; the first body one meets keeps it.
    */
   static void blow(zombie.iso.IsoCell cell, float x, float y, int l, float h, float dx, float dy, float part, float much) {
      float few = (float)Math.sqrt(Math.min(1F, much)), amount = part * much / few; // less blood: fewer spots, and thinner ones
      if (cell == null || !on()) {
         return;
      }
      int n = 0;
      for (IsoMovingObject o : cell.getObjectList()) {
         if (n < Near.CAND.length && o instanceof IsoGameCharacter c && (int)Math.floor(c.getZ()) == l && Math.abs(c.getX() - x) < 2.6F && Math.abs(c.getY() - y) < 2.6F && c.getVehicle() == null) {
            AnimationPlayer p = player(c);
            if (p != null) {
               Near.CAND[n] = p;
               Near.CHR[n] = c;
               CIDX[n] = index(p);
               points(p, CIDX[n], c instanceof IsoAnimal a && a.getData() != null ? a.getData().getSize() : 1F, CPT[n]);
               Held[] hs = Near.HELD[n] = held(c);
               for (int k = 0; hs != null && k < 2; k++) {
                  if (hs[k] == null || !hs[k].ends(p.getRenderedAngle(), 1F, CEND[n], k * 6)) {
                     CEND[n][k * 6] = Float.NaN;
                  }
               }
               n++;
            }
         }
      }
      if (n == 0) {
         return;
      }
      // round the wound itself, out of it with the blow, and a little back towards who struck
      for (int k = 0; k < Math.round(4F * few); k++) {
         float a = (float)Math.atan2(dy, dx) + (k == 0 ? 0F : (RNG.f() - 0.5F) * (k == 3 ? 6F : 2.2F)), q = 0.12F;
         land(n, x + q * (float)Math.cos(a), y + q * (float)Math.sin(a), l, h + (RNG.f() - 0.6F) * q * 1.6F, 0.35F, (k == 0 ? 0.15F : 0.06F + 0.06F * RNG.f()), (k == 0 ? 1F : 0.35F + 0.4F * RNG.f()) * amount);
      }
      int rays = Math.round(14F * few);
      for (int k = 0; k < rays; k++) {
         boolean back = k % 5 == 4;
         float side = (RNG.f() + RNG.f() - 1F) * 0.9F, v = (back ? 1.4F : 2F) + 3F * RNG.f(), s = back ? -v : v;
         float vx = (dx - dy * side) * s, vy = (dy + dx * side) * s, vz = 0.4F + (RNG.f() - 0.35F) * 2.4F, slow = LiquidSource.slower(vz, h, Config.LIQUID_DISTANCE_PCT / 100F), px = x + Math.signum(s) * dx * 0.22F, py = y + Math.signum(s) * dy * 0.22F, pz = h;
         vx *= slow; // (liquidDistancePct: as the drops in the air)
         vy *= slow;
         vz *= slow;
         for (int i = 0; i < 24; i++) {
            px += vx * 0.02F;
            py += vy * 0.02F;
            pz += vz * 0.02F;
            vz -= Air.GRAVITY * 0.02F;
            if (pz < 0F || land(n, px, py, l, pz, 0F, 0.03F + 0.06F * RNG.f() * RNG.f(), (0.35F + 0.6F * RNG.f()) * amount)) {
               break;
            }
         }
      }
      java.util.Arrays.fill(Near.CAND, null);
      java.util.Arrays.fill(Near.CHR, null);
      java.util.Arrays.fill(Near.HELD, null);
   }

   /** A drop at (x, y, h): does it lie on a body (or within {@code reach} of one)? */
   private static boolean land(int n, float x, float y, int l, float h, float reach, float r, float amount) {
      float best = 0F, at = 0F, rx = 0F, ry = 0F, rz = 0F;
      int who = -1, limb = -1;
      for (int i = 0; i < n; i++) {
         float ox = x - Near.CHR[i].getX(), oy = y - Near.CHR[i].getY(), oz = h - (Near.CHR[i].getZ() - l) * LEVEL;
         if (ox * ox + oy * oy > 4F) {
            continue;
         }
         Held[] hs = Near.HELD[i];
         for (int k = 0; hs != null && k < 2; k++) {
            float[] e = CEND[i];
            int q = k * 6;
            if (hs[k] == null || Float.isNaN(e[q])) {
               continue;
            }
            float ex = e[q + 3] - e[q], ey = e[q + 4] - e[q + 1], ez = e[q + 5] - e[q + 2], qx = ox - e[q], qy = oy - e[q + 1], qz = oz - e[q + 2];
            float t = Math.max(0F, Math.min(1F, (qx * ex + qy * ey + qz * ez) / Math.max(1e-6F, ex * ex + ey * ey + ez * ez)));
            qx -= ex * t;
            qy -= ey * t;
            qz -= ez * t;
            float d = (float)Math.sqrt(qx * qx + qy * qy + qz * qz) - 0.05F - 0.4F * reach;
            if (d < best) { // the thing is thin: what meets it stays on it
               float[] v = hs[k].end;
               put(Near.CHR[i], hs[k].s, hs[k].size, v[0] + (v[3] - v[0]) * t, v[1] + (v[4] - v[1]) * t, v[2] + (v[5] - v[2]) * t, r + 0.012F, amount);
               return true;
            }
         }
         float[] p = CPT[i];
         for (int k = 0; k < LIMBS.length; k++) {
            int a = LIMBS[k][0] * 3, b = LIMBS[k][1] * 3;
            if (Float.isNaN(p[a]) || Float.isNaN(p[b])) {
               continue;
            }
            float ex = p[b] - p[a], ey = p[b + 1] - p[a + 1], ez = p[b + 2] - p[a + 2], qx = ox - p[a], qy = oy - p[a + 1], qz = oz - p[a + 2];
            float t = Math.max(0F, Math.min(k == 1 ? 1.6F : 1F, (qx * ex + qy * ey + qz * ez) / Math.max(1e-6F, ex * ex + ey * ey + ez * ez)));
            qx -= ex * t;
            qy -= ey * t;
            qz -= ez * t;
            float d = (float)Math.sqrt(qx * qx + qy * qy + qz * qz) - THICK[k] - reach;
            if (d < best) {
               best = d;
               who = i;
               limb = k;
               at = t;
               rx = qx;
               ry = qy;
               rz = qz;
            }
         }
      }
      if (who < 0) {
         return false;
      }
      IsoGameCharacter c = Near.CHR[who];
      State s = c.pzoptLiquid instanceof State q ? q : null;
      if (s == null) {
         c.pzoptLiquid = s = new State();
      }
      if (c instanceof IsoAnimal a && a.getData() != null) {
         s.scale = a.getData().getSize();
      }
      if (!wet.contains(c)) {
         wet.add(c);
      }
      int bone = CIDX[who][LIMBS[limb][0]];
      if (limb == 1) {
         bone = CIDX[who][2]; // the head itself turns on its own bone
      }
      if (!skin(Near.CAND[who], bone, SKIN)) {
         return true;
      }
      // onto the skin: out from the bone's line by the limb's thickness; the way out is kept too, as the mesh is no capsule
      float[] p = CPT[who];
      int a = LIMBS[limb][0] * 3, b = LIMBS[limb][1] * 3;
      float ax = p[a] + (p[b] - p[a]) * at, ay = p[a + 1] + (p[b + 1] - p[a + 1]) * at, az = p[a + 2] + (p[b + 2] - p[a + 2]) * at, len = (float)Math.sqrt(rx * rx + ry * ry + rz * rz), ang = Near.CAND[who].getRenderedAngle();
      if (len < 1e-3F) {
         return true;
      }
      float k = THICK[limb] * Math.min(1.2F, s.scale) / len;
      toModel(ang, s.scale, ax, ay, az, HIT);
      if (!solve(SKIN, HIT, AXIS)) {
         return true;
      }
      toModel(ang, s.scale, ax + rx * k, ay + ry * k, az + rz * k, HIT);
      solve(SKIN, HIT, HIT);
      float ox = HIT[0] - AXIS[0], oy = HIT[1] - AXIS[1], oz = HIT[2] - AXIS[2], ol = Math.max(1e-5F, (float)Math.sqrt(ox * ox + oy * oy + oz * oz));
      int part = LiquidWash.part(limb, at, rx * c.getForwardDirectionX() + ry * c.getForwardDirectionY() < -0.35F * len), on = LiquidWash.top(c, part);
      LiquidWash.mark(c, on, part);
      int beside = r > 0.06F ? LiquidWash.beside(limb, at) : -1;
      if (beside >= 0) {
         LiquidWash.mark(c, LiquidWash.top(c, beside), beside);
      }
      int i = s.room(HIT[0], HIT[1], HIT[2], r / (UNIT * s.scale), amount, on);
      if (i < 0) {
         patches++;
         return true;
      }
      s.on[i] = on;
      s.part[i] = part;
      s.at[i * 3] = HIT[0];
      s.at[i * 3 + 1] = HIT[1];
      s.at[i * 3 + 2] = HIT[2];
      s.run[i * 3] = s.run[i * 3 + 1] = s.run[i * 3 + 2] = 0F;
      s.out3[i * 4] = ox / ol;
      s.out3[i * 4 + 1] = oy / ol;
      s.out3[i * 4 + 2] = oz / ol;
      s.out3[i * 4 + 3] = 0.75F * ol;
      s.r[i] = r / (UNIT * s.scale);
      if (patches < 12 && LiquidRig.active()) {
         Log.info("harness: liquid: patch " + patches + " on " + c.getClass().getSimpleName() + " " + BONES[LIMBS[limb][0]] + " rest " + HIT[0] + "," + HIT[1] + "," + HIT[2] + " out " + ox + "," + oy + "," + oz + " r " + s.r[i]);
      }
      s.amount[i] = Math.min(1F, amount);
      s.age[i] = 0F;
      s.bone[i] = bone;
      patches++;
      return true;
   }

   /** A body sways: its drops do not all meet the ground in the same spot (squares, most within 0.1). */
   private static float scatter() {
      return (RNG.f() + RNG.f() + RNG.f() - 1.5F) * 0.14F;
   }

   /** One drop off a body: blood from the end of a limb that carries some, water from any. */
   private static void drop(IsoGameCharacter c, AnimationPlayer p, State s, boolean blood) {
      int[] idx = index(p);
      points(p, idx, s.scale, PT);
      int from = DRIP_FROM[(int)(RNG.f() * 9.99F)];
      if (blood && s.n > 0) {
         int i = (int)(RNG.f() * s.n * 0.999F);
         for (int[] e : LIMBS) {
            if (idx[e[0]] == s.bone[i]) {
               from = e[1];
            }
         }
         if (s.bone[i] == idx[2]) {
            from = 2;
         }
      }
      if (!blood && RNG.f() < 0.3F && HairPhysics.tip(c, RNG.f(), PT)) { // (into joint 0's place) long wet hair drips from its tips
         from = 0;
      }
      if (Float.isNaN(PT[from * 3]) || PT[from * 3 + 2] < 0.3F) {
         return; // it lies on the ground: nothing falls, and nothing piles up in one spot
      }
      float z = c.getZ();
      drips++;
      Liquid.drop(blood, c.getX() + PT[from * 3] + scatter(), c.getY() + PT[from * 3 + 1] + scatter(), z, Math.max(0.05F, PT[from * 3 + 2] - 0.06F), 0.003F + 0.0035F * RNG.f() * RNG.f());
   }

   /** pzopt.LiquidWash: what runs off a hand while it washes, blood or water. */
   static void rinsed(IsoGameCharacter c, AnimationPlayer p, State s, int hand, boolean blood) {
      points(p, index(p), s == null ? 1F : s.scale, PT);
      int k = DRIP_FROM[hand] * 3;
      if (!Float.isNaN(PT[k]) && PT[k + 2] > 0.3F) {
         Liquid.drop(blood, c.getX() + PT[k] + 0.4F * scatter(), c.getY() + PT[k + 1] + 0.4F * scatter(), c.getZ(), PT[k + 2] - 0.05F, 0.0035F + 0.002F * RNG.f());
      }
   }

   /** The limb a bone is the root of (LIMBS), or -1. */
   static int limb(AnimationPlayer p, int bone) {
      int[] x = index(p);
      for (int i = LIMBS.length - 1; i >= 0; i--) {
         if (x[i == 1 ? 2 : LIMBS[i][0]] == bone) {
            return i;
         }
      }
      return -1;
   }

   // ---- the dead: their picture is drawn once into the game's atlas and again when enough has dried or washed off

   static final class Corpse {
      final int id = ++corpseIds;
      final State s;
      final java.lang.ref.WeakReference<zombie.iso.objects.IsoDeadBody> body;
      float[] look;
      float drawnSoak, drawnSum;
      double born = time;
      float x, y, z; // where it lay last, and which body it is: its chunk may be put away and come back (LiquidBodySave)
      int outfit;

      Corpse(State s, zombie.iso.objects.IsoDeadBody b) {
         this.s = s;
         this.body = new java.lang.ref.WeakReference<>(b);
      }

      float sum() {
         float a = 0F;
         for (int i = 0; i < this.s.n; i++) {
            a += this.s.amount[i] + Math.min(1F, this.s.age[i] / Math.max(1F, Config.LIQUID_DRY_S));
         }
         return a;
      }

      void take() {
         this.s.publish();
         float[] o = this.s.shown;
         this.look = o == null ? null : o.clone();
         this.drawnSoak = this.s.soak;
         this.drawnSum = this.sum();
      }
   }

   private static int corpseIds;
   static final java.util.ArrayList<Corpse> dead = new java.util.ArrayList<>();
   private static double deadAt, deadLast;
   static long redraws;

   /** IsoGameCharacter.becomeCorpse: the body lies there with what was on it. */
   public static void died(IsoGameCharacter c, zombie.iso.objects.IsoDeadBody b) {
      if (b == null || !(c.pzoptLiquid instanceof State s) || !on()) {
         return;
      }
      c.pzoptLiquid = null;
      wet.remove(c);
      lay(s, b);
   }

   static void lay(State s, zombie.iso.objects.IsoDeadBody b) {
      Corpse d = new Corpse(s, b);
      d.take();
      if (d.look != null) {
         d.x = b.getX();
         d.y = b.getY();
         d.z = b.getZ();
         d.outfit = LiquidBodySave.outfit(b);
         b.pzoptLiquid = d;
         b.invalidateCorpse();
         dead.add(d);
      }
   }

   /** ragdollLimbs: what is on the body a limb comes to lie beside of, for the limb's own picture; a patch lies on its bone, so each keeps its own. */
   static float[] now(IsoGameCharacter c) {
      State s = !on() ? null : c.pzoptLiquid instanceof State q ? q : null;
      if (s == null) {
         return null;
      }
      s.publish();
      float[] o = s.shown;
      return o == null ? null : o.clone();
   }

   public static int id(zombie.iso.objects.IsoDeadBody b) {
      return b.pzoptLiquid instanceof Corpse d ? d.id : 0;
   }

   public static float[] look(zombie.iso.objects.IsoDeadBody b) {
      return b.pzoptLiquid instanceof Corpse d ? d.look : null;
   }

   /** Four times a second: the dead dry, the rain rinses them; at most one picture is drawn again. */
   private static void corpses(float rain) {
      if (dead.isEmpty() || time < deadAt) {
         return;
      }
      float dt = (float)Math.min(2.0, time - deadLast);
      deadAt = time + 0.25;
      deadLast = time;
      Corpse worst = null;
      float most = 0.12F;
      for (int i = dead.size() - 1; i >= 0; i--) {
         Corpse d = dead.get(i);
         zombie.iso.objects.IsoDeadBody b = d.body.get();
         if (b == null || b.getStaticMovingObjectIndex() < 0) {
            dead.remove(i);
            LiquidBodySave.gone(d);
            continue;
         }
         d.x = b.getX();
         d.y = b.getY();
         d.z = b.getZ();
         d.outfit = LiquidBodySave.outfit(b);
         IsoGridSquare sq = b.getSquare();
         boolean out = rain > 0F && sq != null && sq.isOutside();
         d.s.soak = out ? Math.min(1F, d.s.soak + dt * (0.25F + 0.75F * rain) * rain / 25F) : Math.max(0F, d.s.soak - dt / 150F);
         run(d.s, null, null, out ? rain : 0F, dt);
         float off = Math.max(Math.abs(d.s.soak - d.drawnSoak), Math.abs(d.sum() - d.drawnSum) * 0.4F);
         if (off > most) {
            most = off;
            worst = d;
         }
      }
      if (worst != null) {
         worst.take();
         zombie.core.skinnedmodel.DeadBodyAtlas.instance.invalidateBodyTexture(worst.body.get().getAtlasTexture(), worst.body.get());
         redraws++;
      }
   }

   /** liquidPersist: what was on the bodies when the world was saved (LiquidStore's state). */
   static void load(byte[] was) {
      wet.clear();
      dead.clear();
      ITEMS.clear();
      LiquidWash.clear();
      LiquidBodySave.load(was, time);
   }

   static byte[] save() {
      return on() ? LiquidBodySave.save() : null;
   }

   static String stats() {
      return "bodies=" + bodies + " patches=" + patches + " drips=" + drips + " corpses=" + dead.size() + " redraws=" + redraws + " held patches=" + heldPatches + " held drips=" + heldDrips + " binds=" + binds + " " + LiquidWash.stats();
   }

   // ----------------------------------------------------------------------------------------------------- render thread

   private static volatile boolean patched;
   private static final HashSet<String> VERT_OK = new HashSet<>();
   private static int[] loc = new int[256]; // program -> pzWet's location + 1 (0: not asked, -1: has none)
   private static boolean[] set = new boolean[256];
   private static final FloatBuffer BUF = BufferUtils.createFloatBuffer(VEC4 * 4);
   static long binds;

   /** HordeBatch: this one carries blood, which the batch's program does not know; it is drawn on its own. */
   static boolean bloody(ModelSlotRenderData slot) {
      if (!patched || !(slot.object instanceof IsoGameCharacter c)) {
         return false;
      }
      if (c.pzoptLiquid instanceof State s) {
         float[] v = s.shown;
         if (v != null && v[1] > 0F) {
            return true;
         }
         if (c.pzoptHeld instanceof Held[] h) {
            for (Held w : h) {
               if (w != null && w.s.n > 0) {
                  return true;
               }
            }
         }
      }
      return false;
   }

   /** HordeBatch's draw record: how wet by the rain. */
   static float soak(ModelSlotRenderData slot) {
      return patched && slot.object instanceof IsoGameCharacter c && c.pzoptLiquid instanceof State s && s.shown instanceof float[] v ? v[0] : 0F;
   }

   public static void bind(Shader effect, ModelSlotRenderData slot, ModelInstanceRenderData inst) {
      if (!patched || effect == null) {
         return;
      }
      int id = effect.getID();
      if (id < 0) {
         return;
      }
      if (id >= loc.length) {
         int n = Math.max(id + 1, loc.length * 2);
         loc = java.util.Arrays.copyOf(loc, n);
         set = java.util.Arrays.copyOf(set, n);
      }
      if (loc[id] == 0) {
         int l = GL20.glGetUniformLocation(id, "pzWet");
         loc[id] = l < 0 ? -1 : l + 1;
      }
      if (loc[id] < 0) {
         return;
      }
      float[] v = null;
      boolean own = !effect.isStatic();
      if (slot != null && slot.object instanceof IsoGameCharacter c) {
         v = c.pzoptLiquid instanceof State s ? s.shown : null;
         if (!own && c.pzoptHeld instanceof Held[] h && inst != null) {
            for (Held w : h) {
               if (w != null && w.inst == inst.modelInstance) {
                  org.joml.Matrix4f x = inst.xfrm;
                  float[] m = w.m;
                  m[0] = x.m00();
                  m[1] = x.m01();
                  m[2] = x.m02();
                  m[3] = x.m03();
                  m[4] = x.m10();
                  m[5] = x.m11();
                  m[6] = x.m12();
                  m[7] = x.m13();
                  m[8] = x.m20();
                  m[9] = x.m21();
                  m[10] = x.m22();
                  m[11] = x.m23();
                  w.size = (float)Math.sqrt(m[0] * m[0] + m[4] * m[4] + m[8] * m[8]);
                  w.drawn = w.size > 1e-5F;
                  v = c.pzoptLiquid == null ? null : w.s.shown;
                  own = true;
               }
            }
         }
      }
      put(effect, id, v, own);
   }

   private static float[] still; // the dead body being drawn into the atlas

   public static void still(float[] look) {
      still = look;
   }

   /** AnimatedModel: a picture for the atlas (or the interface: dry). */
   public static void bindStill(Shader effect) {
      float[] look = still;
      if (look != null) {
         bindFor = look;
         bind(effect, null, null);
         bindFor = null;
      }
   }

   private static float[] bindFor;

   private static void put(Shader effect, int id, float[] v, boolean own) {
      if (bindFor != null) {
         v = bindFor;
      }
      if (v == null) {
         if (set[id]) {
            GL20.glUniform4f(loc[id] - 1, 0F, 0F, 0F, 0F);
            set[id] = false;
         }
         return;
      }
      int n = own ? (int)v[1] : 0; // what is worn on a bone, or part of a weapon, has a space of its own: only the rain
      BUF.clear();
      BUF.put(v, 0, 4 + n * 12).flip();
      BUF.put(1, n);
      GL20.glUniform4fv(loc[id] - 1, BUF);
      set[id] = true;
      binds++;
   }

   /** After the draw: other paths use these programs too. */
   public static void unbind(Shader effect) {
      if (!patched || effect == null) {
         return;
      }
      int id = effect.getID();
      if (id >= 0 && id < set.length && set[id]) {
         GL20.glUniform4f(loc[id] - 1, 0F, 0F, 0F, 0F);
         set[id] = false;
      }
   }

   // ----------------------------------------------------------------------------------------------------------- shaders

   static final String VERT_DECL = "out vec3 pzWp; flat out vec3 pzWv; // pzopt: liquidBodies, the vertex in the rest pose and the way to the eye\n";
   static final String VERT_BODY = "\n\tpzWp = vertex.xyz; { vec3 r0 = vec3(ModelViewProjection[0].x, ModelViewProjection[1].x, ModelViewProjection[2].x), r1 = vec3(ModelViewProjection[0].y, ModelViewProjection[1].y, ModelViewProjection[2].y),"
      + " r2 = vec3(ModelViewProjection[0].z, ModelViewProjection[1].z, ModelViewProjection[2].z), v = normalize(cross(r0, r1)); pzWv = dot(v, r2) > 0.0 ? -v : v; }\n";

   static final String FRAG_DECL = "uniform vec4 pzWet[" + VEC4 + "]; // rain, patches; a patch: place, radius; its run, how much + how dry; out of the body, how far that may be off\nin vec3 pzWp; flat in vec3 pzWv;\n" + """
      float pzWh(vec3 p) { p = fract(p * vec3(0.1031, 0.1030, 0.0973)); p += dot(p, p.yxz + 33.33); return fract((p.x + p.y) * p.z); }
      float pzWn(vec3 p) {
         vec3 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
         return mix(mix(mix(pzWh(i), pzWh(i + vec3(1, 0, 0)), f.x), mix(pzWh(i + vec3(0, 1, 0)), pzWh(i + vec3(1, 1, 0)), f.x), f.y),
            mix(mix(pzWh(i + vec3(0, 0, 1)), pzWh(i + vec3(1, 0, 1)), f.x), mix(pzWh(i + vec3(0, 1, 1)), pzWh(i + vec3(1, 1, 1)), f.x), f.y), f.z);
      }
      vec4 pzWs; // rain, blood, how dry, -
      void pzWetAlbedo(inout vec3 c, vec3 n) {
         pzWs = vec4(0.0); if (pzWet[0].x <= 0.0 && pzWet[0].y < 0.5) return;
         if (pzWet[0].x > 0.0) { // from the top down, in streaks
            float up = n.y * 0.5 + 0.5; pzWs.x = smoothstep(0.0, 0.35, pzWet[0].x * 1.4 - (1.0 - up) * 0.5 - 0.4 * pzWn(pzWp * vec3(22.0, 6.0, 22.0)));
            float g = dot(c, vec3(0.3, 0.59, 0.11)); c = abs(c + (c - vec3(g)) * (0.25 * pzWs.x)) * (1.0 - 0.44 * pzWs.x);
         }
         //BLOOD
      }
      vec3 pzWetGloss(vec3 n, vec3 l0, vec3 c0, vec3 l1, vec3 c1, vec3 l2, vec3 c2, vec3 amb) {
         float r = pzWs.x * 0.30, b = pzWs.y * (1.0 - pzWs.z) * (1.0 - pzWs.z), k = max(r, b); if (k <= 0.004) return vec3(0.0);
         vec3 v = pzWv; float p = mix(28.0, 80.0, b), f = pow(1.0 - max(dot(n, v), 0.0), 4.0);
         vec3 s = c0 * pow(max(dot(n, normalize(normalize(l0 + 1e-5) + v)), 0.0), p) + c1 * pow(max(dot(n, normalize(normalize(l1 + 1e-5) + v)), 0.0), p) + c2 * pow(max(dot(n, normalize(normalize(l2 + 1e-5) + v)), 0.0), p);
         return (min(s, vec3(1.2)) * 0.75 + amb * (0.06 + 0.55 * f) * (n.y * 0.4 + 0.6)) * k;
      }
      """;

   static final String BLOOD = """
         float m = 0.0, w = 0.0;
         for (int i = 0; i < int(pzWet[0].y); i++) {
            vec4 a = pzWet[1 + i * 3], b = pzWet[2 + i * 3], o = pzWet[3 + i * 3]; vec3 d = pzWp - a.xyz; float len = length(b.xyz), t = 0.0;
            if (dot(d, d) > (a.w * 2.2 + len + o.w) * (a.w * 2.2 + len + o.w)) continue;
            if (len > 1e-4) { t = clamp(dot(d, b.xyz) / (len * len), 0.0, 1.0); d -= b.xyz * t; }
               float h = dot(d, o.xyz); d -= o.xyz * clamp(h, -o.w, o.w);
            float am = floor(b.w) / 255.0, r = a.w * mix(1.0, 0.42, smoothstep(0.0, 0.35, t)) * (0.35 + 1.1 * pzWn(pzWp * (2.2 / a.w) + float(i) * 7.0));
            float k = (1.0 - smoothstep(0.55, 1.0, length(d) / r)) * min(1.0, am * 2.2) * (1.0 - 0.45 * t);
               k = max(k, smoothstep(0.70, 0.76, pzWn(pzWp * (9.0 / a.w) + float(i) * 3.0)) * (1.0 - smoothstep(0.6, 2.1, length(d) / a.w)) * min(1.0, am * 1.6) * 0.9); // spatter
               if (k > m) { m = k; w = fract(b.w); }
         }
         if (m > 0.0) { // wet blood is a dark red film, dry a brown stain
            pzWs.y = m; pzWs.z = w; vec3 film = mix(vec3(0.46, 0.010, 0.010), vec3(0.20, 0.034, 0.022), w); float l = dot(c, vec3(0.33));
            film *= (0.45 + 1.1 * l) * (0.72 + 0.56 * pzWn(pzWp * vec3(34.0, 11.0, 34.0))) * (1.0 - 0.35 * m * m); c = mix(c, film, m * 0.92); // the cloth, the runs and how thick it lies show through
         }
         """;

   private static final java.util.regex.Pattern VERSION = java.util.regex.Pattern.compile("#version\\s+(\\d+)[^\\n]*\\n");
   static boolean noCompileCheck; // the link test

   /** ShaderUnit, after pzopt.EntityShadow's own patch. */
   public static String patchShader(String fileName, String code) {
      if (fileName == null || code == null || !noCompileCheck && (!Config.LIQUID_BODIES_BOOT || !Overrides.enabled() || HdrMac.MAC)) {
         return code;
      }
      String base = fileName.substring(fileName.replace('\\', '/').lastIndexOf('/') + 1);
      if (!base.matches("(basicEffect|animalEffect|pzopt_hordeu?)(_static)?\\.(vert|frag)")) {
         return code;
      }
      java.util.regex.Matcher v = VERSION.matcher(code);
      boolean vert = base.endsWith(".vert");
      if (!v.find()) {
         return code;
      }
      String program = base.substring(0, base.lastIndexOf('.')).replace("_static", ""), head = v.group(), c;
      int version = Integer.parseInt(v.group(1));
      if (vert) {
         int at = code.indexOf("vec4 position = vec4(vertex.xyz"), end = at < 0 ? -1 : code.indexOf('\n', at);
         if (version < 330 || end < 0 || !code.contains("mat4 ModelViewProjection")) {
            return changed(base, code);
         }
         int main = code.indexOf("void main()");
         c = code.substring(0, main) + VERT_DECL + code.substring(main, end) + VERT_BODY + code.substring(end);
      } else {
         String a = "vec3 col = texSample.xyz;", b = "vec4 fragCol = vec4(";
         int ia = code.indexOf(a), ib = code.indexOf(b), main = code.indexOf("void main()");
         if (!VERT_OK.contains(program) || ia < 0 || ib < ia || main < 0 || !code.contains("Light2Direction")) {
            return changed(base, code);
         }
         if (version < 330) {
            head = "#version 330 compatibility\n";
         }
         boolean horde = program.startsWith("pzopt_horde"); // its uniforms come out of the draw's record: misc.w is the rain
         String decl = horde ? FRAG_DECL.replaceFirst("uniform vec4 pzWet\\[\\d+\\]", "vec4 pzWetR").replace("//BLOOD", "").replace("pzWet[0]", "pzWetR") : FRAG_DECL.replace("//BLOOD", BLOOD);
         String to = code.substring(main, ia);
         if (horde) {
            if (!to.contains("pzoptLoad();")) {
               return changed(base, code);
            }
            to = to.replaceFirst("pzoptLoad\\(\\);", "pzoptLoad(); pzWetR = vec4(pzoptDraws[pzoptDraw].misc.w, 0.0, 0.0, 0.0);");
         }
         c = head + code.substring(v.end(), main) + decl + to + a + " pzWetAlbedo(col, normal);" + code.substring(ia + a.length(), ib)
            + "col += pzWetGloss(normal, Light0Direction, Light0Colour, Light1Direction, Light1Colour, Light2Direction, Light2Colour, AmbientColour); // pzopt: liquidBodies\n\t" + code.substring(ib);
      }
      if (!noCompileCheck) {
         int t = GL20.glCreateShader(vert ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER);
         GL20.glShaderSource(t, c);
         GL20.glCompileShader(t);
         boolean ok = GL20.glGetShaderi(t, GL20.GL_COMPILE_STATUS) != GL11.GL_FALSE;
         String log = ok ? "" : GL20.glGetShaderInfoLog(t, 2048);
         GL20.glDeleteShader(t);
         if (!ok) {
            Log.warn("liquid: bodies: " + base + " does not compile, stays as it was: " + log);
            return code;
         }
      }
      if (vert) {
         VERT_OK.add(program);
      } else {
         patched = true;
         Log.info("liquid: wet bodies in " + base);
      }
      return c;
   }

   private static String changed(String base, String code) {
      Log.warn("liquid: bodies: " + base + " has changed shape, no wet bodies on it");
      return code;
   }
}
