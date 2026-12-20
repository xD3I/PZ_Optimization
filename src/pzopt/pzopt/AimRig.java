package pzopt;

import java.util.Locale;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.inventory.types.HandWeapon;

/**
 * Harness rig for the cursor while aiming (2026-12-19): {@code --flag aim_rig=<px/s>} stands the player still with a loaded gun
 * ({@code aim_rig_gun}, Base.Pistol) and the right button held while the pointer runs left and right across the screen at that
 * speed. The pointer is moved where the system's mouse events arrive (after each glfwPollEvents, at the position of that
 * moment), so the game reads and draws it as it would a hand's. {@code aim_rig_alt_ms=N} switches the cursor fix
 * (pzopt.AimPointer) on and off every N ms; {@code aim_rig_at=window} (with {@code find=window}) keeps the pointer on that window
 * instead, for the red tint of a window in the line of fire; {@code aim_rig_fix=false} leaves it off. One row per presented frame in
 * pzopt-aimrig.out, read by harness/aimcursor.py.
 */
public final class AimRig {
   private AimRig() {
   }

   private static volatile boolean running;
   private static volatile float speed;
   private static volatile long t0;
   private static boolean read, fix = true;
   private static long altNs;
   private static int left, right, row;
   private static java.io.Writer out;
   private static long lastFlush;

   static boolean active() {
      return !HarnessFlags.get("aim_rig", "").isBlank();
   }

   /** pzopt.AimPointer is in use: always outside the rig. */
   static boolean fixOn() {
      return !running || fix && (altNs == 0L || (SimCap.frameStartNs() - t0) / altNs % 2L == 0L);
   }

   private static zombie.iso.objects.IsoWindow target;
   private static volatile int targetX, targetY;

   /** The middle of the pane, in window pixels. */
   private static void track() {
      float x = target.getX() + (target.isNorth() ? 0.5F : 0.0F), y = target.getY() + (target.isNorth() ? 0.0F : 0.5F), z = target.getZ() + 0.4F;
      float zoom = Core.getInstance().getZoom(0);
      targetX = (int)(zombie.iso.IsoUtils.XToScreenExact(x, y, z, 0) / zoom);
      targetY = (int)(zombie.iso.IsoUtils.YToScreenExact(x, y, z, 0) / zoom);
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (read) {
         if (target != null) {
            track();
         }
         return;
      }
      boolean window = "window".equals(HarnessFlags.get("aim_rig_at", ""));
      if (active() && window && Harness.foundWindow == null) {
         return; // find=window looks for it at the route start
      }
      read = true;
      if (!active()) {
         return;
      }
      speed = Float.parseFloat(HarnessFlags.get("aim_rig", "2000"));
      fix = Boolean.parseBoolean(HarnessFlags.get("aim_rig_fix", "true"));
      altNs = Long.parseLong(HarnessFlags.get("aim_rig_alt_ms", "0")) * 1_000_000L;
      p.setGodMod(true);
      if (p.getInventory().AddItem(HarnessFlags.get("aim_rig_gun", "Base.Pistol")) instanceof HandWeapon w) {
         w.setCurrentAmmoCount(w.getMaxAmmo());
         w.setRoundChambered(true);
         p.setPrimaryHandItem(w);
         p.setSecondaryHandItem(w.isTwoHandWeapon() ? w : null);
      }
      int width = Core.getInstance().getScreenWidth();
      left = width / 5;
      right = width - left;
      row = Core.getInstance().getScreenHeight() / 3;
      if (window) {
         target = Harness.foundWindow;
         track();
         Log.info("harness: aim rig: at the window " + target.getX() + "," + target.getY() + "," + target.getZ() + ", pointer " + targetX + "," + targetY);
      }
      t0 = nowNs;
      running = true;
      Showcase.holdButtons = true;
      Log.info("harness: aim rig: " + speed + " px/s between " + left + " and " + right + ", fix " + fix + ", alternating every " + altNs / 1_000_000L + " ms");
   }

   /** The pointer's place at a time: back and forth at an even speed. */
   static double at(long ns, long t0, float speed, int left, int right) {
      double way = (ns - t0) / 1e9 * speed % (2.0 * (right - left));
      return way <= right - left ? left + way : 2.0 * right - left - way;
   }

   /** Render thread, right after glfwPollEvents. */
   public static void afterPump() {
      if (running && target != null) {
         org.lwjglx.input.Mouse.pzoptMoveTo(targetX, targetY);
      } else if (running) {
         org.lwjglx.input.Mouse.pzoptMoveTo((int)at(System.nanoTime(), t0, speed, left, right), row);
      }
   }

   static boolean tint; // the window aimed at was drawn red in the frame being recorded (game thread)
   static float spread; // the crosshair's arms in the frame being recorded (game thread)

   static boolean running() {
      return running;
   }

   /** FBORenderCell, right before this frame's highlights are drawn (their clear runs before the crosshair's draw). */
   public static void highlights() {
      tint = target != null && target.isHighlighted();
   }

   /** IsoReticle.render: how far the crosshair's arms stand from the middle. */
   public static void spread(float px) {
      spread = px;
   }

   private static boolean pending, pFix, pCapped, pStep, pTint;
   private static int px, pMoved;
   private static float pSpread;

   /** Render thread: this frame's cursor is drawn at its recorded place moved by {@code dx}. */
   static void replayed(AimPointer.Slot s, int dx) {
      if (running) {
         pending = true;
         pFix = s.move || !s.capped;
         pCapped = s.capped;
         pStep = s.step;
         px = s.usedX + dx;
         pMoved = dx;
         pSpread = s.spread;
         pTint = s.tint;
      }
   }

   /** Render thread, right after the buffer swap: one row for the frame that just went to the screen. */
   public static void swapped() {
      if (!running || !pending) {
         return;
      }
      pending = false;
      try {
         long now = System.nanoTime();
         if (out == null) {
            out = new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-aimrig.out"), false));
            out.write("# swap_us fix capped step x moved spread pointer_x tint\n");
         }
         out.write(String.format(Locale.ROOT, "%d %d %d %d %d %d %.2f %.1f %d\n", now / 1000L, pFix ? 1 : 0, pCapped ? 1 : 0, pStep ? 1 : 0, px, pMoved, pSpread, target != null ? targetX : at(now, t0, speed, left, right), pTint ? 1 : 0));
         if (now - lastFlush > 1_000_000_000L) {
            lastFlush = now;
            out.flush();
         }
      } catch (java.io.IOException e) {
         Log.warn("harness: aim rig: " + e);
         running = false;
      }
   }
}
