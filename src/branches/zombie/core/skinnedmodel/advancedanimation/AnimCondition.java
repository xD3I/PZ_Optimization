package zombie.core.skinnedmodel.advancedanimation;

import javax.xml.bind.annotation.XmlElement;
import javax.xml.bind.annotation.XmlEnum;
import javax.xml.bind.annotation.XmlEnumValue;
import javax.xml.bind.annotation.XmlTransient;
import javax.xml.bind.annotation.XmlType;
import zombie.core.math.PZMath;
import zombie.debug.DebugType;
import zombie.util.StringUtils;

@XmlType(name = "AnimCondition")
public final class AnimCondition {
   @XmlElement(name = "m_Name")
   public String name = "";
   @XmlElement(name = "m_Type")
   public AnimCondition.Type type = AnimCondition.Type.STRING;
   @XmlElement(name = "m_Value")
   public String value = "";
   @XmlElement(name = "m_FloatValue")
   public float floatValue;
   @XmlElement(name = "m_BoolValue")
   public boolean boolValue;
   @XmlElement(name = "m_StringValue")
   public String stringValue = "";
   @XmlTransient
   AnimationVariableReference variableReference;

   public void parse(AnimNode fromNode, AnimNode toNode) {
      this.parseValue();
      this.variableReference = AnimationVariableReference.fromRawVariableName(this.name);
      if (this.isTypeString()) {
         if (this.stringValue.contains("$this")) {
            this.stringValue = this.stringValue.replaceAll("\\$this", fromNode.name);
         }

         if (this.stringValue.contains("$source")) {
            this.stringValue = this.stringValue.replaceAll("\\$source", fromNode.name);
         }

         if (this.stringValue.contains("$target")) {
            if (toNode != null) {
               this.stringValue = this.stringValue.replaceAll("\\$target", toNode.name);
            } else {
               DebugType.Animation
                  .error(
                     "$target not supported in conditions that have no toNode specified. Only allowed in AnimTransition. FromNode: %s, ToNode: %s",
                     new Object[]{fromNode, toNode}
                  );
            }
         }
      }
   }

   public void parseValue() {
      if (!this.value.isEmpty()) {
         AnimCondition.Type varType = this.type;
         switch (varType) {
            case STRING:
            case STRNEQ:
               this.stringValue = this.value;
               break;
            case BOOL:
               this.boolValue = StringUtils.tryParseBoolean(this.value);
               break;
            case EQU:
            case NEQ:
            case LESS:
            case GTR:
            case ABSLESS:
            case ABSGTR:
               this.floatValue = StringUtils.tryParseFloat(this.value);
            case OR:
         }
      }
   }

   @Override
   public String toString() {
      return String.format("AnimCondition{name:%s type:%s value:%s }", this.name, this.type.toString(), this.getValueString());
   }

   public String getConditionString() {
      return this.type == AnimCondition.Type.OR ? "OR" : String.format("( %s %s %s )", this.name, this.type.toString(), this.getValueString());
   }

   public String getValueString() {
      switch (this.type) {
         case STRING:
         case STRNEQ:
            return this.stringValue;
         case BOOL:
            return this.boolValue ? "true" : "false";
         case EQU:
         case NEQ:
         case LESS:
         case GTR:
         case ABSLESS:
         case ABSGTR:
            return String.valueOf(this.floatValue);
         case OR:
            return " -- OR -- ";
         default:
            throw new RuntimeException("Unexpected internal type:" + this.type);
      }
   }

   public boolean isTypeString() {
      return this.type == AnimCondition.Type.STRING || this.type == AnimCondition.Type.STRNEQ;
   }

