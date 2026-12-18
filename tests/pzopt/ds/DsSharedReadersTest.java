package pzopt.ds;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import pzopt.CellObjectSet;
import pzopt.TagSet;
import zombie.characters.IsoZombie;
import zombie.characters.action.ActionState;
import zombie.characters.ecs.ECSComponent;
import zombie.core.skinnedmodel.advancedanimation.AnimNode;
import zombie.core.skinnedmodel.advancedanimation.AnimState;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.scripting.objects.ItemTag;

/** Four readers beside one writer for the containers of the pass that workers read while they can still be written (or that a read fills). */
public class DsSharedReadersTest {
   static final int READERS = 4;
   static final sun.misc.Unsafe U;
   static int fails;

   static {
      try {
         Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
         f.setAccessible(true);
         U = (sun.misc.Unsafe)f.get(null);
      } catch (Exception e) {
         throw new RuntimeException(e);
      }
   }

   interface Step {
      void run(int round) throws Exception;
   }

   interface Read {
      boolean right(int round, int reader) throws Exception;
   }

   /** Every round: {@code before} alone, then {@code beside} and the readers start together. */
   static void run(String name, int rounds, Step before, Step beside, Read read) throws Exception {
      CyclicBarrier go = new CyclicBarrier(READERS + 1), end = new CyclicBarrier(READERS + 1);
      AtomicInteger wrong = new AtomicInteger();
      String[] first = {null};
      Thread[] ts = new Thread[READERS];
      for (int i = 0; i < READERS; i++) {
         int reader = i;
         ts[i] = new Thread(() -> {
            for (int r = 0; r < rounds; r++) {
               await(go);
               try {
                  for (int k = 0; k < 3; k++) {
                     if (!read.right(r, reader)) {
                        wrong.incrementAndGet();
                     }
                  }
               } catch (Throwable t) {
                  first[0] = "round " + r + ": " + t;
                  wrong.incrementAndGet();
               }
               await(end);
            }
         }, "reader-" + i);
         ts[i].setDaemon(true);
         ts[i].start();
      }
      for (int r = 0; r < rounds; r++) {
         before.run(r);
         await(go);
         beside.run(r);
         await(end);
      }
      for (Thread t : ts) {
         t.join();
      }
      if (wrong.get() != 0 && !name.startsWith("control")) {
         fails++;
      }
      System.out.println("DsSharedReadersTest " + name + ": " + rounds + " rounds, " + wrong.get() + " wrong" + (first[0] != null ? ", first " + first[0] : ""));
   }

   static void await(CyclicBarrier b) {
      try {
         b.await();
      } catch (Exception e) {
         throw new RuntimeException(e);
      }
   }

   static void set(Object o, Class<?> c, String field, Object v) throws Exception {
      U.putObject(o, U.objectFieldOffset(c.getDeclaredField(field)), v);
   }

   static final class Steady extends ECSComponent {
   }

   static final class Toggled extends ECSComponent {
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.dsFast", "true"); // before Config loads
      if (!pzopt.Ds.ACTION_TAGS || !pzopt.Ds.ECS || !pzopt.Ds.OBJECT_LIST || !pzopt.Ds.ANIM_NODES || !pzopt.Ds.ITEM_TAGS) {
         throw new AssertionError("dsFast is not on");
      }

      // ActionState masks: the first question comes from several threads at once
      String[] names = new String[40];
      for (int i = 0; i < names.length; i++) {
         names[i] = "Tag" + i;
      }
      ActionState[] st = new ActionState[2];
      boolean[] overlap = {false};
      run("action state masks", 20000, r -> {
         java.util.Random x = new java.util.Random(r);
         String[][] t = {new String[1 + x.nextInt(3)], new String[1 + x.nextInt(3)]};
         for (String[] a : t) {
            for (int i = 0; i < a.length; i++) {
               a[i] = x.nextBoolean() ? names[x.nextInt(8)] : names[x.nextInt(40)].toLowerCase();
            }
         }
         st[0] = new ActionState("parent");
         st[1] = new ActionState("child");
         set(st[0], ActionState.class, "childTags", t[0]);
         set(st[1], ActionState.class, "tags", t[1]);
         overlap[0] = ActionState.tagsOverlap(t[0], t[1]);
      }, r -> {}, (r, n) -> ActionState.canHaveSubState(st[0], st[1]) == overlap[0]);

