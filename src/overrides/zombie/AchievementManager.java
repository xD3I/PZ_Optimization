package zombie;

import java.util.HashMap;
import zombie.statistics.Achievement;
import zombie.statistics.Statistic;

public final class AchievementManager {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.AchievementManager"); // pzopt
   }

   private final HashMap<String, Achievement> achievementHashMap = new HashMap<>();

   public static AchievementManager getInstance() {
      return AchievementManager.Holder.instance;
   }

   private AchievementManager() {
      Achievement achievement = new Achievement("Distance Walked", "Walked %.2f units.", 10.0F);
      this.achievementHashMap.put(achievement.getName(), achievement);
      achievement = new Achievement("Distance Ran", "Ran %.2f units.", 10.0F);
      this.achievementHashMap.put(achievement.getName(), achievement);
      achievement = new Achievement("Distance Driven", "Drove %.2f units.", 10.0F);
      this.achievementHashMap.put(achievement.getName(), achievement);
      achievement = new Achievement("Shots Fired", "%.0f shots fired.", 10.0F);
      this.achievementHashMap.put(achievement.getName(), achievement);
   }

   private final int pzoptCount = 4; // pzopt: loops=L56, the ones put in above; more: the game's walk

   public void checkAchievementsOnStatisticChange(Statistic statistic) {
      if (this.achievementHashMap.size() == this.pzoptCount && pzopt.LoopAb.on(pzopt.LoopAb.I_L56)) { // pzopt: loops=L56
         Achievement only = this.achievementHashMap.get(statistic.getName()); // pzopt: loops=L56
         if (only == null) { // pzopt: loops=L56
            return; // pzopt: loops=L56
         } // pzopt: loops=L56
         if (statistic.getName().equals(only.getName())) { // pzopt: loops=L56
            if (!only.isUnlocked() && statistic.getValue() >= only.getThreshold()) only.onAchieved(); // pzopt: loops=L56
            return; // pzopt: loops=L56
         } // pzopt: loops=L56
      } // pzopt: loops=L56
      for (Achievement achievement : this.achievementHashMap.values()) {
         if (statistic.getName().equals(achievement.getName()) && !achievement.isUnlocked() && statistic.getValue() >= achievement.getThreshold()) {
            achievement.onAchieved();
            return;
         }
      }
   }

   public void checkAchievementsOnStatisticLoad(Statistic statistic) {
      for (Achievement achievement : this.achievementHashMap.values()) {
         if (statistic.getName().equals(achievement.getName()) && !achievement.isUnlocked() && statistic.getValue() >= achievement.getThreshold()) {
            achievement.onAchieved();
            return;
         }
      }
   }

   public HashMap<String, Achievement> getAchievements() {
      return this.achievementHashMap;
   }

   public void reset() {
      for (Achievement achievement : this.achievementHashMap.values()) {
         achievement.reset();
      }
   }

   private static class Holder {
      private static final AchievementManager instance = new AchievementManager();
   }
}
