import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import zombie.core.physics.Bullet;

/**
 * The game's own libPZBullet with its ragdolls, without the game (docs/findings-ragdoll-muscles-*.md): a flat floor, the
 * skeleton and poses from the animation clip cache (~/Zomboid/pzopt/anims), the joints from media/scripts/ragdolls.
 * Same call order and spaces as RagdollBuilder / RagdollController / WorldSimulation.
 */
final class RigWorld {
   static final String GAME = System.getProperty("rig.game", "/games/steamapps/common/ProjectZomboid/projectzomboid");
   static final String[] BONES = {"Dummy01", "Bip01", "Bip01_Pelvis", "Bip01_Spine", "Bip01_Spine1", "Bip01_Neck", "Bip01_Head", "Bip01_L_Clavicle",
         "Bip01_L_UpperArm", "Bip01_L_Forearm", "Bip01_L_Hand", "Bip01_L_Finger0", "Bip01_L_Finger1", "Bip01_R_Clavicle", "Bip01_R_UpperArm",
         "Bip01_R_Forearm", "Bip01_R_Hand", "Bip01_R_Finger0", "Bip01_R_Finger1", "Bip01_BackPack", "Bip01_L_Thigh", "Bip01_L_Calf", "Bip01_L_Foot",
         "Bip01_L_Toe0", "Bip01_R_Thigh", "Bip01_R_Calf", "Bip01_R_Foot", "Bip01_R_Toe0", "Bip01_DressFront", "Bip01_DressFront02", "Bip01_DressBack",
         "Bip01_DressBack02", "Bip01_Prop1", "Bip01_Prop2", "Translation_Data"};
   // parents as the game's own skeleton has them (a devRagdollTrace run's `hierarchy`): thighs under the spine, collarbones under the neck
   static final int[] PARENT = {-1, 0, 1, 2, 3, 4, 5, 5, 7, 8, 9, 10, 10, 5, 13, 14, 15, 16, 16, 4, 3, 20, 21, 22, 3, 24, 25, 26, 2, 28, 2, 30, 1, 1, 0};
   static final String[] PART = {"pelvis", "spine", "head", "l_thigh", "l_calf", "r_thigh", "r_calf", "l_arm", "l_fore", "r_arm", "r_fore"};
   static final int N = BONES.length, PARTS = 11;

   record Key(float t, float[] prs) {}

   /** Bone poses of one clip: bone name -> keys (time, px py pz qx qy qz qw), as the game keeps them after import. */
   record Clip(String name, float dur, Map<String, List<Key>> bones) {
      float[] sample(int bone, float t) {
         List<Key> k = bones.get(BONES[bone]);
         if (k == null) return new float[] {0, 0, 0, 0, 0, 0, 1};
         Key a = k.get(0), b = k.get(k.size() - 1);
         for (int i = 0; i + 1 < k.size(); i++) if (k.get(i).t <= t && t <= k.get(i + 1).t) { a = k.get(i); b = k.get(i + 1); break; }
         if (t <= k.get(0).t) b = a = k.get(0);
         float f = b.t > a.t ? Math.max(0, Math.min(1, (t - a.t) / (b.t - a.t))) : 0;
         float[] o = new float[7];
         float dot = 0;
         for (int i = 3; i < 7; i++) dot += a.prs[i] * b.prs[i];
         for (int i = 0; i < 7; i++) o[i] = a.prs[i] * (1 - f) + b.prs[i] * f * (i > 2 && dot < 0 ? -1 : 1);
         float n = (float)Math.sqrt(o[3] * o[3] + o[4] * o[4] + o[5] * o[5] + o[6] * o[6]);
         for (int i = 3; i < 7; i++) o[i] /= n;
         return o;
      }
   }