   public boolean check(IAnimationVariableSource varSource) {
      AnimCondition.Type varType = this.type;
      if (varType == AnimCondition.Type.OR) {
         return false;
      }

      IAnimationVariableSlot variableSlot = this.variableReference.getVariable(varSource);
      if (variableSlot == null) {
         switch (varType) {
            case STRING:
               return StringUtils.equalsIgnoreCase(this.stringValue, "");
            case STRNEQ:
               return !StringUtils.equalsIgnoreCase(this.stringValue, "");
            case BOOL:
               return !this.boolValue;
            case EQU:
            case NEQ:
            case LESS:
            case GTR:
            case ABSLESS:
            case ABSGTR:
               DebugType.Animation.warnOnce("Variable \"%s\" not found in %s", new Object[]{this.variableReference, varSource});
               return false;
            case OR:
               return false;
         }
      }

      switch (varType) {
         case STRING:
            return StringUtils.equalsIgnoreCase(this.stringValue, variableSlot.getValueString());
         case STRNEQ:
            return !StringUtils.equalsIgnoreCase(this.stringValue, variableSlot.getValueString());
         case BOOL:
            return variableSlot.getValueBool() == this.boolValue;
         case EQU:
            return this.floatValue == variableSlot.getValueFloat();
         case NEQ:
            return this.floatValue != variableSlot.getValueFloat();
         case LESS:
            return variableSlot.getValueFloat() < this.floatValue;
         case GTR:
            return variableSlot.getValueFloat() > this.floatValue;
         case ABSLESS:
            return PZMath.abs(variableSlot.getValueFloat()) < this.floatValue;
         case ABSGTR:
            return PZMath.abs(variableSlot.getValueFloat()) > this.floatValue;
         case OR:
            return false;
         default:
            throw new RuntimeException("Unexpected internal type:" + this.type);
      }
   }

   public static boolean pass(IAnimationVariableSource varSource, AnimCondition[] conditions) {
      boolean valid = true;

      for (AnimCondition condition : conditions) {
         if (condition.type == AnimCondition.Type.OR) {
            if (valid) {
               break;
            }

            valid = true;
         } else {
            valid = valid && condition.check(varSource);
         }
      }

      return valid;
   }

   @XmlEnum
   @XmlType(name = "Type")
   public enum Type {
      @XmlEnumValue("STRING")
      STRING,
      @XmlEnumValue("STRNEQ")
      STRNEQ,
      @XmlEnumValue("BOOL")
      BOOL,
      @XmlEnumValue("EQU")
      EQU,
      @XmlEnumValue("NEQ")
      NEQ,
      @XmlEnumValue("LESS")
      LESS,
      @XmlEnumValue("GTR")
      GTR,
      @XmlEnumValue("ABSLESS")
      ABSLESS,
      @XmlEnumValue("ABSGTR")
      ABSGTR,
      @XmlEnumValue("OR")
      OR;
   }

   /** pzopt: B482 (conditions pass), the on / off conditions (most) by two compares, the others in their own method. */
   private boolean pzoptBr482p_check(IAnimationVariableSource varSource) { // pzopt
      if (this.type == AnimCondition.Type.BOOL) {
         IAnimationVariableSlot slot = this.variableReference.getVariable(varSource);
         return (slot != null && slot.getValueBool()) == this.boolValue;
      }
      return this.type != AnimCondition.Type.OR && this.pzoptBr482Other(varSource);
   }

   private boolean pzoptBr482Other(IAnimationVariableSource varSource) { // pzopt
      AnimCondition.Type t = this.type;
      IAnimationVariableSlot slot = this.variableReference.getVariable(varSource);
      if (t == AnimCondition.Type.STRING) {
         return StringUtils.equalsIgnoreCase(this.stringValue, slot == null ? "" : slot.getValueString());
      }
      if (t == AnimCondition.Type.STRNEQ) {
         return !StringUtils.equalsIgnoreCase(this.stringValue, slot == null ? "" : slot.getValueString());
      }
      if (slot == null) {
         return this.pzoptStock_check(varSource); // the warning
      }
      float v = slot.getValueFloat(), f = this.floatValue;
      if (t == AnimCondition.Type.GTR) {
         return v > f;
      }
      if (t == AnimCondition.Type.LESS) {
         return v < f;
      }
      if (t == AnimCondition.Type.EQU) {
         return f == v;
      }
      if (t == AnimCondition.Type.NEQ) {
         return f != v;
      }
      return t == AnimCondition.Type.ABSLESS ? PZMath.abs(v) < f : PZMath.abs(v) > f;
   }

   private boolean pzoptStock_check(IAnimationVariableSource varSource) { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B482, a group that failed is skipped to its OR without asking each condition twice. */
   private static boolean pzoptBr482p_pass(IAnimationVariableSource varSource, AnimCondition[] conditions) { // pzopt
      int n = conditions.length, i = 0;
      while (true) {
         while (true) {
            if (i == n) {
               return true;
            }
            AnimCondition c = conditions[i++];
            if (c.type == AnimCondition.Type.OR) {
               return true;
            }
            if (!c.check(varSource)) {
               break;
            }
         }
         do {
            if (i == n) {
               return false;
            }
         } while (conditions[i++].type != AnimCondition.Type.OR);
      }
   }

}
