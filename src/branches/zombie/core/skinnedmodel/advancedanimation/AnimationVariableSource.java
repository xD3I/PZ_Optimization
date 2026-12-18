package zombie.core.skinnedmodel.advancedanimation;

import java.util.Iterator;
import java.util.NoSuchElementException;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

public class AnimationVariableSource implements IAnimationVariableMap, IAnimationVariableCallbackMap {
   private boolean isEmpty = true;
   private IAnimationVariableSlot[] cachedGameVariableSlots = new IAnimationVariableSlot[0];

   public IAnimationVariableSlot getVariable(AnimationVariableHandle handle) {
      if (handle == null) {
         return null;
      } else {
         int handleIdx = handle.getVariableIndex();
         if (handleIdx < 0) {
            return null;
         } else {
            return this.cachedGameVariableSlots != null && handleIdx < this.cachedGameVariableSlots.length ? this.cachedGameVariableSlots[handleIdx] : null;
         }
      }
   }

   public boolean isEmpty() {
      return this.isEmpty;
   }

   private IAnimationVariableSlot getOrCreateVariable(AnimationVariableHandle handle, AnimationVariableSource.AnimationVariableSlotGenerator creator) {
      IAnimationVariableSlot slot = this.getVariable(handle);
      if (slot == null) {
         slot = creator.Create(handle.getVariableName(), null);
         this.setVariable(slot);
      }

      return slot;
   }

   private IAnimationVariableSlot getOrCreateVariable(String key, AnimationVariableSource.AnimationVariableSlotGenerator creator) {
      AnimationVariableHandle handle = AnimationVariableHandle.alloc(key);
      if (handle == null) {
         return null;
      }

      IAnimationVariableSlot slot = this.getVariable(handle);
      if (slot == null) {
         slot = creator.Create(handle.getVariableName(), null);
         this.setVariable(slot);
      }

      return slot;
   }

   private <EnumType extends Enum<EnumType>> IAnimationVariableSlot getOrCreateVariable_Enum(String key, EnumType initialVal) {
      AnimationVariableHandle handle = AnimationVariableHandle.alloc(key);
      if (handle == null) {
         return null;
      }

      IAnimationVariableSlot slot = this.getVariable(handle);
      if (slot == null) {
         Class<EnumType> enumClass = (Class<EnumType>)initialVal.getClass();
         slot = new AnimationVariableSlotEnum(enumClass, key, initialVal, null);
         this.setVariable(slot);
      }

      return slot;
   }

   private IAnimationVariableSlot getOrCreateVariable_Bool(String key) {
      return this.getOrCreateVariable(key, AnimationVariableSlotBool::new);
   }

   private IAnimationVariableSlot getOrCreateVariable_String(String key) {
      return this.getOrCreateVariable(key, AnimationVariableSlotString::new);
   }

   private IAnimationVariableSlot getOrCreateVariable_Float(String key) {
      return this.getOrCreateVariable(key, AnimationVariableSlotFloat::new);
   }

   private IAnimationVariableSlot getOrCreateVariable_Bool(AnimationVariableHandle handle) {
      return this.getOrCreateVariable(handle, AnimationVariableSlotBool::new);
   }

   public void setVariable(IAnimationVariableSlot var) {
      AnimationVariableHandle handle = var.getHandle();
      int handleIdx = handle.getVariableIndex();
      if (handleIdx >= this.cachedGameVariableSlots.length) {
         IAnimationVariableSlot[] newArray = new IAnimationVariableSlot[handleIdx + 1];
         IAnimationVariableSlot[] oldArray = this.cachedGameVariableSlots;
         if (oldArray != null) {
            PZArrayUtil.arrayCopy(newArray, oldArray, 0, oldArray.length);
         }

         this.cachedGameVariableSlots = newArray;
      }

      this.cachedGameVariableSlots[handleIdx] = var;
      if (var != null) {
         this.isEmpty = false;
      } else if (this.isEmpty) {
         this.isEmpty = !this.getGameVariables().iterator().hasNext();
      }
   }

   public IAnimationVariableSlot setVariable(String key, String value) {
      IAnimationVariableSlot slot = this.getOrCreateVariable_String(key);
      slot.setValue(value);
      return slot;
   }

   public IAnimationVariableSlot setVariable(String key, boolean value) {
      IAnimationVariableSlot slot = this.getOrCreateVariable_Bool(key);
      slot.setValue(value);
      return slot;
   }

   public IAnimationVariableSlot setVariable(String key, float value) {
      IAnimationVariableSlot slot = this.getOrCreateVariable_Float(key);
      slot.setValue(value);
      return slot;
   }

   public IAnimationVariableSlot setVariable(AnimationVariableHandle handle, boolean value) {
      IAnimationVariableSlot slot = this.getOrCreateVariable_Bool(handle);
      slot.setValue(value);
      return slot;
   }

   public <EnumType extends Enum<EnumType>> IAnimationVariableSlot setVariableEnum(String key, EnumType value) {
      IAnimationVariableSlot slot = this.getOrCreateVariable_Enum(key, value);
      slot.setEnumValue(value);
      return slot;
   }

   public void clearVariable(String key) {
      IAnimationVariableSlot var = this.getVariable(key);
      if (var != null) {
         var.clear();
      }
   }

   public void clearVariables() {
      for (IAnimationVariableSlot var : this.getGameVariables()) {
         var.clear();
      }
   }

   public void removeAllVariables() {
      this.cachedGameVariableSlots = new IAnimationVariableSlot[0];
      this.isEmpty = true;
   }

   public Iterable<IAnimationVariableSlot> getGameVariables() {
      return () -> new Iterator<IAnimationVariableSlot>() {
         private int nextSlotIndex = -1;
         private IAnimationVariableSlot nextSlot = this.findNextSlot();

         @Override
         public boolean hasNext() {
            return this.nextSlot != null;
         }

         public IAnimationVariableSlot next() {
            if (!this.hasNext()) {
               throw new NoSuchElementException();
            }

            IAnimationVariableSlot currentSlot = this.nextSlot;
            this.nextSlot = this.findNextSlot();
            return currentSlot;
         }

         private IAnimationVariableSlot findNextSlot() {
            IAnimationVariableSlot nextSlot = null;

            while (this.nextSlotIndex + 1 < AnimationVariableSource.this.cachedGameVariableSlots.length) {
               IAnimationVariableSlot slot = AnimationVariableSource.this.cachedGameVariableSlots[++this.nextSlotIndex];
               if (slot != null) {
                  nextSlot = slot;
                  break;
               }
            }

            return nextSlot;
         }
      };
   }

   public boolean isVariable(String name, String val) {
      return StringUtils.equalsIgnoreCase(this.getVariableString(name), val);
   }

   public boolean containsVariable(String key) {
      return this.getVariable(key) != null;
   }

   public interface AnimationVariableSlotGenerator {
      IAnimationVariableSlot Create(String var1, IAnimationVariableSlotDescriptor var2);
   }

   /** pzopt: B395, the array is never null and a handle's number never negative (-1 is the unset one): one unsigned compare. */
   private IAnimationVariableSlot pzoptBr395p_getVariable(AnimationVariableHandle handle) { // pzopt
      if (handle == null) {
         return null;
      }
      IAnimationVariableSlot[] slots = this.cachedGameVariableSlots;
      int i = handle.getVariableIndex();
      return Integer.compareUnsigned(i, slots.length) < 0 ? slots[i] : null;
   }

}
