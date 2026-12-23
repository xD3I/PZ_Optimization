package pzopt;

import java.util.Locale;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;

/**
 * Harness rig {@code liquid_rig=waters} (2026-12-23, liquidWaters): the player stands at the water nearest to the run's {@code start=}
 * ({@code waters_stand=x,y,z}: there) and every {@code waters_step} (8) s the next of {@code waters_steps} (separated by commas) begins, a list of
 * words separated by colons: {@code on} / {@code off} (liquidWaters alone) / {@code stock} (no liquid at all), {@code z0.5} the zoom, {@code h22} the hour,
 * {@code rain} / {@code storm} / {@code nightrain} / {@code clear} the weather; {@code w0.4} the game's wind, {@code air0} liquidWindPct, {@code v10} devLiquidView; {@code taint} (a litre of blood into the water, the same into the nearest deep
 * puddle), {@code blood} (wounds over the water and the puddle), {@code body} (somebody falls in), {@code wade} (the player walks along the bank through the shallows), {@code away} (the player is
 * 150 squares off for this step). A line {@code harness: waters: step ... epoch_ms= ns=} each; harness/liquid-waters.py cuts the pictures and the GPU sections by them.
 */
final class LiquidWatersRig {
   private LiquidWatersRig() {
   }

   private static String[] steps;
   private static double step;
   private static long startNs;
   private static int phase = -1, done;
   private static float sx, sy, tx, ty, px, py; // the stand, the water aimed at, the puddle
   private static int z;
   private static boolean was, placed, ground;
   private static int rain;
   private static String words = "";

   static void routeStart(long nowNs) {
      steps = HarnessFlags.get("waters_steps", "off,on,taint,on").trim().split("[, ]+");
      step = Double.parseDouble(HarnessFlags.get("waters_step", "8").trim());
      startNs = nowNs;
      ground = Config.LIQUID_GROUND;
      rain = Config.LIQUID_RAIN;
   }

   private static IsoGridSquare sq(int x, int y) {
      return IsoWorld.instance.currentCell.getGridSquare(x, y, z);
   }

   private static boolean water(int x, int y) {
      IsoGridSquare s = sq(x, y);
      return s != null && s.has(IsoFlagType.water);
   }

   private static int around(int x, int y) {
      int n = 0;
      for (int k = 0; k < 25; k++) {
         n += water(x + k % 5 - 2, y + k / 5 - 2) ? 1 : 0;
      }
      return n;
   }

   private static boolean find(IsoPlayer p) {
      z = p.getZi();
      String[] at = HarnessFlags.get("waters_stand", "").trim().split(",");
      double best = 1e9;
      if (at.length > 1) {
         sx = Float.parseFloat(at[0]);
         sy = Float.parseFloat(at[1]);
         z = at.length > 2 ? Integer.parseInt(at[2].trim()) : z;
         best = 0.0;
      }
      for (int y = p.getYi() - 45; y <= p.getYi() + 45 && at.length < 2; y++) {
         for (int x = p.getXi() - 45; x <= p.getXi() + 45; x++) {
            IsoGridSquare s = sq(x, y);
            double d = Math.hypot(x - p.getX(), y - p.getY());
            if (d < best && s != null && s.TreatAsSolidFloor() && !water(x, y) && !s.isSolid() && !s.isSolidTrans() && s.getTree() == null && (around(x + 3, y) > 14 || around(x, y + 3) > 14 || around(x - 3, y) > 14 || around(x, y - 3) > 14)) {
               best = d;
               sx = x + 0.5F;
               sy = y + 0.5F;
            }
         }
      }
      double most = 0.0;
      for (int y = (int)sy - 5; y <= (int)sy + 5; y++) {
         for (int x = (int)sx - 5; x <= (int)sx + 5; x++) {
            double w = water(x, y) ? around(x, y) - 1.2 * Math.abs(Math.hypot(x + 0.5 - sx, y + 0.5 - sy) - 3.0) : 0.0;
            if (w > most) {
               most = w;
               tx = x + 0.5F;
               ty = y + 0.5F;
            }
         }
      }
      Log.info(String.format(Locale.ROOT, "harness: waters: the player at %.1f,%.1f,%d (%s), water aimed at %.1f,%.1f with %d of 25 squares of it round it", sx, sy, z, sq((int)sx, (int)sy) == null || sq((int)sx, (int)sy).getRoom() == null ? "no room" : sq((int)sx, (int)sy).getRoom().getName(), tx, ty,
         around((int)tx, (int)ty)));
      return best < 1e9 && most > 0.0;
   }

