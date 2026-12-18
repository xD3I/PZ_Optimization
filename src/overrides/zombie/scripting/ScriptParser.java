package zombie.scripting;

import java.util.ArrayList;
import zombie.util.StringUtils;

public final class ScriptParser {
   public static final String DEFAULT_INDENTATION = "    ";
   public static final String DEFAULT_EOL = "\n";
   private static final StringBuilder stringBuilder = new StringBuilder();

   static {
      pzopt.Overrides.onClassLoaded("zombie.scripting.ScriptParser");
   }

   public static int readBlock(String s, int start, ScriptParser.Block block) {
      if (pzopt.LoopAb.B237) return pzoptReadBlock(s, start, block); // pzopt: loops=B237

      int i;
      for (i = start; i < s.length(); i++) {
         if (s.charAt(i) == '{') {
            ScriptParser.Block child = new ScriptParser.Block();
            block.children.add(child);
            block.elements.add(child);
            String header = s.substring(start, i).trim();
            String[] ss = header.split("\\s+");
            child.type = ss[0];
            child.id = ss.length > 1 ? ss[1] : null;
            if (ScriptBucket.getCurrentScriptObject() != null) {
               child.uid = "UID:" + ScriptBucket.getCurrentScriptObject() + "@" + child.type + "@" + i;
            }

            i = readBlock(s, i + 1, child);
            start = i;
         } else {
            if (s.charAt(i) == '}') {
               return i + 1;
            }

            if (s.charAt(i) == ',') {
               ScriptParser.Value value = new ScriptParser.Value();
               value.string = s.substring(start, i);
               block.values.add(value);
               block.elements.add(value);
               start = i + 1;
            }
         }
      }

      return i;
   }

   /**
    * pzopt: loops=B237. readBlock with the character read once and the block header split by hand: header.split("\\s+")
    * compiles its pattern for every one of the ~38,000 blocks of a boot. The header is trimmed, so it starts and ends
    * with no \\s character (every one is <= ' '); the regex split's first two pieces are the text up to the first \\s
    * character and the run after the next \\s run, and an empty header gives the type "".
    */
   private static int pzoptReadBlock(String s, int start, ScriptParser.Block block) { // pzopt: loops=B237
      if (!pzopt.LoopAb.on(pzopt.LoopAb.I_B237)) return pzoptStockReadBlock(s, start, block); // pzopt: loops=B237, the other half of an alternation
      int i; // pzopt: loops=B237
      int n = s.length(); // pzopt: loops=B237
      for (i = start; i < n; i++) { // pzopt: loops=B237
         char c = s.charAt(i); // pzopt: loops=B237
         if (c == '{') { // pzopt: loops=B237
            ScriptParser.Block child = new ScriptParser.Block(); // pzopt: loops=B237
            block.children.add(child); // pzopt: loops=B237
            block.elements.add(child); // pzopt: loops=B237
            String header = s.substring(start, i).trim(); // pzopt: loops=B237
            pzoptHeader(child, header); // pzopt: loops=B237
            if (pzopt.LoopCheck.ON) pzoptCheckHeader(header, child); // pzopt: loops=B237
            if (ScriptBucket.getCurrentScriptObject() != null) { // pzopt: loops=B237
               child.uid = "UID:" + ScriptBucket.getCurrentScriptObject() + "@" + child.type + "@" + i; // pzopt: loops=B237
            } // pzopt: loops=B237
            i = pzoptReadBlock(s, i + 1, child); // pzopt: loops=B237
            start = i; // pzopt: loops=B237
         } else if (c == '}') { // pzopt: loops=B237
            return i + 1; // pzopt: loops=B237
         } else if (c == ',') { // pzopt: loops=B237
            ScriptParser.Value value = new ScriptParser.Value(); // pzopt: loops=B237
            value.string = s.substring(start, i); // pzopt: loops=B237
            block.values.add(value); // pzopt: loops=B237
            block.elements.add(value); // pzopt: loops=B237
            start = i + 1; // pzopt: loops=B237
         } // pzopt: loops=B237
      } // pzopt: loops=B237
      return i; // pzopt: loops=B237
   }

