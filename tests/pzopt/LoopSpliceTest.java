package pzopt;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;

/**
 * loops=L7: the splice with its running marks against the splice that reads the entries. The same random stream (tile starts
 * and draws, depth mask / function entries, other state, program ends, plain draws, entries the game thread adds itself) goes
 * through both; every merge decision and the resulting list must be the same.
 */
public class LoopSpliceTest {
   private static final TextureDraw.Type[] STATE = {TextureDraw.Type.glEnable, TextureDraw.Type.glBlendFunc, TextureDraw.Type.glAlphaFunc};
   private static Field track;

   private record Op(byte kind, int arg, boolean own, TextureDraw.Type type) {
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L7,L8");
      System.setProperty("pzopt.devLoopCheck", "true");
      Check.check(LoopAb.L7 && LoopCheck.ON, "loops=L7 and the check are on");
      track = TileBatch.class.getDeclaredField("track");
      track.setAccessible(true);
      Random r = new Random(17);
      long kept = 0, in = 0;
      for (int c = 0; c < 4000; c++) {
         List<List<Op>> units = new ArrayList<>();
         int stateShare = r.nextInt(60);
         for (int u = 0, n = 1 + r.nextInt(5); u < n; u++) {
            units.add(unit(r, stateShare));
         }
         List<String> marks = new ArrayList<>(), scan = new ArrayList<>();
         int a = run(units, true, marks), b = run(units, false, scan);
         Check.check(marks.equals(scan), "case " + c + ": the same stream\n marks " + marks + "\n scan  " + scan);
         Check.check(a == b, "case " + c + ": length");
         kept += a;
         for (List<Op> u : units) {
            in += u.size();
         }
      }
      Check.check(LoopCheck.checks(LoopAb.I_L7) > 10000 && LoopCheck.diffs(LoopAb.I_L7) == 0, "marks against reads: " + LoopCheck.describe());
      Check.check(kept < in * 0.97, "some entries were merged or folded: " + kept + " of " + in);
      for (int c = 0; c < 1500; c++) {
         List<Op> ops = unit(r, r.nextInt(60));
         long seed = r.nextLong();
         List<String> fast = new ArrayList<>(), old = new ArrayList<>();
         move(ops, seed, true, fast);
         move(ops, seed, false, old);
         Check.check(fast.equals(old), "move " + c + ": the same lists\n fast " + fast + "\n old  " + old);
      }
      System.out.println("LoopSpliceTest: ok (" + in + " entries, " + kept + " kept;" + LoopCheck.describe() + ")");
   }

   private static List<Op> unit(Random r, int stateShare) {
      List<Op> ops = new ArrayList<>();
      int program = 7 + r.nextInt(2);
      for (int t = 0, n = 2 + r.nextInt(20); t < n; t++) {
         if (r.nextInt(12) == 0) {
            program = 7 + r.nextInt(2);
         }
         ops.add(new Op(DrawRecorder.K_VDSTART, program, false, TextureDraw.Type.StartShader));
         for (int d = 1 + (r.nextInt(5) == 0 ? 1 : 0); d > 0; d--) {
            ops.add(new Op(DrawRecorder.K_VDDRAW, 0, false, TextureDraw.Type.glDraw));
         }
         while (r.nextInt(100) < stateShare) {
            ops.add(state(r));
         }
         if (r.nextInt(3) != 0) {
            ops.add(new Op(DrawRecorder.K_END, 0, false, TextureDraw.Type.StartShader));
         }
         while (r.nextInt(100) < stateShare) {
            ops.add(state(r));
         }
         if (r.nextInt(15) == 0) {
            ops.add(new Op(DrawRecorder.K_PLAIN, 0, r.nextBoolean(), TextureDraw.Type.glDraw));
         }
         if (r.nextInt(60) == 0) { // a run longer than a fold may take
            for (int i = 0; i < 70; i++) {
               ops.add(state(r));
            }
         }
      }
      return ops;
   }

   private static Op state(Random r) {
      boolean own = r.nextInt(6) == 0; // emitted by the game thread itself at the splice: no spliceMoved call
      return switch (r.nextInt(5)) {
         case 0, 1 -> new Op(DrawRecorder.K_MASK, r.nextInt(2), own, TextureDraw.Type.glDepthMask);
         case 2, 3 -> new Op(DrawRecorder.K_FUNC, 513 + r.nextInt(3), own, TextureDraw.Type.glDepthFunc);
         default -> new Op(DrawRecorder.K_STATE, r.nextInt(9), own, STATE[r.nextInt(STATE.length)]);
      };
   }

