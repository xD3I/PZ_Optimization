package pzopt;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The conditions pass (pzopt.Br, src/agent/pzoptagent/Branches.java): the game's methods and ours get the same random input in processes of their own,
 * once as the game has them, once as our form alone (solo), once behind the switch, and once with the dual check that also runs in the game. The results
 * of the first three have to be the same to the bit, the check has to have compared every idea reached here and found no difference.
 */
public final class BranchFormsTest {
   private static final int[] REACHED = {87, 94, 99, 102, 146, 152, 214, 284, 467, 247, 248, 220, 125, 619, 278, 419, 556, 72, 81, 84, 120, 128, 223, 281, 451, 599, 130, 132, 208, 210, 221, 227, 279, 302, 305, 311, 356, 395, 404, 427, 432, 454, 455, 482, 497, 527, 538, 548, 562, 569, 570, 584, 590, 623, 651};

   public static void main(String[] args) throws Exception {
      if (args.length > 0) {
         Child.run(args[0]);
         return;
      }
      // two processes beside each other, not four: other tests run too
      var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
      List<java.util.concurrent.Future<Map<String, String>>> forms = new ArrayList<>();
      for (String mode : new String[] {"", "solo", "switch", "check"}) {
         forms.add(pool.submit(() -> child(mode)));
      }
      pool.shutdown();
      Map<String, String> stock = forms.get(0).get(), solo = forms.get(1).get(), switched = forms.get(2).get(), check = forms.get(3).get();
      Check.check(stock.size() >= 20, "the sections ran: " + stock);
      for (Map.Entry<String, String> e : stock.entrySet()) {
         Check.check(e.getValue().equals(solo.get(e.getKey())), "solo " + e.getKey() + ": stock " + e.getValue() + ", ours " + solo.get(e.getKey()));
         Check.check(e.getValue().equals(switched.get(e.getKey())), "switch " + e.getKey() + ": stock " + e.getValue() + ", ours " + switched.get(e.getKey()));
      }
      long n = 0L;
      for (int id : REACHED) {
         String c = check.get("check B" + id);
         Check.check(c != null && c.endsWith(" 0") && !c.startsWith("0 "), "check B" + id + " (compared, different): " + c);
         n += Long.parseLong(c.substring(0, c.indexOf(' ')));
      }
      System.out.println("BranchFormsTest OK: " + stock.size() + " sections the same in 3 forms, " + REACHED.length + " ideas checked on " + n + " calls");
   }

