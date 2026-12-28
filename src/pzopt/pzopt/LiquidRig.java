package pzopt;

import java.util.Locale;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoZombieGiblets;

/**
 * Harness rig {@code liquid_rig=blood} (2026-12-22, liquidBlood): the same blows, through the game's own gore calls, once per
 * variant. The player stands {@code liquid_back} (3.2) squares in front of the nearest long north wall ({@code liquid_where=out}:
 * a house's outside, {@code in}: a room; {@code door} / {@code window}: the nearest one in a room's north wall. The door is hit shut, opened,
 * hit open and shut again; the window is hit from inside and outside, broken, and hit once more; {@code fence}: a row of two
 * squares of each of {@code liquid_fences} is put up on open ground, a sprite of north edges ({@code liquid_side=W}: west) or
 * {@code door:<sprite>} for a gate; each is hit low, high, from behind and bled at). Every {@code liquid_step} (12) s the next of {@code liquid_variants} is put on:
 * {@code stock} or {@code solver:film:surface}, separated by commas; the blood of the last one is taken away. Blows at 0.5 s
 * (body, towards the wall), 2.5 s (head, along it), 5 s (three at once), 7 s (it bleeds out on the floor). Lines {@code harness:
 * liquid: ... epoch_ms=}. liquidPersist: with {@code liquid_keep=true} the steps {@code stay}, {@code away} and {@code clean} may follow a variant, or
 * be all of a second run on the first one's save (run.sh --keep-save, then --resume-from <run>). The GPU sections carry the variant's name (liquidSim.<variant>...).
 */
final class LiquidRig {
   private LiquidRig() {
   }

   private static String mode;
   private static String[] variants;
   private static double step, back;
   private static long startNs;
   private static int phase = -1, next;
   private static int wx, wy, wz;
   private static boolean set;
   private static double[] AT = {0.5, 2.5, 5.0, 7.0};
   private static zombie.iso.IsoObject target; // liquid_where=door / window

   static boolean active() {
      if (mode == null) {
         mode = HarnessFlags.get("liquid_rig", "").trim();
      }
      return !mode.isEmpty();
   }

   private static long pourNs;
   private static String[] pours;
   private static boolean[] poured;

   /** {@code liquid_pour=x,y[,seconds into the route[,litres]];...}: blood is poured out there, without the rest of the rig (liquidStreams). */
   private static long pourGameNs, pourFrames;

   private static void pour(long nowNs) {
      if (pourNs == 0L) {
         return;
      }
      for (int i = 0; i < pours.length; i++) {
         String[] a = pours[i].split(",");
         if (!poured[i] && a.length > 1 && (nowNs - pourNs) / 1e9 >= (a.length > 2 ? Double.parseDouble(a[2].trim()) : 1.0)) {
            poured[i] = true;
            float x = Float.parseFloat(a[0].trim()), y = Float.parseFloat(a[1].trim());
            Liquid.pour(x, y, a.length > 3 ? Float.parseFloat(a[3].trim()) : 1F);
            StringBuilder b = new StringBuilder("harness: liquid: ground words from 6 squares west to 6 east:");
            for (int k = -6; k <= 6; k++) {
               b.append(' ').append(Integer.toHexString(LiquidRivers.word((int)x + k, (int)y)));
            }
            Log.info(b.append(", ").append(Liquid.rainState()).toString());
            Log.info("harness: liquid: poured at " + x + "," + y + ", ground word " + Integer.toHexString(LiquidRivers.word((int)x, (int)y)) + " epoch_ms=" + System.currentTimeMillis());
         }
      }
      String half = Config.LIQUID_STREAMS ? ".streams" : ".still";
      if (HarnessFlags.get("liquid_tracks", "").isEmpty() && !half.equals(Liquid.tag)) { // (live_set=liquidStreams=...: the game thread's part of each half)
         if (Liquid.gameFrames > pourFrames) {
            Log.info(String.format(Locale.ROOT, "harness: liquid: up to here (%s): game thread %.1f us a frame", Liquid.tag, (Liquid.gameNs - pourGameNs) / 1e3 / (Liquid.gameFrames - pourFrames)));
         }
         pourGameNs = Liquid.gameNs;
         pourFrames = Liquid.gameFrames;
         Liquid.tag = half;
      }
   }

   private static long driveNs;
   private static int driven;
   private static final String[] DRIVE = HarnessFlags.get("liquid_drive", "").trim().split("[, ]+");

   /** {@code liquid_drive=S,S,...} (with --mode drive): so many seconds after the player sits in it (about 5 before the car sets off) blood flies at the windscreen of the car. */
   private static void drive(IsoPlayer p, long nowNs) {
      if (p == null || driven >= DRIVE.length || DRIVE[0].isEmpty() || p.getVehicle() == null) {
         return;
      }
      if (driveNs == 0L) {
         driveNs = nowNs;
      }
      if ((nowNs - driveNs) / 1e9 < Double.parseDouble(DRIVE[driven])) {
         return;
      }
      zombie.vehicles.BaseVehicle v = p.getVehicle();
      org.joml.Vector3f f = v.getForwardVector(new org.joml.Vector3f());
      float ms = Math.abs(v.getCurrentSpeedKmHour()) / 3.6F, ahead = 1.15F + ms * 0.1F, side = (driven % 3 - 1) * 0.35F; // (the car runs into it a tenth of a second later)
      float x = v.getX() + f.x * ahead - f.z * side, y = v.getY() + f.z * ahead + f.x * side;
      wz = (int)Math.floor(v.getZ());
      if (sq((int)Math.floor(x), (int)Math.floor(y), wz) != null) {
         gore(p.getCell(), x, y, ms > 3F ? 0.42F : 0.6F, -f.x * 1.3F, -f.z * 1.3F, 4);
      }
      Log.info(String.format(Locale.ROOT, "harness: liquid: blow %d at the driven car's windscreen, %.0f km/h, epoch_ms=%d", driven, ms * 3.6F, System.currentTimeMillis()));
      driven++;
   }

