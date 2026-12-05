package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * The simulation-rate cap's leak detector ({@code devSimLeakCheck=true}, gtw-simcap 2026-12-04, dev only, needs
 * {@code simRateHz}). A 60 fps player's game runs its per-frame code (UI update, sound, render, lighting thread) once per
 * simulation step; the capped game runs it on every frame, several frames per step. Any simulation state that per-frame
 * code writes therefore changes several times per step under the cap: a leak.
 *
 * <p>The detector takes a reflective snapshot of the state the simulation reads (every moving object of the cell with its
 * body damage, stats, action context and path behaviour; the squares within {@code devSimLeakRadius} of the player with
 * their lighting; GameTime; the shared random generator; the world sounds; the update scheduler; the cell) and compares
 * it at the frame boundaries: right after a step, at the end of the step's frame (category {@code stepFrameAfter}: the
 * rest of that frame, which a 60 fps player also runs once), at the end of every frame without a step (category
 * {@code noStepFrame}: the leaks proper, a 60 fps player never has these frames) and right before the next step
 * (category {@code stepFrameBefore}). Every field that changed is counted by declaring class and field name, with the
 * number of frames it changed in. The table goes to the console every 10 s and to {@code Zomboid/pzopt-simleak.out}.
 *
 * <p>Values: primitives by their bits, primitive arrays (up to 4,096 entries) by content, strings and enums by value,
 * collections by size and the identities of their first 64 elements, other references by identity. Costs milliseconds
 * a frame: a measurement rig only.
 */
public final class SimLeak {
   private SimLeak() {
   }

   public static final boolean ENABLED = Config.DEV_SIM_LEAK_CHECK && Config.SIM_RATE_HZ > 0;
   private static final int RADIUS = Config.DEV_SIM_LEAK_RADIUS;
   private static final String[] NESTED = {"bodyDamage", "stats", "actionContext", "pathFindBehavior2", "rand"};

   private static final Map<Class<?>, Field[]> FIELDS = new HashMap<>();
   private static IdentityHashMap<Object, long[]> snap = new IdentityHashMap<>();
   private static final Map<String, TreeMap<String, long[]>> COUNTS = new HashMap<>(); // category -> field -> {changes, frames}
   private static final Map<String, Long> FRAMES = new HashMap<>();
   private static long lastReportMs;
   private static boolean primed;

   /** SimCap.exitStep: the state right after a step. */
   public static void afterStep() {
      if (!ENABLED) {
         return;
      }
      traceRandom();
      snap = capture();
      primed = true;
      between = true;
   }

   // ---- who draws from the game's shared generators between two steps ----
   private static volatile boolean between;
   private static boolean traced;
   private static final java.util.concurrent.ConcurrentHashMap<String, long[]> DRAWS = new java.util.concurrent.ConcurrentHashMap<>();

   private static void traceRandom() {
      if (traced) {
         return;
      }
      traced = true;
      try {
         Field f = zombie.core.random.RandAbstract.class.getDeclaredField("rand");
         f.setAccessible(true);
         for (Object inst : new Object[] {zombie.core.random.RandStandard.INSTANCE, zombie.core.random.RandLua.INSTANCE}) {
            java.util.Random r = (java.util.Random)f.get(inst);
            if (r != null && !(r instanceof TraceRandom)) {
               f.set(inst, new TraceRandom(r, inst.getClass().getSimpleName()));
            }
         }
      } catch (ReflectiveOperationException | RuntimeException e) {
         Log.warn("sim leak: random trace off: " + e);
      }
   }

   private static void noteDraw(String gen) {
      if (!between) {
         return;
      }
      String where = StackWalker.getInstance().walk(st -> st.map(fr -> fr.getClassName() + "." + fr.getMethodName())
         .filter(n -> !n.startsWith("java.") && !n.startsWith("jdk.") && !n.startsWith("zombie.core.random.") && !n.startsWith("pzopt.SimLeak"))
         .limit(8).reduce((a, b) -> a + " < " + b).orElse("?"));
      DRAWS.computeIfAbsent((SimCap.stepNow() ? "stepFrame " : "noStepFrame ") + gen + " [" + Thread.currentThread().getName() + "] " + where, k -> new long[1])[0]++;
   }

   /** The game's generator with every draw between two steps traced (dev only: same numbers, one more call per draw). */
   static final class TraceRandom extends java.util.Random {
      private final java.util.Random in;
      private final String gen;

      TraceRandom(java.util.Random in, String gen) {
         super(0L);
         this.in = in;
         this.gen = gen;
      }

      @Override
      protected int next(int bits) {
         noteDraw(gen);
         return in.nextInt() >>> (32 - bits);
      }

      @Override
      public int nextInt() {
         noteDraw(gen);
         return in.nextInt();
      }

      @Override
      public int nextInt(int bound) {
         noteDraw(gen);
         return in.nextInt(bound);
      }

      @Override
      public long nextLong() {
         noteDraw(gen);
         return in.nextLong();
      }

      @Override
      public float nextFloat() {
         noteDraw(gen);
         return in.nextFloat();
      }

