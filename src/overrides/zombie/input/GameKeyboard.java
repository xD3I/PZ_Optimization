package zombie.input;

import org.lwjglx.input.KeyEventQueue;
import zombie.GameWindow;
import zombie.UsedFromLua;
import zombie.Lua.LuaEventManager;
import zombie.Lua.LuaManager;
import zombie.core.Core;
import zombie.core.Core.KeyBinding;
import zombie.core.opengl.RenderThread;
import zombie.ui.UIManager;

@UsedFromLua
public final class GameKeyboard {
   private static boolean[] down;
   private static boolean[] lastDown;
   private static boolean[] eatKey;
   public static boolean noEventsWhileLoading;
   public static boolean doLuaKeyPressed = true;
   private static final KeyboardStateCache s_keyboardStateCache = new KeyboardStateCache();

   public static void update() {
      if (!s_keyboardStateCache.getState().isCreated()) {
         s_keyboardStateCache.swap();
      } else {
         boolean pzoptFresh = pzopt.InputLatch.KEYBOARD_FRESH; // pzopt: keyboardFresh, read the poll this frame swaps in (stock read the previous one and swapped at the end)
         if (pzoptFresh) { // pzopt
            s_keyboardStateCache.swap(); // pzopt
         } // pzopt
         int c = s_keyboardStateCache.getState().getKeyCount();
         if (down == null) {
            down = new boolean[c];
            lastDown = new boolean[c];
            eatKey = new boolean[c];
         }

         boolean bDoingTextEntry = Core.currentTextEntryBox != null && Core.currentTextEntryBox.isDoingTextEntry();

         for (int n = 1; n < c; n++) {
            lastDown[n] = down[n];
            down[n] = s_keyboardStateCache.getState().isKeyDown(n);
            if (down[n] != lastDown[n]) { // pzopt: uiRetained, a key changed: every UI element renders fresh
               pzopt.UiRetained.keyEvents++; // pzopt: uiRetained
            } // pzopt: uiRetained
            if (!down[n] && lastDown[n]) {
               if (eatKey[n]) {
                  eatKey[n] = false;
                  continue;
               }

               if (noEventsWhileLoading || bDoingTextEntry || LuaManager.thread == UIManager.defaultthread && UIManager.onKeyRelease(n)) {
                  continue;
               }

               if (Core.debug && !doLuaKeyPressed) {
                  System.out.println("KEY RELEASED " + n + " doLuaKeyPressed=false");
               }

               if (LuaManager.thread == UIManager.defaultthread && doLuaKeyPressed) {
                  LuaEventManager.triggerEvent("OnKeyPressed", n);
               }

               if (LuaManager.thread == UIManager.defaultthread) {
                  LuaEventManager.triggerEvent("OnCustomUIKey", n);
                  LuaEventManager.triggerEvent("OnCustomUIKeyReleased", n);
               }
            }

            if (down[n] && lastDown[n]) {
               if (noEventsWhileLoading || bDoingTextEntry || LuaManager.thread == UIManager.defaultthread && UIManager.onKeyRepeat(n)) {
                  continue;
               }

               if (LuaManager.thread == UIManager.defaultthread && doLuaKeyPressed) {
                  LuaEventManager.triggerEvent("OnKeyKeepPressed", n);
               }
            }

            if (down[n]
               && !lastDown[n]
               && !noEventsWhileLoading
               && !bDoingTextEntry
               && !eatKey[n]
               && (LuaManager.thread != UIManager.defaultthread || !UIManager.onKeyPress(n))
               && !eatKey[n]) {
               if (LuaManager.thread == UIManager.defaultthread && doLuaKeyPressed) {
                  LuaEventManager.triggerEvent("OnKeyStartPressed", n);
               }

               if (LuaManager.thread == UIManager.defaultthread) {
                  LuaEventManager.triggerEvent("OnCustomUIKeyPressed", n);
               }
            }
         }

         if (!pzoptFresh) { // pzopt: keyboardFresh swapped at the top
            s_keyboardStateCache.swap();
         } // pzopt
      }
   }

   public static void pzoptRepoll() { // pzopt: late input latch (pzopt.InputLatch), render thread
      s_keyboardStateCache.pzoptRepoll(); // pzopt
   } // pzopt

   public static void pzoptNoPollFrame() { // pzopt: simRateHz, a frame without a step polls no input: no key edge either (see Mouse)
      if (down != null && lastDown != null) { // pzopt
         System.arraycopy(down, 0, lastDown, 0, Math.min(down.length, lastDown.length)); // pzopt
      } // pzopt
   } // pzopt

   public static void poll() {
      s_keyboardStateCache.poll();
   }

