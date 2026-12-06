package pzopt;

/** programCache: the key of a program changes with every input it is built from and only with those. */
public class ProgramCacheKeyTest {
   public static void main(String[] args) throws Exception {
      int[] t = {35633, 35632};
      String[] a = {"0=Position;1=Color;", ""};
      String[] s = {"#version 120\nvoid main(){gl_Position=vec4(0);}", "#version 120\nvoid main(){gl_FragColor=vec4(1);}"};
      String k = ProgramCache.keyOf("NVIDIA|RTX|4.6", "game", 2, t, a, s);
      Check.check(k.length() == 40, "40 hex digits: " + k);
      Check.check(k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.6", "game", 2, t.clone(), a.clone(), s.clone())), "same inputs, same key");
      Check.check(!k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.7", "game", 2, t, a, s)), "driver string");
      Check.check(!k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.6", "pzopt", 2, t, a, s)), "salt");
      Check.check(!k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.6", "game", 2, new int[] {35632, 35633}, a, s)), "unit types");
      Check.check(!k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.6", "game", 2, t, new String[] {"0=Position;2=Color;", ""}, s)), "attribute bindings");
      Check.check(!k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.6", "game", 2, t, a, new String[] {s[0], s[1] + " "})), "one character of a source");
      Check.check(!k.equals(ProgramCache.keyOf("NVIDIA|RTX|4.6", "game", 1, t, a, s)), "unit count");
      // the separators keep (attribs, source) boundaries apart: moving text between them changes the key
      Check.check(!ProgramCache.keyOf("d", "game", 1, new int[] {1}, new String[] {"ab"}, new String[] {"c"})
         .equals(ProgramCache.keyOf("d", "game", 1, new int[] {1}, new String[] {"a"}, new String[] {"bc"})), "attribute / source boundary");
      System.out.println("ProgramCacheKeyTest ok");
   }
}
