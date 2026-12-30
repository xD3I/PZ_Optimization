package pzni;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import zombie.characters.IsoPlayer;
import zombie.input.JoypadManager;
import zombie.ui.UITextBox2;

/**
 * What Zomdroid's helper does to the game's classes while they load, for an image, where nothing can be changed any more. The calls are put
 * into the game's methods when the image is made (pzni.build.Phone). Each does nothing unless Zomdroid asks for it with its property.
 */
public final class Phone {
   private Phone() { }

   /** Before LWJGL notes whether OpenGL 3.3 is there: no, for the game's newer drawing breaks on the graphics libraries of phones. */
   public static boolean gl33(boolean there) { return there && Boolean.getBoolean("zomdroid.keepGL33"); }

   // --- the on-screen keyboard: Zomdroid watches a file that says whether a text field is in use: 1 or 0
   private static final String FILE = System.getProperty("zomdroid.textField.file", "");
   private static UITextBox2 field;
   private static long drawn;

   /** After UITextBox2.onMouseDown. */
   public static Boolean tapped(Boolean taken, UITextBox2 box) {
      if (!FILE.isEmpty() && Boolean.TRUE.equals(taken) && box.isEditable() && box.isFocused()) { field = box; drawn = System.nanoTime(); tell("1"); }
      return taken;
   }

   /** Before UITextBox2.render. */
   public static void drawn(UITextBox2 box) { if (box == field) drawn = System.nanoTime(); }

   /** After GameWindow.frameStep: the field is left when it lost the focus or has not been drawn for a second. */
   public static void frame() {
      if (field == null || field.isFocused() && System.nanoTime() - drawn < 1_000_000_000L) return;
      field = null;
      tell("0");
   }

   private static void tell(String state) {
      try {
         Path to = Path.of(FILE), part = Path.of(FILE + ".new");
         Files.write(part, state.getBytes(StandardCharsets.US_ASCII));
         Files.move(part, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (Exception e) { System.out.println("[native image] the keyboard cannot be asked for: " + e); }
   }

   // --- Build 42.22 forgot the controller's A button where a tile is picked (building, digging): the flag Lua waits for is set as 42.21 did
   private static final boolean BUILD = Boolean.getBoolean("zomdroid.controllerBuild");

   /** Before IsoCell.doBuildingInternal. */
   public static void building(se.krka.kahlua.vm.KahluaTable[] drag, int player) {
      if (!BUILD || drag == null || drag[player] == null || JoypadManager.instance.getFromPlayer(player) == null) return;
      IsoPlayer p = IsoPlayer.players[player];
      if (p == null || !p.isBuildButtonReleased()) return;
      Object can = drag[player].rawget("canBeBuild");
      if (can != null && can != Boolean.FALSE) drag[player].rawset("build", can);
   }
}
