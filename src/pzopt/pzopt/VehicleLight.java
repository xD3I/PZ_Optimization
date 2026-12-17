package pzopt;

import java.util.IdentityHashMap;
import java.util.Iterator;
import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.model.ModelInstance.EffectLight;
import zombie.core.textures.ColorInfo;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.LightingJNI;
import zombie.network.GameServer;
import zombie.vehicles.BaseVehicle;

/**
 * {@code vehicleLightHold}: a moving vehicle's light without the flashing of its own headlights (2026-12-15).
 *
 * <p>Stock lights the vehicle model with the light of the square it stands on this frame, but the lighting engine
 * recomputes that light only ~10 times a second, with the headlights where they were at that moment. At 120 km/h the car
 * covers ~3 squares between two passes and drives into its own beam: its light climbs from the night's ambient to full
 * brightness over the pass and falls back in one frame at the next one, ten times a second. Here a vehicle that moves
 * takes its light (the ambient and the square's lights) from where it was when the pass landed, outside its beam as for
 * a parked car, and eases to it over the length of a pass. A vehicle that moved less than {@link #STILL} squares over the
 * last pass keeps the stock light. Game thread only.
 */
public final class VehicleLight {
   private VehicleLight() {
   }

   static final float STILL = 0.3f; // squares a pass: below it the car cannot reach its own beam
   static final float JUMP = 12f; // squares a pass: above it a teleport, taken at once
   static final int LIGHTS = 5; // the vehicle shader's

   private static final class Light {
      int id;
      final EffectLight l = new EffectLight();
      float fr, fg, fb, tr, tg, tb; // colour at the pass, colour to reach
   }

   private static final class State {
      int counter = Integer.MIN_VALUE;
      long passNs, seenNs;
      float easeNs = 1f;
      float x, y, z; // the vehicle when the pass landed
      boolean moving;
      final float[] from = new float[3], to = new float[3], now = new float[3];
      Light[] lights = new Light[LIGHTS], spare = new Light[LIGHTS];
      int n;

      State() {
         for (int i = 0; i < LIGHTS; i++) {
            this.lights[i] = new Light();
            this.spare[i] = new Light();
         }
      }
   }

   private static final IdentityHashMap<BaseVehicle, State[]> states = new IdentityHashMap<>();
   private static long lastPrune;

   public static boolean enabled() {
      return Config.VEHICLE_LIGHT_HOLD && Overrides.enabled() && !GameServer.server;
   }

   /**
    * ModelSlotRenderData.initModel: {@code info} holds the stock ambient on entry and the one to draw with on return;
    * true when the vehicle is moving and {@code lights} was filled in place of the square's lights.
    */
   public static boolean frame(BaseVehicle v, IsoGridSquare square, int player, ColorInfo info, EffectLight[] lights) {
      if (!enabled() || BaseVehicle.renderToTexture || player < 0 || player > 3) {
         return false;
      }
      long now = System.nanoTime();
      State[] byPlayer = states.get(v);
      if (byPlayer == null) {
         states.put(v, byPlayer = new State[4]);
      }
      State s = byPlayer[player];
      if (s == null) {
         s = byPlayer[player] = new State();
      }
      int counter = LightingJNI.getUpdateCounter(player);
      boolean stale = s.counter == Integer.MIN_VALUE || now - s.seenNs > 500_000_000L;
      s.seenNs = now;
      if (stale || counter != s.counter) {
         float dx = v.getX() - s.x, dy = v.getY() - s.y;
         float d2 = dx * dx + dy * dy;
         boolean snap = stale || d2 > JUMP * JUMP || Math.abs(v.getZ() - s.z) > 0.5f;
         boolean was = s.moving && !snap;
         s.moving = !snap && d2 > STILL * STILL;
         s.easeNs = snap ? 1f : Math.max(30e6f, Math.min(250e6f, now - s.passNs));
         if (!was) { // the light on screen until now was the stock one
            s.now[0] = s.to[0];
            s.now[1] = s.to[1];
            s.now[2] = s.to[2];
         }
         System.arraycopy(s.now, 0, s.from, 0, 3);
         s.to[0] = info.r;
         s.to[1] = info.g;
         s.to[2] = info.b;
         pass(s, v, square, player, was);
         s.counter = counter;
         s.passNs = now;
         s.x = v.getX();
         s.y = v.getY();
         s.z = v.getZ();
         if (now - lastPrune > 10_000_000_000L) {
            prune(now);
         }
      }
      if (!s.moving) {
         return false;
      }
      float t = Math.min(1f, (now - s.passNs) / s.easeNs);
      for (int i = 0; i < 3; i++) {
         s.now[i] = s.from[i] + (s.to[i] - s.from[i]) * t;
      }
      info.r = s.now[0];
      info.g = s.now[1];
      info.b = s.now[2];
      for (int i = 0; i < lights.length; i++) {
         if (i >= s.n) {
            lights[i].clear();
            continue;
         }
         Light a = s.lights[i];
         a.l.r = a.fr + (a.tr - a.fr) * t;
         a.l.g = a.fg + (a.tg - a.fg) * t;
         a.l.b = a.fb + (a.tb - a.fb) * t;
         lights[i].set(a.l.x, a.l.y, a.l.z, a.l.r, a.l.g, a.l.b, a.l.radius);
      }
      return true;
   }

