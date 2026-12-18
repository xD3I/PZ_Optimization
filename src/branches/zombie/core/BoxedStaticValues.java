package zombie.core;

public class BoxedStaticValues {
   static Double[] doubles = new Double[10000];
   static Double[] negdoubles = new Double[10000];
   static Double[] doublesh = new Double[10000];
   static Double[] negdoublesh = new Double[10000];

   public static Double toDouble(double d) {
      if (d > -10000.0 && d < 10000.0) {
         double abs = Math.abs(d);
         if ((int)abs == abs) {
            if (d < 0.0) {
               return negdoubles[(int)(-d)];
            }

            return doubles[(int)d];
         }

         if ((int)abs == abs - 0.5) {
            if (d < 0.0) {
               return negdoublesh[(int)(-d)];
            }

            return doublesh[(int)d];
         }
      }

      return d;
   }

   static {
      for (int x = 0; x < 10000; x++) {
         doubles[x] = (double)x;
         negdoubles[x] = -doubles[x];
         doublesh[x] = x + 0.5;
         negdoublesh[x] = -(doubles[x] + 0.5);
      }
   }

   /** pzopt: B311, the halves from -9999.5 to 9999.5 in one table, the same boxes as the four stock tables. */
   private static volatile Double[] pzoptBr311Table; // pzopt: volatile, several threads ask: a table seen is a filled table

   private static Double[] pzoptBr311Fill() { // pzopt
      Double[] t = new Double[39999];
      for (int i = 0; i < 10000; i++) {
         t[19999 - 2 * i] = negdoubles[i];
         t[19999 + 2 * i] = doubles[i]; // 0.0 over the -0.0 of negdoubles[0], as toDouble answers
         t[19998 - 2 * i] = negdoublesh[i];
         t[20000 + 2 * i] = doublesh[i];
      }
      pzoptBr311Table = t;
      return t;
   }

   private static Double pzoptBr311p_toDouble(double d) { // pzopt: B311
      double h = d + d;
      int i = (int)h;
      if (i == h && Integer.compareUnsigned(i + 19999, 39999) < 0) {
         Double[] t = pzoptBr311Table;
         return (t == null ? pzoptBr311Fill() : t)[i + 19999];
      }
      return d;
   }

}
