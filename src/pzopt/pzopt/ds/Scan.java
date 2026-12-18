package pzopt.ds;

import java.util.ArrayList;

/**
 * ArrayList.contains / indexOf / remove(Object) with the same answers, for a static call in place of the virtual one.
 * java.util.ArrayList's search calls o.equals(element) per element, and that call site is shared by every caller of the process:
 * with keys of many classes in its profile it stays a virtual call. Here a key whose class does not override equals (asked once per
 * class) is searched by reference in a plain loop.
 */
public final class Scan {
   private static final ClassValue<Boolean> IDENTITY = new ClassValue<>() {
      @Override
      protected Boolean computeValue(Class<?> c) {
         try {
            return c.getMethod("equals", Object.class).getDeclaringClass() == Object.class;
         } catch (NoSuchMethodException e) {
            return false;
         }
      }
   };


   private Scan() {
   }

   /** After b13: no shared "last class" field any more. A square's objects are of many classes, so that field was written on nearly every
    * call, from the game thread and the workers alike: one cache line passed between cores (dsSquareObjects read +24 us in the container
    * column in spin and storm, b13). The ClassValue alone writes nothing after the first question per class. */
   static boolean byReference(Object o) {
      return IDENTITY.get(o.getClass());
   }

   public static int indexOf(ArrayList<?> l, Object o) {
      if (l.getClass() != ArrayList.class || o == null || !byReference(o)) {
         return l.indexOf(o);
      }
      for (int i = 0, n = l.size(); i < n; i++) {
         if (l.get(i) == o) {
            return i;
         }
      }
      return -1;
   }

   /** dsSquareObjects: {@code l.indexOf(o)} of a square's object list (no class of the game's objects overrides equals; one of a mod that does is asked the long way). */
   public static int placeOf(java.util.List<?> l, Object o) {
      int at = l instanceof ArrayList<?> a ? indexOf(a, o) : l.indexOf(o);
      if (pzopt.Ds.CHECK) {
         int s = l.indexOf(o);
         pzopt.Ds.check(pzopt.Ds.F_SQUARE_OBJECTS, s == at, "indexOf", s, at);
      }
      return at;
   }

   public static boolean contains(ArrayList<?> l, Object o) {
      return indexOf(l, o) >= 0;
   }

   public static boolean remove(ArrayList<?> l, Object o) {
      if (l.getClass() != ArrayList.class || o == null || !byReference(o)) {
         return l.remove(o);
      }
      int i = indexOf(l, o);
      if (i < 0) {
         return false;
      }
      l.remove(i);
      return true;
   }
}
