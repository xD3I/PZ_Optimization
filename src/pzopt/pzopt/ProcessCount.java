package pzopt;

/**
 * devProcessItems: how long {@code IsoCell.processItems} / {@code processWorldItems} are, how many items are added a frame and how
 * many elements the game's search before each add compares. One line every 10 s: totals, and the worst frame by compares. Counts the
 * game's walk also while {@code loops=S3} answers without it. Added to from any thread (the world loader), read at the frame's end.
 */
public final class ProcessCount {
   private ProcessCount() {
   }

   public static final boolean ON = Config.DEV_PROCESS_ITEMS;
   private static long frames, adds, known, compares, handed, worstCompares, frameAdds, frameCompares, next;
   private static int worstAdds, worstLength, longest, longestWorld;

   /** Before an add: {@code at} = the element's place in the list or -1, {@code size} = the length. */
   public static synchronized void asked(int at, int size) {
      adds++;
      frameAdds++;
      if (at >= 0) {
         known++;
      }
      int walked = at >= 0 ? at + 1 : size;
      compares += walked;
      frameCompares += walked;
   }

   /** The list was handed to somebody outside IsoCell. */
   public static synchronized void handed() {
      handed++;
   }

   /** The end of the frame's item pass. */
   public static synchronized void frame(int items, int worldItems) {
      frames++;
      longest = Math.max(longest, items);
      longestWorld = Math.max(longestWorld, worldItems);
      if (frameCompares > worstCompares) {
         worstCompares = frameCompares;
         worstAdds = (int) frameAdds;
         worstLength = items;
      }
      frameAdds = 0L;
      frameCompares = 0L;
      long now = System.currentTimeMillis();
      if (now >= next) {
         next = now + 10000L;
         Log.info("process items: " + describe());
      }
   }

   static synchronized String describe() {
      return frames + " frames, " + adds + " adds (" + known + " already in), " + compares + " compares, longest list " + longest + " items / " + longestWorld
         + " world items, handed out " + handed + "; worst frame " + worstAdds + " adds, " + worstCompares + " compares, list " + worstLength + " after it";
   }
}
