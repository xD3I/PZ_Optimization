package rig;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Random;

/**
 * Cases a recording does not have, made from one (-Dfuzz=seed): the player jumps to other places and floors and looks anywhere, extra lamps, short-lived
 * lamps, room lamps and torches come and go, squares get doors, windows, curtains, half-open walls and light through their sides, the day gets darker.
 * -Dfuzzcolour=true tints the sides (then the order in which sunlight spreads can matter). Both engines get the same calls.
 */
final class Fuzz {
   final Random r = new Random(Long.getLong("fuzz", 1));
   final boolean colour = Boolean.getBoolean("fuzzcolour"), air = Boolean.getBoolean("fuzzair"), dead = Boolean.getBoolean("fuzzdead");
   final ArrayList<Integer> lamps = new ArrayList<>(), rooms = new ArrayList<>(), torches = new ArrayList<>();
   int nextId = 1 << 29, hold, dz, sky = 0xffffff;
   float dx, dy, x, y, z, ax = 1, ay, cone = -0.2f, near;
   boolean isDead;

   float f(float lo, float hi) { return lo + r.nextFloat() * (hi - lo); }

   int light() { int v = r.nextInt(256); return colour && r.nextInt(3) == 0 ? v | r.nextInt(256) << 8 | r.nextInt(256) << 16 : v * 0x10101; }

   final int skip = Integer.getInteger("fuzzskip", 0); // bits: 1 player, 2 frame + lamps, 4 squares