   /** The deepest puddle on land beside the player. */
   private static boolean puddle() {
      float most = 2F;
      for (int i = 0; i < 60 * 60; i++) {
         float x = sx - 6F + (i % 60) * 0.2F, y = sy - 6F + (i / 60) * 0.2F, d = water((int)x, (int)y) || sq((int)x, (int)y) == null || !sq((int)x, (int)y).has(IsoFlagType.exterior) ? 0F : LiquidGroundGlsl.depth(Liquid.groundLevel(null), x, y);
         if (d > most) {
            most = d;
            px = x;
            py = y;
         }
      }
      Log.info(String.format(Locale.ROOT, "harness: waters: puddle at %.1f,%.1f, %.1f mm", px, py, most));
      return most > 2F;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (startNs == 0L || p == null || steps.length == 0) {
         return;
      }
      if (!placed) {
         placed = true;
         if (!find(p)) {
            Log.warn("harness: waters: no water within 45 squares");
            steps = new String[0];
            return;
         }
         stand(p);
         startNs = nowNs + 2_500_000_000L;
      }
      double t = (nowNs - startNs) / 1e9;
      int i = (int)Math.floor(t / step);
      if (t < 0) {
         return;
      }
      if (i != phase) {
         end();
         phase = i;
         if (i < steps.length) {
            begin(steps[i], p);
         } else {
            words = "";
         }
      }
      double at = t - i * step;
      if (has("wade")) {
         Nav.frame(p, nowNs);
         if (Nav.status() != Nav.WALKING) {
            float most = -1F, bx = sx, by = sy;
            for (int y = (int)sy - 6; y <= (int)sy + 6; y++) {
               for (int x = (int)sx - 6; x <= (int)sx + 6; x++) {
                  float deep = LiquidWaters.deep(x + 0.5F, y + 0.5F), far = (float)Math.hypot(x + 0.5F - p.getX(), y + 0.5F - p.getY());
                  if (!water(x, y) && far > 1.5F && Math.min(far, 5F) + (deep > 0F ? 9F : 0F) > most && Nav.canStandClear(x + 0.5F, y + 0.5F, z)) {
                     most = Math.min(far, 5F) + (deep > 0F ? 9F : 0F);
                     bx = x + 0.5F;
                     by = y + 0.5F;
                  }
               }
            }
            Nav.go(p, bx, by, z, "waters");
         }
      }
      if (done == 0 && at > 0.8) {
         done = 1;
         if (has("taint")) {
            float litres = Float.parseFloat(HarnessFlags.get("waters_litres", "1").trim());
            Log.info("harness: waters: taint " + LiquidWaters.taint(tx, ty, z, litres) + " at " + tx + "," + ty);
            if (puddle()) {
               Liquid.ink(px, py, 1F, litres / 0.636F);
            }
         }
         if (has("blood")) {
            LiquidRig.gore(p.getCell(), tx, ty, z, 0.8F, 0.4F, -0.6F, 5);
            LiquidRig.gore(p.getCell(), sx + (tx - sx) * 0.3F, sy + (ty - sy) * 0.3F, z, 0.6F, (tx - sx) * 0.6F, (ty - sy) * 0.6F, 5);
            if (puddle()) {
               LiquidRig.gore(p.getCell(), px, py, z, 0.6F, 0F, 0F, 5);
            }
         }
         if (has("body")) {
            Liquid.plungeNext = new float[] {tx, ty};
         }
      }
   }

   private static void stand(IsoPlayer p) {
      p.teleportTo(sx, sy, z);
      p.setX(sx);
      p.setY(sy);
      p.setDirectionAngle((float)Math.toDegrees(Math.atan2(ty - sy, tx - sx)));
   }

   private static boolean has(String w) {
      return (":" + words + ":").contains(":" + w + ":");
   }

   private static void begin(String s, IsoPlayer p) {
      if (has("away") || has("wade")) {
         Nav.cancel();
         stand(p);
      }
      words = s;
      done = 0;
      for (String w : s.split(":")) {
         switch (w) {
            case "on", "off", "stock" -> {
               Config.LIQUID_WATERS = w.equals("on");
               Config.LIQUID_BLOOD = !w.equals("stock");
               Config.LIQUID_GROUND = ground && Config.LIQUID_BLOOD;
               Config.LIQUID_RAIN = Config.LIQUID_BLOOD ? rain : 0;
            }
            case "rain", "storm", "nightrain", "clear" -> Scene.weather(w, -1F);
            case "away" -> p.teleportTo(sx - 150F, sy, 0);
            default -> {
               if (w.matches("z[0-9.]+")) {
                  zombie.core.Core.getInstance().offscreenBuffer.setZoomAndTargetZoom(p.getIndex(), Float.parseFloat(w.substring(1)));
               } else if (w.matches("w[0-9.]+")) { // the game's wind, 0..1
                  var cm = zombie.iso.weather.ClimateManager.getInstance();
                  cm.getClimateFloat(zombie.iso.weather.ClimateManager.FLOAT_WIND_INTENSITY).setOverride(Float.parseFloat(w.substring(1)), 1F);
               } else if (w.matches("air[0-9]+")) { // liquidWindPct
                  Config.LIQUID_WIND_PCT = Integer.parseInt(w.substring(3));
               } else if (w.matches("v[0-9]+")) { // devLiquidView (10: the field in the waters' picture)
                  Config.DEV_LIQUID_VIEW = Integer.parseInt(w.substring(1));
               } else if (w.matches("h[0-9.]+")) {
                  Scene.weather(null, Float.parseFloat(w.substring(1)));
               }
            }
         }
      }
      Log.info(String.format(Locale.ROOT, "harness: waters: step %d %s epoch_ms=%d ns=%d", phase, s, System.currentTimeMillis(), System.nanoTime()));
   }

   static void end() {
      if (phase >= 0 && !words.isEmpty()) {
         Log.info(String.format(Locale.ROOT, "harness: waters: end %d %s, blood %.3f mm at the water aimed at; %s", phase, words, LiquidWatersGpu.blood((int)tx, (int)ty), Liquid.stats().replace('\n', ' ')));
      }
   }
}
