package zombie.characters;

import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.advancedanimation.LiveAnimNode;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent.AnimEventTime;
import zombie.core.skinnedmodel.animation.AnimationTrack;

public final class ThumpAnimations {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.ThumpAnimations"); // pzopt
   }

   public static final String EVENT_NAME = "ThumpFrame";
   private static final int MAX_THUMP_TIMES = 10;
   private static final float[] thumpTimes = new float[10];

   /** pzopt: loops=A8, the thump times of an animation node; its events are read from its file once and stay as they are. */
   private record PzoptThumps(zombie.core.skinnedmodel.advancedanimation.AnimNode node, java.util.List<AnimEvent> events, int size, float[] times) { // pzopt: loops=A8
   } // pzopt: loops=A8

   private static final PzoptThumps[] pzoptThumps = new PzoptThumps[64]; // pzopt: loops=A8

   private static float[] pzoptTimes(LiveAnimNode liveAnimNode) { // pzopt: loops=A8
      zombie.core.skinnedmodel.advancedanimation.AnimNode node = liveAnimNode.getSourceNode(); // pzopt: loops=A8
      int at = System.identityHashCode(node) * 0x9E3779B1 >>> 26; // pzopt: loops=A8
      PzoptThumps kept = pzoptThumps[at]; // pzopt: loops=A8
      if (kept == null || kept.node != node || kept.events != node.events || kept.size != node.events.size()) { // pzopt: loops=A8
         float[] times = new float[10]; // pzopt: loops=A8
         int count = pzoptThumpTimes(liveAnimNode, times); // pzopt: loops=A8
         pzoptThumps[at] = kept = new PzoptThumps(node, node.events, node.events.size(), java.util.Arrays.copyOf(times, count)); // pzopt: loops=A8
      } else if (pzopt.LoopCheck.ON) { // pzopt: loops=A8
         float[] times = new float[10]; // pzopt: loops=A8
         int count = pzoptThumpTimes(liveAnimNode, times); // pzopt: loops=A8
         pzopt.LoopCheck.count(pzopt.LoopAb.I_A8, java.util.Arrays.equals(kept.times, java.util.Arrays.copyOf(times, count))); // pzopt: loops=A8
      } // pzopt: loops=A8
      return kept.times; // pzopt: loops=A8
   } // pzopt: loops=A8

   public static LiveAnimNode getLiveAnimNode(IsoGameCharacter chr) {
      AnimLayer animLayer = chr.getAdvancedAnimator().getRootLayer();
      if (animLayer == null) {
         return null;
      }

      if (pzopt.LoopAb.on(pzopt.LoopAb.I_A8)) { // pzopt: loops=A8
         java.util.List<LiveAnimNode> nodes = animLayer.getLiveAnimNodes(); // pzopt: loops=A8
         for (int i = 0; i < nodes.size(); i++) { // pzopt: loops=A8
            LiveAnimNode liveAnimNode = nodes.get(i); // pzopt: loops=A8
            if (pzoptTimes(liveAnimNode).length > 0) return liveAnimNode; // pzopt: loops=A8
         } // pzopt: loops=A8
         return null; // pzopt: loops=A8
      } // pzopt: loops=A8

      for (LiveAnimNode liveAnimNode : animLayer.getLiveAnimNodes()) {
         for (AnimEvent event : liveAnimNode.getSourceNode().events) {
            if (event.eventName.equalsIgnoreCase("ThumpFrame")) {
               return liveAnimNode;
            }
         }
      }

      return null;
   }

   public static AnimationTrack getAnimationTrack(IsoGameCharacter chr) {
      LiveAnimNode liveAnimNode = getLiveAnimNode(chr);
      return liveAnimNode == null ? null : getAnimationTrack(liveAnimNode);
   }

   public static AnimationTrack getAnimationTrack(LiveAnimNode liveAnimNode) {
      for (int i = 0; i < liveAnimNode.getMainAnimationTracksCount(); i++) {
         AnimationTrack track = liveAnimNode.getMainAnimationTrackAt(i);
         if (track.isPlaying) {
            return track;
         }
      }

      return null;
   }

   public static float getDuration(IsoGameCharacter chr) {
      LiveAnimNode liveAnimNode = getLiveAnimNode(chr);
      if (liveAnimNode == null) {
         return -1.0F;
      }

      AnimationTrack track = getAnimationTrack(liveAnimNode);
      return track == null ? -1.0F : track.getDuration();
   }

   public static int getThumpTimes(LiveAnimNode liveAnimNode, float[] times) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_A8)) { // pzopt: loops=A8, the game's walk
         float[] kept = pzoptTimes(liveAnimNode); // pzopt: loops=A8, the game's walk
         System.arraycopy(kept, 0, times, 0, kept.length); // pzopt: loops=A8, the game's walk
         return kept.length; // pzopt: loops=A8, the game's walk
      } // pzopt: loops=A8, the game's walk
      return pzoptThumpTimes(liveAnimNode, times); // pzopt: loops=A8, the game's walk
   } // pzopt: loops=A8, the game's walk

   private static int pzoptThumpTimes(LiveAnimNode liveAnimNode, float[] times) { // pzopt: loops=A8, the game's walk
      int count = 0;

      for (AnimEvent event : liveAnimNode.getSourceNode().events) {
         if (event.eventName.equalsIgnoreCase("ThumpFrame")) {
            if (event.time == AnimEventTime.PERCENTAGE) {
               times[count++] = event.timePc;
            } else {
               times[count++] = event.time == AnimEventTime.START ? 0.0F : 1.0F;
            }
         }
      }

      return count;
   }

   public static int countThumpEventsBetween(IsoGameCharacter chr, float startTime, float endTime) {
      LiveAnimNode liveAnimNode = getLiveAnimNode(chr);
      if (liveAnimNode == null) {
         return 0;
      }

      AnimationTrack track = getAnimationTrack(liveAnimNode);
      if (track == null) {
         return 0;
      }

      int thumpTimesCount = getThumpTimes(liveAnimNode, thumpTimes);
      if (thumpTimesCount == 0) {
         return 0;
      }

      float duration = track.getDuration();
      int result = 0;

      for (int i = 0; i < thumpTimesCount; i++) {
         int s = (int)Math.floor((startTime - thumpTimes[i] * duration) / duration);
         int e = (int)Math.floor((endTime - thumpTimes[i] * duration) / duration);
         result += e - s;
      }

      return result;
   }
}
