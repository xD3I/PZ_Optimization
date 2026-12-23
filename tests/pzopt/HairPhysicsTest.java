package pzopt;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;

/** realHairPhysics: every shipped style's locks are sound, hang as combed at rest, trail a runner, come to rest again, do the same at every frame rate, do not tremble and stay out of the body. */
public class HairPhysicsTest {
   static final String[] NAMES = {"Dummy01", "Bip01", "Bip01_Pelvis", "Bip01_Spine", "Bip01_Spine1", "Bip01_Neck", "Bip01_Head", "Bip01_HeadNub", "Bip01_L_Clavicle", "Bip01_L_UpperArm", "Bip01_L_Forearm",
      "Bip01_L_Hand", "Bip01_L_Finger0", "Bip01_L_Finger0Nub", "Bip01_L_Finger1", "Bip01_L_Finger1Nub", "Bip01_R_Clavicle", "Bip01_R_UpperArm", "Bip01_R_Forearm", "Bip01_R_Hand", "Bip01_R_Finger0",
      "Bip01_R_Finger0Nub", "Bip01_R_Finger1", "Bip01_R_Finger1Nub", "Bip01_BackPack", "Bip01_BackPackNub", "Bip01_L_Thigh", "Bip01_L_Calf", "Bip01_L_Foot", "Bip01_L_Toe0", "Bip01_L_Toe0Nub", "Bip01_R_Thigh",
      "Bip01_R_Calf", "Bip01_R_Foot", "Bip01_R_Toe0", "Bip01_R_Toe0Nub", "Bip01_DressFront", "Bip01_DressFront02", "Bip01_DressFrontNub", "Bip01_DressBack", "Bip01_DressBack02", "Bip01_DressBackNub",
      "Bip01_Prop1", "Bip01_Prop2", "Translation_Data"};

   static HashMap<String, Integer> bones() {
      HashMap<String, Integer> m = new HashMap<>();
      for (int i = 0; i < NAMES.length; i++) {
         m.put(NAMES[i], i);
      }
      return m;
   }

   /** The palette of a standing body whose head is turned (radians) about its joint, all of it raised by y. */
   static FloatBuffer pose(float yaw, float pitch, float roll, float y) {
      FloatBuffer p = org.lwjgl.BufferUtils.createFloatBuffer(960);
      pose(p, yaw, pitch, roll, y);
      return p;
   }

   static void pose(FloatBuffer p, float yaw, float pitch, float roll, float y) {
      p.clear();
      p.limit(NAMES.length * 16);
      org.joml.Matrix4f h = new org.joml.Matrix4f().translate(0F, 0.8246F + y, 0.03F).rotateY(yaw).rotateX(pitch).rotateZ(roll).translate(0F, -0.8246F, -0.03F), id = new org.joml.Matrix4f().translate(0F, y, 0F);
      for (int i = 0; i < NAMES.length; i++) {
         org.joml.Matrix4f m = NAMES[i].startsWith("Bip01_Head") ? h : id;
         p.put(i * 16, m.m00()).put(i * 16 + 1, m.m10()).put(i * 16 + 2, m.m20()).put(i * 16 + 3, m.m30()).put(i * 16 + 4, m.m01()).put(i * 16 + 5, m.m11()).put(i * 16 + 6, m.m21()).put(i * 16 + 7, m.m31())
            .put(i * 16 + 8, m.m02()).put(i * 16 + 9, m.m12()).put(i * 16 + 10, m.m22()).put(i * 16 + 11, m.m32()).put(i * 16 + 12, 0F).put(i * 16 + 13, 0F).put(i * 16 + 14, 0F).put(i * 16 + 15, 1F);
      }
   }

   static HairPhysics.State state(HairPhysics.Rig r) {
      return new HairPhysics.State(r);
   }

