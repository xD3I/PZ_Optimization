package pzopt;

import java.util.HashMap;

import zombie.core.fonts.AngelCodeFont;

/**
 * loops=B1582: the last results of {@code TextManager.WrapText}. The crafting and building windows wrap the title and the tooltip of
 * every visible recipe again in each frame. The result depends on the text, the width, the line limit with its suffix and the font's
 * letter widths, which are read once when the font object is made; a font change makes new objects. Game thread only; emptied when full.
 */
public final class WrapMemo {
   private WrapMemo() {
   }

   private static final int MOST = 1024;

   private record Key(AngelCodeFont font, String text, int width, int lines, String suffix) {
   }

   private static final HashMap<Key, String> kept = new HashMap<>();

   public static String get(AngelCodeFont font, String text, int width, int lines, String suffix) {
      return kept.get(new Key(font, text, width, lines, suffix));
   }

   public static void put(AngelCodeFont font, String text, int width, int lines, String suffix, String wrapped) {
      if (kept.size() >= MOST) {
         kept.clear();
      }
      kept.put(new Key(font, text, width, lines, suffix), wrapped);
   }
}
