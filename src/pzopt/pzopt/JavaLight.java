package pzopt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;

/**
 * The game's per-square lighting (what libLighting64 computes) in Java: sight, sunlight, lamps, torches, and the colour of every square and
 * of its eight corners. Same entry points and same results as the library; the difference is how the work is organised.
 *
 * The world is held in blocks of 8 x 8 squares, one per chunk level that exists, and a square keeps its values from update to update. An
 * update works out what changed (squares pushed by the game, what the player sees, sunlight, lamps, torches), recolours only those squares
 * and the ones that touch them, and hands the game new copies of the blocks that came out different. The library recomputes and copies every
 * square of every level each time.
 *
 * Threads: the game thread pushes chunks, lamps and the player and reads results; the lighting thread runs DoLightingUpdateNew. The two meet
 * in stateEndUpdate, which swaps the pushed changes for the finished results while no update is running (rendered).
 */
public final class JavaLight {
   // what a square is, bits of st[]
   static final int W = 1, N = 2, E = 4, S = 8, NW = 0x10, NE = 0x20, SE = 0x40, SW = 0x80, UP = 0x100, DOWN = 0x200, OPEN = 0x400, ELEVATED = 0x800, EXISTS = 0x1000, KNOWN = 0x2000;
   // how a square joins its neighbours, bits of der[]: open both ways W E N S, own way out and a square there W E N S, up, down, NW NE SW SE, then 3 bits per corner, then W E N S: closed but light passes
   static final int D_W = 1, D_E = 2, D_N = 4, D_S = 8, D_UP = 0x100, D_DOWN = 0x200, D_NW = 0x400, D_NE = 0x800, D_SW = 0x1000, D_SE = 0x2000, D_CORNER = 14, D_PASS_W = 1 << 26, D_PASS_E = 1 << 27, D_PASS_N = 1 << 28, D_PASS_S = 1 << 29;
   static final int SEEN = 1, CAN_SEE = 2, COULD_SEE = 4;
   /** Ints per square in a published block: sight bits | index of dark << 8, colour, dark, target, sky light, eight corners. */
   static final int OUT = 13;
   /** Ints of one lamp in a list: id, x, y, z, radius, rgb | flags << 24, distance (float bits). */
   static final int LAMP = 7;

   static final float[] DARK = {0f, 1f / 2f, 2f / 3f, 3f / 4f, 4f / 5f, 1f};
   static final int[] DARK_INT = new int[6];
   /** A colour channel times dark, as the library rounds it. */
   static final byte[] SCALE = new byte[6 << 8];

   /** A colour channel to float and back. */
   static final byte[] ROUND = new byte[256];

   static {
      for (int c = 0; c < 256; c++) ROUND[c] = (byte)(int)(c / 255f * 255f);
      for (int k = 0; k < 6; k++) {
         DARK_INT[k] = (int)(DARK[k] * 100000f);
         for (int c = 0; c < 256; c++) SCALE[k << 8 | c] = (byte)(int)(c / 255f * DARK[k] * 255f);
      }
   }

   static final class Lamp {
      int id, x, y, z, radius, life, startLife;
      float r, g, b;
      boolean active;
      final boolean[] known = new boolean[4], on = new boolean[4];
   }

   static final class RoomLamp {
      int id, x, y, z, w, h;
      boolean active;
      final boolean[] known = new boolean[4], on = new boolean[4];
   }

   static final class Torch {
      int id, focus;
      float x, y, z, r, g, b, ax, ay, dist, strength, dot;
      boolean cone;
      final boolean[] known = new boolean[4];

      void copy(Torch t) {
         id = t.id; focus = t.focus; x = t.x; y = t.y; z = t.z; r = t.r; g = t.g; b = t.b; ax = t.ax; ay = t.ay; dist = t.dist; strength = t.strength; dot = t.dot; cone = t.cone;
      }

      boolean same(Torch t) {
         return id == t.id && focus == t.focus && x == t.x && y == t.y && z == t.z && r == t.r && g == t.g && b == t.b && ax == t.ax && ay == t.ay && dist == t.dist && strength == t.strength
            && dot == t.dot && cone == t.cone;
      }
   }

   static final class Player {
      float x, y, z, ax, ay, near, reach, cone;
      boolean dead, risen;

      boolean same(Player p) {
         return p != null && x == p.x && y == p.y && z == p.z && ax == p.ax && ay == p.ay && near == p.near && reach == p.reach && cone == p.cone && dead == p.dead && risen == p.risen;
      }
   }

   /** One pushed level of a chunk. */
   static final class Level {
      final short[] st = new short[64];
      final int[] vis = new int[64];
      final long[] room = new long[64];
      /** Doors, windows, curtains, thumpables: kind << 8 | flags, null where there are none. */
      int[][] things;
      /** Light through the four sides (W N E S, each r g b intensity keep), null where nothing passes. */
      float[][] pass;
   }

   static final class Pushed {
      int kind, a, b, min, max; // SCROLL a = dx, b = dy; CHUNK a, b = chunk coordinates; TELEPORT a, b
      final boolean[] updated;
      final Level[] level;

      Pushed(int kind, int a, int b) {
         this.kind = kind; this.a = a; this.b = b;
         updated = kind == CHUNK ? new boolean[64] : null;
         level = kind == CHUNK ? new Level[64] : null;
      }
   }

   static final int SCROLL = 0, CHUNK = 1, TELEPORT = 2;

   /** What the game pushed since the last swap. */
   static final class Changes {
      final ArrayList<Pushed> list = new ArrayList<>();
      final HashMap<Long, Pushed> chunks = new HashMap<>();
      final ArrayList<Lamp> added = new ArrayList<>(), removed = new ArrayList<>();
      Player player;
      boolean frame, cacheCleared, lastPlayer;
      float lightSourceUpdate;
      int sky, frames;

      void clear() {
         list.clear(); chunks.clear(); added.clear(); removed.clear();
         player = null;
         frame = cacheCleared = lastPlayer = false;
         lightSourceUpdate = 0; frames = 0;
      }
   }

   /** What the game reads. */
   static final class Results {
      int wx, wy; // chunk coordinates of the corner
      final int[][] out, lamps;
      final long[] exists;
      final boolean[] done;
      boolean scrolled;
      long[] rooms = new long[0];
      int roomCount;

      Results(int w) {
         out = new int[64 * w * w][];
         lamps = new int[64 * w * w][];
         exists = new long[64 * w * w];
         done = new boolean[w * w];
      }
   }

   static final State[] states = new State[4];
   static State open;
   static Pushed openChunk;
   static int openLevel = -1, openSquare = -1;
   static final HashMap<Integer, Lamp> lampById = new HashMap<>();
   static final HashMap<Integer, RoomLamp> roomLampById = new HashMap<>();
   static final ArrayList<Lamp> lamps = new ArrayList<>(), removedLamps = new ArrayList<>();
   static final ArrayList<RoomLamp> roomLamps = new ArrayList<>(), removedRoomLamps = new ArrayList<>();
   static final ArrayList<Torch> torches = new ArrayList<>();
   static final Object torchLock = new Object();
   static final java.lang.invoke.VarHandle LONGS = java.lang.invoke.MethodHandles.arrayElementVarHandle(long[].class);

   // ------------------------------------------------------------------------------------------------ the update, one per player

   static final class State {
      final int player, w, size;
      Changes in = new Changes(), work = new Changes();
      volatile boolean rendered, started, broken;
      volatile Results front;
      Results back;
      int counter;
      /** Unread changes: per chunk level one bit a square (read and cleared by the game), and the library's per level flags, two sets that take turns. */
      final long[] dirty, newDirty;
      boolean[][] chunkDirty = new boolean[64][], chunkDirtyNew = new boolean[64][];
      int[] changedSlots = new int[1024];
      int changedCount;
      final boolean[] slotChanged;

      // the window
      int wx, wy;
      boolean scrolled;
      final int[] tab; // chunk level -> block or -1
      final int[] colOf, rowOf; // chunk column / row of the window -> its part of the slot
      final boolean[] chunk, done; // per chunk column: there is one, it has been lit
      final int[] chunkMin, chunkMax;
      int minZ, maxZ;

      // blocks
      int blocks;
      int[] free = new int[256];
      int freeCount;
      int[] nb = new int[0], bx = new int[0], by = new int[0], bz = new int[0], bslot = new int[0];
      long[] ex = new long[0], infoMask = new long[0], vertMask = new long[0], colourMask = new long[0], pubMask = new long[0], dirtyMask = new long[0];
      Level[] level = new Level[0];
      int[][] lampList = new int[0][], oldLampList = new int[0][], torchList = new int[0][];
      // squares: block << 6 | y & 7 << 3 | x & 7
      short[] st = new short[0];
      int[] vis = new int[0], der = new int[0], sky = new int[0], sky2 = new int[0], info = new int[0], low = new int[0], high = new int[0], vert = new int[0], visKnown = new int[0], visBlocked = new int[0];
      long[] room = new long[0];
      byte[] vs = new byte[0], tgt = new byte[0], dk = new byte[0], lampCount = new byte[0], lampNew = new byte[0], oldLampCount = new byte[0], torchCount = new byte[0];
      int[] count = new int[0], torchRgb = new int[0];
      boolean[] clear = new boolean[0]; // line of sight
      Torch[] torchOf = new Torch[0];
      float[] torchDist = new float[0];
      int[] torchCells = new int[256];
      int torchCellCount;

      // frame values
      Player me, seenAs;
      int skyLight, lastSkyLight = -1, frames;
      float lightSourceUpdate;
      boolean cacheCleared, tempLamps, updateLamps;
      int cacheX, cacheY, cacheZ;
      final byte[] cache = new byte[32 * 200 * 200];
      final ArrayList<Lamp> myLamps = new ArrayList<>();
      final ArrayList<RoomLamp> myRoomLamps = new ArrayList<>();
      final ArrayList<Torch> myTorches = new ArrayList<>();
      ArrayList<Torch> torchNow = new ArrayList<>(), torchLast = new ArrayList<>();
      int torchFloor = Integer.MIN_VALUE;
      long[] roomSet = new long[64];
      int roomCount;
      int[] queue = new int[4096];
      final ArrayList<int[]> outPool = new ArrayList<>(), lampPool = new ArrayList<>(), listPool = new ArrayList<>();
      final byte[] relink; // 1 = the whole chunk, 2 = its rim

      State(int player, int wx, int wy, int w) {
         this.player = player; this.w = w; this.wx = wx; this.wy = wy;
         size = w * w;
         tab = new int[64 * size];
         colOf = new int[w]; rowOf = new int[w];
         window();
         Arrays.fill(tab, -1);
         dirty = new long[64 * size];
         newDirty = new long[64 * size];
         slotChanged = new boolean[64 * size];
         for (int z = 0; z < 64; z++) { chunkDirty[z] = new boolean[size]; chunkDirtyNew[z] = new boolean[size]; }
         chunk = new boolean[size]; done = new boolean[size]; relink = new byte[size];
         chunkMin = new int[size]; chunkMax = new int[size];
         front = new Results(w); back = new Results(w);
         front.wx = back.wx = wx; front.wy = back.wy = wy;
      }

      int slot(int cx, int cy) { return Math.floorMod(cx, w) + Math.floorMod(cy, w) * w; }

      void window() {
         for (int k = 0; k < w; k++) { colOf[k] = Math.floorMod(wx + k, w); rowOf[k] = Math.floorMod(wy + k, w) * w; }
      }

      boolean inside(int cx, int cy) { return cx >= wx && cy >= wy && cx < wx + w && cy < wy + w; }

      /** The square at a world position, or -1. */
      int at(int x, int y, int z) {
         int cx = (x >> 3) - wx, cy = (y >> 3) - wy, w = this.w;
         if (cx < 0 || cy < 0 || cx >= w || cy >= w || z < 0 || z > 63) return -1;
         int b = tab[z * size + rowOf[cy] + colOf[cx]];
         if (b < 0) return -1;
         int i = b << 6 | (y & 7) << 3 | x & 7;
         return (st[i] & EXISTS) != 0 ? i : -1;
      }

      int x(int i) { return bx[i >> 6] + (i & 7); }

