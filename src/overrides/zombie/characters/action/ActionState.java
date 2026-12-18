package zombie.characters.action;

import java.io.File;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import org.w3c.dom.Element;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableEnumParser;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSource;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSource;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSourceContainer;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.util.PZForEeachElementXmlParseException;
import zombie.util.PZXmlUtil;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

public final class ActionState implements IAnimationVariableSourceContainer {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.action.ActionState");
   }

   private final String name;
   public final ArrayList<ActionTransition> transitions = new ArrayList<>();
   private String[] tags;
   private String[] childTags;
   public volatile Object[] pzoptLookups; // pzopt: dsSnapshot, the operands ActionContext snapshots for this state (null = not found out yet); written by the game thread, read by workers too
   public volatile int[] pzoptDuplicates; // pzopt: dsSnapshot, written before pzoptLookups
   public volatile boolean pzoptClean; // pzopt: dsSnapshot, safe and nothing to snapshot
   private volatile long[] pzoptTagMasks; // pzopt: dsActionTags, {tags, childTags} as bits of the tag registry, null = to be made
   private ActionGroup parentActionGroup;
   private boolean isGrapplerState;
   private final AnimationVariableSource stateVariables = new AnimationVariableSource();
   private static final Comparator<ActionTransition> transitionComparator = (lhs, rhs) -> rhs.conditionPriority != lhs.conditionPriority
      ? rhs.conditionPriority - lhs.conditionPriority
      : rhs.conditions.size() - lhs.conditions.size();

   public ActionState(String name) {
      this.name = name;
   }

   @Override
   public String toString() {
      StringBuilder result = new StringBuilder();
      result.append(this.getClass().getName()).append("\r\n");
      result.append("{").append("\r\n");
      result.append("\t").append("name:").append(this.name).append("\r\n");
      result.append("\t").append("transitions:").append("\r\n");
      result.append("\t{").append("\r\n");

      for (int itransition = 0; itransition < this.transitions.size(); itransition++) {
         result.append(this.transitions.get(itransition).toString("\t")).append(",").append("\r\n");
      }

      result.append("\t}").append("\r\n");
      result.append("\t").append("variables:").append("\r\n");
      result.append("\t{").append("\r\n");

      for (IAnimationVariableSlot slot : this.stateVariables.getGameVariables()) {
         result.append(slot.getKey()).append(":").append(slot.getValueString()).append(",").append("\r\n");
      }

      result.append("\t}").append("\r\n");
      result.append("}");
      return result.toString();
   }

   public final boolean canHaveSubStates() {
      return !PZArrayUtil.isNullOrEmpty(this.childTags);
   }

   public final boolean canBeSubstate() {
      return !PZArrayUtil.isNullOrEmpty(this.tags);
   }

   public final boolean canHaveSubState(ActionState child) {
      return canHaveSubState(this, child);
   }

   public boolean isGrapplerState() {
      return this.isGrapplerState;
   }

   public static boolean canHaveSubState(ActionState parent, ActionState child) {
      if (parent == child) {
         return false;
      }

      if (pzopt.Ds.ACTION_TAGS) { // pzopt: dsActionTags
         return pzoptOverlap(parent, child); // pzopt
      } // pzopt
      String[] parentTags = parent.childTags;
      String[] childTags = child.tags;
      return tagsOverlap(parentTags, childTags);
   }

   private static final ArrayList<String> pzoptTagNames = new ArrayList<>(); // pzopt: dsActionTags, the distinct tags (equalsIgnoreCase); bit 63 = there were more than 63
   private static boolean pzoptTooMany; // pzopt

   private static long pzoptMask(String[] tags) { // pzopt: dsActionTags, pzoptTagNames' monitor held
      long m = 0L; // pzopt
      for (int i = 0; tags != null && i < tags.length; i++) { // pzopt
         int k = 0; // pzopt
         while (k < pzoptTagNames.size() && !StringUtils.equalsIgnoreCase(pzoptTagNames.get(k), tags[i])) { // pzopt
            k++; // pzopt
         } // pzopt
         if (k == pzoptTagNames.size()) { // pzopt
            pzoptTagNames.add(tags[i]); // pzopt
         } // pzopt
         pzoptTooMany |= k > 62; // pzopt
         m |= 1L << Math.min(k, 63); // pzopt
      } // pzopt
      return m; // pzopt
   } // pzopt

   private long[] pzoptMasks() { // pzopt
      long[] m = this.pzoptTagMasks; // pzopt
      if (m == null) { // pzopt
         synchronized (pzoptTagNames) { // pzopt
            this.pzoptTagMasks = m = new long[] {pzoptMask(this.tags), pzoptMask(this.childTags)}; // pzopt
         } // pzopt
      } // pzopt
      return m; // pzopt
   } // pzopt

   private static boolean pzoptOverlap(ActionState parent, ActionState child) { // pzopt
      long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_ACTION_TAGS) : 0L; // pzopt: devDsCost
      boolean r; // pzopt
      if (pzopt.Ds.actionTagsOn()) { // pzopt
         long both = parent.pzoptMasks()[1] & child.pzoptMasks()[0]; // pzopt
         r = both != 0L && (both > 0L || tagsOverlap(parent.childTags, child.tags)); // pzopt: the last bit stands for every tag past 63
      } else { // pzopt
         r = tagsOverlap(parent.childTags, child.tags); // pzopt
      } // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_ACTION_TAGS, t); // pzopt
      if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_ACTION_TAGS, tagsOverlap(parent.childTags, child.tags), r, "tags overlap"); // pzopt
      return r; // pzopt
   } // pzopt

   public static boolean tagsOverlap(String[] parentTags, String[] childTags) {
      if (PZArrayUtil.isNullOrEmpty(parentTags)) {
         return false;
      }

      if (PZArrayUtil.isNullOrEmpty(childTags)) {
         return false;
      }

      boolean overlapped = false;

      for (int parentIdx = 0; parentIdx < parentTags.length; parentIdx++) {
         String parentTag = parentTags[parentIdx];

         for (int childIdx = 0; childIdx < childTags.length; childIdx++) {
            String childTag = childTags[childIdx];
            if (StringUtils.equalsIgnoreCase(parentTag, childTag)) {
               overlapped = true;
               break;
            }
         }
      }

      return overlapped;
   }

   public String getName() {
      return this.name;
   }

   public void load(String stateFolderPath) {
      File folder = new File(stateFolderPath).getAbsoluteFile();
      File[] listOfFiles = folder.listFiles((dir, name) -> name.toLowerCase().endsWith(".xml"));
      if (listOfFiles != null) {
         Collator collator = Collator.getInstance(Locale.ENGLISH);
         Arrays.sort(listOfFiles, (o1, o2) -> collator.compare(o1.getName(), o2.getName()));

         for (File file : listOfFiles) {
            this.parse(file);
         }

         this.sortTransitions();
      }
   }

   public void parse(File file) {
      ArrayList<ActionTransition> loadedTransitions = new ArrayList<>();
      ArrayList<String> tags = new ArrayList<>();
      ArrayList<String> childTags = new ArrayList<>();
      String filePath = file.getPath();

      try {
         Element root = PZXmlUtil.parseXml(filePath);
         if (root.getNodeName().equals("ActionState")) {
            this.parseActionState(root);
            return;
         }

         if (ActionTransition.parse(root, filePath, loadedTransitions)) {
            for (int i = 0; i < loadedTransitions.size(); i++) {
               if (loadedTransitions.get(i).transitionTo != null && loadedTransitions.get(i).transitionTo.equals(this.getName())) {
                  DebugType.ActionSystem
                     .warn(
                        "Canceled loading wrong transition from %s to %s in file %s",
                        new Object[]{this.getName(), loadedTransitions.get(i).transitionTo, file.getName()}
                     );
                  loadedTransitions.remove(i--);
               }
            }

            this.transitions.addAll(loadedTransitions);
            DebugType.ActionSystem.debugln("Loaded transitions from file: %s", new Object[]{file.getName()});
            return;
         }

         if (this.parseTags(root, tags, childTags)) {
            this.tags = (String[])PZArrayUtil.concat(this.tags, (String[])tags.toArray(new String[0]));
            this.childTags = (String[])PZArrayUtil.concat(this.childTags, (String[])childTags.toArray(new String[0]));
            synchronized (pzoptTagNames) { this.pzoptTagMasks = null; } // pzopt: dsActionTags, after the change: a mask being made from the old tags is dropped too
            DebugType.ActionSystem.debugln("Loaded tags from file: %s", new Object[]{filePath});
            return;
         }

         DebugType.ActionSystem.warn("Unrecognized xml file. It does not appear to be a transition nor a tag(s). %s", new Object[]{filePath});
      } catch (Exception e) {
         DebugType.ActionSystem.printException(e, "Error loading: " + filePath, LogSeverity.Error);
      }
   }

   private void parseActionState(Element root) {
      try {
         PZXmlUtil.forEachElement(root, child -> {
            String xmlTag = child.getNodeName();
            if ("isGrapplerState".equalsIgnoreCase(xmlTag)) {
               this.isGrapplerState = StringUtils.tryParseBoolean(child.getTextContent());
            }

            if ("variables".equalsIgnoreCase(xmlTag)) {
               this.parseStateVariables(child);
            }
         });
      } catch (PZForEeachElementXmlParseException e) {
         DebugType.ActionSystem.printException(e, "Exception thrown parsing ActionState.", LogSeverity.Error);
      }
   }

   private void parseStateVariables(Element root) {
      PZXmlUtil.forEachElement(
         root,
         child -> {
            String xmlTag = child.getNodeName();
            if ("var".equalsIgnoreCase(xmlTag)) {
               String varKey = child.getAttribute("key");
               if (StringUtils.isNullOrWhitespace(varKey)) {
                  DebugType.ActionSystem
                     .warn("Could not parse ActionState variable: %s. Missing 'key' attribute.", new Object[]{PZXmlUtil.elementToPrettyStringSafe(child)});
                  return;
               }

               String varType = child.getAttribute("type");
               String varValue = child.getTextContent();
               if (StringUtils.isNullOrWhitespace(varType) || "string".equalsIgnoreCase(varType)) {
                  this.stateVariables.setVariable(varKey, varValue);
               } else if ("bool".equalsIgnoreCase(varType)) {
                  this.stateVariables.setVariable(varKey, StringUtils.tryParseBoolean(varValue));
               } else if ("float".equalsIgnoreCase(varType)) {
                  this.stateVariables.setVariable(varKey, StringUtils.tryParseFloat(varValue));
               } else if ("Enum".equalsIgnoreCase(varType)) {
                  String enumType = child.getAttribute("enumType");
                  if (StringUtils.isNullOrWhitespace(enumType)) {
                     DebugType.ActionSystem
                        .warn(
                           "Could not parse ActionState variable: %s. Missing 'enumType' attribute.", new Object[]{PZXmlUtil.elementToPrettyStringSafe(child)}
                        );
                     return;
                  }

                  this.stateVariables.setVariableEnum(varKey, AnimationVariableEnumParser.tryParse(enumType, varValue));
               }
            }
         }
      );

      for (IAnimationVariableSlot slot : this.stateVariables.getGameVariables()) {
         slot.setReadOnly(true);
      }
   }

   private boolean parseTags(Element root, ArrayList<String> tags, ArrayList<String> childTags) {
      tags.clear();
      childTags.clear();
      if (root.getNodeName().equals("tags")) {
         PZXmlUtil.forEachElement(root, child -> {
            if (child.getNodeName().equals("tag")) {
               tags.add(child.getTextContent());
            }
         });
         return true;
      } else if (root.getNodeName().equals("childTags")) {
         PZXmlUtil.forEachElement(root, child -> {
            if (child.getNodeName().equals("tag")) {
               childTags.add(child.getTextContent());
            }
         });
         return true;
      } else {
         return false;
      }
   }

   public void sortTransitions() {
      this.transitions.sort(transitionComparator);
   }

   public void resetForReload() {
      this.transitions.clear();
      this.tags = null;
      this.childTags = null;
      synchronized (pzoptTagNames) { this.pzoptTagMasks = null; } // pzopt: dsActionTags, after the change: a mask being made from the old tags is dropped too
      this.pzoptLookups = null; // pzopt: dsSnapshot
      this.pzoptDuplicates = null; // pzopt: dsSnapshot
      this.pzoptClean = false; // pzopt: dsSnapshot
      this.stateVariables.removeAllVariables();
   }

   public void setParentActionGroup(ActionGroup parentActionGroup) {
      this.parentActionGroup = parentActionGroup;
   }

   public ActionGroup getParentActionGroup() {
      return this.parentActionGroup;
   }

   public IAnimationVariableSource getGameVariablesInternal() {
      return this.stateVariables;
   }

   public boolean hasStateVariables() {
      return !this.stateVariables.isEmpty();
   }
}
