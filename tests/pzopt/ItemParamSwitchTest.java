package pzopt;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.TreeSet;
import java.util.zip.ZipFile;

/**
 * {@code Item.pzoptDoParam} (itemParamSwitch) is a switch with the same branches as the game's {@code Item.DoParam}.
 * The 42.23 port took over four new names in DoParam only (AttachSound, DetachSound, StaticModelOn,
 * ChamberRoundType), so their values went to the items' mod data. Every name the jar's DoParam compares has to be a
 * string constant of our method too.
 */
public class ItemParamSwitchTest {

   private static final String ENTRY = "zombie/scripting/objects/Item.class";

   public static void main(String[] args) throws Exception {
      Path ours = Path.of(System.getProperty("pzopt.repo"), "build/classes/pzopt/overrides", ENTRY);
      if (!Files.exists(ours)) ours = Path.of(System.getProperty("pzopt.repo"), "build/classes", ENTRY);
      byte[] jar = null;
      for (String p : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
         if (!p.endsWith("projectzomboid.jar")) continue;
         try (ZipFile z = new ZipFile(p)) {
            jar = z.getInputStream(z.getEntry(ENTRY)).readAllBytes();
         }
      }
      if (jar == null) throw new AssertionError("projectzomboid.jar is not on the class path");
      TreeSet<String> stock = names(jar, "DoParam", true);
      TreeSet<String> sw = names(Files.readAllBytes(ours), "pzoptDoParam", false);
      if (stock.size() < 300) throw new AssertionError("only " + stock.size() + " names read from the jar's DoParam: the method's form changed");
      TreeSet<String> missing = new TreeSet<>(stock);
      missing.removeAll(sw);
      if (!missing.isEmpty()) throw new AssertionError("Item.pzoptDoParam has no case for: " + missing);
      System.out.println("ItemParamSwitchTest OK: all " + stock.size() + " item parameters of the game are in the switch");
   }

   /** the lower-cased string constants of the method; compared = only those handed straight to equalsIgnoreCase */
   private static TreeSet<String> names(byte[] cls, String method, boolean compared) {
      TreeSet<String> out = new TreeSet<>();
      for (MethodModel m : ClassFile.of().parse(cls).methods()) {
         if (!m.methodName().equalsString(method) || m.code().isEmpty()) continue;
         String last = null;
         for (CodeElement e : m.code().get()) {
            if (e instanceof ConstantInstruction c && c.constantValue() instanceof String s) {
               last = s;
               if (!compared) out.add(s.toLowerCase(Locale.ROOT));
            } else if (e instanceof InvokeInstruction i) {
               if (compared && last != null && i.name().equalsString("equalsIgnoreCase")) out.add(last.toLowerCase(Locale.ROOT));
               last = null;
            }
         }
      }
      return out;
   }
}