      int y(int i) { return by[i >> 6] + (i >> 3 & 7); }

      // -------------------------------------------------------------------------------------------- blocks

      int newBlock(int z, int slot, int cx, int cy) {
         int b;
         if (freeCount > 0) b = free[--freeCount];
         else {
            b = blocks++;
            if (b >= bx.length) grow(Math.max(512, b + b / 2));
         }
         bx[b] = cx << 3; by[b] = cy << 3; bz[b] = z; bslot[b] = z * size + slot;
         ex[b] = infoMask[b] = vertMask[b] = colourMask[b] = pubMask[b] = dirtyMask[b] = 0;
         for (int i = b << 6, end = i + 64; i < end; i++) {
            st[i] = 0; der[i] = 0; vs[i] = 0; tgt[i] = 0; torchRgb[i] = 0; torchOf[i] = null; clear[i] = false;
            forget(i);
         }
         return b;
      }

      /** No earlier results for this square: whatever comes out is new. */
      void forget(int i) {
         info[i] = low[i] = high[i] = -1; sky[i] = -1; dk[i] = -1; count[i] = -1;
         Arrays.fill(vert, i * 8, i * 8 + 8, 0);
      }

      void grow(int n) {
         nb = Arrays.copyOf(nb, n * 10); bx = Arrays.copyOf(bx, n); by = Arrays.copyOf(by, n); bz = Arrays.copyOf(bz, n); bslot = Arrays.copyOf(bslot, n);
         ex = Arrays.copyOf(ex, n); infoMask = Arrays.copyOf(infoMask, n); vertMask = Arrays.copyOf(vertMask, n); colourMask = Arrays.copyOf(colourMask, n);
         pubMask = Arrays.copyOf(pubMask, n); dirtyMask = Arrays.copyOf(dirtyMask, n);
         level = Arrays.copyOf(level, n); lampList = Arrays.copyOf(lampList, n); oldLampList = Arrays.copyOf(oldLampList, n); torchList = Arrays.copyOf(torchList, n);
         int s = n << 6;
         st = Arrays.copyOf(st, s); vis = Arrays.copyOf(vis, s); der = Arrays.copyOf(der, s); sky = Arrays.copyOf(sky, s); sky2 = Arrays.copyOf(sky2, s); info = Arrays.copyOf(info, s);
         low = Arrays.copyOf(low, s); high = Arrays.copyOf(high, s); vert = Arrays.copyOf(vert, s * 8); visKnown = Arrays.copyOf(visKnown, s); visBlocked = Arrays.copyOf(visBlocked, s);
         room = Arrays.copyOf(room, s); vs = Arrays.copyOf(vs, s); tgt = Arrays.copyOf(tgt, s); dk = Arrays.copyOf(dk, s); lampCount = Arrays.copyOf(lampCount, s); lampNew = Arrays.copyOf(lampNew, s);
         oldLampCount = Arrays.copyOf(oldLampCount, s); torchCount = Arrays.copyOf(torchCount, s); count = Arrays.copyOf(count, s); torchRgb = Arrays.copyOf(torchRgb, s);
         clear = Arrays.copyOf(clear, s); torchOf = Arrays.copyOf(torchOf, s); torchDist = Arrays.copyOf(torchDist, s);
      }

      void dropBlock(int b) {
         int s = bslot[b];
         tab[s] = -1;
         back.out[s] = null; back.lamps[s] = null; back.exists[s] = 0;
         changed(s);
         ex[b] = infoMask[b] = vertMask[b] = colourMask[b] = pubMask[b] = dirtyMask[b] = 0;
         level[b] = null;
         if (lampList[b] != null) { lampListPool.add(lampList[b]); lampList[b] = null; }
         if (torchList[b] != null) { listPool.add(torchList[b]); torchList[b] = null; }
         for (int i = b << 6, end = i + 64; i < end; i++) {
            st[i] = 0; lampCount[i] = 0; torchCount[i] = 0; torchRgb[i] = 0; torchOf[i] = null; tgt[i] = 0;
         }
         if (freeCount == free.length) free = Arrays.copyOf(free, freeCount * 2);
         free[freeCount++] = b;
      }

      void changed(int slot) {
         if (slotChanged[slot]) return;
         slotChanged[slot] = true;
         if (changedCount == changedSlots.length) changedSlots = Arrays.copyOf(changedSlots, changedCount * 2);
         changedSlots[changedCount++] = slot;
      }

      void touch(int cx, int cy) {
         for (int y = cy - 1; y <= cy + 1; y++) for (int x = cx - 1; x <= cx + 1; x++) if (inside(x, y)) relink[slot(x, y)] |= x == cx && y == cy ? 1 : 2;
      }

      void dropChunk(int cx, int cy) {
         int s = slot(cx, cy);
         if (!chunk[s]) return;
         for (int z = chunkMin[s]; z <= chunkMax[s]; z++) if (tab[z * size + s] >= 0) dropBlock(tab[z * size + s]);
         chunk[s] = done[s] = false;
      }

      // -------------------------------------------------------------------------------------------- pushed changes

      /** Bring the back results up to the front ones: only what the last update changed differs. */
      void sync() {
         Results f = front, b = back;
         for (int k = 0; k < changedCount; k++) {
            int s = changedSlots[k];
            slotChanged[s] = false;
            if (b.out[s] != f.out[s]) { if (b.out[s] != null) outPool.add(b.out[s]); b.out[s] = f.out[s]; }
            if (b.lamps[s] != f.lamps[s]) { if (b.lamps[s] != null) lampPool.add(b.lamps[s]); b.lamps[s] = f.lamps[s]; }
            b.exists[s] = f.exists[s];
         }
         changedCount = 0;
      }

      boolean apply() {
         scrolled = false;
         frames = 0;
         boolean pushed = false;
         Changes c = work;
         for (int k = 0; k < c.list.size(); k++) {
            Pushed p = c.list.get(k);
            if (p.kind == CHUNK) { install(p); pushed = true; }
            else {
               int ox = wx, oy = wy, nx = p.kind == TELEPORT ? p.a : wx + p.a, ny = p.kind == TELEPORT ? p.b : wy + p.b;
               for (int cy = oy; cy < oy + w; cy++) {
                  for (int cx = ox; cx < ox + w; cx++) {
                     if (p.kind == TELEPORT || cx < nx || cy < ny || cx >= nx + w || cy >= ny + w) dropChunk(cx, cy);
                  }
               }
               wx = nx; wy = ny;
               window();
               scrolled = true;
            }
         }
         if (scrolled) {
            // the neighbours of what went away: the rim of the window is cheap enough
            for (int s = 0; s < w; s++) {
               for (int d = 0; d < 3; d++) {
                  if (d >= w) break;
                  relink[slot(wx + s, wy + d)] |= 2; relink[slot(wx + s, wy + w - 1 - d)] |= 2; relink[slot(wx + d, wy + s)] |= 2; relink[slot(wx + w - 1 - d, wy + s)] |= 2;
               }
            }
            cacheCleared = true;
         }
         if (c.player != null) me = c.player;
         if (c.frame) {
            skyLight = c.sky;
            cacheCleared |= c.cacheCleared;
            if (c.lightSourceUpdate > 30f) lightSourceUpdate = c.lightSourceUpdate;
            if (c.lastPlayer) frames = c.frames;
         }
         for (int k = 0; k < c.removed.size(); k++) { myLamps.remove(c.removed.get(k)); c.removed.get(k).known[player] = false; lightSourceUpdate = 100f; }
         if (c.added.size() > 0) { myLamps.addAll(c.added); lightSourceUpdate = 100f; }
         c.clear();
         updateLamps = pushed || tempLamps || lightSourceUpdate > 30f;
         return pushed;
      }

      void install(Pushed p) {
         if (!inside(p.a, p.b)) return;
         int s = slot(p.a, p.b);
         boolean had = chunk[s], lit = had && done[s];
         if (had) for (int z = chunkMin[s]; z <= chunkMax[s]; z++) if ((z < p.min || z > p.max) && tab[z * size + s] >= 0) dropBlock(tab[z * size + s]);
         chunk[s] = true; done[s] = lit;
         chunkMin[s] = p.min; chunkMax[s] = p.max;
         for (int z = p.min; z <= p.max; z++) {
            int b = tab[z * size + s];
            if (b >= 0 && !p.updated[z]) continue;
            Level l = p.level[z];
            if (l == null) l = new Level();
            boolean old = b >= 0;
            if (!old) { b = newBlock(z, s, p.a, p.b); tab[z * size + s] = b; }
            level[b] = l;
            long e = 0;
            for (int c = 0, i = b << 6; c < 64; c++, i++) {
               int n = l.st[c], was = st[i];
               st[i] = (short)n; vis[i] = l.vis[c]; room[i] = l.room[c];
               if ((n & EXISTS) == 0) {
                  if ((was & EXISTS) != 0) { forget(i); vs[i] = 0; tgt[i] = 0; torchRgb[i] = 0; torchOf[i] = null; clear[i] = false; }
                  continue;
               }
               e |= 1L << c;
               if ((was & EXISTS) == 0 && !lit) vs[i] = (byte)((n & KNOWN) != 0 ? SEEN : 0);
            }
            ex[b] = e;
            back.exists[z * size + s] = e;
            changed(z * size + s);
            infoMask[b] = colourMask[b] = pubMask[b] = dirtyMask[b] = e;
         }
         touch(p.a, p.b);
      }

      // -------------------------------------------------------------------------------------------- neighbours

      static final int[] NB_X = {-1, 1, 0, 0, -1, 1, -1, 1, 0, 0}, NB_Y = {0, 0, -1, 1, -1, -1, 1, 1, 0, 0}, NB_Z = {0, 0, 0, 0, 0, 0, 0, 0, 1, -1};
      static final int[] OWN = {W, E, N, S, NW, NE, SW, SE, UP, DOWN}, BACK = {E, W, S, N, SE, SW, NE, NW, DOWN, UP};
      static final int TO_W = 0, TO_E = 1, TO_N = 2, TO_S = 3, TO_NW = 4, TO_NE = 5, TO_SW = 6, TO_SE = 7, TO_UP = 8, TO_DOWN = 9;

      /** The neighbour in one of the ten directions, whether a square is there or not; -1 without a block. */
      int next(int i, int d) {
         int c = i & 63, b = i >> 6;
         switch (d) {
            case TO_W: if ((c & 7) != 0) return i - 1; c += 7; break;
            case TO_E: if ((c & 7) != 7) return i + 1; c -= 7; break;
            case TO_N: if (c >= 8) return i - 8; c += 56; break;
            case TO_S: if (c < 56) return i + 8; c -= 56; break;
            case TO_NW: if ((c & 7) != 0) return next(i - 1, TO_N); if (c >= 8) return next(i - 8, TO_W); c = 63; break;
            case TO_NE: if ((c & 7) != 7) return next(i + 1, TO_N); if (c >= 8) return next(i - 8, TO_E); c = 56; break;
            case TO_SW: if ((c & 7) != 0) return next(i - 1, TO_S); if (c < 56) return next(i + 8, TO_W); c = 7; break;
            case TO_SE: if ((c & 7) != 7) return next(i + 1, TO_S); if (c < 56) return next(i + 8, TO_E); c = 0; break;
            default:
         }
         int n = nb[b * 10 + d];
         return n < 0 ? -1 : n << 6 | c;
      }

      int square(int i, int d) {
         int j = next(i, d);
         return j >= 0 && (st[j] & EXISTS) != 0 ? j : -1;
      }

      /** Both squares are there and one of them says the way is open. */
      boolean joined(int i, int d) {
         int j = square(i, d);
         return j >= 0 && ((st[i] & OWN[d]) != 0 || (st[j] & BACK[d]) != 0);
      }

