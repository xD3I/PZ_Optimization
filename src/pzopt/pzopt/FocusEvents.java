package pzopt;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWWindowFocusCallback;

/**
 * {@code focusEvents} (2026-12-11, vid-client; the GLFW query caches of Ixeris): whether the game window has the keyboard
 * focus, from GLFW's focus event instead of a question to the X server every frame.
 *
 * <p>{@code org.lwjglx.opengl.Display.processMessages} asks {@code glfwGetWindowAttrib(GLFW_FOCUSED)} after every swap. On
 * Win32, Cocoa and Wayland that reads a local value; on X11 (also every XWayland session) GLFW answers it with
 * XGetInputFocus, a synchronous round trip: the render thread writes the request, sleeps, and waits for the X server to be
 * scheduled (and for xcb's connection lock, which the driver's own thread takes too). devSwapProbe, 12 Louisville runs:
 * 10-44 us a frame on average, p99 26-584 us, 5-66 frames a run over 0.5 ms, worst 0.8-5 ms.
 *
 * <p>With the key on, X11 only: the focus callback keeps the value (FocusIn / FocusOut, delivered by the glfwPollEvents that
 * ran just before), and the server is still asked every {@link #RESYNC_NS}, so a missed event is put right within that.
 * Callbacks someone else set on the window are kept and called. Render thread only.
 */
public final class FocusEvents {
   /** The server is asked again after this long, whatever the events said. */
   static final long RESYNC_NS = 500_000_000L;
   private static final boolean ON = Config.FOCUS_EVENTS && Overrides.enabled();
   private static final long ALT_NS = Config.DEV_FOCUS_EVENTS_MS * 1_000_000L; // devFocusEventsMs: alternate by nanoTime / period (pzopt-swapprobe.out's call_ns gives the phase back)
   private static final Tracker TRACKER = new Tracker(RESYNC_NS);
   private static int x11 = -1;

   private FocusEvents() {
   }

   /** Render thread, right after glfwPollEvents: does {@code window} have the focus? */
   public static boolean focused(long window) {
      if (!ON || ALT_NS > 0L && (System.nanoTime() / ALT_NS & 1L) == 0L || !x11()) {
         return query(window);
      }
      return TRACKER.focused(window, System.nanoTime());
   }

   private static boolean x11() {
      if (x11 < 0) {
         x11 = GLFW.glfwGetPlatform() == GLFW.GLFW_PLATFORM_X11 ? 1 : 0;
         Log.info("focusEvents: " + (x11 == 1 ? "the window's focus comes from GLFW's events, the X server asked every " + RESYNC_NS / 1_000_000L + " ms" : "not an X11 session, nothing to save: off"));
      }
      return x11 == 1;
   }

   private static boolean query(long window) {
      return GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE;
   }

   /** The value kept for one window (its own class so a test can drive it on GLFW's null platform). */
   static final class Tracker {
      private final long resyncNs;
      private long window;
      private boolean focused;
      private long asked;
      private GLFWWindowFocusCallback callback, previous;
      /** Questions put to the window system, and how many of the periodic ones disagreed with the events. */
      long queries, corrections;

      Tracker(long resyncNs) {
         this.resyncNs = resyncNs;
      }

      boolean focused(long w, long now) {
         if (w != this.window) {
            this.install(w);
            this.ask(w, now);
         } else if (now - this.asked >= this.resyncNs) {
            boolean before = this.focused;
            this.ask(w, now);
            if (before != this.focused && this.corrections++ == 0L) {
               Log.info("focusEvents: the focus events and the X server disagreed (events " + before + "); corrected");
            }
         }
         return this.focused;
      }

      private void ask(long w, long now) {
         this.asked = now;
         this.queries++;
         this.focused = query(w);
      }

      private void install(long w) {
         this.window = w;
         GLFWWindowFocusCallback old = this.callback; // the last window's: GLFW no longer holds it once that window is gone
         this.callback = GLFWWindowFocusCallback.create((win, on) -> {
            if (win == this.window) {
               this.focused = on;
            }
            if (this.previous != null) {
               this.previous.invoke(win, on);
            }
         });
         this.previous = GLFW.glfwSetWindowFocusCallback(w, this.callback);
         if (old != null && old != this.previous) {
            old.free();
         }
      }
   }
}
