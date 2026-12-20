package pzopt;

import java.util.function.Consumer;
import zombie.characters.CharacterInputMode;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.textures.TextureDraw;
import zombie.input.AimingReticle;
import zombie.iso.sprite.IsoReticle;

/**
 * What is drawn at the mouse while aiming, under a fixed simulation interval ({@code simRateHz}, 2026-12-19). The game draws
 * its aim cursor (IsoReticle for guns, IsoCursor for the rest), the see-through spot round it and, with "Lock cursor to
 * window", the arrow itself, on every frame, but at the position of the last input poll, and under the interval the poll
 * runs with the step: at 240 fps the cursor stood still for three frames and then jumped. Here every frame of the interval
 * draws them at the pointer's position of that frame. Only the drawing: the simulation (facing, shots, the camera) keeps
 * the position its own poll read, as at the step's frame rate.
 *
 * <p>The crosshair had a second fault: its draw ends by setting the hit chance back to 0 and waits for CombatManager to set
 * it again, which happens once a step, so most frames pulled the four arms towards their widest place and the next step
 * pulled them back. Under the interval the step's values now stay until the next step begins ({@link #holdSpread}).
 *
 * <p>A controller has no pointer between two polls: its cursor is drawn between the last two positions, with the world.
 */
public final class AimPointer {
   private AimPointer() {
   }

   private static final boolean[] held = new boolean[4];
   private static final int[] padX = new int[4], padY = new int[4], padPX = new int[4], padPY = new int[4];

   /** This frame draws the cursor at its own position (the interval is on; every frame polls otherwise). */
   private static boolean on() {
      return SimCap.activeNow() && AimRig.fixOn();
   }

   private static boolean pad(int playerIndex) {
      IsoPlayer p = playerIndex >= 0 && playerIndex < 4 ? IsoPlayer.players[playerIndex] : null;
      return p != null && p.getInputMode() == CharacterInputMode.GAMEPAD;
   }

   /** AimingReticle.getXA for drawing, screen pixels. */
   public static int xa(int playerIndex) {
      if (!on()) {
         return AimingReticle.getXA(playerIndex);
      }
      if (pad(playerIndex)) {
         return blend(playerIndex, padPX[playerIndex], padX[playerIndex], AimingReticle.getXA(playerIndex));
      }
      return mouseXA();
   }

   /** AimingReticle.getYA for drawing, screen pixels. */
   public static int ya(int playerIndex) {
      if (!on()) {
         return AimingReticle.getYA(playerIndex);
      }
      if (pad(playerIndex)) {
         return blend(playerIndex, padPY[playerIndex], padY[playerIndex], AimingReticle.getYA(playerIndex));
      }
      return mouseYA();
   }

   /** AimingReticle.getX / getY for drawing, offscreen pixels. */
   public static int x(int playerIndex) {
      return (int)(xa(playerIndex) * Core.getInstance().getZoom(playerIndex));
   }

   public static int y(int playerIndex) {
      return (int)(ya(playerIndex) * Core.getInstance().getZoom(playerIndex));
   }

   private static long sampleFrame = Long.MIN_VALUE;
   private static int sampleX, sampleY;

   /** Once a frame: the render thread takes events in meanwhile, and every sprite of the cursor must stand at one place. */
   private static void sample() {
      long frame = SimCap.frameStartNs();
      if (frame != sampleFrame) {
         sampleFrame = frame;
         sampleX = org.lwjglx.input.Mouse.pzoptLatestX();
         sampleY = Core.getInstance().getScreenHeight() - org.lwjglx.input.Mouse.pzoptLatestY() - 1;
      }
   }

   /** Mouse.getXA / getYA for drawing: the newest pointer position the system had reported when this frame first asked. */
   public static int mouseXA() {
      if (!on() || Showcase.aimOverride) {
         return zombie.input.Mouse.getXA();
      }
      sample();
      return sampleX;
   }

   public static int mouseYA() {
      if (!on() || Showcase.aimOverride) {
         return zombie.input.Mouse.getYA();
      }
      sample();
      return sampleY;
   }

   // ---- the recorded cursor moved to the newest pointer position right before the render thread draws its frame ----
   // At the time the game thread records the cursor the newest position is as old as the last pump of system events, a few
   // microseconds or a whole frame, and an even hand movement came out uneven (measured: 1 frame in 9 was 4.5 ms behind).
   // The render thread takes the events in itself and moves the cursor's sprites, as CursorLatch does with the arrow.

   static final class Slot {
      Object state;
      long frame;
      int usedX, usedY, n;
      boolean move, capped, step, tint;
      float spread;
      TextureDraw[] draws = new TextureDraw[8];
      boolean[] world = new boolean[8]; // it also samples the world behind it
   }

   private static final Slot[] SLOTS = {new Slot(), new Slot(), new Slot(), new Slot()};
   private static Consumer<TextureDraw> inner;
   private static final Consumer<TextureDraw> LATCH = AimPointer::record;

   /**
    * Game thread: the modifier for one of the cursor's sprites, {@code own} being the one the game gives it (null: none).
    * The sprites were placed at {@link #xa} / {@link #ya}.
    */
   public static Consumer<TextureDraw> latch(Consumer<TextureDraw> own, int playerIndex) {
      if (!on() && !AimRig.running() || Showcase.aimOverride || pad(playerIndex)) {
         return own;
      }
      inner = own;
      return LATCH;
   }