   private static Map<String, String> child(String mode) throws Exception {
      List<String> cmd = new ArrayList<>(List.of(System.getProperty("java.home") + "/bin/java", "-javaagent:" + System.getProperty("pzopt.repo") + "/build/classes/pzopt/agent/pzopt-agent.jar",
         "-XX:-OmitStackTraceInFastThrow", "-Xmx2g", "--enable-native-access=ALL-UNNAMED", "-Dpzopt.dev=true",
         "-Dpzopt.dsFast=false", "-Dpzopt.loops=none")); // the forms against the jar's bodies: the other passes (on by default) stay out
      for (String p : new String[] {"pzopt.repo", "pzopt.userOptionsFile", "pzopt.testFull"}) {
         if (System.getProperty(p) != null) {
            cmd.add("-D" + p + "=" + System.getProperty(p));
         }
      }
      if (!mode.isEmpty()) {
         cmd.add("-Dpzopt.branch=" + mode);
      } else {
         cmd.add("-Dpzopt.branches=off"); // the stock child: the setting's default (checked) would apply forms
      }
      cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "pzopt.BranchFormsTest", mode.isEmpty() ? "stock" : mode));
      Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
      Map<String, String> out = new LinkedHashMap<>();
      StringBuilder all = new StringBuilder();
      try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
         for (String l; (l = r.readLine()) != null;) {
            all.append(l).append('\n');
            if (l.startsWith("@@")) {
               int t = l.indexOf('\t');
               out.put(l.substring(2, t), l.substring(t + 1));
            }
         }
      }
      int code = p.waitFor();
      if (code != 0 || all.indexOf("differs") >= 0) {
         System.out.println(all);
      }
      Check.check(code == 0, "the " + (mode.isEmpty() ? "stock" : mode) + " process ends with " + code);
      return out;
   }

   /** One process: the same seeds in every mode. */
   static final class Child {
      private static long h;
      private static final sun.misc.Unsafe U;

      static {
         try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (sun.misc.Unsafe)f.get(null);
         } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
         }
      }

      interface Body {
         void run(Random r) throws Throwable;
      }

      private static void mix(long v) {
         h = (h ^ v) * 0x9E3779B97F4A7C15L;
         h ^= h >>> 29;
      }

      private static void mix(float v) {
         mix(Float.floatToIntBits(v));
      }

      private static void mix(double v) {
         mix(Double.doubleToLongBits(v));
      }

      private static void mix(Object v) {
         mix(v == null ? 17L : v.hashCode());
      }

      private static final String ONLY = System.getProperty("pzopt.brOnly"); // the mutation test runs the sections of one idea: |name|name|

      private static void section(String name, Body b) throws Exception {
         if (ONLY != null && !ONLY.contains("|" + name + "|")) {
            return;
         }
         h = 1L;
         try {
            b.run(new Random(name.hashCode()));
         } catch (Throwable t) {
            System.out.println("section " + name + " failed");
            t.printStackTrace(System.out);
            System.exit(3);
         }
         System.out.println("\n@@" + name + "\t" + Long.toHexString(h));
      }

      // ---- reflection: the methods are private or of other packages ----

      private static Class<?> c(String name) throws Exception {
         return Class.forName(name);
      }

      private static Method m(String cls, String name, Class<?>... p) throws Exception {
         Method m = c(cls).getDeclaredMethod(name, p);
         m.setAccessible(true);
         return m;
      }

      private static Field f(Object on, String name) throws Exception {
         for (Class<?> k = on instanceof Class<?> s ? s : on.getClass(); k != null; k = k.getSuperclass()) {
            try {
               Field f = k.getDeclaredField(name);
               f.setAccessible(true);
               return f;
            } catch (NoSuchFieldException e) {
               // the class above
            }
         }
         throw new NoSuchFieldException(on + "." + name);
      }

      private static Object get(Object on, String name) throws Exception {
         return f(on, name).get(on);
      }

      private static void set(Object on, String name, Object v) throws Exception {
         Field f = f(on, name);
         if (java.lang.reflect.Modifier.isFinal(f.getModifiers())) {
            U.putObject(on, U.objectFieldOffset(f), v);
         } else {
            f.set(on, v);
         }
      }

      private static void setInt(Object on, String name, int v) throws Exception {
         U.putInt(on, U.objectFieldOffset(f(on, name)), v);
      }

      private static Object raw(String cls) throws Exception {
         return U.allocateInstance(c(cls));
      }

      private static Object call(Method m, Object on, Object... a) throws Throwable {
         try {
            return m.invoke(on, a);
         } catch (InvocationTargetException e) {
            throw e.getCause();
         }
      }

      private static float odd(Random r) { // a float with the corner cases in it
         int k = r.nextInt(24);
         return switch (k) {
            case 0 -> 0.0F;
            case 1 -> -0.0F;
            case 2 -> 1.0F;
            case 3 -> -1.0F;
            case 4 -> Float.NaN;
            case 5 -> Float.MIN_VALUE;
            case 6 -> r.nextInt(2000) - 1000;
            default -> (r.nextFloat() - 0.5F) * (k < 12 ? 2.0F : k < 18 ? 400.0F : 2.0E6F);
         };
      }

      private static void draw(zombie.core.textures.TextureDraw a) throws Exception { // every float of a quad
         for (Field f : zombie.core.textures.TextureDraw.class.getFields()) {
            if (f.getType() == float.class && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
               mix(f.getFloat(a));
            }
         }
         mix(a.col0 * 31L + a.col1 * 7L + a.col2 * 3L + a.col3);
      }

      static void run(String mode) throws Exception {
         section("PZMath", r -> {
            for (int i = 0; i < 200000; i++) {
               int a = r.nextInt(), b = r.nextInt(400) - 200, d = r.nextInt(400) - 200;
               mix(zombie.core.math.PZMath.clamp(i % 3 == 0 ? a : a % 300, b, d));
               mix(zombie.core.math.PZMath.max(a, b) * 31L + zombie.core.math.PZMath.min(a, b) * 7L + zombie.core.math.PZMath.max(b, d) + zombie.core.math.PZMath.min(d, b));
               float f = odd(r);
               mix(zombie.core.math.PZMath.sign(f));
               mix(zombie.core.math.PZMath.fastfloor(f));
               mix(zombie.core.math.PZMath.fastfloor(i % 2 == 0 ? (double)f : (r.nextDouble() - 0.5) * 4.0E9));
            }
         });
         section("BoxedStaticValues.toDouble", r -> {
            for (int i = 0; i < 200000; i++) {
               double d = switch (i % 8) {
                  case 0 -> r.nextInt(25000) - 12500;
                  case 1, 2 -> (r.nextInt(45000) - 22500) * 0.5;
                  case 3 -> odd(r);
                  case 4 -> (r.nextInt(5) - 2) * 10000.0 + (r.nextInt(5) - 2) * 0.5;
                  case 5 -> r.nextDouble() * 100.0;
                  case 6 -> new double[] {-0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.0E300, -1.0E300, 4.0E9, -4.0E9}[r.nextInt(8)];
                  default -> r.nextInt();
               };
               Double b = zombie.core.BoxedStaticValues.toDouble(d);
               mix(b.doubleValue());
               mix(b == zombie.core.BoxedStaticValues.toDouble(d) ? 1L : 0L);
            }
         });
         section("RandAbstract.Next", r -> {
            Object o = raw("zombie.core.random.RandStandard");
            String k = "zombie.core.random.RandAbstract";
            Method i1 = m(k, "Next", int.class, Random.class), i2 = m(k, "Next", int.class, int.class, Random.class), l2 = m(k, "Next", long.class, long.class, Random.class),
               f2 = m(k, "Next", float.class, float.class, Random.class);
            Random own = new Random(5L);
            for (int i = 0; i < 40000; i++) {
               int a = r.nextInt(300) - 100, b = r.nextInt(300) - 100;
               mix((Integer)call(i1, o, a, own));
               mix((Integer)call(i2, o, a, b, own));
               mix((Long)call(l2, o, (long)a, (long)b, own));
               mix((Float)call(f2, o, (float)a, i % 5 == 0 ? (float)a : b * 0.5F, own));
            }
         });
         section("FBORenderLevels.calculateMinLevel", r -> {
            Method m = m("zombie.iso.fboRenderChunk.FBORenderLevels", "calculateMinLevel", int.class);
            for (int i = -64; i <= 64; i++) {
               mix((Integer)call(m, null, i));
            }
         });
         section("Vector2.normalize", r -> {
            for (int i = 0; i < 200000; i++) {
               double a = r.nextDouble() * 6.3;
               zombie.iso.Vector2 v = i % 3 == 0 ? new zombie.iso.Vector2((float)Math.cos(a), (float)Math.sin(a)) : new zombie.iso.Vector2(odd(r), i % 7 == 0 ? 0.0F : odd(r));
               mix(v.normalize());
               mix(v.x);
               mix(v.y);
            }
         });
         section("Keyframe.lerp", r -> {
            String k = "zombie.core.skinnedmodel.animation.Keyframe";
            zombie.core.skinnedmodel.animation.Keyframe[] f = new zombie.core.skinnedmodel.animation.Keyframe[40];
            for (int i = 0; i < f.length; i++) {
               f[i] = new zombie.core.skinnedmodel.animation.Keyframe();
               set(f[i], "position", new org.lwjgl.util.vector.Vector3f(odd(r), odd(r), odd(r)));
               org.lwjgl.util.vector.Quaternion q = new org.lwjgl.util.vector.Quaternion(r.nextFloat() - 0.5F, r.nextFloat() - 0.5F, r.nextFloat() - 0.5F, r.nextFloat() - 0.5F);
               q.normalise();
               set(f[i], "rotation", q);
               set(f[i], "scale", new org.lwjgl.util.vector.Vector3f(1.0F, r.nextFloat(), 1.0F));
               f(f[i], "time").setFloat(f[i], r.nextInt(12) * 0.1F);
            }
            org.lwjgl.util.vector.Vector3f p = new org.lwjgl.util.vector.Vector3f(), s = new org.lwjgl.util.vector.Vector3f();
            org.lwjgl.util.vector.Quaternion q = new org.lwjgl.util.vector.Quaternion();
            for (int i = 0; i < 60000; i++) {
               boolean some = i % 9 == 0;
               zombie.core.skinnedmodel.animation.Keyframe.lerp(f[r.nextInt(40)], f[r.nextInt(40)], r.nextFloat() * 1.2F, some && r.nextBoolean() ? null : p, some && r.nextBoolean() ? null : q, some && r.nextBoolean() ? null : s);
               mix(p.x + p.y * 3.0 + p.z * 5.0 + q.x * 7.0 + q.y * 11.0 + q.z * 13.0 + q.w * 17.0 + s.x + s.y * 19.0);
            }
         });
         section("BoneTransform.set", r -> {
            zombie.core.skinnedmodel.animation.BoneTransform b = zombie.core.skinnedmodel.animation.BoneTransform.alloc();
            org.lwjgl.util.vector.Vector3f p = new org.lwjgl.util.vector.Vector3f(), s = new org.lwjgl.util.vector.Vector3f(1.0F, 1.0F, 1.0F);
            org.lwjgl.util.vector.Quaternion q = new org.lwjgl.util.vector.Quaternion();
            org.lwjgl.util.vector.Matrix4f out = new org.lwjgl.util.vector.Matrix4f();
            for (int i = 0; i < 40000; i++) {
               if (r.nextInt(3) != 0) {
                  p.set(r.nextFloat(), r.nextFloat(), r.nextFloat());
                  q.set(r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat());
                  q.normalise();
               }
               b.set(p, q, s);
               b.getMatrix(out);
               mix(out.m00 + out.m01 * 3.0 + out.m12 * 5.0 + out.m30 * 7.0 + out.m31 * 11.0 + out.m32 * 13.0 + out.m22 * 17.0 + out.m03 * 19.0 + out.m13 * 23.0 + out.m23 * 29.0);
            }
         });
         section("AnimCondition + AnimationVariable", r -> {
            zombie.core.skinnedmodel.advancedanimation.AnimationVariableSource src = new zombie.core.skinnedmodel.advancedanimation.AnimationVariableSource();
            String[] names = {"bMoving", "Weapon", "speed", "  ", "lost", "$x.y", "Aim"};
            src.setVariable("bMoving", true);
            src.setVariable("Aim", false);
            src.setVariable("Weapon", "Rifle");
            src.setVariable("speed", 0.5F);
            Class<?> type = c("zombie.core.skinnedmodel.advancedanimation.AnimCondition$Type");
            Object[] types = type.getEnumConstants();
            String[] texts = {"Rifle", "rifle", "", "Axe", "true", "0.5"};
            zombie.core.skinnedmodel.advancedanimation.AnimCondition[][] sets = new zombie.core.skinnedmodel.advancedanimation.AnimCondition[400][];
            Method parse = m("zombie.core.skinnedmodel.advancedanimation.AnimationVariableReference", "fromRawVariableName", String.class);
            for (int i = 0; i < sets.length; i++) {
               sets[i] = new zombie.core.skinnedmodel.advancedanimation.AnimCondition[r.nextInt(7)];
               for (int j = 0; j < sets[i].length; j++) {
                  zombie.core.skinnedmodel.advancedanimation.AnimCondition a = new zombie.core.skinnedmodel.advancedanimation.AnimCondition();
                  a.name = names[r.nextInt(r.nextInt(3) == 0 ? 5 : 3)];
                  set(a, "type", types[r.nextInt(types.length)]);
                  a.boolValue = r.nextBoolean();
                  a.stringValue = texts[r.nextInt(texts.length)];
                  a.floatValue = r.nextBoolean() ? 0.5F : r.nextFloat() - 0.5F;
                  set(a, "variableReference", call(parse, null, a.name));
                  sets[i][j] = a;
               }
            }
            for (int i = 0; i < 60000; i++) {
               if (i % 50 == 0) {
                  src.setVariable("bMoving", r.nextBoolean());
                  src.setVariable("speed", r.nextBoolean() ? 0.5F : r.nextFloat() - 0.5F);
                  src.setVariable("Weapon", texts[r.nextInt(texts.length)]);
               }
               zombie.core.skinnedmodel.advancedanimation.AnimCondition[] a = sets[r.nextInt(sets.length)];
               mix(zombie.core.skinnedmodel.advancedanimation.AnimCondition.pass(src, a) ? 1L : 2L);
               if (a.length > 0) {
                  mix(a[r.nextInt(a.length)].check(src) ? 3L : 4L);
               }
            }
            mix(src.getVariable((zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle)null) == null ? 1L : 0L);
         });
         section("StateMachine.isSubstate", r -> {
            zombie.ai.StateMachine s = (zombie.ai.StateMachine)raw("zombie.ai.StateMachine");
            Constructor<?> slot = c("zombie.ai.StateMachine$SubstateSlot").getDeclaredConstructor(c("zombie.ai.State"));
            slot.setAccessible(true);
            zombie.ai.State[] st = new zombie.ai.State[4];
            for (int i = 0; i < 3; i++) {
               st[i] = (zombie.ai.State)raw("zombie.ai.states.ZombieIdleState");
            }
            for (int i = 0; i < 20000; i++) {
               List<Object> l = new ArrayList<>();
               for (int j = r.nextInt(4); j > 0; j--) {
                  l.add(slot.newInstance(st[r.nextInt(4)]));
               }
               set(s, "subStates", l);
               mix(s.isSubstate(st[r.nextInt(4)]) ? 1L : 2L);
            }
         });
         section("IOpenGLState.set", r -> {
            Map<Class<?>, Object> states = new LinkedHashMap<>();
            for (Field f : c("zombie.core.opengl.GLState").getFields()) {
               Object s = f.get(null);
               if (zombie.core.opengl.IOpenGLState.class.isInstance(s)) {
                  states.putIfAbsent(get(s, "currentValue").getClass(), s);
               }
            }
            mix(states.size());
            Method set = m("zombie.core.opengl.IOpenGLState", "set", c("zombie.core.opengl.IOpenGLState$Value")), would = m("zombie.core.opengl.IOpenGLState", "pzoptWouldEmit", c("zombie.core.opengl.IOpenGLState$Value"));
            for (Map.Entry<Class<?>, Object> e : states.entrySet()) {
               Object s = e.getValue();
               if (e.getKey().getSimpleName().equals("CBooleanValue")) {
                  set(s, "currentValue", U.allocateInstance(e.getKey())); // not the shared TRUE / FALSE
               }
               for (int i = 0; i < 2000; i++) {
                  Object v = U.allocateInstance(e.getKey());
                  for (Field f : e.getKey().getDeclaredFields()) {
                     if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                     }
                     long at = U.objectFieldOffset(f);
                     if (f.getType() == boolean.class) {
                        U.putBoolean(v, at, r.nextBoolean());
                     } else if (f.getType() == float.class) {
                        U.putFloat(v, at, r.nextInt(2) * 0.5F);
                     } else {
                        U.putInt(v, at, r.nextInt(2));
                     }
                  }
                  mix((Boolean)call(would, s, v) ? 1L : 2L);
                  try {
                     call(set, s, v);
                     mix(3L);
                  } catch (Throwable t) {
                     mix(4L); // no GL here: the state was sent
                  }
                  mix(f(s, "dirty").getBoolean(s) ? 1L : 2L);
                  f(s, "dirty").setBoolean(s, r.nextInt(9) == 0);
               }
            }
         });
         section("PooledObject.release", r -> {
            List<zombie.core.skinnedmodel.animation.BoneTransform> out = new ArrayList<>();
            for (int i = 0; i < 60000; i++) {
               if (out.isEmpty() || r.nextInt(2) == 0 && out.size() < 500) {
                  out.add(zombie.core.skinnedmodel.animation.BoneTransform.alloc());
               } else {
                  zombie.core.skinnedmodel.animation.BoneTransform b = out.remove(r.nextInt(out.size()));
                  b.release();
                  mix(b.isFree() ? 1L : 2L);
                  if (i % 50 == 0) {
                     try {
                        b.setFree(true);
                        call(m("zombie.util.Pool", "release", c("zombie.util.IPooledObject")), b.getPoolReference().getPool(), b);
                        mix(3L);
                     } catch (UnsupportedOperationException e) {
                        mix(4L);
                     }
                  }
               }
            }
         });
         section("Asset", r -> {
            Object type = c("zombie.asset.AssetType").getConstructor(String.class).newInstance("t");
            Own mgr = new Own();
            OwnAsset[] a = new OwnAsset[30];
            for (int i = 0; i < a.length; i++) {
               a[i] = new OwnAsset(mgr, (zombie.asset.AssetType)type);
            }
            Method created = m("zombie.asset.Asset", "onCreated", c("zombie.asset.Asset$State")), state = m("zombie.asset.Asset$PRIVATE", "checkState");
            Object[] st = c("zombie.asset.Asset$State").getEnumConstants();
            for (int i = 0; i < 40000; i++) {
               OwnAsset x = a[r.nextInt(30)];
               Object p = get(x, "priv");
               if (r.nextInt(6) == 0) {
                  setInt(p, "emptyDepCount", 1);
                  setInt(p, "failedDepCount", 0);
                  call(created, x, st[1 + r.nextInt(2)]);
               } else {
                  setInt(p, "emptyDepCount", r.nextInt(2));
                  setInt(p, "failedDepCount", r.nextInt(3) / 2);
                  f(p, "desiredState").set(p, st[r.nextInt(2)]);
                  call(state, p);
               }
               mix(f(p, "failedDepCount").getInt(p) * 4L + f(p, "emptyDepCount").getInt(p));
               x.defer(r.nextInt(10) == 0);
               mix((x.isReady() ? 1L : 0L) + (x.isFailure() ? 2L : 0L) + (x.isEmpty() ? 4L : 0L));
            }
         });
         section("AnimationBoneBinding", r -> {
            zombie.core.skinnedmodel.model.SkinningData[] d = new zombie.core.skinnedmodel.model.SkinningData[4];
            for (int i = 0; i < 3; i++) {
               d[i] = (zombie.core.skinnedmodel.model.SkinningData)raw("zombie.core.skinnedmodel.model.SkinningData");
               HashMap<String, Integer> at = new HashMap<>();
               zombie.core.skinnedmodel.model.SkinningBone[] bones = new zombie.core.skinnedmodel.model.SkinningBone[5];
               for (int j = 0; j < 5; j++) {
                  bones[j] = new zombie.core.skinnedmodel.model.SkinningBone();
                  bones[j].index = j + i;
                  at.put("b" + j, j);
               }
               set(d[i], "boneIndices", at);
               Object tree = raw("zombie.core.skinnedmodel.model.SkinningBoneHierarchy");
               set(tree, "allBones", bones);
               set(d[i], "boneHierarchyLock", new Object());
               set(d[i], "boneHierarchy", tree);
               f(d[i], "boneHierarchyValid").setBoolean(d[i], true);
            }
            for (int i = 0; i < 4000; i++) {
               zombie.core.skinnedmodel.animation.AnimationBoneBinding b = new zombie.core.skinnedmodel.animation.AnimationBoneBinding("b" + r.nextInt(7));
               for (int j = 0; j < 6; j++) {
                  b.setSkinningData(d[r.nextInt(4)]);
                  zombie.core.skinnedmodel.model.SkinningBone o = b.getBone();
                  mix(o == null ? -1L : o.index);
               }
            }
         });
         section("Translator", r -> {
            Method m = m("zombie.core.Translator", "reportMissingArgumentsFromPastAbuse", String.class, String.class, Object[].class);
            String[] t = {"Open", "", "Take %1$s", "%d of %d", "50%% sure", "Caf\u00e9 <b>"};
            for (int i = 0; i < 4000; i++) {
               String s = t[r.nextInt(t.length)];
               mix(call(m, null, "x", s, new Object[] {s.startsWith("%d") ? (Object)r.nextInt(9) : "a", s.startsWith("%d") ? (Object)r.nextInt(9) : 2.0}));
            }
         });
         section("GameProfiler", r -> {
            mix(zombie.GameProfiler.isRunning() ? 1L : 2L);
            mix(zombie.GameProfiler.isValidThread() ? 1L : 2L);
            for (int i = 0; i < 1000; i++) {
               mix(zombie.GameProfiler.getInstance().profile("a") == null ? 1L : 2L);
            }
            Thread t = new Thread(() -> {
               for (int i = 0; i < 1000; i++) {
                  mix(zombie.GameProfiler.isValidThread() ? 1L : 2L);
               }
            }, "MainThread");
            t.start();
            t.join();
            mix(zombie.GameProfiler.isValidThread() ? 1L : 2L);
            f(c("zombie.GameProfiler"), "pzoptAnyRunning").setBoolean(null, true);
            for (boolean on : new boolean[] {false, true, false}) { // another thread runs the profiler, then this one
               f(zombie.GameProfiler.getInstance(), "isRunning").setBoolean(zombie.GameProfiler.getInstance(), on);
               mix(zombie.GameProfiler.isRunning() ? 1L : 2L);
            }
            f(c("zombie.GameProfiler"), "pzoptAnyRunning").setBoolean(null, false);
         });
         section("MethodCaller.call", r -> {
            Class<?> k = c("se.krka.kahlua.integration.expose.caller.MethodCaller");
            Object plain = k.getConstructors()[0].newInstance(String.class.getMethod("concat", String.class), null, true),
               fixed = k.getConstructors()[0].newInstance(Math.class.getMethod("abs", int.class), null, false), quiet = k.getConstructors()[0].newInstance(ArrayList.class.getMethod("clear"), null, true);
            Method call = k.getMethod("call", Object.class, c("se.krka.kahlua.integration.expose.ReturnValues"), Object[].class);
            for (int i = 0; i < 4000; i++) {
               List<Object> got = new ArrayList<>();
               Object rv = raw("se.krka.kahlua.integration.expose.ReturnValues");
               Object frame = raw("se.krka.kahlua.vm.LuaCallFrame");
               Object back = null;
               if (i % 3 == 2) {
                  ArrayList<Object> l = new ArrayList<>(List.of(1));
                  call.invoke(quiet, l, rv, new Object[0]);
                  mix(l.size());
                  continue;
               }
               try {
                  if (i % 3 == 0) {
                     call.invoke(plain, "a" + i, rv, new Object[] {"b"});
                  } else {
                     call.invoke(fixed, null, rv, new Object[] {-i});
                  }
                  mix(1L);
               } catch (InvocationTargetException e) {
                  mix(e.getCause().getClass().getName()); // no Lua frame behind this ReturnValues
               }
            }
         });
         section("TileDepthTexture", r -> {
            Object set = raw("zombie.tileDepth.TilesetDepthTexture"), roofs = raw("zombie.tileDepth.TilesetDepthTexture");
            set(set, "name", "walls_exterior_01");
            set(roofs, "name", "roofs_01");
            boolean check = Br.CHECK;
            for (int i = 0; i < 40; i++) {
               Object t = raw("zombie.tileDepth.TileDepthTexture");
               int w = i % 5 == 0 ? 64 : 128, hh = w * 2;
               set(t, "tileset", i % 4 == 0 ? roofs : set);
               setInt(t, "width", w);
               setInt(t, "height", hh);
               float[] px = new float[w * hh];
               for (int j = 0; j < px.length; j++) {
                  px[j] = i % 7 == 0 || r.nextInt(3) == 0 ? -1.0F : r.nextInt(50) == 0 ? odd(r) : r.nextFloat() * 1.1F;
               }
               set(t, "pixels", i % 13 == 12 ? null : px);
               if (check) {
                  call(m("zombie.tileDepth.TileDepthTexture", "pzoptBr132Compare"), t);
               }
               mix(px.length);
            }
         });
         section("VBORenderer", r -> {
            Object v = raw("zombie.core.opengl.VBORenderer"), run = raw("zombie.core.opengl.VBORenderer$Run");
            Method e9 = m("zombie.core.opengl.VBORenderer", "addElement", float.class, float.class, float.class, float.class, float.class, float.class, float.class, float.class, float.class),
               e7 = m("zombie.core.opengl.VBORenderer", "addElement", float.class, float.class, float.class, float.class, float.class, float.class, float.class), quad = null;
            for (Method x : c("zombie.core.opengl.VBORenderer").getDeclaredMethods()) {
               if (x.getName().equals("pzoptAddQuad")) {
                  x.setAccessible(true);
                  quad = x;
               }
            }
            ByteBuffer e = ByteBuffer.allocateDirect(40960).order(ByteOrder.nativeOrder()), ix = ByteBuffer.allocateDirect(10240).order(ByteOrder.nativeOrder());
            set(v, "elements", e);
            set(v, "indices", ix);
            set(v, "runInProgress", run);
            for (int i = 0; i < 400; i++) {
               int stride = i % 3 == 0 ? 28 : i % 3 == 1 ? 36 : 40;
               setInt(v, "elementSize", stride);
               setInt(v, "numElements", 40960 / stride);
               setInt(v, "vertexOffset", 0);
               setInt(v, "colorOffset", 12);
               setInt(v, "uv1Offset", stride == 28 ? -1 : 28);
               setInt(v, "normalOffset", -1);
               setInt(v, "uv2Offset", -1);
               setInt(v, "depthOffset", stride == 40 ? 36 : -1);
               setInt(run, "mode", i % 2 == 0 ? 7 : 4);
               for (String d : new String[] {"dx", "dy", "dz"}) {
                  f(v, d).setFloat(v, odd(r));
               }
               e.clear();
               ix.clear();
               for (int j = 0; j < e.capacity(); j += 4) {
                  e.putInt(j, 0);
               }
               for (int j = 0; j < 60; j++) {
                  int n = j % 3 == 0 ? 24 : j % 3 == 1 ? 9 : 7;
                  Object[] a = new Object[n];
                  for (int q = 0; q < n; q++) {
                     a[q] = odd(r);
                  }
                  call(n == 24 ? quad : n == 9 ? e9 : e7, v, a);
               }
               mix(e.position() * 31L + ix.position());
               mix((Integer)get(run, "vertexCount"));
               for (int j = 0; j < e.position(); j += 4) {
                  mix(e.getInt(j));
               }
               for (int j = 0; j < ix.position(); j += 2) {
                  mix(ix.getShort(j));
               }
            }
         });
         section("VBORendererCommands.invoke", r -> { // B363: the commands that need no GL: the two of every run, the matrices, one it does not know
            zombie.core.opengl.VBORenderer v = (zombie.core.opengl.VBORenderer)raw("zombie.core.opengl.VBORenderer");
            zombie.popman.ObjectPool<Object> pool = new zombie.popman.ObjectPool<>(Object::new, "BranchFormsTest");
            ArrayList<Object> runs = new ArrayList<>();
            set(v, "runPool", pool);
            set(v, "runs", runs);
            Constructor<?> k = c("zombie.core.opengl.VBORendererCommands").getDeclaredConstructor(zombie.core.opengl.VBORenderer.class);
            k.setAccessible(true);
            zombie.core.opengl.VBORendererCommands a = (zombie.core.opengl.VBORendererCommands)k.newInstance(v);
            a.invoke(); // no buffer yet
            zombie.core.Core core = zombie.core.Core.getInstance();
            org.joml.Matrix4f matrix = new org.joml.Matrix4f(), seen = new org.joml.Matrix4f();
            for (int i = 0; i < 1500; i++) {
               a.clear();
               runs.clear();
               int open = 0, n = r.nextInt(40);
               for (int j = r.nextInt(12); j > 0; j--) {
                  Object run = raw("zombie.core.opengl.VBORenderer$Run"); // without vertices: taken from the list, nothing drawn
                  setInt(run, "startVertex", r.nextInt());
                  runs.add(run);
               }
               for (int j = 0; j < n; j++) {
                  int kind = r.nextInt(10);
                  if (kind < 4) {
                     a.cmdStartRun();
                  } else if (kind < 7) {
                     a.cmdRenderRun();
                  } else if (kind == 7) {
                     a.putShort((short)(40 + r.nextInt(9)));
                     setInt(a, "commandCount", 1 + (int)get(a, "commandCount"));
                  } else {
                     matrix.translation(r.nextFloat(), r.nextFloat(), r.nextFloat()).rotateZ(r.nextFloat());
                     if (kind == 8) {
                        a.cmdPushAndLoadMatrix(5888, matrix);
                     } else {
                        a.cmdPushAndMultMatrix(5888, matrix);
                     }
                     open++;
                  }
               }
               int at = a.position();
               core.modelViewMatrixStack.clear();
               core.modelViewMatrixStack.push(core.modelViewMatrixStack.alloc().identity());
               a.invoke();
               mix(runs.size());
               for (Object run : runs) {
                  mix(f(run, "startVertex").getInt(run));
               }
               mix(a.position() == at ? 1 : 0);
               seen.set(core.modelViewMatrixStack.peek());
               for (float x : seen.get(new float[16])) {
                  mix(x);
               }
               int depth = 0;
               while (!core.modelViewMatrixStack.isEmpty()) {
                  core.modelViewMatrixStack.pop();
                  depth++;
               }
               mix(depth);
            }
         });
         section("ModelInstanceRenderData.release", r -> { // B445: a list of parts, some still drawn by another frame
            Class<?> dc = c("zombie.core.skinnedmodel.model.ModelInstanceRenderData"), ic = c("zombie.core.skinnedmodel.model.ModelInstance");
            Method list = dc.getDeclaredMethod("release", ArrayList.class);
            for (int i = 0; i < 3000; i++) {
               ArrayList<Object> parts = new ArrayList<>(), models = new ArrayList<>();
               for (int j = r.nextInt(9); j > 0; j--) {
                  Object model = U.allocateInstance(ic), part = U.allocateInstance(dc);
                  setInt(model, "renderRefCount", 1 + r.nextInt(4));
                  set(part, "modelInstance", model);
                  set(part, "tex", r.nextBoolean() ? null : raw("zombie.core.textures.Texture"));
                  models.add(model);
                  parts.add(part);
               }
               list.invoke(null, parts);
               mix(parts.size());
               for (Object part : parts) {
                  for (String n : new String[] {"modelInstance", "model", "tex", "softwareMesh", "debugRenderData"}) {
                     mix(get(part, n) == null ? 1 : 2);
                  }
               }
               for (Object model : models) {
                  mix(f(model, "renderRefCount").getInt(model));
               }
            }
            Object pool = get(dc, "pool"); // dsObjectPools (on with dsFast) keeps the free objects outside the `pool` field
            java.lang.reflect.Method size = pool.getClass().getDeclaredMethod("pzoptSize");
            size.setAccessible(true);
            mix((Integer)size.invoke(pool)); // all of them in the pool, the pool's cap kept
         });
         section("RainParticle", r -> {
            zombie.iso.weather.fx.IsoWeatherFX fx = (zombie.iso.weather.fx.IsoWeatherFX)raw("zombie.iso.weather.fx.IsoWeatherFX");
            f(c("zombie.iso.weather.fx.IsoWeatherFX"), "instance").set(null, fx);
            for (String n : new String[] {"windPrecipIntensity", "windIntensity", "indoorsAlphaMod"}) {
               set(fx, n, new zombie.iso.weather.fx.SteppedUpdateFloat(0.0F, 0.1F, 0.0F, 1.0F));
            }
            Object parent = raw("zombie.iso.weather.fx.ParticleRectangle");
            setInt(parent, "width", 512);
            setInt(parent, "height", 512);
            Method up = m("zombie.iso.weather.fx.RainParticle", "update", float.class), up2 = m("zombie.iso.weather.fx.WeatherParticle", "update", float.class, boolean.class);
            for (int i = 0; i < 400; i++) {
               Object p = raw("zombie.iso.weather.fx.RainParticle"), rp = null;
               set(p, "parent", parent);
               set(p, "bounds", new org.lwjgl.util.Rectangle(0, 0, 1 + r.nextInt(2), 6 + r.nextInt(6)));
               set(p, "position", new zombie.iso.Vector2(r.nextFloat() * 512.0F, r.nextFloat() * 512.0F));
               set(p, "velocity", new zombie.iso.Vector2(0.0F, 0.0F));
               set(p, "alphaFadeMod", new zombie.iso.weather.fx.SteppedUpdateFloat(0.0F, 0.1F, 0.0F, 1.0F));
               Constructor<?> pc = c("zombie.iso.weather.fx.RainParticle$RenderPoints").getDeclaredConstructors()[0];
               pc.setAccessible(true);
               set(p, "rp", rp = pc.newInstance(p));
               for (Object[] w : new Object[][] {{"speed", 4.0F + r.nextFloat()}, {"alpha", 0.5F}, {"angleOffset", 3.0F - r.nextFloat() * 6.0F}, {"life", 1.0E9F}, {"lastAngle", -1.0F}, {"lastIntensity", -1.0F},
                  {"lastZoomMod", -1.0F}, {"zoomMultiH", 2.0F}, {"oWidth", 1.0F}, {"oHeight", 8.0F}}) {
                  f(p, (String)w[0]).setFloat(p, (Float)w[1]);
               }
               f(p, "recalcSizeOnZoom").setBoolean(p, true);
               for (int j = 0; j < 200; j++) {
                  if (j % 7 == 3) { // one of the three that turn the drop, alone
                     switch (r.nextInt(4)) {
                        case 0 -> f(fx, "windAngle").setFloat(fx, r.nextFloat() * 180.0F);
                        case 1 -> ((zombie.iso.weather.fx.SteppedUpdateFloat)get(fx, "windPrecipIntensity")).overrideCurrentValue(r.nextFloat());
                        case 2 -> f(c("zombie.iso.weather.fx.IsoWeatherFX"), "zoomMod").setFloat(null, r.nextInt(3) * 0.5F);
                        default -> {
                        }
                     }
                  }
                  if (j % 20 == 0) {
                     f(fx, "windAngle").setFloat(fx, r.nextFloat() * 180.0F);
                     f(fx, "windSpeed").setFloat(fx, r.nextFloat() * 8.0F);
                     f(fx, "playerIndoors").setBoolean(fx, r.nextBoolean());
                     for (String n : new String[] {"windPrecipIntensity", "windIntensity", "indoorsAlphaMod"}) {
                        ((zombie.iso.weather.fx.SteppedUpdateFloat)get(fx, n)).overrideCurrentValue(r.nextFloat());
                     }
                     f(c("zombie.iso.weather.fx.IsoWeatherFX"), "zoomMod").setFloat(null, r.nextInt(3) * 0.5F);
                     ((zombie.iso.weather.fx.SteppedUpdateFloat)get(p, "alphaFadeMod")).setTarget(r.nextInt(2));
                  }
                  call(up, p, r.nextFloat() * 1.5F);
                  if (j % 10 == 0) {
                     ((zombie.iso.Vector2)get(p, "position")).set((r.nextFloat() - 0.5F) * 3000.0F, (r.nextFloat() - 0.5F) * 3000.0F);
                     call(up2, p, r.nextFloat(), r.nextBoolean());
                  }
                  zombie.iso.Vector2 at = (zombie.iso.Vector2)get(p, "position");
                  mix(at.x);
                  mix(at.y);
                  mix((Float)get(p, "renderAlpha"));
                  mix((Integer)call(m("org.lwjgl.util.Rectangle", "getX"), get(p, "bounds")));
                  Object pts = get(rp, "points");
                  for (int q = 0; q < 4; q++) {
                     mix((Double)get(Array.get(pts, q), "x"));
                     mix((Double)get(Array.get(pts, q), "y"));
                  }
               }
            }
         });
         section("SimplexNoise", r -> {
            for (int i = 0; i < 300000; i++) {
               double x = (r.nextDouble() - 0.5) * (i % 2 == 0 ? 40.0 : 2.0E5), y = i % 7 == 0 ? x : (r.nextDouble() - 0.5) * 40.0, z = i % 11 == 0 ? y : i % 5 == 0 ? 3.0 : (r.nextDouble() - 0.5) * 8.0;
               mix(zombie.iso.weather.SimplexNoise.noise(x, y, z));
               mix(zombie.iso.weather.SimplexNoise.noise(r.nextInt(5), r.nextInt(5), r.nextInt(5)));
            }
         });
         section("WeatherParticleDrawer.addParticle", r -> {
            Class<?> tc = c("zombie.core.textures.Texture"), F = float.class;
            Object d = raw("zombie.iso.weather.fx.WeatherParticleDrawer");
            Method add = m("zombie.iso.weather.fx.WeatherParticleDrawer", "addParticle", tc, F, F, F, F, F, F, F, F, F, F, F, F);
            Object lists = Array.newInstance(f(d, "particlesByTexture").getType().getComponentType(), 8);
            for (int i = 0; i < 8; i++) {
               Array.set(lists, i, new gnu.trove.list.array.TIntArrayList());
            }
            set(d, "particlesByTexture", lists);
            set(d, "textures", new ArrayList<>());
            set(d, "particleBuffer", ByteBuffer.allocate(96));
            Object[] tex = new Object[6];
            for (int i = 0; i < 6; i++) {
               tex[i] = raw("zombie.core.textures.Texture");
            }
            for (int frame = 0; frame < 40; frame++) {
               ArrayList<?> used = (ArrayList<?>)get(d, "textures");
               Object t = tex[0];
               int n = r.nextInt(1500);
               for (int i = 0; i < n; i++) {
                  if (r.nextInt(12) == 0) {
                     t = tex[r.nextInt(6)];
                  }
                  Object[] a = new Object[13];
                  a[0] = t;
                  for (int q = 1; q < 13; q++) {
                     a[q] = odd(r);
                  }
                  call(add, d, a);
               }
               ByteBuffer b = (ByteBuffer)get(d, "particleBuffer");
               mix(b.position());
               for (int i = 0; i < b.position(); i += 4) {
                  mix(b.getInt(i));
               }
               for (Object u : used) {
                  mix(java.util.Arrays.asList(tex).indexOf(u));
               }
               for (int i = 0; i < 8; i++) {
                  gnu.trove.list.array.TIntArrayList l = (gnu.trove.list.array.TIntArrayList)Array.get(lists, i);
                  for (int q = 0; q < l.size(); q++) {
                     mix(l.get(q));
                  }
                  l.resetQuick();
               }
               b.clear();
               used.clear();
            }
         });
         section("TileDepthModifier + TileSeamModifier", r -> {
            zombie.tileDepth.TileDepthModifier dm = (zombie.tileDepth.TileDepthModifier)raw("zombie.tileDepth.TileDepthModifier");
            zombie.tileDepth.TileSeamModifier sm = (zombie.tileDepth.TileSeamModifier)raw("zombie.tileDepth.TileSeamModifier");
            zombie.iso.sprite.IsoSprite s = (zombie.iso.sprite.IsoSprite)raw("zombie.iso.sprite.IsoSprite");
            set(dm, "sprite", s);
            set(sm, "sprite", s);
            Object ready = raw("zombie.asset.Asset$PRIVATE");
            set(ready, "currentState", c("zombie.asset.Asset$State").getEnumConstants()[1]);
            for (int i = 0; i < 60000; i++) {
               Object[] t = new Object[3];
               for (int q = 0; q < 3; q++) {
                  Object x = t[q] = raw("zombie.core.textures.Texture");
                  for (String n : new String[] {"offsetX", "offsetY"}) {
                     f(x, n).setFloat(x, r.nextInt(5) == 0 ? -0.0F : r.nextInt(200) - 40 + (i % 3 == 0 ? r.nextFloat() : 0.0F));
                  }
                  for (String n : new String[] {"xStart", "yStart", "xEnd", "yEnd"}) {
                     f(x, n).setFloat(x, r.nextFloat());
                  }
                  for (String n : new String[] {"width", "height", "widthOrig", "heightOrig"}) {
                     setInt(x, n, 1 + r.nextInt(256));
                  }
                  Object id = raw("zombie.core.textures.TextureID");
                  for (String n : new String[] {"widthHw", "heightHw", "width", "height"}) {
                     setInt(id, n, 128 << r.nextInt(5));
                  }
                  for (Object asset : new Object[] {id, x}) {
                     set(asset, "priv", ready);
                     try {
                        f(asset, "pzoptBr302State").setByte(asset, (byte)1); // B302 keeps the state's answer; this test writes the state past it
                     } catch (NoSuchFieldException e) {
                        // the game's form
                     }
                  }
                  set(x, "dataid", id);
               }
               zombie.core.textures.TextureDraw a = (zombie.core.textures.TextureDraw)raw("zombie.core.textures.TextureDraw");
               a.x0 = r.nextInt(4000);
               a.y0 = r.nextInt(2000);
               a.tex = i % 50 == 0 ? null : (zombie.core.textures.Texture)t[0];
               s.soffX = (short)(r.nextInt(9) - 4);
               s.soffY = (short)(r.nextInt(9) - 4);
               f(dm, "scaleX").setFloat(dm, i % 4 == 0 ? 0.5F : 1.0F);
               f(dm, "scaleY").setFloat(dm, i % 4 == 1 ? 2.0F : 1.0F);
               set(dm, "depthTexture", i % 50 == 1 ? null : t[1]);
               dm.accept(a);
               draw(a);
               if (a.tex != null) {
                  set(sm, "depthTexture", t[1]);
                  set(sm, "maskTexture", t[2]);
                  float[] v = new float[8];
                  for (int q = 0; q < 8; q++) {
                     v[q] = r.nextInt(128);
                  }
                  set(sm, "vertices", i % 3 == 0 ? v : null);
                  set(sm, "seamType", c("zombie.tileDepth.TileSeamModifier$Type").getEnumConstants()[r.nextInt(2)]);
                  int[] cw = new int[4], cf = new int[4];
                  float[] depth = new float[4];
                  for (int q = 0; q < 4; q++) {
                     cw[q] = r.nextInt();
                     cf[q] = r.nextInt();
                     depth[q] = r.nextFloat();
                  }
                  set(sm, "col", cw);
                  set(sm, "colFloor", cf);
                  set(sm, "waterDepth", depth);
                  setInt(sm, "colTint", r.nextInt(3) == 0 ? 0 : r.nextInt());
                  f(sm, "isShore").setBoolean(sm, r.nextBoolean());
                  a.col0 = r.nextInt();
                  a.col1 = r.nextInt();
                  a.col2 = r.nextInt();
                  a.col3 = r.nextInt();
                  if (i % 1000 == 0) { // the options the shading asks; ours reads the copy taken once a frame
                     var sq = zombie.debug.DebugOptions.instance.terrain.renderTiles.isoGridSquare;
                     sq.floor.lighting.setValue(r.nextInt(4) != 0);
                     sq.walls.lighting.setValue(r.nextInt(4) != 0);
                     sq.shoreFade.setValue(r.nextInt(4) != 0);
                     zombie.debug.DebugOptions.instance.fboRenderChunk.nolighting.setValue(r.nextInt(4) == 0);
                     pzopt.BrOpts.refresh();
                  }
                  sm.accept(a);
                  draw(a);
               }
            }
         });
         section("WorldGenUtils.canPlace", r -> {
            String[] floor = {"blends_natural_01_16", "blends_natural_01_21", "blends_street_01_80", "floors_exterior_natural_01_13", "carpentry_02_56"};
            String[] pat = {"*", "!*", "blends_natural_01_*", "!blends_natural_01_2?", "blends_street_*", "!blends_street_01_80", "floors*", "carpentry_02_5?", "!floors_*"};
            zombie.iso.worldgen.WorldGenUtils u = zombie.iso.worldgen.WorldGenUtils.INSTANCE;
            for (int i = 0; i < 20000; i++) {
               List<String> l = new ArrayList<>();
               for (int q = r.nextInt(6); q > 0; q--) {
                  l.add(pat[r.nextInt(pat.length)]);
               }
               mix(u.canPlace(l, floor[r.nextInt(5)]) ? 1L : 2L);
            }
         });
         section("TileGeometryUtils", r -> {
            zombie.vehicles.UI3DScene.GridPlane[] g = zombie.vehicles.UI3DScene.GridPlane.values();
            for (int i = 0; i < 60000; i++) {
               org.joml.Vector3f at = new org.joml.Vector3f(r.nextInt(3) * 0.5F - 0.5F, r.nextFloat(), r.nextInt(3) * 0.5F - 0.5F);
               mix(zombie.tileDepth.TileGeometryUtils.getNormalizedDepthOnPlaneAt(r.nextInt(128) + 0.5F, r.nextInt(256) + 0.5F, g[r.nextInt(g.length)], at));
               mix(zombie.tileDepth.TileGeometryUtils.getNormalizedDepthOnPlaneAt(r.nextInt(128), r.nextInt(256), at, new org.joml.Vector3f(r.nextFloat(), r.nextFloat(), r.nextFloat()).normalize()));
            }
         });
         section("LuaJavaClassExposer.isDisallowed", r -> {
            Object[] o = {null, Class.class, Runtime.class, "a", 1, int.class, new int[2], new Class<?>[1], ClassLoader.getSystemClassLoader(), Method.class, Field[].class, zombie.core.math.PZMath.class, new ArrayList<>(),
               java.lang.invoke.MethodHandle.class, Object.class, zombie.debug.DebugLog.class};
            for (int i = 0; i < 5000; i++) {
               mix(se.krka.kahlua.integration.expose.LuaJavaClassExposer.isDisallowed(o[r.nextInt(o.length)]) ? 1L : 2L);
            }
         });
         section("IsoGridSquare bits", r -> { // B81, B89 and B72 with empty lists, B84, B103
            zombie.iso.IsoGridSquare q = (zombie.iso.IsoGridSquare)raw("zombie.iso.IsoGridSquare");
            set(q, "objects", new pzopt.ObjectList(4));
            set(q, "specialObjects", new ArrayList<>());
            for (int i = 0; i < 40000; i++) {
               q.hasTypes = r.nextInt(4) == 0 ? r.nextLong() : r.nextLong() & r.nextLong() & r.nextLong() & r.nextLong();
               mix((q.HasStairs() ? 1 : 0) | (q.HasStairsNorth() ? 2 : 0) | (q.HasStairsWest() ? 4 : 0));
               mix(q.getStairs().index());
               mix(q.findSpecialObject(zombie.iso.objects.IsoWindow.class) == null ? 1 : 2);
               mix(q.getBush() == null && q.getGrass() == null ? 1 : 2);
            }
            zombie.iso.IsoObject[] kinds = new zombie.iso.IsoObject[8]; // none, no sprite, bush by tile set, grass by name twice, plain ones
            for (int i = 1; i < kinds.length; i++) {
               kinds[i] = (zombie.iso.IsoObject)raw("zombie.iso.IsoObject");
               if (i > 1) {
                  zombie.iso.sprite.IsoSprite sp = (zombie.iso.sprite.IsoSprite)raw("zombie.iso.sprite.IsoSprite");
                  set(sp, "properties", new zombie.core.properties.PropertyContainer());
                  sp.tilesetName = i == 2 ? "f_bushes_1" : "x";
                  sp.name = i == 3 ? "e_newgrass_1_1" : i == 4 ? "blends_grassoverlays_01_2" : i == 5 ? null : "floors_1";
                  kinds[i].sprite = sp;
               }
            }
            zombie.iso.IsoObject[] special = {(zombie.iso.IsoObject)raw("zombie.iso.objects.IsoWindow"), (zombie.iso.IsoObject)raw("zombie.iso.objects.IsoDoor"), (zombie.iso.IsoObject)raw("zombie.iso.objects.IsoWindow"), kinds[6]};
            int[] seen = new int[6];
            for (int i = 0; i < 20000; i++) {
               pzopt.ObjectList l = new pzopt.ObjectList(4);
               for (int n = r.nextInt(5); n > 0; n--) {
                  l.add(kinds[r.nextInt(8)]);
               }
               ArrayList<zombie.iso.IsoObject> t = new ArrayList<>();
               for (int n = r.nextInt(4); n > 0; n--) {
                  t.add(special[r.nextInt(4)]);
               }
               set(q, "objects", l);
               set(q, "specialObjects", t);
               Object bush = q.getBush(), grass = q.getGrass(), window = q.findSpecialObject(zombie.iso.objects.IsoWindow.class);
               Object second = q.findSpecialObject(zombie.iso.objects.IsoWindow.class, (a, b) -> a == b, special[2]);
               mix((bush == null ? -1 : l.indexOf(bush)) + 8 * (grass == null ? -1 : l.indexOf(grass)) + 64 * (window == null ? -1 : t.indexOf(window)) + 512 * (second == null ? -1 : t.indexOf(second)));
               seen[bush == null ? 0 : 1]++;
               seen[grass == null ? 2 : 3]++;
               seen[window == null ? 4 : 5]++;
            }
            for (int n : seen) {
               if (n < 2000) {
                  throw new IllegalStateException("one-sided: " + java.util.Arrays.toString(seen));
               }
            }
         });
         section("IsoObject alpha", r -> { // B120, B128
            Class<?> k = c("zombie.iso.IsoObject");
            zombie.iso.IsoObject o = (zombie.iso.IsoObject)U.allocateInstance(k);
            set(o, "alpha", new float[4]);
            set(o, "targetAlpha", new float[4]);
            Object infos = Array.newInstance(c("zombie.iso.fboRenderChunk.ObjectRenderInfo"), 4);
            set(o, "renderInfo", infos);
            for (int i = 0; i < 40000; i++) {
               int p = r.nextInt(4);
               ((float[])get(o, "alpha"))[p] = r.nextInt(3) == 0 ? 0.0F : r.nextFloat() * 0.002F;
               o.setTargetAlpha(p, odd(r));
               mix(o.getAlpha(p));
               mix(o.getTargetAlpha(p));
               mix((o.isAlphaZero(p) ? 1 : 0) | (o.isTargetAlphaZero(p) ? 2 : 0));
               if (i % 10 == 0) {
                  Array.set(infos, p, null);
               }
               Object a = o.getRenderInfo(p);
               mix(a != null && a == o.getRenderInfo(p) && a == Array.get(infos, p) ? 1 : 2);
            }
         });
         section("BooleanGrid", r -> { // B599
            for (int i = 0; i < 60; i++) {
               int w = 1 + r.nextInt(90), hgt = 1 + r.nextInt(40);
               zombie.core.utils.BooleanGrid g = new zombie.core.utils.BooleanGrid(w, hgt);
               for (int j = 0; j < 2000; j++) {
                  int x = r.nextInt(w + 40) - 4, y = r.nextInt(hgt + 8) - 4;
                  if (j % 3 == 0) {
                     g.setValue(x, y, r.nextInt(3) != 0);
                  }
                  mix(g.getValue(x, y) ? 1 : 2);
               }
            }
         });
         section("PNGDecoder", r -> { // B247, B248
            Class<?> k = c("zombie.core.textures.PNGDecoder"), fm = c("zombie.core.textures.PNGDecoder$Format");
            Method mark = m("zombie.core.textures.PNGDecoder", "markOpaquePixels", java.nio.ByteBuffer.class, int.class, int.class, fm), paeth = m("zombie.core.textures.PNGDecoder", "unfilterPaeth", byte[].class, byte[].class);
            Object[] fmts = {f(fm, "ABGR").get(null), f(fm, "RGBA").get(null), f(fm, "BGRA").get(null)};
            Object d = U.allocateInstance(k);
            for (int i = 0; i < 400; i++) {
               int w = 1 + r.nextInt(140), hgt = 1 + r.nextInt(5), mw = r.nextInt(4) == 0 ? 1 + r.nextInt(140) : w, start = r.nextInt(9);
               setInt(d, "width", w);
               zombie.core.utils.BooleanGrid g = new zombie.core.utils.BooleanGrid(mw, hgt);
               set(d, "mask", g);
               java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(start + w * 4);
               for (int y = -1; y <= hgt; y++) {
                  r.nextBytes(b.array());
                  for (int x = 0; x < b.capacity(); x++) {
                     if (r.nextInt(3) != 0) {
                        b.put(x, (byte)0);
                     }
                  }
                  call(mark, d, b, start, y, fmts[r.nextInt(3)]);
               }
               for (int y = 0; y < hgt; y++) {
                  for (int x = 0; x < mw; x++) {
                     mix(g.getValue(x, y) ? 1 : 2);
                  }
               }
            }
            for (int i = 0; i < 3000; i++) {
               int bpp = 1 + r.nextInt(4), shape = r.nextInt(3);
               setInt(d, "bytesPerPixel", bpp);
               byte[] cur = new byte[1 + bpp * (1 + r.nextInt(40))], prev = new byte[cur.length];
               r.nextBytes(cur);
               r.nextBytes(prev);
               for (int x = 0; x < cur.length; x++) { // ties between the three neighbours are the cases that matter
                  if (shape == 1) {
                     cur[x] &= 3;
                     prev[x] &= 3;
                  } else if (shape == 2 && r.nextBoolean()) {
                     cur[x] = (byte)(r.nextInt(2) * 255);
                     prev[x] = (byte)(r.nextInt(2) * 255);
                  }
               }
               call(paeth, d, cur, prev);
               for (byte v : cur) {
                  mix(v);
               }
            }
         });
         section("IsoGridSquare.IsOnScreen", r -> { // B99
            zombie.iso.IsoGridSquare q = (zombie.iso.IsoGridSquare)raw("zombie.iso.IsoGridSquare");
            Object fs = f(c("zombie.iso.IsoCamera"), "frameState").get(null);
            int seen = 0;
            for (int i = 0; i < 60000; i++) {
               f(q, "cachedScreenValue").set(q, 2);
               f(q, "cachedScreenX").setFloat(q, r.nextInt(6) == 0 ? -64.0F * r.nextInt(8) : r.nextFloat() * 3000.0F - 800.0F);
               f(q, "cachedScreenY").setFloat(q, r.nextInt(6) == 0 ? -64.0F * r.nextInt(8) : r.nextFloat() * 3000.0F - 800.0F);
               f(fs, "offX").setFloat(fs, r.nextInt(3) == 0 ? 0.0F : r.nextInt(400));
               f(fs, "offY").setFloat(fs, r.nextInt(3) == 0 ? 0.0F : r.nextInt(400));
               setInt(fs, "offscreenWidth", 64 * r.nextInt(30));
               setInt(fs, "offscreenHeight", 64 * r.nextInt(30));
               f(q, "hasTree").setBoolean(q, r.nextBoolean());
               boolean on = q.IsOnScreen(r.nextBoolean());
               seen += on ? 1 : 0;
               mix(on ? 1 : 2);
            }
            if (seen < 5000 || seen > 55000) {
               throw new IllegalStateException("B99's inputs are one-sided: " + seen);
            }
         });
         section("IsoGridSquare.CalculateCollide, CalculateVisionBlocked", r -> { // B94
            zombie.iso.IsoGridSquare[] grid = new zombie.iso.IsoGridSquare[18];
            zombie.iso.IsoGridSquare.GetSquare get = (x, y, z) -> x < 0 || y < 0 || z < 0 || x > 2 || y > 2 || z > 1 ? null : grid[z * 9 + y * 3 + x];
            zombie.iso.SpriteDetails.IsoFlagType[] fl = new zombie.iso.SpriteDetails.IsoFlagType[24];
            int k = 0;
            for (String n : ("water solid solidtrans windowW windowN collideN collideW canPathN canPathW solidfloor trans transparentN transparentW doorN doorW blocksight transparentFloor noStart HoppableN HoppableW WindowN WindowW "
               + "cutN cutW").split(" ")) {
               fl[k++] = zombie.iso.SpriteDetails.IsoFlagType.valueOf(n);
            }
            int[] seen = new int[4];
            for (int i = 0; i < 6000; i++) {
               int dense = 2 + r.nextInt(14), stairs = r.nextInt(3);
               for (int j = 0; j < 18; j++) {
                  zombie.iso.IsoGridSquare q = (zombie.iso.IsoGridSquare)raw("zombie.iso.IsoGridSquare");
                  q.x = j % 3;
                  q.y = j / 3 % 3;
                  q.z = j / 9;
                  set(q, "objects", new pzopt.ObjectList(4));
                  set(q, "specialObjects", new ArrayList<>());
                  zombie.core.properties.PropertyContainer p = new zombie.core.properties.PropertyContainer();
                  for (zombie.iso.SpriteDetails.IsoFlagType f : fl) {
                     if (r.nextInt(dense) == 0 || f == zombie.iso.SpriteDetails.IsoFlagType.solidfloor && r.nextInt(4) != 0) {
                        p.set(f);
                     }
                  }
                  if (stairs == 1 && r.nextInt(6) == 0) { // a sloped surface
                     setInt(p, "surfaceFlags", 1);
                     set(p, "slopedSurfaceDirection", zombie.iso.IsoDirections.values()[r.nextInt(4) * 2]);
                  }
                  set(q, "properties", p);
                  if (stairs == 2 && r.nextInt(4) == 0 && !mode.equals("check")) { // its flags are worked out again when a corner is asked: the check asks twice, and the game's isWallTo has used the old ones the first time
                     set(q, "zone", raw("zombie.iso.zones.Zone"));
                     f(q, "propertiesDirty").setBoolean(q, true);
                  }
                  set(q, "nav", new zombie.iso.IsoGridSquare[8]);
                  q.hasTypes = stairs == 0 && r.nextInt(5) == 0 ? 1L << 3 + r.nextInt(6) : r.nextLong() & ~0x1F8L;
                  grid[j] = r.nextInt(12) == 0 ? null : q;
               }
               for (int j = 0; j < 12; j++) {
                  zombie.iso.IsoGridSquare from = grid[r.nextInt(18)], to = grid[r.nextInt(18)];
                  if (from == null) {
                     continue;
                  }
                  boolean c = from.CalculateCollide(to, r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), r.nextBoolean(), get), v = from.CalculateVisionBlocked(to, get);
                  seen[c ? 0 : 1]++;
                  seen[v ? 2 : 3]++;
                  mix((c ? 1 : 2) + (v ? 4 : 8) + (from.isWallTo(to, get) ? 16 : 32));
                  from.pathMatrix = r.nextInt(); // B102
                  call(m("zombie.iso.IsoGridSquare", "setBlockedGridPointers", zombie.iso.IsoGridSquare.GetSquare.class), from, get);
                  for (String n : "w e s n ne nw se sw u d".split(" ")) {
                     zombie.iso.IsoGridSquare q = (zombie.iso.IsoGridSquare)f(from, n).get(from);
                     mix(q == null ? -1 : q.x + q.y * 3 + q.z * 9);
                  }
               }
            }
            for (int n : seen) {
               if (n < 2000) {
                  throw new IllegalStateException("B94's inputs are one-sided: " + java.util.Arrays.toString(seen));
               }
            }
         });
         section("IsoChunkMap.getGridSquareDirect, IsoChunk.getGridSquare, IsOnScreen", r -> { // B214 B152 B146
            int w = zombie.iso.IsoChunkMap.chunkGridWidth;
            int hit = 0;
            int[] seen = new int[2];
            for (int i = 0; i < 40; i++) {
               zombie.iso.IsoChunkMap map = (zombie.iso.IsoChunkMap)raw("zombie.iso.IsoChunkMap");
               zombie.iso.IsoChunk[] grid = new zombie.iso.IsoChunk[w * w];
               boolean a = r.nextBoolean();
               set(map, a ? "chunksSwapA" : "chunksSwapB", grid);
               set(map, a ? "chunksSwapB" : "chunksSwapA", new zombie.iso.IsoChunk[w * w]);
               set(map, "readBufferA", a);
               int ox = r.nextInt(3000), oy = r.nextInt(3000);
               map.worldX = ox;
               map.worldY = oy;
               for (int j = 0; j < grid.length; j++) {
                  if (r.nextInt(9) == 0) {
                     continue;
                  }
                  zombie.iso.IsoChunk c = (zombie.iso.IsoChunk)raw("zombie.iso.IsoChunk");
                  c.loaded = r.nextInt(9) != 0;
                  c.wx = ox - w / 2 + j % w + (r.nextInt(12) == 0 ? r.nextInt(3) - 1 : 0);
                  c.wy = oy - w / 2 + j / w + (r.nextInt(12) == 0 ? r.nextInt(3) - 1 : 0);
                  int lo = -r.nextInt(4), hi = r.nextInt(5);
                  set(c, "minLevel", lo);
                  set(c, "maxLevel", hi);
                  zombie.iso.IsoGridSquare[][] sq = new zombie.iso.IsoGridSquare[hi - lo + 1 - (r.nextInt(8) == 0 ? 1 : 0)][64];
                  for (int l = 0; l < sq.length; l++) {
                     for (int q = 0; q < 64; q++) {
                        if (r.nextInt(3) != 0) {
                           sq[l][q] = (zombie.iso.IsoGridSquare)raw("zombie.iso.IsoGridSquare");
                           sq[l][q].x = j * 64 + q;
                           sq[l][q].z = l;
                        }
                     }
                  }
                  set(c, "squares", sq);
                  grid[j] = c;
                  for (int q = 0; q < 12; q++) { // B152
                     zombie.iso.IsoGridSquare v = c.getGridSquare(r.nextInt(5) == 0 ? r.nextInt() : r.nextInt(10) - 1, r.nextInt(5) == 0 ? r.nextInt() : r.nextInt(10) - 1, r.nextInt(11) - 5);
                     mix(v == null ? -1 : v.x * 16L + v.z);
                  }
                  c.wx = r.nextInt(5) - 2 + (r.nextInt(20) == 0 ? 1500 : 0); // B146
                  c.wy = r.nextInt(5) - 2 + (r.nextInt(20) == 0 ? 1500 : 0);
                  zombie.iso.IsoCamera.FrameState fs = zombie.iso.IsoCamera.frameState;
                  fs.offscreenWidth = 300 + r.nextInt(2500);
                  fs.offscreenHeight = 300 + r.nextInt(2500);
                  fs.offX = (r.nextFloat() - 0.5F) * 3000.0F;
                  fs.offY = (r.nextFloat() - 0.5F) * 3000.0F;
                  boolean on = c.IsOnScreen(true);
                  seen[on ? 0 : 1]++;
                  mix(on ? 1L : 2L);
                  c.wx = ox - w / 2 + j % w;
                  c.wy = oy - w / 2 + j / w;
               }
               for (int j = 0; j < 4000; j++) {
                  zombie.iso.IsoGridSquare sq = map.getGridSquareDirect(r.nextInt(w * 8 + 20) - 10, r.nextInt(w * 8 + 20) - 10, r.nextInt(50) == 0 ? r.nextInt() : r.nextInt(11) - 5);
                  hit += sq == null ? 0 : 1;
                  mix(sq == null ? -1 : sq.x * 16L + sq.z);
               }
               for (int e : new int[]{Integer.MIN_VALUE, -1, 0, w * 8 - 1, w * 8, Integer.MAX_VALUE}) {
                  zombie.iso.IsoGridSquare sq = map.getGridSquareDirect(e, 5, 0), sr = map.getGridSquareDirect(5, e, 0);
                  mix((sq == null ? 1 : sq.x) + 7L * (sr == null ? 1 : sr.x));
               }
            }
            if (hit < 20000 || seen[0] < 500 || seen[1] < 500) {
               throw new IllegalStateException("B214's inputs hit " + hit + " width " + w + " tiles " + zombie.iso.IsoChunkMap.chunkWidthInTiles);
            }
         });
         section("IsoMetaChunk.getRoomAt", r -> { // B467
            int hit = 0;
            for (int i = 0; i < 300; i++) {
               zombie.iso.IsoMetaChunk chunk = (zombie.iso.IsoMetaChunk)raw("zombie.iso.IsoMetaChunk");
               zombie.iso.RoomDef[] rooms = new zombie.iso.RoomDef[12];
               int n = r.nextInt(13);
               for (int j = 0; j < n; j++) {
                  rooms[j] = new zombie.iso.RoomDef(j, r.nextInt(5) == 0 ? "EmptyOutside" : r.nextInt(5) == 0 ? "emptyoutside" : "kitchen");
                  rooms[j].level = r.nextInt(3) - 1;
                  rooms[j].userDefined = r.nextInt(6) == 0;
                  for (int k = r.nextInt(3); k >= 0; k--) {
                     rooms[j].rects.add(new zombie.iso.RoomDef.RoomRect(r.nextInt(8), r.nextInt(8), 1 + r.nextInt(6), 1 + r.nextInt(6)));
                  }
               }
               set(chunk, "rooms", rooms);
               set(chunk, "roomsSize", n);
               for (int j = 0; j < 200; j++) {
                  zombie.iso.RoomDef room = chunk.getRoomAt(r.nextInt(12) - 1, r.nextInt(12) - 1, r.nextInt(4) - 2);
                  hit += room == null ? 0 : 1;
                  mix(room == null ? -1 : room.getID());
               }
            }
            if (hit < 5000) {
               throw new IllegalStateException("B467's inputs hit " + hit);
            }
         });
         section("KahluaThread.tableSet", r -> { // B284
            se.krka.kahlua.vm.KahluaThread t = (se.krka.kahlua.vm.KahluaThread)raw("se.krka.kahlua.vm.KahluaThread");
            for (int i = 0; i < 400; i++) {
               se.krka.kahlua.j2se.KahluaTableImpl[] tables = new se.krka.kahlua.j2se.KahluaTableImpl[5];
               for (int j = 0; j < 5; j++) {
                  tables[j] = new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.LinkedHashMap<>());
               }
               // 0 and 1 without a metatable, 2 with one that asks nothing, 3 sends what it does not know to 0, 4 takes its class table's values
               se.krka.kahlua.j2se.KahluaTableImpl none = new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.LinkedHashMap<>()), to0 = new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.LinkedHashMap<>());
               to0.rawset("__newindex", tables[0]);
               tables[2].setMetatable(none);
               tables[3].setMetatable(to0);
               for (int j = 0; j < 120; j++) {
                  Object key = r.nextBoolean() ? "k" + r.nextInt(9) : (Object)(double)r.nextInt(9);
                  Object value = r.nextInt(4) == 0 ? null : r.nextBoolean() ? "v" + r.nextInt(5) : (Object)(double)r.nextInt(5);
                  t.tableSet(tables[r.nextInt(5)], key, value);
               }
               for (se.krka.kahlua.j2se.KahluaTableImpl table : tables) {
                  for (int j = 0; j < 9; j++) {
                     mix(table.rawget("k" + j));
                     mix(table.rawget((Object)(double)j));
                  }
               }
            }
         });
         section("IsoLightSwitch.canSwitchLight", r -> { // B481
            for (int i = 0; i < 20000; i++) {
               zombie.iso.objects.IsoLightSwitch l = (zombie.iso.objects.IsoLightSwitch)raw("zombie.iso.objects.IsoLightSwitch");
               set(l, "bulbItem", r.nextInt(5) == 0 ? null : "Base.LightBulb");
               set(l, "useBattery", r.nextBoolean());
               set(l, "hasBattery", r.nextBoolean());
               set(l, "canBeModified", r.nextBoolean());
               set(l, "power", r.nextInt(3) * 0.5F);
               zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
               set(l, "pzoptElec", r.nextBoolean());
               setInt(l, "pzoptElecFrame", w == null ? 0 : w.getFrameNo());
               if (w != null) {
                  mix(l.canSwitchLight() ? 1L : 2L);
               }
            }
         });
         section("BrNames.texturePath", r -> { // B301
            for (String n : new String[]{"media/textures/x.png", "Vehicles/a", "", "a.png", "xmedia/y", "Media/z", "media"}) {
               for (int i = 0; i < 2; i++) {
                  if (!pzopt.BrNames.texturePath(n).equals(n.contains("media/") ? n : "media/textures/" + n + ".png")) {
                     throw new IllegalStateException(n);
                  }
               }
            }
         });
         section("Texture.collectAllIcons", r -> { // B220
            java.util.Map<String, Object> table = (java.util.Map<String, Object>)f(c("zombie.core.textures.Texture"), "s_sharedTextureTable").get(null);
            String[] part = {"Item_", "media/ui/Container_", "media/ui/", ".png", "Xpng", "Axe", "$1", "\\", "item_", "Bag"};
            for (int i = 0; i < 3000; i++) {
               StringBuilder b = new StringBuilder();
               for (int j = 1 + r.nextInt(4); j > 0; j--) {
                  b.append(part[r.nextInt(part.length)]);
               }
               table.put(b.toString(), null);
            }
            java.util.HashMap<String, String> a = new java.util.HashMap<>(), b = new java.util.HashMap<>();
            zombie.core.textures.Texture.collectAllIcons(a, b);
            mix(a.size());
            for (java.util.HashMap<String, String> x : List.of(a, b)) {
               for (String key : new java.util.TreeSet<>(x.keySet())) {
                  mix(key);
                  mix(x.get(key));
               }
            }
            table.clear();
         });
         section("ParticleRectangle.update", r -> { // B536
            Object p = raw("zombie.iso.weather.fx.ParticleRectangle");
            Method up = m("zombie.iso.weather.fx.ParticleRectangle", "update", float.class);
            for (int i = 0; i < 400; i++) {
               zombie.iso.weather.fx.WeatherParticle[] all = new zombie.iso.weather.fx.WeatherParticle[r.nextInt(20)];
               for (int j = 0; j < all.length; j++) {
                  all[j] = (Drop)U.allocateInstance(Drop.class);
                  set(all[j], "alphaFadeMod", new zombie.iso.weather.fx.SteppedUpdateFloat(r.nextFloat(), 0.1F + r.nextFloat(), 0.0F, 1.0F));
               }
               set(p, "particles", all);
               for (int j = 0; j < 6; j++) {
                  setInt(p, "particlesToRender", r.nextInt(26) - 3);
                  call(up, p, r.nextFloat());
                  mix((Integer)get(p, "particlesReqUpdCnt"));
                  for (Object o : all) {
                     mix((Float)get(o, "renderAlpha"));
                  }
               }
            }
         });
         section("ObjectPool lists", r -> { // B249
            for (int i = 0; i < 400; i++) {
               zombie.popman.ObjectPool<Object> pool = new zombie.popman.ObjectPool<>(() -> "new", "t", 1 + r.nextInt(60));
               for (int j = 0; j < 12; j++) {
                  ArrayList<Object> l = new ArrayList<>();
                  for (int n = r.nextInt(30); n > 0; n--) {
                     l.add(r.nextInt(5) == 0 ? null : Integer.valueOf(r.nextInt()));
                  }
                  if (j % 2 == 0) {
                     pool.release(l);
                  } else {
                     pool.releaseAll(l);
                  }
                  for (int n = r.nextInt(25); n > 0; n--) {
                     mix(pool.alloc());
                  }
               }
            }
         });
         section("ActionContextEvents", r -> { // B490
            zombie.characters.action.ActionContextEvents e = new zombie.characters.action.ActionContextEvents();
            for (int i = 0; i < 60000; i++) {
               String name = "Ev" + r.nextInt(5), state = r.nextInt(3) == 0 ? null : "s" + r.nextInt(3);
               switch (r.nextInt(6)) {
                  case 0 -> e.clear();
                  case 1 -> e.clearEvent(r.nextBoolean() ? name : name.toUpperCase());
                  case 2, 3 -> e.add(name, state);
                  default -> {
                  }
               }
               for (int k = 0; k < 5; k++) {
                  mix(e.contains("ev" + k, "S1") ? 1 : 2);
               }
            }
         });
         section("KahluaTable reads", r -> { // B223
            se.krka.kahlua.j2se.KahluaTableImpl[] t = new se.krka.kahlua.j2se.KahluaTableImpl[6];
            for (int i = 0; i < t.length; i++) {
               t[i] = new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.concurrent.ConcurrentHashMap<>());
            }
            t[1].setMetatable(t[0]);
            t[2].setMetatable(t[1]);
            t[3].setMetatable(t[0]);
            t[0].rawset("__index", t[0]);
            t[1].rawset("__index", t[1]);
            for (int i = 0; i < 200000; i++) {
               se.krka.kahlua.j2se.KahluaTableImpl x = t[r.nextInt(6)];
               Object key = r.nextInt(3) == 0 ? (Object)Double.valueOf(r.nextInt(12)) : "k" + r.nextInt(12);
               if (r.nextInt(4) == 0) {
                  x.rawset(key, r.nextInt(3) == 0 ? null : Double.valueOf(r.nextInt(100)));
               }
               mix(x.rawget(r.nextInt(500) == 0 ? null : key));
            }
         });
         section("ModelInstance", r -> { // B451: without an animation player only the count of steps moves
            zombie.core.skinnedmodel.model.ModelInstance m = (zombie.core.skinnedmodel.model.ModelInstance)raw("zombie.core.skinnedmodel.model.ModelInstance");
            set(m, "sub", new ArrayList<>());
            for (int i = 0; i < 2000; i++) {
               setInt(m, "skipped", r.nextInt(5) == 0 ? Integer.MAX_VALUE : r.nextInt(9));
               m.setInstanceSkip(r.nextInt(4));
               m.Update(r.nextFloat());
               mix(f(m, "skipped").getInt(m));
            }
         });
         section("Core.invalidBindingShiftCtrl", r -> { // B281
            zombie.core.Core core = (zombie.core.Core)raw("zombie.core.Core");
            java.lang.reflect.Field down = c("zombie.input.GameKeyboard").getDeclaredField("down");
            down.setAccessible(true);
            int[] seen = new int[2];
            for (int round = 0; round < 2000; round++) { // few keys in most rounds: lists without any modifier
               HashMap<Object, Object> maps = new HashMap<>();
               Object lists = f(core, "keyBindingByKeyValue").getType().isInterface() || f(core, "keyBindingByKeyValue").getType() == HashMap.class ? new HashMap<>() : f(core, "keyBindingByKeyValue").getType().getDeclaredConstructor().newInstance();
               set(core, "keyMaps", maps);
               set(core, "keyBindingByKeyValue", lists);
               int mods = r.nextInt(3) * 3;
               for (int i = 1 + r.nextInt(round % 4 == 0 ? 60 : 8); i > 0; i--) {
                  core.addKeyBinding("b" + i, new int[] {0, 17, 30, 31, 32, 42, 54, 29, 157, 56, 184, 45}[r.nextInt(12)], r.nextInt(3) == 0 ? 45 : 0, r.nextInt(9) < mods, r.nextInt(9) < mods, r.nextInt(9) < mods);
               }
               boolean[] keys = round % 5 == 0 ? null : new boolean[256];
               for (int key : new int[] {42, 54, 29, 157, 56, 184}) {
                  if (keys != null) {
                     keys[key] = r.nextInt(5) == 0;
                  }
               }
               down.set(null, keys);
               for (Object b : maps.values()) {
                  for (int key : new int[] {0, 42, 54, 29, 157, 56, 184, 17}) {
                     boolean v = core.invalidBindingShiftCtrl((zombie.core.Core.KeyBinding)b, key);
                     mix(v ? 1 : 2);
                     seen[v ? 1 : 0]++;
                  }
               }
            }
            down.set(null, null);
            if (Math.min(seen[0], seen[1]) < 2000) {
               throw new IllegalStateException("one-sided: " + java.util.Arrays.toString(seen));
            }
         });
         section("PZArrayUtil.addAll", r -> { // B419
            for (int i = 0; i < 20000; i++) {
               ArrayList<Object> d = new ArrayList<>();
               java.util.List<Object> from = r.nextInt(4) == 0 ? new java.util.LinkedList<>() : new ArrayList<>();
               for (int n = r.nextInt(6); n > 0; n--) {
                  d.add(r.nextInt(50));
               }
               for (int n = r.nextInt(6); n > 0; n--) {
                  from.add(r.nextInt(5) == 0 ? null : (Object)r.nextInt(50));
               }
               zombie.util.list.PZArrayUtil.addAll(d, from);
               mix(d.hashCode());
            }
         });
         section("IsoObject.updateAlpha, IsoSpriteInstance.renderprep", r -> { // B125, B556
            zombie.iso.IsoObject o = (zombie.iso.IsoObject)U.allocateInstance(c("zombie.iso.IsoObject"));
            set(o, "alpha", new float[4]);
            set(o, "targetAlpha", new float[4]);
            zombie.iso.sprite.IsoSpriteInstance si = (zombie.iso.sprite.IsoSpriteInstance)raw("zombie.iso.sprite.IsoSpriteInstance");
            java.lang.reflect.Method up = c("zombie.iso.IsoObject").getDeclaredMethod("updateAlpha", int.class, float.class, float.class), prep = c("zombie.iso.sprite.IsoSpriteInstance").getDeclaredMethod("renderprep", c("zombie.iso.IsoObject"));
            up.setAccessible(true);
            prep.setAccessible(true);
            float[] v = {0.0F, 0.2F, 0.5F, 1.0F, 1.5F, -0.5F};
            for (int i = 0; i < 60000; i++) {
               int p = r.nextInt(4);
               float[] al = (float[])get(o, "alpha"), ta = (float[])get(o, "targetAlpha");
               al[p] = v[r.nextInt(6)];
               ta[p] = v[r.nextInt(6)];
               f(o, "neverDoneAlpha").setBoolean(o, r.nextInt(6) == 0);
               up.invoke(o, p, r.nextFloat() * 2.0F, 0.1F + r.nextFloat());
               mix(al[p]);
               mix(ta[p]);
               mix(f(o, "neverDoneAlpha").getBoolean(o) ? 1 : 2);
               f(si, "copyTargetAlpha").setBoolean(si, r.nextBoolean());
               f(si, "multiplyObjectAlpha").setBoolean(si, r.nextInt(3) == 0);
               si.alpha = v[r.nextInt(6)];
               si.targetAlpha = v[r.nextInt(6)];
               prep.invoke(si, r.nextInt(3) == 0 ? null : o);
               mix(si.alpha);
               mix(si.targetAlpha);
            }
         });
         section("Translator.getText", r -> { // B278
            String[] pre = {"UI_", "Moodles_", "SurvivalGuide_", "Farming_", "IGUI_", "ContextMenu_", "GameSound_", "Sandbox_", "Tooltip_", "Challenge_", "MakeUp", "Stash_", "RM_", "SurvivorName_", "SurvivorSurname_", "Attributes_", "Fluid_",
               "Print_Media_", "Print_Text_", "EC_", "RD_", "BODYPART_", "MapLabel_", "credits_", "AEBS_", "S", "Nothing_", "ui_"};
            for (java.lang.reflect.Field fd : c("zombie.core.Translator").getDeclaredFields()) {
               if (java.lang.reflect.Modifier.isStatic(fd.getModifiers()) && fd.getType() == java.util.Map.class && !fd.getName().equals("brReplacements")) {
                  fd.setAccessible(true);
                  if (fd.get(null) instanceof HashMap) {
                     @SuppressWarnings("unchecked")
                     HashMap<Object, Object> m = (HashMap<Object, Object>)fd.get(null);
                     for (String p : pre) {
                        for (int i = 0; i < 4; i++) {
                           if (r.nextInt(3) != 0) {
                              m.put(p + i, fd.getName() + (i == 2 ? "<br>" : i == 3 ? "<BR>" : "") + p);
                           }
                        }
                     }
                  }
               }
            }
            java.lang.reflect.Method g = c("zombie.core.Translator").getDeclaredMethod("getTextInternal", String.class, boolean.class);
            g.setAccessible(true);
            for (int i = 0; i < 40000; i++) {
               mix(g.invoke(null, r.nextInt(300) == 0 ? "" : pre[r.nextInt(pre.length)] + r.nextInt(6), r.nextBoolean()));
            }
         });
         section("GenericSpriteRenderState.render", r -> { // B235: without a texture, every number of the record compared
            zombie.core.sprite.GenericSpriteRenderState st = (zombie.core.sprite.GenericSpriteRenderState)raw("zombie.core.sprite.SpriteRenderStateUI");
            Class<?> sty = f(st, "style").getType().getComponentType();
            zombie.core.textures.TextureDraw[] draws = new zombie.core.textures.TextureDraw[64];
            for (int i = 0; i < draws.length; i++) {
               draws[i] = new zombie.core.textures.TextureDraw();
            }
            set(st, "sprite", draws);
            set(st, "style", Array.newInstance(sty, 64));
            java.util.List<java.lang.reflect.Field> nums = new ArrayList<>();
            for (java.lang.reflect.Field fd : zombie.core.textures.TextureDraw.class.getDeclaredFields()) {
               if (!java.lang.reflect.Modifier.isStatic(fd.getModifiers()) && (fd.getType() == float.class || fd.getType() == int.class || fd.getType() == byte.class)) {
                  fd.setAccessible(true);
                  nums.add(fd);
               }
            }
            zombie.core.SpriteRenderer.WallShaderTexRender[] parts = {null, null, null, zombie.core.SpriteRenderer.WallShaderTexRender.LeftOnly, zombie.core.SpriteRenderer.WallShaderTexRender.RightOnly};
            for (int i = 0; i < 20000; i++) {
               if (st.numSprites >= 60) {
                  st.numSprites = 0;
               }
               f(st, "useVertColorsArray").setByte(st, (byte)(r.nextInt(4) == 0 ? 1 : -1));
               set(st, "wallShaderTexRender", parts[r.nextInt(5)]);
               int at = st.numSprites;
               st.render(null, r.nextInt(100), r.nextInt(100), r.nextInt(60), r.nextInt(60), r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextInt(4) == 0 ? 0.0F : r.nextFloat(), null);
               mix(st.numSprites);
               for (java.lang.reflect.Field fd : nums) {
                  mix(fd.get(draws[at]));
               }
            }
         });
         section("Path.crossesSquare", r -> { // B619
            for (int i = 0; i < 20000; i++) {
               zombie.pathfind.Path path = (zombie.pathfind.Path)raw("zombie.pathfind.Path");
               ArrayList<Object> nodes = new ArrayList<>();
               for (int n = r.nextInt(7); n > 0; n--) {
                  Object node = raw("zombie.pathfind.PathNode");
                  f(node, "x").setFloat(node, r.nextInt(3) == 0 ? r.nextInt(6) : r.nextFloat() * 6.0F);
                  f(node, "y").setFloat(node, r.nextInt(3) == 0 ? r.nextInt(6) : r.nextFloat() * 6.0F);
                  f(node, "z").setFloat(node, r.nextFloat() * 2.0F);
                  nodes.add(node);
               }
               set(path, "nodes", nodes);
               for (int k = 0; k < 12; k++) {
                  mix(path.crossesSquare(r.nextInt(7) - 1, r.nextInt(7) - 1, r.nextInt(2)) ? 1 : 2);
               }
            }
         });
         section("MovingObject.set", r -> { // B573, multiplayer only: no run reaches it
            Object[] o = {raw("zombie.characters.IsoZombie"), raw("zombie.characters.IsoPlayer"), raw("zombie.characters.animals.IsoAnimal"), raw("zombie.vehicles.BaseVehicle"), null};
            Object to = raw("zombie.network.fields.MovingObject");
            Method set = m("zombie.network.fields.MovingObject", "set", c("zombie.iso.IsoObject"));
            for (int i = 0; i < 4000; i++) {
               Object v = o[r.nextInt(o.length)];
               if (v != null) {
                  Field id = f(v, v == o[3] ? "vehicleId" : "onlineId");
                  id.setShort(v, (short)r.nextInt());
               }
               call(set, to, v);
               mix(((Number)get(to, "objectType")).longValue() * 70000L + ((Number)get(to, "objectId")).longValue());
               mix((get(to, "object") == v ? 2L : 0L) + ((Boolean)get(to, "isProcessed") ? 1L : 0L));
            }
         });
         section("ZLogger", r -> {
            java.io.File dir = java.nio.file.Files.createTempDirectory("brlog").toFile(), file = new java.io.File(dir, "a.txt");
            zombie.core.logger.ZLogger z = (zombie.core.logger.ZLogger)raw("zombie.core.logger.ZLogger");
            Constructor<?> oc = c("zombie.core.logger.ZLogger$OutputStreams").getDeclaredConstructors()[0];
            oc.setAccessible(true);
            Object os = oc.newInstance();
            set(z, "outputStreams", os);
            set(z, "name", "brtest");
            set(z, "file", file);
            set(os, "file", new java.io.PrintStream(file));
            Method w = m("zombie.core.logger.ZLogger", "writeUnsafe", String.class, String.class, boolean.class);
            String big = "\u00e9x".repeat(40000);
            int at = -1;
            for (int i = 0; i < 400 && at < 0; i++) {
               call(w, z, big.substring(0, 60000 + r.nextInt(20000)), r.nextBoolean() ? "info" : null, r.nextBoolean());
               if (get(z, "file") != file) {
                  at = i;
               }
            }
            mix(at);
            mix(file.length());
            ((java.io.PrintStream)get(os, "file")).close();
            file.delete();
            ((java.io.File)get(z, "file")).delete();
            dir.delete();
         });
         section("LiveAnimNode.update", r -> {
            Method up = m("zombie.core.skinnedmodel.advancedanimation.LiveAnimNode", "update", float.class);
            for (int i = 0; i < 400; i++) {
               zombie.core.skinnedmodel.advancedanimation.LiveAnimNode n = (zombie.core.skinnedmodel.advancedanimation.LiveAnimNode)raw("zombie.core.skinnedmodel.advancedanimation.LiveAnimNode");
               zombie.core.skinnedmodel.advancedanimation.AnimNode s = new zombie.core.skinnedmodel.advancedanimation.AnimNode();
               s.blendTime = r.nextInt(3) * 0.2F;
               s.blendOutTime = r.nextInt(3) * 0.2F;
               s.stopAnimOnExit = r.nextBoolean();
               set(n, "sourceNode", s);
               Constructor<?> tc = c("zombie.core.skinnedmodel.advancedanimation.LiveAnimNode$TransitionIn").getDeclaredConstructors()[0];
               tc.setAccessible(true);
               set(n, "transitionIn", tc.getParameterCount() == 0 ? tc.newInstance() : tc.newInstance(new Object[tc.getParameterCount()]));
               List<Object> tracks = new ArrayList<>();
               for (int j = r.nextInt(3); j >= 0; j--) {
                  tracks.add(raw("zombie.core.skinnedmodel.animation.AnimationTrack"));
               }
               set(n, "animationTracks", tracks);
               set(n, "ragdollTracks", new ArrayList<>());
               Object in = get(n, "transitionIn");
               set(n, "animLayer", raw("zombie.core.skinnedmodel.advancedanimation.AnimLayer"));
               for (int j = 0; j < 100; j++) {
                  if (r.nextInt(15) == 0) {
                     f(n, "active").setBoolean(n, r.nextBoolean());
                  }
                  if (i % 2 == 0 && r.nextInt(12) == 0) { // a transition that blends out already (its conditions are not asked), or one without a track
                     zombie.core.skinnedmodel.advancedanimation.AnimTransition data = new zombie.core.skinnedmodel.advancedanimation.AnimTransition();
                     data.blendOutTime = r.nextInt(3) * 0.1F;
                     zombie.core.skinnedmodel.animation.AnimationTrack t = (zombie.core.skinnedmodel.animation.AnimationTrack)raw("zombie.core.skinnedmodel.animation.AnimationTrack");
                     t.setSpeedDelta(1.0F);
                     t.setCurrentTimeValue(-1.0F);
                     set(in, "data", data);
                     set(in, "track", r.nextInt(4) == 0 ? null : t);
                     f(in, "rawWeight").setFloat(in, r.nextFloat());
                     f(in, "blendingOut").setBoolean(in, true);
                     f(in, "active").setBoolean(in, r.nextInt(4) != 0);
                  }
                  mix((f(in, "active").getBoolean(in) ? 1L : 0L) + (f(in, "blendingIn").getBoolean(in) ? 2L : 0L) + (f(in, "blendingOut").getBoolean(in) ? 4L : 0L) + (get(in, "track") == null ? 8L : 0L));
                  call(up, n, r.nextFloat() * 0.05F);
                  mix((Float)get(n, "nodeAnimTime"));
                  mix((Float)get(n, "prevNodeAnimTime"));
                  mix((Float)get(n, "weight"));
                  mix((Float)get(n, "rawWeight"));
                  mix((n.isBlendingIn() ? 1L : 0L) + (n.isBlendingOut() ? 2L : 0L));
                  for (Object t : tracks) {
                     mix((Boolean)get(t, "isPlaying") ? 1L : 2L);
                  }
               }
            }
         });
         if (mode.equals("check")) {
            for (int id : REACHED) { // Br.checked also says which section reaches which idea (tools/mutate.py)
               System.out.println("\n@@check B" + id + "\t" + Br.checked(id) + " " + Br.diffs(id));
            }
         }
         System.exit(0);
      }

      static final class Own extends zombie.asset.AssetManager {
         @Override
         protected zombie.asset.Asset createAsset(zombie.asset.AssetPath p, AssetParams q) {
            return null;
         }

         @Override
         protected void destroyAsset(zombie.asset.Asset a) {
         }
      }

      /** A particle whose step shows the target it was given. */
      static final class Drop extends zombie.iso.weather.fx.WeatherParticle {
         Drop() {
            super(null, 1, 1);
         }

         @Override
         public void update(float delta) {
            this.alphaFadeMod.update(delta);
            this.renderAlpha = this.alphaFadeMod.value() - 0.3F;
         }
      }

      static final class OwnAsset extends zombie.asset.Asset {
         private final zombie.asset.AssetType type;

         OwnAsset(zombie.asset.AssetManager m, zombie.asset.AssetType type) {
            super(null, m);
            this.type = type;
         }

         void defer(boolean on) {
            this.isDefered = on;
         }

         @Override
         public zombie.asset.AssetType getType() {
            return this.type;
         }
      }
   }
}