      void relinkAll() {
         for (int cy = wy; cy < wy + w; cy++) {
            for (int cx = wx; cx < wx + w; cx++) {
               int s = slot(cx, cy);
               if (relink[s] == 0) continue;
               if (!chunk[s]) continue;
               for (int z = chunkMin[s]; z <= chunkMax[s]; z++) {
                  int b = tab[z * size + s];
                  if (b < 0) continue;
                  for (int d = 0; d < 10; d++) {
                     int zz = z + NB_Z[d], xx = cx + NB_X[d], yy = cy + NB_Y[d];
                     nb[b * 10 + d] = zz < 0 || zz > 63 || !inside(xx, yy) ? -1 : tab[zz * size + slot(xx, yy)];
                  }
               }
            }
         }
         for (int cy = wy; cy < wy + w; cy++) {
            for (int cx = wx; cx < wx + w; cx++) {
               int s = slot(cx, cy);
               if (relink[s] == 0) continue;
               long mask = (relink[s] & 1) != 0 ? -1L : 0xff818181818181ffL;
               relink[s] = 0;
               if (!chunk[s]) continue;
               for (int z = chunkMin[s]; z <= chunkMax[s]; z++) {
                  int b = tab[z * size + s];
                  if (b >= 0) link(b, mask);
               }
            }
         }
      }

      /** The way each of these squares joins its neighbours. */
      void link(int b, long mask) {
         boolean passes = level[b].pass != null;
         for (int k = 0; k < 4; k++) if (nb[b * 10 + k] >= 0) passes |= level[nb[b * 10 + k]].pass != null;
         for (long m = ex[b] & mask; m != 0; m &= m - 1) {
            int c = Long.numberOfTrailingZeros(m), i = b << 6 | c, own = st[i], d = 0;
            visKnown[i] = 0;
            if ((own & 0xff) == 0xff && square(i, 0) >= 0 && square(i, 1) >= 0 && square(i, 2) >= 0 && square(i, 3) >= 0 && square(i, 4) >= 0 && square(i, 5) >= 0 && square(i, 6) >= 0 && square(i, 7) >= 0) {
               d = 0xff | 0xf * D_NW | 0xfff << D_CORNER; // open all round
               if ((own & UP) != 0 && square(i, TO_UP) >= 0) d |= D_UP;
               if ((own & DOWN) != 0 && square(i, TO_DOWN) >= 0) d |= D_DOWN;
               relinked(b, c, i, d);
               continue;
            }
            boolean w = joined(i, TO_W), e = joined(i, TO_E), n = joined(i, TO_N), s = joined(i, TO_S);
            if (w) d |= D_W;
            if (e) d |= D_E;
            if (n) d |= D_N;
            if (s) d |= D_S;
            for (int k = 0; k < 4; k++) if ((own & OWN[k]) != 0 && square(i, k) >= 0) d |= 0x10 << k;
            if ((own & UP) != 0 && square(i, TO_UP) >= 0) d |= D_UP;
            if ((own & DOWN) != 0 && square(i, TO_DOWN) >= 0) d |= D_DOWN;
            for (int k = 0; k < 4; k++) if ((own & OWN[4 + k]) != 0 && square(i, 4 + k) >= 0) d |= D_NW << k;
            d |= corner(i, w, n, (d & D_NW) != 0, TO_W, TO_N, TO_NW, NE, SW) << D_CORNER;
            d |= corner(i, e, n, (d & D_NE) != 0, TO_E, TO_N, TO_NE, NW, SE) << D_CORNER + 3;
            d |= corner(i, e, s, (d & D_SE) != 0, TO_E, TO_S, TO_SE, SW, NE) << D_CORNER + 6;
            d |= corner(i, w, s, (d & D_SW) != 0, TO_W, TO_S, TO_SW, SE, NW) << D_CORNER + 9;
            if (passes) for (int k = 0; k < 4; k++) if ((d & 1 << k) == 0 && lets(i, k)) d |= D_PASS_W << k;
            relinked(b, c, i, d);
         }
      }

      static final int[] SIDE = {0, 10, 5, 15}, OTHER_SIDE = {10, 0, 15, 5}; // where W E N S are in the light through a square's sides

      boolean lets(int i, int d) {
         int j = square(i, d);
         if (j < 0) return false;
         float[] p = pass(i), q = pass(j);
         return p != null && p[SIDE[d] + 3] > 0f || q != null && q[OTHER_SIDE[d] + 3] > 0f;
      }

      void relinked(int b, int c, int i, int d) {
         if (d == der[i]) return;
         der[i] = d;
         long bit = 1L << c;
         infoMask[b] |= bit;
         colourMask[b] |= bit;
         vertMask[b] |= bit;
      }

      /** Which of the other three squares round a corner this square's corner takes light from: 1 = side a, 2 = side b, 4 = the one across. */
      int corner(int i, boolean toA, boolean toB, boolean toX, int a, int b, int x, int aToB, int bToA) {
         int ia = square(i, a), ib = square(i, b), ix = square(i, x);
         boolean ab = ia >= 0 && ib >= 0 && (st[ia] & aToB) != 0, ba = ia >= 0 && ib >= 0 && (st[ib] & bToA) != 0;
         boolean ax = ia >= 0 && ix >= 0 && joined(ia, b), bxx = ib >= 0 && ix >= 0 && joined(ib, a);
         boolean ra = toA, rb = toB, rx = toX;
         for (int k = 0; k < 2; k++) {
            ra |= rb && ba || rx && ax;
            rb |= ra && ab || rx && bxx;
            rx |= ra && ax || rb && bxx;
         }
         return (ra ? 1 : 0) | (rb ? 2 : 0) | (rx ? 4 : 0);
      }

      // -------------------------------------------------------------------------------------------- sight

      static final int CURTAIN = 1, DOOR = 2, THUMPABLE = 3, WINDOW = 4;
      static final int CLEAR = 0, THROUGH_DOOR = 1, THROUGH_WINDOW = 2, BLOCKED = 3;

      /** What a thing between two neighbouring squares does to sight; dx, dy = from the first square to the second. */
      static int through(int thing, boolean onFrom, int dx, int dy) {
         int f = thing & 255;
         boolean open = (f & 1) != 0, north = (f & 2) != 0;
         switch (thing >> 8) {
            case CURTAIN:
               if (open) return CLEAR;
               boolean nearSide = (f & (onFrom ? 0xc : 0x30)) != 0;
               return (nearSide ? (north ? dy < 0 : dx < 0) : (north ? dy > 0 : dx > 0)) ? BLOCKED : CLEAR;
            case THUMPABLE:
               if ((f & 8) != 0) return CLEAR;
            case DOOR: {
               boolean n = open != north;
               boolean crosses = onFrom ? (n ? dy < 0 : dx < 0) : (n ? dy > 0 : dx > 0);
               if (!crosses) return CLEAR;
               boolean bit = (f & 4) != 0;
               return (thing >> 8 == DOOR ? !bit : bit) ? BLOCKED : THROUGH_DOOR;
            }
            default: {
               boolean crosses = onFrom ? (north ? dy < 0 : dx < 0) : (north ? dy > 0 : dx > 0);
               if (!crosses) return CLEAR;
               return (f & 4) != 0 ? BLOCKED : THROUGH_WINDOW;
            }
         }
      }

      int things(int i, boolean onFrom, int dx, int dy, int so) {
         int[][] t = level[i >> 6].things;
         int[] a = t == null ? null : t[i & 63];
         if (a == null) return so;
         for (int thing : a) {
            int r = through(thing, onFrom, dx, dy);
            if (r == BLOCKED) return BLOCKED;
            if (r != CLEAR) so = r;
         }
         return so;
      }

      /** Sight from a square to the one next to it. */
      int look(int i, int dx, int dy, int dz, boolean diagonal) {
         int x = x(i), y = y(i), z = bz[i >> 6];
         if (dz == 1 && (dx | dy) != 0 && (st[i] & ELEVATED) != 0) {
            int up = at(x, y, z + 1);
            if (up >= 0) { i = up; z++; dz = 0; }
         } else if (dz == -1 && (dx | dy) != 0) {
            int low = at(x + dx, y + dy, z - 1);
            if (low >= 0 && (st[low] & ELEVATED) != 0) dz = 0;
         }
         if (!diagonal || dx == 0 || dy == 0) {
            int to = at(x + dx, y + dy, z + dz), r = CLEAR;
            if (to >= 0 && dz == 0) {
               r = things(i, true, dx, dy, r);
               if (r != BLOCKED) r = things(to, false, dx, dy, r);
               if (r == BLOCKED) return BLOCKED;
            }
            return (vis[i] >> (dy + 1) * 3 + dx + 1 + (dz + 1) * 9 & 1) != 0 ? BLOCKED : r;
         }
         int a = look(i, dx, 0, dz, false);
         if (a == BLOCKED) return BLOCKED;
         int b = look(i, 0, dy, dz, false);
         if (b == BLOCKED) return BLOCKED;
         if (a != THROUGH_WINDOW && b != THROUGH_WINDOW && look(i, dx, dy, dz, false) == BLOCKED) return BLOCKED;
         int to = at(x + dx, y + dy, z + dz);
         if (to < 0) return CLEAR;
         a = look(to, -dx, 0, -dz, false);
         if (a == BLOCKED) return BLOCKED;
         b = look(to, 0, -dy, -dz, false);
         if (b == BLOCKED) return BLOCKED;
         if (a == THROUGH_WINDOW || b == THROUGH_WINDOW) return CLEAR;
         return look(to, -dx, -dy, -dz, false);
      }

      /** The same for a pair, remembered until a chunk near it is pushed. */
      boolean blocked(int i, int dx, int dy, int dz) {
         if (dx < -1 || dy < -1 || dz < -1 || dx > 1 || dy > 1 || dz > 1) return true;
         int bit = 1 << (dz + 1) * 9 + (dy + 1) * 3 + dx + 1;
         if ((visKnown[i] & bit) == 0) {
            visKnown[i] |= bit;
            if (look(i, dx, dy, dz, true) == BLOCKED) visBlocked[i] |= bit;
            else visBlocked[i] &= ~bit;
         }
         return (visBlocked[i] & bit) != 0;
      }

      static int cell(int dx, int dy, int dz) { return ((dz + 16) * 200 + dy + 100) * 200 + dx + 100; }

      static int floor(float v) { int i = (int)v; return v < i ? i - 1 : i; }

      /** The player's square sees this one: a walk along the longest axis, every cell it passes keeps the answer for the later ones. */
      boolean lineClear(int i, int x1, int y1, int z1, int x0, int y0, int z0) {
         if (z1 == z0 - 1 && (st[i] & ELEVATED) != 0) z1 = z0;
         int dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
         if (dz > 15 || dy > 99 || dx > 99 || dx < -100 || dy < -100 || dz < -16) return false;
         byte[] cache = this.cache;
         int target = cell(dx, dy, dz);
         if (cache[target] != 0) return cache[target] == 1;
         int prev = at(x0, y0, z0);
         float fx = dx, fy = dy, fz = dz, ax = Math.abs(fx), ay = Math.abs(fy), az = Math.abs(fz);
         byte v = 1;
         int step, n, sx = 0, sy = 0, sz = 0; // the axis with a whole step, the two others in fractions
         float u, uStep, t, tStep;
         if (ax > ay && ax > az) {
            sx = step = dx < 0 ? -1 : 1; n = Math.abs(dx);
            u = y0 + 0.5f; uStep = fy / fx * step; t = z0 + 0.5f; tStep = fz / fx * step;
         } else if (ay >= ax && ay > az) {
            sy = step = dy < 0 ? -1 : 1; n = Math.abs(dy);
            u = x0 + 0.5f; uStep = fx / fy * step; t = z0 + 0.5f; tStep = fz / fy * step;
         } else {
            if (dz == 0) { cache[target] = 1; return true; }
            sz = step = dz < 0 ? -1 : 1; n = Math.abs(dz);
            u = x0 + 0.5f; uStep = fx / fz * step; t = y0 + 0.5f; tStep = fy / fz * step;
         }
         int x = x0, y = y0, z = z0;
         for (; n > 0; n--) {
            u = uStep + u; t = tStep + t;
            int xx, yy, zz;
            if (sx != 0) { xx = x + sx; yy = floor(u); zz = floor(t); }
            else if (sy != 0) { yy = y + sy; xx = floor(u); zz = floor(t); }
            else { zz = z + sz; xx = floor(u); yy = floor(t); }
            if (v == 1) { // once blocked only the cells behind are left to fill
               int cur = at(xx, yy, zz);
               if (prev >= 0 && cur >= 0 && blocked(cur, x - xx, y - yy, z - zz)) v = 4;
               prev = cur;
            }
            int cell = cell(xx - x0, yy - y0, zz - z0);
            if (cache[cell] == 0) cache[cell] = v;
            x = xx; y = yy; z = zz;
         }
         cache[target] = v;
         return v == 1;
      }

