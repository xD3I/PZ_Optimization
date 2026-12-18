package pzopt;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Stack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import zombie.vehicles.PolyPolyIntersect;
import zombie.pathfind.VehiclePoly;

/** The loop pass' second round against the loops it replaces (the items are off here: the game's own form answers). */
public class LoopRoundTwoTest {
   private static final float RAD = (float) (Math.PI / 180.0);

   public static void main(String[] args) throws Exception {
      polygons();
      lines();
      shores();
      vehicles();
      objects();
      recycle();
      System.out.println("LoopRoundTwoTest: ok");
   }

   private static void polygons() {
      Random r = new Random(21);
      VehiclePoly a = new VehiclePoly(), b = new VehiclePoly();
      int hit = 0, miss = 0;
      for (int c = 0; c < 400000; c++) {
         box(a, r, c);
         box(b, r, c);
         if (c % 1000 == 0) {
            b.x1 = Float.NaN;
         }
         boolean stock = PolyPolyIntersect.intersects(a, b);
         Check.check(stock == PolyPolyIntersect.pzoptIntersects(a, b), "polygons, case " + c);
         if (stock) hit++;
         else miss++;
      }
      Check.check(hit > 20000 && miss > 20000, "both answers: " + hit + " / " + miss);
   }

   private static void box(VehiclePoly p, Random r, int c) {
      float x = r.nextFloat() * 8.0F, y = r.nextFloat() * 8.0F, w = 1.0F + r.nextFloat() * 3.0F, h = 0.5F + r.nextFloat() * 2.0F;
      double t = c % 4 == 0 ? (r.nextInt(8) * Math.PI / 4.0) : r.nextDouble() * 7.0;
      float ca = (float)Math.cos(t), sa = (float)Math.sin(t);
      if (c % 8 == 0) { // corners on whole squares: edges that touch
         x = Math.round(x);
         y = Math.round(y);
         w = h = 2.0F;
      }
      p.x1 = x - ca * w - sa * h;
      p.y1 = y - sa * w + ca * h;
      p.x2 = x + ca * w - sa * h;
      p.y2 = y + sa * w + ca * h;
      p.x3 = x + ca * w + sa * h;
      p.y3 = y + sa * w - ca * h;
      p.x4 = x - ca * w + sa * h;
      p.y4 = y - sa * w - ca * h;
   }

   private static void lines() {
      Random r = new Random(22);
      SmallLines s = new SmallLines();
      int[] px = new int[20], py = new int[20], rg = new int[20];
      for (int c = 0; c < 20000; c++) {
         int n = r.nextInt(c % 3 == 0 ? 20 : 4), ox = r.nextInt(20000) - 2000, oy = r.nextInt(20000) - 2000, spread = c % 2 == 0 ? 12 : 90;
         s.clear();
         for (int i = 0; i < n; i++) {
            px[i] = ox + r.nextInt(spread) - spread / 2;
            py[i] = oy + r.nextInt(spread) - spread / 2;
            rg[i] = i == 0 || r.nextBoolean() ? 6 : 3;
            s.add(px[i], py[i], rg[i]);
         }
         for (int k = -70; k < 70; k++) {
            boolean x = false, y = false;
            for (int i = 0; i < n; i++) {
               x |= px[i] < ox + k && px[i] >= ox + k - rg[i];
               y |= py[i] < oy + k && py[i] >= oy + k - rg[i];
            }
            Check.check(x == s.hasX(ox + k) && y == s.hasY(oy + k), "lines, case " + c + " at " + k);
         }
      }
   }

   private static void shores() {
      Random r = new Random(23);
      int inside = 0;
      for (int c = 0; c < 200; c++) {
         List<Matrix3f> zones = new ArrayList<>();
         int n = r.nextInt(60);
         for (int i = 0; i < n; i++) {
            float x = r.nextInt(4000) - 500, y = r.nextInt(4000) - 500;
            float w = r.nextInt(i % 5 == 0 ? 1500 : 120), h = r.nextInt(i % 7 == 0 ? 1500 : 120);
            if (i % 6 == 0) x += 0.5F;
            if (i % 11 == 10) w = -w; // the game only warns of an inverted zone
            zones.add(new Matrix3f(x, y, x + w, y + h, r.nextInt(4), r.nextInt(6), 0.0F, 0.0F, 0.0F));
         }
         ShoreZones s = ShoreZones.of(zones);
         for (int q = 0; q < 4000; q++) {
            int x = r.nextInt(5000) - 800, y = r.nextInt(5000) - 800;
            if (n > 0 && q % 3 == 0) { // on an edge of a zone
               Matrix3f z = zones.get(r.nextInt(n));
               x = (int)(q % 2 == 0 ? z.m00 : z.m02);
               y = (int)(q % 4 < 2 ? z.m01 : z.m10);
            }
            int want = 1;
            for (int i = 0; i < n; i++) {
               Matrix3f z = zones.get(i);
               if (z.m00 <= x && z.m02 >= x && z.m01 <= y && z.m10 >= y) {
                  want = (int)z.m11;
                  inside++;
                  break;
               }
            }
            Check.check(s.shore(x, y) == want, "shore, case " + c + " at " + x + "," + y);
         }
      }
      Check.check(inside > 10000, "squares in zones: " + inside);
      Check.check(ShoreZones.of(List.of(new Matrix3f(0, 0, 9.0E8F, 9.0E8F, 0, 0, 0, 0, 0))) == null, "a zone too large to sort");
   }

