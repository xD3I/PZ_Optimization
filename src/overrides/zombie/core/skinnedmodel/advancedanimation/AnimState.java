package zombie.core.skinnedmodel.advancedanimation;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import zombie.ZomboidFileSystem;
import zombie.asset.AssetPath;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

public final class AnimState {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.advancedanimation.AnimState");
   }

   public String name = "";
   public final List<AnimNode> nodes = new ArrayList<>();
   public final List<AnimNode> abstractNodes = new ArrayList<>();
   public int defaultIndex;
   public AnimationSet set;

   public List<AnimNode> getAnimNodes(IAnimationVariableSource varSource, List<AnimNode> nodes) {
      nodes.clear();
      if (this.nodes.size() <= 0) {
         return nodes;
      }

      if (DebugOptions.instance.animation.animLayer.allowAnimNodeOverride.getValue()
         && varSource.getVariableBoolean("dbgForceAnim")
         && varSource.isVariable("dbgForceAnimStateName", this.name)) {
         String dbgForceAnimNodeName = varSource.getVariableString("dbgForceAnimNodeName");
         int anIdx = 0;

         for (int nodeCount = this.nodes.size(); anIdx < nodeCount; anIdx++) {
            AnimNode node = this.nodes.get(anIdx);
            if (StringUtils.equalsIgnoreCase(node.name, dbgForceAnimNodeName)) {
               nodes.add(node);
               break;
            }
         }

         return nodes;
      } else {
         if (pzopt.Ds.ANIM_NODES) { // pzopt: dsAnimNodes
            return this.pzoptPassing(varSource, nodes); // pzopt
         } // pzopt
         AnimNode bestNode = null;
         int i = 0;

         for (int nodeCount = this.nodes.size(); i < nodeCount; i++) {
            AnimNode node = this.nodes.get(i);
            if (bestNode != null && bestNode.compareSelectionConditions(node) > 0) {
               break;
            }

            if (node.checkConditions(varSource)) {
               bestNode = node;
               nodes.add(node);
            }
         }

         if (!nodes.isEmpty() && DebugOptions.instance.animation.animLayer.logNodeConditions.getValue()) {
            DebugType.Animation
               .debugln(
                  "%s Nodes passed: %s",
                  new Object[]{
                     this.set.name,
                     PZArrayUtil.arrayToString(nodes, nodex -> String.format("%s: %s", nodex.name, nodex.getConditionsString()), "{ ", " }", "; ")
                  }
               );
         }

         return nodes;
      }
   }

   private volatile AnimNode[] pzoptNodes; // pzopt: dsAnimNodes, this.nodes as an array, made again when the size differs

   /** pzopt: dsAnimNodes. The loop of getAnimNodes over an array; the log line as stock. */
   private List<AnimNode> pzoptPassing(IAnimationVariableSource varSource, List<AnimNode> nodes) { // pzopt
      AnimNode bestNode = null; // pzopt
      if (pzopt.Ds.animNodesOn()) { // pzopt
         AnimNode[] a = this.pzoptNodes; // pzopt
         if (a == null || a.length != this.nodes.size()) { // pzopt
            this.pzoptNodes = a = this.nodes.toArray(new AnimNode[0]); // pzopt
         } // pzopt
         if (pzopt.Ds.CHECK) for (int i = 0; i < a.length; i++) pzopt.Ds.checkSame(pzopt.Ds.F_ANIM_NODES, this.nodes.get(i), a[i], "node"); // pzopt
         for (AnimNode node : a) { // pzopt
            if (bestNode != null && bestNode.compareSelectionConditions(node) > 0) break; // pzopt
            if (node.checkConditions(varSource)) { // pzopt
               bestNode = node; // pzopt
               nodes.add(node); // pzopt
            } // pzopt
         } // pzopt
      } else { // pzopt
         for (int i = 0, nodeCount = this.nodes.size(); i < nodeCount; i++) { // pzopt
            AnimNode node = this.nodes.get(i); // pzopt
            if (bestNode != null && bestNode.compareSelectionConditions(node) > 0) break; // pzopt
            if (node.checkConditions(varSource)) { // pzopt
               bestNode = node; // pzopt
               nodes.add(node); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
      if (!nodes.isEmpty() && DebugOptions.instance.animation.animLayer.logNodeConditions.getValue()) { // pzopt
         DebugType.Animation.debugln("%s Nodes passed: %s", new Object[] {this.set.name, PZArrayUtil.arrayToString(nodes, n -> String.format("%s: %s", n.name, n.getConditionsString()), "{ ", " }", "; ")}); // pzopt
      } // pzopt
      return nodes; // pzopt
   } // pzopt

   public static AnimState Parse(String name, String statePath) {
      AnimState state = new AnimState();
      state.name = name;
      DebugType.Animation.debugln("Loading AnimState: %s", new Object[]{name});
      String[] listOfNodeFiles = ZomboidFileSystem.instance.resolveAllFiles(statePath, file -> file.getName().endsWith(".xml"), true);

      for (String nodeFileName : listOfNodeFiles) {
         File nodeFile = new File(nodeFileName);
         String nodeName = nodeFile.getName().split(".xml")[0].toLowerCase();
         DebugType.Animation.debugln("%s -> AnimNode: %s", new Object[]{name, nodeName});
         String absolutePath = ZomboidFileSystem.instance.resolveFileOrGUID(nodeFileName);
         AnimNodeAsset asset = (AnimNodeAsset)AnimNodeAssetManager.instance.load(new AssetPath(absolutePath));
         if (asset.isReady()) {
            AnimNode newNode = asset.animNode;
            newNode.parentState = state;
            state.addNode(newNode);
         }
      }

      return state;
   }

   public void addNode(AnimNode newNode) {
      if (newNode.isAbstract()) {
         this.abstractNodes.add(newNode);
      } else {
         int insertAt = this.nodes.size();

         for (int i = 0; i < this.nodes.size(); i++) {
            AnimNode node = this.nodes.get(i);
            if (newNode.compareSelectionConditions(node) > 0) {
               insertAt = i;
               break;
            }
         }

         this.nodes.add(insertAt, newNode);
      }
   }

   @Override
   public String toString() {
      return "AnimState{"
         + this.name
         + ", NodeCount:"
         + this.nodes.size()
         + ", AbstractNodeCount:"
         + this.abstractNodes.size()
         + ", DefaultIndex:"
         + this.defaultIndex
         + "}";
   }

   public static String getStateName(AnimState state) {
      return state != null ? state.name : null;
   }

   protected void clear() {
      this.nodes.clear();
      this.abstractNodes.clear();
      this.set = null;
   }
}