      void linesOfSight(int px, int py, int pz) {
         int h = w << 3, half = h / 2, x0 = wx << 3, y0 = wy << 3;
         for (int z = minZ; z <= maxZ; z++) {
            for (int k = 0; k < h; k++) {
               int y = y0 + (k < half ? k : h - 1 - (k - half)), row = z * size + rowOf[(y >> 3) - wy], shift = (y & 7) << 3;
               for (int cx = wx; cx < wx + w; cx++) {
                  int b = tab[row + colOf[cx - wx]];
                  if (b < 0) continue;
                  for (int m = (int)(ex[b] >>> shift) & 255; m != 0; m &= m - 1) {
                     int c = Integer.numberOfTrailingZeros(m), i = b << 6 | shift | c;
                     clear[i] = lineClear(i, (cx << 3) + c, y, z, px, py, pz);
                  }
               }
            }
         }
      }

      /** Mark a square and its four neighbours: how dark a square is depends on what is seen next to it. */
      void markCross(int b, long m) {
         infoMask[b] |= (m | (m & 0x7f7f7f7f7f7f7f7fL) << 1 | (m & 0xfefefefefefefefeL) >>> 1 | m << 8 | m >>> 8) & ex[b];
         int n;
         if ((m & 0x0101010101010101L) != 0 && (n = nb[b * 10 + TO_W]) >= 0) infoMask[n] |= (m & 0x0101010101010101L) << 7 & ex[n];
         if ((m & 0x8080808080808080L) != 0 && (n = nb[b * 10 + TO_E]) >= 0) infoMask[n] |= (m & 0x8080808080808080L) >>> 7 & ex[n];
         if ((m & 0xffL) != 0 && (n = nb[b * 10 + TO_N]) >= 0) infoMask[n] |= m << 56 & ex[n];
         if ((m & 0xff00000000000000L) != 0 && (n = nb[b * 10 + TO_S]) >= 0) infoMask[n] |= m >>> 56 & ex[n];
      }

      void sight(int mySquare) {
         roomCount = 0;
         Player p = me;
         if (p.dead && !p.risen) {
            for (int s = minZ * size; s < (maxZ + 1) * size; s++) {
               int b = tab[s];
               if (b < 0) continue;
               for (long m = ex[b]; m != 0; m &= m - 1) vs[b << 6 | Long.numberOfTrailingZeros(m)] = 7;
               dirtyMask[b] |= ex[b]; pubMask[b] |= ex[b];
            }
            return;
         }
         if (mySquare < 0) return;
         float ax = p.ax, ay = p.ay, len = (float)Math.sqrt(ax * ax + ay * ay);
         if (len != 0f) { ax /= len; ay /= len; } else ax = ay = 0f;
         float near = (1f - p.near) * p.reach, cone = p.cone;
         for (int s = minZ * size; s < (maxZ + 1) * size; s++) {
            int b = tab[s];
            if (b < 0) continue;
            long changed = 0, moved = 0;
            for (long m = ex[b]; m != 0; m &= m - 1) {
               int c = Long.numberOfTrailingZeros(m), i = b << 6 | c, seen = vs[i] & SEEN, v = seen;
               if (clear[i]) {
                  v |= COULD_SEE;
                  float dx = p.x - (bx[b] + (c & 7) + 0.5f), dy = p.y - (by[b] + (c >> 3) + 0.5f), d = (float)Math.sqrt(dy * dy + dx * dx), dot;
                  if (i == mySquare || d < near) dot = -1f;
                  else if (d == 0f) dot = 0f;
                  else dot = dx / d * ax + ay * (dy / d);
                  if (!(cone < dot)) v = SEEN | CAN_SEE | COULD_SEE;
                  if (room[i] != -1L) addRoom(room[i]);
               }
               if (v == vs[i] && tgt[i] == (v & SEEN)) continue;
               long bit = 1L << c;
               changed |= bit;
               vs[i] = (byte)v;
               if (tgt[i] != (v & SEEN) || seen != (v & SEEN)) { tgt[i] = (byte)(v & SEEN); moved |= bit; }
            }
            if (changed != 0) {
               dirtyMask[b] |= changed; pubMask[b] |= changed; infoMask[b] |= changed;
               if (moved != 0) markCross(b, moved);
            }
         }
      }

      void addRoom(long id) {
         for (int k = roomCount; --k >= 0; ) if (roomSet[k] == id) return;
         if (roomCount == roomSet.length) roomSet = Arrays.copyOf(roomSet, roomCount * 2);
         roomSet[roomCount++] = id;
      }

      // -------------------------------------------------------------------------------------------- sunlight

      int[] queueGrown() { return queue = Arrays.copyOf(queue, queue.length * 2); }

      void sunlight() {
         int[] s2 = sky2;
         int full = skyLight;
         for (int s = minZ * size; s < (maxZ + 1) * size; s++) if (tab[s] >= 0) Arrays.fill(s2, tab[s] << 6, (tab[s] << 6) + 64, 0);
         int n = 0;
         for (int s = 0; s < size; s++) {
            if (!chunk[s]) continue;
            long open = -1L;
            for (int z = chunkMax[s]; z >= chunkMin[s] && open != 0; z--) {
               int b = tab[z * size + s];
               if (b < 0) continue;
               for (long m = ex[b] & open; m != 0; m &= m - 1) {
                  int c = Long.numberOfTrailingZeros(m), i = b << 6 | c;
                  if ((st[i] & OPEN) == 0 || room[i] != -1L) { open &= ~(1L << c); continue; }
                  s2[i] = full;
                  if (n == queue.length) queueGrown();
                  queue[n++] = i;
               }
            }
         }
         for (int k = 0; k < n; k++) {
            int i = queue[k], own = s2[i], d = der[i];
            int j;
            for (int e = 0; e < 4; e++) if ((d & (D_W | D_PASS_W) << e) != 0) n = sunTo(i, next(i, e), own, (d & 1 << e) != 0, SIDE[e], OTHER_SIDE[e], 16, n);
            if ((d & D_DOWN) != 0 && bz[i >> 6] == 32) {
               j = square(i, TO_DOWN);
               if ((st[j] & OPEN) == 0 || room[j] != -1L) n = sunTo(i, j, own, true, 0, 0, 32, n);
            }
         }
         for (int s = minZ * size; s < (maxZ + 1) * size; s++) {
            int b = tab[s];
            if (b < 0) continue;
            long diff = 0;
            for (int i = b << 6, c = 0; c < 64; c++, i++) if (sky[i] != s2[i]) diff |= 1L << c;
            infoMask[b] |= diff & ex[b];
         }
         sky2 = sky;
         sky = s2;
      }

      int sunTo(int i, int j, int own, boolean open, int side, int otherSide, int step, int n) {
         int[] s2 = sky2;
         int r = own & 255, g = own >> 8 & 255, b = own >> 16 & 255, t = s2[j], tr = t & 255, tg = t >> 8 & 255, tb = t >> 16 & 255;
         if (open) {
            r = Math.max(0, r - step); g = Math.max(0, g - step); b = Math.max(0, b - step);
            if (r <= tr && g <= tg && b <= tb) return n;
         } else {
            float[] p = pass(i), q = pass(j);
            boolean mine = p != null && p[side + 3] > 0f, theirs = q != null && q[otherSide + 3] > 0f;
            if (!mine && !theirs) return n;
            fr = r / 255f; fg = g / 255f; fb = b / 255f;
            if (mine) filter(p, side);
            if (theirs) filter(q, otherSide);
            if (!(tr < fr * 255f || tg < fg * 255f || tb < fb * 255f)) return n;
            r = (int)(fr * 255f); g = (int)(fg * 255f); b = (int)(fb * 255f);
         }
         s2[j] = r | g << 8 | b << 16;
         if (n == queue.length) queueGrown();
         queue[n++] = j;
         return n;
      }

      float fr, fg, fb;

      float[] pass(int i) {
         float[][] p = level[i >> 6].pass;
         return p == null ? null : p[i & 63];
      }

      /** Light through one side: dimmed, or tinted where the side has a colour. */
      void filter(float[] p, int o) {
         float m = Math.max(fr, Math.max(fg, fb)) * p[o + 3];
         if (p[o] > 0f || p[o + 1] > 0f || p[o + 2] > 0f) {
            float keep = p[o + 4];
            fr = Math.max(fr * keep, p[o] * m); fg = Math.max(fg * keep, p[o + 1] * m); fb = Math.max(fb * keep, p[o + 2] * m);
         } else {
            fr *= p[o + 3]; fg *= p[o + 3]; fb *= p[o + 3];
         }
      }

      // -------------------------------------------------------------------------------------------- lamps

      int[] listOf(int[][] lists, int b) {
         int[] l = lists[b];
         if (l == null) lists[b] = l = listPool.isEmpty() ? new int[64 * 5 * LAMP] : listPool.remove(listPool.size() - 1);
         return l;
      }

      void addTo(int[][] lists, byte[] counts, int i, int id, int x, int y, int z, int radius, float r, float g, float b, int flags, float dist) {
         counts[i] = (byte)add(listOf(lists, i >> 6), (i & 63) * 5 * LAMP, counts[i], id, x, y, z, radius, r, g, b, flags, dist);
      }

      /** One place light comes from: a lamp, or a square of a lit room (those share the room lamp's id). */
      static final class Sources {
         int n;
         int[] id = new int[256], x = new int[256], y = new int[256], z = new int[256], radius = new int[256];

         int add(int id, int x, int y, int z, int radius) {
            if (n == this.id.length) {
               this.id = Arrays.copyOf(this.id, n * 2); this.x = Arrays.copyOf(this.x, n * 2); this.y = Arrays.copyOf(this.y, n * 2); this.z = Arrays.copyOf(this.z, n * 2);
               this.radius = Arrays.copyOf(this.radius, n * 2);
            }
            this.id[n] = id; this.x[n] = x; this.y[n] = y; this.z[n] = z; this.radius[n] = radius & 255;
            return n++;
         }
      }

      Sources sources = new Sources(), oldSources = new Sources();

      /** place() for a lamp list. */
      int spot(int[] l, int o, int n, int source, float dist) {
         int[] id = sources.id, radius = sources.radius;
         int want = id[source];
         for (int k = 0, a = o; k < n; k++, a += 3) if (id[l[a]] == want) return Float.intBitsToFloat(l[a + 2]) <= dist ? -1 : k;
         if (n < 5) return n;
         int worst = 0;
         float w = Float.intBitsToFloat(l[o + 2]) / radius[l[o]];
         for (int k = 1, a = o + 3; k < n; k++, a += 3) {
            float v = Float.intBitsToFloat(l[a + 2]) / radius[l[a]];
            if (w < v) { w = v; worst = k; }
         }
         return w <= dist / radius[source] ? -1 : worst;
      }

      void source(int i, int id, int x, int y, int z, int radius, float r, float g, float b, int flags) {
         int[] l = lampListOf(i >> 6);
         int o = (i & 63) * 15, src = sources.add(id, x, y, z, radius), k = spot(l, o, lampCount[i], src, 0f);
         if (k < 0) { sources.n--; return; }
         if (k == lampCount[i]) lampCount[i]++;
         lampNew[i] |= 1 << k;
         o += k * 3;
         l[o] = src; l[o + 1] = flags << 24 | channel(r) | channel(g) << 8 | channel(b) << 16; l[o + 2] = 0;
      }

      final ArrayList<int[]> lampListPool = new ArrayList<>();

      int[] lampListOf(int b) {
         int[] l = lampList[b];
         if (l == null) lampList[b] = l = lampListPool.isEmpty() ? new int[64 * 15] : lampListPool.remove(lampListPool.size() - 1);
         return l;
      }