   /** pzopt: loops=B237, stock's loop for the other half of an alternation (its children are read the same way). */
   private static int pzoptStockReadBlock(String s, int start, ScriptParser.Block block) { // pzopt: loops=B237
      int i; // pzopt: loops=B237
      for (i = start; i < s.length(); i++) { // pzopt: loops=B237
         if (s.charAt(i) == '{') { // pzopt: loops=B237
            ScriptParser.Block child = new ScriptParser.Block(); // pzopt: loops=B237
            block.children.add(child); // pzopt: loops=B237
            block.elements.add(child); // pzopt: loops=B237
            String header = s.substring(start, i).trim(); // pzopt: loops=B237
            String[] ss = header.split("\\s+"); // pzopt: loops=B237
            child.type = ss[0]; // pzopt: loops=B237
            child.id = ss.length > 1 ? ss[1] : null; // pzopt: loops=B237
            if (ScriptBucket.getCurrentScriptObject() != null) { // pzopt: loops=B237
               child.uid = "UID:" + ScriptBucket.getCurrentScriptObject() + "@" + child.type + "@" + i; // pzopt: loops=B237
            } // pzopt: loops=B237
            i = pzoptStockReadBlock(s, i + 1, child); // pzopt: loops=B237
            start = i; // pzopt: loops=B237
         } else { // pzopt: loops=B237
            if (s.charAt(i) == '}') return i + 1; // pzopt: loops=B237
            if (s.charAt(i) == ',') { // pzopt: loops=B237
               ScriptParser.Value value = new ScriptParser.Value(); // pzopt: loops=B237
               value.string = s.substring(start, i); // pzopt: loops=B237
               block.values.add(value); // pzopt: loops=B237
               block.elements.add(value); // pzopt: loops=B237
               start = i + 1; // pzopt: loops=B237
            } // pzopt: loops=B237
         } // pzopt: loops=B237
      } // pzopt: loops=B237
      return i; // pzopt: loops=B237
   }

   /** pzopt: loops=B237, the type and id of a block from its trimmed header as header.split("\\s+") gives them. */
   static void pzoptHeader(ScriptParser.Block child, String header) { // pzopt: loops=B237
      int n = header.length(); // pzopt: loops=B237
      int a = 0; // pzopt: loops=B237
      while (a < n && !pzoptSpace(header.charAt(a))) a++; // pzopt: loops=B237
      child.type = a == n ? header : header.substring(0, a); // pzopt: loops=B237
      if (a == n) { // pzopt: loops=B237
         child.id = null; // pzopt: loops=B237
         return; // pzopt: loops=B237
      } // pzopt: loops=B237
      while (a < n && pzoptSpace(header.charAt(a))) a++; // pzopt: loops=B237
      int e = a; // pzopt: loops=B237
      while (e < n && !pzoptSpace(header.charAt(e))) e++; // pzopt: loops=B237
      child.id = header.substring(a, e); // pzopt: loops=B237
   }

   /** pzopt: loops=B237, the characters of the regex \\s: space, tab, line feed, vertical tab, form feed, carriage return. */
   private static boolean pzoptSpace(char c) { // pzopt: loops=B237
      return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r'; // pzopt: loops=B237
   }

   private static void pzoptCheckHeader(String header, ScriptParser.Block ours) { // pzopt: loops=B237, devLoopCheck: the regex split beside ours
      String[] ss = header.split("\\s+"); // pzopt: loops=B237
      String type = ss[0], id = ss.length > 1 ? ss[1] : null; // pzopt: loops=B237
      boolean same = type.equals(ours.type) && java.util.Objects.equals(id, ours.id); // pzopt: loops=B237
      pzopt.LoopCheck.count(pzopt.LoopAb.I_B237, same, () -> "block header '" + header + "': ours " + ours.type + " / " + ours.id + ", the game's " + type + " / " + id); // pzopt: loops=B237
   }

   public static ScriptParser.Block parse(String s) {
      ScriptParser.Block block = new ScriptParser.Block();
      readBlock(s, 0, block);
      return block;
   }

