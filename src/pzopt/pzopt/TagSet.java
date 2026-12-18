package pzopt;

import java.util.HashSet;
import zombie.scripting.objects.ItemTag;

/**
 * dsItemTags: an item script's tags. The HashSet it always was (order, Lua and mods that get it through {@code getTags}), and a bit per
 * tag number beside it, read by {@link #has}.
 *
 * <p>Only {@link #add} is overridden (stock already loads subclasses of HashSet that override it): a subclass with its own {@code contains},
 * {@code remove}, {@code clear} or {@code iterator} would take the JIT's direct binding of that method from every HashSet of the process. A
 * removal is noticed by the count instead: every way to take something out lowers the size, successful adds only count up, so a size
 * below the count means something is gone, and the set answers; the next add then drops the bits for good (item scripts never take a tag out).
 * During an add the size runs ahead and the bits go on answering: a HashSet asked while its table grows can miss what it holds.
 */
public final class TagSet extends HashSet<ItemTag> {
   private static final long serialVersionUID = 1L;
   private volatile long[] bits = new long[4]; // replaced at every change: a clone shares the array; null for good after a removal
   private volatile int adds; // written after the bits

   /** {@code contains(tag)}. */
   public boolean has(ItemTag tag) {
      long t = Ds.COST ? Ds.costBegin(Ds.S_ITEM_TAGS) : 0L;
      boolean in;
      long[] b;
      if (Ds.itemTagsOn() && tag != null && adds <= size() && (b = bits) != null) {
         int i = tag.pzoptIndex;
         in = i >> 6 < b.length && (b[i >> 6] & 1L << i) != 0L;
      } else {
         in = contains(tag);
      }
      if (Ds.COST) {
         Ds.costEnd(Ds.S_ITEM_TAGS, t);
      }
      if (Ds.CHECK) {
         Ds.check(Ds.F_ITEM_TAGS, contains(tag), in, "item tag");
      }
      return in;
   }

   @Override
   public boolean add(ItemTag tag) {
      if (adds != size()) {
         bits = null;
      }
      boolean added = super.add(tag);
      if (added) {
         if (Ds.CHECK) {
            Ds.extra(Ds.F_ITEM_TAGS, 1);
         }
         if (tag != null && bits != null) { // ItemTag.get of an unknown name: the set holds null as stock's does, has(null) asks the set
            int i = tag.pzoptIndex;
            long[] b = java.util.Arrays.copyOf(bits, Math.max(bits.length, (i >> 6) + 1));
            b[i >> 6] |= 1L << i;
            bits = b;
         }
         adds++;
      }
      return added;
   }
}
