package pzopt;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import zombie.characters.CheatType;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

/**
 * Harness rig {@code liquid_tracks=in|out|here} (2026-12-23, liquidTracks): a pool of blood ({@code liquid_tracks_litres}, 1.5) and zombies that walk
 * through it, on their own feet, along both axes and back. in: the roomiest floor within 60 squares of the player; out: the same outdoors;
 * here: where the player stands, {@code liquid_tracks_at=x,y[,z]}: there (the route holds the player where {@code start=} put him: start beside the pool). {@code liquid_tracks_rain=S}: it rains from S seconds into the route on ({@code liquid_tracks_dry=S}: until then).
 * {@code liquid_tracks_crowd=N}: N zombies that keep walking across it. With {@code live_set=liquidTracks=false@S} the GPU sections carry .tracks / .none, and the log says what each half cost the game thread.
 */
final class LiquidTracksRig {
   private LiquidTracksRig() {
   }

   private static long startNs;
   private static int step, cx, cy, cz;
   private static String half = "";
   private static long gameNs, frames, moverNs, workerNs, marks, sinceNs;
   private static final int[] run = new int[4]; // free squares to the west, east, north, south of the pool
   private static final List<IsoZombie> walkers = new ArrayList<>();

   private static String mode() {
      return HarnessFlags.get("liquid_tracks", "").trim();
   }

   static void routeStart(long nowNs) {
      if (!mode().isEmpty()) {
         startNs = nowNs;
      }
   }

   private static double flag(String k, double d) {
      String v = HarnessFlags.get(k, "").trim();
      return v.isEmpty() ? d : Double.parseDouble(v);
   }

   private static boolean free(int x, int y, int z, IsoGridSquare like) {
      IsoGridSquare s = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      return s != null && s.getFloor() != null && s.isFree(false) && s.getRoom() == like.getRoom() && !s.isWaterSquare();
   }

   private static int reach(int x, int y, int z, int dx, int dy, IsoGridSquare like) {
      int n = 0;
      IsoGridSquare a = like;
      while (n < 8 && free(x + dx * (n + 1), y + dy * (n + 1), z, like)) {
         IsoGridSquare b = IsoWorld.instance.currentCell.getGridSquare(x + dx * (n + 1), y + dy * (n + 1), z);
         if (a.isBlockedTo(b)) {
            break;
         }
         a = b;
         n++;
      }
      return n;
   }

   private static boolean find(IsoPlayer p) {
      int px = (int)Math.floor(p.getX()), py = (int)Math.floor(p.getY()), pz = (int)Math.floor(p.getZ()), r = mode().equals("here") ? 0 : 60;
      double best = -1.0;
      String want = HarnessFlags.get("liquid_tracks_floor", "").trim(); // part of the floor's tile name
      java.util.HashMap<String, double[]> rooms = new java.util.HashMap<>();
      String[] at = HarnessFlags.get("liquid_tracks_at", "").split(","); // x,y[,z]: there
      if (at.length > 1) {
         px = Integer.parseInt(at[0].trim());
         py = Integer.parseInt(at[1].trim());
         pz = at.length > 2 ? Integer.parseInt(at[2].trim()) : pz;
         r = 0;
      }
      for (int y = py - r; y <= py + r; y++) {
         for (int x = px - r; x <= px + r; x++) {
            IsoGridSquare s = IsoWorld.instance.currentCell.getGridSquare(x, y, pz);
            if (s == null || r > 0 && (!s.isFree(false) || (s.getRoom() != null) != mode().equals("in"))) {
               continue;
            }
            String floor = s.getFloor() == null ? "" : s.getFloor().getSprite().getName();
            if (floor == null || !want.isEmpty() && r > 0 && !floor.contains(want)) {
               continue;
            }
            int w = reach(x, y, pz, -1, 0, s), e = reach(x, y, pz, 1, 0, s), n = reach(x, y, pz, 0, -1, s), so = reach(x, y, pz, 0, 1, s);
            double v = Math.min(w, 4) + Math.min(e, 7) + Math.min(n, 4) + Math.min(so, 7) - Math.hypot(x - px, y - py) * 0.05;
            rooms.merge((s.getRoom() == null ? "outdoors" : s.getRoom().getName() + "#" + System.identityHashCode(s.getRoom()) % 1000) + " " + floor, new double[] {v, x, y}, (o, q) -> q[0] > o[0] ? q : o);
            if (v > best) {
               best = v;
               cx = x;
               cy = y;
               cz = pz;
               run[0] = w;
               run[1] = e;
               run[2] = n;
               run[3] = so;
            }
         }
      }
      StringBuilder b = new StringBuilder("harness: liquid tracks: places:");
      rooms.entrySet().stream().sorted((o, q) -> Double.compare(q.getValue()[0], o.getValue()[0])).limit(40).forEach(o -> b.append(' ').append(o.getKey()).append('@').append((int)o.getValue()[1]).append(',').append((int)o.getValue()[2]).append(String.format(Locale.ROOT, "=%.0f;", o.getValue()[0])));
      Log.info(b.toString());
      return best >= 0.0;
   }