   public static String stripComments(String totalFile) {
      if (pzopt.Config.SCRIPT_PARSER_FAST && pzopt.Overrides.enabled()) {
         String fast = pzopt.ScriptText.stripComments(totalFile); // pzopt: linear pass; null = unbalanced, use the stock pass
         if (fast != null) {
            return fast;
         }
      }

      StringBuilder stringBuilder = new StringBuilder(totalFile.length()); // pzopt: bootParseAsync parses on two threads (stock: one static builder)
      stringBuilder.append(totalFile);
      int end = stringBuilder.lastIndexOf("*/");

      while (end != -1) {
         int start = stringBuilder.lastIndexOf("/*", end - 1);
         if (start == -1) {
            break;
         }

         int innerCommentEnd = stringBuilder.lastIndexOf("*/", end - 1);

         while (innerCommentEnd > start) {
            int innerCommentStart = start;
            start = stringBuilder.lastIndexOf("/*", start - 2);
            if (start == -1) {
               break;
            }

            innerCommentEnd = stringBuilder.lastIndexOf("*/", innerCommentStart - 2);
         }

         if (start == -1) {
            break;
         }

         stringBuilder.replace(start, end + 2, "");
         end = stringBuilder.lastIndexOf("*/", start);
      }

      totalFile = stringBuilder.toString();
      stringBuilder.setLength(0);
      stringBuilder.trimToSize();
      return totalFile;
   }

   public static ArrayList<String> parseTokens(String totalFile) {
      if (pzopt.Config.SCRIPT_PARSER_FAST && pzopt.Overrides.enabled()) {
         return pzopt.ScriptText.parseTokens(totalFile); // pzopt: index instead of re-substringing the remainder per block
      }

      ArrayList<String> tokens = new ArrayList<>();

      while (true) {
         int depth = 0;
         int nextindexOfOpen = 0;
         int nextindexOfClosed = 0;
         if (totalFile.indexOf("}", nextindexOfOpen + 1) == -1) {
            if (!totalFile.trim().isEmpty()) {
               tokens.add(totalFile.trim());
            }

            return tokens;
         }

         do {
            nextindexOfOpen = totalFile.indexOf("{", nextindexOfOpen + 1);
            nextindexOfClosed = totalFile.indexOf("}", nextindexOfClosed + 1);
            if ((nextindexOfClosed >= nextindexOfOpen || nextindexOfClosed == -1) && nextindexOfOpen != -1) {
               nextindexOfClosed = nextindexOfOpen;
               depth++;
            } else {
               nextindexOfOpen = nextindexOfClosed;
               depth--;
            }
         } while (depth > 0);

         tokens.add(totalFile.substring(0, nextindexOfOpen + 1).trim());
         totalFile = totalFile.substring(nextindexOfOpen + 1);
      }
   }

   public static class Block implements ScriptParser.BlockElement {
      public String type;
      public String id;
      public final ArrayList<ScriptParser.BlockElement> elements = new ArrayList<>();
      public final ArrayList<ScriptParser.Value> values = new ArrayList<>();
      public final ArrayList<ScriptParser.Block> children = new ArrayList<>();
      private String uid;
      public String comment;

      public String getUid() {
         return this.uid;
      }

      @Override
      public ScriptParser.Block asBlock() {
         return this;
      }

      @Override
      public ScriptParser.Value asValue() {
         return null;
      }

      public boolean isEmpty() {
         return this.elements.isEmpty();
      }

      @Override
      public void prettyPrint(int indent, StringBuilder sb) {
         this.prettyPrint(indent, sb, "\n", "    ");
      }

      @Override
      public void prettyPrint(int indent, StringBuilder sb, String eol) {
         this.prettyPrint(indent, sb, eol, "    ");
      }

      @Override
      public void prettyPrint(int indent, StringBuilder sb, String eol, String indentation) {
         sb.append(indentation.repeat(indent));
         if (!StringUtils.isNullOrWhitespace(this.comment)) {
            sb.append(this.comment);
            sb.append(eol);
            sb.append(indentation.repeat(indent));
         }

         sb.append(this.type);
         if (this.id != null) {
            sb.append(" ");
            sb.append(this.id);
         }

         sb.append(eol);
         sb.append(indentation.repeat(indent));
         sb.append('{');
         sb.append(eol);
         this.prettyPrintElements(indent + 1, sb, eol, indentation);
         sb.append(indentation.repeat(indent));
         sb.append('}');
         sb.append(eol);
      }