   boolean handle(int op, ByteBuffer b, Engine[] es) {
      if (op == Engine.PLAYERSET && (skip & 1) != 0 || op == Engine.STATEENDFRAME && (skip & 2) != 0 || op == Engine.SQUAREENDUPDATE && (skip & 4) != 0) return false;
      if (op == Engine.PLAYERSET) {
         float px = b.getFloat(), py = b.getFloat(), pz = b.getFloat(), a = b.getFloat(), c = b.getFloat();
         boolean d = b.get() != 0, re = b.get() != 0, gh = b.get() != 0, sh = b.get() != 0;
         float t = b.getFloat(), n = b.getFloat(), co = b.getFloat();
         if (hold-- <= 0) {
            hold = r.nextInt(60);
            dz = new int[]{0, 0, 1, 2, -1, 0}[r.nextInt(6)];
            dx = r.nextInt(3) == 0 ? 0 : f(-60, 60); dy = r.nextInt(3) == 0 ? 0 : f(-60, 60);
            cone = f(-1, 1); near = f(0, 1);
            isDead = dead && r.nextInt(6) == 0;
         }
         if (r.nextInt(3) == 0) { ax = f(-1, 1); ay = f(-1, 1); }
         x = px + dx; y = py + dy; z = pz + dz;
         // a player in mid air (no square) leaves the library with sight bits of two updates ago: only with -Dfuzzair=true
         if (!air && !pzopt.JavaLight.existsNow(0, (int)x, (int)y, (int)z)) { x = px; y = py; z = pz; }
         for (Engine e : es) if (e != null) e.playerSet(x, y, z, ax, ay, d || isDead, re, gh, sh, near, n, cone);
         return true;
      }
      if (op == Engine.STATEENDFRAME) {
         float[] v = new float[7];
         for (int k = 0; k < 7; k++) v[k] = b.getFloat();
         boolean clear = b.get() != 0;
         float src = b.getFloat();
         b.getInt();
         if (r.nextInt(40) == 0) sky = light();
         boolean cl = clear || r.nextInt(200) == 0;
         lamps(es);
         float s = r.nextInt(50) == 0 ? 100 : src;
         for (Engine e : es) if (e != null) e.stateEndFrame(v[0], v[1], v[2], v[3], v[4], v[5], v[6], cl, s, sky);
         return true;
      }
      if (op == Engine.SQUAREENDUPDATE) {
         int k = r.nextInt(100);
         boolean n = r.nextBoolean(), o = r.nextBoolean(), t = r.nextBoolean(), q = r.nextInt(4) == 0;
         int side = 4 << r.nextInt(4);
         float[] p = new float[20];
         if (k >= 92) for (int i = 0; i < 20; i++) p[i] = i % 5 < 3 ? (colour && r.nextBoolean() ? r.nextFloat() : 0) : r.nextInt(3) == 0 ? 0 : r.nextFloat();
         for (Engine e : es) {
            if (e == null) continue;
            if (k < 2) e.squareAddDoor(n, o, t);
            else if (k < 4) e.squareAddWindow(n, o, t);
            else if (k < 6) e.squareAddCurtain(side, o);
            else if (k < 8) e.squareAddThumpable(n, o, t, q);
            else if (k < 9) { e.squareAddWindow(n, o, false); e.squareAddCurtain(side, t); e.squareAddDoor(!n, t, o); }
            else if (k >= 92) e.squareSetLightTransmission(p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], p[8], p[9], p[10], p[11], p[12], p[13], p[14], p[15], p[16], p[17], p[18], p[19]);
            e.squareEndUpdate();
         }
         return true;
      }
      return false;
   }

   void lamps(Engine[] es) {
      int what = r.nextInt(60), id = nextId;
      int lx = (int)(x + f(-25, 25)), ly = (int)(y + f(-25, 25)), lz = (int)z + (r.nextInt(3) == 0 ? r.nextInt(3) - 1 : 0), rad = 2 + r.nextInt(14), w = 1 + r.nextInt(7), h = 1 + r.nextInt(7), life = 1 + r.nextInt(300);
      float a = f(0, 1.2f), g = f(0, 1.2f), c = f(0, 1.2f);
      boolean on = r.nextInt(5) > 0;
      if (what == 0 || what == 1 && lamps.size() < 40) {
         nextId++; lamps.add(id);
         for (Engine e : es) if (e != null) e.addLight(id, lx, ly, lz, rad, a, g, c, -1, on);
      } else if (what == 2 && lamps.size() > 0) {
         int k = lamps.remove(r.nextInt(lamps.size()));
         for (Engine e : es) if (e != null) e.removeLight(k);
      } else if (what == 3) {
         nextId++;
         for (Engine e : es) if (e != null) e.addTempLight(id, lx, ly, lz, rad, a, g, c, life);
      } else if (what == 4) {
         nextId++; rooms.add(id);
         for (Engine e : es) if (e != null) e.addRoomLight(id, 5, 6, lx, ly, lz, w, h, on);
      } else if (what == 5 && rooms.size() > 0) {
         int k = rooms.remove(r.nextInt(rooms.size()));
         for (Engine e : es) if (e != null) e.removeRoomLight(k);
      } else if (what == 6 && rooms.size() > 0) {
         int k = rooms.get(r.nextInt(rooms.size()));
         for (Engine e : es) if (e != null) e.setRoomLightActive(k, on);
      } else if (what == 7 && lamps.size() > 0) {
         int k = lamps.get(r.nextInt(lamps.size()));
         for (Engine e : es) if (e != null) { e.setLightActive(k, on); e.setLightColor(k, a, g, c); }
      } else if (what == 8 && torches.size() > 0) {
         int k = torches.remove(r.nextInt(torches.size()));
         for (Engine e : es) if (e != null) e.removeTorch(k);
      }
      if (what == 9 && torches.size() < 6) torches.add(nextId++);
      for (int t : torches) {
         if (r.nextInt(4) != 0) continue;
         float tx = x + (r.nextInt(3) == 0 ? f(-10, 10) : 0), ty = y + (r.nextInt(3) == 0 ? f(-10, 10) : 0), ta = f(-1, 1), tb = f(-1, 1), td = f(1, 20), ts = f(0, 1.5f), dot = f(0, 1);
         boolean cn = r.nextInt(4) > 0;
         int focus = r.nextInt(3) == 0 ? r.nextInt(8) : 0;
         for (Engine e : es) if (e != null) e.updateTorch(t, tx, ty, (int)z, a, g, c, ta, tb, td, ts, cn, dot, focus);
      }
   }
}