      @Override
      public double nextDouble() {
         noteDraw(gen);
         return in.nextDouble();
      }

      @Override
      public boolean nextBoolean() {
         noteDraw(gen);
         return in.nextBoolean();
      }

      @Override
      public double nextGaussian() {
         noteDraw(gen);
         return in.nextGaussian();
      }
   }

   /** SimCap.frameEnd: compare against the last snapshot, file the changes under the frame's category, re-snapshot. */
   public static void frameEnd(boolean active, boolean step) {
      if (!ENABLED || !primed) {
         return;
      }
      if (!active) {
         primed = false;
         return;
      }
      compare(step ? "stepFrameAfter" : "noStepFrame");
      report();
   }

   /** SimCap.enterStep: the part of the step's frame before the step. */
   public static void beforeStep() {
      between = false;
      if (!ENABLED || !primed) {
         return;
      }
      compare("stepFrameBefore");
   }

   private static void compare(String category) {
      IdentityHashMap<Object, long[]> now = capture();
      TreeMap<String, long[]> counts = COUNTS.computeIfAbsent(category, k -> new TreeMap<>());
      FRAMES.merge(category, 1L, Long::sum);
      java.util.HashSet<String> seenThisFrame = new java.util.HashSet<>();
      int added = 0, removed = 0;
      for (Map.Entry<Object, long[]> e : now.entrySet()) {
         long[] before = snap.get(e.getKey());
         if (before == null) {
            added++;
            continue;
         }
         long[] after = e.getValue();
         Field[] fs = fieldsOf(e.getKey());
         for (int i = 0; i < fs.length && i < after.length; i++) {
            if (before[i] != after[i]) {
               String key = (e.getKey() instanceof Class<?> ? "static " : "") + fs[i].getDeclaringClass().getSimpleName() + "." + fs[i].getName();
               long[] c = counts.computeIfAbsent(key, k -> new long[2]);
               c[0]++;
               if (seenThisFrame.add(key)) {
                  c[1]++;
               }
            }
         }
      }
      for (Object o : snap.keySet()) {
         if (!now.containsKey(o)) {
            removed++;
         }
      }
      if (added > 0) {
         counts.computeIfAbsent("(objects added)", k -> new long[2])[0] += added;
      }
      if (removed > 0) {
         counts.computeIfAbsent("(objects removed)", k -> new long[2])[0] += removed;
      }
      snap = now;
   }

   private static void report() {
      long ms = System.currentTimeMillis();
      if (ms - lastReportMs < 10_000L) {
         return;
      }
      lastReportMs = ms;
      StringBuilder sb = new StringBuilder();
      for (String cat : new String[] {"noStepFrame", "stepFrameAfter", "stepFrameBefore"}) {
         TreeMap<String, long[]> c = COUNTS.get(cat);
         long frames = FRAMES.getOrDefault(cat, 0L);
         sb.append("# ").append(cat).append(": ").append(frames).append(" frames; field  changes  frames-with-a-change\n");
         if (c == null) {
            continue;
         }
         ArrayList<Map.Entry<String, long[]>> rows = new ArrayList<>(c.entrySet());
         rows.sort((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]));
         for (Map.Entry<String, long[]> r : rows) {
            sb.append(cat).append(' ').append(r.getKey()).append(' ').append(r.getValue()[0]).append(' ').append(r.getValue()[1]).append('\n');
         }
      }
      sb.append("# random draws between two steps (generator [thread] caller < caller < caller): count\n");
      ArrayList<Map.Entry<String, long[]>> dr = new ArrayList<>(DRAWS.entrySet());
      dr.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
      for (Map.Entry<String, long[]> r : dr) {
         sb.append("draw ").append(r.getValue()[0]).append(' ').append(r.getKey()).append('\n');
      }
      TreeMap<String, long[]> leaks = COUNTS.get("noStepFrame");
      Log.info("sim leak: " + FRAMES.getOrDefault("noStepFrame", 0L) + " frames without a step, " + (leaks == null ? 0 : leaks.size())
         + " fields changed in them (pzopt-simleak.out)");
      try (java.io.Writer w = new java.io.FileWriter(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-simleak.out"), false)) {
         w.write(sb.toString());
      } catch (java.io.IOException e) {
         Log.warn("sim leak: " + e);
      }
   }

   // ---- the snapshot ----

