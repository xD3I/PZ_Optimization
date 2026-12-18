package pzopt;

import java.util.Arrays;
import java.util.Set;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.iso.IsoMovingObject;

/**
 * The cell's moving objects as an array, with their kind, and the animals on their own (loops=L3). Half a dozen per-frame
 * walks go over the cell's whole HashSet, one node and one object after the other, to find its few animals or to copy it.
 *
 * The arrays hold the set's iteration order. They are built again when the set changed, which {@link CellObjectSet}'s add
 * counter together with the size tells; it counts every add and every removal lowers the size, whoever makes it (game, Lua,
 * a mod), so there is no writer to miss. An object's kind is its class and never changes; nothing else of an object is kept.
 * A caller that would change the set while it walks got a ConcurrentModificationException from the set, so no caller does.
 * Game thread only.
 */
public final class ObjectKinds {
   public static final byte OTHER = 0, ZOMBIE = 1, ANIMAL = 2, PLAYER = 3;

   public static IsoMovingObject[] all = new IsoMovingObject[1024];
   public static byte[] kind = new byte[1024];
   public static int n;
   public static IsoAnimal[] animals = new IsoAnimal[64];
   public static int animalCount;

   private static CellObjectSet source;
   private static int version = -1, size = -1;
   public static long builds, uses;

   private ObjectKinds() {
   }

   /** The arrays describe `set` now; false when they cannot (a plain set, the item off): walk the set. */
   public static boolean of(Set<IsoMovingObject> set) {
      if (!LoopAb.on(LoopAb.I_L3) || !(set instanceof CellObjectSet cs)) {
         return false;
      }
      uses++;
      if (cs != source || cs.version != version || cs.size() != size) {
         build(cs);
      } else if (LoopCheck.ON) {
         check(cs);
      }
      return true;
   }

   private static void build(CellObjectSet cs) {
      builds++;
      source = cs;
      version = cs.version;
      size = cs.size();
      if (all.length < size) {
         all = new IsoMovingObject[size + size / 2];
         kind = new byte[all.length];
      }
      int k = 0, a = 0;
      if (LoopAb.on(LoopAb.I_J13)) { // loops=J13: HashSet.toArray (HashMap.keysToArray) walks the table in the iterator's order into `all`, then the kinds by index
         IsoMovingObject[] got = cs.toArray(all); // all.length >= size: filled in place (all[size] = null when longer)
         if (got != all) { // a set that grew between the size read and the copy cannot happen on the game thread; keep whatever toArray gave
            all = got;
            if (kind.length < all.length) kind = new byte[all.length];
         }
         for (int end = cs.size(); k < end; k++) {
            IsoMovingObject o = all[k];
            byte t = kindOf(o);
            kind[k] = t;
            if (t == ANIMAL) {
               if (a == animals.length) animals = Arrays.copyOf(animals, a * 2);
               animals[a++] = (IsoAnimal)o;
            }
         }
      } else
      for (IsoMovingObject o : cs) {
         byte t = kindOf(o);
         all[k] = o;
         kind[k++] = t;
         if (t == ANIMAL) {
            if (a == animals.length) animals = Arrays.copyOf(animals, a * 2);
            animals[a++] = (IsoAnimal)o;
         }
      }
      if (LoopAb.on(LoopAb.I_J13) && LoopCheck.due(LoopAb.I_J13)) { // devLoopCheck: the copy holds the iterator's visits in order
         long h = 0L;
         for (int i = 0; i < k; i++) h = LoopCheck.mix(h, all[i]);
         LoopCheck.count(LoopAb.I_J13, h == LoopCheck.iterated(cs) && k == cs.size());
      }
      if (k < n) Arrays.fill(all, k, n, null);
      if (a < animalCount) Arrays.fill(animals, a, animalCount, null);
      n = k;
      animalCount = a;
   }

   /** IsoAnimal is an IsoPlayer, so it is asked first. */
   private static byte kindOf(IsoMovingObject o) {
      return o instanceof IsoZombie ? ZOMBIE : o instanceof IsoAnimal ? ANIMAL : o instanceof IsoPlayer ? PLAYER : OTHER;
   }

   private static void check(CellObjectSet cs) {
      int k = 0, a = 0;
      boolean same = cs.size() == n;
      for (IsoMovingObject o : cs) {
         same &= k < n && all[k] == o && kind[k] == kindOf(o);
         k++;
         if (o instanceof IsoAnimal) same &= a < animalCount && animals[a++] == o;
      }
      LoopCheck.count(LoopAb.I_L3, same && a == animalCount);
   }

   /** The world was left: hold none of its objects. */
   public static void clear() {
      Arrays.fill(all, 0, n, null);
      Arrays.fill(animals, 0, animalCount, null);
      n = animalCount = 0;
      source = null;
      version = size = -1;
   }
}