   /** loops=L8: a recorder's entries moved by moveBakeFast and by moveBake: list, styles, post list, and what goes back to the recorder. */
   private static void move(List<Op> ops, long seed, boolean fast, List<String> out) throws Exception {
      java.lang.reflect.Method classify = DrawRecorder.class.getDeclaredMethod("classify", int.class, int.class);
      java.lang.reflect.Method move = DrawRecorder.class.getDeclaredMethod(fast ? "moveBakeFast" : "moveBake", GenericSpriteRenderState.class, int.class, int.class);
      classify.setAccessible(true);
      move.setAccessible(true);
      Throwable[] failed = {null};
      Thread t = new Thread(() -> {
         try {
            Random r = new Random(seed);
            DrawRecorder rec = new DrawRecorder();
            GenericSpriteRenderState from = rec.state, real = new DrawRecorder().state;
            IdentityHashMap<TextureDraw, Integer> ids = new IdentityHashMap<>();
            for (Op op : ops) {
               from.CheckSpriteSlots();
               int n = from.numSprites++;
               TextureDraw e = from.sprite[n];
               e.type = op.type;
               e.a = op.arg;
               e.pzoptVD = op.kind == DrawRecorder.K_VDDRAW;
               e.pzoptVDStart = op.kind == DrawRecorder.K_VDSTART;
               if (op.kind == DrawRecorder.K_VDSTART && r.nextInt(3) == 0 || op.kind == DrawRecorder.K_PLAIN && r.nextBoolean()) {
                  e.drawer = new TextureDraw.GenericDrawer() {
                     @Override
                     public void render() {
                     }
                  };
                  from.postRender.add(e);
               }
               from.style[n] = r.nextBoolean() ? zombie.core.Styles.TransparentStyle.instance : zombie.core.Styles.AdditiveStyle.instance;
               ids.put(e, n);
            }
            real.numSprites = 2040; // the list grows while the entries move in
            for (int i = 0; i < 2040; i++) {
               real.sprite[i] = new TextureDraw();
            }
            int n = from.numSprites, cut = r.nextInt(n + 1);
            classify.invoke(rec, 0, n);
            TileBatch.spliceBegin(real);
            move.invoke(rec, real, 0, cut);
            move.invoke(rec, real, cut, n);
            TileBatch.spliceEnd();
            rec.fixMoved();
            for (int i = 2040; i < real.numSprites; i++) {
               out.add(ids.get(real.sprite[i]) + (real.sprite[i].drawer != null ? "d " : " ") + real.style[i].getClass().getSimpleName());
            }
            for (TextureDraw e : real.postRender) {
               out.add("post " + ids.get(e));
            }
            IdentityHashMap<TextureDraw, Boolean> seen = new IdentityHashMap<>();
            for (int i = 2040; i < real.numSprites; i++) {
               seen.put(real.sprite[i], true);
            }
            for (int i = 0; i < n; i++) {
               Check.check(from.sprite[i] != null && seen.put(from.sprite[i], true) == null, "the recorder's slot " + i + " has an object of its own");
               Check.check(from.sprite[i].drawer == null, "the recorder's slot " + i + " holds no drawer");
            }
         } catch (Throwable e) {
            failed[0] = e;
         }
      });
      t.start();
      t.join();
      if (failed[0] != null) {
         throw new AssertionError("the move failed", failed[0]);
      }
   }

   /** The units through the splice on a thread of its own (TileBatch keeps the open start per thread). */
   private static int run(List<List<Op>> units, boolean marks, List<String> out) throws Exception {
      Throwable[] failed = {null};
      int[] size = {0};
      Thread t = new Thread(() -> {
         try {
            GenericSpriteRenderState st = new DrawRecorder().state;
            IdentityHashMap<TextureDraw, Integer> ids = new IdentityHashMap<>();
            int id = 0;
            for (List<Op> ops : units) {
               TileBatch.spliceBegin(st);
               if (!marks) {
                  track.setBoolean(null, false);
               }
               for (Op op : ops) {
                  boolean start = op.kind == DrawRecorder.K_VDSTART;
                  id++;
                  if (start && TileBatch.spliceStart(st, op.arg, 0)) {
                     out.add("merged " + id);
                     continue;
                  }
                  TextureDraw e = new TextureDraw();
                  e.type = op.type;
                  e.a = op.arg;
                  e.pzoptVD = op.kind == DrawRecorder.K_VDDRAW;
                  e.pzoptVDStart = start;
                  ids.put(e, id);
                  st.CheckSpriteSlots();
                  int n = st.numSprites;
                  st.sprite[n] = e;
                  st.numSprites = n + 1;
                  if (start) {
                     TileBatch.spliceStarted(st, op.arg, 0, n);
                  } else if (!op.own) {
                     TileBatch.spliceMoved(st, n, op.kind, op.arg);
                  }
               }
               TileBatch.spliceEnd();
            }
            for (int i = 0; i < st.numSprites; i++) {
               out.add(st.sprite[i].type + " " + ids.get(st.sprite[i]));
            }
            size[0] = st.numSprites;
         } catch (Throwable e) {
            failed[0] = e;
         }
      });
      t.start();
      t.join();
      if (failed[0] != null) {
         throw new AssertionError("the splice failed", failed[0]);
      }
      return size[0];
   }
}