   private static IdentityHashMap<Object, long[]> capture() {
      IdentityHashMap<Object, long[]> m = new IdentityHashMap<>(4096);
      zombie.iso.IsoWorld world = zombie.iso.IsoWorld.instance;
      if (world == null || world.getCell() == null) {
         return m;
      }
      zombie.iso.IsoCell cell = world.getCell();
      add(m, cell);
      add(m, zombie.GameTime.instance);
      add(m, zombie.MovingObjectUpdateScheduler.instance);
      add(m, zombie.WorldSoundManager.instance);
      add(m, zombie.core.random.RandStandard.INSTANCE);
      for (Class<?> k : STATIC_CLASSES) {
         add(m, k); // the class's static fields
      }
      for (Object s : zombie.WorldSoundManager.instance.soundList) {
         add(m, s);
      }
      for (zombie.iso.IsoMovingObject o : cell.getObjectList()) {
         add(m, o);
      }
      zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
      if (p != null && RADIUS > 0) {
         int px = p.getXi(), py = p.getYi(), pz = (int)p.getZ();
         for (int y = py - RADIUS; y <= py + RADIUS; y++) {
            for (int x = px - RADIUS; x <= px + RADIUS; x++) {
               zombie.iso.IsoGridSquare g = cell.getGridSquare(x, y, pz);
               if (g != null) {
                  add(m, g);
                  for (Object l : g.lighting) {
                     if (l != null) {
                        add(m, l);
                     }
                  }
               }
            }
         }
      }
      return m;
   }

   private static void add(IdentityHashMap<Object, long[]> m, Object o) {
      if (o == null || m.containsKey(o)) {
         return;
      }
      Field[] fs = fieldsOf(o);
      long[] v = new long[fs.length];
      boolean statics = o instanceof Class<?>;
      for (int i = 0; i < fs.length; i++) {
         Field f = fs[i];
         try {
            Object val = f.get(statics ? null : o);
            v[i] = value(f.getType(), val);
            if (val != null && isNested(f.getName())) {
               add(m, val);
            }
         } catch (Throwable t) {
            v[i] = 0L;
         }
      }
      m.put(o, v);
   }

   private static boolean isNested(String name) {
      for (String n : NESTED) {
         if (n.equals(name)) {
            return true;
         }
      }
      return false;
   }

   static long value(Class<?> type, Object val) {
      if (val == null) {
         return 0L;
      }
      if (type.isPrimitive()) {
         if (val instanceof Float f) {
            return Float.floatToRawIntBits(f);
         }
         if (val instanceof Double d) {
            return Double.doubleToRawLongBits(d);
         }
         if (val instanceof Boolean b) {
            return b ? 1L : 2L;
         }
         if (val instanceof Character c) {
            return c;
         }
         return ((Number)val).longValue();
      }
      if (val instanceof String s) {
         return s.hashCode() * 31L + 7L;
      }
      if (val instanceof Enum<?> e) {
         return e.ordinal() + 11L;
      }
      if (val instanceof float[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof int[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof boolean[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof long[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof short[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof byte[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof double[] a) {
         return a.length > 4096 ? a.length : java.util.Arrays.hashCode(a) * 31L + a.length;
      }
      if (val instanceof Object[] a) {
         long h = a.length;
         for (int i = 0; i < a.length && i < 64; i++) {
            h = h * 31L + System.identityHashCode(a[i]);
         }
         return h;
      }
      if (val instanceof Collection<?> c) {
         long h = c.size();
         if (c instanceof java.util.List<?> l) {
            int n = Math.min(64, l.size());
            for (int i = 0; i < n; i++) {
               h = h * 31L + System.identityHashCode(l.get(i));
            }
         }
         return h;
      }
      if (val instanceof Map<?, ?> mm) {
         return mm.size();
      }
      return System.identityHashCode(val);
   }

   private static final Class<?>[] STATIC_CLASSES = {zombie.iso.sprite.IsoSprite.class, zombie.iso.IsoGridSquare.class,
      zombie.iso.IsoCell.class, zombie.GameWindow.class, zombie.characters.IsoPlayer.class, zombie.characters.IsoZombie.class,
      zombie.characters.IsoGameCharacter.class, zombie.iso.IsoMovingObject.class, zombie.iso.LightingJNI.class,
      zombie.GameTime.class, zombie.iso.IsoCamera.class, zombie.iso.IsoUtils.class};
   private static final Map<Class<?>, Field[]> STATIC_FIELDS = new HashMap<>();

   private static Field[] fieldsOf(Object o) {
      if (o instanceof Class<?> c) {
         Field[] fs = STATIC_FIELDS.get(c);
         if (fs == null) {
            ArrayList<Field> list = new ArrayList<>();
            for (Field f : c.getDeclaredFields()) {
               if (Modifier.isStatic(f.getModifiers()) && !(Modifier.isFinal(f.getModifiers()) && f.getType().isPrimitive())) {
                  try {
                     f.setAccessible(true);
                     list.add(f);
                  } catch (RuntimeException e) {
                     // module boundary
                  }
               }
            }
            fs = list.toArray(new Field[0]);
            STATIC_FIELDS.put(c, fs);
         }
         return fs;
      }
      return fields(o.getClass());
   }

   private static Field[] fields(Class<?> c) {
      Field[] fs = FIELDS.get(c);
      if (fs != null) {
         return fs;
      }
      ArrayList<Field> list = new ArrayList<>();
      for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
         for (Field f : k.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
               continue;
            }
            try {
               f.setAccessible(true);
               list.add(f);
            } catch (RuntimeException e) {
               // a JDK class's private field (module boundary): skipped
            }
         }
      }
      fs = list.toArray(new Field[0]);
      FIELDS.put(c, fs);
      return fs;
   }
}