   private static void walker(int dx, int dy, int from) {
      ArrayList<IsoZombie> l = zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(cx + dx * from, cy + dy * from, cz, 1, null, 50);
      if (l != null) {
         for (IsoZombie z : l) {
            walkers.add(z); // (not useless: such zombies do not walk; the player is invisible to them)
         }
      }
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (startNs == 0L || p == null) {
         return;
      }
      double t = (nowNs - startNs) / 1e9;
      halves(nowNs);
      if (step == 0) {
         step = 1;
         p.getCheats().set(CheatType.INVISIBLE, true);
         p.getCheats().set(CheatType.GOD_MODE, true);
         if (!find(p)) {
            Log.warn("harness: liquid tracks: no place");
            startNs = 0L;
            return;
         }
         IsoGridSquare s = IsoWorld.instance.currentCell.getGridSquare(cx, cy, cz);
         Log.info("harness: liquid tracks: pool at " + cx + "," + cy + "," + cz + " (" + (s.getRoom() == null ? "outdoors" : s.getRoom().getName()) + ", floor " + s.getFloor().getSprite().getName() + "), free " + java.util.Arrays.toString(run));
      }
      if (step == 1 && t > 2.0) {
         step = 2;
         Liquid.pour(cx + 0.5F, cy + 0.5F, (float)flag("liquid_tracks_litres", 1.5));
         walker(-1, 0, Math.min(2, run[0]));
         walker(0, -1, Math.min(2, run[2]));
      }
      if (step == 2 && t > 4.0) {
         step = 3;
         for (int i = 0; i < walkers.size(); i++) {
            walkers.get(i).pathToLocation(i == 0 ? cx + run[1] : cx, i == 0 ? cy : cy + run[3], cz);
         }
      }
      crowd(t);
      double rain = flag("liquid_tracks_rain", -1.0), dry = flag("liquid_tracks_dry", -1.0);
      if (rain >= 0.0 && step == 3 && t > rain) {
         step = 4;
         Scene.weather("rain", -1F);
         Log.info("harness: liquid tracks: rain epoch_ms=" + System.currentTimeMillis());
      }
      if (dry >= 0.0 && step == 4 && t > dry) {
         step = 5;
         Scene.weather("clear", -1F);
         Log.info("harness: liquid tracks: rain over epoch_ms=" + System.currentTimeMillis());
      }
   }

   private static final List<IsoZombie> crowd = new ArrayList<>();
   private static double crowdAt = 2.0, crowdSaid;
   private static int crowdSent;

   /** liquid_tracks_crowd=N: N zombies within 9 squares of the pool, each sent to the other side of it as soon as it stands (a new way before that is lost). */
   private static void crowd(double t) {
      int n = (int)flag("liquid_tracks_crowd", 0.0);
      if (n == 0 || t < crowdAt) {
         return;
      }
      crowdAt = t + 0.5;
      java.util.Random rng = new java.util.Random(7 + crowd.size());
      for (int i = 0; crowd.size() < n && i < n * 4; i++) {
         double a = rng.nextDouble() * Math.PI * 2.0, r = 3.0 + rng.nextDouble() * 6.0;
         int x = cx + (int)Math.round(Math.cos(a) * r), y = cy + (int)Math.round(Math.sin(a) * r);
         IsoGridSquare s = IsoWorld.instance.currentCell.getGridSquare(x, y, cz);
         ArrayList<IsoZombie> l = s == null || !s.isFree(false) ? null : zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(x, y, cz, 1, null, 50);
         if (l != null) {
            crowd.addAll(l);
         }
      }
      int sent = 0;
      for (IsoZombie z : crowd) {
         if (!z.isDead() && z.getCurrentSquare() != null && z.getCurrentState() == zombie.ai.states.ZombieIdleState.instance()) {
            z.pathToLocation(Math.round(2 * cx - z.getX() + rng.nextFloat() * 2F - 1F), Math.round(2 * cy - z.getY() + rng.nextFloat() * 2F - 1F), cz);
            sent++;
         }
      }
      crowdSent += sent;
      if (t > crowdSaid + 5.0) {
         crowdSaid = t;
         Log.info("harness: liquid tracks: crowd of " + crowd.size() + ", " + crowdSent + " times sent across the pool by " + String.format(Locale.ROOT, "%.1f", t) + " s");
      }
   }

   private static void halves(long nowNs) {
      String h = Config.LIQUID_TRACKS ? ".tracks" : ".none";
      if (h.equals(half)) {
         return;
      }
      say(nowNs);
      half = Liquid.tag = h;
      sinceNs = nowNs;
      gameNs = Liquid.gameNs;
      frames = Liquid.gameFrames;
      moverNs = GroundMovers.gatherNs;
      workerNs = GroundMovers.workerNs;
      marks = LiquidTracks.marks;
   }

   private static void say(long nowNs) {
      long n = Liquid.gameFrames - frames;
      if (!half.isEmpty() && n > 0) {
         Log.info(String.format(Locale.ROOT, "harness: liquid tracks: %s for %.1f s, %d frames: game thread %.2f us a frame in the liquid and %.2f in the movers, their worker %.0f us a second, %.0f marks a second, %d pages in use; %s",
            half, (nowNs - sinceNs) / 1e9, n, (Liquid.gameNs - gameNs) / 1e3 / n, (GroundMovers.gatherNs - moverNs) / 1e3 / n, (GroundMovers.workerNs - workerNs) / 1e3 / ((nowNs - sinceNs) / 1e9),
            (LiquidTracks.marks - marks) / ((nowNs - sinceNs) / 1e9), LiquidTracks.used, LiquidTracks.stats()));
      }
   }

   static void end() {
      if (startNs != 0L) {
         say(System.nanoTime());
      }
   }
}