   static void skin(RealHair.Mesh m, FloatBuffer p, float[] out) {
      ByteBuffer b = m.vertices().buffer;
      for (int i = 0; i < m.vertices().numVertices; i++) {
         float x = b.getFloat(i * 64), y = b.getFloat(i * 64 + 4), z = b.getFloat(i * 64 + 8);
         for (int a = 0; a < 3; a++) {
            float t = 0F;
            for (int k = 0; k < 4; k++) {
               float w = b.getFloat(i * 64 + 24 + k * 4);
               if (w > 0F) {
                  int q = (int)b.getFloat(i * 64 + 40 + k * 4) * 16 + a * 4;
                  t += w * (p.get(q) * x + p.get(q + 1) * y + p.get(q + 2) * z + p.get(q + 3));
               }
            }
            out[i * 3 + a] = t;
         }
      }
   }

   record Style(String name, HairPhysics.Rig rig, RealHair.Mesh[] mesh, RealHair.Mesh[] plain) {
   }

   static HashMap<String, Style> load() throws Exception {
      byte[] all = Files.readAllBytes(Path.of("src/media/ui/pzopt/hair/hair.bin"));
      HashMap<String, RealHair.Style> styles = new HashMap<>();
      RealHair.read(all, styles);
      HashMap<String, Style> out = new HashMap<>();
      for (RealHair.Style s : styles.values()) {
         byte[] raw = RealHair.inflate(Arrays.copyOfRange(all, (int)s.offset, (int)s.offset + s.packed), s.size);
         RealHair.Mesh[] m = RealHair.meshes(raw, bones(), s.place), plain = RealHair.meshes(raw, bones(), s.place);
         out.put(s.name.substring(s.name.lastIndexOf('/') + 1), new Style(s.name, HairPhysics.rig(s.name, m, bones(), null), m, plain));
      }
      return out;
   }

   public static void main(String[] args) throws Exception {
      laws();
      HashMap<String, Style> styles = load();
      int swing = 0, locks = 0;
      float turned = 0F;
      for (Style s : styles.values()) {
         if (s.rig == null) {
            continue;
         }
         swing++;
         HairPhysics.Rig r = s.rig;
         locks += r.locks;
         HashSet<Integer> slots = new HashSet<>(), own = new HashSet<>();
         for (int l = 0; l < 2; l++) {
            ByteBuffer b = s.plain[l].vertices().buffer;
            for (int i = 0; i < s.plain[l].vertices().numVertices; i++) {
               for (int k = 0; k < 4; k++) {
                  if (b.getFloat(i * 64 + 24 + k * 4) > 0F) {
                     own.add((int)b.getFloat(i * 64 + 40 + k * 4));
                  }
               }
            }
         }
         for (int k = 0; k < r.slot.length; k++) {
            Check.check(k % r.joints == 0 ? r.slot[k] == -1 : r.slot[k] >= 0 && r.slot[k] < 60 && slots.add(r.slot[k]) && !own.contains(r.slot[k]), s.name + ": joint " + k + " in slot " + r.slot[k]);
            Check.check(Math.abs(r.weight[k * 3] + r.weight[k * 3 + 1] + r.weight[k * 3 + 2] - 1F) < 1e-3F, s.name + ": joint weights");
         }
         for (int l = 0; l < 2; l++) {
            int n = s.mesh[l].vertices().numVertices;
            ByteBuffer b = s.mesh[l].vertices().buffer;
            for (int i = 0; i < n; i++) {
               float w = 0F;
               for (int k = 0; k < 4; k++) {
                  w += b.getFloat(i * 64 + 24 + k * 4);
                  int q = (int)b.getFloat(i * 64 + 40 + k * 4);
                  Check.check(b.getFloat(i * 64 + 24 + k * 4) <= 0F || slots.contains(q) || own.contains(q), s.name + ": vertex bone " + q);
               }
               Check.check(Math.abs(w - 1F) < 1e-3F, s.name + ": vertex weights " + w);
            }
            // at rest the hair is where the game's own bones put it: exactly on a straight head, nearly on a turned one (a lock has one mix of bones a joint)
            float[] a = new float[n * 3], c = new float[n * 3];
            for (int t = 0; t < 2; t++) {
               FloatBuffer p = pose(t * 0.5F, t * 0.3F, 0F, 0F);
               skin(s.plain[l], p, a);
               p.limit(960);
               HairPhysics.step(state(r), p, -1F, 0.7F, 0F, 0F, 0F);
               skin(s.mesh[l], p, c);
               float worst = 0F;
               for (int i = 0; i < n * 3; i++) {
                  worst = Math.max(worst, Math.abs(a[i] - c[i]));
               }
               Check.check(worst < (t == 0 ? 2e-5F : 0.05F), s.name + ": at rest " + worst + " off, pose " + t);
               turned = t == 1 ? Math.max(turned, worst) : turned;
            }
         }
      }
      for (String n : new String[] {"f_hair_long", "f_hair_long2", "f_hair_bob", "m_hair_metal", "m_hair_ponytail", "f_hair_ponytail", "kate_hair_longcurly", "bob_beard_long", "bob_beard_longscruffy", "m_hair_mullet"}) {
         Check.check(styles.get(n).rig != null, n + " swings");
      }
      for (String n : new String[] {"m_hair_crewcut", "f_hair_bun", "bob_hair_spike", "bob_beard_moustache", "bob_beard_chin", "bob_hair_flattop"}) {
         Check.check(styles.get(n).rig == null, n + " does not");
      }
      pack(styles.get("f_hair_long2"));
      StringBuilder say = new StringBuilder();
      for (String n : new String[] {"f_hair_long2", "f_hair_bob", "m_hair_ponytail", "bob_beard_long"}) {
         say.append("; ").append(motion(styles.get(n)));
      }
      System.out.println("HairPhysicsTest ok (" + swing + " of " + styles.size() + " styles swing, " + locks / swing + " locks a style, turned head " + turned + say + ")");
   }

