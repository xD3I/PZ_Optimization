package pzopt;

import java.util.Locale;
import zombie.characters.IsoPlayer;
import zombie.characters.SurvivorDesc;
import zombie.core.ImmutableColor;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoDirections;
import zombie.scripting.objects.ItemBodyLocation;

/**
 * Harness rig {@code hair_rig=m:Messy,f:Long,m:Bald:Full,m:Messy::Base.Hat_BaseballCap} (2026-12-22, realHair): the player where the run starts, one look after the
 * other ({@code <m|f>:<hair style>[:<beard style>[:<hat>]]}), each seen from {@code hair_rig_faces} (SE,E,NW: SE looks into the camera), with the game's hair and with the
 * cards at the same spot and in the same pose. A line {@code harness: hair: look=... face=... real=0|1 epoch_ms=} for every picture; harness/realhair/sheet.py cuts them out of
 * a devCapture. {@code hair_rig_zoom=<looks>} after those: each look with the cards while the zoom moves from 0.25 to 0.75 (SE) and back (NW), every frame of it taken; a line
 * {@code harness: hair: zoom look=... to=... epoch_ms=zoom ...} per move (harness/realhair/zoommotion.py). {@code hair_rig_colour=r,g,b} for one hair colour, else five in turn.
 * {@code hair_rig_free=<s>} (2026-12-23, realHairPhysics): only the looks, each for so many seconds; what moves the player is another rig's (explore=walk | circle), running with
 * {@code hair_rig_run=true}; devCapture takes its own pictures. {@code hair_rig_wind=0,0.5,...}: the wind of each look in turn (Scene's wind=). {@code hair_rig_nobag=true}: without what the player carries on the back.
 */
final class HairRig {
   private static final float[] LEAN = new float[3];
   private static final double[] sum = new double[4];
   private static long said;
   private static final double FREE = Double.parseDouble(HarnessFlags.get("hair_rig_free", "0"));

   private static final float[][] COLOURS = {{0.36F, 0.24F, 0.14F}, {0.16F, 0.13F, 0.11F}, {0.83F, 0.67F, 0.42F}, {0.55F, 0.27F, 0.13F}, {0.70F, 0.69F, 0.67F}};
   private static final double SETTLE = 0.9, TURN = 0.55, HOLD = 0.35;
   private static String[] looks; // null = flags not read yet
   private static IsoDirections[] faces;
   private static long startNs;
   private static int look = -1, shot = -1;
   private static InventoryItem hat;

   private static final double ZOOM_OUT = 1.5, ZOOM_IN = 3.3, MOVE = 0.8, ZOOM_EACH = 4.3; // a look's seconds: the two moves, how long each is filmed
   private static final int ZOOM_FRAMES = 1500; // (all of them wait in memory for the disk)
   private static String[] zoomLooks = {};
   private static int zoomLook = -1, zoomed;
   private static StringBuilder zoomLog;
   private static volatile boolean filming; // every frame for FrameCapture
   private static int filmed;

   private static volatile long shotNs; // the next picture for FrameCapture, 0 = none

   private HairRig() {
   }

   static void routeStart(long nowNs) {
      startNs = nowNs + 1_500_000_000L;
   }

   /** Render thread, FrameCapture: whether this frame is one of the rig's pictures (one a line of the log, in the same order). */
   static boolean takeShot(long nowNs) {
      if (filming && filmed < ZOOM_FRAMES) {
         filmed++;
         return true;
      }
      long at = shotNs;
      if (at == 0L || nowNs < at) {
         return false;
      }
      shotNs = 0L;
      return true;
   }

   static boolean free() {
      return FREE > 0.0;
   }