      void lampSources() {
         Sources ss = oldSources; oldSources = sources; sources = ss;
         ss.n = 0;
         int[][] t = oldLampList; oldLampList = lampList; lampList = t;
         byte[] c = oldLampCount; oldLampCount = lampCount; lampCount = c;
         Arrays.fill(lampCount, 0, blocks << 6, (byte)0);
         int x0 = wx << 3, y0 = wy << 3, x1 = x0 + (w << 3), y1 = y0 + (w << 3);
         tempLamps = false;
         for (int k = 0; k < myRoomLamps.size(); k++) {
            RoomLamp l = myRoomLamps.get(k);
            if (!l.on[player]) continue;
            for (int y = Math.max(y0, l.y), ye = Math.min(y1, l.y + l.h); y < ye; y++) {
               for (int x = Math.max(x0, l.x), xe = Math.min(x1, l.x + l.w); x < xe; x++) {
                  int i = at(x, y, l.z);
                  if (i >= 0) source(i, l.id, x, y, l.z, 7, 0.9f, 0.85f, 0.82f, 1);
               }
            }
         }
         for (int k = 0; k < myLamps.size(); k++) {
            Lamp l = myLamps.get(k);
            if (l.startLife > 0 && l.life > 0) tempLamps = true;
            if (l.startLife >= 1 && l.life <= 0 || !l.on[player]) continue;
            int i = at(l.x, l.y, l.z);
            if (i >= 0) source(i, l.id, l.x, l.y, l.z, l.radius, l.r, l.g, l.b, 0);
         }
      }

      void spreadLamps() {
         int sources = 0;
         int[] from = new int[64];
         for (int cy = wy; cy < wy + w; cy++) {
            for (int cx = wx; cx < wx + w; cx++) {
               int s = slot(cx, cy);
               if (!chunk[s]) continue;
               for (int z = chunkMax[s]; z >= chunkMin[s]; z--) {
                  int b = tab[z * size + s];
                  if (b < 0 || lampList[b] == null) continue;
                  for (int c = 0, i = b << 6; c < 64; c++, i++) {
                     if (lampCount[i] == 0) continue;
                     if (sources == from.length) from = Arrays.copyOf(from, sources * 2);
                     from[sources++] = i;
                  }
               }
            }
         }
         for (int k = 0; k < sources; k++) {
            int n = 1;
            queue[0] = from[k];
            for (int q = 0; q < n; q++) {
               int i = queue[q], d = der[i];
               if (lampNew[i] == 0) continue;
               for (int e = 0; e < 4; e++) if ((d & (D_W | D_PASS_W) << e) != 0) n = lampTo(i, next(i, e), (d & 1 << e) != 0, SIDE[e], OTHER_SIDE[e], 1f, n);
               if ((d & D_NW) != 0) n = lampTo(i, next(i, TO_NW), true, 0, 0, SQRT2, n);
               if ((d & D_NE) != 0) n = lampTo(i, next(i, TO_NE), true, 0, 0, SQRT2, n);
               if ((d & D_SE) != 0) n = lampTo(i, next(i, TO_SE), true, 0, 0, SQRT2, n);
               if ((d & D_SW) != 0) n = lampTo(i, next(i, TO_SW), true, 0, 0, SQRT2, n);
               if ((d & D_UP) != 0) n = lampTo(i, next(i, TO_UP), true, 0, 0, 3f, n);
               if ((d & D_DOWN) != 0) n = lampTo(i, next(i, TO_DOWN), true, 0, 0, 3f, n);
               lampNew[i] = 0;
            }
         }
      }

      static final float SQRT2 = (float)Math.sqrt(2f);

      int lampTo(int i, int j, boolean open, int side, int otherSide, float step, int n) {
         float[] p = null, q = null;
         if (!open) {
            p = pass(i); q = pass(j);
            if (p != null && !(p[side + 3] > 0f)) p = null;
            if (q != null && !(q[otherSide + 3] > 0f)) q = null;
         }
         int[] a = lampList[i >> 6], l = null, radii = sources.radius;
         boolean any = false;
         int theirs = lampCount[j], at = (j & 63) * 15, from = (i & 63) * 15;
         // Only what came to this square since it last passed its lamps on. Offering a lamp again never changes anything: the neighbour either
         // has it at least as near, or has five better ones, and its list only ever gets better.
         for (int m = lampNew[i]; m != 0; m &= m - 1) {
            int o = from + Integer.numberOfTrailingZeros(m) * 3;
            int source = a[o], rgb = a[o + 1];
            float dist = Float.intBitsToFloat(a[o + 2]) + step;
            if (!(dist <= radii[source] + 0.01f)) continue;
            if (l == null) l = lampListOf(j >> 6);
            int e = spot(l, at, theirs, source, dist);
            if (e < 0) continue;
            if (e == theirs) lampCount[j] = (byte)++theirs;
            lampNew[j] |= 1 << e;
            // the library goes through floats even where nothing dims the light, and that alone can lose a step
            if (open) rgb = rgb & 0xff000000 | ROUND[rgb & 255] & 255 | (ROUND[rgb >> 8 & 255] & 255) << 8 | (ROUND[rgb >> 16 & 255] & 255) << 16;
            else {
               fr = (rgb & 255) / 255f; fg = (rgb >> 8 & 255) / 255f; fb = (rgb >> 16 & 255) / 255f;
               if (p != null) filter(p, side);
               if (q != null) filter(q, otherSide);
               rgb = rgb & 0xff000000 | channel(fr) | channel(fg) << 8 | channel(fb) << 16;
            }
            e = at + e * 3;
            l[e] = source; l[e + 1] = rgb; l[e + 2] = Float.floatToRawIntBits(dist);
            any = true;
         }
         if (any) {
            if (n == queue.length) queueGrown();
            queue[n++] = j;
         }
         return n;
      }

      boolean sameLamps(int[] a, int[] b, int o, int n) {
         Sources s = sources, t = oldSources;
         for (int e = o + n * 3; o < e; o += 3) {
            if (a[o + 1] != b[o + 1] || a[o + 2] != b[o + 2]) return false;
            int p = a[o], q = b[o];
            if (s.id[p] != t.id[q] || s.x[p] != t.x[q] || s.y[p] != t.y[q] || s.z[p] != t.z[q] || s.radius[p] != t.radius[q]) return false;
         }
         return true;
      }

      /** What the lamps changed: a square whose list differs is recoloured and published. */
      void compareLamps() {
         for (int s = minZ * size; s < (maxZ + 1) * size; s++) {
            int b = tab[s];
            if (b < 0) continue;
            int[] a = lampList[b], o = oldLampList[b];
            if (a == null && o == null) continue;
            long diff = 0;
            for (int c = 0, i = b << 6; c < 64; c++, i++) {
               int n = lampCount[i];
               if (n != oldLampCount[i] || n > 0 && !sameLamps(a, o, c * 15, n)) diff |= 1L << c;
            }
            infoMask[b] |= diff & ex[b];
            pubMask[b] |= diff & ex[b];
         }
         for (int b = 0; b < blocks; b++) if (oldLampList[b] != null) { lampListPool.add(oldLampList[b]); oldLampList[b] = null; }
      }

      // -------------------------------------------------------------------------------------------- torches

      void torches(boolean linksChanged) {
         synchronized (torchLock) {
            for (int k = 0; k < myTorches.size(); k++) {
               if (k == torchNow.size()) torchNow.add(new Torch());
               torchNow.get(k).copy(myTorches.get(k));
            }
            while (torchNow.size() > myTorches.size()) torchNow.remove(torchNow.size() - 1);
         }
         int floor = floor(me.z);
         boolean same = !linksChanged && floor == torchFloor && torchNow.size() == torchLast.size();
         for (int k = 0; same && k < torchNow.size(); k++) same = torchNow.get(k).same(torchLast.get(k));
         if (same) return;
         torchFloor = floor;
         for (int k = 0; k < torchCellCount; k++) {
            int i = torchCells[k], b = i >> 6;
            if ((st[i] & EXISTS) != 0) { infoMask[b] |= 1L << i; pubMask[b] |= 1L << i; }
            torchOf[i] = null; torchRgb[i] = 0; torchCount[i] = 0;
            if (torchList[b] != null) { listPool.add(torchList[b]); torchList[b] = null; }
         }
         torchCellCount = 0;
         for (int k = 0; k < torchNow.size(); k++) {
            Torch t = torchNow.get(k);
            if (t.id == 0 || floor(t.z) != floor) continue;
            int i = at((int)t.x, (int)t.y, (int)t.z);
            if (i < 0) continue;
            float reach = t.dist * t.dist;
            shine(t, i, 0f, floor);
            int n = 1;
            queue[0] = i;
            for (int q = 0; q < n; q++) {
               i = queue[q];
               int d = der[i];
               float dist = torchDist[i];
               for (int e = 0; e < 8; e++) {
                  int dir = TORCH_ORDER[e];
                  if ((d & (dir < 4 ? 1 << dir : D_NW << dir - 4)) == 0) continue;
                  int j = square(i, dir);
                  float dx = x(j) + 0.5f - t.x, dy = y(j) + 0.5f - t.y;
                  if (!(dx * dx + dy * dy < reach) || !shine(t, j, dist + (dir < 4 ? 1f : 1.4142135f), floor)) continue;
                  if (n == queue.length) queueGrown();
                  queue[n++] = j;
               }
            }
         }
         ArrayList<Torch> l = torchLast; torchLast = torchNow; torchNow = l;
      }

      static final int[] TORCH_ORDER = {TO_W, TO_E, TO_N, TO_S, TO_NW, TO_SW, TO_NE, TO_SE};

      boolean shine(Torch t, int i, float dist, int floor) {
         if (torchOf[i] == t) {
            if (torchDist[i] <= dist) return false;
         } else if (torchOf[i] == null) {
            if (torchCellCount == torchCells.length) torchCells = Arrays.copyOf(torchCells, torchCellCount * 2);
            torchCells[torchCellCount++] = i;
            infoMask[i >> 6] |= 1L << i;
            pubMask[i >> 6] |= 1L << i;
         }
         torchOf[i] = t; torchDist[i] = dist;
         int x = x(i), y = y(i);
         float vx = t.x - (x + 0.5f), vy = t.y - (y + 0.5f), len = (float)Math.sqrt(vx * vx + vy * vy);
         if (len == 0f) vx = vy = 0f; else { vx /= len; vy /= len; }
         float ax = t.ax, ay = t.ay;
         len = (float)Math.sqrt(ax * ax + ay * ay);
         if (len == 0f) ax = ay = 0f; else { ax /= len; ay /= len; }
         float dot = vx * ax + ay * vy;
         if (t.focus != 0) dot = t.focus < 4 ? dot * t.dist / dist : dot - t.dist / (t.focus * dist);
         float qx = x - t.x, qy = y - t.y;
         if (!(qx * qx + qy * qy < t.dist * t.dist)) return true;
         if (dot != -1f && dot >= (t.cone ? -t.dot : 0.8f)) return true;
         if (!(dist < t.dist)) return true;
         float k = dist / t.dist, a = k <= 1f ? (0f <= k ? (1f - k * k) * 1.15f : 1.15f) : 0f, f = 1f;
         if (t.cone) {
            f = -dot - t.dot;
            f += f;
            if (!(f <= 1f)) f = 1f;
         }
         a *= t.strength;
         int old = torchRgb[i];
         int r = Math.max(old & 255, Math.min(255, (int)(t.r * a * 255f * f)) & 255), g = Math.max(old >> 8 & 255, Math.min(255, (int)(t.g * a * 255f * f)) & 255),
            b = Math.max(old >> 16 & 255, Math.min(255, (int)(t.b * a * 255f * f)) & 255);
         torchRgb[i] = r | g << 8 | b << 16;
         addTo(torchList, torchCount, i, t.id, (int)t.x, (int)t.y, (int)t.z, (int)t.dist & 255, r / 255f, g / 255f, b / 255f, 2, dist);
         return true;
      }

      // -------------------------------------------------------------------------------------------- colours

      static int max(int a, int b) {
         return a == b ? a : Math.max(a & 0xff, b & 0xff) | Math.max(a & 0xff00, b & 0xff00) | Math.max(a & 0xff0000, b & 0xff0000);
      }

