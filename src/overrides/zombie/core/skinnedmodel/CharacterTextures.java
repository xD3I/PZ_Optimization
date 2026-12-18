package zombie.core.skinnedmodel;

import java.util.ArrayList;
import zombie.core.skinnedmodel.DeadBodyAtlas.BodyTexture;
import zombie.iso.IsoDirections;

public final class CharacterTextures {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.CharacterTextures"); // pzopt
   }

   final ArrayList<CharacterTextures.CTAnimSet> animSets = new ArrayList<>();

   CharacterTextures.CTAnimSet getAnimSet(String animSet) {
      for (int i = 0; i < this.animSets.size(); i++) {
         CharacterTextures.CTAnimSet ctAnimSet = this.animSets.get(i);
         if (ctAnimSet.name.equals(animSet)) {
            return ctAnimSet;
         }
      }

      return null;
   }

   BodyTexture getTexture(String animSet, String state, IsoDirections dir, int frame) {
      CharacterTextures.CTAnimSet ctAnimSet = this.getAnimSet(animSet);
      if (ctAnimSet == null) {
         return null;
      }

      CharacterTextures.CTState ctState = ctAnimSet.getState(state);
      if (ctState == null) {
         return null;
      }

      CharacterTextures.CTEntry ctEntry = ctState.getEntry(dir, frame);
      return ctEntry == null ? null : ctEntry.texture;
   }

   void addTexture(String animSet, String state, IsoDirections dir, int frame, BodyTexture texture) {
      CharacterTextures.CTAnimSet ctAnimSet = this.getAnimSet(animSet);
      if (ctAnimSet == null) {
         ctAnimSet = new CharacterTextures.CTAnimSet();
         ctAnimSet.name = animSet;
         this.animSets.add(ctAnimSet);
      }

      ctAnimSet.addEntry(state, dir, frame, texture);
   }

   void clear() {
      this.animSets.clear();
   }

   private static final class CTAnimSet {
      String name;
      final ArrayList<CharacterTextures.CTState> states = new ArrayList<>();

      CharacterTextures.CTState getState(String state) {
         for (int i = 0; i < this.states.size(); i++) {
            CharacterTextures.CTState ctState = this.states.get(i);
            if (ctState.name.equals(state)) {
               return ctState;
            }
         }

         return null;
      }

      void addEntry(String state, IsoDirections dir, int frame, BodyTexture texture) {
         CharacterTextures.CTState ctState = this.getState(state);
         if (ctState == null) {
            ctState = new CharacterTextures.CTState();
            ctState.name = state;
            this.states.add(ctState);
         }

         ctState.addEntry(dir, frame, texture);
      }
   }

   private static final class CTEntry {
      int frame;
      BodyTexture texture;
   }

   private static final class CTEntryList extends ArrayList<CharacterTextures.CTEntry> {
      int pzoptSeen; // pzopt: loops=L56
      CharacterTextures.CTEntry[] pzoptSlots = new CharacterTextures.CTEntry[0]; // pzopt: loops=L56

      /** pzopt: loops=L56, the first entry of every frame number below 256 at its number; entries are only ever added. */
      void pzoptSlots() { // pzopt: loops=L56
         CharacterTextures.CTEntry[] slots = new CharacterTextures.CTEntry[256]; // pzopt: loops=L56
         for (int i = this.size() - 1; i >= 0; i--) { // pzopt: loops=L56
            CharacterTextures.CTEntry entry = this.get(i); // pzopt: loops=L56
            if (entry.frame >= 0 && entry.frame < slots.length) slots[entry.frame] = entry; // pzopt: loops=L56
         } // pzopt: loops=L56
         this.pzoptSlots = slots; // pzopt: loops=L56
         this.pzoptSeen = this.size(); // pzopt: loops=L56
      } // pzopt: loops=L56
   }

   private static final class CTState {
      String name;
      final CharacterTextures.CTEntryList[] entries = new CharacterTextures.CTEntryList[IsoDirections.values().length];

      CTState() {
         for (int i = 0; i < this.entries.length; i++) {
            this.entries[i] = new CharacterTextures.CTEntryList();
         }
      }

      CharacterTextures.CTEntry getEntry(IsoDirections dir, int frame) {
         CharacterTextures.CTEntryList entries = this.entries[dir.ordinal()];
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_L56)) { // pzopt: loops=L56
            if (entries.size() != entries.pzoptSeen) entries.pzoptSlots(); // pzopt: loops=L56
            CharacterTextures.CTEntry[] slots = entries.pzoptSlots; // pzopt: loops=L56
            if (frame >= 0 && frame < slots.length) return slots[frame]; // pzopt: loops=L56
         } // pzopt: loops=L56

         for (int i = 0; i < entries.size(); i++) {
            CharacterTextures.CTEntry entry = entries.get(i);
            if (entry.frame == frame) {
               return entry;
            }
         }

         return null;
      }

      void addEntry(IsoDirections dir, int frame, BodyTexture texture) {
         CharacterTextures.CTEntryList entries = this.entries[dir.ordinal()];
         CharacterTextures.CTEntry entry = new CharacterTextures.CTEntry();
         entry.frame = frame;
         entry.texture = texture;
         entries.add(entry);
      }
   }
}
