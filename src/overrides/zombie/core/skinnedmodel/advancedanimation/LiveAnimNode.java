package zombie.core.skinnedmodel.advancedanimation;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3f;
import zombie.core.math.PZMath;
import zombie.core.random.Rand;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent.AnimEventTime;
import zombie.core.skinnedmodel.animation.AnimationMultiTrack;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.core.skinnedmodel.animation.BoneAxis;
import zombie.core.skinnedmodel.animation.IAnimListener;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.iso.Vector3;
import zombie.util.IPooledObject;
import zombie.util.Lambda;
import zombie.util.Pool;
import zombie.util.PooledObject;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;
import zombie.util.list.PZEmptyIterable;

public class LiveAnimNode extends PooledObject implements IAnimListener {
   private int id = -1;
   private static int globalIdGenerator = 1;

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.advancedanimation.LiveAnimNode"); // pzopt
   }
   private AnimNode sourceNode;
   private AnimLayer animLayer;
   private boolean active;
   private boolean wasActive;
   boolean transitioningOut;
   private float weight;
   private float rawWeight;
   private boolean isNew;
   public boolean isBlendField;
   public AnimationTrack runningRagdollTrack;
   private final LiveAnimNode.TransitionIn transitionIn = new LiveAnimNode.TransitionIn();
   private final List<AnimationTrack> animationTracks = new ArrayList<>();
   final List<AnimationTrack> ragdollTracks = new ArrayList<>();
   float nodeAnimTime;
   float prevNodeAnimTime;
   private boolean blendingIn;
   private boolean blendingOut;
   private AnimTransition transitionOut;
   private boolean tweeningInGrapple;
   private boolean tweeningInGrappleFinished;
   private final Vector3f grappleTweenStartPos = new Vector3f();
   private final ArrayList<LiveAnimNode.WhileAliveFlag> whileAliveFlags = new ArrayList<>();
   private static final Pool<LiveAnimNode> s_pool = new Pool<>(LiveAnimNode::new);
   private String cachedRandomAnim = "";

   protected LiveAnimNode() {
   }

   public static LiveAnimNode alloc(AnimLayer animLayer, AnimNode sourceNode) {
      synchronized (s_pool) {
         LiveAnimNode newNode = s_pool.alloc();
         newNode.reset();
         newNode.sourceNode = sourceNode;
         newNode.animLayer = animLayer;
         newNode.generateId();
         return newNode;
      }
   }

   private void reset() {
      this.decrementWhileAliveFlags();
      this.id = -1;
      this.sourceNode = null;
      this.animLayer = null;
      this.active = false;
      this.wasActive = false;
      this.transitioningOut = false;
      this.weight = 0.0F;
      this.rawWeight = 0.0F;
      this.isNew = true;
      this.isBlendField = false;
      this.transitionIn.reset();
      this.animationTracks.clear();
      this.ragdollTracks.clear();
      this.runningRagdollTrack = null;
      this.nodeAnimTime = 0.0F;
      this.prevNodeAnimTime = 0.0F;
      this.blendingIn = false;
      this.blendingOut = false;
      this.transitionOut = null;
      this.tweeningInGrapple = false;
      this.tweeningInGrappleFinished = false;
      Pool.tryRelease(this.whileAliveFlags);
      this.cachedRandomAnim = "";
   }

   @Override
   public void onReleased() {
      this.removeAllTracks();
      this.reset();
   }

   public String getName() {
      return this.sourceNode.name;
   }

   public int getId() {
      return this.id;
   }

   private void generateId() {
      this.id = globalIdGenerator++;
   }

   public boolean isBlendingIn() {
      return this.blendingIn;
   }

   public boolean isBlendingOut() {
      return this.blendingOut;
   }

   public boolean isTransitioningIn() {
      return this.transitionIn.active && this.transitionIn.track != null;
   }

   public void startTransitionIn(LiveAnimNode transitionFrom, AnimTransition transitionIn, AnimationTrack track) {
      this.startTransitionIn(transitionFrom.getSourceNode(), transitionIn, track);
   }

   public void startTransitionIn(AnimNode transitionFrom, AnimTransition transitionIn, AnimationTrack track) {
      if (this.transitionIn.track != null) {
         DebugType.Animation
            .debugln(
               "Removing existing TransitioningIn track: %s. Replaced by: %s", this.transitionIn.track.getName(), track != null ? track.getName() : "null"
            );
         this.stopTransitionIn();
      }

      this.transitionIn.active = track != null;
      this.transitionIn.transitionedFrom = transitionFrom.name;
      this.transitionIn.data = transitionIn;
      this.transitionIn.track = track;
      this.transitionIn.weight = 0.0F;
      this.transitionIn.rawWeight = 0.0F;
      this.transitionIn.blendingIn = true;
      this.transitionIn.blendingOut = false;
      this.transitionIn.time = 0.0F;
      if (this.transitionIn.track != null) {
         this.transitionIn.track.addListener(this);
      }

      this.setMainTracksPlaying(false);
   }

   public void stopTransitionIn() {
      this.removeTrack(this.transitionIn.track);
      this.transitionIn.reset();
   }

   private void removeTrack(AnimationTrack track) {
      AnimationMultiTrack rootTrack = this.animLayer.getAnimationTrack();
      if (rootTrack != null) {
         rootTrack.removeTrack(track);
      }
   }

   public void removeAllTracks() {
      AnimationMultiTrack multiTrack = this.animLayer.getAnimationTrack();
      if (multiTrack != null) {
         multiTrack.removeTracks(this.animationTracks);
         multiTrack.removeTracks(this.ragdollTracks);
         multiTrack.removeTrack(this.runningRagdollTrack);
         multiTrack.removeTrack(this.getTransitionInTrack());
      } else {
         IPooledObject.release(this.animationTracks);
         IPooledObject.release(this.ragdollTracks);
         Pool.tryRelease(this.runningRagdollTrack);
         Pool.tryRelease(this.getTransitionInTrack());
      }
   }

   public void setTransitionOut(AnimTransition transitionOut) {
      this.transitionOut = transitionOut;
   }

   public float getTrackTimeToVariable(float defaultTime) {
      if (this.animLayer == null) {
         return defaultTime;
      }

      IAnimationVariableSource variableSource = this.animLayer.getVariableSource();
      if (variableSource == null) {
         return defaultTime;
      }

      float animLength = this.getMaxDuration();
      float timeFraction = variableSource.getVariableFloat(this.getSourceNode().trackTimeToVariable, defaultTime / animLength);
      return animLength * timeFraction;
   }

   public void update(float timeDelta) {
      this.isNew = false;
      if (this.active != this.wasActive) {
         this.blendingIn = this.active;
         this.blendingOut = !this.active;
         if (this.transitionIn.active) {
            this.transitionIn.blendingIn = this.active;
            this.transitionIn.blendingOut = !this.active;
         }

         this.wasActive = this.active;
      }

      boolean wasMainAnimActive = this.isMainAnimActive();
      if (this.isTransitioningIn()) {
         this.updateTransitioningIn(timeDelta);
      }

      boolean mainAnimActive = this.isMainAnimActive();
      if (mainAnimActive) {
         if (this.blendingOut && this.sourceNode.stopAnimOnExit) {
            this.setMainTracksPlaying(false);
         } else {
            this.setMainTracksPlaying(true);
         }
      } else {
         this.setMainTracksPlaying(false);
      }

      if (mainAnimActive) {
         boolean mainAnimStarted = !wasMainAnimActive;
         if (mainAnimStarted && this.isLooped()) {
            float rewindAmount = this.getMainInitialRewindTime();
            if (pzopt.LoopAb.on(pzopt.LoopAb.I_K11)) { // pzopt: loops=K11, PZArrayUtil.forEach written out (count read once): no pooled Lambda.consumer, no boxed Float
               List<AnimationTrack> pzoptTracks = this.animationTracks; // pzopt: loops=K11
               for (int pzoptI = 0, pzoptN = pzoptTracks.size(); pzoptI < pzoptN; pzoptI++) { // pzopt: loops=K11
                  pzoptTracks.get(pzoptI).scaledRewind(rewindAmount); // pzopt: loops=K11, the value the box held
               } // pzopt: loops=K11
            } else // pzopt: loops=K11
            PZArrayUtil.forEach(this.animationTracks, Lambda.consumer(rewindAmount, AnimationTrack::scaledRewind));
         }

         if (this.blendingIn) {
            this.updateBlendingIn(timeDelta);
         } else if (this.blendingOut) {
            this.updateBlendingOut(timeDelta);
         }

         this.prevNodeAnimTime = this.nodeAnimTime;
         if (StringUtils.isNullOrEmpty(this.getSourceNode().trackTimeToVariable)) {
            this.nodeAnimTime += timeDelta;
         } else {
            this.nodeAnimTime = this.getTrackTimeToVariable(this.nodeAnimTime + timeDelta);
            if (this.prevNodeAnimTime < this.nodeAnimTime - timeDelta * 1.1F) {
               this.prevNodeAnimTime = this.nodeAnimTime;
            }
         }

         if (!this.transitionIn.active && this.transitionIn.track != null && this.transitionIn.track.getBlendWeight() <= 0.0F) {
            this.stopTransitionIn();
         }

         this.updateRagdollTracks();
      }
   }

   private void updateRagdollTracks() {
      if (!this.ragdollTracks.isEmpty()) {
         if (this.runningRagdollTrack == null) {
            AnimationTrack foundRagdollTrack = null;

            for (int i = 0; i < this.ragdollTracks.size(); i++) {
               AnimationTrack track = this.ragdollTracks.get(i);
               if (!(track.ragdollStartTime > this.nodeAnimTime)) {
                  if (foundRagdollTrack == null) {
                     foundRagdollTrack = track;
                  } else if (track.ragdollStartTime < foundRagdollTrack.ragdollStartTime) {
                     foundRagdollTrack = track;
                  }
               }
            }

            if (foundRagdollTrack != null) {
               this.runningRagdollTrack = foundRagdollTrack;
               this.runningRagdollTrack.setBlendFieldWeight(0.0F);
            }
         }

         if (this.runningRagdollTrack != null) {
            if (this.animationTracks.isEmpty()) {
               this.runningRagdollTrack.setBlendFieldWeight(1.0F);
            } else if (this.runningRagdollTrack.getBlendFieldWeight() != 1.0F) {
               AnimationTrack ragdollTrack = this.runningRagdollTrack;
               float timeDiff = this.nodeAnimTime - ragdollTrack.ragdollStartTime;
               float ragdollBlendInTime = this.sourceNode.blendTime;
               float newRagdollTrackWeight;
               if (timeDiff > 0.0F && timeDiff <= ragdollBlendInTime) {
                  newRagdollTrackWeight = timeDiff / ragdollBlendInTime;
               } else if (timeDiff > ragdollBlendInTime) {
                  newRagdollTrackWeight = 1.0F;
               } else {
                  newRagdollTrackWeight = 0.0F;
               }

               this.runningRagdollTrack.setBlendFieldWeight(PZMath.max(this.runningRagdollTrack.getBlendFieldWeight(), newRagdollTrackWeight));
            }
         }
      }
   }

   private void updateTransitioningIn(float timeDelta) {
      float speedDelta = this.transitionIn.track.getSpeedDelta();
      float transitionDuration = this.transitionIn.track.getDuration();
      this.transitionIn.time = this.transitionIn.track.getCurrentTimeValue();
      if (!(this.transitionIn.time >= transitionDuration) && !DebugOptions.instance.animation.disableAnimationBlends.getValue()) {
         if (!this.transitionIn.blendingOut) {
            boolean conditionsPass = AnimCondition.pass(this.animLayer.getVariableSource(), this.transitionIn.data.conditions);
            if (!conditionsPass) {
               this.transitionIn.blendingIn = false;
               this.transitionIn.blendingOut = true;
            }
         }

         float blendOutTime = this.getTransitionInBlendOutTime() * speedDelta;
         if (this.transitionIn.time >= transitionDuration - blendOutTime) {
            this.transitionIn.blendingIn = false;
            this.transitionIn.blendingOut = true;
         }

         if (this.transitionIn.blendingIn) {
            float blendTimeMax = this.getTransitionInBlendInTime() * speedDelta;
            float nextTime = this.incrementBlendTime(this.transitionIn.rawWeight, blendTimeMax, timeDelta * speedDelta);
            float rawWeight = PZMath.clamp(nextTime / blendTimeMax, 0.0F, 1.0F);
            this.transitionIn.rawWeight = rawWeight;
            this.transitionIn.weight = PZMath.lerpFunc_EaseOutInQuad(rawWeight);
            this.transitionIn.blendingIn = nextTime < blendTimeMax;
            this.transitionIn.active = nextTime < transitionDuration;
         }

         if (this.transitionIn.blendingOut) {
            float blendTimeMax = this.getTransitionInBlendOutTime() * speedDelta;
            float nextTime = this.incrementBlendTime(1.0F - this.transitionIn.rawWeight, blendTimeMax, timeDelta * speedDelta);
            float rawWeight = PZMath.clamp(1.0F - nextTime / blendTimeMax, 0.0F, 1.0F);
            this.transitionIn.rawWeight = rawWeight;
            this.transitionIn.weight = PZMath.lerpFunc_EaseOutInQuad(rawWeight);
            this.transitionIn.blendingOut = nextTime < blendTimeMax;
            this.transitionIn.active = this.transitionIn.blendingOut;
         }
      } else {
         this.stopTransitionIn();
      }
   }

   public void addMainTrack(AnimationTrack track) {
      if (!this.isLooped() && !this.sourceNode.stopAnimOnExit && this.sourceNode.earlyTransitionOut) {
         float blendOutTime = this.getBlendOutTime();
         if (blendOutTime > 0.0F && Float.isFinite(blendOutTime)) {
            track.earlyBlendOutTime = blendOutTime;
            track.triggerOnNonLoopedAnimFadeOutEvent = true;
         }
      }

      if (track.isRagdoll()) {
         this.ragdollTracks.add(track);
      } else {
         this.animationTracks.add(track);
      }
   }

   /** pzopt: B497 (conditions pass), the transition's state asked once and again only after its own step; the play flag told once. */
   private void pzoptBr497_update(float timeDelta) { // pzopt
      this.isNew = false;
      LiveAnimNode.TransitionIn in = this.transitionIn;
      if (this.active != this.wasActive) {
         this.blendingIn = this.active;
         this.blendingOut = !this.active;
         if (in.active) {
            in.blendingIn = this.active;
            in.blendingOut = !this.active;
         }
         this.wasActive = this.active;
      }
      boolean was = true, main = true;
      if (in.active && in.track != null) {
         was = in.blendingOut;
         this.updateTransitioningIn(timeDelta);
         main = this.isMainAnimActive();
      }
      this.setMainTracksPlaying(main && !(this.blendingOut && this.sourceNode.stopAnimOnExit));
      if (main) {
         this.pzoptBr497Main(timeDelta, was);
      }
   }

   private void pzoptBr497Main(float timeDelta, boolean was) { // pzopt
      if (!was && this.isLooped()) {
         float rewindAmount = this.getMainInitialRewindTime();
         for (int i = 0; i < this.animationTracks.size(); i++) {
            this.animationTracks.get(i).scaledRewind(rewindAmount);
         }
      }
      if (this.blendingIn) {
         this.updateBlendingIn(timeDelta);
      } else if (this.blendingOut) {
         this.updateBlendingOut(timeDelta);
      }
      float before = this.nodeAnimTime, next = before + timeDelta;
      this.prevNodeAnimTime = before;
      if (StringUtils.isNullOrEmpty(this.getSourceNode().trackTimeToVariable)) {
         this.nodeAnimTime = next;
      } else {
         this.nodeAnimTime = next = this.getTrackTimeToVariable(next);
         if (before < next - timeDelta * 1.1F) {
            this.prevNodeAnimTime = next;
         }
      }
      LiveAnimNode.TransitionIn in = this.transitionIn;
      if (!in.active && in.track != null && in.track.getBlendWeight() <= 0.0F) {
         this.stopTransitionIn();
      }
      if (!this.ragdollTracks.isEmpty()) {
         this.updateRagdollTracks();
      }
   }

   private int pzoptBr497Playing() { // pzopt: check
      int n = 0;
      for (int i = 0; i < this.animationTracks.size(); i++) {
         n = n * 31 + (this.animationTracks.get(i).isPlaying ? 2 : 1);
      }
      return n;
   }

   /** pzopt: check, the step twice from the same start, for a node whose step touches only itself: no transition, no ragdoll, no track time variable. */
   private void pzoptBr497c_update(float timeDelta) { // pzopt
      LiveAnimNode.TransitionIn in = this.transitionIn;
      if (in.active || in.track != null || !this.ragdollTracks.isEmpty() || this.runningRagdollTrack != null || !StringUtils.isNullOrEmpty(this.sourceNode.trackTimeToVariable)) {
         this.pzoptStock_update(timeDelta);
         return;
      }
      boolean n = this.isNew, w = this.wasActive, bi = this.blendingIn, bo = this.blendingOut;
      float t = this.nodeAnimTime, p = this.prevNodeAnimTime, we = this.weight, rw = this.rawWeight;
      this.pzoptStock_update(timeDelta);
      String stock = this.pzoptBr497State();
      this.isNew = n;
      this.wasActive = w;
      this.blendingIn = bi;
      this.blendingOut = bo;
      this.nodeAnimTime = t;
      this.prevNodeAnimTime = p;
      this.weight = we;
      this.rawWeight = rw;
      this.pzoptBr497_update(timeDelta);
      pzopt.Br.check(497, (Object)stock, (Object)this.pzoptBr497State());
   }

   private String pzoptBr497State() { // pzopt: check
      return this.isNew + " " + this.wasActive + " " + this.blendingIn + " " + this.blendingOut + " " + this.nodeAnimTime + " " + this.prevNodeAnimTime + " " + this.weight + " " + this.rawWeight + " "
         + this.pzoptBr497Playing();
   }

   private void pzoptStock_update(float timeDelta) { // pzopt
      throw new IllegalStateException();
   }

   private void setMainTracksPlaying(boolean arePlaying) {
      for (int i = 0; i < this.animationTracks.size(); i++) {
         AnimationTrack track = this.animationTracks.get(i);
         track.isPlaying = arePlaying;
      }

      if (this.runningRagdollTrack != null) {
         this.runningRagdollTrack.isPlaying = arePlaying;
      }
   }

   private void updateBlendingIn(float timeDelta) {
      float blendTimeMax = this.getBlendInTime();
      if (!(blendTimeMax <= 0.0F) && !DebugOptions.instance.animation.disableAnimationBlends.getValue()) {
         float nextTime = this.incrementBlendTime(this.rawWeight, blendTimeMax, timeDelta);
         float rawWeight = PZMath.clamp(nextTime / blendTimeMax, 0.0F, 1.0F);
         this.rawWeight = rawWeight;
         this.weight = PZMath.lerpFunc_EaseOutInQuad(rawWeight);
         this.blendingIn = nextTime < blendTimeMax;
      } else {
         this.stopBlendingIn();
      }
   }

   private void updateBlendingOut(float timeDelta) {
      float blendTimeMax = this.getBlendOutTime();
      if (!(blendTimeMax <= 0.0F) && !DebugOptions.instance.animation.disableAnimationBlends.getValue()) {
         float nextTime = this.incrementBlendTime(1.0F - this.rawWeight, blendTimeMax, timeDelta);
         float rawWeight = PZMath.clamp(1.0F - nextTime / blendTimeMax, 0.0F, 1.0F);
         this.rawWeight = rawWeight;
         this.weight = PZMath.lerpFunc_EaseOutInQuad(rawWeight);
         this.blendingOut = nextTime < blendTimeMax;
      } else {
         this.stopBlendingOut();
      }
   }

   private void stopBlendingOut() {
      this.setWeightsToZero();
      this.blendingOut = false;
   }

   private void stopBlendingIn() {
      this.setWeightsToFull();
      this.blendingIn = false;
   }

   public void setWeightsToZero() {
      this.weight = 0.0F;
      this.rawWeight = 0.0F;
   }

   public void setWeightsToFull() {
      this.weight = 1.0F;
      this.rawWeight = 1.0F;
   }

   private float incrementBlendTime(float initialWeight, float blendTimeMax, float timeDelta) {
      float prevTime = initialWeight * blendTimeMax;
      return prevTime + timeDelta;
   }

   public float getTransitionInBlendInTime() {
      return this.transitionIn.data != null && this.transitionIn.data.blendInTime != Float.POSITIVE_INFINITY ? this.transitionIn.data.blendInTime : 0.0F;
   }

   public float getMainInitialRewindTime() {
      float randomAdvanceTime = 0.0F;
      if (this.sourceNode.randomAdvanceFraction > 0.0F) {
         float advanceFrac = Rand.Next(0.0F, this.sourceNode.randomAdvanceFraction);
         randomAdvanceTime = advanceFrac * this.getMaxDuration();
      }

      if (this.transitionIn.data == null) {
         return 0.0F - randomAdvanceTime;
      }

      float blendInTime = this.getTransitionInBlendOutTime();
      float syncAdjustTime = this.transitionIn.data.syncAdjustTime;
      return this.transitionIn.track != null ? blendInTime - syncAdjustTime : blendInTime - syncAdjustTime - randomAdvanceTime;
   }

   private float getMaxDuration() {
      float maxDuration = 0.0F;
      int i = 0;

      for (int count = this.animationTracks.size(); i < count; i++) {
         AnimationTrack track = this.animationTracks.get(i);
         float duration = track.getDuration();
         maxDuration = PZMath.max(duration, maxDuration);
      }

      i = 0;

      for (int count = this.ragdollTracks.size(); i < count; i++) {
         AnimationTrack track = this.ragdollTracks.get(i);
         float duration = track.getDuration();
         maxDuration = PZMath.max(duration, maxDuration);
      }

      return maxDuration;
   }

   public float getTransitionInBlendOutTime() {
      return this.getBlendInTime();
   }

   public float getBlendInTime() {
      if (this.transitionIn.data == null) {
         return this.sourceNode.blendTime;
      }

      if (this.transitionIn.track != null && this.transitionIn.data.blendOutTime != Float.POSITIVE_INFINITY) {
         return this.transitionIn.data.blendOutTime;
      }

      if (this.transitionIn.track == null) {
         if (this.transitionIn.data.blendInTime != Float.POSITIVE_INFINITY) {
            return this.transitionIn.data.blendInTime;
         }

         if (this.transitionIn.data.blendOutTime != Float.POSITIVE_INFINITY) {
            return this.transitionIn.data.blendOutTime;
         }
      }

      return this.sourceNode.blendTime;
   }

   public float getBlendOutTime() {
      if (this.transitionOut == null) {
         return this.sourceNode.getBlendOutTime();
      }

      if (!StringUtils.isNullOrWhitespace(this.transitionOut.animName) && this.transitionOut.blendInTime != Float.POSITIVE_INFINITY) {
         return this.transitionOut.blendInTime;
      }

      if (StringUtils.isNullOrWhitespace(this.transitionOut.animName)) {
         if (this.transitionOut.blendOutTime != Float.POSITIVE_INFINITY) {
            return this.transitionOut.blendOutTime;
         }

         if (this.transitionOut.blendInTime != Float.POSITIVE_INFINITY) {
            return this.transitionOut.blendInTime;
         }
      }

      return this.sourceNode.getBlendOutTime();
   }

   @Override
   public void onAnimStarted(AnimationTrack track) {
      this.invokeAnimStartTimeEvent(track);
   }

   @Override
   public void onLoopedAnim(AnimationTrack track) {
      if (!this.transitioningOut) {
         this.invokeAnimEndTimeEvent(track);
      }
   }

   @Override
   public void onNonLoopedAnimFadeOut(AnimationTrack track) {
      if (DebugOptions.instance.animation.allowEarlyTransitionOut.getValue()) {
         this.invokeAnimEndTimeEvent(track);
         this.transitioningOut = true;
         this.decrementWhileAliveFlags();
      }
   }

   @Override
   public void onNonLoopedAnimFinished(AnimationTrack track) {
      if (!this.transitioningOut) {
         this.invokeAnimEndTimeEvent(track);
         this.decrementWhileAliveFlags();
      }
   }

   @Override
   public void onTrackDestroyed(AnimationTrack track) {
      this.animationTracks.remove(track);
      this.ragdollTracks.remove(track);
      if (this.runningRagdollTrack == track) {
         this.runningRagdollTrack = null;
      }

      if (this.transitionIn.track == track) {
         this.transitionIn.track = null;
         this.transitionIn.active = false;
         this.transitionIn.weight = 0.0F;
         this.setMainTracksPlaying(true);
      }
   }

   @Override
   public void onNoAnimConditionsPass() {
   }

   private void invokeAnimStartTimeEvent(AnimationTrack track) {
      this.invokeAnimTimeEvent(track, AnimEventTime.START);
   }

   private void invokeAnimEndTimeEvent(AnimationTrack track) {
      this.invokeAnimTimeEvent(track, AnimEventTime.END);
   }

   private void invokeAnimTimeEvent(AnimationTrack track, AnimEventTime eventTime) {
      if (this.sourceNode != null) {
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_K10) && this.getSourceNode().events instanceof java.util.ArrayList<AnimEvent> pzoptEvents) { // pzopt: loops=K10, the node's script events by index (read once like the for-each's list; no handler changes them)
            for (int pzoptI = 0; pzoptI < pzoptEvents.size(); pzoptI++) { // pzopt: loops=K10
               AnimEvent event = pzoptEvents.get(pzoptI); // pzopt: loops=K10
               if (event.time == eventTime) { // pzopt: loops=K10
                  this.animLayer.invokeAnimEvent(this, track, event); // pzopt: loops=K10
               } // pzopt: loops=K10
            } // pzopt: loops=K10
            return; // pzopt: loops=K10
         } // pzopt: loops=K10
         for (AnimEvent event : this.getSourceNode().events) {
            if (event.time == eventTime) {
               this.animLayer.invokeAnimEvent(this, track, event);
            }
         }
      }
   }

   public AnimNode getSourceNode() {
      return this.sourceNode;
   }

   public boolean isIdleAnimActive() {
      return this.active && this.sourceNode.isIdleAnim();
   }

   public boolean isActive() {
      return this.active;
   }

   public void setActive(boolean active) {
      if (this.active != active) {
         this.active = active;
      }
   }

   public boolean isLooped() {
      return this.sourceNode.isLooped;
   }

   public float getWeight() {
      return this.weight;
   }

   public float getTransitionInWeight() {
      return this.transitionIn.weight;
   }

   public boolean wasActivated() {
      return this.active != this.wasActive && this.active;
   }

   public boolean wasDeactivated() {
      return this.active != this.wasActive && this.wasActive;
   }

   public boolean isNew() {
      return this.isNew;
   }

   public int getPlayingTrackCount() {
      int playingTrackCount = 0;
      if (this.isMainAnimActive()) {
         playingTrackCount += this.animationTracks.size();
      }

      if (this.runningRagdollTrack != null) {
         playingTrackCount++;
      }

      if (this.isTransitioningIn()) {
         playingTrackCount++;
      }

      return playingTrackCount;
   }

   public AnimationTrack getPlayingTrackAt(int trackIdx) {
      if (trackIdx < 0) {
         throw new IndexOutOfBoundsException("TrackIdx is negative. Out of bounds: " + trackIdx);
      }

      int playingTrackCount = 0;
      if (this.isMainAnimActive()) {
         playingTrackCount += this.animationTracks.size();
         if (trackIdx < playingTrackCount) {
            return this.animationTracks.get(trackIdx);
         }
      }

      if (this.runningRagdollTrack != null) {
         if (trackIdx < ++playingTrackCount) {
            return this.runningRagdollTrack;
         }
      }

      if (this.isTransitioningIn()) {
         if (trackIdx < ++playingTrackCount) {
            return this.transitionIn.track;
         }
      }

      throw new IndexOutOfBoundsException("TrackIdx out of bounds 0 - " + playingTrackCount);
   }

   public boolean isMainAnimActive() {
      return !this.isTransitioningIn() || this.transitionIn.blendingOut;
   }

   public String getTransitionFrom() {
      return this.transitionIn.transitionedFrom;
   }

   public void setTransitionInBlendDelta(float blendDelta) {
      if (this.transitionIn.track != null) {
         this.transitionIn.track.setBlendWeight(blendDelta);
      }
   }

   public AnimationTrack getTransitionInTrack() {
      return this.transitionIn.track;
   }

   public int getTransitionLayerIdx() {
      return this.transitionIn.track != null ? this.transitionIn.track.getLayerIdx() : -1;
   }

   public int getTransitionTrackId() {
      return this.transitionIn.track != null ? this.transitionIn.track.getId() : -1;
   }

   public int getLayerIdx() {
      return this.animLayer.getDepth();
   }

   public int getPriority() {
      return this.sourceNode.getPriority();
   }

   public String getDeferredBoneName() {
      return this.sourceNode.getDeferredBoneName();
   }

   public BoneAxis getDeferredBoneAxis() {
      return this.sourceNode.getDeferredBoneAxis();
   }

   public List<AnimBoneWeight> getSubStateBoneWeights() {
      return this.sourceNode.subStateBoneWeights;
   }

   public AnimTransition findTransitionTo(IAnimationVariableSource varSource, AnimNode toNode) {
      return this.sourceNode.findTransitionTo(varSource, toNode);
   }

   public float getSpeedScale(IAnimationVariableSource varSource) {
      return this.sourceNode.getSpeedScale(varSource);
   }

   public boolean isGrappler() {
      return this.sourceNode.isGrappler();
   }

   public String getMatchingGrappledAnimNode() {
      return this.sourceNode.getMatchingGrappledAnimNode();
   }

   public GrappleOffsetBehaviour getGrapplerOffsetBehaviour() {
      return this.sourceNode.grapplerOffsetBehaviour;
   }

   public float getGrappleOffsetForward() {
      return this.sourceNode.grappleOffsetForward;
   }

   public float getGrappledOffsetYaw() {
      return this.sourceNode.grappleOffsetYaw;
   }

   public String getAnimName() {
      return !StringUtils.isNullOrWhitespace(this.cachedRandomAnim) ? this.cachedRandomAnim : this.sourceNode.animName;
   }

   public void selectRandomAnim() {
      this.cachedRandomAnim = this.sourceNode.getRandomAnim();
   }

   public boolean isTweeningInGrapple() {
      return this.tweeningInGrapple;
   }

   public void setTweeningInGrapple(boolean tweeningInGrapple) {
      this.tweeningInGrapple = tweeningInGrapple;
   }

   public boolean isTweeningInGrappleFinished() {
      return this.tweeningInGrappleFinished;
   }

   public void setTweeningInGrappleFinished(boolean tweeningInGrappleFinished) {
      this.tweeningInGrappleFinished = tweeningInGrappleFinished;
   }

   public Vector3f getGrappleTweenStartPos(Vector3f result) {
      result.set(this.grappleTweenStartPos);
      return result;
   }

   public void setGrappleTweenStartPos(Vector3f pos) {
      this.grappleTweenStartPos.set(pos);
   }

   public Vector3 getGrappleTweenStartPos(Vector3 result) {
      result.set(this.grappleTweenStartPos.x, this.grappleTweenStartPos.y, this.grappleTweenStartPos.z);
      return result;
   }

   public void setGrappleTweenStartPos(Vector3 pos) {
      this.grappleTweenStartPos.set(pos.x, pos.y, pos.z);
   }

   public float getGrappleTweenInTime() {
      return this.sourceNode.grappleTweenInTime;
   }

   public Iterable<AnimationTrack> getMainAnimationTracks() {
      return this.isMainAnimActive() ? this.animationTracks : PZEmptyIterable.getInstance();
   }

   public int getMainAnimationTracksCount() {
      return this.animationTracks.size();
   }

   public AnimationTrack getMainAnimationTrackAt(int idx) {
      return this.animationTracks.get(idx);
   }

   public boolean containsMainAnimationTrack(AnimationTrack track) {
      return this.animationTracks.contains(track);
   }

   public boolean hasMainAnimationTracks() {
      return !this.animationTracks.isEmpty();
   }

   public boolean incrementWhileAliveFlagOnce(AnimationVariableReference variableReference, boolean whileAliveFlagValue) {
      boolean alreadyExists = pzopt.LoopAb.on(pzopt.LoopAb.I_K12) ? this.pzoptHasFlag(variableReference) : PZArrayUtil.contains(this.whileAliveFlags, variableReference, (entry, reference) -> entry.variableReference == reference); // pzopt: loops=K12
      return alreadyExists ? false : this.whileAliveFlags.add(LiveAnimNode.WhileAliveFlag.alloc(variableReference, whileAliveFlagValue));
   }

   public ArrayList<LiveAnimNode.WhileAliveFlag> getWhileAliveFlags() {
      return this.whileAliveFlags;
   }

   private void decrementWhileAliveFlags() {
      if (this.animLayer != null) {
         this.animLayer.decrementWhileAliveFlags(this);
      }
   }

   public boolean getUseDeferredRotation() {
      return this.sourceNode.useDeferedRotation;
   }

   public boolean getUseDeferredMovement() {
      return this.sourceNode.useDeferredMovement;
   }

   public float getDeferredRotationScale() {
      return this.sourceNode.deferredRotationScale;
   }

   public void onTransferredToLayer(AnimLayer newParentLayer) {
      this.animLayer = newParentLayer;
      boolean useBoneMasks = this.animLayer.isSubLayer();

      for (int i = 0; i < this.animationTracks.size(); i++) {
         AnimationTrack track = this.animationTracks.get(i);
         track.setAnimLayer(this.animLayer);
         this.initTrackBoneWeights(track, useBoneMasks);
      }

      for (int i = 0; i < this.ragdollTracks.size(); i++) {
         AnimationTrack track = this.ragdollTracks.get(i);
         track.setAnimLayer(this.animLayer);
         this.initTrackBoneWeights(track, useBoneMasks);
      }
   }

   private void initTrackBoneWeights(AnimationTrack track, boolean useBoneMasks) {
      AnimNode node = this.getSourceNode();
      if (node != null) {
         SkinningData skinningData = this.getSkinningData();
         if (skinningData != null) {
            if (useBoneMasks) {
               track.setBoneWeights(node.subStateBoneWeights);
               track.initBoneWeights(skinningData);
            } else {
               track.setBoneWeights(null);
            }
         }
      }
   }

   private SkinningData getSkinningData() {
      return this.animLayer == null ? null : this.animLayer.getSkinningData();
   }

   private static class TransitionIn {
      private float time;
      private String transitionedFrom;
      private boolean active;
      private AnimationTrack track;
      private AnimTransition data;
      private float weight;
      private float rawWeight;
      private boolean blendingIn;
      private boolean blendingOut;

      private void reset() {
         this.time = 0.0F;
         this.transitionedFrom = null;
         this.active = false;
         this.track = null;
         this.data = null;
         this.weight = 0.0F;
         this.rawWeight = 0.0F;
         this.blendingIn = false;
         this.blendingOut = false;
      }
   }

   public static class WhileAliveFlag extends PooledObject {
      public AnimationVariableReference variableReference;
      public boolean whileAliveValue;
      private static final Pool<LiveAnimNode.WhileAliveFlag> s_pool = new Pool<>(LiveAnimNode.WhileAliveFlag::new);

      private WhileAliveFlag() {
      }

      @Override
      public void onReleased() {
         this.variableReference = null;
         this.whileAliveValue = false;
      }

      public static LiveAnimNode.WhileAliveFlag alloc(AnimationVariableReference variableReference, boolean whileAliveFlagValue) {
         LiveAnimNode.WhileAliveFlag newInstance = s_pool.alloc();
         newInstance.variableReference = variableReference;
         newInstance.whileAliveValue = whileAliveFlagValue;
         return newInstance;
      }
   }

   /** pzopt: loops=K12, PZArrayUtil.contains(List, S, BiPredicate) written out: the size read every step, the reference compared directly. */
   private boolean pzoptHasFlag(AnimationVariableReference variableReference) {
      ArrayList<LiveAnimNode.WhileAliveFlag> flags = this.whileAliveFlags; // pzopt: loops=K12
      for (int i = 0; i < flags.size(); i++) { // pzopt: loops=K12
         if (flags.get(i).variableReference == variableReference) { // pzopt: loops=K12
            return true; // pzopt: loops=K12
         } // pzopt: loops=K12
      } // pzopt: loops=K12
      return false; // pzopt: loops=K12
   }
}
