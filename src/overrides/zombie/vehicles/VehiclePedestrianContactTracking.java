package zombie.vehicles;

import java.util.HashSet;
import java.util.Set;
import zombie.GameTime;
import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder;
import zombie.debug.DebugType;
import zombie.util.Pool;
import zombie.util.lambda.Invokers.Params2.ICallback;
import zombie.util.list.PZArrayUtil;

public class VehiclePedestrianContactTracking {
   private final Set<IsoGameCharacter> hitsThisFrame = new HashSet<>();
   private final Set<IsoGameCharacter> hitsCausingDamage = new HashSet<>();
   private final Set<VehiclePedestrianContact> oldContacts = new HashSet<>();
   private final Set<VehiclePedestrianContact> persistentContacts = new HashSet<>();
   private float timeNow;
   private int numHitsThisFrame;
   private int numHitsCausingDamageThisFrame;
   private final float maxTimeOfContact = 3.5F;

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.vehicles.VehiclePedestrianContactTracking"); // pzopt
   }

   public void postUpdate(BaseVehicle vehicle, ICallback<BaseVehicle, VehiclePedestrianContactTracking> applyDamageCallback) {
      this.updateTimeNow();
      this.populateHitsCausingDamage(vehicle);
      this.moveHitsThisFrameToPersistentContacts();
      this.clearOldContacts();
      this.applyDamage(vehicle, applyDamageCallback);
   }

   private void updateTimeNow() {
      float timeDelta = GameTime.getInstance().getPhysicsSecondsSinceLastUpdate();
      this.timeNow += timeDelta;
   }

   private void applyDamage(BaseVehicle vehicle, ICallback<BaseVehicle, VehiclePedestrianContactTracking> applyDamageCallback) {
      if (applyDamageCallback != null) {
         applyDamageCallback.accept(vehicle, this);
      }

      this.numHitsCausingDamageThisFrame = this.hitsCausingDamage.size();
      this.hitsCausingDamage.clear();
   }

   private void populateHitsCausingDamage(BaseVehicle vehicle) {
      this.hitsCausingDamage.clear();

      for (IsoGameCharacter hitChar : this.hitsThisFrame) {
         if (!hitChar.causesDamageToVehicleWhenHit(vehicle)) {
            DebugType.VehicleHit.trace("Contact causes no damage: %s", hitChar);
         } else if (this.isPersistentContact(hitChar)) {
            DebugType.VehicleHit.trace("Contact is persistent. Being pushed. Causes no damage: %s", hitChar);
         } else {
            this.hitsCausingDamage.add(hitChar);
         }
      }

      if (!this.hitsCausingDamage.isEmpty()) {
         DebugType.VehicleHit.debugln("HitsCausingDamage: %d", this.hitsCausingDamage.size());
      }
   }

   public boolean isPersistentContact(IsoGameCharacter hitChar) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K18)) return this.pzoptContact(hitChar) != null; // pzopt: loops=K18, PZArrayUtil.contains(Collection) is the same walk: a set is no List
      return PZArrayUtil.contains(this.persistentContacts, hitChar, VehiclePedestrianContact::isCharacter);
   }

   private void moveHitsThisFrameToPersistentContacts() {
      for (IsoGameCharacter hitChar : this.hitsThisFrame) {
         VehiclePedestrianContact existingContact = pzopt.LoopAb.on(pzopt.LoopAb.I_K18) ? this.pzoptContact(hitChar) : PZArrayUtil.find(this.persistentContacts, hitChar, VehiclePedestrianContact::isCharacter); // pzopt: loops=K18
         if (existingContact != null) {
            existingContact.hitTime = this.getTimeNow();
         } else {
            VehiclePedestrianContact newContact = VehiclePedestrianContact.alloc();
            newContact.character = hitChar;
            newContact.hitTime = this.getTimeNow();
            this.persistentContacts.add(newContact);
         }
      }

      this.numHitsThisFrame = this.hitsThisFrame.size();
      this.hitsThisFrame.clear();
   }

   private float getTimeNow() {
      return this.timeNow;
   }

   private void clearOldContacts() {
      float timeNow = this.getTimeNow();

      for (VehiclePedestrianContact contact : this.persistentContacts) {
         float timeOfContact = contact.hitTime;
         float contactAge = timeNow - timeOfContact;
         if (contactAge > 3.5F) {
            this.oldContacts.add(contact);
         }
      }

      for (VehiclePedestrianContact contact : this.oldContacts) {
         this.persistentContacts.remove(contact);
         Pool.tryRelease(contact);
      }

      this.oldContacts.clear();
   }

   public void onCharacterHit(IsoGameCharacter hitChar) {
      this.hitsThisFrame.add(hitChar);
   }

   public Set<IsoGameCharacter> getHitsCausingDamage() {
      return this.hitsCausingDamage;
   }

   public void logVariables(AnimationPlayerRecorder animationRecorder) {
      animationRecorder.logVariable("contacts.hitsThisFrame", this.numHitsThisFrame);
      animationRecorder.logVariable("contacts.hitsCausingDamage", this.numHitsCausingDamageThisFrame);
      animationRecorder.logVariable("contacts.persistentContacts", this.persistentContacts.size());
   }

   /** pzopt: loops=K18, PZArrayUtil.find(Iterable, S, BiPredicate) over the set written out: the first contact of the character in the set's order, isCharacter called directly. */
   private VehiclePedestrianContact pzoptContact(IsoGameCharacter hitChar) {
      for (VehiclePedestrianContact contact : this.persistentContacts) { // pzopt: loops=K18
         if (contact.isCharacter(hitChar)) { // pzopt: loops=K18
            return contact; // pzopt: loops=K18
         } // pzopt: loops=K18
      } // pzopt: loops=K18
      return null; // pzopt: loops=K18
   }
}