   /** Matrices as the game writes them (updateTransform), with parts standing still, turning and changing their place. */
   private static void vehicles() {
      Random r = new Random(24);
      VehicleXf xf = new VehicleXf();
      VehicleXf.Part fixed = new VehicleXf.Part(), wheel = new VehicleXf.Part();
      Quaternionf rot = new Quaternionf();
      Vector3f off = new Vector3f(0.1F, 0.2F, -0.3F), turn = new Vector3f(0, 90, 0), off2 = new Vector3f(0.5F, 0, 1.5F), turn2 = new Vector3f(10, 20, 30);
      Matrix4f render = new Matrix4f(), vehicle = new Matrix4f(), part = new Matrix4f(), tyre = new Matrix4f();
      float steer = 0, roll = 0, scale = 1.1F, y = 0.2F;
      for (int c = 0; c < 20000; c++) {
         if (r.nextInt(3) == 0) rot.rotationXYZ(r.nextFloat(), r.nextFloat() * 6.0F, r.nextFloat());
         if (r.nextInt(4) == 0) steer = r.nextFloat();
         if (r.nextInt(3) == 0) roll = r.nextFloat() * 6.0F;
         if (r.nextInt(9) == 0) y = r.nextFloat();
         if (r.nextInt(50) == 0) off2.x = r.nextFloat();
         if (r.nextInt(50) == 0) turn2.z = r.nextFloat() * 90.0F;
         if (r.nextInt(70) == 0) off.y = r.nextFloat();
         if (r.nextInt(90) == 0) scale = 1.0F + r.nextFloat();
         if (r.nextInt(60) == 0) { // a stock stretch of an alternating run
            xf.lose();
            fixed.lose();
            wheel.lose();
            render.zero();
            vehicle.zero();
            part.zero();
            tyre.zero();
         }
         Matrix4f rotM = rot.get(new Matrix4f());
         xf.chassis(rot, rotM, off, turn, scale, scale * -0.9F, scale * 0.9F, render, vehicle);
         xf.fixed(fixed, off2, turn2, -1, 0.7F, 0.7F, vehicle, part);
         xf.wheel(wheel, off2, turn2, 1, 0.8F, 0.8F, 0.4F, y, 1.2F, steer, roll, vehicle, tyre);

         Quaternionf q = new Quaternionf().rotationXYZ(turn.x * RAD, turn.y * RAD, turn.z * RAD);
         Matrix4f m = new Matrix4f().translationRotateScale(off.x * -1.0F, off.y, off.z, q.x, q.y, q.z, q.w, scale * -0.9F, scale * 0.9F, scale * 0.9F);
         rotM.mul(m, m);
         same(m, render, "body", c);
         Matrix4f v = new Matrix4f().translationRotateScale(off.x * -1.0F, off.y, off.z, 0, 0, 0, 1, scale);
         rotM.mul(v, v);
         same(v, vehicle, "vehicle", c);
         for (int k = 0; k < 2; k++) {
            int yz = k == 0 ? -1 : 1;
            float s = k == 0 ? 0.7F : 0.8F;
            q.rotationXYZ(turn2.x * RAD, turn2.y * RAD * yz, turn2.z * RAD * yz);
            Matrix4f l = new Matrix4f().translationRotateScale(off2.x * -1.0F, off2.y, off2.z, q.x, q.y, q.z, q.w, s, s, s);
            if (k == 1) {
               Matrix4f w = new Matrix4f().translation(0.4F, y, 1.2F);
               w.rotateY(steer * -1.0F);
               w.rotateX(roll);
               w.mul(l, l);
            }
            v.mul(l, l);
            same(l, k == 0 ? part : tyre, k == 0 ? "part" : "wheel", c);
         }
      }
   }

   private static void same(Matrix4f want, Matrix4f got, String what, int c) {
      Check.check(want.equals(got), what + " matrix, step " + c + "\n" + want + "\n" + got);
   }