   static boolean active() {
      return looks == null ? !HarnessFlags.get("hair_rig", "").isBlank() : looks.length > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (looks == null) {
         String s = HarnessFlags.get("hair_rig", "").trim();
         looks = s.isEmpty() ? new String[0] : s.split("[, ]+");
         String z = HarnessFlags.get("hair_rig_zoom", "").trim();
         zoomLooks = z.isEmpty() ? zoomLooks : z.split("[, ]+");
         String[] f = HarnessFlags.get("hair_rig_faces", "SE,E,NW").trim().split("[, ]+");
         faces = new IsoDirections[f.length];
         for (int i = 0; i < f.length; i++) {
            faces[i] = IsoDirections.valueOf(f[i]);
         }
      }
      if (looks.length == 0 || p == null || startNs == 0L) {
         return;
      }
      if (FREE > 0.0) {
         int i = (int)Math.min(looks.length - 1, Math.max(0.0, (nowNs - startNs) / 1e9 / FREE));
         p.setForceRun("true".equals(HarnessFlags.get("hair_rig_run", "")));
         if (i != look) {
            look = i;
            Config.REAL_HAIR = true;
            wear(p, looks[i], i);
            if ("true".equals(HarnessFlags.get("hair_rig_nobag", ""))) {
               p.setClothingItem_Back(null);
               p.resetModelNextFrame();
            }
            String[] w = HarnessFlags.get("hair_rig_wind", "").trim().split("[, ]+");
            if (!w[0].isEmpty()) {
               Scene.wind = Float.parseFloat(w[Math.min(i, w.length - 1)]);
            }
            Log.info("harness: hair: free look=" + looks[i] + " wind=" + w[Math.min(i, w.length - 1)] + " epoch_ms=" + System.currentTimeMillis());
         }
         if (HairPhysics.lean(p, LEAN)) {
            sum[0] += LEAN[0];
            sum[1] += LEAN[1];
            sum[2] += LEAN[2];
            if (++sum[3] > 1.0 && nowNs - said > 2_000_000_000L) {
               Log.info(String.format(java.util.Locale.ROOT, "harness: hair: lean %.4f m, wet %.2f, wind %.2f m/s, %d drops off the tips, over %.0f frames", sum[0] / sum[3], sum[1] / sum[3], sum[2] / sum[3], HairPhysics.tips, sum[3]));
               java.util.Arrays.fill(sum, 0.0);
               said = nowNs;
            }
         }
         return;
      }
      double each = SETTLE + faces.length * (TURN + 2 * HOLD), t = (nowNs - startNs) / 1e9;
      int i = (int)Math.floor(t / each);
      if (i >= looks.length) {
         zoomMotion(p, t - looks.length * each);
         return;
      }
      if (t < 0) {
         return;
      }
      if (i != look) {
         look = i;
         shot = -1;
         wear(p, looks[i], i);
      }
      double at = t - i * each - SETTLE;
      int f = Math.max(0, Math.min(faces.length - 1, (int)Math.floor(at / (TURN + 2 * HOLD))));
      p.setDir(faces[f]);
      double in = at - f * (TURN + 2 * HOLD) - TURN;
      boolean real = in >= HOLD;
      Config.REAL_HAIR = real || at < 0; // (before the first picture: on, so that the cards load)
      int k = in < 0 || at < 0 ? -1 : f * 2 + (real ? 1 : 0);
      if (k >= 0 && k != shot) {
         shot = k;
         shotNs = nowNs + 150_000_000L;
         Log.info(String.format(Locale.ROOT, "harness: hair: look=%s face=%s real=%d until_ms=%d epoch_ms=%d", looks[i], faces[f], real ? 1 : 0, (long)(HOLD * 1000), System.currentTimeMillis()));
      }
   }

   private static void zoomMotion(IsoPlayer p, double t) {
      int i = (int)Math.floor(t / ZOOM_EACH);
      if (i >= zoomLooks.length) {
         filming = false;
         return;
      }
      zombie.core.Core core = zombie.core.Core.getInstance();
      if (i != zoomLook) {
         zoomLook = i;
         zoomed = 0;
         Config.REAL_HAIR = true;
         wear(p, zoomLooks[i], i);
      }
      double in = t - i * ZOOM_EACH;
      p.setDir(in < ZOOM_OUT + MOVE + 0.1 ? IsoDirections.SE : IsoDirections.NW);
      int move = in >= ZOOM_IN ? 2 : in >= ZOOM_OUT ? 1 : 0;
      if (move > zoomed && core.offscreenBuffer != null) {
         zoomed = move;
         core.offscreenBuffer.setTargetZoom(p.getIndex(), move == 1 ? 0.75F : 0.25F);
         zoomLog = new StringBuilder("harness: hair: zoom look=" + zoomLooks[i] + " face=" + (move == 1 ? "SE" : "NW") + " to=" + (move == 1 ? "0.75" : "0.25"));
      }
      filming = move > 0 && in < (move == 1 ? ZOOM_OUT : ZOOM_IN) + MOVE;
      if (filming) {
         zoomLog.append(' ').append(System.currentTimeMillis()).append('=').append(String.format(Locale.ROOT, "%.4f", core.getZoom(p.getIndex())));
      } else if (zoomLog != null) {
         Log.info(zoomLog.toString());
         zoomLog = null;
      }
   }

   private static void wear(IsoPlayer p, String s, int n) {
      String[] k = s.split(":", -1);
      boolean female = k[0].equalsIgnoreCase("f");
      SurvivorDesc d = p.getDescriptor();
      p.setFemale(female);
      d.setFemale(female);
      String c = HarnessFlags.get("hair_rig_colour", "").trim();
      float[] rgb = COLOURS[n % COLOURS.length];
      if (!c.isEmpty()) {
         String[] v = c.split("[/;:]");
         rgb = new float[] {Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])};
      }
      ImmutableColor col = new ImmutableColor(rgb[0], rgb[1], rgb[2]);
      zombie.core.skinnedmodel.visual.HumanVisual v = p.getHumanVisual();
      v.setSkinTextureIndex(n % 3);
      v.setHairModel(k[1]);
      v.setHairColor(col);
      v.setBeardModel(k.length > 2 ? k[2] : "");
      v.setBeardColor(col);
      if (hat != null) {
         p.setWornItem(ItemBodyLocation.HAT, null);
         p.getInventory().Remove(hat);
         hat = null;
      }
      if (k.length > 3 && !k[3].isEmpty()) {
         hat = p.getInventory().AddItem(k[3]);
         if (hat != null) {
            p.setWornItem(ItemBodyLocation.HAT, hat);
         }
      }
      p.resetModelNextFrame();
      Log.info("harness: hair: wears " + s + " -> hair " + v.getHairModel() + ", beard " + v.getBeardModel() + (hat == null ? "" : ", " + hat.getFullType()));
   }
}