   private static void record(TextureDraw texd) {
      if (inner != null) {
         inner.accept(texd);
      }
      Object state = zombie.core.SpriteRenderer.instance.states.getPopulating();
      long frame = SimCap.frameStartNs();
      synchronized (SLOTS) {
         Slot s = null;
         for (Slot c : SLOTS) {
            if (c.state == state) {
               s = c;
               break;
            }
            if (s == null || c.state == null && s.state != null || s.state != null && c.frame < s.frame) {
               s = c;
            }
         }
         if (s.state != state || s.frame != frame) {
            s.state = state;
            s.frame = frame;
            s.n = 0;
            s.move = on();
            s.capped = SimCap.activeNow();
            s.step = SimCap.stepNow();
            s.usedX = mouseXA();
            s.usedY = mouseYA();
         }
         s.spread = AimRig.spread;
         s.tint = AimRig.tint;
         if (s.n == s.draws.length) {
            s.draws = java.util.Arrays.copyOf(s.draws, s.n * 2);
            s.world = java.util.Arrays.copyOf(s.world, s.n * 2);
         }
         s.world[s.n] = inner != null;
         s.draws[s.n++] = texd;
      }
   }

   /** Render thread, lockStepRenderStep before the sprite replay of {@code renderState}. */
   public static void beforeReplay(Object renderState) {
      synchronized (SLOTS) {
         for (Slot s : SLOTS) {
            if (s.state != renderState || s.state == null) {
               continue;
            }
            int dx = 0, dy = 0;
            if (s.move) {
               org.lwjgl.glfw.GLFW.glfwPollEvents();
               AimRig.afterPump();
               dx = org.lwjglx.input.Mouse.pzoptLatestX() - s.usedX;
               dy = Core.getInstance().getScreenHeight() - org.lwjglx.input.Mouse.pzoptLatestY() - 1 - s.usedY;
               for (int i = 0; i < s.n; i++) {
                  move(s.draws[i], dx, dy, s.world[i]);
               }
            }
            AimRig.replayed(s, dx);
            java.util.Arrays.fill(s.draws, 0, s.n, null);
            s.state = null;
            s.n = 0;
         }
      }
   }

   /** A sprite moved by whole screen pixels; one that shows the world behind it reads it from its new place. Pure. */
   static void move(TextureDraw t, float dx, float dy, boolean world) {
      if (world && t.x1 != t.x0 && t.y3 != t.y0) {
         float du = dx * (t.tex1U1 - t.tex1U0) / (t.x1 - t.x0), dv = dy * (t.tex1V3 - t.tex1V0) / (t.y3 - t.y0);
         t.tex1U0 += du;
         t.tex1U1 += du;
         t.tex1U2 += du;
         t.tex1U3 += du;
         t.tex1V0 += dv;
         t.tex1V1 += dv;
         t.tex1V2 += dv;
         t.tex1V3 += dv;
      }
      t.x0 += dx;
      t.x1 += dx;
      t.x2 += dx;
      t.x3 += dx;
      t.y0 += dy;
      t.y1 += dy;
      t.y2 += dy;
      t.y3 += dy;
   }

   /** zombie.input.Mouse.update, after AimingReticle.update: the controllers' aim positions of this poll. */
   public static void afterPoll() {
      if (!SimCap.configured()) {
         return;
      }
      for (int i = 0; i < 4; i++) {
         padPX[i] = padX[i];
         padPY[i] = padY[i];
         if (pad(i)) {
            padX[i] = AimingReticle.getXA(i);
            padY[i] = AimingReticle.getYA(i);
         }
      }
   }

   private static int blend(int playerIndex, int prev, int last, int now) {
      return playerIndex == 0 ? blend(prev, last, now, SimInterp.lastAlpha) : now; // split screen is not interpolated
   }

   /** {@code alpha} of the way from the poll before the last to the last one; {@code now} when nothing is blended this frame. Pure. */
   static int blend(int prev, int last, int now, float alpha) {
      return alpha < 0.0F || last != now ? now : Math.round(prev + (last - prev) * Math.min(1.0F, alpha));
   }

   /** IsoReticle.render's end: true = its chance and penalty stay for the frames up to the next step. */
   public static boolean holdSpread(int playerIndex) {
      if (!on()) {
         return false;
      }
      held[playerIndex] = true;
      return true;
   }

   private static final java.util.ArrayList<zombie.iso.IsoObject> tinted = new java.util.ArrayList<>();

   /**
    * CombatManager.updateReticle (step), a window in the line of fire just highlighted "for one draw": the draw's own clear
    * (FBORenderObjectHighlight.clearHighlightOnceFlag) would leave it untinted until the next step, so that clear waits for it.
    */
   public static void holdTint(zombie.iso.IsoObject window) {
      if (on()) {
         window.setHighlightRenderOnce(false);
         tinted.add(window);
      }
   }

   /** SimCap, right before a step (or with the interval off): what the draw would have reset. */
   static void flushSpread() {
      for (int i = 0; i < tinted.size(); i++) {
         tinted.get(i).setHighlighted(false, true); // as clearHighlightOnceFlag
      }
      tinted.clear();
      for (int i = 0; i < 4; i++) {
         if (held[i]) {
            held[i] = false;
            IsoReticle r = IsoReticle.getInstance(i);
            if (r != null) {
               r.pzoptResetTargets();
            }
         }
      }
   }
}
