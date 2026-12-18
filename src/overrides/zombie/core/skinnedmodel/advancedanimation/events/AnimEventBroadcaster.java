package zombie.core.skinnedmodel.advancedanimation.events;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;

public class AnimEventBroadcaster implements IAnimEventListener {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.advancedanimation.events.AnimEventBroadcaster");
   }

   private final Map<String, AnimEventListenerList> listeners = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

   public void addListener(String animEventName, IAnimEventListener listener) {
      AnimEventListenerList listenerList = this.getOrCreateListenerList(animEventName);
      listenerList.listeners.add(listener);
   }

   public void addListener(String animEventName, IAnimEventListenerNoTrack listener) {
      this.addListener(animEventName, AnimEventListenerWrapperNoTrack.wrapper(listener));
   }

   public void addListener(String animEventName, IAnimEventListenerNoTrackString listener) {
      this.addListener(animEventName, AnimEventListenerWrapperNoTrackString.wrapper(listener));
   }

   public void addListener(String animEventName, IAnimEventListenerBoolean listener) {
      this.addListener(animEventName, AnimEventListenerWrapperBoolean.wrapper(listener));
   }

   public void addListener(String animEventName, IAnimEventListenerString listener) {
      this.addListener(animEventName, AnimEventListenerWrapperString.wrapper(listener));
   }

   public void addListener(String animEventName, IAnimEventListenerNoParam listener) {
      this.addListener(animEventName, AnimEventListenerWrapperNoParam.wrapper(listener));
   }

   public void addListener(String animEventName, IAnimEventListenerFloat listener) {
      this.addListener(animEventName, AnimEventListenerWrapperFloat.wrapper(listener));
   }

   public <E extends Enum<E>> void addListener(String animEventName, IAnimEventListenerEnum<E> listener, E defaultValue) {
      this.addListener(animEventName, AnimEventListenerWrapperEnum.wrapper(listener, defaultValue));
   }

   public <E extends Enum<E>> void addListener(String animEventName, IAnimEventListenerNoTrackEnum<E> listener, E defaultValue) {
      this.addListener(animEventName, AnimEventListenerWrapperNoTrackEnum.wrapper(listener, defaultValue));
   }

   public void addListener(IAnimEventListenerSetVariableString listener) {
      this.addListener("SetVariable", AnimEventListenerSetVariableWrapperString.wrapper(listener));
   }

   private AnimEventListenerList getOrCreateListenerList(String animEventName) {
      AnimEventListenerList listenerList = this.getAnimEventListenerList(animEventName);
      if (listenerList == null) {
         listenerList = new AnimEventListenerList();
         this.listeners.put(animEventName, listenerList);
      }

      return listenerList;
   }

   private AnimEventListenerList getAnimEventListenerList(String animEventName) {
      return this.listeners.get(animEventName);
   }

   /** pzopt: dsAnimEvents, one answer, never changed: several threads may ask a state's broadcaster at once. */
   private record PzoptAnswer(String name, int size, AnimEventListenerList list) { // pzopt: list null = no listener; size = listeners.size() it holds for (lists are only ever added)
   } // pzopt

   private final PzoptAnswer[] pzoptAnswers = new PzoptAnswer[16]; // pzopt: dsAnimEvents, by the low bits of the name's hash

   private AnimEventListenerList pzoptList(String name) { // pzopt
      long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_ANIM_EVENTS) : 0L; // pzopt: devDsCost
      AnimEventListenerList list; // pzopt
      if (pzopt.Ds.animEventsOn() && name != null) { // pzopt
         int h = name.hashCode(); // pzopt
         int i = (h ^ h >>> 16) & 15; // pzopt
         PzoptAnswer known = this.pzoptAnswers[i]; // pzopt
         int size = this.listeners.size(); // pzopt
         if (known != null && known.name == name && known.size == size) { // pzopt
            list = known.list; // pzopt
         } else { // pzopt
            list = this.getAnimEventListenerList(name); // pzopt
            this.pzoptAnswers[i] = new PzoptAnswer(name, size, list); // pzopt
         } // pzopt
      } else { // pzopt
         list = this.getAnimEventListenerList(name); // pzopt
      } // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_ANIM_EVENTS, t); // pzopt
      if (pzopt.Ds.CHECK) pzopt.Ds.checkSame(pzopt.Ds.F_ANIM_EVENTS, this.getAnimEventListenerList(name), list, name); // pzopt
      return list; // pzopt
   } // pzopt

   public void animEvent(IsoGameCharacter owner, AnimLayer layer, AnimationTrack track, AnimEvent event) {
      if (!this.listeners.isEmpty()) {
         AnimEventListenerList listenerList = pzopt.Ds.ANIM_EVENTS ? this.pzoptList(event.eventName) : this.getAnimEventListenerList(event.eventName); // pzopt: dsAnimEvents
         if (listenerList != null) {
            List<IAnimEventListener> listeners = listenerList.listeners;

            for (int i = 0; i < listeners.size(); i++) {
               IAnimEventListener listener = listeners.get(i);
               listener.animEvent(owner, layer, track, event);
            }
         }
      }
   }
}