      void colours() {
         int from = minZ * size, to = (maxZ + 1) * size, floor = floor(me.z);
         for (int s = from; s < to; s++) {
            int b = tab[s];
            if (b < 0) continue;
            long m = infoMask[b];
            if (m == 0) continue;
            infoMask[b] = 0;
            long dirty = 0, colour = 0, pub = 0;
            int[] lamps = lampList[b];
            for (; m != 0; m &= m - 1) {
               int c = Long.numberOfTrailingZeros(m), i = b << 6 | c, k;
               if (tgt[i] != 0) k = 5;
               else {
                  int d = der[i];
                  k = 0;
                  if ((d & 0x10) != 0) k += tgt[next(i, TO_W)];
                  if ((d & 0x20) != 0) k += tgt[next(i, TO_E)];
                  if ((d & 0x40) != 0) k += tgt[next(i, TO_N)];
                  if ((d & 0x80) != 0) k += tgt[next(i, TO_S)];
               }
               int rgb = sky[i];
               if ((st[i] & OPEN) != 0) rgb = max(rgb, skyLight & 0xffffff);
               int n = lampCount[i];
               if (n > 0) {
                  int r = rgb & 255, g = rgb >> 8 & 255, bl = rgb >> 16 & 255;
                  for (int e = 0, o = c * 15; e < n; e++, o += 3) {
                     int l = lamps[o + 1];
                     float f = 1f - Float.intBitsToFloat(lamps[o + 2]) / sources.radius[lamps[o]];
                     r = Math.max(r, (int)((l & 255) * f)); g = Math.max(g, (int)((l >> 8 & 255) * f)); bl = Math.max(bl, (int)((l >> 16 & 255) * f));
                  }
                  rgb = r | g << 8 | bl << 16;
               }
               int t = torchRgb[i];
               if (t != 0 && bz[b] == floor && (vs[i] & CAN_SEE) != 0) {
                  rgb = Math.min(255, (rgb & 255) + (t & 255)) | Math.min(255, (rgb >> 8 & 255) + (t >> 8 & 255)) << 8 | Math.min(255, (rgb >> 16 & 255) + (t >> 16 & 255)) << 16;
               }
               int table = k << 8;
               if (k != 5 || rgb != 0) rgb = SCALE[table | rgb & 255] & 255 | (SCALE[table | rgb >> 8 & 255] & 255) << 8 | (SCALE[table | rgb >> 16 & 255] & 255) << 16;
               long bit = 1L << c;
               n += torchCount[i];
               if (rgb != info[i]) { info[i] = rgb; colour |= bit; dirty |= bit; }
               if (k != dk[i] || n != count[i] || lightDiffers(i, b, c)) { dk[i] = (byte)k; count[i] = n; dirty |= bit; }
            }
            dirtyMask[b] |= dirty;
            pubMask[b] |= dirty;
            if (colour != 0) {
               colourMask[b] |= colour;
               int n = nb[b * 10 + TO_UP];
               if (n >= 0) colourMask[n] |= colour & ex[n];
               n = nb[b * 10 + TO_DOWN];
               if (n >= 0) colourMask[n] |= colour & ex[n];
            }
         }
         for (int s = from; s < to; s++) {
            int b = tab[s];
            if (b < 0 || colourMask[b] == 0) continue;
            long changed = 0;
            for (long m = colourMask[b]; m != 0; m &= m - 1) {
               int c = Long.numberOfTrailingZeros(m), i = b << 6 | c, own = info[i], l = own, h = own;
               if ((der[i] & D_DOWN) != 0) l = max(l, info[next(i, TO_DOWN)]);
               if ((der[i] & D_UP) != 0) h = max(h, info[next(i, TO_UP)]);
               if (l != low[i] || h != high[i]) { low[i] = l; high[i] = h; changed |= 1L << c; }
            }
            colourMask[b] = 0;
            if (changed != 0) markRound(b, changed);
         }
         for (int s = from; s < to; s++) {
            int b = tab[s];
            if (b < 0 || vertMask[b] == 0) continue;
            long dirty = 0;
            for (long m = vertMask[b]; m != 0; m &= m - 1) {
               int c = Long.numberOfTrailingZeros(m), i = b << 6 | c, v = i << 3, d = der[i] >> D_CORNER;
               int w = 0, e = 0, n = 0, so = 0;
               if ((d & 0x201) != 0) w = next(i, TO_W);
               if ((d & 0x48) != 0) e = next(i, TO_E);
               if ((d & 0x12) != 0) n = next(i, TO_N);
               if ((d & 0x480) != 0) so = next(i, TO_S);
               boolean diff = vertex(v, i, w, n, d, TO_NW) | vertex(v + 1, i, e, n, d >> 3, TO_NE) | vertex(v + 2, i, e, so, d >> 6, TO_SE) | vertex(v + 3, i, w, so, d >> 9, TO_SW);
               if (diff) dirty |= 1L << c;
            }
            vertMask[b] = 0;
            dirtyMask[b] |= dirty;
            pubMask[b] |= dirty;
         }
      }

      /** The sky light the game last got for this square: part of what makes a square "changed". */
      boolean lightDiffers(int i, int b, int c) {
         int[] o = back.out[bslot[b]];
         return o == null || o[c * OUT + 4] != sky[i];
      }

      boolean vertex(int v, int i, int a, int b, int d, int across) {
         int l = low[i], h = high[i];
         if ((d & 1) != 0) { l = max(l, low[a]); h = max(h, high[a]); }
         if ((d & 2) != 0) { l = max(l, low[b]); h = max(h, high[b]); }
         if ((d & 4) != 0) { int x = next(i, across); l = max(l, low[x]); h = max(h, high[x]); }
         l |= 0xff000000; h |= 0xff000000;
         if (vert[v] == l && vert[v + 4] == h) return false;
         vert[v] = l; vert[v + 4] = h;
         return true;
      }

      static final long LEFT = 0x0101010101010101L, RIGHT = 0x8080808080808080L;

      /** Mark the 3 x 3 squares round each of these: they share a corner with it. */
      void markRound(int b, long m) {
         long row = m | (m & ~RIGHT) << 1 | (m & ~LEFT) >>> 1;
         column(b, row, b * 10 + TO_N, b * 10 + TO_S);
         long l = (m & LEFT) << 7, r = (m & RIGHT) >>> 7;
         if (l != 0) {
            int n = nb[b * 10 + TO_W];
            if (n >= 0) vertMask[n] |= (l | l << 8 | l >>> 8) & ex[n];
            if (l << 56 != 0 && (n = nb[b * 10 + TO_NW]) >= 0) vertMask[n] |= l << 56 & ex[n];
            if (l >>> 56 != 0 && (n = nb[b * 10 + TO_SW]) >= 0) vertMask[n] |= l >>> 56 & ex[n];
         }
         if (r != 0) {
            int n = nb[b * 10 + TO_E];
            if (n >= 0) vertMask[n] |= (r | r << 8 | r >>> 8) & ex[n];
            if (r << 56 != 0 && (n = nb[b * 10 + TO_NE]) >= 0) vertMask[n] |= r << 56 & ex[n];
            if (r >>> 56 != 0 && (n = nb[b * 10 + TO_SE]) >= 0) vertMask[n] |= r >>> 56 & ex[n];
         }
      }

      void column(int b, long row, int north, int south) {
         vertMask[b] |= (row | row << 8 | row >>> 8) & ex[b];
         int n;
         if (row << 56 != 0 && (n = nb[north]) >= 0) vertMask[n] |= row << 56 & ex[n];
         if (row >>> 56 != 0 && (n = nb[south]) >= 0) vertMask[n] |= row >>> 56 & ex[n];
      }

      // -------------------------------------------------------------------------------------------- results

      void publish() {
         for (int s = minZ * size; s < (maxZ + 1) * size; s++) {
            int b = tab[s];
            if (b < 0) continue;
            long d = scrolled ? ex[b] : dirtyMask[b];
            newDirty[s] = d;
            if (d != 0) chunkDirtyNew[s / size][s % size] = true;
            dirtyMask[b] = 0;
            if (pubMask[b] == 0) continue;
            pubMask[b] = 0;
            changed(s);
            int[] o = outPool.isEmpty() ? new int[64 * OUT] : outPool.remove(outPool.size() - 1);
            boolean lit = false;
            for (int c = 0, i = b << 6, t = 0; c < 64; c++, i++, t += OUT) {
               if ((st[i] & EXISTS) == 0) { Arrays.fill(o, t, t + OUT, 0); continue; }
               o[t] = vs[i] | dk[i] << 8; o[t + 1] = info[i]; o[t + 2] = DARK_INT[dk[i]]; o[t + 3] = tgt[i] * 100000; o[t + 4] = sky[i];
               System.arraycopy(vert, i << 3, o, t + 5, 8);
               lit |= lampCount[i] + torchCount[i] > 0;
            }
            back.out[s] = o;
            int[] fresh = lit ? merged(b) : null;
            long other = otherLamps(back.lamps[s], fresh) & ex[b];
            if (other != 0) { newDirty[s] |= other; chunkDirtyNew[s / size][s % size] = true; }
            back.lamps[s] = fresh;
         }
      }

      /**
       * The squares whose list of lamps and torches is not the one handed out last. Characters are lit from that list. The library does not count
       * it as a change of the square; there the game sees the new list anyway most of the time, because the library repeats its flags.
       */
      static long otherLamps(int[] a, int[] b) {
         long other = 0;
         if (a == null && b == null) return 0;
         for (int c = 0, at = 0; c < 64; c++, at += 1 + 5 * LAMP) {
            int n = b == null ? 0 : b[at];
            boolean same = n == (a == null ? 0 : a[at]);
            for (int k = 0, e = at + 1; same && k < n; k++, e += LAMP) same = Arrays.equals(a, e, e + 6, b, e, e + 6); // not the distance, the game does not get it
            if (!same) other |= 1L << c;
         }
         return other;
      }

      /** Per square the lamps and the torches in one list of five: count, then id, x, y, z, radius, rgb, distance. */
      int[] merged(int b) {
         int[] o = lampPool.isEmpty() ? new int[64 * (1 + 5 * LAMP)] : lampPool.remove(lampPool.size() - 1), a = lampList[b], t = torchList[b];
         for (int c = 0, i = b << 6, at = 0; c < 64; c++, i++, at += 1 + 5 * LAMP) {
            int n = lampCount[i];
            for (int k = 0, f = c * 15, e = at + 1; k < n; k++, f += 3, e += LAMP) {
               int q = a[f];
               o[e] = sources.id[q]; o[e + 1] = sources.x[q]; o[e + 2] = sources.y[q]; o[e + 3] = sources.z[q]; o[e + 4] = sources.radius[q]; o[e + 5] = a[f + 1]; o[e + 6] = a[f + 2];
            }
            for (int k = 0, f = c * 5 * LAMP; k < torchCount[i]; k++, f += LAMP) {
               int rgb = t[f + 5];
               n = add(o, at + 1, n, t[f], t[f + 1], t[f + 2], t[f + 3], t[f + 4], (rgb & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb >> 16 & 255) / 255f, rgb >>> 24, Float.intBitsToFloat(t[f + 6]));
            }
            o[at] = n;
         }
         return o;
      }

      // -------------------------------------------------------------------------------------------- the whole update