   /** The square's lights at this pass; one already shown eases from its colour, a new one from black, a lost one to black. */
   private static void pass(State s, BaseVehicle v, IsoGridSquare square, int player, boolean ease) {
      Light[] old = s.lights, cur = s.spare;
      int oldN = s.n, n = 0;
      IsoGridSquare.ILighting lighting = square.lighting[player];
      IsoGameCharacter c = IsoCamera.getCameraCharacter();
      boolean seen = c != null && c.getVehicle() == v || lighting.bSeen() && lighting.bCouldSee(); // ModelManager.update's rule
      int count = seen ? Math.min(LIGHTS, lighting.resultLightCount()) : 0;
      for (int i = 0; i < count; i++) {
         IsoGridSquare.ResultLight r = lighting.getResultLight(i);
         Light a = cur[n++];
         a.id = r.id;
         a.l.set(r.x, r.y, r.z, r.r, r.g, r.b, r.radius);
         a.tr = r.r;
         a.tg = r.g;
         a.tb = r.b;
         a.fr = a.fg = a.fb = 0f;
         if (!ease) { // the vehicle just started moving: the stock lights were on it
            a.fr = r.r;
            a.fg = r.g;
            a.fb = r.b;
         }
         for (int j = 0; ease && j < oldN; j++) {
            if (old[j].id == a.id) {
               a.fr = old[j].l.r;
               a.fg = old[j].l.g;
               a.fb = old[j].l.b;
               break;
            }
         }
      }
      for (int j = 0; ease && j < oldN && n < LIGHTS; j++) {
         Light o = old[j];
         boolean kept = o.l.r + o.l.g + o.l.b <= 0.004f;
         for (int i = 0; i < count && !kept; i++) {
            kept = cur[i].id == o.id;
         }
         if (kept) {
            continue;
         }
         Light a = cur[n++];
         a.id = o.id;
         a.l.set(o.l.x, o.l.y, o.l.z, o.l.r, o.l.g, o.l.b, o.l.radius);
         a.fr = o.l.r;
         a.fg = o.l.g;
         a.fb = o.l.b;
         a.tr = a.tg = a.tb = 0f;
      }
      s.lights = cur;
      s.spare = old;
      s.n = n;
   }

   private static void prune(long now) {
      lastPrune = now;
      for (Iterator<State[]> it = states.values().iterator(); it.hasNext();) {
         boolean live = false;
         for (State s : it.next()) {
            live |= s != null && now - s.seenNs < 10_000_000_000L;
         }
         if (!live) {
            it.remove();
         }
      }
   }
}