   /** Runs two seconds, stands ten: the greatest distance on the way, what is left at the end (a tip may lie on the shoulder a while before it slips off). */
   private static float[] run(HairPhysics.Rig r, int fps, float[] track) {
      HairPhysics.State s = state(r);
      FloatBuffer p = pose(0F, 0F, 0F, 0F);
      float angle = 0.9F, x = 0F, dt = 1F / fps, most = 0F;
      for (int f = 0; f < fps * 12; f++) {
         float t = f * dt, v = t < 2F ? Math.min(3F, t * 12F) : 0F, dx = v * dt;
         pose(p, 0F, 0F, 0F, t < 2F ? 0.012F * (float)Math.sin(t * 17F) : 0F);
         p.limit(960);
         HairPhysics.step(s, p, f == 0 ? -1F : dt, angle, dx * (float)Math.sin(angle), 0F, -dx * (float)Math.cos(angle)); // its face looks along (sin, -cos)
         int tip = (r.joints - 1) * 3;
         for (int g = 0; g < r.locks; g++) {
            int i = g * r.joints * 3 + tip;
            float d = (float)Math.sqrt(s.off[i] * s.off[i] + s.off[i + 1] * s.off[i + 1] + s.off[i + 2] * s.off[i + 2]);
            most = Math.max(most, d);
            if (f < fps * 5 && (f + 1) % (fps / 10) == 0) {
               track[(f + 1) / (fps / 10) - 1] += (s.off[i] * (float)Math.sin(angle) - s.off[i + 2] * (float)Math.cos(angle)) / r.locks; // ahead of the head
            }
         }
      }
      float left = 0F;
      for (float o : s.off) {
         left = Math.max(left, Math.abs(o));
      }
      return new float[] {most, left};
   }

