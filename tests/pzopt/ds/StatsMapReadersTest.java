package pzopt.ds;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Random;
import zombie.characters.CharacterStat;
import zombie.characters.Stats;

/**
 * dsStats: a mod that reads the private map {@code Stats.stats} itself gets the values the game set. Viewpoint 0.1.7 does
 * (viewpoint.game.GameFixes.stat, in place of Stats.get): with the map left empty endurance stayed at 1, hunger at 0
 * (Discord reports 2026-12-18 .. 22). {@link #viewpoint} is its lookup.
 */
public final class StatsMapReadersTest {
   private static VarHandle map;

   private static float viewpoint(Stats stats, CharacterStat stat) {
      Float f = (Float)((Map<?, ?>)map.get(stats)).get(stat);
      return f != null ? f : stat.getDefaultValue();
   }

   private static void same(Stats s, String when) {
      for (CharacterStat stat : CharacterStat.ORDERED_STATS) {
         float game = s.get(stat), mod = viewpoint(s, stat);
         if (Float.floatToRawIntBits(game) != Float.floatToRawIntBits(mod)) {
            throw new AssertionError(when + ": " + stat.getId() + " is " + game + ", a reader of the map gets " + mod);
         }
      }
   }

   public static void main(String[] args) throws Exception {
      if (!pzopt.Ds.STATS) {
         throw new AssertionError("dsStats is off: the test would prove nothing");
      }
      map = MethodHandles.privateLookupIn(Stats.class, MethodHandles.lookup()).findVarHandle(Stats.class, "stats", Map.class);
      Stats s = new Stats();
      same(s, "new character");
      s.remove(CharacterStat.ENDURANCE, 0.2F);
      if (Math.abs(viewpoint(s, CharacterStat.ENDURANCE) - 0.8F) > 1e-6F) {
         throw new AssertionError("endurance after an exertion of 0.2: " + viewpoint(s, CharacterStat.ENDURANCE));
      }
      Random r = new Random(5);
      for (int i = 0; i < 200_000; i++) {
         CharacterStat stat = CharacterStat.ORDERED_STATS[r.nextInt(CharacterStat.ORDERED_STATS.length)];
         float range = stat.getMaximumValue() - stat.getMinimumValue();
         switch (r.nextInt(6)) {
            case 0 -> s.set(stat, stat.getMinimumValue() + range * r.nextFloat());
            case 1 -> s.add(stat, range * 0.1F * r.nextFloat());
            case 2 -> s.remove(stat, range * 0.1F * r.nextFloat());
            case 3 -> s.reset(stat);
            case 4 -> s.set(stat, s.get(stat)); // no change
            default -> { // the multiplayer sync of one stat
               ByteBuffer b = ByteBuffer.allocate(4);
               b.putFloat(0, stat.getMinimumValue() + range * r.nextFloat());
               s.parse(b, (byte)java.util.Arrays.asList(CharacterStat.ORDERED_STATS).indexOf(stat));
            }
         }
         if (i % 50 == 0) {
            same(s, "step " + i);
         }
      }
      ByteBuffer save = ByteBuffer.allocate(4 * CharacterStat.ORDERED_STATS.length);
      s.save(save);
      save.flip();
      Stats loaded = new Stats();
      loaded.load(save, 0);
      same(loaded, "loaded character");
      String text = loaded.toString();
      if (text.indexOf("Endurance = ") != text.lastIndexOf("Endurance = ")) {
         throw new AssertionError("toString lists a stat twice:\n" + text);
      }
      loaded.resetStats();
      same(loaded, "after resetStats");
      System.out.println("StatsMapReadersTest: ok");
   }
}