      public void prettyPrintElements(int indent, StringBuilder sb, String eol) {
         this.prettyPrintElements(indent, sb, eol, "    ");
      }

      public void prettyPrintElements(int indent, StringBuilder sb, String eol, String indentation) {
         ScriptParser.BlockElement prev = null;

         for (ScriptParser.BlockElement element : this.elements) {
            if (element.asBlock() != null && prev != null) {
               sb.append(eol);
            }

            if (element.asValue() != null && prev instanceof ScriptParser.Block) {
               sb.append(eol);
            }

            element.prettyPrint(indent, sb, eol, indentation);
            prev = element;
         }
      }

      public ScriptParser.Block addBlock(String type, String id) {
         ScriptParser.Block block = new ScriptParser.Block();
         block.type = type;
         block.id = id;
         this.elements.add(block);
         this.children.add(block);
         return block;
      }

      public ScriptParser.Block getBlock(String type, String id) {
         for (ScriptParser.Block block : this.children) {
            if (block.type.equals(type) && (block.id != null && block.id.equals(id) || block.id == null && id == null)) {
               return block;
            }
         }

         return null;
      }

      public ScriptParser.Value getValue(String key) {
         for (ScriptParser.Value value1 : this.values) {
            int p = value1.string.indexOf(61);
            if (p > 0 && value1.getKey().trim().equals(key)) {
               return value1;
            }
         }

         return null;
      }

      public void setValue(String key, String value) {
         ScriptParser.Value value1 = this.getValue(key);
         if (value1 == null) {
            this.addValue(key, value);
         } else {
            value1.string = key + " = " + value;
         }
      }

      public ScriptParser.Value addValue(String key, String value) {
         ScriptParser.Value value1 = new ScriptParser.Value();
         value1.string = key + " = " + value;
         this.elements.add(value1);
         this.values.add(value1);
         return value1;
      }

      public void moveValueAfter(String keyMove, String keyAfter) {
         ScriptParser.Value valueMove = this.getValue(keyMove);
         ScriptParser.Value valueAfter = this.getValue(keyAfter);
         if (valueMove != null && valueAfter != null) {
            this.elements.remove(valueMove);
            this.values.remove(valueMove);
            this.elements.add(this.elements.indexOf(valueAfter) + 1, valueMove);
            this.values.add(this.values.indexOf(valueAfter) + 1, valueMove);
         }
      }
   }

   public interface BlockElement {
      ScriptParser.Block asBlock();

      ScriptParser.Value asValue();

      void prettyPrint(int var1, StringBuilder var2);

      void prettyPrint(int var1, StringBuilder var2, String var3);

      void prettyPrint(int var1, StringBuilder var2, String var3, String var4);
   }

   public static class Value implements ScriptParser.BlockElement {
      public String string;

      @Override
      public ScriptParser.Block asBlock() {
         return null;
      }

      @Override
      public ScriptParser.Value asValue() {
         return this;
      }

      @Override
      public void prettyPrint(int indent, StringBuilder sb) {
         this.prettyPrint(indent, sb, "\n", "    ");
      }

      @Override
      public void prettyPrint(int indent, StringBuilder sb, String eol) {
         this.prettyPrint(indent, sb, eol, "    ");
      }

      @Override
      public void prettyPrint(int indent, StringBuilder sb, String eol, String indentation) {
         sb.append(indentation.repeat(indent));
         sb.append(this.string.trim());
         sb.append(',');
         sb.append(eol);
      }

      public String getKey() {
         int p = this.string.indexOf(61);
         return p == -1 ? this.string : this.string.substring(0, p);
      }

      public String getValue() {
         int p = this.string.indexOf(61);
         return p == -1 ? "" : this.string.substring(p + 1);
      }
   }
}