      // ActionState masks while the state is loaded again: the game's own resetForReload() and parse(file) beside the questions.
      // Until the reload is over the answer may be the old or the new one, for a tag that is in neither it is always no, and every question
      // that starts after the reload gets the new answer.
      java.io.File[] xml = new java.io.File[2];
      for (int i = 0; i < 2; i++) {
         xml[i] = java.io.File.createTempFile("pzopt-tags", ".xml");
         xml[i].deleteOnExit();
         java.nio.file.Files.writeString(xml[i].toPath(), "<childTags><tag>Reload" + i + "</tag></childTags>");
      }
      ActionState parent = new ActionState("parent");
      ActionState[] kids = {new ActionState("zero"), new ActionState("one"), new ActionState("neither")};
      for (int i = 0; i < 3; i++) {
         set(kids[i], ActionState.class, "tags", new String[] {i == 2 ? "ReloadNeither" : "reload" + i});
      }
      parent.parse(xml[0]);
      Field childTags = ActionState.class.getDeclaredField("childTags");
      childTags.setAccessible(true);
      boolean real = childTags.get(parent) != null && ((String[])childTags.get(parent)).length == 1;
      Field names63 = ActionState.class.getDeclaredField("pzoptTagNames"), masks = ActionState.class.getDeclaredField("pzoptTagMasks");
      names63.setAccessible(true);
      masks.setAccessible(true);
      System.out.println("DsSharedReadersTest reload " + (real ? "through ActionState.parse" : "by hand: ActionState.parse does not work outside the game"));
      java.util.concurrent.atomic.AtomicInteger loaded = new java.util.concurrent.atomic.AtomicInteger(-1);
      Read asked = (r, n) -> {
         for (int k = 0; k < 400; k++) {
            int now = loaded.get();
            boolean zero = ActionState.canHaveSubState(parent, kids[0]), one = ActionState.canHaveSubState(parent, kids[1]);
            if (ActionState.canHaveSubState(parent, kids[2]) || now >= 0 && (zero != (now == 0) || one != (now == 1))) {
               return false;
            }
            if (now >= 0) {
               break;
            }
         }
         return true;
      };
      run("action state masks beside a reload", 4000, r -> loaded.set(-1), r -> {
         parent.resetForReload();
         if (real) {
            parent.parse(xml[r % 2]);
         } else {
            childTags.set(parent, new String[] {"Reload" + r % 2}); // parse's two lines
            synchronized (names63.get(null)) {
               masks.set(parent, null);
            }
         }
         loaded.set(r % 2);
      }, asked);
      // the fault of build b5, to see whether the test above could show it: the mask is dropped without the lock
      run("control, mask dropped without the lock", 4000, r -> loaded.set(-1), r -> {
         childTags.set(parent, new String[] {"Reload" + r % 2});
         masks.set(parent, null);
         loaded.set(r % 2);
      }, asked);

      // ActionState operands: stored by the game thread while workers ask; a worker that sees them sees their duplicates too
      run("action state operands", 20000, r -> st[0] = new ActionState("s"), r -> {
         st[0].pzoptDuplicates = new int[] {r};
         st[0].pzoptLookups = new Object[] {Integer.valueOf(r)};
         st[0].pzoptClean = true;
      }, (r, n) -> {
         boolean clean = st[0].pzoptClean;
         Object[] l = st[0].pzoptLookups;
         return l == null ? !clean : (Integer)l[0] == r && st[0].pzoptDuplicates[0] == r;
      });

      // component pairs: one component comes and goes while the others are asked for
      IsoZombie z = (IsoZombie)U.allocateInstance(IsoZombie.class);
      set(z, IsoObject.class, "ecsComponentMap", new HashMap<>(64));
      Steady steady = new Steady();
      Toggled toggled = new Toggled();
      z.setECSComponent(steady);
      run("component pairs", 20000, r -> {
         if (z.tryGetECSComponent(Toggled.class) != (r % 2 == 0 ? null : toggled)) {
            throw new AssertionError("component pairs: the writer does not see its own write, round " + r);
         }
      }, r -> {
         if (r % 2 == 0) {
            z.setECSComponent(toggled);
         } else {
            z.removeECSComponent(Toggled.class);
         }
      }, (r, n) -> {
         Object t = z.tryGetECSComponent(Toggled.class);
         return z.tryGetECSComponent(Steady.class) == steady && (t == null || t == toggled);
      });

