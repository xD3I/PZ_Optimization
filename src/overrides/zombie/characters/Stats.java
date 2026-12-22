package zombie.characters;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import zombie.UsedFromLua;
import zombie.debug.DebugType;

@UsedFromLua
public class Stats {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.Stats"); // pzopt
   }

   private static final float ENDURANCE_DANGER_WARNING = 0.25F;
   private static final float ENDURANCE_WARNING = 0.5F;
   private final Map<CharacterStat, Float> stats = new HashMap<>(); // pzopt: dsStats keeps it up to date too, see pzoptStore
   private float[] pzoptValues = pzopt.Ds.STATS ? CharacterStat.pzoptDefaults() : null; // pzopt: dsStats, by the stat's number: its value, the default until it is set
   private long pzoptSet; // pzopt: dsStats, the stats ever set (toString lists only those)
   private final boolean enduranceRecharging = false;
   private float lastEndurance = 1.0F;
   public int numVisibleZombies;
   public int lastNumVisibleZombies;
   private boolean tripping;
   private float trippingRotAngle;
   public int numChasingZombies;
   public int lastVeryCloseZombies;
   private int lastNumChasingZombies;
   public int musicZombiesVisible;
   public int musicZombiesTargetingDistantNotMoving;
   public int musicZombiesTargetingNearbyNotMoving;
   public int musicZombiesTargetingDistantMoving;
   public int musicZombiesTargetingNearbyMoving;

   public void load(DataInputStream input) throws IOException {
      for (CharacterStat stat : CharacterStat.ORDERED_STATS) {
         this.set(stat, input.readFloat());
      }
   }

   public void load(ByteBuffer input, int worldVersion) throws IOException {
      for (CharacterStat stat : CharacterStat.ORDERED_STATS) {
         this.set(stat, input.getFloat());
      }
   }

   public void save(DataOutputStream output) throws IOException {
      for (CharacterStat stat : CharacterStat.ORDERED_STATS) {
         output.writeFloat(this.get(stat));
      }
   }

   public void save(ByteBuffer output) throws IOException {
      for (CharacterStat stat : CharacterStat.ORDERED_STATS) {
         output.putFloat(this.get(stat));
      }
   }

   public void parse(ByteBuffer b, byte field) {
      if (field >= 0 && field < CharacterStat.ORDERED_STATS.length) {
         this.set(CharacterStat.ORDERED_STATS[field], b.getFloat());
      } else {
         DebugType.Objects.warn("Wrong field %d provided for Stats::parse method", new Object[]{field});
      }
   }

   public void write(ByteBuffer b, byte field) {
      if (field >= 0 && field < CharacterStat.ORDERED_STATS.length) {
         b.putFloat(this.get(CharacterStat.ORDERED_STATS[field]));
      } else {
         DebugType.Objects.warn("Wrong field %d provided for Stats::write method", new Object[]{field});
      }
   }

   public float get(CharacterStat stat) {
      if (pzopt.Ds.STATS) return this.pzoptStat(stat); // pzopt: dsStats
      return this.pzoptGetStock(stat); // pzopt
   }

   private float pzoptStat(CharacterStat stat) { // pzopt: the other half of the method above, which stays small enough to be inlined
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_STATS_GET) : 0L; // pzopt: devDsCost
         float v = pzopt.Ds.statsOn() ? this.pzoptGet(stat) : this.pzoptGetStock(stat); // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_STATS_GET, t); // pzopt
         if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_STATS, Float.floatToRawIntBits(v) == Float.floatToRawIntBits(this.pzoptGetStock(stat)), "stat value", this.pzoptGetStock(stat), v); // pzopt
      return v; // pzopt
   } // pzopt

   private float pzoptGet(CharacterStat stat) { // pzopt: dsStats
      int i = stat.pzoptIndex; // pzopt
      float[] v = this.pzoptValues; // pzopt
      return i < v.length ? v[i] : stat.getDefaultValue(); // pzopt: past the end = registered (by a mod) after this character was made, never set
   } // pzopt

   private void pzoptPut(CharacterStat stat, float value) { // pzopt: dsStats
      int i = stat.pzoptIndex; // pzopt
      if (i >= this.pzoptValues.length) { // pzopt
         float[] more = CharacterStat.pzoptDefaults(); // pzopt
         System.arraycopy(this.pzoptValues, 0, more, 0, this.pzoptValues.length); // pzopt
         this.pzoptValues = more; // pzopt
      } // pzopt
      this.pzoptValues[i] = value; // pzopt
      if (i < 64) this.pzoptSet |= 1L << i; // pzopt
   } // pzopt

   private float pzoptGetStock(CharacterStat stat) { // pzopt: dsStats, get's body before it
      // pzopt: statsNoBox. getOrDefault boxed the default into a new Float on every call (10 % of the sampled allocation
      // on the Louisville horde, from the player's line of sight); a plain get, and the default only for an absent key,
      // returns the same value (a key mapped to null still throws on the unboxing, as the stock call does).
      if (pzopt.Config.STATS_NO_BOX && pzopt.Overrides.enabled()) { // pzopt
         Float v = this.stats.get(stat); // pzopt
         return v != null || this.stats.containsKey(stat) ? v : stat.getDefaultValue(); // pzopt
      } // pzopt
      return this.stats.getOrDefault(stat, stat.getDefaultValue());
   }

   public boolean set(CharacterStat stat, float value) {
      float oldValue = this.get(stat);
      float newValue = stat.clamp(value);
      if (pzopt.Ds.STATS) this.pzoptStore(stat, newValue); else // pzopt: dsStats
      this.stats.put(stat, newValue);
      return newValue != oldValue;
   }

   private void pzoptStore(CharacterStat stat, float newValue) { // pzopt: the other half of the method above, which stays small enough to be inlined
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_STATS_SET) : 0L; // pzopt: devDsCost
         // pzopt: dsStats. A mod may read the stock map itself: Viewpoint 0.1.7 replaces get() and takes the value from the private field "stats"
         // through a VarHandle, so with the map left empty every stat read as its default (endless endurance, no hunger, no pain). The map gets each
         // change; a value it lacks was never changed from the default, which is what such a reader answers for a missing key.
         if (pzopt.Ds.statsOn()) { // pzopt
            boolean changed = Float.floatToRawIntBits(this.pzoptGet(stat)) != Float.floatToRawIntBits(newValue); // pzopt: from the array, get() may be the mod's
            this.pzoptPut(stat, newValue); // pzopt
            if (changed && !pzopt.Ds.KEEP) this.stats.put(stat, newValue); // pzopt
         } else this.stats.put(stat, newValue); // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_STATS_SET, t); // pzopt
         if (pzopt.Ds.KEEP) { // pzopt: both forms hold every value
            this.pzoptPut(stat, newValue); // pzopt
            this.stats.put(stat, newValue); // pzopt
         } // pzopt
   } // pzopt

   public boolean add(CharacterStat stat, float amount) {
      return this.set(stat, this.get(stat) + amount);
   }

   public boolean remove(CharacterStat stat, float amount) {
      return this.add(stat, -amount);
   }

   public boolean reset(CharacterStat stat) {
      return this.set(stat, stat.getDefaultValue());
   }

   public boolean isAtMinimum(CharacterStat stat) {
      return stat.isAtMinimum(this.get(stat));
   }

   public boolean isAtMaximum(CharacterStat stat) {
      return stat.isAtMaximum(this.get(stat));
   }

   public boolean isAboveMinimum(CharacterStat stat) {
      return !this.isAtMinimum(stat);
   }

   public void resetStats() {
      for (CharacterStat stat : CharacterStat.REGISTRY.values()) {
         this.reset(stat);
      }
   }

   @Override
   public String toString() {
      StringBuilder sb = new StringBuilder("Stats{\n");

      if (pzopt.Ds.STATS && !pzopt.Ds.KEEP) { // pzopt: dsStats, the set stats in their number's order (the map's order is by identity hash, another one each start)
         for (CharacterStat stat : CharacterStat.REGISTRY.values()) { // pzopt
            if (stat.pzoptIndex >= 64 || (this.pzoptSet & 1L << stat.pzoptIndex) != 0L) { // pzopt
               sb.append("  ").append(stat.getId()).append(" = ").append(this.pzoptGet(stat)).append("\n"); // pzopt
            } // pzopt
         } // pzopt
      } else // pzopt

      for (Entry<CharacterStat, Float> entry : this.stats.entrySet()) {
         sb.append("  ").append(entry.getKey().getId()).append(" = ").append(entry.getValue()).append("\n");
      }

      sb.append("}");
      return sb.toString();
   }

   public float getNicotineStress() {
      float nicotineStress = this.get(CharacterStat.STRESS) + this.get(CharacterStat.NICOTINE_WITHDRAWAL);
      return CharacterStat.STRESS.clamp(nicotineStress);
   }

   public int getNumVisibleZombies() {
      return this.numVisibleZombies;
   }

   public int getNumChasingZombies() {
      return this.lastNumChasingZombies;
   }

   public void setLastNumberChasingZombies(int chasingZombies) {
      this.lastNumChasingZombies = chasingZombies;
   }

   public int getNumVeryCloseZombies() {
      return this.lastVeryCloseZombies;
   }

   public float getLastEndurance() {
      return this.lastEndurance;
   }

   public void setLastEndurance(float endurance) {
      this.lastEndurance = endurance;
   }

   public float getEnduranceDangerWarning() {
      return 0.25F;
   }

   public float getEnduranceWarning() {
      return 0.5F;
   }

   public boolean isEnduranceRecharging() {
      return false;
   }

   public int getVisibleZombies() {
      return this.numVisibleZombies;
   }

   public void setNumVisibleZombies(int numVisibleZombies) {
      this.numVisibleZombies = numVisibleZombies;
   }

   public boolean isTripping() {
      return this.tripping;
   }

   public void setTripping(boolean tripping) {
      this.tripping = tripping;
   }

   public float getTrippingRotAngle() {
      return this.trippingRotAngle;
   }

   public void setTrippingRotAngle(float trippingRotAngle) {
      this.trippingRotAngle = trippingRotAngle;
   }

   public void addTrippingRotAngle(float value) {
      this.trippingRotAngle += value;
   }
}
