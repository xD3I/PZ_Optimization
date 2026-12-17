package pzopt;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import org.joml.Vector3f;
import zombie.ZomboidFileSystem;
import zombie.characters.IsoGameCharacter.TorchInfo;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.LightingJNI;
import zombie.vehicles.BaseVehicle;

/**
 * devVehicleLight: the light player 0's vehicle is drawn with, every frame (pzopt-vehiclelight.out).
 *
 * <p>{@code F epoch_ms counter x y sqx sqy ambR ambG ambB n id,x,y,r,g,b,radius,flags;... S r g b}: the model's ambient (after
 * {@code vehicleLightHold}), its square's result lights, and the ambient stock would draw it with. {@code P epoch_ms counter x y dirx diry torches=id,x,y;... profile}: when the
 * lighting engine's counter moved, the floor light (max channel, 0-255) of the squares 10 behind to 14 ahead of the car.
 */
public final class VehicleLightLog {
   private VehicleLightLog() {
   }

   public static final boolean ON = Config.DEV_VEHICLE_LIGHT;
   private static BufferedWriter out;
   private static int lastCounter = Integer.MIN_VALUE;
   private static int lines;

   private static final zombie.core.textures.ColorInfo stock = new zombie.core.textures.ColorInfo();

   /** What stock would draw the vehicle with this frame. */
   private static void square(IsoGridSquare sq, BaseVehicle v) {
      sq.interpolateLight(stock, v.getX() - sq.getX(), v.getY() - sq.getY());
   }

   /** Game thread, ModelSlotRenderData.initModel once the vehicle's ambient is known. */
   public static void frame(BaseVehicle v, int player, float r, float g, float b) {
      IsoPlayer p = IsoPlayer.players[0];
      IsoGridSquare sq = v.getCurrentSquare();
      if (player != 0 || p == null || p.getVehicle() != v || sq == null) {
         return;
      }
      try {
         if (out == null) {
            out = new BufferedWriter(new FileWriter(new File(ZomboidFileSystem.instance.getCacheDir(), "pzopt-vehiclelight.out")), 1 << 16);
         }
         long now = System.currentTimeMillis();
         int counter = LightingJNI.getUpdateCounter(0);
         StringBuilder s = new StringBuilder(256);
         if (counter != lastCounter) {
            lastCounter = counter;
            Vector3f d = v.getForwardVector(new Vector3f());
            s.append(String.format(java.util.Locale.ROOT, "P %d %d %.2f %.2f %.3f %.3f torches=", now, counter, v.getX(), v.getY(), d.x, d.z));
            ArrayList<TorchInfo> ts = LightingJNI.pzoptTorches();
            for (int i = 0; i < ts.size(); i++) {
               TorchInfo t = ts.get(i);
               if (Math.abs(t.x - v.getX()) + Math.abs(t.y - v.getY()) < 12f) {
                  s.append(String.format(java.util.Locale.ROOT, "%d,%.2f,%.2f;", t.id, t.x, t.y));
               }
            }
            for (int k = -10; k <= 14; k++) {
               IsoGridSquare q = IsoWorld.instance.currentCell.getGridSquare(
                  (int)Math.floor(v.getX() + d.x * k), (int)Math.floor(v.getY() + d.z * k), sq.getZ());
               int c = q == null ? 0 : q.getVertLight(0, 0);
               s.append(' ').append(q == null ? -1 : Math.max(c & 255, Math.max(c >> 8 & 255, c >> 16 & 255)));
            }
            s.append('\n');
         }
         s.append(String.format(java.util.Locale.ROOT, "F %d %d %.3f %.3f %d %d %.3f %.3f %.3f ", now, counter, v.getX(), v.getY(), sq.getX(), sq.getY(), r, g, b));
         IsoGridSquare.ILighting l = sq.lighting[0];
         int n = l.resultLightCount();
         s.append(n).append(' ');
         for (int i = 0; i < n; i++) {
            IsoGridSquare.ResultLight x = l.getResultLight(i);
            s.append(String.format(java.util.Locale.ROOT, "%d,%d,%d,%.2f,%.2f,%.2f,%d,%d;", x.id, x.x, x.y, x.r, x.g, x.b, x.radius, x.flags));
         }
         square(sq, v);
         s.append(String.format(java.util.Locale.ROOT, " S %.3f %.3f %.3f\n", stock.r, stock.g, stock.b));
         out.write(s.toString());
         if ((++lines & 127) == 0) {
            out.flush();
         }
      } catch (java.io.IOException e) {
         Log.warn("devVehicleLight: " + e);
      }
   }
}