   private static String motion(Style s) {
      HairPhysics.Rig r = s.rig;
      float[] a = new float[50], b = new float[50], c = new float[50];
      float[] e = run(r, 60, a);
      run(r, 240, b);
      run(r, 30, c);
      float back = 0F, apart = 0F, apart30 = 0F, most = 0F;
      for (int i = 0; i < 50; i++) {
         back += i >= 10 && i < 20 ? b[i] / 10F : 0F;
         apart = Math.max(apart, Math.abs(a[i] - b[i]));
         apart30 = Math.max(apart30, Math.abs(c[i] - b[i]));
         most = Math.max(most, Math.abs(b[i]));
      }
      Check.check(back < -0.002F, s.name + ": trails a runner, " + back);
      Check.check(e[0] < 0.45F && e[0] > 0.004F, s.name + ": moves, but not wildly: " + e[0]);
      Check.check(e[1] < 0.001F, s.name + ": comes to rest, " + e[1] + " left");
      // (a frame of 60 fps is 16 ms late with a sudden stop: a third of a stiff beard's swing)
      Check.check(apart < most * 0.35F && apart30 < most * 0.5F, s.name + ": the same at 30, 60 and 240 fps: " + apart30 + ", " + apart + " apart of " + most);
      // a head that moves 60 times a second under 240 frames: the hair moves with it, frame to frame no more than under a smooth one
      double[] rough = new double[2];
      for (int k = 0; k < 2; k++) {
         HairPhysics.State q = state(r);
         FloatBuffer p = pose(0F, 0F, 0F, 0F);
         float[] was = new float[q.off.length], was2 = new float[q.off.length];
         for (int f = 0; f < 480; f++) {
            float t = (k == 0 ? f : f / 4 * 4) / 240F, step = k == 0 ? 3F / 240F : f % 4 == 0 ? 3F / 60F : 0F;
            pose(p, 0.3F * (float)Math.sin(t * 6F), 0F, 0F, 0.012F * (float)Math.sin(t * 17F));
            p.limit(960);
            HairPhysics.step(q, p, f == 0 ? -1F : 1F / 240F, 0F, 0F, 0F, -step);
            for (int i = 0; i < was.length && f > 240; i++) {
               rough[k] = Math.max(rough[k], Math.abs(q.off[i] - 2 * was[i] + was2[i]));
            }
            System.arraycopy(was, 0, was2, 0, was.length);
            System.arraycopy(q.off, 0, was, 0, was.length);
         }
      }
      Check.check(rough[1] < 0.0065, s.name + ": a head in steps shakes the hair by " + rough[1] + " (smooth " + rough[0] + ")");
      // a shaken, nodding head in a gale: finite, and no joint deeper in the body than the animation puts it
      HairPhysics.State q = state(r);
      FloatBuffer p = pose(0F, 0F, 0F, 0F);
      float deep = 0F;
      Air.blow(14F, 1F);
      q.wind[3] = 1F;
      for (int f = 0; f < 1200; f++) {
         float t = f / 120F;
         pose(p, 1.1F * (float)Math.sin(t * 9F), 0.7F * (float)Math.sin(t * 5F), 0.4F * (float)Math.sin(t * 7F), 0F);
         p.limit(960);
         Air.time = t;
         HairPhysics.step(q, p, f == 0 ? -1F : 1F / 120F, t * 2F, 0.02F * (float)Math.sin(t * 3F), 0F, 0F);
         for (int k = 0; k < r.slot.length; k++) {
            if (r.slot[k] >= 0) {
               deep = Math.max(deep, headDepth(p, q, k, t * 2F));
            }
         }
         for (float o : q.off) {
            Check.check(Math.abs(o) < 1F, s.name + ": stays on the head: " + o);
         }
      }
      Check.check(deep < 0.012F, s.name + ": a joint " + deep + " inside the head");
      long t0 = 0;
      for (int f = 0; f < 60000; f++) {
         if (f == 40000) {
            t0 = System.nanoTime();
         }
         Air.time = f / 120.0;
         HairPhysics.step(q, p, 1F / 120F, f * 0.01F, 0.01F, 0F, 0F);
      }
      double us = (System.nanoTime() - t0) / 20000 / 1e3;
      // the wind bends it, a stronger one more; wet hair less; behind a wall hardly; none, not at all
      float calm = lean(r, 0F, 1F, 0F), some = lean(r, 3F, 1F, 0F), much = lean(r, 9F, 1F, 0F), damp = lean(r, 9F, 1F, 1F), lee = lean(r, 9F, 0.15F, 0F);
      Check.check(calm < 1e-4F && some > 2e-4F && much > some * 1.5F && damp < much * 0.75F && lee < much * 0.35F, s.name + ": leans in the wind " + calm + ", " + some + ", " + much + ", wet " + damp + ", behind a wall " + lee);
      Check.check(us < 60, s.name + ": " + us + " us a frame");
      return String.format(java.util.Locale.ROOT, "%s: %d x %d joints, trails %.3f, most %.3f, 30/60 against 240 fps %.4f/%.4f, steps %.4f (smooth %.4f), depth %.4f, %.1f us", s.name.substring(s.name.lastIndexOf('/') + 1), r.locks, r.joints - 1,
         -back, e[0], apart30, apart, rough[1], rough[0], deep, us);
   }

