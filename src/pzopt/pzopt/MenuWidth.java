package pzopt;

import java.util.Arrays;
import java.util.HashMap;
import se.krka.kahlua.j2se.KahluaTableImpl;
import zombie.core.fonts.AngelCodeFont;
import zombie.ui.TextManager;
import zombie.ui.UIFont;

/**
 * The widest option name of a right-click menu (contextMenuFast, 2026-12-23), for ISContextMenu:calcWidth
 * (src/lua/client/pzopt/pzopt_context_menu.lua). The game works the menu's width out again after every option that is
 * added, inserted or removed, and measures every name of the menu each time: a menu of N options measures N*N/2 names,
 * each through a Lua -> Java call (a menu of 4,000 options: 8 million).
 *
 * <p>Here the answer is the same at every call, but an option is only measured again when something was written into it
 * since the last call. Lua tables count their value-changing writes ({@link KahluaTableImpl#pzoptWrites}, kept for the
 * retained UI): an option whose count did not move still has the name that was measured, so nothing a mod does to a
 * name, at any time, is missed. An options table whose count moved by one and that got its next entry had exactly that
 * entry added; any other change reads the list again.
 *
 * <p>Game thread only (the menus' Lua runs there).
 */
public final class MenuWidth {
   private MenuWidth() {
   }

   /** The answer when the list holds something this class does not know how to read as the game does: the caller runs the game's own function. */
   public static final double UNKNOWN = -1.0;

   /** Menus remembered at once: a handler that fills a submenu and its parent in turns does not make either be read again. */
   private static final int MENUS = 16;
   /** Names remembered with their width, per font, over menus; dropped as a whole when it has grown past this. */
   private static final int NAMES = 16384;

   /** How a name is measured (TextManager.MeasureStringX; the unit test brings its own). */
   interface Measure {
      int width(UIFont font, String text);
   }

   private static final class Menu {
      KahluaTableImpl options;
      Names names;
      int optionsWrites;
      int size;
      KahluaTableImpl[] option = new KahluaTableImpl[32];
      int[] writes = new int[32];
      int[] width = new int[32];
      long used;

      void drop(KahluaTableImpl options, Names names) {
         this.options = options;
         this.names = names;
         Arrays.fill(this.option, null);
         this.size = -1; // nothing read yet
      }
   }

   private static final class Names {
      final Object font; // the loaded font: a language or font size change loads another one
      final HashMap<String, Integer> width = new HashMap<>();

      Names(Object font) {
         this.font = font;
      }
   }

   private static final Menu[] menus = new Menu[MENUS];
   private static final Names[] names = new Names[UIFont.values().length];
   private static long clock;
   /** For the harness and the tests: names measured, and lists read again from their first entry. */
   static long measured, reread;

   /** The world is left: the menus' options hold the player and objects of that world. */
   static void worldExit() {
      Arrays.fill(menus, null);
      Arrays.fill(names, null);
   }

   /** The largest MeasureStringX(font, option.name) over the entries 1, 2, ... of options up to the first gap (Lua's ipairs), 0 for an empty list, or {@link #UNKNOWN}. */
   public static double widest(Object font, Object options) {
      if (!(font instanceof UIFont f)) {
         return UNKNOWN;
      }
      AngelCodeFont loaded = TextManager.instance.getFontFromEnum(f);
      return loaded == null ? UNKNOWN : widest(f, loaded, options, TextManager.instance::MeasureStringX);
   }