   public static boolean isKeyDownRaw(int key) {
      if (pzopt.Showcase.keyHeld(key)) return true; // pzopt: harness showcase=horde, a held Shift (Run) passes Core.invalidBindingShiftCtrl's raw check
      return down == null ? false : down[key];
   }

   public static boolean wasKeyDownRaw(int key) {
      return lastDown == null ? false : lastDown[key];
   }

   public static boolean isKeyPressed(int key) {
      return isKeyDown(key) && !wasKeyDown(key);
   }

   public static boolean isKeyPressed(String keyName) {
      return isKeyDown(keyName) && !wasKeyDown(keyName);
   }

   public static int whichKeyPressed(String keyName) {
      if (!isKeyPressed(keyName)) {
         return 0;
      } else if (isKeyPressed(Core.getInstance().getKey(keyName))) {
         return Core.getInstance().getKey(keyName);
      } else {
         return isKeyPressed(Core.getInstance().getAltKey(keyName)) ? Core.getInstance().getAltKey(keyName) : 0;
      }
   }

   public static boolean isKeyDown(int key) {
      if (key >= 10000) {
         return Mouse.isButtonDownUICheck(key - 10000);
      } else if (Core.currentTextEntryBox != null && Core.currentTextEntryBox.isDoingTextEntry()) {
         return false;
      } else if (pzopt.Showcase.keyHeld(key)) { // pzopt: harness showcase=horde, the director's movement keys
         return true;
      } else {
         return down == null ? false : down[key];
      }
   }

   public static boolean isKeyDown(String keyName) {
      KeyBinding keyB = Core.getInstance().getKeyBinding(keyName);
      return Core.getInstance().invalidBindingShiftCtrl(keyB) ? false : isKeyDown(keyB.keyValue()) || isKeyDown(keyB.altKey());
   }

   public static int whichKeyDown(String keyName) {
      if (!isKeyDown(keyName)) {
         return 0;
      } else if (isKeyDown(Core.getInstance().getKey(keyName))) {
         return Core.getInstance().getKey(keyName);
      } else {
         return isKeyDown(Core.getInstance().getAltKey(keyName)) ? Core.getInstance().getAltKey(keyName) : 0;
      }
   }

   public static int whichKeyDownIgnoreMouse(String keyName) {
      int key = Core.getInstance().getKey(keyName);
      if (key < 10000 && isKeyDown(key)) {
         return key;
      }

      key = Core.getInstance().getAltKey(keyName);
      return key < 10000 && isKeyDown(key) ? key : 0;
   }

   public static boolean wasKeyDown(int key) {
      if (key >= 10000) {
         return Mouse.wasButtonDown(key - 10000);
      } else if (Core.currentTextEntryBox != null && Core.currentTextEntryBox.isDoingTextEntry()) {
         return false;
      } else {
         return lastDown == null ? false : lastDown[key];
      }
   }

   public static boolean wasKeyDown(String keyName) {
      return wasKeyDown(Core.getInstance().getKey(keyName)) || wasKeyDown(Core.getInstance().getAltKey(keyName));
   }

   public static int whichKeyWasDown(String keyName) {
      if (wasKeyDown(Core.getInstance().getKey(keyName))) {
         return Core.getInstance().getKey(keyName);
      } else {
         return wasKeyDown(Core.getInstance().getAltKey(keyName)) ? Core.getInstance().getAltKey(keyName) : 0;
      }
   }

   public static void eatKeyPress(int key) {
      if (key >= 0 && key < eatKey.length) {
         eatKey[key] = true;
      }
   }

   public static void setDoLuaKeyPressed(boolean doIt) {
      doLuaKeyPressed = doIt;
   }

   public static KeyEventQueue getEventQueue() {
      assert Thread.currentThread() == GameWindow.gameThread;
      return s_keyboardStateCache.getState().getEventQueue();
   }

   public static KeyEventQueue getEventQueuePolling() {
      assert Thread.currentThread() == RenderThread.renderThread;
      return s_keyboardStateCache.getStatePolling().getEventQueue();
   }

   public static boolean isKeyDown(KeybindId keybindId) {
      return isKeyDown(keybindId.getId());
   }

   public static boolean isKeyPressed(KeybindId keybindId) {
      return isKeyPressed(keybindId.getId());
   }

   public static boolean wasKeyDown(KeybindId keybindId) {
      return wasKeyDown(keybindId.getId());
   }

   public static int whichKeyDown(KeybindId keybindId) {
      return whichKeyDown(keybindId.getId());
   }

