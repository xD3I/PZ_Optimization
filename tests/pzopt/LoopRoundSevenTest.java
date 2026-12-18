package pzopt;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import zombie.WorldSoundManager;
import zombie.characters.IsoZombie;
import zombie.characters.animals.AnimalZone;
import zombie.characters.animals.AnimalZoneJunction;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.zones.Zone;
import zombie.iso.zones.ZoneGeometryType;
import zombie.network.GameServer;
import zombie.util.ByteBufferPooledObject;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleDoor;
import zombie.vehicles.VehiclePart;

/** The loop pass' seventh round, the thread fix of F4, and the read-only items of round 6 that had no test (G11, D14, D21, F14).
 * E7 has its check in the game only: a square's path bits ask the sandbox options, whose class runs the game's Lua. */
public class LoopRoundSevenTest {
   private static final int[] CHECKED = {LoopAb.I_B565, LoopAb.I_B574, LoopAb.I_B346, LoopAb.I_B75, LoopAb.I_B592, LoopAb.I_B1255, LoopAb.I_B418, LoopAb.I_B400, LoopAb.I_B375, LoopAb.I_B310, LoopAb.I_F4, LoopAb.I_F14};

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "F4,F14,G11,D14,D21,B48,B284,B53,B375,B400,B418,B310,B346,B75,B592,B565,B574,B1255");
      System.setProperty("pzopt.devLoopCheck", "true");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      ours(true);
      Check.check(LoopAb.on(LoopAb.I_B1255) && LoopAb.B53 && !LoopAb.B9 && LoopCheck.ON, "items and checks on");
      part("pairs", LoopRoundSevenTest::pairs);
      part("winding", LoopRoundSevenTest::winding);
      part("animalLines", LoopRoundSevenTest::animalLines);
      part("thumpers", LoopRoundSevenTest::thumpers);
      part("gridNav", LoopRoundSevenTest::gridNav);
      part("file", LoopRoundSevenTest::file);
      part("streamSort", LoopRoundSevenTest::streamSort);
      part("shadows", LoopRoundSevenTest::shadows);
      part("sounds", LoopRoundSevenTest::sounds);
      part("heights", LoopRoundSevenTest::heights);
      part("cone", LoopRoundSevenTest::cone);
      part("tables", LoopRoundSevenTest::tables);
      part("places", LoopRoundSevenTest::places);
      part("sideParts", LoopRoundSevenTest::sideParts);
      part("bones", LoopRoundSevenTest::bones);
      part("windowFrames", LoopRoundSevenTest::windowFrames);
      part("features", LoopRoundSevenTest::features);
      for (int id : CHECKED) {
         if (LoopCheck.checks(id) == 0L || LoopCheck.diffs(id) != 0L) {
            failed.add(LoopAb.name(id) + ": " + LoopCheck.checks(id) + " checked, " + LoopCheck.diffs(id) + " different");
         }
      }
      Check.check(failed.isEmpty(), String.join("; ", failed));
      System.out.println("LoopRoundSevenTest: ok");
   }

   private static final List<String> failed = new ArrayList<>();

   private interface Part {
      void run() throws Exception;
   }

   private static void part(String name, Part p) {
      ours(true);
      try {
         p.run();
      } catch (Throwable e) {
         Throwable t = e instanceof InvocationTargetException ? e.getCause() : e;
         System.out.println("LoopRoundSevenTest part " + name + " failed");
         t.printStackTrace(System.out);
         failed.add(name + ": " + t);
      }
      ours(true);
   }

   private static void ours(boolean on) {
      GtAb.benchPhase(!on, !on);
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   private static Method method(Class<?> c, String name, Class<?>... types) throws Exception {
      Method m = c.getDeclaredMethod(name, types);
      m.setAccessible(true);
      return m;
   }

   private static Object make(Class<?> c) throws Exception {
      Constructor<?> k = c.getDeclaredConstructor();
      k.setAccessible(true);
      return k.newInstance();
   }

   /** B48, B53: two levels share one texture, and the first of a pair is the even one, below the ground too. */
   private static void pairs() throws Exception {
      Class<?> c = Class.forName("zombie.iso.fboRenderChunk.FBORenderLevels");
      Method min = method(c, "calculateMinLevel", int.class);
      Method next = method(Class.forName("zombie.iso.fboRenderChunk.FBORenderCell"), "pzoptNextLevel", boolean.class, int.class);
      for (int z = -32; z < 32; z++) {
         Check.check((Integer)min.invoke(null, z) == (z & ~1), "the pair of level " + z);
         int n = (Integer)next.invoke(null, true, z);
         Check.check((n & 1) == 0 && n > z && (n - 2 & ~1) == (z & ~1) && (Integer)next.invoke(null, false, z) == z + 1, "the level after " + z);
      }
   }

   /** B565, both kinds of outline, points on corners and edges among them. */
   private static void winding() throws Exception {
      Random r = new Random(565);
      Method polygon = method(Zone.class, "isPointInPolygon_WindingNumber", float.class, float.class, int.class);
      Method line = method(Zone.class, "isPointInPolyline_WindingNumber", float.class, float.class, int.class);
      int inside = 0;
      for (int round = 0; round < 4000; round++) {
         Zone z = new Zone();
         int n = r.nextInt(9);
         float[] outline = new float[n * 2];
         for (int i = 0; i < n * 2; i++) {
            z.points.add(r.nextInt(12) - 4);
            outline[i] = r.nextInt(24) * 0.5F - 4.0F;
         }
         LoopWorld.put(z, "polylineOutlinePoints", r.nextInt(20) == 0 ? null : outline);
         for (int k = 0; k < 20; k++) {
            float x = r.nextInt(26) * 0.5F - 5.0F, y = r.nextInt(26) * 0.5F - 5.0F;
            for (Method m : new Method[] {polygon, line}) {
               ours(false);
               Object game = m.invoke(z, x, y, 0);
               ours(true);
               Check.check(game == m.invoke(z, x, y, 0), "point " + x + "," + y + " of " + z.points);
               inside += game.toString().equals("Inside") ? 1 : 0;
            }
         }
      }
      Check.check(inside > 5000, "inside: " + inside);
   }

   /** B574: the animals' paths, with points on top of each other and distances past both ends. */
   private static void animalLines() throws Exception {
      Random r = new Random(574);
      Method segment = method(AnimalZone.class, "getPolylineSegment", float.class);
      for (int round = 0; round < 3000; round++) {
         AnimalZone z = new AnimalZone(), other = new AnimalZone();
         z.geometryType = r.nextInt(10) == 0 ? ZoneGeometryType.Polygon : ZoneGeometryType.Polyline;
         int n = round % 50 == 0 ? r.nextInt(2) : 2 + r.nextInt(14);
         int x = 10000 + r.nextInt(5000), y = 6000 + r.nextInt(5000);
         for (int i = 0; i < n; i++) {
            z.points.add(x += r.nextInt(4) == 0 ? 0 : r.nextInt(60) - 30);
            z.points.add(y += r.nextInt(4) == 0 ? 0 : r.nextInt(60) - 30);
         }
         other.points.addAll(z.points);
         ours(false);
         z.junctions = new ArrayList<>();
         for (int i = 0; i < Math.min(n, 5); i++) {
            z.junctions.add(new AnimalZoneJunction(z, r.nextInt(n), other, i));
         }
         for (int k = 0; k < 30; k++) {
            float t = k < 2 ? k : r.nextFloat() * 1.2F - 0.1F, t2 = t + r.nextFloat() * 0.4F;
            org.joml.Vector2f a = new org.joml.Vector2f(), b = new org.joml.Vector2f();
            ArrayList<AnimalZoneJunction> ja = new ArrayList<>(), jb = new ArrayList<>();
            int point = n == 0 ? 0 : r.nextInt(n);
            ours(false);
            Object sa = segment.invoke(z, t);
            boolean fa = z.getPointOnPolyline(t, a);
            z.getJunctionsBetween(t, t2, ja);
            float da = z.getDistanceOfPointFromStart(point);
            ours(true);
            Check.check(sa.equals(segment.invoke(z, t)) && fa == z.getPointOnPolyline(t, b) && a.equals(b), "point " + t + " of " + z.points);
            z.getJunctionsBetween(t, t2, jb);
            Check.check(ja.equals(jb) && da == z.getDistanceOfPointFromStart(point), "junctions and distance, point " + point);
         }
      }
   }

   /** B346: zombies round a thumper, some exactly 1.5 away. */
   private static void thumpers() throws Exception {
      LoopWorld w = new LoopWorld(0, 0);
      Random r = new Random(346);
      ArrayList<IsoZombie> all = new ArrayList<>();
      LoopWorld.put(w.cell, "zombieList", all);
      for (int i = 0; i < 300; i++) {
         IsoZombie z = LoopWorld.make(IsoZombie.class);
         field(zombie.iso.IsoMovingObject.class, "x").setFloat(z, r.nextInt(3) == 0 ? 3.5F + (r.nextInt(5) - 2) * 1.5F : r.nextFloat() * 8.0F);
         field(zombie.iso.IsoMovingObject.class, "y").setFloat(z, r.nextInt(3) == 0 ? 3.5F : r.nextFloat() * 8.0F);
         LoopWorld.put(z, "current", w.square(1, 1, 0));
         all.add(z);
      }
      int most = 0;
      for (IsoZombie z : all) {
         ours(false);
         int game = z.getSurroundingThumpers();
         ours(true);
         Check.check(game == z.getSurroundingThumpers(), "thumpers");
         most = Math.max(most, game);
      }
      Check.check(most > 5, "somebody beside: " + most);
   }

   /** B75: the neighbours of all squares of a chunk with holes, its edge taking the game's walk. */
   private static void gridNav() throws Exception {
      LoopWorld w = new LoopWorld(-1, 1);
      Random r = new Random(75);
      Field nav = field(IsoGridSquare.class, "nav");
      IsoGridSquare[][] first = null;
      boolean[] hole = new boolean[192];
      for (int i = 0; i < hole.length; i++) {
         hole[i] = r.nextInt(5) == 0;
      }
      for (int half = 0; half < 2; half++) {
         ours(half == 1);
         List<IsoGridSquare> squares = new ArrayList<>();
         for (int i = 0; i < 192; i++) {
            IsoGridSquare s = w.chunk.squares[i / 64][i % 64];
            if (s == null) continue;
            LoopWorld.put(s, "nav", new IsoGridSquare[8]);
            if (hole[i]) w.chunk.squares[i / 64][i % 64] = null;
            else squares.add(s);
         }
         IsoGridSquare[][] got = new IsoGridSquare[squares.size()][];
         for (IsoGridSquare s : squares) s.doGridNav(IsoGridSquare.cellGetSquare);
         for (int i = 0; i < got.length; i++) got[i] = ((IsoGridSquare[])nav.get(squares.get(i))).clone();
         if (half == 0) first = got;
         else Check.check(Arrays.deepEquals(first, got), "neighbours");
      }
      Check.check(first != null && first.length > 100, "squares");
   }

   /** B592: the file holds the part of the buffer that the pooled object stands for. */
   private static void file() throws Exception {
      Method write = method(Class.forName("zombie.iso.ChunkSaveWorker"), "pzoptWriteBuffer", java.io.File.class, ByteBufferPooledObject.class);
      java.io.File out = java.io.File.createTempFile("pzopt-loops", ".bin");
      Random r = new Random(592);
      byte[] bytes = new byte[400000];
      r.nextBytes(bytes);
      for (int size : new int[] {0, 1, 8191, 65536, 65537, 300000}) {
         for (boolean direct : new boolean[] {false, true}) {
            ByteBuffer b = direct ? ByteBuffer.allocateDirect(bytes.length) : ByteBuffer.allocate(bytes.length);
            b.put(0, bytes);
            b.position(17);
            ByteBufferPooledObject o = LoopWorld.make(ByteBufferPooledObject.class);
            LoopWorld.put(o, "buffer", b);
            field(ByteBufferPooledObject.class, "startIndex").setInt(o, 1234);
            field(ByteBufferPooledObject.class, "capacity").setInt(o, size);
            write.invoke(null, out, o);
            Check.check(Arrays.equals(java.nio.file.Files.readAllBytes(out.toPath()), Arrays.copyOfRange(bytes, 1234, 1234 + size)) && b.position() == 17, "file of " + size);
         }
      }
      Check.check(out.delete(), "the test file");
   }

   /** B1255: the order of the streamer's list, with chunks equally far away. */
   private static void streamSort() throws Exception {
      Class<?> c = Class.forName("zombie.iso.WorldStreamer$ChunkComparator");
      Object comp = make(c);
      Method sort = method(c, "pzoptSort", List.class);
      zombie.iso.Vector2[] pos = (zombie.iso.Vector2[])field(c, "pos").get(comp);
      Random r = new Random(1255);
      for (int round = 0; round < 500; round++) {
         for (zombie.iso.Vector2 p : pos) {
            p.x = p.y = -1.0F;
            if (r.nextBoolean()) {
               p.x = r.nextInt(200);
               p.y = r.nextInt(200) - (r.nextInt(4) == 0 ? 1.0F : 0.0F);
            }
         }
         ArrayList<IsoChunk> list = new ArrayList<>();
         for (int i = r.nextInt(60); i > 0; i--) {
            IsoChunk chunk = LoopWorld.make(IsoChunk.class);
            chunk.wx = r.nextInt(12);
            chunk.wy = r.nextInt(12);
            list.add(chunk);
         }
         ArrayList<IsoChunk> game = new ArrayList<>(list);
         @SuppressWarnings("unchecked")
         java.util.Comparator<IsoChunk> order = (java.util.Comparator<IsoChunk>)comp;
         Collections.sort(game, order);
         Check.check((Boolean)sort.invoke(comp, list) && game.equals(list), "the same order");
      }
      ours(false);
      Check.check(!(Boolean)sort.invoke(comp, new ArrayList<IsoChunk>()), "off half: the game's sort");
   }

   /** B418: the levels from below to above, shadows added between two of them, above and below the one being drawn. */
   @SuppressWarnings("unchecked")
   private static void shadows() throws Exception {
      Class<?> c = Class.forName("zombie.iso.fboRenderChunk.FBORenderShadows"), s = Class.forName("zombie.iso.fboRenderChunk.FBORenderShadows$Shadow");
      Object o = make(c);
      ArrayList<Object> all = (ArrayList<Object>)field(c, "shadows").get(o);
      Method take = method(c, "pzoptTake", int.class, ArrayList.class), empty = method(c, "pzoptEmptyLevels", boolean.class);
      Field oz = field(s, "oz");
      Random r = new Random(418);
      int taken = 0;
      for (int frame = 0; frame < 300; frame++) {
         for (int z = -2; z < 5; z++) {
            for (int i = r.nextInt(12); i > 0; i--) {
               Object shadow = LoopWorld.make(s);
               oz.setFloat(shadow, r.nextInt(40) == 0 ? 50.0F : r.nextFloat() * 9.0F - 3.0F);
               all.add(shadow);
            }
            ArrayList<Object> got = new ArrayList<>();
            take.invoke(o, z, got);
            taken += got.size();
            for (Object shadow : got) Check.check(Math.floor(oz.getFloat(shadow)) == z, "level " + z);
         }
         all.clear();
         empty.invoke(o, false);
      }
      Check.check(taken > 3000, "shadows: " + taken);
   }

   /** B400: two lists get the same sounds, one counts as the game does; the other changes between both forms now and then. */
   private static void sounds() throws Exception {
      boolean server = GameServer.server;
      GameServer.server = true; // no loaded chunks to sweep
      try {
         WorldSoundManager a = new WorldSoundManager(), b = new WorldSoundManager();
         Method born = method(WorldSoundManager.class, "pzoptBorn", WorldSoundManager.WorldSound.class);
         Random r = new Random(400);
         boolean lazy = true;
         int most = 0;
         for (int step = 0; step < 6000; step++) {
            for (int i = r.nextInt(5) == 0 ? r.nextInt(30) : 0; i > 0; i--) {
               int x = r.nextInt();
               for (WorldSoundManager m : new WorldSoundManager[] {a, b}) {
                  WorldSoundManager.WorldSound s = m.getNew();
                  s.life = 16;
                  s.x = x;
                  m.soundList.add(s);
                  born.invoke(m, s);
               }
            }
            if (r.nextInt(40) == 0) lazy = !lazy;
            ours(false);
            b.update();
            ours(lazy);
            a.update();
            Check.check(a.soundList.size() == b.soundList.size(), "sounds at step " + step + ": " + a.soundList.size() + " for " + b.soundList.size());
            for (int i = 0; i < a.soundList.size(); i++) {
               WorldSoundManager.WorldSound p = a.soundList.get(i), q = b.soundList.get(i);
               Check.check(p.x == q.x && p.life > 0 == q.life > 0 && (lazy || p.life == q.life), "sound " + i + " at step " + step + ": life " + p.life + " for " + q.life);
            }
            Check.check(field(WorldSoundManager.class, "pzoptDeadPending").get(a).equals(field(WorldSoundManager.class, "pzoptDeadPending").get(b)), "the sweep after a sound's end");
            most = Math.max(most, a.soundList.size());
         }
         Check.check(most > 40, "sounds at once: " + most);
      } finally {
         GameServer.server = server;
      }
   }

   /** B375: the counts by height against the walk (devLoopCheck), with odd heights, too many heights and too many players. */
   private static void heights() {
      Random r = new Random(375);
      int walked = 0;
      for (int round = 0; round < 3000; round++) {
         AnimalLosSnapshot.n = r.nextInt(900);
         int odd = r.nextInt(80), players = r.nextInt(12);
         for (int i = 0; i < AnimalLosSnapshot.n; i++) {
            AnimalLosSnapshot.kind[i] = r.nextInt(30) == 0 ? AnimalLosSnapshot.ANIMAL : AnimalLosSnapshot.ZOMBIE;
            AnimalLosSnapshot.z[i] = r.nextInt(6) == 0 && odd > 0 ? r.nextInt(odd) * 0.037F : r.nextInt(4) - 1;
         }
         for (int i = 0; i < players && AnimalLosSnapshot.n > 0; i++) {
            AnimalLosSnapshot.kind[r.nextInt(AnimalLosSnapshot.n)] = AnimalLosSnapshot.PLAYER;
         }
         AnimalLosSnapshot.builds++;
         if (AnimalLosSnapshot.byHeight()) {
            for (int k = 0; k < 8; k++) AnimalLosSnapshot.checkHeights(k < 4 ? k - 1 : r.nextInt(80) * 0.037F);
         } else {
            walked++;
         }
      }
      AnimalLosSnapshot.n = 0;
      Check.check(walked > 20 && walked < 2500, "both forms: " + walked);
   }

   /** B310: the fan behind a wall and the cone test of a square, through the drawer's own checks. */
   private static void cone() throws Exception {
      Class<?> c = Class.forName("zombie.vispoly.VisibilityPolygon2$Drawer");
      Object d = LoopWorld.make(c);
      LoopWorld.put(d, "shadowVerts", new zombie.core.Styles.FloatList(zombie.core.Styles.FloatList.ExpandStyle.Normal, 10000));
      LoopWorld.put(d, "pzoptCornerX", new float[4]);
      LoopWorld.put(d, "pzoptCornerY", new float[4]);
      LoopWorld.put(d, "pzoptCornerDist", new float[4]);
      LoopWorld.put(d, "pzoptCornerDot", new float[4]);
      zombie.iso.Vector2 look = new zombie.iso.Vector2(1.0F, 0.0F);
      LoopWorld.put(d, "lookVector", look);
      field(c, "circleRadius").setFloat(d, 40.0F);
      Method shadow = method(c, "addLineShadow", float.class, float.class, float.class, float.class), in = method(c, "isInViewCone", IsoGridSquare.class);
      Field circle = field(Class.forName("zombie.vispoly.VisibilityPolygon2"), "useCircle");
      Object polygon = method(Class.forName("zombie.vispoly.VisibilityPolygon2"), "getInstance").invoke(null);
      Random r = new Random(310);
      int seen = 0;
      for (int round = 0; round < 20000; round++) {
         float px = 100.0F + (r.nextInt(4) == 0 ? r.nextInt(3) : r.nextFloat() * 10.0F), py = 100.0F + (r.nextInt(4) == 0 ? r.nextInt(3) : r.nextFloat() * 10.0F);
         double angle = r.nextDouble() * Math.PI * 2.0, half = Math.acos(r.nextFloat() * 1.6F - 0.8F);
         field(c, "px").setFloat(d, px);
         field(c, "py").setFloat(d, py);
         look.x = (float)Math.cos(angle);
         look.y = (float)Math.sin(angle);
         field(c, "visionCone").setFloat(d, (float)-Math.cos(half));
         field(c, "dirX1").setFloat(d, (float)Math.cos(angle - half));
         field(c, "dirY1").setFloat(d, (float)Math.sin(angle - half));
         field(c, "dirX2").setFloat(d, (float)Math.cos(angle + half));
         field(c, "dirY2").setFloat(d, (float)Math.sin(angle + half));
         circle.setBoolean(polygon, r.nextInt(3) == 0);
         float x1 = 90 + r.nextInt(30), y1 = 90 + r.nextInt(30);
         boolean north = r.nextBoolean();
         int length = 1 + r.nextInt(8);
         shadow.invoke(d, x1, y1, north ? x1 + length : x1, north ? y1 : y1 + length);
         IsoGridSquare s = LoopWorld.make(IsoGridSquare.class);
         s.x = r.nextInt(8) == 0 ? 60 + r.nextInt(90) : 90 + r.nextInt(30);
         s.y = 90 + r.nextInt(30);
         ours(false);
         Object game = in.invoke(d, s);
         ours(true);
         Check.check(game.equals(in.invoke(d, s)), "square in the cone");
         seen += (Boolean)game ? 1 : 0;
      }
      Check.check(seen > 2000 && seen < 18000, "in the cone: " + seen);
   }

   /** B284: a plain table, and one whose metatable takes the value. */
   private static void tables() {
      se.krka.kahlua.j2se.J2SEPlatform platform = new se.krka.kahlua.j2se.J2SEPlatform();
      se.krka.kahlua.vm.KahluaThread t = new se.krka.kahlua.vm.KahluaThread(platform, platform.newTable());
      for (int half = 0; half < 2; half++) {
         ours(half == 1);
         se.krka.kahlua.vm.KahluaTable plain = platform.newTable(), meta = platform.newTable(), with = platform.newTable(), taker = platform.newTable();
         t.tableSet(plain, "a", 1.0);
         t.tableSet(plain, "a", 2.0);
         t.tableSet(plain, 3.0, "x");
         t.tableSet(plain, "gone", 1.0);
         t.tableSet(plain, "gone", null);
         Check.check(plain.rawget("a").equals(2.0) && "x".equals(plain.rawget(3.0)) && plain.rawget("gone") == null, "a plain table");
         meta.rawset("__newindex", taker);
         with.setMetatable(meta);
         with.rawset("own", 1.0);
         t.tableSet(with, "own", 5.0);
         t.tableSet(with, "b", 7.0);
         Check.check(with.rawget("own").equals(5.0) && with.rawget("b") == null && taker.rawget("b").equals(7.0), "a table with a metatable");
      }
   }

   /** F4: zombies round two cars that get the same questions, one answered by the game's walk alone; block tests go on meanwhile. */
   @SuppressWarnings("unchecked")
   private static void places() throws Exception {
      Class<?> c = Class.forName("zombie.vehicles.SurroundVehicle"), p = Class.forName("zombie.vehicles.SurroundVehicle$Position");
      Random r = new Random(4);
      BaseVehicle vehicle = LoopWorld.make(BaseVehicle.class);
      Field x = field(zombie.iso.IsoMovingObject.class, "x"), y = field(zombie.iso.IsoMovingObject.class, "y");
      Object[] cars = new Object[2];
      ArrayList<Object>[] lists = new ArrayList[2];
      for (int k = 0; k < 2; k++) {
         cars[k] = c.getConstructor(BaseVehicle.class).newInstance(vehicle);
         lists[k] = (ArrayList<Object>)field(c, "positions").get(cars[k]);
      }
      Field blocked = field(p, "blocked"), holder = field(p, "zombie"), world = field(p, "posWorld"), tests = field(c, "pzoptTests");
      for (int i = 0; i < 14; i++) {
         org.joml.Vector3f at = new org.joml.Vector3f(r.nextFloat() * 4.0F - 2.0F, r.nextFloat() * 4.0F - 2.0F, 0.0F);
         for (int k = 0; k < 2; k++) {
            Object position = make(p);
            ((org.joml.Vector3f)world.get(position)).set(at);
            lists[k].add(position);
         }
      }
      IsoZombie target = LoopWorld.make(IsoZombie.class);
      IsoZombie[] zombies = new IsoZombie[30];
      for (int i = 0; i < zombies.length; i++) {
         zombies[i] = LoopWorld.make(IsoZombie.class);
         zombies[i].target = target;
         field(zombie.iso.IsoMovingObject.class, "id").setInt(zombies[i], i * 7);
      }
      Method position = c.getMethod("getPositionForZombie", IsoZombie.class, org.joml.Vector2f.class), tested = method(c, "pzoptTested"), occupied = method(c, "hasOccupiedPositions");
      int held = 0;
      for (int round = 0; round < 60000; round++) {
         if (r.nextInt(6) == 0) {
            for (Object car : cars) tests.setInt(car, tests.getInt(car) + 1);
            boolean clear = r.nextInt(4) == 0;
            for (int i = 0; i < 14; i++) {
               boolean b = r.nextInt(4) == 0, drop = clear || r.nextInt(12) == 0;
               for (int k = 0; k < 2; k++) {
                  blocked.setBoolean(lists[k].get(i), b);
                  if (drop) holder.set(lists[k].get(i), null);
               }
            }
            for (Object car : cars) tested.invoke(car);
         }
         IsoZombie z = zombies[r.nextInt(zombies.length)];
         x.setFloat(z, r.nextFloat() * 8.0F - 4.0F);
         y.setFloat(z, r.nextFloat() * 8.0F - 4.0F);
         org.joml.Vector2f[] out = {new org.joml.Vector2f(), new org.joml.Vector2f()};
         Object[] got = new Object[2], any = new Object[2];
         for (int k = 0; k < 2; k++) {
            ours(k == 1);
            got[k] = position.invoke(cars[k], z, out[k]);
            any[k] = occupied.invoke(cars[k]);
         }
         Check.check((got[0] == null) == (got[1] == null) && out[0].equals(out[1]) && any[0].equals(any[1]), "place in round " + round);
         for (int i = 0; i < 14; i++) {
            Check.check(holder.get(lists[0].get(i)) == holder.get(lists[1].get(i)), "holder of place " + i + " in round " + round);
         }
         held += got[1] != null ? 1 : 0;
      }
      Check.check(held > 20000, "places given: " + held);
   }

   /** F14: an unlocked side door, and the parts of a side with the tank on it or not. */
   private static void sideParts() throws Exception {
      Random r = new Random(14);
      String[] names = {"DoorFrontLeft", "DoorFrontRight", "DoorRear", "TireFrontLeft", "GasTank", "Engine", "WindowRearRight", "TrunkDoor"};
      Method side = method(BaseVehicle.class, "getWeightedRandomSidePart", String.class);
      Class<?> partsClass = Class.forName("zombie.vehicles.VehicleParts"), area = Class.forName("zombie.scripting.objects.VehicleScript$Area");
      int open = 0;
      for (int round = 0; round < 3000; round++) {
         BaseVehicle v = LoopWorld.make(BaseVehicle.class);
         Object parts = make(partsClass);
         ArrayList<VehiclePart> list = new ArrayList<>();
         java.util.HashMap<String, VehiclePart> byId = new java.util.HashMap<>();
         for (String name : names) {
            if (r.nextInt(5) == 0) continue;
            VehiclePart part = LoopWorld.make(VehiclePart.class);
            LoopWorld.put(part, "partId", name);
            field(VehiclePart.class, "condition").setInt(part, 0); // none in the weighted list: no random draw, the walk and its check run
            if (name.contains("Door") && r.nextInt(6) > 0) {
               VehicleDoor door = LoopWorld.make(VehicleDoor.class);
               door.setLocked(r.nextInt(4) > 0);
               door.setOpen(r.nextInt(8) == 0);
               LoopWorld.put(part, "door", door);
            }
            list.add(part);
            byId.put(name, part);
         }
         LoopWorld.put(parts, "parts", list);
         LoopWorld.put(parts, "partsById", byId);
         LoopWorld.put(v, "parts", parts);
         zombie.scripting.objects.VehicleScript script = LoopWorld.make(zombie.scripting.objects.VehicleScript.class);
         ArrayList<Object> areas = new ArrayList<>();
         if (r.nextInt(5) > 0) {
            Object tank = LoopWorld.make(area);
            LoopWorld.put(tank, "id", "GasTank");
            field(area, "x").setFloat(tank, r.nextInt(3) - 1);
            areas.add(tank);
         }
         LoopWorld.put(script, "areas", areas);
         LoopWorld.put(v, "script", script);
         ours(false);
         boolean game = v.haveOneDoorUnlocked();
         ours(true);
         Check.check(game == v.haveOneDoorUnlocked(), "a side door is open");
         open += game ? 1 : 0;
         side.invoke(v, r.nextBoolean() ? "Left" : "Right");
      }
      Check.check(open > 300 && open < 2700, "both answers: " + open);
   }

   /** D21: bones set from one reused position, rotation and scale; and the check finds a wrong one. */
   private static void bones() throws Exception {
      Method same = null;
      for (Method m : Class.forName("zombie.iso.objects.IsoDeadBody").getDeclaredMethods()) {
         if (m.getName().equals("pzoptSameBones")) same = m;
      }
      same.setAccessible(true);
      Random r = new Random(21);
      int n = 60;
      ByteBuffer in = ByteBuffer.allocate(n * 44);
      zombie.core.skinnedmodel.animation.TwistableBoneTransform[] bones = zombie.core.skinnedmodel.animation.TwistableBoneTransform.allocArray(n);
      org.lwjgl.util.vector.Vector3f position = new org.lwjgl.util.vector.Vector3f(), scale = new org.lwjgl.util.vector.Vector3f();
      org.lwjgl.util.vector.Quaternion q = new org.lwjgl.util.vector.Quaternion();
      for (int i = 0; i < n; i++) {
         int id = i % 13 == 0 ? n + 3 : (i * 7) % n; // a bone that does not exist is passed over
         in.putInt(id);
         float[] f = new float[10];
         for (int k = 0; k < 10; k++) in.putFloat(f[k] = r.nextFloat() * 2.0F - 1.0F);
         position.set(f[0], f[1], f[2]);
         q.set(f[3], f[4], f[5], f[6]);
         scale.set(f[7], f[8], f[9]);
         if (id < n) bones[id].set(position, q, scale);
      }
      Check.check((Boolean)same.invoke(null, bones, in, 0), "the bones");
      bones[7].set(position, q, scale);
      Check.check(!(Boolean)same.invoke(null, bones, in, 0), "a wrong bone is found");
   }

   /** G11: a sprite goes onto the wall that its window belongs to, or is left alone. */
   private static void windowFrames() throws Exception {
      LoopWorld w = new LoopWorld(0, 0);
      Method treat = method(Class.forName("zombie.iso.CellLoader"), "treatWindowFrameAsOverlay", IsoSprite.class, IsoGridSquare.class);
      Random r = new Random(11);
      int taken = 0;
      for (int round = 0; round < 2000; round++) {
         IsoSprite sprite = sprite(r, IsoFlagType.WindowW, IsoFlagType.WindowN);
         int[] walls = {r.nextInt(), r.nextInt()};
         Object[] got = new Object[2];
         String[] on = {"", ""};
         for (int half = 0; half < 2; half++) {
            IsoGridSquare s = w.newSquare(1, 1, 0);
            for (int seed : walls) {
               Random q = new Random(seed);
               IsoObject o = LoopWorld.make(IsoObject.class);
               IsoSprite wall = sprite(q, IsoFlagType.cutW, IsoFlagType.cutN);
               wall.setType(q.nextInt(4) == 0 ? IsoObjectType.MAX : IsoObjectType.wall);
               LoopWorld.put(o, "sprite", wall);
               s.getObjects().add(o);
            }
            ours(half == 1);
            got[half] = treat.invoke(null, sprite, s);
            for (int i = 0; i < 2; i++) on[half] += s.getObjects().get(i).attachedAnimSprite == null ? "-" : s.getObjects().get(i).attachedAnimSprite.size();
         }
         Check.check(got[0].equals(got[1]) && on[0].equals(on[1]), "overlay " + on[0] + " for " + on[1]);
         taken += (Boolean)got[0] ? 1 : 0;
      }
      Check.check(taken > 100, "overlays: " + taken);
   }

   private static IsoSprite sprite(Random r, IsoFlagType... flags) throws Exception {
      IsoSprite s = new IsoSprite();
      for (IsoFlagType f : flags) {
         if (r.nextInt(3) == 0) s.getProperties().set(f);
      }
      return s;
   }

   /** D14: the feature types, the tiles of a square and the sum of the probabilities. */
   @SuppressWarnings("unchecked")
   private static void features() throws Exception {
      Class<?> c = Class.forName("zombie.iso.worldgen.WorldGenChunk"), f = Class.forName("zombie.iso.worldgen.biomes.Feature");
      Method types = method(c, "pzoptTypes"), tiles = method(c, "pzoptTiles", IsoGridSquare.class), sum = method(c, "pzoptSum", List.class);
      LoopWorld w = new LoopWorld(0, 0);
      Random r = new Random(41);
      ours(false);
      Object[] gameTypes = (Object[])types.invoke(null);
      Map<Object, Object> gameTiles = (Map<Object, Object>)tiles.invoke(null, w.square(2, 2, 0));
      ours(true);
      Check.check(Arrays.equals(gameTypes, (Object[])types.invoke(null)), "types");
      Check.check(gameTiles.equals(tiles.invoke(null, w.square(2, 2, 0))) && gameTiles.size() == 3, "tiles");
      for (int round = 0; round < 500; round++) {
         ArrayList<Object> list = new ArrayList<>();
         for (int i = r.nextInt(20); i > 0; i--) {
            zombie.iso.worldgen.utils.probabilities.Probability p = new zombie.iso.worldgen.utils.probabilities.ProbaDouble(r.nextDouble());
            list.add(f.getDeclaredConstructors()[0].newInstance(List.of(), 1, 1, p));
         }
         ours(false);
         Object game = sum.invoke(null, list);
         ours(true);
         Check.check(game.equals(sum.invoke(null, list)), "sum");
      }
   }
}
