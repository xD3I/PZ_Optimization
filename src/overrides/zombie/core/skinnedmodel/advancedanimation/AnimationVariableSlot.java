package zombie.core.skinnedmodel.advancedanimation;

public abstract class AnimationVariableSlot implements IAnimationVariableSlot {
   private final String key;
   private final IAnimationVariableSlotDescriptor descriptor;

   protected AnimationVariableSlot(String key, IAnimationVariableSlotDescriptor descriptor) {
      this.key = pzopt.StringShare.SLOT_KEYS ? pzopt.StringShare.lowerTrim(key) : key.toLowerCase().trim(); // pzopt: ferriteSlotKeys (mc-ferrite): one shared String per key text instead of a copy per slot per character
      this.descriptor = descriptor;
   }

   public String getKey() {
      return this.key;
   }

   public String getDescription(IAnimationVariableSource owner) {
      return this.descriptor != null ? this.descriptor.getDescription(owner) : null;
   }
}
