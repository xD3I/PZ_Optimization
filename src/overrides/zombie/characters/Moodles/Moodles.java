package zombie.characters.Moodles;

import java.util.HashMap;
import java.util.Map;
import zombie.UsedFromLua;
import zombie.characters.IsoGameCharacter;
import zombie.characters.Moodles.Moodle.MoodleLevel;
import zombie.core.Translator;
import zombie.scripting.objects.MoodleType;
import zombie.scripting.objects.Registries;

@UsedFromLua
public class Moodles {
   public static final int NeutralMoodleType = 0;
   public static final int GoodMoodleType = 1;
   public static final int BadMoodleType = 2;
   private boolean moodlesStateChanged;
   private final Map<MoodleType, Moodle> moodles = new HashMap<>();
   private final Moodle[] pzoptAll; // pzopt: loops=K2, the map's values in its own order; the map is private and filled in the constructor only

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.Moodles.Moodles"); // pzopt
   }

   public Moodles(IsoGameCharacter parent) {
      for (MoodleType type : Registries.MOODLE_TYPE.values()) {
         this.moodles.put(type, new Moodle(type, parent));
      }
      this.pzoptAll = this.moodles.values().toArray(new Moodle[0]); // pzopt: loops=K2, a final field: published with the object
   }

   public int getGoodBadNeutral(MoodleType moodleType) {
      return this.GoodBadNeutral(moodleType);
   }

   public String getMoodleDisplayString(MoodleType moodleType) {
      return this.getDisplayName(moodleType, this.moodles.get(moodleType).getLevel());
   }

   public String getMoodleDescriptionString(MoodleType moodleType) {
      return this.getDescriptionText(this.moodles.get(moodleType).getMoodleType(), this.moodles.get(moodleType).getLevel());
   }

   public int getMoodleLevel(MoodleType moodleType) {
      return this.moodles.get(moodleType).getLevel();
   }

   public boolean isMaxMoodleLevel(MoodleType moodleType) {
      return this.moodles.get(moodleType).getLevel() == MoodleLevel.MaxMoodleLevel.ordinal();
   }

   public boolean UI_RefreshNeeded() {
      if (this.moodlesStateChanged) {
         this.moodlesStateChanged = false;
         return true;
      } else {
         return false;
      }
   }

   public void setMoodlesStateChanged(boolean refresh) {
      this.moodlesStateChanged = refresh;
   }

   public void Update() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K2)) { // pzopt: loops=K2, the values as an array: no HashMap iterator over its table per character per frame
         Moodle[] pzoptA = this.pzoptAll; // pzopt: loops=K2
         if (pzopt.LoopCheck.due(pzopt.LoopAb.I_K2)) pzopt.LoopCheck.count(pzopt.LoopAb.I_K2, pzoptSame(pzoptA)); // pzopt: devLoopCheck
         for (int pzoptI = 0; pzoptI < pzoptA.length; pzoptI++) { // pzopt: loops=K2
            if (pzoptA[pzoptI].Update()) { // pzopt: loops=K2
               this.moodlesStateChanged = true; // pzopt: loops=K2
            } // pzopt: loops=K2
         } // pzopt: loops=K2
         return; // pzopt: loops=K2
      } // pzopt: loops=K2
      for (Moodle moodle : this.moodles.values()) {
         if (moodle.Update()) {
            this.moodlesStateChanged = true;
         }
      }
   }

   private String getDisplayName(MoodleType moodleType, int level) {
      if (level > MoodleLevel.MaxMoodleLevel.ordinal()) {
         level = MoodleLevel.MaxMoodleLevel.ordinal();
      } else if (level == MoodleLevel.MinMoodleLevel.ordinal()) {
         return "Invalid Moodle Level";
      }

      String key = "Moodles_" + moodleType.getTranslationName() + "_lvl" + level;
      return Translator.getText(key);
   }

   private String getDescriptionText(MoodleType moodleType, int level) {
      if (level > MoodleLevel.MaxMoodleLevel.ordinal()) {
         level = MoodleLevel.MaxMoodleLevel.ordinal();
      } else if (level == MoodleLevel.MinMoodleLevel.ordinal()) {
         return "Invalid Moodle Level";
      }

      String key = "Moodles_" + moodleType.getTranslationName() + "_desc_lvl" + level;
      return Translator.getText(key);
   }

   private int GoodBadNeutral(MoodleType moodleType) {
      return moodleType == MoodleType.FOOD_EATEN ? 1 : 2;
   }

   /** pzopt: loops=K2 check, the array against the map's own iterator (identity and order). */
   private boolean pzoptSame(Moodle[] a) {
      return a.length == this.moodles.size() && pzopt.LoopCheck.iterated(java.util.Arrays.asList(a)) == pzopt.LoopCheck.iterated(this.moodles.values()); // pzopt: devLoopCheck
   }
}