   static void routeStart(IsoPlayer p, long nowNs) {
      String at = HarnessFlags.get("liquid_pour", "").trim();
      if (!at.isEmpty()) {
         pours = at.split(";");
         poured = new boolean[pours.length];
         pourNs = nowNs;
      }
      LiquidTracksRig.routeStart(nowNs);
      if (!active() || p == null) {
         return;
      }
      if (mode.equals("waters")) {
         LiquidWatersRig.routeStart(nowNs);
         return;
      }
      if (LiquidWashRig.active()) {
         LiquidWashRig.start(nowNs);
         return;
      }
      if (LiquidCleanRig.active()) {
         LiquidCleanRig.start(nowNs);
         return;
      }
      if (LiquidBleedRig.active()) {
         LiquidBleedRig.start(nowNs);
         return;
      }
      variants = HarnessFlags.get("liquid_variants", "stock,drops:film:sprites,sph:film:surface,pbf:film:surface,mpm:film:march,flip:film:surface").trim().split("[, ]+");
      step = Double.parseDouble(HarnessFlags.get("liquid_step", "12").trim());
      back = Double.parseDouble(HarnessFlags.get("liquid_back", "3.2").trim());
      startNs = nowNs;
   }

   private static IsoGridSquare sq(int x, int y, int z) {
      return IsoWorld.instance.currentCell.getGridSquare(x, y, z);
   }

   private static boolean clear(int x, int y, int z, boolean out) {
      IsoGridSquare s = sq(x, y, z);
      return s != null && s.TreatAsSolidFloor() && s.has(IsoFlagType.exterior) == out && !s.isSolid() && !s.isSolidTrans() && s.getObjects().size() <= (out ? 3 : 5) && s.getTree() == null;
   }

   /** The nearest shut door or whole window in a north wall with a room (three rows of floor) before it. */
   private static boolean findFitting(IsoPlayer p, boolean window, boolean outside) {
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 1e9;
      for (int y = cy - 45; y <= cy + 45; y++) {
         for (int x = cx - 45; x <= cx + 45; x++) {
            IsoGridSquare s = sq(x, y, z);
            zombie.iso.IsoObject o = s == null || s.has(IsoFlagType.exterior) != outside ? null : s.getDoorOrWindow(true);
            boolean ok = window ? o instanceof zombie.iso.objects.IsoWindow w && !w.isSmashed() && !w.isOpen() && w.getSprite().depthTexture != null && (!outside || String.valueOf(w.getSprite().getName()).startsWith("fixtures_windows")) && (outside || w.HasCurtains() == null) : o instanceof zombie.iso.objects.IsoDoor;
            for (int j = window ? 1 : 0; ok && j < 3; j++) {
               ok = clear(x, y + j, z, outside) && (j == 0 || !sq(x, y + j, z).has(IsoFlagType.collideN) && sq(x, y + j, z).getDoorOrWindow(true) == null);
            }
            double d = Math.hypot(x - cx, y - cy);
            if (ok && d < best) {
               best = d;
               wx = x - 2;
               wy = y;
               wz = z;
               target = o;
            }
         }
      }
      AT = window ? new double[] {0.5, 3.0, 6.5, 8.0} : new double[] {0.5, 2.5, 5.5, 7.0, 10.5};
      Log.info("harness: liquid: " + (window ? "window " : "door ") + (target == null ? "none" : target.getSprite().getName() + " at " + (wx + 2) + "," + wy + "," + wz));
      for (int y = wy - 2; target != null && y <= wy + 6; y++) { // what the map says of the squares round it: r a room, e outdoors, o outdoors with a floor above
         StringBuilder row = new StringBuilder("harness: liquid: squares y " + y + " from x " + (wx - 6) + ": ");
         for (int x = wx - 6; x <= wx + 8; x++) {
            IsoGridSquare s = sq(x, y, wz), up = sq(x, y, wz + 1);
            row.append(s == null ? '.' : !s.has(IsoFlagType.exterior) ? s.getRoom() == null ? 'i' : 'r' : up != null && up.TreatAsSolidFloor() ? 'o' : 'e');
         }
         Log.info(row.toString());
      }
      return target != null;
   }

