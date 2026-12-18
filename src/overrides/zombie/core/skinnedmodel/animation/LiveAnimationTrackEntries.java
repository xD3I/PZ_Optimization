package zombie.core.skinnedmodel.animation;

import java.util.Arrays;
import java.util.List;
import zombie.debug.DebugType;
import zombie.util.Pool;

public class LiveAnimationTrackEntries {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.animation.LiveAnimationTrackEntries");
   }

   private int totalAnimBlendCount;
   private int pzoptLayers; // pzopt: dsTracks, the layers with a count or a total, as bits
   private final int animBlendIndexCacheSize = 32;
   private final LiveAnimationTrackEntry[] liveAnimTrackEntries = new LiveAnimationTrackEntry[32];
   private final int maxLayers = 16;
   private final int[] layerBlendCounts = new int[16];
   private final float[] layerWeightTotals = new float[16];

   public void clear() {
      if (pzopt.Ds.TRACKS) { // pzopt: dsTracks
         this.pzoptClear(); // pzopt
         return; // pzopt
      } // pzopt
      this.totalAnimBlendCount = 0;
      clear(this.liveAnimTrackEntries);
      Arrays.fill(this.layerBlendCounts, 0);
      Arrays.fill(this.layerWeightTotals, 0.0F);
   }

   private void pzoptClear() { // pzopt: the other half of the method above, which stays small enough to be inlined
      this.totalAnimBlendCount = 0; // pzopt
      long pzoptT = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_TRACKS) : 0L; // pzopt: devDsCost
      if (pzopt.Ds.tracksOn()) { // pzopt: dsTracks, the entries stand from 0 without a gap; only the layers they named have totals
         for (int i = 0; i < 32; i++) { // pzopt
            LiveAnimationTrackEntry e = this.liveAnimTrackEntries[i]; // pzopt
            if (e == null) break; // pzopt
            Pool.tryRelease(e); // pzopt
            this.liveAnimTrackEntries[i] = null; // pzopt
         } // pzopt
         for (int layers = this.pzoptLayers; layers != 0; layers &= layers - 1) { // pzopt
            int layer = Integer.numberOfTrailingZeros(layers); // pzopt
            this.layerBlendCounts[layer] = 0; // pzopt
            this.layerWeightTotals[layer] = 0.0F; // pzopt
         } // pzopt
         this.pzoptLayers = 0; // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_TRACKS, pzoptT); // pzopt
         if (pzopt.Ds.CHECK) { // pzopt
            boolean clean = true; // pzopt
            for (int i = 0; i < 32; i++) clean &= this.liveAnimTrackEntries[i] == null; // pzopt
            for (int i = 0; i < 16; i++) clean &= this.layerBlendCounts[i] == 0 && Float.floatToRawIntBits(this.layerWeightTotals[i]) == 0; // pzopt
            pzopt.Ds.check(pzopt.Ds.F_TRACKS, true, clean, "tracks cleared"); // pzopt
         } // pzopt
         return; // pzopt
      } // pzopt
      this.pzoptLayers = 0; // pzopt
      clear(this.liveAnimTrackEntries); // pzopt
      Arrays.fill(this.layerBlendCounts, 0); // pzopt
      Arrays.fill(this.layerWeightTotals, 0.0F); // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_TRACKS, pzoptT); // pzopt
   } // pzopt

   public void setTracks(List<AnimationTrack> tracks, float minimumValidAnimWeight, boolean normalizeFirstLayerTracks) {
      int tracksCount = tracks.size();
      this.clear();

      for (int trackIdx = 0; trackIdx < tracksCount; trackIdx++) {
         AnimationTrack track = tracks.get(trackIdx);
         float trackWeight = track.getBlendWeight();
         int trackLayer = track.getLayerIdx();
         int trackPriority = track.getPriority();
         if (trackLayer >= 0 && trackLayer < 16) {
            if (!(trackWeight < minimumValidAnimWeight) && (trackLayer <= 0 || !track.isFinished())) {
               int insertAt = -1;

               for (int i = 0; i < this.liveAnimTrackEntries.length; i++) {
                  LiveAnimationTrackEntry trackEntry = this.liveAnimTrackEntries[i];
                  if (trackEntry == null) {
                     insertAt = i;
                     break;
                  }

                  if (trackLayer <= trackEntry.getLayer()) {
                     if (trackLayer < trackEntry.getLayer()) {
                        insertAt = i;
                        break;
                     }

                     if (trackPriority <= trackEntry.getPriority()) {
                        if (trackPriority < trackEntry.getPriority()) {
                           insertAt = i;
                           break;
                        }

                        if (trackWeight < trackEntry.getBlendWeight()) {
                           insertAt = i;
                           break;
                        }
                     }
                  }
               }

               if (insertAt < 0) {
                  DebugType.General
                     .error(
                        "Buffer overflow. Insufficient anim blends in cache. More than %d animations are being blended at once. Will be truncated to %d.",
                        new Object[]{this.liveAnimTrackEntries.length, this.liveAnimTrackEntries.length}
                     );
               } else {
                  insertAt(this.liveAnimTrackEntries, track, insertAt);
               }
            }
         } else {
            DebugType.General.error("Layer index is out of range: %d. Range: 0 - %d", new Object[]{trackLayer, 15});
         }
      }

      for (int i = 0; i < this.liveAnimTrackEntries.length; i++) {
         LiveAnimationTrackEntry trackEntry = this.liveAnimTrackEntries[i];
         if (trackEntry == null) {
            break;
         }

         int layerIdx = trackEntry.getLayer();
         this.layerWeightTotals[layerIdx] = this.layerWeightTotals[layerIdx] + trackEntry.getBlendWeight();
         this.layerBlendCounts[layerIdx]++;
         this.pzoptLayers |= 1 << layerIdx; // pzopt: dsTracks
         this.totalAnimBlendCount++;
      }

      if (this.totalAnimBlendCount != 0) {
         if (normalizeFirstLayerTracks) {
            int layerIdx = 0;
            int layerNo = this.liveAnimTrackEntries[0].getLayer();
            int layerTrackCount = this.layerBlendCounts[0];
            float layerTotalWeight = this.layerWeightTotals[0];
            if (layerTotalWeight < 1.0F) {
               for (int i = 0; i < this.totalAnimBlendCount; i++) {
                  LiveAnimationTrackEntry trackEntry = this.liveAnimTrackEntries[i];
                  int layer = trackEntry.getLayer();
                  if (layer != layerNo) {
                     break;
                  }

                  if (layerTotalWeight > 0.0F) {
                     trackEntry.setBlendWeight(trackEntry.getBlendWeight() / layerTotalWeight);
                  } else {
                     trackEntry.setBlendWeight(1.0F / layerTrackCount);
                  }
               }
            }
         }
      }
   }

   private static void insertAt(LiveAnimationTrackEntry[] liveAnimTrackEntries, AnimationTrack track, int insertAt) {
      LiveAnimationTrackEntry newEntry = LiveAnimationTrackEntry.alloc(track);
      if (liveAnimTrackEntries[insertAt] == null) {
         liveAnimTrackEntries[insertAt] = newEntry;
      } else {
         LiveAnimationTrackEntry previousEntry = newEntry;

         for (int i = insertAt; i < liveAnimTrackEntries.length; i++) {
            LiveAnimationTrackEntry currentEntry = liveAnimTrackEntries[i];
            liveAnimTrackEntries[i] = previousEntry;
            previousEntry = currentEntry;
            if (previousEntry == null) {
               break;
            }
         }

         Pool.tryRelease(previousEntry);
      }
   }

   private static void clear(LiveAnimationTrackEntry[] array) {
      for (int i = 0; i < array.length; i++) {
         Pool.tryRelease(array[i]);
         array[i] = null;
      }
   }

   public int count() {
      return this.totalAnimBlendCount;
   }

   public LiveAnimationTrackEntry get(int trackIdx) {
      return this.liveAnimTrackEntries[trackIdx];
   }

   /** pzopt: B499, the entries lie without a gap: the first empty place ends the pass. */
   private static void pzoptBr499_clear(LiveAnimationTrackEntry[] array) {
      for (int i = 0; i < array.length; i++) {
         LiveAnimationTrackEntry e = array[i];
         if (e == null) {
            return;
         }
         Pool.tryRelease(e);
         array[i] = null;
      }
   }

   private static void pzoptBr499c_clear(LiveAnimationTrackEntry[] array) { // pzopt: check, nothing behind the first empty place
      boolean open = false, gap = false;
      for (int i = 0; i < array.length; i++) {
         open |= array[i] == null;
         gap |= open && array[i] != null;
      }
      pzopt.Br.check(499, false, gap);
      pzoptStock_clear(array);
   }

   private static void pzoptStock_clear(LiveAnimationTrackEntry[] array) { // pzopt
      throw new IllegalStateException();
   }

}
