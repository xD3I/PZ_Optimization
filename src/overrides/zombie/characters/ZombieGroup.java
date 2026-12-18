package zombie.characters;

import java.util.ArrayList;
import zombie.SandboxOptions;
import zombie.ai.ZombieGroupManager;
import zombie.core.random.Rand;
import zombie.iso.IsoUtils;

public final class ZombieGroup {
   static { // pzopt: override marker
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.ZombieGroup"); // pzopt: override marker
   } // pzopt: override marker

   private final ArrayList<IsoZombie> members = new ArrayList<>();
   public float lastSpreadOutTime;
   public float idealSizeFactor = 1.0F;
   int randomizer = Rand.Next(SandboxOptions.instance.zombieConfig.rallyGroupSizeVariance.getValue());
   boolean negativeValue = Rand.NextBool(2);

   public ZombieGroup reset() {
      this.members.clear();
      this.lastSpreadOutTime = -1.0F;
      this.idealSizeFactor = 1.0F;
      int random = Rand.Next(this.randomizer);
      if (Rand.NextBool(2)) {
         random *= -1;
      }

      this.idealSizeFactor += random / 100.0F;
      if (this.idealSizeFactor < 0.01F) {
         this.idealSizeFactor = 0.01F;
      }

      return this;
   }

   public void add(IsoZombie zombie) {
      if (!this.members.contains(zombie)) {
         if (zombie.group != null) {
            zombie.group.remove(zombie);
         }

         this.members.add(zombie);
         zombie.group = this;
      }
   }

   public void remove(IsoZombie zombie) {
      this.members.remove(zombie);
      zombie.group = null;
   }

   public IsoZombie getLeader() {
      return this.members.isEmpty() ? null : this.members.getFirst();
   }

   public boolean isEmpty() {
      return this.members.isEmpty();
   }

   public int size() {
      return this.members.size();
   }

   /** pzopt: loops=L14, update with the members moved up as it goes instead of one ArrayList.remove per leaver. */
   private void pzoptUpdate(float maxSq) { // pzopt: loops=L14
      ArrayList<IsoZombie> list = this.members; // pzopt: loops=L14
      ZombieGroupManager manager = ZombieGroupManager.instance; // pzopt: loops=L14
      int size = list.size(); // pzopt: loops=L14
      int kept = 0; // pzopt: loops=L14
      IsoZombie leader = null; // pzopt: loops=L14, the first one kept, as getFirst() is at that point of the stock walk
      for (int i = 0; i < size; i++) { // pzopt: loops=L14
         IsoZombie zombie = list.get(i); // pzopt: loops=L14
         float distSq = kept > 0 ? IsoUtils.DistanceToSquared(leader.getX(), leader.getY(), zombie.getX(), zombie.getY()) : 0.0F; // pzopt: loops=L14
         if (zombie.group != this || distSq > maxSq || !manager.shouldBeInGroup(zombie)) { // pzopt: loops=L14
            if (zombie.group == this) { // pzopt: loops=L14
               zombie.group = null; // pzopt: loops=L14
            } // pzopt: loops=L14
         } else { // pzopt: loops=L14
            if (kept == 0) leader = zombie; // pzopt: loops=L14
            if (kept != i) list.set(kept, zombie); // pzopt: loops=L14
            kept++; // pzopt: loops=L14
         } // pzopt: loops=L14
      } // pzopt: loops=L14
      for (int i = size - 1; i >= kept; i--) { // pzopt: loops=L14
         list.remove(i); // pzopt: loops=L14, from the end: no element moves
      } // pzopt: loops=L14
   } // pzopt: loops=L14

   /** pzopt: devLoopCheck, loops=L14: who the game's walk would keep (on a copy; no zombie is changed). */
   private ArrayList<IsoZombie> pzoptStockMembers(int rallyDist) { // pzopt: loops=L14
      ArrayList<IsoZombie> list = new ArrayList<>(this.members); // pzopt: loops=L14
      for (int i = 0; i < list.size(); i++) { // pzopt: loops=L14
         IsoZombie zombie = list.get(i); // pzopt: loops=L14
         float distSq = 0.0F; // pzopt: loops=L14
         if (i > 0) { // pzopt: loops=L14
            distSq = IsoUtils.DistanceToSquared(list.getFirst().getX(), list.getFirst().getY(), zombie.getX(), zombie.getY()); // pzopt: loops=L14
         } // pzopt: loops=L14
         if (zombie.group != this || distSq > rallyDist * rallyDist || !ZombieGroupManager.instance.shouldBeInGroup(zombie)) { // pzopt: loops=L14
            list.remove(i--); // pzopt: loops=L14
         } // pzopt: loops=L14
      } // pzopt: loops=L14
      return list; // pzopt: loops=L14
   } // pzopt: loops=L14

   public void update() {
      int rallyDist = SandboxOptions.instance.zombieConfig.rallyTravelDistance.getValue();
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L14)) { // pzopt: loops=L14
         ArrayList<IsoZombie> pzoptExpected = pzopt.LoopCheck.ON ? this.pzoptStockMembers(rallyDist) : null; // pzopt: devLoopCheck
         this.pzoptUpdate(rallyDist * rallyDist); // pzopt: loops=L14
         if (pzoptExpected != null) pzopt.LoopCheck.count(pzopt.LoopAb.I_L14, pzoptExpected.equals(this.members)); // pzopt: devLoopCheck
         return; // pzopt: loops=L14
      } // pzopt: loops=L14

      for (int i = 0; i < this.members.size(); i++) {
         IsoZombie zombie = this.members.get(i);
         float distSq = 0.0F;
         if (i > 0) {
            distSq = IsoUtils.DistanceToSquared(this.members.getFirst().getX(), this.members.getFirst().getY(), zombie.getX(), zombie.getY());
         }

         if (zombie.group != this || distSq > rallyDist * rallyDist || !ZombieGroupManager.instance.shouldBeInGroup(zombie)) {
            if (zombie.group == this) {
               zombie.group = null;
            }

            this.members.remove(i--);
         }
      }
   }
}
