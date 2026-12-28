package pzni;

import java.util.List;

public final class Lists {
   private static final List<String> EXPOSED = Baked.lines("exposed.txt");
   public static List<String> exposed() { return EXPOSED; }
}