   static Map<String, Clip> clips(String... names) throws IOException {
      Set<String> want = new HashSet<>(Arrays.asList(names));
      Map<String, Clip> out = new TreeMap<>();
      for (File f : new File(System.getProperty("user.home"), "Zomboid/pzopt/anims").listFiles()) { // pzopt.AnimClipFormat, version 2
         if (!f.getName().endsWith(".bin")) continue;
         ByteBuffer in = ByteBuffer.wrap(Files.readAllBytes(f.toPath()));
         if (in.remaining() < 12 || in.getInt() != 0x505A4143 || in.getInt() != 2) continue;
         int len = in.getInt();
         DataInputStream h = new DataInputStream(new ByteArrayInputStream(in.array(), 12, len));
         int n = h.readInt(), total = 0;
         String[] key = new String[n], name = new String[n];
         float[] dur = new float[n];
         int[] keys = new int[n];
         boolean any = false;
         for (int c = 0; c < n; c++) {
            key[c] = h.readUTF();
            name[c] = h.readUTF();
            dur[c] = h.readFloat();
            h.readBoolean(); h.readBoolean();
            total += keys[c] = h.readInt();
            any |= want.contains(key[c]);
         }
         if (!any) continue;
         String[] bones = new String[h.readInt()];
         for (int i = 0; i < bones.length; i++) bones[i] = h.readUTF();
         int nv = h.readInt(), nq = h.readInt(), v = 12 + len, q = v + nv * 12, t = q + nq * 16, k = t + total * 4;
         in.order(ByteOrder.LITTLE_ENDIAN);
         for (int c = 0; c < n; c++) {
            Map<String, List<Key>> m = new HashMap<>();
            for (int i = 0; i < keys[c]; i++, t += 4, k += 16) {
               float[] p = new float[7];
               int pv = v + in.getInt(k + 4) * 12, pq = q + in.getInt(k + 8) * 16;
               for (int j = 0; j < 3; j++) p[j] = in.getFloat(pv + j * 4);
               for (int j = 0; j < 4; j++) p[3 + j] = in.getFloat(pq + j * 4);
               m.computeIfAbsent(bones[in.getInt(k) & 0xFFFF], x -> new ArrayList<>()).add(new Key(in.getFloat(t), p));
            }
            if (want.contains(key[c])) out.put(key[c], new Clip(name[c], dur[c], m));
         }
      }
      return out;
   }

   static List<Map<String, String>> script(String file) throws IOException {
      List<Map<String, String>> l = new ArrayList<>();
      Map<String, String> cur = null;
      for (String s : Files.readAllLines(Path.of(GAME, "media/scripts/ragdolls", file))) {
         s = s.trim();
         if (s.startsWith("ragdoll ")) { cur = new HashMap<>(); cur.put("name", s.substring(8)); l.add(cur); }
         else if (cur != null && s.contains("=")) { String[] kv = s.replace(",", "").split("="); cur.put(kv[0].trim(), kv[1].trim()); }
      }
      return l;
   }

   static float[] pack(List<Map<String, String>> l, String... keys) {
      List<Float> o = new ArrayList<>();
      for (Map<String, String> m : l) for (String k : keys) {
         boolean vec = k.startsWith("*");
         String v = m.getOrDefault(vec ? k.substring(1) : k, vec ? "0 0 0" : "0");
         for (String p : v.split("\\s+")) o.add(p.equals("true") ? 1F : p.equals("false") ? 0F : Float.parseFloat(p));
      }
      float[] a = new float[o.size()];
      for (int i = 0; i < a.length; i++) a[i] = o.get(i);
      return a;
   }

   static Clip tpose;
   /** -Drig.origin=game|zero|near|beyond: the rig at the real map spot (8027, 11194), with the physics origin where the game puts it, at 0, or a cell away; bodies read in the library's own coordinates. */
   static final String ORIGIN = System.getProperty("rig.origin", "");
   /** -Drig.far=true or -Drig.off=-64000: as far off the library's origin as Rosewood is in the game (a float has steps of 8 mm there), bodies read in the map's coordinates; unset = close to 0. */
   static final boolean FAR = Boolean.getBoolean("rig.far");
   static final int OFF = !ORIGIN.isEmpty() ? 0 : Integer.getInteger("rig.off", FAR ? -64000 : 0);
   static final int CX = !ORIGIN.isEmpty() ? 1003 : Integer.getInteger("rig.cx", FAR ? 1003 : 40), CY = !ORIGIN.isEmpty() ? 1399 : Integer.getInteger("rig.cy", FAR ? 1003 : 40); // the chunk the rig stands on
   static int OX, OY; // -Drig.origin: a body at map x is at x - OX in the library
   static final float X = CX * 8 + 4.5F, Y = CY * 8 + 4.5F;