   static double widest(UIFont font, Object loaded, Object options, Measure measure) {
      if (!(options instanceof KahluaTableImpl list) || list.getMetatable() != null) {
         return UNKNOWN;
      }
      Names known = names[font.ordinal()];
      if (known == null || known.font != loaded || known.width.size() > NAMES) {
         known = names[font.ordinal()] = new Names(loaded);
      }
      if (UiDeps.on) {
         return logged(font, list, known, measure);
      }
      Menu m = menu(list, known);
      int now = list.pzoptWrites;
      if (m.size < 0) {
         if (!read(m, 1)) {
            return unknown(m);
         }
      } else if (now != m.optionsWrites) {
         // one write, and entry size + 1 (a gap before) exists: that was the write, the entries before it are the same
         boolean added = now == m.optionsWrites + 1 && list.rawget(m.size + 1) != null;
         if (!read(m, added ? m.size + 1 : 1)) {
            return unknown(m);
         }
      }
      m.optionsWrites = now;
      int most = 0;
      KahluaTableImpl[] option = m.option;
      int[] writes = m.writes;
      int[] width = m.width;
      for (int i = 0, n = m.size; i < n; i++) {
         KahluaTableImpl o = option[i];
         int w = o.pzoptWrites;
         if (writes[i] != w) {
            Object name = o.rawget("name");
            if (name != null && !(name instanceof String) || o.getMetatable() != null) {
               return unknown(m); // a number or a table: Kahlua's own conversion decides
            }
            width[i] = name == null ? 0 : width(known, font, (String)name, measure);
            writes[i] = name == null ? w - 1 : w; // no name yet: looked at again, a metatable set later could give it one
         }
         if (width[i] > most) {
            most = width[i];
         }
      }
      return most;
   }

   /** While a retained window's render is recorded (uiVerify) every entry and name is read, so the log has the reads of the game's own loop. */
   private static double logged(UIFont font, KahluaTableImpl list, Names known, Measure measure) {
      int most = 0;
      Object o;
      for (int i = 1; (o = list.rawget(i)) != null; i++) {
         if (!(o instanceof KahluaTableImpl t) || t.getMetatable() != null) {
            return UNKNOWN;
         }
         Object name = t.rawget("name");
         if (name != null && !(name instanceof String)) {
            return UNKNOWN;
         }
         most = name == null ? most : Math.max(most, width(known, font, (String)name, measure));
      }
      return most;
   }

   private static double unknown(Menu m) {
      m.size = -1;
      return UNKNOWN;
   }

   private static int width(Names known, UIFont font, String name, Measure measure) {
      Integer w = known.width.get(name);
      if (w == null) {
         w = measure.width(font, name);
         measured++;
         known.width.put(name, w);
      }
      return w;
   }

   /** Reads the entries from..end of m's list; false = an entry is not a plain table. */
   private static boolean read(Menu m, int from) {
      if (from == 1) {
         reread++;
      }
      int i = from;
      for (Object o; (o = m.options.rawget(i)) != null; i++) {
         if (!(o instanceof KahluaTableImpl t)) {
            return false;
         }
         if (i > m.option.length) {
            int size = m.option.length * 2;
            m.option = Arrays.copyOf(m.option, size);
            m.writes = Arrays.copyOf(m.writes, size);
            m.width = Arrays.copyOf(m.width, size);
         }
         if (from != 1 || m.option[i - 1] != t || m.size < i) { // the same option at the same place keeps its width
            m.option[i - 1] = t;
            m.writes[i - 1] = t.pzoptWrites - 1; // to be measured
         }
      }
      for (int k = i - 1; k < m.size; k++) {
         m.option[k] = null;
      }
      m.size = i - 1;
      return true;
   }

   private static Menu menu(KahluaTableImpl list, Names known) {
      int slot = 0;
      for (int i = 0; i < MENUS; i++) {
         Menu m = menus[i];
         if (m == null) {
            menus[slot = i] = new Menu();
            break;
         }
         if (m.options == list && m.names == known) {
            m.used = ++clock;
            return m;
         }
         if (m.options == list) {
            slot = i; // its font changed
            break;
         }
         if (m.used < menus[slot].used) {
            slot = i;
         }
      }
      Menu m = menus[slot];
      m.drop(list, known);
      m.used = ++clock;
      return m;
   }
}