      // the cell's objects: several workers walk after a change, one of them builds the order (a walk beside a change is a ConcurrentModificationException in stock too)
      CellObjectSet cell = new pzopt.CellObjectSetOrdered();
      HashSet<IsoMovingObject> stock = new HashSet<>();
      List<IsoMovingObject> all = new ArrayList<>(), order = new ArrayList<>();
      for (int i = 0; i < 300; i++) {
         all.add((IsoMovingObject)U.allocateInstance(IsoZombie.class));
      }
      Step change = r -> {
         IsoMovingObject o = all.get(new java.util.Random(r).nextInt(all.size()));
         if (stock.remove(o)) {
            cell.remove(o);
         } else {
            stock.add(o);
            cell.add(o);
         }
      };
      Read walk = (r, n) -> {
         int i = 0;
         for (Iterator<IsoMovingObject> it = cell.iterator(); it.hasNext(); i++) {
            if (it.next() != order.get(i)) {
               return false;
            }
         }
         return i == order.size();
      };
      run("cell objects after a change", 20000, r -> {
         change.run(r);
         order.clear();
         order.addAll(stock);
      }, r -> {}, walk);

      // nodes of an animation state: the array is made by whoever asks first
      AnimState[] anim = new AnimState[1];
      run("animation nodes", 5000, r -> {
         anim[0] = new AnimState();
         for (int i = 0; i < 1 + r % 9; i++) {
            anim[0].nodes.add(new AnimNode());
         }
      }, r -> {}, (r, n) -> anim[0].getAnimNodes(null, new ArrayList<>()).equals(anim[0].nodes));

      // item tags: tags are added while others are asked for
      ItemTag[] tags = new ItemTag[700];
      long at = U.objectFieldOffset(ItemTag.class.getDeclaredField("pzoptIndex"));
      for (int i = 0; i < tags.length; i++) {
         tags[i] = (ItemTag)U.allocateInstance(ItemTag.class);
         U.putInt(tags[i], at, i);
      }
      TagSet[] set = {new TagSet()};
      run("item tags", 20000, r -> {
         if (r % 600 == 0) {
            set[0] = new TagSet();
            set[0].add(tags[3]);
         }
      }, r -> set[0].add(tags[60 + r % 600]), (r, n) -> set[0].has(tags[3]) && !set[0].has(tags[5]) && (r % 600 == 0 || set[0].has(tags[59 + r % 600])));

      // tags taken out in every way a HashSet offers, clones, the null tag: has() stays contains()
      java.util.Random tr = new java.util.Random(7);
      for (int seed = 0; seed < 300; seed++) {
         TagSet a = new TagSet();
         HashSet<ItemTag> h = new HashSet<>();
         for (int op = 0; op < 60; op++) {
            ItemTag tag = tr.nextInt(40) == 0 ? null : tags[tr.nextInt(seed % 2 == 0 ? 30 : 700)];
            int what = seed % 3 == 0 ? 9 : tr.nextInt(30); // a third of the sets only grow
            switch (what) {
               case 0 -> { a.remove(tag); h.remove(tag); }
               case 1 -> { a.clear(); h.clear(); }
               case 2 -> { Iterator<ItemTag> it = a.iterator(); if (it.hasNext()) { ItemTag first = it.next(); it.remove(); h.remove(first); } }
               case 3 -> { a.removeIf(x -> x == tag); h.removeIf(x -> x == tag); }
               case 4 -> { TagSet c = (TagSet)a.clone(); c.add(tags[699]); c.add(tags[31]); if (!c.has(tags[699]) || !c.has(tags[31])) fails++; } // must not show in a
               case 5 -> { a.addAll(List.of(tags[1], tags[2])); h.addAll(List.of(tags[1], tags[2])); }
               default -> { if (a.add(tag) != h.add(tag)) fails++; }
            }
            for (int q = 0; q < 12; q++) {
               ItemTag ask = q == 0 ? null : q == 1 ? tags[699] : q == 2 ? tags[31] : tags[tr.nextInt(700)];
               if (a.has(ask) != h.contains(ask) || a.contains(ask) != h.contains(ask)) fails++;
            }
            if (a.has(tag) != h.contains(tag) || a.size() != h.size()) fails++;
         }
      }

      if (fails != 0) {
         throw new AssertionError(fails + " containers with wrong answers");
      }
      System.out.println("DsSharedReadersTest ok");
   }
}