   /** How far the tips hang downwind after four seconds of it, on the mean of the last two. */
   private static float lean(HairPhysics.Rig r, float speed, float shelter, float wet) {
      HairPhysics.State q = state(r);
      FloatBuffer p = pose(0F, 0F, 0F, 0F);
      Air.blow(speed, 1F);
      q.wind[3] = shelter;
      q.wet = wet;
      float l = (float)Math.sqrt(Air.windX * Air.windX + Air.windY * Air.windY) + 1e-9F, sum = 0F;
      for (int f = 0; f < 480; f++) {
         Air.time = f / 120.0;
         p.limit(960);
         HairPhysics.step(q, p, f == 0 ? -1F : 1F / 120F, 0.4F, 0F, 0F, 0F);
         for (int g = 1; g <= r.locks && f >= 240; g++) {
            int i = g * r.joints * 3 - 3;
            sum += (q.off[i] * Air.windX + q.off[i + 2] * Air.windY) / l / r.locks / 240F;
         }
      }
      return Math.abs(sum);
   }

   /** Under a backpack the hair on the back stays where it is; the rest swings on. */
   private static void pack(Style st) {
      HairPhysics.Rig r = st.rig;
      HairPhysics.State q = state(r);
      q.pack = true;
      FloatBuffer p = pose(0F, 0F, 0F, 0F);
      Air.blow(12F, 1F);
      q.wind[3] = 1F;
      float held = 0F, loose = 0F;
      for (int f = 0; f < 480; f++) {
         Air.time = f / 120.0;
         pose(p, 0.8F * (float)Math.sin(f * 0.05F), 0F, 0F, 0F);
         p.limit(960);
         HairPhysics.step(q, p, f == 0 ? -1F : 1F / 120F, f * 0.03F, 0F, 0F, 0F);
         for (int k = 0; k < r.under.length; k++) {
            float d = Math.abs(q.off[k * 3]) + Math.abs(q.off[k * 3 + 1]) + Math.abs(q.off[k * 3 + 2]);
            held = r.under[k] >= 0.99F ? Math.max(held, d) : held;
            loose = r.under[k] <= 0F ? Math.max(loose, d) : loose;
         }
      }
      Check.check(held > 0F && held < 0.02F && loose > 0.03F, st.name + ": under a backpack " + held + ", beside it " + loose);
   }

