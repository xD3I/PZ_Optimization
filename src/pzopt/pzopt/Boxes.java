package pzopt;

/**
 * allocBoxing (mc-alloc, 2026-12-05): shared boxes for values the game boxes per call. The zombie states count their ticks in
 * a {@code State.Param<Long>} ({@code tick_count}: WalkToward, ZombieIdle, PathFind), so every update of every zombie in
 * one of them boxed a new Long once the count passed 127 (5.4 MB/s of the frame workers and the game thread in the
 * Louisville horde). The same values come from a table made once; only the Long's identity differs (the states read it
 * with longValue / unboxing, nothing compares the objects).
 */
public final class Boxes {
   private Boxes() {
   }

   /** 16,384 ticks: about nine minutes of a zombie's updates at 30 a second before the stock boxing resumes. */
   private static final int LONGS = 16384;
   private static final Long[] LONG_TABLE = new Long[LONGS];

   static {
      for (int i = 0; i < LONGS; i++) {
         LONG_TABLE[i] = Long.valueOf(i);
      }
   }

   /** The same value as {@code Long.valueOf(v)}, from the shared table where it covers v. */
   public static Long ofLong(long v) {
      return v >= 0L && v < LONGS ? LONG_TABLE[(int)v] : Long.valueOf(v);
   }
}