   static void open() throws Exception {
      System.load(GAME + "/natives/libPZBullet64.so");
      Bullet.initPZBullet();
      tpose = clips("Bob_TPose").get("Bob_TPose");
      Bullet.defineRagdollBodyDynamics(pack(script("ragdoll_bodydynamics.txt"), "part", "linearDamping", "angularDamping", "deactivationTime",
            "linearSleepingThreshold", "angularSleepingThreshold", "friction", "rollingFriction"), false);
      Bullet.defineRagdollConstraints(pack(script("ragdoll_constraints.txt"), "joint", "constraintType", "constraintPartA", "constraintPartB", "*constraintAxisA",
            "*constraintAxisB", "*constraintPositionOffsetA", "*constraintPositionOffsetB", "*constraintLimit", "*constraintLimitExtended"), false);
      Bullet.defineRagdollAnchors(pack(script("ragdoll_anchors.txt"), "bone", "bodyPart", "reverse", "original", "enabled"), false);
      Bullet.defineRagdollBodyPartInfo(pack(script("ragdoll_bodypartinfo.txt"), "part", "calculateLength", "radius", "height", "gap", "shape", "mass", "*offset"), false);
      OX = ORIGIN.equals("game") ? -64000 : ORIGIN.equals("near") ? CX * 8 / 256 * 256 : ORIGIN.equals("beyond") ? CX * 8 / 256 * 256 + 1024 : 0; OY = ORIGIN.equals("game") ? -64000 : ORIGIN.equals("near") ? CY * 8 / 256 * 256 : ORIGIN.equals("beyond") ? CY * 8 / 256 * 256 + 1024 : 0;
      if (!ORIGIN.isEmpty()) Bullet.initWorld(-250, -250, 250, 250, OX, OY, false); else if (OFF != 0) Bullet.initWorld(-250, -250, 250, 250, OFF, OFF, false); else Bullet.initWorld(0, 0, 4, 4, 0, 0, false);
      Bullet.activateChunkMap(0, CX, CY, 13);
      int[] h = new int[N];
      for (int i = 0; i < N; i++) h[i] = PARENT[i]; // -1 = SkeletonBone.None.index()
      Bullet.initializeRagdollSkeleton(N, h);
      Bullet.setBallisticsTargetAdjustingShapeScale(0.35F, 0.4F, 0.35F);
      float[] lr = localRot();
      Bullet.initializeRagdollPose(N, pose(tpose, 0.1F), lr[0], lr[1], lr[2], lr[3]);
      ByteBuffer bb = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN);
      for (int wx = CX - 6; wx <= CX + 6; wx++) for (int wy = CY - 6; wy <= CY + 6; wy++) {
         Bullet.setChunkMinMaxLevel(wx, wy, 0, 0);
         bb.clear();
         bb.put((byte)8).putShort((short)wx).putShort((short)wy).putShort((short)0).putShort((short)0).putShort((short)0);
         for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) bb.put((byte)x).put((byte)y).put((byte)1).put((byte)7); // Floor + 1
         bb.put((byte)-1).put((byte)-1);
         Bullet.ToBullet(bb);
      }
   }

   /** Upload a joint table (RagdollJoints.upload), or null for the game's own. */
   static void joints(float[] t) throws IOException {
      if (t == null) { Bullet.defineRagdollConstraints(pack(script("ragdoll_constraints.txt"), "joint", "constraintType", "constraintPartA", "constraintPartB", "*constraintAxisA",
            "*constraintAxisB", "*constraintPositionOffsetA", "*constraintPositionOffsetB", "*constraintLimit", "*constraintLimitExtended"), true); return; }
      Bullet.defineRagdollConstraints(t, true);
   }

   static float[] localRot() { return qmul(axis(0, 1, 0, (float)-Math.PI), axis(0, 0, 1, -1.5707964F)); }

   static float[] pose(Clip c, float t) {
      float[] f = new float[N * 7];
      for (int i = 0; i < N; i++) {
         float[] p = c.sample(i, t);
         for (int j = 0; j < 3; j++) f[i * 7 + j] = -p[j] * 1.5F;
         System.arraycopy(p, 3, f, i * 7 + 3, 4);
      }
      return f;
   }

   /** getBoneTransformVelocitiesFromAnimation: the difference of two poses over deltaT. */
   static float[] velocity(Clip c, float t, float dt) {
      float[] a = pose(c, Math.max(0, t - dt)), b = pose(c, t);
      for (int i = 0; i < a.length; i++) b[i] = (b[i] - a[i]) / dt;
      return b;
   }

   static final float[] ONE = new float[N * 7];

   static void add(int id, float x, float y, float yaw, Clip c, float t) {
      float[] q = axis(0, 1, 0, -yaw), lr = localRot();
      Bullet.addRagdoll(id, x, 0.01F, y, q[0], q[1], q[2], q[3]);
      Bullet.setRagdollLocalTransformRotation(id, lr[0], lr[1], lr[2], lr[3]);
      Bullet.updateRagdoll(id, x, 0.01F, y, q[0], q[1], q[2], q[3]);
      Bullet.updateRagdollSkeletonTransforms(id, N, pose(c, t));
      float dt = 1F / 60;
      Bullet.updateRagdollSkeletonPreviousTransforms(id, N, dt, velocity(c, t, dt));
      Bullet.setRagdollActive(id, true);
   }

   static float[] read(int id, float[] bodies) {
      Bullet.simulateRagdollWithRigidBodyOutput(id, ONE, bodies);
      if (OFF != 0) for (int p = 0; p < PARTS; p++) { bodies[p * 7] += OFF; bodies[p * 7 + 2] += OFF; }
      return bodies;
   }

   static float[] axis(float x, float y, float z, float a) {
      float s = (float)Math.sin(a / 2);
      return new float[] {x * s, y * s, z * s, (float)Math.cos(a / 2)};
   }

   static float[] qmul(float[] a, float[] b) {
      return new float[] {a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
            a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]};
   }
}