   private static void objects() throws Exception {
      Class<?>[] kinds = {zombie.iso.IsoObject.class, zombie.iso.objects.IsoTree.class, zombie.iso.objects.IsoWindow.class, zombie.iso.objects.IsoDoor.class,
         zombie.iso.objects.IsoThumpable.class, zombie.iso.objects.IsoWindowFrame.class};
      Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      uf.setAccessible(true);
      sun.misc.Unsafe unsafe = (sun.misc.Unsafe)uf.get(null);
      zombie.GameWindow.gameThread = Thread.currentThread();
      zombie.iso.IsoObject[] pool = new zombie.iso.IsoObject[24];
      for (int i = 0; i < pool.length; i++) {
         pool[i] = (zombie.iso.IsoObject)unsafe.allocateInstance(kinds[i % kinds.length]);
      }
      Random r = new Random(25);
      ObjectList list = new ObjectList(2);
      ArrayList<zombie.iso.IsoObject> plain = new ArrayList<>();
      for (int c = 0; c < 200000; c++) {
         zombie.iso.IsoObject o = pool[r.nextInt(pool.length)];
         int at = plain.isEmpty() ? 0 : r.nextInt(plain.size());
         switch (r.nextInt(plain.size() > 6 ? 9 : 7)) {
            case 0, 1 -> { list.add(o); plain.add(o); }
            case 2 -> { list.add(at, o); plain.add(at, o); }
            case 3 -> { if (!plain.isEmpty()) { list.set(at, o); plain.set(at, o); } }
            case 4 -> { if (!plain.isEmpty()) { list.remove(at); plain.remove(at); } }
            case 5 -> { list.remove(o); plain.remove(o); }
            case 6 -> {
               java.util.Iterator<zombie.iso.IsoObject> i = list.iterator(), j = plain.iterator();
               while (i.hasNext()) {
                  boolean out = r.nextInt(3) == 0;
                  i.next();
                  j.next();
                  if (out) { i.remove(); j.remove(); }
               }
            }
            case 7 -> { java.util.ListIterator<zombie.iso.IsoObject> i = list.listIterator(at); i.next(); i.set(o); plain.set(at, o); }
            default -> { list.clear(); plain.clear(); }
         }
         Check.check(list.equals(plain), "the same list");
         zombie.iso.IsoObject tree = null;
         for (zombie.iso.IsoObject p : plain) {
            if (p instanceof zombie.iso.objects.IsoTree) { tree = p; break; }
         }
         Check.check(list.tree() == tree, "the first tree, step " + c);
         for (int k = 1; k < kinds.length; k++) {
            boolean any = false;
            for (zombie.iso.IsoObject p : plain) any |= kinds[k].isInstance(p);
            Check.check(list.without(kinds[k]) == !any, kinds[k].getSimpleName() + ", step " + c);
         }
         Check.check(!list.without(zombie.iso.IsoObject.class), "a class that is not kept is searched");
      }
   }

   /** FBORenderChunkManager.recycle (loops=X3): same stores, same order, same chunks left waiting. */
   private static void recycle() throws Exception {
      var m = zombie.iso.fboRenderChunk.FBORenderChunkManager.instance;
      Class<?> c = m.getClass();
      Field fs = c.getDeclaredField("sizeChunkStore"), fr = c.getDeclaredField("toRecycle");
      fs.setAccessible(true);
      fr.setAccessible(true);
      @SuppressWarnings("unchecked") var store = (java.util.HashMap<Integer, ArrayList<zombie.iso.fboRenderChunk.FBORenderChunk>>)fs.get(m);
      @SuppressWarnings("unchecked") var waiting = (Stack<zombie.iso.fboRenderChunk.FBORenderChunk>)fr.get(m);
      var ours = c.getDeclaredMethod("pzoptRecycle");
      ours.setAccessible(true);
      Field fh = zombie.iso.fboRenderChunk.FBORenderChunk.class.getDeclaredField("h");
      Field fb = zombie.iso.fboRenderChunk.FBORenderChunk.class.getDeclaredField("submitted");
      fh.setAccessible(true);
      fb.setAccessible(true);
      Random r = new Random(26);
      for (int round = 0; round < 2000; round++) {
         var start = new ArrayList<zombie.iso.fboRenderChunk.FBORenderChunk>();
         int n = r.nextInt(12);
         for (int i = 0; i < n; i++) {
            var rc = new zombie.iso.fboRenderChunk.FBORenderChunk();
            fh.setInt(rc, 256 << r.nextInt(3));
            fb.setBoolean(rc, r.nextInt(4) == 0);
            start.add(rc);
         }
         waiting.clear();
         store.clear();
         waiting.addAll(start);
         m.recycle(); // the game's loop: the item is off
         var left = new ArrayList<>(waiting);
         var want = new java.util.HashMap<Integer, List<?>>();
         store.forEach((k, v) -> want.put(k, new ArrayList<>(v)));
         waiting.clear();
         store.clear();
         waiting.addAll(start);
         ours.invoke(m);
         Check.check(left.equals(new ArrayList<>(waiting)) && want.equals(store), "recycle, round " + round);
      }
   }
}
