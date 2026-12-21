package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableReference;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableWhileAliveFlagsContainer;
import zombie.core.skinnedmodel.advancedanimation.LiveAnimNode;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.util.IPooledObject;
import zombie.util.Pool.PoolReference;
import zombie.util.list.PZArrayUtil;

/**
 * The loop pass' twelfth round (the loops round 11 left out, and the shared helpers' pooled lambdas). The items are on and alternate
 * (GtAb's phase), so each test asks the same code in the game's form and in ours. Reached here: SetArray (K20 / K21: a HashSet in its
 * iterator's order), K22 (PZArrayUtil.addAll), K15 (IPooledObject release walks), K17 (while-alive counter search), K12 (while-alive
 * flag search), K26 (descendant bone weights). The other items need a character, a world or the render thread: game only.
 */
public class LoopRoundTwelveTest {
   private static sun.misc.Unsafe unsafe;
   private static final List<String> failed = new ArrayList<>();

   public static void main(String[] args) throws Exception {
      StringBuilder keys = new StringBuilder();
      for (int i = 1; i <= 26; i++) keys.append(keys.isEmpty() ? "" : ",").append("K").append(i);
      System.setProperty("pzopt.loops", keys.toString());
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      ours(false);
      Check.check(!LoopAb.on(LoopAb.I_K1), "off half");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_K1) && LoopAb.on(LoopAb.I_K26), "items on");
      Check.check(LoopAb.I_K1 == LoopAb.I_J19 + 1 && "K1".equals(LoopAb.name(LoopAb.I_K1)) && "K26".equals(LoopAb.name(LoopAb.I_K26)) && LoopAb.count() > LoopAb.I_K26, "ids"); // round 13 appends its ids after K26
      part("setArray", LoopRoundTwelveTest::setArray);
      part("addAll", LoopRoundTwelveTest::addAll);
      part("release", LoopRoundTwelveTest::release);
      part("counters", LoopRoundTwelveTest::counters);
      part("flags", LoopRoundTwelveTest::flags);
      part("descendants", LoopRoundTwelveTest::descendants);
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundTwelveTest: ok");
   }

   private interface Part {
      void run() throws Exception;
   }

   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         System.out.println("LoopRoundTwelveTest part " + name + " failed");
         e.printStackTrace(System.out);
         failed.add(name + ": " + e);
      }
      ours(true);
   }

   private static void ours(boolean on) {
      GtAb.benchPhase(!on, !on);
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   private static Method method(Class<?> c, String name, Class<?>... types) throws Exception {
      Method m = c.getDeclaredMethod(name, types);
      m.setAccessible(true);
      return m;
   }

   private static <T> T make(Class<T> c) throws Exception {
      return c.cast(unsafe.allocateInstance(c));
   }

   /** K20 / K21: SetArray gives a HashSet's elements in its iterator's order, its check agrees, and done() drops them. */
   private static void setArray() {
      Random r = new Random(12);
      SetArray<Object> sa = new SetArray<>();
      for (int round = 0; round < 500; round++) {
         Set<Object> set = new HashSet<>();
         int n = r.nextInt(round % 7 == 0 ? 200 : 40);
         for (int i = 0; i < n; i++) set.add(r.nextBoolean() ? new Object() : Integer.valueOf(r.nextInt(1000)));
         Object[] a = sa.of(set);
         int had = sa.n;
         Check.check(sa.n == set.size(), "K21 count");
         Iterator<Object> it = set.iterator();
         for (int i = 0; i < sa.n; i++) Check.check(a[i] == it.next(), "K21 order");
         Check.check(!it.hasNext(), "K21 rest");
         Check.check(sa.same(set), "K21 check");
         sa.done();
         Check.check(sa.n == 0, "K21 done count");
         for (int i = 0; i < had; i++) Check.check(a[i] == null, "K21 done drops");
      }
   }

   /** K22: PZArrayUtil.addAll from an ArrayList (ours) and from other lists (the game's loop), self-append included. */
   private static void addAll() {
      Random r = new Random(22);
      for (int round = 0; round < 300; round++) {
         List<Integer> src0 = new ArrayList<>();
         for (int i = r.nextInt(30); i > 0; i--) src0.add(r.nextInt(100));
         List<Integer> expect = new ArrayList<>();
         for (int i = r.nextInt(5); i > 0; i--) expect.add(-i);
         List<Integer> start = new ArrayList<>(expect);
         expect.addAll(src0);
         for (boolean on : new boolean[] {false, true}) {
            ours(on);
            ArrayList<Integer> dest = new ArrayList<>(start);
            PZArrayUtil.addAll(dest, new ArrayList<>(src0));
            Check.check(dest.equals(expect), "K22 ArrayList on=" + on);
            dest = new ArrayList<>(start);
            PZArrayUtil.addAll(dest, new LinkedList<>(src0));
            Check.check(dest.equals(expect), "K22 LinkedList on=" + on);
         }
      }
      // self-append: the size is read every step in both forms, so it never ends; checked with an empty list only
      for (boolean on : new boolean[] {false, true}) {
         ours(on);
         ArrayList<Integer> self = new ArrayList<>();
         PZArrayUtil.addAll(self, self);
         Check.check(self.isEmpty(), "K22 self on=" + on);
      }
   }

   /** A pooled object that records the order of its release calls. */
   private static final class Rec implements IPooledObject {
      final int id;
      boolean free;
      final List<Integer> log;

      Rec(int id, boolean free, List<Integer> log) {
         this.id = id;
         this.free = free;
         this.log = log;
      }

      @Override public PoolReference getPoolReference() { return null; }
      @Override public void setPool(PoolReference p) { }
      @Override public void release() { this.log.add(this.id); this.free = true; }
      @Override public boolean isFree() { return this.free; }
      @Override public void setFree(boolean f) { this.free = f; }
   }

   /** K15: IPooledObject.releaseAndBlank / release release the same objects in the same order (free ones and nulls skipped). */
   private static void release() {
      Random r = new Random(15);
      for (int round = 0; round < 300; round++) {
         int n = r.nextInt(12);
         boolean[] freeAt = new boolean[n];
         boolean[] nullAt = new boolean[n];
         for (int i = 0; i < n; i++) {
            freeAt[i] = r.nextInt(3) == 0;
            nullAt[i] = r.nextInt(5) == 0;
         }
         List<List<Integer>> logs = new ArrayList<>();
         for (boolean on : new boolean[] {false, true}) {
            ours(on);
            List<Integer> logA = new ArrayList<>();
            Rec[] arr = new Rec[n];
            for (int i = 0; i < n; i++) arr[i] = nullAt[i] ? null : new Rec(i, freeAt[i], logA);
            Check.check(IPooledObject.releaseAndBlank(arr) == null, "K15 blank");
            Check.check(IPooledObject.tryReleaseAndBlank((Rec[])null) == null, "K15 null array");
            List<Integer> logL = new ArrayList<>();
            List<Rec> list = new ArrayList<>();
            for (int i = 0; i < n; i++) list.add(nullAt[i] ? null : new Rec(i, freeAt[i], logL));
            IPooledObject.release(list);
            Check.check(list.isEmpty(), "K15 cleared");
            logA.add(-1);
            logA.addAll(logL);
            logs.add(logA);
         }
         Check.check(logs.get(0).equals(logs.get(1)), "K15 order " + logs);
      }
   }

   /** K17: the while-alive counter search finds the same counters (equals, not identity) in both forms. */
   private static void counters() throws Exception {
      Random r = new Random(17);
      String[] names = {"aim", "Aim", "bAiming", "x:aim", "x:Aim", "sneak", "y:sneak"};
      for (int round = 0; round < 100; round++) {
         List<int[]> results = new ArrayList<>();
         long[] seeds = {r.nextLong()};
         for (boolean on : new boolean[] {false, true}) {
            ours(on);
            Random q = new Random(seeds[0]);
            AnimationVariableWhileAliveFlagsContainer c = new AnimationVariableWhileAliveFlagsContainer();
            int[] out = new int[40];
            for (int k = 0; k < out.length; k++) {
               AnimationVariableReference ref = AnimationVariableReference.fromRawVariableName(names[q.nextInt(names.length)]);
               out[k] = q.nextBoolean() ? c.incrementWhileAliveFlag(ref) : (c.incrementWhileAliveFlagOnce(ref) ? 1000 + c.numCounters() : -c.numCounters());
            }
            results.add(out);
            c.clear();
         }
         Check.check(java.util.Arrays.equals(results.get(0), results.get(1)), "K17 counters");
      }
   }

   /** K12: LiveAnimNode.incrementWhileAliveFlagOnce adds a reference once (identity) in both forms. */
   private static void flags() throws Exception {
      Field list = field(LiveAnimNode.class, "whileAliveFlags");
      Random r = new Random(12);
      AnimationVariableReference[] refs = new AnimationVariableReference[6];
      for (int i = 0; i < refs.length; i++) refs[i] = AnimationVariableReference.fromRawVariableName("v" + (i % 3));
      for (int round = 0; round < 200; round++) {
         long seed = r.nextLong();
         List<String> outs = new ArrayList<>();
         for (boolean on : new boolean[] {false, true}) {
            ours(on);
            Random q = new Random(seed);
            LiveAnimNode node = make(LiveAnimNode.class);
            list.set(node, new ArrayList<>());
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < 20; k++) {
               b.append(node.incrementWhileAliveFlagOnce(refs[q.nextInt(refs.length)], q.nextBoolean()) ? '1' : '0');
            }
            b.append(':').append(((List<?>)list.get(node)).size());
            outs.add(b.toString());
         }
         Check.check(outs.get(0).equals(outs.get(1)), "K12 flags " + outs);
      }
   }

   /** K26: our descendant walk assigns the same weights as SkinningBone.forEachDescendant over random trees. */
   private static void descendants() throws Exception {
      Method walk = method(AnimationTrack.class, "pzoptAssignDescendants", SkinningBone.class, float.class);
      Field weights = field(AnimationTrack.class, "boneWeights");
      Random r = new Random(26);
      for (int round = 0; round < 300; round++) {
         int n = 1 + r.nextInt(30);
         SkinningBone[] bones = new SkinningBone[n];
         List<List<SkinningBone>> kids = new ArrayList<>();
         for (int i = 0; i < n; i++) {
            bones[i] = new SkinningBone();
            bones[i].index = i;
            kids.add(new ArrayList<>());
            if (i > 0) kids.get(r.nextInt(i)).add(bones[i]);
         }
         for (int i = 0; i < n; i++) {
            bones[i].children = kids.get(i).isEmpty() && r.nextBoolean() ? null : kids.get(i).toArray(new SkinningBone[0]);
         }
         SkinningBone root = bones[r.nextInt(n)];
         float w = r.nextFloat();
         float[] expect = new float[n];
         for (int i = 0; i < n; i++) expect[i] = r.nextInt(3) == 0 ? r.nextFloat() : 0.0F;
         float[] start = expect.clone();
         List<Integer> stockOrder = new ArrayList<>();
         root.forEachDescendant(b -> {
            stockOrder.add(b.index);
            expect[b.index] = Math.max(w, expect[b.index]);
         });
         AnimationTrack track = make(AnimationTrack.class);
         zombie.util.PooledFloatArrayObject arr = make(zombie.util.PooledFloatArrayObject.class);
         Field a = field(zombie.util.PooledFloatArrayObject.class, "array");
         a.set(arr, start.clone());
         weights.set(track, arr);
         walk.invoke(track, root, w);
         Check.check(java.util.Arrays.equals((float[])a.get(arr), expect), "K26 weights");
      }
   }
}
