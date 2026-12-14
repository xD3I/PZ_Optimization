package pzopt;

import java.util.Random;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWWindowFocusCallback;

/**
 * focusEvents: the tracked focus equals glfwGetWindowAttrib(FOCUSED) after every event pump, over random focus moves between
 * two windows. GLFW's null platform: no display, no window on screen, no input.
 */
public final class FocusEventsTest {
   public static void main(String[] args) {
      GLFW.glfwInitHint(GLFW.GLFW_PLATFORM, GLFW.GLFW_PLATFORM_NULL);
      boolean up;
      try {
         up = GLFW.glfwInit();
      } catch (Throwable t) { // no LWJGL natives for this platform in the jar
         System.out.println("FocusEventsTest: skipped, GLFW not loadable here: " + t);
         return;
      }
      if (!up) {
         System.out.println("FocusEventsTest: skipped, no null platform in this GLFW");
         return;
      }
      GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
      long a = GLFW.glfwCreateWindow(64, 64, "a", 0L, 0L);
      long b = GLFW.glfwCreateWindow(64, 64, "b", 0L, 0L);
      Check.check(a != 0L && b != 0L, "two windows");
      int[] other = {0, 0}; // a callback set before ours (ImGui's in debug mode): kept and called
      GLFW.glfwSetWindowFocusCallback(a, GLFWWindowFocusCallback.create((w, on) -> other[on ? 1 : 0]++));

      FocusEvents.Tracker t = new FocusEvents.Tracker(Long.MAX_VALUE); // events alone, no periodic question
      GLFW.glfwFocusWindow(a);
      Check.check(t.focused(a, 1L), "the first call asks");
      Random r = new Random(11);
      int gained = 0, lost = 0, n = 20_000;
      boolean last = true;
      for (int i = 0; i < n; i++) {
         for (int k = r.nextInt(4); k > 0; k--) { // several changes between two pumps, or none
            GLFW.glfwFocusWindow(r.nextBoolean() ? a : b);
         }
         GLFW.glfwPollEvents();
         boolean stock = GLFW.glfwGetWindowAttrib(a, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE;
         boolean ours = t.focused(a, i + 2L);
         Check.check(stock == ours, "step " + i + ": the window system says " + stock + ", the events " + ours);
         if (ours != last) {
            if (ours) {
               gained++;
            } else {
               lost++;
            }
            last = ours;
         }
      }
      Check.check(t.queries == 1L, "asked once in " + n + " frames, not " + t.queries);
      Check.check(gained > 1000 && lost > 1000, "the focus moved: " + gained + " / " + lost);
      Check.check(other[0] >= lost && other[1] >= gained, "the callback set before ours still runs: " + other[0] + " / " + other[1]);

      // a missed event is put right by the periodic question
      FocusEvents.Tracker p = new FocusEvents.Tracker(100L);
      GLFW.glfwFocusWindow(a);
      Check.check(p.focused(a, 0L), "focused");
      GLFW.glfwSetWindowFocusCallback(a, null); // events no longer arrive
      GLFW.glfwFocusWindow(b);
      Check.check(p.focused(a, 99L), "before the resync the events are believed");
      Check.check(!p.focused(a, 100L) && p.corrections == 1L, "after it the window system is");

      // another window: a new question, its own events
      Check.check(p.focused(b, 101L), "the other window has the focus");
      GLFW.glfwFocusWindow(a);
      Check.check(!p.focused(b, 102L), "and loses it");
      GLFW.glfwTerminate();
      System.out.println("FocusEventsTest OK: " + n + " frames, " + gained + " gained / " + lost + " lost, equal to glfwGetWindowAttrib every frame");
   }
}
