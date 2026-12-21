package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Every fragment shader of ours writes a colour output 0. The game leaves GL_ALPHA_TEST on, and AMD's Windows driver crashes
 * (atio6axx.dll+0xc0ead5, issues #101 / #143) when a draw has nothing to alpha-test: no output, gl_FragDepth alone, or outputs
 * from location 1 on. Reads the sources: the shaders are private constants, most classes need a GL context to load.
 */
public class FragmentOutputTest {
   /** Shaders whose only pass switches GL_ALPHA_TEST off itself, or pieces that are no whole shader. */
   private static final Set<String> ALLOWED = Set.of(
      "Ssr.MOVING_FRAG", // MovingPass: glDisable(GL_ALPHA_TEST) right before its draw
      "CoreGl.FF_FRAG", // macOS only (GL 4.1 core has no alpha test)
      "Cull.FINE_FRAG" // writes an R32UI target (uint output 0); runMasks disables GL_ALPHA_TEST before it (dev variants k16f only)
   );
   private static final Pattern DECL = Pattern.compile("\\bString (\\w*FRAG\\w*)\\s*=\\s*");
   private static final Pattern OUT = Pattern.compile("(?:layout\\s*\\(([^)]*)\\)\\s*)?\\bout\\s+(?:(?:flat|highp|mediump)\\s+)?(?:float|vec[234])\\s+\\w+\\s*;");

   public static void main(String[] args) throws Exception {
      Check.check(!writesColour0("void main() {}"), "an empty shader is caught");
      Check.check(!writesColour0("void main() { gl_FragDepth = 0.5; }"), "a depth-only shader is caught");
      Check.check(!writesColour0("layout(location = 1) out float maxDepth;\nvoid main() { maxDepth = 1.0; }"), "outputs from location 1 on are caught");
      Check.check(writesColour0("out vec4 c;\nvoid main() { c = vec4(1.0); }"), "a colour output passes");
      Path src = Path.of(System.getProperty("pzopt.repo", "."), "src", "pzopt", "pzopt");
      Check.check(Files.isDirectory(src), "the sources are at " + src.toAbsolutePath() + " (run scripts/test.sh)");
      int seen = 0;
      StringBuilder bad = new StringBuilder();
      List<Path> files;
      try (Stream<Path> s = Files.list(src)) {
         files = s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
      }
      for (Path p : files) {
         String text = Files.readString(p);
         String cls = p.getFileName().toString().replace(".java", "");
         if (text.contains("new String[] {null, \"")) {
            bad.append("\n   ").append(cls).append(": a link() call leaves output 0 unnamed"); // FogPass.DOWN_FRAG until 2026-12-15
         }
         Matcher m = DECL.matcher(text);
         while (m.find()) {
            String glsl = literal(text, m.end());
            if (!glsl.contains("void main")) {
               continue; // put together from pieces, or patched from a stock shader
            }
            seen++;
            String name = cls + "." + m.group(1);
            if (!writesColour0(glsl) && !ALLOWED.contains(name)) {
               bad.append("\n   ").append(name);
            }
         }
      }
      Check.check(seen >= 60, "the fragment shaders were found (" + seen + ")");
      Check.check(bad.isEmpty(), "fragment shaders without a colour output 0 (add \"out vec4 alphaOut;\" = vec4(1.0)):" + bad);
      System.out.println("FragmentOutputTest ok (" + seen + " fragment shaders)");
   }

   static boolean writesColour0(String glsl) {
      if (glsl.contains("gl_FragColor") || glsl.contains("gl_FragData")) {
         return true;
      }
      boolean unplaced = false, higher = false;
      Matcher m = OUT.matcher(glsl);
      while (m.find()) {
         String l = m.group(1);
         if (l == null || !l.contains("location")) {
            unplaced = true;
         } else if (l.matches(".*location\\s*=\\s*0\\b.*")) {
            return true;
         } else {
            higher = true;
         }
      }
      return unplaced && !higher;
   }

   /** The text of the string expression that starts at {@code at}: everything inside quotes up to its ';'. */
   private static String literal(String s, int at) {
      StringBuilder b = new StringBuilder();
      int i = at;
      while (i < s.length() && s.charAt(i) != ';') {
         if (s.startsWith("\"\"\"", i)) {
            int e = s.indexOf("\"\"\"", i + 3);
            b.append(s, i + 3, e).append('\n');
            i = e + 3;
         } else if (s.charAt(i) == '"') {
            for (i++; s.charAt(i) != '"'; i++) {
               if (s.charAt(i) == '\\') {
                  i++;
               }
               b.append(s.charAt(i));
            }
            b.append('\n');
            i++;
         } else if (s.startsWith("//", i)) {
            i = s.indexOf('\n', i);
         } else {
            i++;
         }
      }
      return b.toString();
   }
}
