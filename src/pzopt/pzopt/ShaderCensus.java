package pzopt;

/**
 * Instrumented runs (2026-12-05, the Minecraft-mod techniques pass, package draws): what building GLSL programs costs the
 * render thread, and when. The game's programs go through ShaderProgram.compile (units compiled in ShaderUnit.compile, then
 * attach, link, validation and the uniform walk); pzopt's own through pzopt.Shaders.program. Every status query waits for
 * the driver, so the times are wall time on the render thread. A console line "shader census" follows every burst of
 * program builds (2 s without one), with the epoch, so a burst can be placed at boot, in the world load or on the route.
 * Programs built by direct GL calls elsewhere in pzopt (AO, god rays, fog, ...) are not timed here; devGlCensus counts
 * their glLinkProgram calls.
 */
public final class ShaderCensus {
   public static final boolean ON = Config.INSTRUMENT;
   private static long programs, hits, units, unitNs, buildNs, linkNs, validateNs, reflectNs, totalNs, own, ownHits, ownNs, lastNs, firstMs;
   private static long allPrograms, allNs, allOwn, allOwnNs, allHits;
   private static final String[] slowName = new String[6];
   private static final long[] slowNs = new long[6];

   private ShaderCensus() {
   }

   public static long now() {
      return ON ? System.nanoTime() : 0L;
   }

   private static void mark() {
      lastNs = System.nanoTime();
      if (firstMs == 0L) {
         firstMs = System.currentTimeMillis();
      }
   }

   private static void slow(String name, long ns) {
      int min = 0;
      for (int i = 1; i < slowNs.length; i++) {
         if (slowNs[i] < slowNs[min]) {
            min = i;
         }
      }
      if (ns > slowNs[min]) {
         slowNs[min] = ns;
         slowName[min] = name;
      }
   }

   /** ShaderUnit.compile: one unit's glCompileShader and its log query (or its hand-over to the program cache). */
   public static void unit(String file, long t0) {
      if (ON) {
         units++;
         unitNs += System.nanoTime() - t0;
      }
   }

   /** ShaderProgram.compile: t0 start, t1 units compiled / cache answered, t2 linked, t3 validated (and stored). */
   public static void program(String name, boolean hit, long t0, long t1, long t2, long t3) {
      if (!ON) {
         return;
      }
      long t4 = System.nanoTime();
      programs++;
      if (hit) {
         hits++;
      }
      buildNs += t1 - t0;
      linkNs += t2 - t1;
      validateNs += t3 - t2;
      reflectNs += t4 - t3;
      totalNs += t4 - t0;
      slow(name, t4 - t0);
      mark();
   }

   /** pzopt.Shaders.program. */
   public static void own(String name, boolean hit, long t0) {
      if (!ON) {
         return;
      }
      long dt = System.nanoTime() - t0;
      own++;
      if (hit) {
         ownHits++;
      }
      ownNs += dt;
      slow(name, dt);
      mark();
   }

   /** Render thread, once a frame. */
   public static void frame() {
      if (!ON || lastNs == 0L || System.nanoTime() - lastNs < 2_000_000_000L) {
         return;
      }
      allPrograms += programs;
      allNs += totalNs;
      allOwn += own;
      allOwnNs += ownNs;
      allHits += hits + ownHits;
      StringBuilder sb = new StringBuilder(512);
      sb.append(String.format(java.util.Locale.ROOT,
         "shader census: burst from epoch_ms=%d to %d: game programs %d (cache hits %d, units %d) %.1f ms = units+cache %.1f (compile calls %.1f) + link %.1f + validate/store %.1f + uniforms %.1f; pzopt programs %d (hits %d) %.1f ms | since launch: game %d %.1f ms, pzopt %d %.1f ms, hits %d | slowest:",
         firstMs, System.currentTimeMillis() - 2000L, programs, hits, units, totalNs / 1e6, buildNs / 1e6, unitNs / 1e6, linkNs / 1e6, validateNs / 1e6, reflectNs / 1e6, own, ownHits,
         ownNs / 1e6, allPrograms, allNs / 1e6, allOwn, allOwnNs / 1e6, allHits));
      for (int i = 0; i < slowNs.length; i++) {
         if (slowName[i] != null) {
            sb.append(String.format(java.util.Locale.ROOT, " %s=%.1f", slowName[i], slowNs[i] / 1e6));
         }
      }
      sb.append("; ").append(ProgramCache.summary());
      Log.info(sb.toString());
      programs = hits = units = unitNs = buildNs = linkNs = validateNs = reflectNs = totalNs = own = ownHits = ownNs = lastNs = firstMs = 0L;
      java.util.Arrays.fill(slowNs, 0L);
      java.util.Arrays.fill(slowName, null);
   }
}