   /** The liquid blood's and the rain's laws, as their shaders have them. */
   private static void laws() {
      Check.check(LiquidGlsl.WIND.contains("k = 0.0004 / max(r, 0.002) * s * dt * open;") && Air.DRAG == 0.0004F && Air.LEAST_RADIUS == 0.002F, "one drag");
      Check.check(LiquidGlsl.WIND.contains("return w + d / (1.0 + k * mix(1.0, uWind.z, min(1.0, length(w) / max(s, 1e-3))));"), "the wind takes a drop along, never past its own speed");
      Check.check(LiquidGlsl.COMMON.contains("#define LEVEL 2.4494898") && Liquid.LEVEL == 2.4494898F, "one height of a storey");
      // A drop of 2 mm and a lock: the wind pushes both alike from rest, still air slows both alike. (Between the two they differ since 2026-12-23: a drop
      // flew at up to TAKE times the wind's speed. A lock is held by the head and comes nowhere near that: HairPhysics keeps the old form.)
      float h = 1F / 120F;
      for (float[] c : new float[][] {{5F, 0F}, {0F, 6F}}) { // the wind, its own speed
         float[] d = {c[1]}, l = {c[1] / 1.5F};
         drop(d, c[0], h);
         float air = HairPhysics.AIR * Math.abs(c[0] / 1.5F - l[0]) * h; // (as in HairPhysics.move)
         l[0] += l[0] * (1F / (1F + air) - 1F) + c[0] / 1.5F * (1F - 1F / (1F + air * Air.TAKE));
         Check.check(Math.abs(l[0] * 1.5F - d[0]) < 0.001F, "wind " + c[0] + ", speed " + c[1] + ": a lock " + l[0] * 1.5F + ", a drop " + d[0]);
      }
      float[] d = {0F};
      for (int i = 0; i < 1200; i++) {
         drop(d, 8F, h);
         Check.check(d[0] <= 8F, "a drop is faster than the wind that carries it: " + d[0]);
      }
      Check.check(d[0] > 7F, "after ten seconds it goes with the wind: " + d[0]);
   }

   /** LiquidGlsl.blow along the wind, a drop of 2 mm. */
   private static void drop(float[] v, float w, float h) {
      float d = v[0] - w, s = Math.abs(d), k = Air.DRAG / Air.LEAST_RADIUS * s * h;
      v[0] = w + d / (1F + k * (1F + (Air.TAKE - 1F) * Math.min(1F, w / Math.max(s, 1e-3F))));
   }

   /** How much deeper in the skull a joint is than its animated place (0 = not). */
   private static float headDepth(FloatBuffer p, HairPhysics.State s, int k, float angle) {
      float sin = (float)Math.sin(angle), cos = (float)Math.cos(angle);
      float[] d = new float[2];
      for (int e = 0; e < 2; e++) {
         float wx = s.at[k * 3] + e * s.off[k * 3], y = s.at[k * 3 + 1] + e * s.off[k * 3 + 1], wz = s.at[k * 3 + 2] + e * s.off[k * 3 + 2], x = -wx * cos - wz * sin, z = -wx * sin + wz * cos;
         float[] a = at(p, 0.916F, 0F), b = at(p, 0.916F, 0.046F);
         float ex = b[0] - a[0], ey = b[1] - a[1], ez = b[2] - a[2], t = Math.max(0F, Math.min(1F, ((x - a[0]) * ex + (y - a[1]) * ey + (z - a[2]) * ez) / (ex * ex + ey * ey + ez * ez)));
         d[e] = Math.min(0.060F, (float)Math.sqrt(Math.pow(x - a[0] - t * ex, 2) + Math.pow(y - a[1] - t * ey, 2) + Math.pow(z - a[2] - t * ez, 2)));
      }
      return Math.max(0F, d[0] - d[1]);
   }

   private static float[] at(FloatBuffer p, float y, float z) {
      int m = 6 * 16; // Bip01_Head
      return new float[] {p.get(m + 1) * y + p.get(m + 2) * z + p.get(m + 3), p.get(m + 5) * y + p.get(m + 6) * z + p.get(m + 7), p.get(m + 9) * y + p.get(m + 10) * z + p.get(m + 11)};
   }
}
