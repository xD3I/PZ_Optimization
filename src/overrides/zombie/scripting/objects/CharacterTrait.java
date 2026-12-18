package zombie.scripting.objects;

import zombie.UsedFromLua;

@UsedFromLua
public class CharacterTrait {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.scripting.objects.CharacterTrait");
   }

   public static final CharacterTrait ADRENALINE_JUNKIE = registerBase("AdrenalineJunkie");
   public static final CharacterTrait AGORAPHOBIC = registerBase("Agoraphobic");
   public static final CharacterTrait ALL_THUMBS = registerBase("AllThumbs");
   public static final CharacterTrait ARTISAN = registerBase("Artisan");
   public static final CharacterTrait ASTHMATIC = registerBase("Asthmatic");
   public static final CharacterTrait ATHLETIC = registerBase("Athletic");
   public static final CharacterTrait AXEMAN = registerBase("Axeman");
   public static final CharacterTrait BASEBALL_PLAYER = registerBase("BaseballPlayer");
   public static final CharacterTrait BLACKSMITH = registerBase("Blacksmith");
   public static final CharacterTrait BLACKSMITH2 = registerBase("Blacksmith2");
   public static final CharacterTrait BRAVE = registerBase("Brave");
   public static final CharacterTrait BRAWLER = registerBase("Brawler");
   public static final CharacterTrait BURGLAR = registerBase("Burglar");
   public static final CharacterTrait CLAUSTROPHOBIC = registerBase("Claustrophobic");
   public static final CharacterTrait CLUMSY = registerBase("Clumsy");
   public static final CharacterTrait CONSPICUOUS = registerBase("Conspicuous");
   public static final CharacterTrait COOK = registerBase("Cook");
   public static final CharacterTrait COOK2 = registerBase("Cook2");
   public static final CharacterTrait COWARDLY = registerBase("Cowardly");
   public static final CharacterTrait CRAFTY = registerBase("Crafty");
   public static final CharacterTrait DEAF = registerBase("Deaf");
   public static final CharacterTrait DESENSITIZED = registerBase("Desensitized");
   public static final CharacterTrait DEXTROUS = registerBase("Dextrous");
   public static final CharacterTrait DISORGANIZED = registerBase("Disorganized");
   public static final CharacterTrait EAGLE_EYED = registerBase("EagleEyed");
   public static final CharacterTrait EMACIATED = registerBase("Emaciated");
   public static final CharacterTrait FAST_HEALER = registerBase("FastHealer");
   public static final CharacterTrait FAST_LEARNER = registerBase("FastLearner");
   public static final CharacterTrait FAST_READER = registerBase("FastReader");
   public static final CharacterTrait FEEBLE = registerBase("Feeble");
   public static final CharacterTrait FIRST_AID = registerBase("FirstAid");
   public static final CharacterTrait FISHING = registerBase("Fishing");
   public static final CharacterTrait FIT = registerBase("Fit");
   public static final CharacterTrait GARDENER = registerBase("Gardener");
   public static final CharacterTrait GRACEFUL = registerBase("Graceful");
   public static final CharacterTrait GYMNAST = registerBase("Gymnast");
   public static final CharacterTrait HANDY = registerBase("Handy");
   public static final CharacterTrait HARD_OF_HEARING = registerBase("HardOfHearing");
   public static final CharacterTrait HEARTY_APPETITE = registerBase("HeartyAppetite");
   public static final CharacterTrait HEMOPHOBIC = registerBase("Hemophobic");
   public static final CharacterTrait HERBALIST = registerBase("Herbalist");
   public static final CharacterTrait HERBALIST_PROF = registerBase("Herbalist_Prof");
   public static final CharacterTrait HIKER = registerBase("Hiker");
   public static final CharacterTrait HIGH_THIRST = registerBase("HighThirst");
   public static final CharacterTrait HUNTER = registerBase("Hunter");
   public static final CharacterTrait ILLITERATE = registerBase("Illiterate");
   public static final CharacterTrait INCONSPICUOUS = registerBase("Inconspicuous");
   public static final CharacterTrait INVENTIVE = registerBase("Inventive");
   public static final CharacterTrait INVENTIVE_PROF = registerBase("Inventive_prof");
   public static final CharacterTrait IRON_GUT = registerBase("IronGut");
   public static final CharacterTrait INSOMNIAC = registerBase("Insomniac");
   public static final CharacterTrait JOGGER = registerBase("Jogger");
   public static final CharacterTrait KEEN_HEARING = registerBase("KeenHearing");
   public static final CharacterTrait LIGHT_EATER = registerBase("LightEater");
   public static final CharacterTrait LOW_THIRST = registerBase("LowThirst");
   public static final CharacterTrait MARKSMAN = registerBase("Marksman");
   public static final CharacterTrait MASON = registerBase("Mason");
   public static final CharacterTrait MECHANICS = registerBase("Mechanics");
   public static final CharacterTrait MECHANICS2 = registerBase("Mechanics2");
   public static final CharacterTrait NEEDS_LESS_SLEEP = registerBase("NeedsLessSleep");
   public static final CharacterTrait NEEDS_MORE_SLEEP = registerBase("NeedsMoreSleep");
   public static final CharacterTrait NIGHT_OWL = registerBase("NightOwl");
   public static final CharacterTrait NIGHT_VISION = registerBase("NightVision");
   public static final CharacterTrait NUTRITIONIST = registerBase("Nutritionist");
   public static final CharacterTrait NUTRITIONIST2 = registerBase("Nutritionist2");
   public static final CharacterTrait OBESE = registerBase("Obese");
   public static final CharacterTrait ORGANIZED = registerBase("Organized");
   public static final CharacterTrait OUTDOORSMAN = registerBase("Outdoorsman");
   public static final CharacterTrait OUT_OF_SHAPE = registerBase("Out of Shape");
   public static final CharacterTrait OVERWEIGHT = registerBase("Overweight");
   public static final CharacterTrait PACIFIST = registerBase("Pacifist");
   public static final CharacterTrait PRONE_TO_ILLNESS = registerBase("ProneToIllness");
   public static final CharacterTrait RESILIENT = registerBase("Resilient");
   public static final CharacterTrait SCOUT = registerBase("FormerScout");
   public static final CharacterTrait SHORT_SIGHTED = registerBase("ShortSighted");
   public static final CharacterTrait SLOW_HEALER = registerBase("SlowHealer");
   public static final CharacterTrait SLOW_LEARNER = registerBase("SlowLearner");
   public static final CharacterTrait SLOW_READER = registerBase("SlowReader");
   public static final CharacterTrait SMOKER = registerBase("Smoker");
   public static final CharacterTrait SPEED_DEMON = registerBase("SpeedDemon");
   public static final CharacterTrait STOUT = registerBase("Stout");
   public static final CharacterTrait STRONG = registerBase("Strong");
   public static final CharacterTrait SUNDAY_DRIVER = registerBase("SundayDriver");
   public static final CharacterTrait TAILOR = registerBase("Tailor");
   public static final CharacterTrait TARGET_SHOOTER = registerBase("target_shooter");
   public static final CharacterTrait THICK_SKINNED = registerBase("ThickSkinned");
   public static final CharacterTrait THIN_SKINNED = registerBase("ThinSkinned");
   public static final CharacterTrait TINKERER = registerBase("tinkerer");
   public static final CharacterTrait UNDERWEIGHT = registerBase("Underweight");
   public static final CharacterTrait UNFIT = registerBase("Unfit");
   public static final CharacterTrait VERY_UNDERWEIGHT = registerBase("Very Underweight");
   public static final CharacterTrait WEAK = registerBase("Weak");
   public static final CharacterTrait WEAK_STOMACH = registerBase("WeakStomach");
   public static final CharacterTrait WEIGHT_GAIN = registerBase("WeightGain");
   public static final CharacterTrait WEIGHT_LOSS = registerBase("WeightLoss");
   public static final CharacterTrait WHITTLER = registerBase("Whittler");
   public static final CharacterTrait WILDERNESS_KNOWLEDGE = registerBase("WildernessKnowledge");

   public final int pzoptIndex; // pzopt: dsTraits, the trait's number (the order of construction)
   public static volatile int pzoptCount; // pzopt: dsTraits; no initializer, the constants above are made before one would run

   private static synchronized int pzoptNumber() { // pzopt: dsTraits, two threads that register at once must not get one number
      return pzoptCount++; // pzopt
   } // pzopt

   private CharacterTrait() { // pzopt: dsTraits
      this.pzoptIndex = pzoptNumber(); // pzopt
   } // pzopt

   public static CharacterTrait get(ResourceLocation id) {
      return (CharacterTrait)Registries.CHARACTER_TRAIT.get(id);
   }

   public String getName() {
      return Registries.CHARACTER_TRAIT.getLocation(this).getPath();
   }

   @Override
   public String toString() {
      return Registries.CHARACTER_TRAIT.getLocation(this).toString();
   }

   public static CharacterTrait register(String id) {
      return register(false, id);
   }

   private static CharacterTrait registerBase(String id) {
      return register(true, id);
   }

   private static CharacterTrait register(boolean allowDefaultNamespace, String id) {
      return (CharacterTrait)Registries.CHARACTER_TRAIT.register(RegistryReset.createLocation(id, allowDefaultNamespace), new CharacterTrait());
   }
}