      void update(boolean global) {
         long t0 = System.nanoTime();
         sync();
         boolean pushed = apply(), links = pushed || scrolled;
         int lo = 32, hi = 32;
         for (int s = 0; s < size; s++) if (chunk[s]) { lo = Math.min(lo, chunkMin[s]); hi = Math.max(hi, chunkMax[s]); }
         minZ = lo; maxZ = hi;
         if (links) relinkAll();
         long t1 = System.nanoTime();
         Player p = me;
         int px = floor(p.x), py = floor(p.y), pz = floor(p.z), mySquare = at((int)p.x, (int)p.y, (int)p.z);
         boolean lines = links;
         if (cacheCleared || px != cacheX || py != cacheY || pz != cacheZ) {
            Arrays.fill(cache, (byte)0);
            cacheX = px; cacheY = py; cacheZ = pz;
            cacheCleared = false;
            lines = true;
         }
         boolean dead = p.dead && !p.risen;
         if (lines && !dead && mySquare >= 0) linesOfSight(px, py, pz);
         long t2 = System.nanoTime();
         if (lines || dead || !p.same(seenAs)) sight(mySquare);
         seenAs = p;
         long t3 = System.nanoTime();
         boolean temp = tempLamps;
         if (updateLamps) { lampSources(); lightSourceUpdate = 0; }
         for (int k = 0; k < myLamps.size(); k++) {
            Lamp l = myLamps.get(k);
            if (l.startLife > 0 && l.life > 0) { l.life = Math.max(0, l.life - frames); tempLamps = true; }
         }
         if (global || tempLamps || updateLamps) sunlight();
         long t4 = System.nanoTime();
         if (updateLamps) { spreadLamps(); compareLamps(); }
         long t5 = System.nanoTime();
         torches(links);
         if (skyLight != lastSkyLight) {
            lastSkyLight = skyLight;
            for (int s = minZ * size; s < (maxZ + 1) * size; s++) if (tab[s] >= 0) infoMask[tab[s]] |= ex[tab[s]];
         }
         long t6 = System.nanoTime();
         colours();
         long t7 = System.nanoTime();
         publish();
         for (int s = 0; s < size; s++) if (chunk[s]) done[s] = true;
         System.arraycopy(done, 0, back.done, 0, size);
         back.wx = wx; back.wy = wy; back.scrolled = scrolled;
         Arrays.sort(roomSet, 0, roomCount);
         if (back.rooms.length < roomCount) back.rooms = new long[roomSet.length];
         System.arraycopy(roomSet, 0, back.rooms, 0, roomCount);
         back.roomCount = roomCount;
         long t8 = System.nanoTime();
         long[] stage = STAGE[player];
         stage[0] += t1 - t0; stage[1] += t2 - t1; stage[2] += t3 - t2; stage[3] += t4 - t3; stage[4] += t5 - t4; stage[5] += t6 - t5; stage[6] += t7 - t6; stage[7] += t8 - t7;
      }

      /** On the game thread, no update running: the results become readable, the pushed changes become the next update's. */
      void swap() {
         for (int z = minZ; z <= maxZ; z++) {
            boolean[] t = chunkDirty[z]; chunkDirty[z] = chunkDirtyNew[z]; chunkDirtyNew[z] = t;
         }
         Results b = back;
         back = front;
         for (int s = minZ * size; s < (maxZ + 1) * size; s++) {
            if (newDirty[s] != 0) LONGS.getAndBitwiseOr(dirty, s, newDirty[s]);
            if ((dirty[s] & ~b.exists[s]) != 0) LONGS.getAndBitwiseAnd(dirty, s, b.exists[s]);
         }
         Arrays.fill(newDirty, minZ * size, (maxZ + 1) * size, 0);
         front = b;
         counter = counter < -1 ? 0 : counter + 1;
      }
   }

   static int channel(float v) { return v <= 1f ? (int)(v * 255f) & 255 : 255; }

   /** Where a lamp goes in a list of at most five: its own place if it got nearer, the end, or the weakest one's if that is weaker; -1 = nowhere. */
   static int place(int[] l, int o, int n, int id, float radius, float dist) {
      for (int k = 0, a = o; k < n; k++, a += LAMP) if (l[a] == id) return Float.intBitsToFloat(l[a + 6]) <= dist ? -1 : k;
      if (n < 5) return n;
      int worst = 0;
      float w = Float.intBitsToFloat(l[o + 6]) / l[o + 4];
      for (int k = 1, a = o + LAMP; k < n; k++, a += LAMP) {
         float v = Float.intBitsToFloat(l[a + 6]) / l[a + 4];
         if (w < v) { w = v; worst = k; }
      }
      return w <= dist / radius ? -1 : worst;
   }

   /** Add to a list, returns how many it holds now. */
   static int add(int[] l, int o, int n, int id, int x, int y, int z, int radius, float r, float g, float b, int flags, float dist) {
      int k = place(l, o, n, id, radius, dist);
      if (k < 0) return n;
      int a = o + k * LAMP;
      l[a] = id; l[a + 1] = x; l[a + 2] = y; l[a + 3] = z; l[a + 4] = radius & 255;
      l[a + 5] = flags << 24 | channel(r) | channel(g) << 8 | channel(b) << 16;
      l[a + 6] = Float.floatToRawIntBits(dist);
      return k == n ? n + 1 : n;
   }

   // ------------------------------------------------------------------------------------------------ called by the game

   static IllegalStateException missing(String what) { return new IllegalStateException("missing " + what + "?"); }

   static State need() {
      if (open == null) throw missing("stateBeginUpdate");
      return open;
   }

   static State state(int p) {
      if (p < 0 || p > 3) throw new IllegalArgumentException("invalid playerIndex");
      return states[p];
   }

   public static void configure(float darkStep) { }

   static void move(int p, int dx, int dy) {
      State s = state(p);
      if (s == null) throw new IllegalStateException("state is null");
      s.in.list.add(new Pushed(SCROLL, dx, dy));
   }

   public static void scrollLeft(int p) { move(p, -1, 0); }

   public static void scrollRight(int p) { move(p, 1, 0); }

   public static void scrollUp(int p) { move(p, 0, -1); }

   public static void scrollDown(int p) { move(p, 0, 1); }

   public static void teleport(int p, int wx, int wy) {
      State s = state(p);
      if (s == null) throw new IllegalStateException("state is null");
      for (Pushed c : s.in.list) if (c.kind == TELEPORT) { c.a = wx; c.b = wy; return; }
      s.in.list.add(new Pushed(TELEPORT, wx, wy));
   }

   public static void stateBeginUpdate(int p, int wx, int wy, int w, int h) {
      if (open != null) throw missing("stateEndUpdate");
      State s = state(p);
      if (s == null || s.w != w) states[p] = s = new State(p, wx, wy, w);
      open = s;
   }

   public static void stateEndFrame(float r, float g, float b, float ambient, float night, float viewDist, float viewDistMax, boolean cacheCleared, float lightSourceUpdate, int sky) {
      State s = need();
      Changes c = s.in;
      if (!c.frame) {
         c.frame = true;
         int last = 3;
         while (last > 0 && states[last] == null) last--;
         c.lastPlayer = last == s.player;
         c.lightSourceUpdate = lightSourceUpdate;
      }
      c.sky = sky;
      c.cacheCleared |= cacheCleared;
      c.lightSourceUpdate = Math.max(c.lightSourceUpdate, lightSourceUpdate);
      c.frames++;
   }

   public static void stateEndUpdate() {
      State s = need();
      open = null;
      if (!s.started) {
         if (s.in.player == null) return;
         Changes c = s.in; s.in = s.work; s.work = c;
         s.started = true;
         return;
      }
      if (!s.rendered) return;
      if (s.broken) { s.in.clear(); s.rendered = false; return; }
      Changes c = s.in; s.in = s.work; s.work = c;
      int p = s.player;
      for (int k = 0; k < lamps.size(); k++) {
         Lamp l = lamps.get(k);
         if (!l.known[p]) { c.removed.remove(l); c.added.add(l); l.known[p] = true; }
         l.on[p] = l.active;
         if (l.startLife >= 1 && l.life < 1 && l.active) {
            if (lampById.get(l.id) == l) lampById.remove(l.id);
            lamps.remove(k--);
            removedLamps.add(l);
            l.active = false;
         }
      }
      for (int k = 0; k < removedLamps.size(); k++) {
         Lamp l = removedLamps.get(k);
         if (l.known[p]) { c.added.remove(l); c.removed.remove(l); c.removed.add(l); }
         if (!l.known[0] && !l.known[1] && !l.known[2] && !l.known[3]) removedLamps.remove(k--);
      }
      for (RoomLamp l : roomLamps) {
         if (!l.known[p]) { s.myRoomLamps.add(l); l.known[p] = true; }
         l.on[p] = l.active;
      }
      for (int k = 0; k < removedRoomLamps.size(); k++) {
         RoomLamp l = removedRoomLamps.get(k);
         s.myRoomLamps.remove(l);
         l.known[p] = false;
         if (!l.known[0] && !l.known[1] && !l.known[2] && !l.known[3]) removedRoomLamps.remove(k--);
      }
      synchronized (torchLock) {
         for (int k = 0; k < torches.size(); k++) {
            Torch t = torches.get(k);
            if (t.id == 0) {
               if (t.known[p]) { s.myTorches.remove(t); t.known[p] = false; }
               if (!t.known[0] && !t.known[1] && !t.known[2] && !t.known[3]) torches.remove(k--);
            } else if (!t.known[p]) { s.myTorches.add(t); t.known[p] = true; }
         }
      }
      s.swap();
      s.rendered = false;
   }

   public static int stateUpdateCounter(int p) {
      State s = state(p);
      return s == null ? -1 : s.counter;
   }

   public static void DoLightingUpdateNew(long nanoTime, boolean global) {
      for (State s : states) {
         if (s == null || s.rendered || !s.started) continue;
         if (!s.broken) {
            try {
               s.update(global);
            } catch (RuntimeException | Error e) { // the game keeps the light it has; nothing half finished is handed over
               s.broken = true;
               failed(e);
            }
         }
         s.rendered = true;
      }
   }

   static void failed(Throwable e) {
      System.out.println("[pzopt] lightEngine=java: an update failed, the light stays as it is until the world is loaded again (lightEngine=native is the game's own library)");
      e.printStackTrace(System.out);
   }

   public static boolean WaitingForMain() {
      for (State s : states) if (s != null && s.rendered) return true;
      return false;
   }

   public static void playerSet(float x, float y, float z, float ax, float ay, boolean dead, boolean risen, boolean ghost, boolean shortSighted, float near, float reach, float cone) {
      Player p = new Player();
      p.x = x; p.y = y; p.z = z; p.ax = ax; p.ay = ay; p.dead = dead; p.risen = risen; p.near = near; p.reach = reach; p.cone = cone;
      need().in.player = p;
   }

   public static boolean chunkLightingDone(int wx, int wy) {
      State s = need();
      Results r = s.front;
      return wx >= r.wx && wy >= r.wy && wx < r.wx + s.w && wy < r.wy + s.w && r.done[s.slot(wx, wy)];
   }

   public static boolean getChunkDirty(int p, int wx, int wy, int z) {
      State s = state(p);
      if (open != null) throw missing("stateEndUpdate");
      Results r = s.front;
      if (wx < r.wx || wy < r.wy || wx >= r.wx + s.w || wy >= r.wy + s.w) return false;
      boolean[] d = s.chunkDirty[z];
      int k = s.slot(wx, wy);
      if (!d[k]) return false;
      d[k] = false;
      return true;
   }

   public static void chunkBeginUpdate(int wx, int wy, int min, int max) {
      State s = need();
      if (openChunk != null) throw missing("chunkEndUpdate");
      Pushed c = s.in.chunks.get((long)wx << 32 | wy & 0xffffffffL);
      if (c == null) {
         c = new Pushed(CHUNK, wx, wy);
         s.in.list.add(c);
         s.in.chunks.put((long)wx << 32 | wy & 0xffffffffL, c);
      }
      c.min = min; c.max = max;
      for (int z = 0; z < 64; z++) {
         if (z < min || z > max) c.level[z] = null;
         else {
            c.updated[z] = false;
            if (c.level[z] == null) c.level[z] = new Level();
         }
      }
      openChunk = c;
   }

   public static void chunkEndUpdate() { openChunk = null; }

   public static void chunkLevelBeginUpdate(int z) {
      if (openChunk == null) throw missing("chunkBeginUpdate");
      if (openLevel >= 0) throw missing("chunkLevelEndUpdate");
      openLevel = z;
      openChunk.updated[z] = true;
   }

   public static void chunkLevelEndUpdate() { openLevel = -1; }

   static Level levelAt(int x, int y, int z) {
      if (openChunk == null) throw missing("chunkBeginUpdate");
      if (x < 0 || y < 0 || x > 7 || y > 7 || z < openChunk.min || z > openChunk.max) throw new IllegalArgumentException("invalid x,y,z");
      return openChunk.level[z];
   }

