package pzopt;

/** loops=L49: the index of a setting's value in its names, kept for the string asked last (a setting is the same object every frame). */
final class NameIndex {
   private record Last(String name, int index) {
   }

   private final String[] names;
   private final int none;
   private Last last = new Last(null, -1);

   NameIndex(String[] names, int none) {
      this.names = names;
      this.none = none;
   }

   int of(String name) {
      Last l = last;
      if (l.name == name && name != null && LoopAb.on(LoopAb.I_L49)) {
         return l.index;
      }
      int found = none;
      for (int i = 0; i < names.length; i++) {
         if (names[i].equals(name)) {
            found = i;
            break;
         }
      }
      if (LoopAb.L49) {
         last = new Last(name, found);
      }
      return found;
   }
}
