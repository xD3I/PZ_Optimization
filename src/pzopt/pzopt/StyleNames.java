package pzopt;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import zombie.core.skinnedmodel.population.HairStyle;

/**
 * loops=L56: the place of a hair style name in a style list, found by the game's walk the first time a spelling is asked for.
 * The lists only grow or swap a style for a mod's of the same name while the styles load; a size change forgets all places,
 * and the style now at the place is what is returned. It lives here because HairStyles itself is read from XML by its fields.
 */
public final class StyleNames {
   private StyleNames() {
   }

   private static final class Places {
      final ArrayList<HairStyle> list;
      final int size;
      final ConcurrentHashMap<String, Integer> at = new ConcurrentHashMap<>();

      Places(ArrayList<HairStyle> list) {
         this.list = list;
         this.size = list.size();
      }
   }

   private static volatile Places a, b;

   public static HairStyle find(ArrayList<HairStyle> list, String name) {
      Places p = a;
      if (p == null || p.list != list) {
         Places q = b;
         if (q != null && q.list == list) {
            p = q;
         } else {
            b = p;
            a = p = new Places(list);
         }
      }
      if (p.size != list.size()) {
         Places fresh = new Places(list);
         if (a == p) {
            a = fresh;
         } else {
            b = fresh;
         }
         p = fresh;
      }
      Integer at = p.at.get(name);
      if (at == null) {
         p.at.put(name, at = walk(list, name));
      } else if (LoopCheck.ON) {
         LoopCheck.count(LoopAb.I_L56, at == walk(list, name));
      }
      return at < 0 ? null : list.get(at);
   }

   private static int walk(ArrayList<HairStyle> list, String name) {
      for (int i = 0; i < list.size(); i++) {
         String own = list.get(i).name;
         if (own.equalsIgnoreCase(name) || name.isEmpty() && own.equalsIgnoreCase("bald")) {
            return i;
         }
      }
      return -1;
   }
}