   public static void squareSetNull(int x, int y, int z) {
      Level l = levelAt(x, y, z);
      int c = y << 3 | x;
      l.st[c] = 0;
      if (l.things != null) l.things[c] = null;
      if (l.pass != null) l.pass[c] = null;
   }

   public static void squareBeginUpdate(int x, int y, int z) {
      if (openSquare >= 0) throw missing("squareEndUpdate");
      Level l = levelAt(x, y, z);
      openSquare = z << 6 | y << 3 | x;
      l.st[y << 3 | x] |= EXISTS;
   }

   static Level squareLevel() {
      if (openSquare < 0) throw missing("squareBeginUpdate");
      return openChunk.level[openSquare >> 6];
   }

   public static void squareSet(int open, boolean up, boolean down, boolean elevated, int vision, long building, long room, int light, boolean sky) {
      Level l = squareLevel();
      int c = openSquare & 63, f = EXISTS;
      // the game's bits: N NW W SW S SE E NE
      if ((open & 1) != 0) f |= N;
      if ((open & 2) != 0) f |= NW;
      if ((open & 4) != 0) f |= W;
      if ((open & 8) != 0) f |= SW;
      if ((open & 16) != 0) f |= S;
      if ((open & 32) != 0) f |= SE;
      if ((open & 64) != 0) f |= E;
      if ((open & 128) != 0) f |= NE;
      if (up) f |= UP;
      if (down) f |= DOWN;
      if (sky) f |= OPEN;
      if (elevated) f |= ELEVATED;
      if ((vision >> 27 + JavaLight.open.player & 1) != 0) f |= KNOWN;
      l.st[c] = (short)f;
      l.vis[c] = vision;
      l.room[c] = room;
      if (l.things != null) l.things[c] = null;
      if (l.pass != null && l.pass[c] != null) for (int k = 0; k < 20; k++) if (k % 5 < 3) l.pass[c][k] = 0f;
   }

   public static void squareSetLightTransmission(float wr, float wg, float wb, float wi, float wk, float nr, float ng, float nb, float ni, float nk, float er, float eg, float eb, float ei, float ek, float sr, float sg,
      float sb, float si, float sk) {
      Level l = squareLevel();
      int c = openSquare & 63;
      if (!(wi > 0f || ni > 0f || ei > 0f || si > 0f)) {
         if (l.pass != null) l.pass[c] = null;
         return;
      }
      if (l.pass == null) l.pass = new float[64][];
      l.pass[c] = new float[]{wr, wg, wb, wi, wk, nr, ng, nb, ni, nk, er, eg, eb, ei, ek, sr, sg, sb, si, sk};
   }

   static void thing(int kind, int flags) {
      Level l = squareLevel();
      int c = openSquare & 63;
      if (l.things == null) l.things = new int[64][];
      int[] a = l.things[c];
      l.things[c] = a = a == null ? new int[1] : Arrays.copyOf(a, a.length + 1);
      a[a.length - 1] = kind << 8 | flags;
   }

   public static void squareAddCurtain(int side, boolean open) { thing(State.CURTAIN, side | ((side & 0x28) != 0 ? 2 : 0) | (open ? 1 : 0)); }

   public static void squareAddDoor(boolean north, boolean open, boolean clear) { thing(State.DOOR, (open ? 1 : 0) | (north ? 2 : 0) | (clear ? 4 : 0)); }

   public static void squareAddThumpable(boolean north, boolean open, boolean door, boolean passable) {
      thing(State.THUMPABLE, (open ? 1 : 0) | (north ? 2 : 0) | (door ? 4 : 0) | (passable ? 8 : 0));
   }

   public static void squareAddWindow(boolean north, boolean open, boolean opaque) { thing(State.WINDOW, (open ? 1 : 0) | (north ? 2 : 0) | (opaque ? 4 : 0)); }

   public static void squareEndUpdate() { openSquare = -1; }

   // reading: a square's place in the front results, or -1

   static int[] block(State s, Results r, int x, int y, int z, int[][] from) {
      int cx = x >> 3, cy = y >> 3;
      if (z < 0 || z > 63 || cx < r.wx || cy < r.wy || cx >= r.wx + s.w || cy >= r.wy + s.w) return null;
      return from[z * s.size + s.slot(cx, cy)];
   }

   static int value(int p, int x, int y, int z, int k) {
      State s = state(p);
      if (s == null) return 0;
      Results r = s.front;
      int[] o = block(s, r, x, y, z, r.out);
      return o == null ? 0 : o[((y & 7) << 3 | x & 7) * OUT + k];
   }

   /** The rig's question: is there a square here (the library answers with whatever was there before). */
   public static boolean exists(int p, int x, int y, int z) {
      State s = states[p];
      Results r = s.front;
      int cx = x >> 3, cy = y >> 3;
      return cx >= r.wx && cy >= r.wy && cx < r.wx + s.w && cy < r.wy + s.w && (r.exists[z * s.size + s.slot(cx, cy)] >>> ((y & 7) << 3 | x & 7) & 1) != 0;
   }

   public static boolean existsNow(int p, int x, int y, int z) { return states[p] != null && states[p].at(x, y, z) >= 0; }

   /** Rig: did the last update find a square under the player? */
   public static boolean onSquare(int p) { Player m = states[p].me; return m == null || states[p].at((int)m.x, (int)m.y, (int)m.z) >= 0; }

   public static boolean existsAny(int p, int wx, int wy, int z) {
      State s = states[p];
      return s.front.exists[z * s.size + s.slot(wx, wy)] != 0;
   }

   public static int getVertLight(int p, int x, int y, int z, int k) { return k > 7 ? 0 : value(p, x, y, z, 5 + k); }

   public static float getLightInfo(int p, int x, int y, int z, int rgb) { return (value(p, x, y, z, 1) >> (rgb == 0 ? 0 : rgb == 1 ? 8 : 16) & 255) / 255f; }

   public static float getDarkMulti(int p, int x, int y, int z) { return DARK[value(p, x, y, z, 0) >> 8]; }

   public static float getTargetDarkMulti(int p, int x, int y, int z) { return value(p, x, y, z, 3) != 0 ? 1f : 0f; }

   public static boolean getSeen(int p, int x, int y, int z) { return (value(p, x, y, z, 0) & SEEN) != 0; }

   public static boolean getCanSee(int p, int x, int y, int z) { return (value(p, x, y, z, 0) & CAN_SEE) != 0; }

   public static boolean getCouldSee(int p, int x, int y, int z) { return (value(p, x, y, z, 0) & COULD_SEE) != 0; }

   public static boolean getSquareLighting(int p, int x, int y, int z, int[] to) {
      State s = state(p);
      if (s == null) return false;
      Results r = s.front;
      int[] o = block(s, r, x, y, z, r.out);
      if (o == null) return false;
      int c = (y & 7) << 3 | x & 7;
      System.arraycopy(o, c * OUT, to, 0, OUT);
      to[0] &= 7;
      int slot = z * s.size + s.slot(x >> 3, y >> 3);
      int[] l = r.lamps[slot];
      int n = 0;
      if (l != null) {
         int a = c * (1 + 5 * LAMP);
         n = l[a++];
         for (int k = 0, t = 14; k < n; k++, a += LAMP, t += 6) System.arraycopy(l, a, to, t, 6);
      }
      to[13] = n;
      long bit = 1L << c;
      if ((s.dirty[slot] & bit) != 0) LONGS.getAndBitwiseAnd(s.dirty, slot, ~bit); // the frame workers read squares of one block side by side
      return true;
   }

   public static boolean getSquareDirty(int p, int x, int y, int z) {
      State s = state(p);
      if (s == null || z < 0 || z > 63) return false;
      Results r = s.front;
      int cx = x >> 3, cy = y >> 3;
      if (cx < r.wx || cy < r.wy || cx >= r.wx + s.w || cy >= r.wy + s.w) return false;
      int k = s.slot(cx, cy);
      return (r.scrolled || (s.dirty[z * s.size + k] >>> ((y & 7) << 3 | x & 7) & 1) != 0) && r.done[k];
   }

   static Lamp lamp(int id, int x, int y, int z, int radius, float r, float g, float b, int life) {
      Lamp l = new Lamp();
      l.id = id; l.x = x; l.y = y; l.z = z; l.radius = radius; l.r = r; l.g = g; l.b = b; l.life = l.startLife = life;
      l.active = true;
      lamps.add(l);
      lampById.put(id, l);
      return l;
   }

   public static void addLight(int id, int x, int y, int z, int radius, float r, float g, float b, int building, boolean active) {
      if (lampById.containsKey(id)) throw new IllegalStateException("duplicate light id");
      lamp(id, x, y, z, radius, r, g, b, -1).active = active;
   }

   public static void addTempLight(int id, int x, int y, int z, int radius, float r, float g, float b, int life) { lamp(id, x, y, z, radius, r, g, b, life); }

   static Lamp lamp(int id) {
      Lamp l = lampById.get(id);
      if (l == null) throw new IllegalStateException("unknown light id");
      return l;
   }

   public static void removeLight(int id) {
      Lamp l = lamp(id);
      lampById.remove(id);
      lamps.remove(l);
      removedLamps.add(l);
   }

   public static void setLightActive(int id, boolean active) { lamp(id).active = active; }

   public static void setLightColor(int id, float r, float g, float b) {
      Lamp l = lamp(id);
      l.r = r; l.g = g; l.b = b;
   }

   public static void addRoomLight(int id, long building, long room, int x, int y, int z, int w, int h, boolean active) {
      if (roomLampById.containsKey(id)) throw new IllegalStateException("duplicate room-light id");
      RoomLamp l = new RoomLamp();
      l.id = id; l.x = x; l.y = y; l.z = z; l.w = w; l.h = h; l.active = active;
      roomLampById.put(id, l);
      roomLamps.add(l);
   }

   public static void removeRoomLight(int id) {
      RoomLamp l = roomLampById.remove(id);
      if (l == null) throw new IllegalStateException("unknown room-light id");
      roomLamps.remove(l);
      removedRoomLamps.add(l);
   }

   public static void setRoomLightActive(int id, boolean active) {
      RoomLamp l = roomLampById.get(id);
      if (l == null) throw new IllegalStateException("unknown room-light id");
      l.active = active;
   }

   public static void updateTorch(int id, float x, float y, float z, float r, float g, float b, float ax, float ay, float dist, float strength, boolean cone, float dot, int focus) {
      synchronized (torchLock) {
         Torch t = null;
         for (Torch k : torches) if (k.id == id) { t = k; break; }
         if (t == null) { t = new Torch(); t.id = id; torches.add(t); }
         t.x = x; t.y = y; t.z = z; t.r = r; t.g = g; t.b = b; t.ax = ax; t.ay = ay; t.dist = dist; t.strength = strength; t.cone = cone; t.dot = dot; t.focus = focus;
      }
   }

   public static void removeTorch(int id) {
      synchronized (torchLock) {
         for (Torch t : torches) if (t.id == id) { t.id = 0; return; }
      }
   }

   public static int getVisibleRoomCount(int p) {
      State s = state(p);
      return s == null ? 0 : s.front.roomCount;
   }

   public static int getVisibleRooms(int p, long[] to) {
      State s = state(p);
      if (s == null) return 0;
      Results r = s.front;
      if (to.length < r.roomCount) throw new IllegalArgumentException("output array is too small");
      System.arraycopy(r.rooms, 0, to, 0, r.roomCount);
      return r.roomCount;
   }

   public static void destroy() {
      Arrays.fill(states, null);
      open = null; openChunk = null; openLevel = openSquare = -1;
      lampById.clear(); roomLampById.clear(); lamps.clear(); removedLamps.clear(); roomLamps.clear(); removedRoomLamps.clear();
      synchronized (torchLock) { torches.clear(); }
   }

   /** Rig: ns per part of the update so far (push + links, lines of sight, sight, sunlight, lamps, torches, colours, publish). */
   public static long[] stages(int p) { return STAGE[p]; }

   static final long[][] STAGE = new long[4][8];
}
