package zombie.characters.traits;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import zombie.GameWindow;
import zombie.UsedFromLua;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.scripting.objects.CharacterTrait;
import zombie.scripting.objects.Registries;
import zombie.scripting.objects.ResourceLocation;

@UsedFromLua
public final class CharacterTraits {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.traits.CharacterTraits");
   }

   private final Map<CharacterTrait, Boolean> traits = new LinkedHashMap<>();
   private volatile byte[] pzoptTraits; // pzopt: dsTraits, volatile: who sees null sees the filled map; by the trait's number: 0 not a key of the map, 1 false, 2 true; null once the map itself was handed out
   private CharacterTrait[] pzoptKeys; // pzopt: dsTraits, the map's keys in its order, one array shared by all characters made of the same registry
   private static CharacterTrait[] pzoptLastKeys; // pzopt: dsTraits
   private final List<CharacterTrait> knownTraits = new ArrayList<>();
   private static final float EmaciatedDamageDealtReductionModifier = 0.4F;
   private static final float VeryUnderweightDamageDealtReductionModifier = 0.6F;
   private static final float UnderweightDamageDealtReductionModifier = 0.8F;
   private static final float TraitDamageDealtReductionDefaultModifier = 1.0F;
   public static final int ObeseStrengthPenalty = 2;
   public static final int OverweightStrengthPenalty = 1;
   public static final int AllThumbsStrengthPenalty = 1;
   public static final int DextrousStrengthBonus = 1;
   public static final int BurglarStrengthBonus = 1;
   public static final int GymnastStrengthBonus = 1;
   private static final float AsthmaticEnduranceLossModifier = 1.2F;
   private static final float TraitEnduranceLossDefaultModifier = 1.0F;
   private static final float OutdoorsmanWeatherPenaltyModifier = 1.0F;
   private static final float TraitWeatherPenaltyDefaultModifier = 1.5F;
   public static final float ObeseClimbingPenalty = -25.0F;
   public static final float OverweightClimbingPenalty = -15.0F;
   public static final float ClumsyClimbingPenaltyDivisor = 2.0F;
   public static final float AwkwardGlovesClimbingPenaltyDivisor = 2.0F;
   public static final float RegularGlovesClimbingBonus = 4.0F;
   public static final float PerkClimbingBonusMultiplier = 2.0F;
   public static final float EnduranceClimbingPenaltyMultiplier = -5.0F;
   public static final float DrunkClimbingPenaltyMultiplier = -8.0F;
   public static final float HeavyLoadClimbingPenaltyMultiplier = -8.0F;
   public static final float PainClimbingPenaltyMultiplier = -5.0F;
   public static final float AllThumbsClimbingPenalty = -4.0F;
   public static final float DextrousClimbingBonus = 4.0F;
   public static final float BurglarClimbingBonus = 4.0F;
   public static final float GymnastClimbingBonus = 4.0F;
   public static final float HealthReductionMultiplierModerate = 1.2F;
   public static final float HealthReductionMultiplierSevere = 1.4F;
   public static final float BASE_DETECTION_RANGE = 3.5F;
   public static final float FATIGUE_THRESHOLD = 0.6F;
   public static final float FATIGUE_SCALE = 2.5F;
   public static final float HARD_OF_HEARING_RANGE_PENALTY = 1.0F;
   public static final float DEAF_DETECTION_RANGE = 2.0F;
   public static final float KEEN_HEARING_RANGE_BONUS = 3.0F;

   public CharacterTraits() {
      if (pzopt.Ds.TRAITS) { // pzopt: dsTraits
         CharacterTrait[] last = pzoptLastKeys; // pzopt
         CharacterTrait[] keys = last; // pzopt: copied on the first difference
         byte[] state = new byte[CharacterTrait.pzoptCount]; // pzopt
         int n = 0; // pzopt
         for (ResourceLocation key : Registries.CHARACTER_TRAIT.keys()) { // pzopt
            CharacterTrait trait = (CharacterTrait)Registries.CHARACTER_TRAIT.get(key); // pzopt
            if (trait.pzoptIndex >= state.length) { // pzopt: registered by another thread since the count was read
               state = java.util.Arrays.copyOf(state, trait.pzoptIndex + 1); // pzopt
            } // pzopt
            if (keys != last && n >= keys.length) { // pzopt
               keys = java.util.Arrays.copyOf(keys, state.length); // pzopt
            } // pzopt
            if (state[trait.pzoptIndex] != 0) { // pzopt: one trait under two names is one key
               continue; // pzopt
            } // pzopt
            state[trait.pzoptIndex] = 1; // pzopt
            if (keys == last && (last == null || n >= last.length || last[n] != trait)) { // pzopt
               keys = last == null ? new CharacterTrait[state.length] : java.util.Arrays.copyOf(last, state.length); // pzopt
            } // pzopt
            if (keys != last) { // pzopt
               keys[n] = trait; // pzopt
            } // pzopt
            n++; // pzopt
         } // pzopt
         if (keys == null || keys.length != n) { // pzopt
            keys = keys == null ? new CharacterTrait[0] : java.util.Arrays.copyOf(keys, n); // pzopt
         } // pzopt
         pzoptLastKeys = this.pzoptKeys = keys; // pzopt
         this.pzoptTraits = state; // pzopt
         if (!pzopt.Ds.KEEP) { // pzopt
            return; // pzopt
         } // pzopt
      } // pzopt
      for (ResourceLocation key : Registries.CHARACTER_TRAIT.keys()) {
         this.traits.put((CharacterTrait)Registries.CHARACTER_TRAIT.get(key), false);
      }
   }

   public boolean get(CharacterTrait characterTrait) {
      if (pzopt.Ds.TRAITS) return this.pzoptTrait(characterTrait); // pzopt: dsTraits
      return this.traits.get(characterTrait);
   }

   private boolean pzoptTrait(CharacterTrait characterTrait) { // pzopt: the other half of the method above, which stays small enough to be inlined
      byte[] state = this.pzoptTraits; // pzopt: dsTraits
      if (pzopt.Ds.TRAITS && state != null) { // pzopt
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_TRAITS) : 0L; // pzopt: devDsCost
         boolean v; // pzopt
         if (pzopt.Ds.traitsOn()) { // pzopt
            byte b = characterTrait != null && characterTrait.pzoptIndex < state.length ? state[characterTrait.pzoptIndex] : 0; // pzopt
            if (b == 0) { // pzopt
               throw new NullPointerException("trait not registered when the character was made: " + characterTrait); // pzopt: stock unboxes the map's null
            } // pzopt
            v = b == 2; // pzopt
         } else { // pzopt
            v = this.traits.get(characterTrait); // pzopt
         } // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_TRAITS, t); // pzopt
         if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_TRAITS, this.traits.get(characterTrait), v, "trait"); // pzopt
         return v; // pzopt
      } // pzopt
      return this.traits.get(characterTrait); // pzopt
   } // pzopt

   /** pzopt: dsTraits. The map as stock keeps it, for a caller that gets the object itself (and may write it): this character reads the map from here on. */
   private synchronized void pzoptEscape() { // pzopt: locked, getTraits() is a plain read in stock and may be asked by two threads
      byte[] state = this.pzoptTraits; // pzopt
      if (state == null) { // pzopt
         return; // pzopt
      } // pzopt
      if (!pzopt.Ds.KEEP) { // pzopt
         for (CharacterTrait trait : this.pzoptKeys) { // pzopt
            this.traits.put(trait, state[trait.pzoptIndex] == 2); // pzopt
         } // pzopt
      } // pzopt
      this.pzoptTraits = null; // pzopt
   } // pzopt

   public boolean set(CharacterTrait characterTrait, boolean value) {
      boolean oldValue = this.get(characterTrait);
      if (pzopt.Ds.TRAITS) this.pzoptSet(characterTrait, value); else // pzopt: dsTraits
      this.traits.put(characterTrait, value);
      if (value) {
         this.knownTraits.add(characterTrait);
      } else {
         this.knownTraits.remove(characterTrait);
      }

      return value != oldValue;
   }

   private synchronized void pzoptSet(CharacterTrait characterTrait, boolean value) { // pzopt: dsTraits, locked against pzoptEscape
      byte[] state = this.pzoptTraits; // pzopt
      if (state != null) { // pzopt
         state[characterTrait.pzoptIndex] = (byte)(value ? 2 : 1); // pzopt
      } // pzopt
      if (state == null || pzopt.Ds.KEEP) { // pzopt
         this.traits.put(characterTrait, value); // pzopt
      } // pzopt
   } // pzopt

   private synchronized void pzoptReset() { // pzopt: dsTraits
      byte[] state = this.pzoptTraits; // pzopt
      if (state != null) { // pzopt
         for (CharacterTrait trait : this.pzoptKeys) { // pzopt
            state[trait.pzoptIndex] = 1; // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   public void add(CharacterTrait characterTrait) {
      this.set(characterTrait, true);
   }

   public void remove(CharacterTrait characterTrait) {
      this.set(characterTrait, false);
   }

   public void load(ByteBuffer input) throws IOException {
      this.reset();
      int numberOfKnownTraits = input.getInt();

      for (int i = 0; i < numberOfKnownTraits; i++) {
         CharacterTrait characterTrait = CharacterTrait.get(ResourceLocation.of(GameWindow.ReadString(input)));
         this.add(characterTrait);
      }
   }

   public void save(ByteBuffer output) throws IOException {
      int numberOfKnownTraits = this.knownTraits.size();
      output.putInt(numberOfKnownTraits);

      for (CharacterTrait characterTrait : this.knownTraits) {
         GameWindow.WriteString(output, Registries.CHARACTER_TRAIT.getLocation(characterTrait).toString());
      }
   }

   public void write(ByteBufferWriter output) {
      int numberOfKnownTraits = this.knownTraits.size();
      output.putInt(numberOfKnownTraits);

      for (CharacterTrait characterTrait : this.knownTraits) {
         output.putUTF(Registries.CHARACTER_TRAIT.getLocation(characterTrait).toString());
      }
   }

   public void read(ByteBufferReader input) {
      this.reset();
      int numberOfKnownTraits = input.getInt();

      for (int i = 0; i < numberOfKnownTraits; i++) {
         CharacterTrait characterTrait = CharacterTrait.get(ResourceLocation.of(input.getUTF()));
         this.add(characterTrait);
      }
   }

   public Map<CharacterTrait, Boolean> getTraits() {
      if (pzopt.Ds.TRAITS) this.pzoptEscape(); // pzopt: dsTraits
      return this.traits;
   }

   public List<CharacterTrait> getKnownTraits() {
      return new ArrayList<>(this.knownTraits);
   }

   public float getTraitDamageDealtReductionModifier() {
      float damageReductionModifier = 1.0F;
      if (this.get(CharacterTrait.UNDERWEIGHT)) { // pzopt: dsTraits, through get
         damageReductionModifier *= 0.8F;
      }

      if (this.get(CharacterTrait.VERY_UNDERWEIGHT)) { // pzopt: dsTraits, through get
         damageReductionModifier *= 0.6F;
      }

      if (this.get(CharacterTrait.EMACIATED)) { // pzopt: dsTraits, through get
         damageReductionModifier *= 0.4F;
      }

      return damageReductionModifier;
   }

   public float getTraitEnduranceLossModifier() {
      return this.get(CharacterTrait.ASTHMATIC) ? 1.2F : 1.0F; // pzopt: dsTraits, through get
   }

   public float getTraitWeatherPenaltyModifier() {
      return this.get(CharacterTrait.OUTDOORSMAN) ? 1.0F : 1.5F; // pzopt: dsTraits, through get
   }

   private void reset() {
      this.knownTraits.clear();
      if (pzopt.Ds.TRAITS) this.pzoptReset(); // pzopt: dsTraits

      for (Entry<CharacterTrait, Boolean> entry : this.traits.entrySet()) {
         entry.setValue(false);
      }
   }
}