   /** The nearest open meadow: eight by eight squares of grass floor, no wall. */
   private static boolean findGrass(IsoPlayer p) {
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 1e9;
      for (int y = cy - 60; y <= cy + 60; y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            double d = Math.hypot(x - cx, y - cy);
            boolean ok = d < best;
            for (int j = 0; ok && j < 8; j++) {
               for (int i = -3; ok && i < 6; i++) {
                  IsoGridSquare s = sq(x + i, y + j, z);
                  String n = s == null || s.getFloor() == null || s.getFloor().getSprite() == null ? null : s.getFloor().getSprite().getName();
                  ok = n != null && n.startsWith("blends_natural_01") && s.has(IsoFlagType.exterior) && s.getTree() == null && !s.isSolid() && !s.isSolidTrans() && !s.has(IsoFlagType.collideN) && !s.has(IsoFlagType.collideW);
               }
            }
            if (ok) {
               best = d;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      Log.info("harness: liquid: grass at " + wx + "," + wy);
      return best < 1e9;
   }

   /** A place among bushes or plants (liquid_where=bush|plants): the most of them where the blows land. */
   /** liquid_where=plant liquid_plant=<begin of a sprite's name>: the nearest such (a tree, a crop, what hangs on a wall) with free ground south of it; the blows fly at it. */
   private static boolean findPlant(IsoPlayer p, String name) {
      int cx = p.getXi(), cy = p.getYi();
      double best = 1e9;
      String what = "none";
      for (int y = cy - 60; y <= cy + 60; y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            IsoGridSquare s = sq(x, y, 0);
            double d = Math.hypot(x - cx, y - cy);
            if (s == null || d >= best || !s.has(IsoFlagType.exterior)) {
               continue;
            }
            if (name.equals("tree")) {
               d = s.getTree() != null && RealTrees.has(s.getTree()) ? d : 1e9;
            }
            String has = null;
            for (int k = 0; k < s.getObjects().size(); k++) {
               zombie.iso.IsoObject o = s.getObjects().get(k);
               String n = o.getSprite() == null ? null : o.getSprite().getName();
               has = n != null && n.startsWith(name.equals("tree") ? "e_" : name) ? n : has;
               for (int a = 0; o.attachedAnimSprite != null && a < o.attachedAnimSprite.size(); a++) {
                  n = o.attachedAnimSprite.get(a).parentSprite == null ? null : o.attachedAnimSprite.get(a).parentSprite.getName();
                  has = n != null && n.startsWith(name.equals("tree") ? "e_" : name) ? n : has;
               }
            }
            boolean ok = has != null && d < best;
            for (int j = 1; ok && j < 4; j++) {
               IsoGridSquare q = sq(x, y + j, 0);
               ok = q != null && q.getTree() == null && !q.isSolid() && !q.isSolidTrans() && !q.has(IsoFlagType.collideN);
            }
            if (ok) {
               best = d;
               what = has;
               wx = x - 2;
               wy = y;
               wz = 0;
            }
         }
      }
      Log.info("harness: liquid: the plant " + what + " at " + (wx + 2) + "," + wy);
      return best < 1e9;
   }

   private static boolean findPlants(IsoPlayer p, boolean bush) {
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 0;
      for (int y = cy - 60; y <= cy + 60; y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            double n = -Math.hypot(x - cx, y - cy) * 0.01;
            boolean ok = true;
            for (int j = -1; ok && j < 5; j++) {
               for (int i = -1; ok && i < 5; i++) {
                  IsoGridSquare s = sq(x + i, y + j, z);
                  ok = s != null && s.has(IsoFlagType.exterior) && s.getTree() == null && !s.isSolid() && !s.has(IsoFlagType.collideN) && !s.has(IsoFlagType.collideW);
                  for (int k = 0; ok && k < s.getObjects().size(); k++) {
                     zombie.iso.sprite.IsoSprite sp = s.getObjects().get(k).getSprite();
                     if (sp != null && (bush ? sp.isBush : sp.getName() != null && sp.getName().startsWith("d_plants"))) {
                        n += i > 0 && i < 4 && j < 3 ? 2 : 0.5;
                     }
                  }
               }
            }
            if (ok && n > best) {
               best = n;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      Log.info("harness: liquid: " + (bush ? "bushes" : "plants") + " at " + wx + "," + wy + " score " + best);
      return best > 0;
   }

   private static String[] fences;
   private static boolean fenceW, cut;
   private static final double cutAt = Double.parseDouble(HarnessFlags.get("liquid_cut", "0").trim());

   /** liquid_where=fence: open ground for the row of fences and the blows on both sides of it, then the fences. */
   private static boolean putFences(IsoPlayer p) {
      fenceW = HarnessFlags.get("liquid_side", "N").trim().equals("W");
      fences = HarnessFlags.get("liquid_fences", fenceW
         ? "fencing_01_16,fencing_01_26,fencing_01_4,fencing_01_11,fencing_01_34,construction_01_0,fencing_01_58,walls_exterior_house_01_0"
         : "fencing_01_17,fencing_01_25,fencing_01_5,fencing_01_8,fencing_01_33,construction_01_1,fencing_01_57,walls_exterior_house_01_1").trim().split("[, ]+");
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi(), n = fences.length * 2;
      double best = 1e9;
      for (int y = cy - 60; y <= cy + 60; y++) {
         for (int x = cx - 60; x <= cx + 60; x++) {
            double d = Math.hypot(x - cx, y - cy);
            boolean ok = d < best;
            for (int a = -1; ok && a <= n; a++) {
               for (int b = -3; ok && b < 5; b++) {
                  IsoGridSquare s = fenceW ? sq(x + b, y + a, z) : sq(x + a, y + b, z);
                  ok = s != null && s.TreatAsSolidFloor() && s.has(IsoFlagType.exterior) && !s.isSolid() && !s.isSolidTrans() && s.getTree() == null && s.getObjects().size() <= 2 && !s.has(IsoFlagType.collideN) && !s.has(IsoFlagType.collideW);
               }
            }
            if (ok) {
               best = d;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      Log.info("harness: liquid: fences at " + wx + "," + wy + " side " + (fenceW ? "W " : "N ") + String.join(" ", fences));
      if (best == 1e9) {
         return false;
      }
      for (int i = 0; i < n; i++) {
         IsoGridSquare s = fenceW ? sq(wx, wy + i, wz) : sq(wx + i, wy, wz);
         String f = fences[i / 2];
         if (f.startsWith("thump:")) { // as a player builds it (ISBuildIsoEntity.setInfo)
            zombie.iso.objects.IsoThumpable t = new zombie.iso.objects.IsoThumpable(p.getCell(), s, f.substring(6), !fenceW, null);
            var q = t.getProperties();
            t.setCanPassThrough(false);
            t.setHoppable(q.has(IsoFlagType.HoppableN) || q.has(IsoFlagType.HoppableW) || q.has(IsoFlagType.TallHoppableN) || q.has(IsoFlagType.TallHoppableW));
            s.AddSpecialObject(t);
            s.RecalcAllWithNeighbours(true);
         } else if (f.startsWith("door:")) {
            s.AddSpecialObject(new zombie.iso.objects.IsoDoor(p.getCell(), s, f.substring(5), !fenceW));
            s.RecalcAllWithNeighbours(true);
         } else {
            s.addTileObject(f);
         }
      }
      AT = new double[fences.length * 4];
      for (int i = 0; i < AT.length; i++) {
         AT[i] = 0.5 + 3.5 * (i / fences.length) + 0.25 * (i % fences.length);
      }
      if (variants[0].contains(":away") || variants[0].contains(":one")) {
         AT = new double[] {0.5, 1.0, 1.5, 2.0};
      }
      return true;
   }

   private static void fenceBlow(IsoCell cell, int n) {
      if (AT.length == 4) { // what fences cost: variants ending in :away (the blood falls before them) and :one (on the first one)
         boolean away = variants[phase].contains(":away");
         across(cell, away ? fences.length : 1F, away ? 3.2F : 1.3F, 0.3F, away ? 1.5F : -1.5F, 4);
         return;
      }
      float a = n % fences.length * 2 + 1F;
      switch (n / fences.length) {
         case 0 -> across(cell, a, 1.3F, 0.3F, -1.5F, 4);
         case 1 -> across(cell, a, 1.4F, 0.75F, -1.3F, 4);
         case 2 -> across(cell, a, -1.2F, 0.35F, 1.5F, 4);
         default -> {
            for (int i = 0; i < 4; i++) {
               Liquid.bleed(fenceW ? wx + 0.35F : wx + a - 0.3F + 0.2F * i, fenceW ? wy + a - 0.3F + 0.2F * i : wy + 0.35F, wz, true);
            }
         }
      }
   }

   private static void across(IsoCell cell, float along, float off, float z, float v, int n) {
      gore(cell, fenceW ? wx + off : wx + along, fenceW ? wy + along : wy + off, z, fenceW ? v : 0F, fenceW ? 0F : v, n);
   }

   private static boolean find(IsoPlayer p) {
      String where = HarnessFlags.get("liquid_where", "out").trim();
      if (where.equals("fence")) {
         return putFences(p);
      }
      if (where.equals("door") || where.equals("window") || where.equals("windowout")) { // windowout: the window from the street, in the rain
         return findFitting(p, !where.equals("door"), where.equals("windowout"));
      }
      if (where.equals("car") || where.equals("windshield")) { // (car_rig=N parks them first) the wounds fly at the nearest car's side
         double near = 1e9;
         for (zombie.vehicles.BaseVehicle v : p.getCell().getVehicles()) {
            double d = Math.hypot(v.getX() - p.getX(), v.getY() - p.getY());
            if (d < near) {
               near = d;
               wx = (int)Math.floor(v.getX()) - 1;
               wy = (int)Math.floor(v.getY()) + 1;
               wz = p.getZi();
            }
         }
         return near < 1e9;
      }
      if (where.equals("here")) { // where the run starts: open ground, a lawn
         wx = p.getXi() - 2;
         wy = (int)Math.floor(p.getY() - back);
         wz = p.getZi();
         return true;
      }
      if (where.equals("grass")) {
         return findGrass(p);
      }
      if (where.equals("plant")) {
         return findPlant(p, HarnessFlags.get("liquid_plant", "f_bushes").trim());
      }
      if (where.equals("bush") || where.equals("plants")) {
         return findPlants(p, where.equals("bush"));
      }
      boolean out = !"in".equals(HarnessFlags.get("liquid_where", "out").trim());
      int cx = p.getXi(), cy = p.getYi(), z = p.getZi();
      double best = 1e9;
      for (int y = cy - 45; y <= cy + 45; y++) {
         for (int x = cx - 45; x <= cx + 45; x++) {
            boolean ok = true;
            for (int i = 0; ok && i < (out ? 4 : 3); i++) { // four squares of wall, no window or door, three free rows before it
               IsoGridSquare s = sq(x + i, y, z);
               ok = s != null && (s.has(IsoFlagType.WallN) || s.has(IsoFlagType.WallNW)) && !s.has(IsoFlagType.windowN) && !s.has(IsoFlagType.DoorWallN);
               for (int j = 0; ok && j < (out ? 5 : 2); j++) {
                  ok = clear(x + i, y + j, z, out) && (j == 0 || !sq(x + i, y + j, z).has(IsoFlagType.collideN)) && (i == 0 || !sq(x + i, y + j, z).has(IsoFlagType.collideW));
               }
            }
            double d = Math.hypot(x - cx, y - cy);
            if (ok && d < best) {
               best = d;
               wx = x;
               wy = y;
               wz = z;
            }
         }
      }
      return best < 1e9;
   }

   // ---- what it costs: flood (the room is filled with blood), walk (through it, zooming in and out), walkstock (the same with the game's own blood)

   private static final java.util.ArrayList<IsoGridSquare> floor = new java.util.ArrayList<>();
   private static final java.util.ArrayList<float[]> way = new java.util.ArrayList<>();
   private static boolean busy, walking;
   private static int leg, zoomAt, zoomDir;
   private static double floodAt;
   private static long gameNs0, gameFrames0;

   /** The start of such a step (and the end of the one before). */
   private static boolean cost(String v, IsoPlayer p, int i) {
      if (walking || busy) {
         Log.info(String.format(Locale.ROOT, "harness: liquid: prof end: game thread %.1f us a frame over %d frames; %s epoch_ms=%d ns=%d", Liquid.gameFrames == gameFrames0 ? 0.0 : (Liquid.gameNs - gameNs0) / 1e3 / (Liquid.gameFrames - gameFrames0),
            Liquid.gameFrames - gameFrames0, Liquid.stats().replace('\n', ' '), System.currentTimeMillis(), System.nanoTime()));
      }
      busy = v.equals("flood");
      walking = v.equals("walk") || v.equals("walkstock");
      if (!busy && !walking) {
         return false;
      }
      next = AT.length + 1;
      if (floor.isEmpty()) {
         zombie.iso.areas.IsoRoom r = sq(wx + 2, wy + 1, wz).getRoom();
         for (IsoGridSquare s : r == null ? java.util.List.<IsoGridSquare>of() : r.getSquares()) {
            if (s != null && s.getZ() == wz && Math.abs(s.getX() - wx - 2) <= 12 && Math.abs(s.getY() - wy) <= 12) {
               floor.add(s);
            }
         }
         for (int n = 0; n < 6; n++) { // each the farthest from the ones before
            float[] best = null;
            float far = 1.5F;
            for (IsoGridSquare s : floor) {
               float x = s.getX() + 0.5F, y = s.getY() + 0.5F, d = way.isEmpty() ? 99F - Math.abs(x - p.getX()) - Math.abs(y - p.getY()) : 99F;
               for (float[] w : way) {
                  d = Math.min(d, Math.abs(x - w[0]) + Math.abs(y - w[1]));
               }
               if (d > far && Nav.canStandClear(x, y, wz)) {
                  far = d;
                  best = new float[] {x, y};
               }
            }
            if (best != null) {
               way.add(best);
            }
         }
         Log.info("harness: liquid: prof room: " + floor.size() + " squares, " + way.size() + " points to walk to");
      }
      if (walking) {
         Config.LIQUID_BLOOD = v.equals("walk");
         leg = 0;
         zoomAt = 0;
         zoomDir = 1;
         zombie.core.Core c = zombie.core.Core.getInstance();
         float z = c.offscreenBuffer.getTargetZoom(p.getIndex());
         for (int k = 0; k < 20; k++) { // all the way in
            c.offscreenBuffer.setTargetZoom(p.getIndex(), z);
            z = c.offscreenBuffer.getNextZoom(p.getIndex(), -1);
         }
         c.offscreenBuffer.setZoomAndTargetZoom(p.getIndex(), z);
         Nav.cancel();
      }
      floodAt = 0.0;
      gameNs0 = Liquid.gameNs;
      gameFrames0 = Liquid.gameFrames;
      Log.info(String.format(Locale.ROOT, "harness: liquid: prof step %d %s epoch_ms=%d ns=%d", i, v, System.currentTimeMillis(), System.nanoTime()));
      return true;
   }

   private static void costFrame(IsoPlayer p, long nowNs, double at) {
      if (busy && at > floodAt && at < step - 4.0 && !floor.isEmpty()) {
         floodAt = at + 0.1;
         java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
         IsoGridSquare s = floor.get(r.nextInt(floor.size()));
         double a = r.nextDouble() * 2.0 * Math.PI, v = 0.8 + 1.4 * r.nextDouble();
         gore(p.getCell(), s.getX() + r.nextFloat(), s.getY() + r.nextFloat(), 0.35F + 0.3F * r.nextFloat(), (float)(v * Math.cos(a)), (float)(v * Math.sin(a)), 3 + r.nextInt(3));
      }
      if (!walking) {
         return;
      }
      Nav.frame(p, nowNs);
      if (Nav.status() != Nav.WALKING && !way.isEmpty()) {
         float[] w = way.get(leg++ % way.size());
         Nav.go(p, w[0], w[1], wz, "blood " + leg);
      }
      if ((int)(at / step * 18.0) > zoomAt) { // in to out and back in a step, as the wheel does it
         zoomAt++;
         zombie.core.Core c = zombie.core.Core.getInstance();
         int k = p.getIndex();
         float z = c.offscreenBuffer.getNextZoom(k, zoomDir);
         if (z == c.offscreenBuffer.getTargetZoom(k)) {
            zoomDir = -zoomDir;
            z = c.offscreenBuffer.getNextZoom(k, zoomDir);
         }
         c.offscreenBuffer.setTargetZoom(k, z);
         Log.info(String.format(Locale.ROOT, "harness: liquid: prof zoom %.2f epoch_ms=%d ns=%d", z, System.currentTimeMillis(), System.nanoTime()));
      }
   }

   private static boolean gone;

   /** liquidPersist: {@code stay} (nothing happens, nothing is wiped), {@code away} (the player is 120 squares off for this step), {@code clean} (as ISCleanBlood, round the place of the blows). */
   private static boolean kept(String v, IsoPlayer p) {
      if (gone) {
         gone = false;
         p.teleportTo(wx + 2F, (float)(wy + back), wz);
      }
      if (!v.equals("stay") && !v.equals("away") && !v.equals("clean")) {
         return false;
      }
      next = AT.length + 1;
      zombie.iso.IsoPuddles w = zombie.iso.IsoPuddles.getInstance();
      Log.info(String.format(Locale.ROOT, "harness: liquid: %s at %d,%d,%d wet %.3f mud %.3f puddles %.3f epoch_ms=%d", v, wx, wy, wz, w.getPuddlesFloat(1).getFinalValue(), w.getPuddlesFloat(2).getFinalValue(), w.getPuddlesFloat(3).getFinalValue(),
         System.currentTimeMillis()));
      Log.info(Liquid.stats());
      Log.info("harness: liquid: bodies: " + LiquidBody.stats() + " found again " + LiquidBodySave.found);
      if (v.equals("away")) {
         gone = true;
         p.teleportTo(wx - 120F, (float)(wy + back), wz);
      } else if (v.equals("clean")) {
         IsoGridSquare s = sq(wx + 2, wy + 1, wz), n = sq(wx + 2, wy, wz);
         Log.info("harness: liquid: to clean: floor " + s.haveBloodFloor() + ", wall " + n.haveBloodWall());
         s.removeBlood(false, false);
         n.removeBlood(false, false);
         Log.info("harness: liquid: cleaned: floor " + s.haveBloodFloor() + ", wall " + n.haveBloodWall() + " " + Liquid.stats());
      }
      return true;
   }

   private static void variant(String v) {
      if (target instanceof zombie.iso.objects.IsoDoor d && d.isOpen()) {
         d.ToggleDoorSilent();
      }
      if (keep()) {
         count("before " + v);
      }
      for (int y = -8; y <= 12; y++) {
         for (int x = -10; x <= 14 && !keep(); x++) {
            IsoGridSquare s = sq(wx + x, wy + y, wz);
            if (s != null) {
               s.removeBlood(false, false);
            }
         }
      }
      Config.LIQUID_BLOOD &= keep();
      if (!keep()) {
         walls(sq(wx + 3, wy + 1, wz), 4);
      }
      String[] k = v.split(":");
      Config.LIQUID_BLOOD = !k[0].equals("stock");
      if (Config.LIQUID_BLOOD) {
         Config.LIQUID_SOLVER = java.util.List.of("drops", "sph", "pbf", "mpm", "flip").indexOf(k[0]);
         Config.LIQUID_FILM = java.util.List.of("stain", "film", "pipes", "lbm").indexOf(k[1]);
         Config.LIQUID_SURFACE = java.util.List.of("sprites", "surface", "metaballs", "march", "aniso").indexOf(k[2]);
      }
      if (k.length > 3) {
         Config.LIQUID_GROUND = k.length > 4 && k[4].equals("ground");
         Config.LIQUID_RAIN = java.util.List.of("off", "drops", "splash", "full").indexOf(k[3]);
      } else if (k[0].equals("stock")) {
         Config.LIQUID_RAIN = 0;
         Config.LIQUID_GROUND = false;
      }
      if (k.length > 5) { // the sixth: how much of the wind (%)
         Config.LIQUID_WIND_PCT = Integer.parseInt(k[5]);
      }
      if (k.length > 6) { // the seventh: how far the blood flies (%)
         Config.LIQUID_DISTANCE_PCT = Integer.parseInt(k[6]);
      }
      zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
      Log.info(String.format(Locale.ROOT, "harness: liquid: wind %.0f km/h, intensity %.2f, angle %.2f, rain %.2f", cm.getWindspeedKph(), cm.getWindIntensity(), cm.getWindAngleIntensity(), cm.getPrecipitationIntensity()));
      if (!keep()) {
         Liquid.restart("." + v.replace(':', '-'));
      }
      Log.info(String.format(Locale.ROOT, "harness: liquid: variant %s at %d,%d,%d epoch_ms=%d", v, wx, wy, wz, System.currentTimeMillis()));
   }

   /** liquid_split=true: a second player at this machine (the game's split screen), a step beside the first; it only stands. */
   private static void split(IsoPlayer p) {
      try {
         IsoCell cell = p.getCell();
         IsoPlayer q = new IsoPlayer(cell, zombie.characters.SurvivorFactory.CreateSurvivor(), wx + 3, (int)(wy + back), wz);
         IsoPlayer.setInstance(p);
         q.dressInRandomOutfit();
         cell.getAddList().remove(q);
         cell.getObjectList().remove(q);
         q.saveFileName = IsoPlayer.getUniqueFileName();
         java.lang.reflect.Method m = zombie.Lua.LuaManager.GlobalObject.class.getDeclaredMethod("addPlayerToWorld", int.class, IsoPlayer.class, boolean.class);
         m.setAccessible(true);
         m.invoke(null, 1, q, false);
         startNs += 3_000_000_000L;
         Log.info("harness: liquid: split screen, a second player at " + (wx + 3) + "," + (int)(wy + back));
      } catch (Exception e) {
         Log.warn("harness: liquid: no second player: " + e);
      }
   }

   private static long crowdNs;

   /** liquid_crowd_blood=S: every zombie within 14 squares takes a wound every S seconds (what liquidBodies costs at worst). */
   private static void crowd(IsoPlayer p, long nowNs) {
      float s = Float.parseFloat(HarnessFlags.get("liquid_crowd_blood", "0").trim());
      if (s <= 0F || p == null || nowNs < crowdNs) {
         return;
      }
      crowdNs = nowNs + (long)(s * 1e9F);
      int n = 0;
      for (zombie.iso.IsoMovingObject o : p.getCell().getObjectList()) {
         if (o instanceof zombie.characters.IsoZombie z && z.DistToSquared(p) < 196F) {
            LiquidBody.blow(p.getCell(), z.getX(), z.getY(), (int)Math.floor(z.getZ()), 1.2F, n % 2 == 0 ? 1F : -1F, n % 3 - 1F, 1F, 1F);
            n++;
         }
      }
      Log.info("harness: liquid: crowd wounds " + n + ", " + LiquidBody.stats());
   }

   private static double rainStop = Double.parseDouble(HarnessFlags.get("liquid_rain_stop", "0").trim());

   static void tick(IsoPlayer p, long nowNs) {
      crowd(p, nowNs);
      pour(nowNs);
      drive(p, nowNs);
      LiquidTracksRig.tick(p, nowNs); // liquid_tracks=
      LiquidWatersRig.tick(p, nowNs); // liquid_rig=waters
      if (LiquidWashRig.active()) {
         LiquidWashRig.tick(p, nowNs);
         return;
      }
      if (LiquidCleanRig.active()) {
         LiquidCleanRig.tick(p, nowNs);
         return;
      }
      if (LiquidBleedRig.active()) {
         LiquidBleedRig.tick(p, nowNs);
         return;
      }
      if (startNs == 0L || p == null || !active()) {
         return;
      }
      if (!set && java.util.Set.of("car", "windshield").contains(HarnessFlags.get("liquid_where", "")) && p.getCell().getVehicles().isEmpty() && nowNs < startNs + 6_000_000_000L) {
         return;
      }
      if (!set) {
         set = true;
         if (!find(p)) {
            Log.warn("harness: liquid: no free wall within 45 squares");
            variants = new String[0];
            return;
         }
         float px = fences == null ? wx + 2F : fenceW ? wx + 4.5F : wx + fences.length, py = fences == null ? (float)(wy + back) : fenceW ? wy + fences.length : wy + 4.5F;
         p.teleportTo(px, py, wz);
         p.setX(px);
         p.setY(py);
         p.setDir(zombie.iso.IsoDirections.valueOf(HarnessFlags.get("liquid_face", "N").trim())); // SE: towards the camera
         startNs = nowNs + 2_500_000_000L; // the camera and the light arrive
         if (Boolean.parseBoolean(HarnessFlags.get("liquid_split", "false").trim())) {
            split(p);
         }
      }
      double t = (nowNs - startNs) / 1e9;
      if (rainStop > 0.0 && t >= rainStop) { // liquid_rain_stop=S: weather=rain ends S seconds in (what goes on falling off the leaves)
         rainStop = 0.0;
         Scene.weather("clear", -1F);
         Log.info("harness: liquid: the rain stops");
      }
      if (keep() && !walking && !busy && nowNs >= countNs) {
         countNs = nowNs + 1_000_000_000L;
         count("each second");
      }
      int i = (int)Math.floor(t / step);
      if (t < 0 || i >= variants.length) {
         return;
      }
      if (i != phase) {
         phase = i;
         next = 0;
         if (!cost(variants[i], p, i) && !kept(variants[i], p)) {
            variant(variants[i]);
         }
      }
      double at = t - i * step;
      costFrame(p, nowNs, at);
      if (next == AT.length && at > step - 0.4) {
         next++;
         StringBuilder b = new StringBuilder("harness: liquid: map (cells/light), rows from the wall:");
         for (int y = -1; y < 3; y++) {
            b.append(" |");
            for (int x = -1; x < 5; x++) {
               b.append(' ').append(Liquid.words(wx + x, wy + y, wz));
            }
         }
         for (int k = 0; fences != null && k < fences.length * 2; k++) {
            b.append(k == 0 ? " | fences: " : " ").append(fenceW ? Liquid.words(wx, wy + k, wz) : Liquid.words(wx + k, wy, wz));
         }
         Log.info(b.toString());
      }
      if (cutAt > 0.0 && fences != null) { // liquid_cut=S: S seconds into a step the player walks behind the row for 5 s: the game cuts the tall ones away
         boolean behind = at >= cutAt && at < cutAt + 5.0;
         if (behind != cut) {
            cut = behind;
            p.teleportTo(fenceW ? wx + (behind ? -1.5F : 4.5F) : p.getX(), fenceW ? p.getY() : wy + (behind ? -1.5F : 4.5F), wz);
            Log.info("harness: liquid: the player " + (behind ? "behind" : "before") + " the fences epoch_ms=" + System.currentTimeMillis());
         }
      }
      while (next < AT.length && at >= AT[next]) {
         blow(next++);
      }
   }

   private static void blow(int n) {
      String[] shift = HarnessFlags.get("liquid_shift", "0,0").split(","); // the place of the blows, in squares from where they fall else
      float x = wx + 2.1F + Float.parseFloat(shift[0].trim()), y = wy + 1.7F + Float.parseFloat(shift[1].trim());
      IsoCell cell = IsoWorld.instance.currentCell;
      Log.info("harness: liquid: blow " + n + " players " + IsoPlayer.numPlayers + " epoch_ms=" + System.currentTimeMillis());
      if (fences != null) {
         fenceBlow(cell, n);
         return;
      }
      if (HarnessFlags.get("liquid_where", "").trim().equals("windshield")) { // (car_rig=N) from over the bonnet at the windscreen of every car
         for (zombie.vehicles.BaseVehicle v : cell.getVehicles()) {
            org.joml.Vector3f f = v.getForwardVector(new org.joml.Vector3f());
            float side = (n % 3 - 1) * 0.45F, px = v.getX() + f.x * 1.15F - f.z * side, py = v.getY() + f.z * 1.15F + f.x * side;
            if (Math.hypot(px - x, py - y) < 14.0 && sq((int)Math.floor(px), (int)Math.floor(py), wz) != null) {
               gore(cell, px, py, 0.6F, -f.x * 1.3F, -f.z * 1.3F, 4);
            }
         }
         return;
      }
      String one = HarnessFlags.get("liquid_blow", "").trim(); // vx,vy,pieces[,times]: that many times the same blow as the game throws it for a weapon (a bat or katana: about 1.6,0,3), nothing else
      if (!one.isEmpty()) {
         String[] a = one.split(",");
         if (n < (a.length > 3 ? Integer.parseInt(a[3].trim()) : 1)) {
            gore(cell, x, y, 0.5F, Float.parseFloat(a[0].trim()), Float.parseFloat(a[1].trim()), Integer.parseInt(a[2].trim()));
         }
         return;
      }
      String body = HarnessFlags.get("liquid_body", "").trim(); // animal | player: the blows fall on the nearest one (pzopt.LiquidBody)
      if (!body.isEmpty()) {
         zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
         zombie.characters.IsoGameCharacter near = body.equals("player") ? p : null;
         if (near == null) {
            for (zombie.iso.IsoMovingObject o : cell.getObjectList()) {
               if (o instanceof zombie.characters.animals.IsoAnimal q && n == 0) { // beside the player, whole in the picture
                  q.setX(wx + 3.6F);
                  q.setY((float)(wy + back) + 0.4F);
               }
               if (o instanceof zombie.characters.animals.IsoAnimal q && (near == null || q.DistToSquared(p) < near.DistToSquared(p))) {
                  near = q;
               }
            }
         }
         if (near == null) {
            Log.info("harness: liquid: no body to hit yet");
            return;
         }
         if (near != p) {
            p.setDir(zombie.iso.IsoDirections.fromAngle(near.getX() - p.getX(), near.getY() - p.getY())); // what is behind the player's back is not drawn
         }
         float a = n * 2.1F, c = (float)Math.cos(a), s = (float)Math.sin(a);
         String arm = HarnessFlags.get("liquid_weapon", "").trim(); // e.g. Base.Axe: into the player's hands; every blow bloodies it as the game does
         if (!arm.isEmpty()) {
            if (p.getPrimaryHandItem() == null || !arm.equals(p.getPrimaryHandItem().getFullType())) {
               zombie.inventory.InventoryItem it = zombie.inventory.InventoryItemFactory.CreateItem(arm);
               p.getInventory().AddItem(it);
               p.setPrimaryHandItem(it);
               p.setSecondaryHandItem(it.isTwoHandWeapon() ? it : null);
               p.resetEquippedHandsModels();
            } else if (p.getPrimaryHandItem() instanceof zombie.inventory.types.HandWeapon w) {
               w.setBloodLevel(w.getBloodLevel() + 0.15F);
               p.resetEquippedHandsModels();
            }
         }
         Log.info("harness: liquid: hits " + near.getClass().getSimpleName() + " at " + near.getX() + "," + near.getY());
         gore(cell, near.getX() - c * 0.1F, near.getY() - s * 0.1F, 0.3F, c * 1.4F, s * 1.4F, 3);
         return;
      }
      if (target instanceof zombie.iso.objects.IsoDoor d) {
         float e = wx + 2.5F;
         switch (n) {
            case 0 -> gore(cell, e, wy + 1.5F, 0.5F, 0.1F, -1.6F, 4);
            case 1 -> gore(cell, e + 0.3F, wy + 1.4F, 0.55F, -0.4F, -1.6F, 4);
            case 3 -> gore(cell, wx + 3.4F, wy + 0.7F, 0.5F, -1.7F, -0.1F, 5);
            default -> d.ToggleDoorSilent();
         }
         return;
      }
      if (target instanceof zombie.iso.objects.IsoWindow w && !"windowout".equals(HarnessFlags.get("liquid_where", ""))) { // (from the street it stays shut: the rain washes it)
         float e = wx + 2.5F;
         switch (n) {
            case 0 -> gore(cell, e - 0.15F, wy + 1.5F, 0.5F, 0.1F, -1.6F, 4);
            case 1 -> gore(cell, e + 0.15F, wy - 1.1F, 0.55F, 0F, 1.7F, 4);
            case 2 -> w.smashWindow(false, false);
            default -> gore(cell, e, wy + 1.5F, 0.5F, 0F, -1.8F, 5);
         }
         return;
      }
      switch (n) {
         case 0 -> gore(cell, x, y, 0.45F, -0.25F, -1.5F, 3);
         case 1 -> gore(cell, x, y, 0.62F, -1.4F, -0.7F, 4);
         case 2 -> {
            gore(cell, x - 0.8F, y - 0.2F, 0.5F, 0.6F, -1.9F, 5);
            gore(cell, x, y, 0.5F, 0.1F, -2F, 5);
            gore(cell, x + 0.8F, y - 0.1F, 0.5F, 1.5F, -1.2F, 5);
         }
         default -> {
            for (int i = 0; i < 6; i++) {
               IsoChunk c = sq((int)x, (int)y, wz).getChunk();
               Liquid.bleed(x + 0.25F * (i % 3), y + 0.2F, wz, true);
               c.addBloodSplat(x + 0.25F * (i % 3), y + 0.2F, wz, zombie.core.random.Rand.Next(20));
            }
         }
      }
   }

   private static long countNs;
   private static final java.util.Map<Object, Boolean> OLD = new java.util.IdentityHashMap<>(); // laid while the liquid was off

   /** liquid_keep=true: nothing is wiped between the variants, and the game's splats round the scene are counted every second. */
   private static boolean keep() {
      return Boolean.parseBoolean(HarnessFlags.get("liquid_keep", "false").trim());
   }

   private static void count(String when) {
      int[] n = new int[8]; // wall, held; floor, held; the old ones: wall, held; floor, held
      java.util.Set<IsoChunk> chunks = new java.util.HashSet<>();
      for (int y = -8; y <= 12; y++) {
         for (int x = -10; x <= 14; x++) {
            IsoGridSquare s = sq(wx + x, wy + y, wz);
            for (int i = 0; s != null && i < s.getObjects().size(); i++) {
               if (s.getObjects().get(i).wallBloodSplats != null) {
                  s.getObjects().get(i).wallBloodSplats.forEach(b -> tally(b, n, 0));
               }
            }
            if (s != null && chunks.add(s.getChunk())) {
               for (int i = 0; i < s.getChunk().floorBloodSplats.size(); i++) {
                  tally(s.getChunk().floorBloodSplats.get(i), n, 2);
               }
            }
         }
      }
      Log.info(String.format(Locale.ROOT, "harness: liquid: splats %s: on %b, wall %d (%d held), floor %d (%d held); of %d laid with it off: wall %d (%d held), floor %d (%d held) epoch_ms=%d", when, Liquid.on(), n[0], n[1], n[2], n[3],
         OLD.size(), n[4], n[5], n[6], n[7], System.currentTimeMillis()));
   }

   private static void tally(Object b, int[] n, int k) {
      if (!Liquid.on()) {
         OLD.put(b, Boolean.TRUE);
      }
      int h = Liquid.holds(b) ? 1 : 0, o = OLD.containsKey(b) ? 1 : 0;
      n[k]++;
      n[k + 1] += h;
      n[k + 4] += o;
      n[k + 5] += o * h;
   }

   /** liquid_walls=true: the game's own splats on the walls too, laid ahead of the wound as CombatManager does; some more from before the liquid. */
   private static void walls(IsoGridSquare s, int n) {
      for (int i = 0; s != null && i < n && Boolean.parseBoolean(HarnessFlags.get("liquid_walls", "false").trim()); i++) {
         s.splatBlood(3, 0.3F);
      }
   }

   static void gore(IsoCell cell, float x, float y, int level, float z, float vx, float vy, int n) {
      wz = level;
      gore(cell, x, y, z, vx, vy, n);
   }

   private static void gore(IsoCell cell, float x, float y, float z, float vx, float vy, int n) {
      walls(sq((int)x, (int)y, wz), 3);
      for (int i = 0; i < n; i++) {
         new IsoZombieGiblets(IsoZombieGiblets.GibletType.A, cell, x, y, wz + z, vx, vy);
      }
      sq((int)x, (int)y, wz).getChunk().addBloodSplat(x, y, wz, zombie.core.random.Rand.Next(20)); // splatBloodFloorBig
      Liquid.bleed(x, y, wz, false);
   }

   static void end() {
      LiquidTracksRig.end();
      if (active()) {
         LiquidWatersRig.end();
         LiquidBleedRig.end();
         Log.info(Liquid.stats());
         Log.info("liquid: bodies: " + LiquidBody.stats());
      }
   }
}
