package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.ai.State;
import zombie.ai.StateMachine;
import zombie.characters.IsoZombie;
import zombie.characters.action.ActionState;
import zombie.characters.action.ActionStateContainer;
import zombie.characters.animals.IsoAnimal;
import zombie.core.skinnedmodel.animation.AnimationBoneBinding;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.core.skinnedmodel.animation.IAnimListener;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkinningBoneHierarchy;
import zombie.iso.IsoMovingObject;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

/**
 * The loop pass' eleventh round (hot loops under the game's own C2 flags). The items are on and alternate (GtAb's phase), so each
 * test asks the same code in the game's form and in ours, with the items' own checks beside it. Reached here: J1 (bone search),
 * J3 (substate slot searches), J4 (listener calls), J6 / J7 (child state copy and compare), J8 (twist bone index), J13 (the object
 * set's copy), J18 (squish impulse test). The other items walk the world's lists: game only.
 */
public class LoopRoundElevenTest {
   private static sun.misc.Unsafe unsafe;
   private static final List<String> failed = new ArrayList<>();

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L3,J1,J2,J3,J4,J5,J6,J7,J8,J9,J10,J11,J12,J13,J14,J15,J16,J17,J18,J19");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      ours(false);
      Check.check(!LoopAb.on(LoopAb.I_J1), "off half");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_J1) && LoopAb.on(LoopAb.I_J19) && LoopCheck.ON, "items and checks on");
      Check.check("J1".equals(LoopAb.name(LoopAb.I_J1)) && "J19".equals(LoopAb.name(LoopAb.I_J19)) && LoopAb.count() > LoopAb.I_J19, "ids"); // round 12 appends K ids after J19
      part("bones", LoopRoundElevenTest::bones);
      part("substates", LoopRoundElevenTest::substates);
      part("listeners", LoopRoundElevenTest::listeners);
      part("childStates", LoopRoundElevenTest::childStates);
      part("twist", LoopRoundElevenTest::twist);
      part("objectSet", LoopRoundElevenTest::objectSet);
      part("impulses", LoopRoundElevenTest::impulses);
      for (int id : new int[] {LoopAb.I_J1, LoopAb.I_J3, LoopAb.I_J7, LoopAb.I_J13}) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundElevenTest: ok");
   }

   private interface Part {
      void run() throws Exception;
   }

   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         System.out.println("LoopRoundElevenTest part " + name + " failed");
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

   private static void put(Object o, Class<?> c, String name, Object value) throws Exception {
      unsafe.putObject(o, unsafe.objectFieldOffset(c.getDeclaredField(name)), value);
   }

   private static <T> T make(Class<T> c) throws Exception {
      return c.cast(unsafe.allocateInstance(c));
   }

   /** J1: getBone by skeleton bone and by name over random hierarchies (duplicates, misses, mixed case), both halves against the game's search. */
   private static void bones() throws Exception {
      Random r = new Random(11);
      SkeletonBone[] kinds = SkeletonBone.values();
      for (int round = 0; round < 400; round++) {
         int n = r.nextInt(40);
         SkinningBone[] all = new SkinningBone[n];
         for (int i = 0; i < n; i++) {
            all[i] = new SkinningBone();
            all[i].index = i;
            all[i].skeletonBone = kinds[r.nextInt(kinds.length)];
            all[i].name = r.nextInt(5) == 0 ? null : (r.nextBoolean() ? "Bip01_" : "bip01_") + r.nextInt(12);
         }
         SkinningBoneHierarchy h = new SkinningBoneHierarchy();
         put(h, SkinningBoneHierarchy.class, "allBones", round == 0 ? null : all);
         for (int k = 0; k < 30; k++) {
            SkeletonBone want = kinds[r.nextInt(kinds.length)];
            String name = r.nextInt(6) == 0 ? null : "BIP01_" + r.nextInt(14);
            SkinningBone expectBone = round == 0 ? null : PZArrayUtil.find(all, b -> b.skeletonBone == want);
            SkinningBone expectName = round == 0 ? null : PZArrayUtil.find(all, b -> StringUtils.equalsIgnoreCase(b.name, name));
            for (boolean on : new boolean[] {false, true}) {
               ours(on);
               Check.check(h.getBone(want) == expectBone, "J1 bone " + want + " on=" + on);
               Check.check(h.getBone(name) == expectName, "J1 name " + name + " on=" + on);
            }
         }
      }
   }

   /** A state that does nothing (the slot searches only compare references). */
   private static final class Quiet extends State {
      Quiet() {
         super(false, false, false, false);
      }
   }

   /** J3: getExistingSlot and the first empty slot over random slot lists, both halves against PZArrayUtil.find. */
   @SuppressWarnings("unchecked")
   private static void substates() throws Exception {
      Random r = new Random(3);
      State[] states = new State[6];
      for (int i = 0; i < states.length; i++) {
         states[i] = new Quiet();
      }
      Class<?> slotClass = Class.forName("zombie.ai.StateMachine$SubstateSlot");
      Constructor<?> slotNew = slotClass.getDeclaredConstructor(State.class);
      slotNew.setAccessible(true);
      Method setState = method(slotClass, "setState", State.class);
      Method isEmpty = method(slotClass, "isEmpty");
      Method getState = method(slotClass, "getState");
      Method existing = method(StateMachine.class, "getExistingSlot", State.class);
      Method firstEmpty = method(StateMachine.class, "pzoptFirstEmpty");
      Field subStates = field(StateMachine.class, "subStates");
      for (int round = 0; round < 500; round++) {
         StateMachine sm = new StateMachine(null);
         List<Object> slots = (List<Object>)subStates.get(sm);
         int n = r.nextInt(8);
         for (int i = 0; i < n; i++) {
            Object slot = slotNew.newInstance(states[r.nextInt(states.length)]);
            if (r.nextInt(3) == 0) {
               setState.invoke(slot, (Object)null);
            }
            slots.add(slot);
         }
         Object expectEmpty = null;
         for (Object s : slots) {
            if ((Boolean)isEmpty.invoke(s)) {
               expectEmpty = s;
               break;
            }
         }
         ours(true);
         Check.check(firstEmpty.invoke(sm) == expectEmpty, "J3 empty slot");
         for (State want : states) {
            Object expect = null;
            for (Object s : slots) {
               if (getState.invoke(s) == want) {
                  expect = s;
                  break;
               }
            }
            for (boolean on : new boolean[] {false, true}) {
               ours(on);
               Check.check(existing.invoke(sm, want) == expect, "J3 existing slot on=" + on);
            }
         }
      }
   }

   /** J4: the four listener events reach the same listeners in the same order with the same track, both halves. */
   @SuppressWarnings("unchecked")
   private static void listeners() throws Exception {
      AnimationTrack track = make(AnimationTrack.class);
      ArrayList<IAnimListener> listeners = new ArrayList<>();
      put(track, AnimationTrack.class, "listeners", listeners);
      put(track, AnimationTrack.class, "listenersInvoking", new ArrayList<IAnimListener>());
      List<String> calls = new ArrayList<>();
      for (int i = 0; i < 5; i++) {
         int id = i;
         listeners.add((IAnimListener)Proxy.newProxyInstance(IAnimListener.class.getClassLoader(), new Class<?>[] {IAnimListener.class}, (proxy, m, a) -> {
            if (m.getDeclaringClass() == Object.class) {
               return m.getName().equals("hashCode") ? id : m.getName().equals("equals") ? proxy == a[0] : "listener" + id;
            }
            calls.add(id + ":" + m.getName() + ":" + (a != null && a.length > 0 && a[0] == track));
            return null;
         }));
      }
      String[] events = {"invokeOnAnimStartedEvent", "invokeOnLoopedAnimEvent", "invokeOnNonLoopedAnimFadeOutEvent", "invokeOnNonLoopedAnimFinishedEvent"};
      List<String> off = new ArrayList<>();
      for (boolean on : new boolean[] {false, true}) {
         ours(on);
         calls.clear();
         for (String e : events) {
            method(AnimationTrack.class, e).invoke(track);
         }
         if (!on) {
            off.addAll(calls);
         }
      }
      Check.check(calls.equals(off) && calls.size() == 20, "J4 calls " + calls + " vs " + off);
   }

   /** J6 / J7: set copies the child states, subStatesEqual compares them by reference, both halves. */
   @SuppressWarnings("unchecked")
   private static void childStates() throws Exception {
      Random r = new Random(5);
      ActionState[] pool = new ActionState[5];
      for (int i = 0; i < pool.length; i++) {
         pool[i] = make(ActionState.class);
      }
      Field children = field(ActionStateContainer.class, "childStates");
      for (int round = 0; round < 2000; round++) {
         ActionStateContainer a = new ActionStateContainer(), b = new ActionStateContainer();
         List<ActionState> la = (List<ActionState>)children.get(a), lb = (List<ActionState>)children.get(b);
         int n = r.nextInt(5), m = r.nextBoolean() ? n : r.nextInt(5);
         for (int i = 0; i < n; i++) la.add(pool[r.nextInt(pool.length)]);
         for (int i = 0; i < m; i++) lb.add(r.nextInt(4) == 0 ? pool[r.nextInt(pool.length)] : i < n ? la.get(i) : pool[0]);
         boolean expect = la.equals(lb) && identical(la, lb);
         for (boolean on : new boolean[] {false, true}) {
            ours(on);
            Check.check(a.subStatesEqual(b) == expect, "J7 compare on=" + on);
         }
         ActionStateContainer c = new ActionStateContainer();
         ((List<ActionState>)children.get(c)).add(pool[1]);
         ours(r.nextBoolean());
         c.set(a);
         Check.check(identical((List<ActionState>)children.get(c), la), "J6 copy");
         c.set(c);
         Check.check(identical((List<ActionState>)children.get(c), la), "J6 copy onto itself");
      }
   }

   private static boolean identical(List<?> a, List<?> b) {
      if (a.size() != b.size()) {
         return false;
      }
      for (int i = 0; i < a.size(); i++) {
         if (a.get(i) != b.get(i)) {
            return false;
         }
      }
      return true;
   }

   /** J8: the twist bone's index by name, as PZArrayUtil.indexOf with AnimationBoneBinding.isBoneName. */
   @SuppressWarnings("unchecked")
   private static void twist() throws Exception {
      Random r = new Random(8);
      AnimationPlayer player = make(AnimationPlayer.class);
      List<AnimationBoneBinding> bones = new ArrayList<>();
      put(player, AnimationPlayer.class, "twistBones", bones);
      Method own = method(AnimationPlayer.class, "pzoptTwistIndex", String.class);
      String[] names = {"Bip01_Pelvis", "Bip01_Spine", "Bip01_Spine1", "bip01_spine1", "Bip01_Neck", "Bip01_Head"};
      for (int round = 0; round < 500; round++) {
         bones.clear();
         for (int i = r.nextInt(7); i > 0; i--) bones.add(new AnimationBoneBinding(names[r.nextInt(names.length)]));
         int expect = PZArrayUtil.indexOf(bones, "Bip01_Spine1", AnimationBoneBinding::isBoneName);
         Check.check((Integer)own.invoke(player, "Bip01_Spine1") == expect, "J8 index");
      }
   }

   /** J13 (with L3): the object set's arrays after a build hold the set's iteration order and the right kinds, both halves. */
   private static void objectSet() throws Exception {
      Random r = new Random(13);
      CellObjectSet set = new CellObjectSet();
      List<IsoMovingObject> made = new ArrayList<>();
      for (int round = 0; round < 300; round++) {
         int adds = r.nextInt(60);
         for (int i = 0; i < adds; i++) {
            IsoMovingObject o = r.nextInt(4) == 0 ? make(IsoAnimal.class) : make(IsoZombie.class);
            made.add(o);
            set.add(o);
         }
         for (int i = r.nextInt(30); i > 0 && !made.isEmpty(); i--) {
            set.remove(made.remove(r.nextInt(made.size())));
         }
         ours(true);
         Check.check(ObjectKinds.of(set), "J13 arrays in use");
         int k = 0, a = 0;
         for (IsoMovingObject o : set) {
            Check.check(ObjectKinds.all[k] == o, "J13 order at " + k);
            Check.check(ObjectKinds.kind[k] == (o instanceof IsoAnimal ? ObjectKinds.ANIMAL : ObjectKinds.ZOMBIE), "J13 kind at " + k);
            if (o instanceof IsoAnimal) {
               Check.check(ObjectKinds.animals[a++] == o, "J13 animal " + a);
            }
            k++;
         }
         Check.check(k == ObjectKinds.n && a == ObjectKinds.animalCount, "J13 counts");
         for (int i = k; i < ObjectKinds.all.length; i++) {
            Check.check(ObjectKinds.all[i] == null, "J13 nothing held past the set at " + i);
         }
      }
      ObjectKinds.clear();
      for (int i = 0; i < 100; i++) {
         // devLoopCheck's sampled comparison: every 64th build
         set.add(make(IsoZombie.class));
         ours(true);
         ObjectKinds.of(set);
      }
      ObjectKinds.clear();
   }

   /** J18: the squish impulse test, as PZArrayUtil.contains with the game's predicate. */
   private static void impulses() throws Exception {
      Random r = new Random(18);
      zombie.vehicles.BaseVehicle vehicle = make(zombie.vehicles.BaseVehicle.class);
      Class<?> impulseClass = Class.forName("zombie.vehicles.BaseVehicle$VehicleImpulse");
      Object[] impulses = (Object[])java.lang.reflect.Array.newInstance(impulseClass, 4);
      put(vehicle, zombie.vehicles.BaseVehicle.class, "impulsesFromSquishedBodies", impulses);
      Field enable = field(impulseClass, "enable");
      Method own = method(zombie.vehicles.BaseVehicle.class, "pzoptAnySquishImpulse");
      for (int round = 0; round < 500; round++) {
         boolean expect = false;
         for (int i = 0; i < impulses.length; i++) {
            if (r.nextBoolean()) {
               impulses[i] = null;
            } else {
               Object imp = unsafe.allocateInstance(impulseClass);
               enable.setBoolean(imp, r.nextInt(3) == 0);
               impulses[i] = imp;
               expect |= enable.getBoolean(imp);
            }
         }
         Check.check((Boolean)own.invoke(vehicle) == expect, "J18 impulse test");
      }
   }
}