   /** pzopt: B443 */
   public static void pzoptBr443_update() { // pzopt
      if (!s_keyboardStateCache.getState().isCreated()) { // pzopt
         s_keyboardStateCache.swap(); // pzopt
      } else { // pzopt
         boolean pzoptFresh = pzopt.InputLatch.KEYBOARD_FRESH; // pzopt: keyboardFresh, read the poll this frame swaps in (stock read the previous one and swapped at the end)
         if (pzoptFresh) { // pzopt
            s_keyboardStateCache.swap(); // pzopt
         } // pzopt
         KeyboardState state = s_keyboardStateCache.getState(); // pzopt: B443, the state asked (a lock) once, not per key
         int c = state.getKeyCount(); // pzopt
         if (down == null) { // pzopt
            down = new boolean[c]; // pzopt
            lastDown = new boolean[c]; // pzopt
            eatKey = new boolean[c]; // pzopt
         } // pzopt

         boolean bDoingTextEntry = Core.currentTextEntryBox != null && Core.currentTextEntryBox.isDoingTextEntry(); // pzopt

         for (int n = 1; n < c; n++) { // pzopt
            boolean was = down[n], is = state.isKeyDown(n); // pzopt
            lastDown[n] = was; // pzopt
            if (!was && !is) { // pzopt: B443, up before and now (nearly every key): nothing else to ask
               continue; // pzopt
            } // pzopt
            down[n] = is; // pzopt
            if (down[n] != lastDown[n]) { // pzopt: uiRetained, a key changed: every UI element renders fresh
               pzopt.UiRetained.keyEvents++; // pzopt: uiRetained
            } // pzopt: uiRetained
            if (!down[n] && lastDown[n]) { // pzopt
               if (eatKey[n]) { // pzopt
                  eatKey[n] = false; // pzopt
                  continue; // pzopt
               } // pzopt

               if (noEventsWhileLoading || bDoingTextEntry || LuaManager.thread == UIManager.defaultthread && UIManager.onKeyRelease(n)) { // pzopt
                  continue; // pzopt
               } // pzopt

               if (Core.debug && !doLuaKeyPressed) { // pzopt
                  System.out.println("KEY RELEASED " + n + " doLuaKeyPressed=false"); // pzopt
               } // pzopt

               if (LuaManager.thread == UIManager.defaultthread && doLuaKeyPressed) { // pzopt
                  LuaEventManager.triggerEvent("OnKeyPressed", n); // pzopt
               } // pzopt

               if (LuaManager.thread == UIManager.defaultthread) { // pzopt
                  LuaEventManager.triggerEvent("OnCustomUIKey", n); // pzopt
                  LuaEventManager.triggerEvent("OnCustomUIKeyReleased", n); // pzopt
               } // pzopt
            } // pzopt

            if (down[n] && lastDown[n]) { // pzopt
               if (noEventsWhileLoading || bDoingTextEntry || LuaManager.thread == UIManager.defaultthread && UIManager.onKeyRepeat(n)) { // pzopt
                  continue; // pzopt
               } // pzopt

               if (LuaManager.thread == UIManager.defaultthread && doLuaKeyPressed) { // pzopt
                  LuaEventManager.triggerEvent("OnKeyKeepPressed", n); // pzopt
               } // pzopt
            } // pzopt

            if (down[n] // pzopt
               && !lastDown[n] // pzopt
               && !noEventsWhileLoading // pzopt
               && !bDoingTextEntry // pzopt
               && !eatKey[n] // pzopt
               && (LuaManager.thread != UIManager.defaultthread || !UIManager.onKeyPress(n)) // pzopt
               && !eatKey[n]) { // pzopt
               if (LuaManager.thread == UIManager.defaultthread && doLuaKeyPressed) { // pzopt
                  LuaEventManager.triggerEvent("OnKeyStartPressed", n); // pzopt
               } // pzopt

               if (LuaManager.thread == UIManager.defaultthread) { // pzopt
                  LuaEventManager.triggerEvent("OnCustomUIKeyPressed", n); // pzopt
               } // pzopt
            } // pzopt
         } // pzopt

         if (!pzoptFresh) { // pzopt: keyboardFresh swapped at the top
            s_keyboardStateCache.swap(); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   public static int pzoptBr444p_whichKeyDown(String keyName) { // pzopt: B444, the binding looked up once (the game: up to five times)
      Core core = Core.getInstance(); // pzopt
      KeyBinding b = core.getKeyBinding(keyName); // pzopt
      if (core.invalidBindingShiftCtrl(b)) { // pzopt
         return 0; // pzopt
      } // pzopt
      int key = b.keyValue(), alt = b.altKey(); // pzopt
      return isKeyDown(key) ? key : isKeyDown(alt) ? alt : 0; // pzopt
   } // pzopt

   public static boolean pzoptBr444p_wasKeyDown(String keyName) { // pzopt: B444
      KeyBinding b = Core.getInstance().getKeyBinding(keyName); // pzopt
      return wasKeyDown(b.keyValue()) || wasKeyDown(b.altKey()); // pzopt
   } // pzopt

}
