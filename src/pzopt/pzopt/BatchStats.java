package pzopt;

/**
 * The call sites of {@link FrameBatch} and what each costs the game thread (gtw-fanout, 2026-12-04).
 *
 * <p>A site is the class of the {@link FrameBatch.Runner} handed over: every lambda or method reference is its own class,
 * so each dispatch expression in the code is one site without touching its owner. The site's name is the first two stack
 * frames outside the pool, taken once when the class is first seen.
 *
 * <p>{@code devBatchStats}: per site over the route window, batches and tasks (with a size histogram), the game thread's
 * time inside the pool (the wake, its own tasks, the wait after them; at the join for an asynchronous batch), the wall
 * time from dispatch to the last task, the workers' busy time, and when the first and the last worker arrived after the
 * wake; plus the batch sequence of sampled route frames (offset from the frame start, so the gaps between batches show).
 * Written to {@code pzopt-batches.out} at the route end. The per-frame totals are also columns of {@code pzopt-gtab.out}
 * whenever a devGtAlternate alternation runs ({@code fb_*}).
 *
 * <p>{@code batchInline}: the site keeps an estimate of the game thread's cost per task (its own tasks of earlier batches,
 * or its inline runs), from which {@link Site#inlineNow} decides whether the next batch runs inline.
 */
public final class BatchStats {
   private BatchStats() {
   }

   public static final boolean ON = Config.DEV_BATCH_STATS;
   /** FrameBatch looks the call site up (the instrument or the inline threshold needs it); batchInline is live (GtwLive). */
   public static boolean track() {
      return ON || Config.BATCH_INLINE;
   }

   /**
    * batchInline changed while the game runs (GtwLive, game thread: every site field is the game thread's). Every site forgets
    * its estimates, so a batchInline switched on starts as on a fresh launch (each site fans out until it has measured both its
    * serial and its fanned-out cost) and nothing measured in an earlier on-period decides; off, FrameBatch no longer asks.
    */
   static void inlineChanged() {
      for (Site s : SITES) {
         s.estNs = -1.0;
         s.parNs = -1.0;
         s.sinceProbe = 0;
      }
   }
   /** The per-frame fb_* columns are kept (pzopt-gtab.out rows are written). */
   public static final boolean COLS = ON || GtAb.TIMING;

   public static final int RUN = 0, ASYNC = 1, STREAM = 2, BACKGROUND = 3, WITHIN = 4;
   private static final String[] KIND = {"run", "async", "stream", "bg", "within"};
   private static final int LAT_BUCKETS = 400; // 1 us buckets, the last one is "400 us or more"

   /** The owners whose asynchronous batches are plain fork-joins (their waits go through join / helpOne / isPending). */
   private static final String[] ASYNC_INLINE_OWNERS = {"ActionEval", "AnimBatch", "AnimParallel", "SeparateBatch", "RenderPrep", "PlayerLosBatch", "UpdateBatch"};

   private static final java.util.List<Site> SITES = new java.util.concurrent.CopyOnWriteArrayList<>();
   private static final StackWalker WALKER = StackWalker.getInstance();

   private static final ClassValue<Site> BY_CLASS = new ClassValue<>() {
      @Override
      protected Site computeValue(Class<?> type) {
         String[] c = caller();
         Site s = new Site(SITES.size(), c[0], c[1]);
         SITES.add(s);
         return s;
      }
   };

   /** The owner's simple class name and "Owner.method:line<Caller.method:line" of the dispatch (first two frames outside the pool). */
   private static String[] caller() {
      return WALKER.walk(st -> {
         StringBuilder sb = new StringBuilder();
         String owner = null;
         int k = 0;
         for (java.util.Iterator<StackWalker.StackFrame> it = st.iterator(); it.hasNext() && k < 2; ) {
            StackWalker.StackFrame f = it.next();
            String c = f.getClassName();
            if (c.startsWith("java.") || c.equals("pzopt.FrameBatch") || c.startsWith("pzopt.FrameBatch$") || c.equals("pzopt.BatchStats") || c.startsWith("pzopt.BatchStats$")) {
               continue;
            }
            String simple = c.substring(c.lastIndexOf('.') + 1);
            if (k == 0) {
               owner = simple;
            } else {
               sb.append('<');
            }
            sb.append(simple).append('.').append(f.getMethodName()).append(':').append(f.getLineNumber());
            k++;
         }
         return new String[] {owner == null ? "?" : owner, sb.toString()};
      });
   }

   /** The site of a runner, created on first sight (game thread). */
   static Site site(FrameBatch.Runner r, int kind) {
      Site s = BY_CLASS.get(r.getClass());
      s.kind = kind;
      return s;
   }

   /** One call site. Game thread only (every dispatch and join is). */
   public static final class Site {
      final int id;
      final String owner, name;
      final boolean asyncInlineOk;
      int kind = -1;
      long batches, inlined, tasks, maxTasks, gtTasks, workerTasks, frames;
      int lastFrame = -1;
      long notifyNs, gtNs, waitNs, wallNs, busyNs, inlineNs, helpNs, lateNs;
      long arrivedSum, firstN, firstSum, lastSum;
      final long[] sizeHist = new long[16];
      final long[] firstHist = new long[LAT_BUCKETS + 1];
      final long[] lastHist = new long[LAT_BUCKETS + 1];
      double estNs = -1.0; // batchInline: the game thread's ns per task of this site (moving average), -1 before the first sample
      double parNs = -1.0; // batchInline: the game thread's ns per batch when the batch fans out (wake + help + own tasks + wait; moving average)
      int sinceProbe; // batchInline: inlined batches since the last parallel one (every 32nd fans out to refresh parNs)

      Site(int id, String owner, String name) {
         this.id = id;
         this.owner = owner;
         this.name = name;
         boolean ok = false;
         for (String o : ASYNC_INLINE_OWNERS) {
            ok |= o.equals(owner);
         }
         this.asyncInlineOk = ok;
      }

      /** batchInline: does a batch of {@code n} tasks run inline (game thread alone, index order)? */
      boolean inlineNow(int n, boolean async) {
         if (async && (!Config.BATCH_INLINE_ASYNC || !this.asyncInlineOk)) {
            return false;
         }
         if (Config.BATCH_INLINE_TASKS > 0 && n <= Config.BATCH_INLINE_TASKS) {
            return true;
         }
         if (this.estNs < 0.0 || this.parNs < 0.0) {
            return false; // nothing measured yet: fan out
         }
         double serial = this.estNs * n;
         if (serial > Config.BATCH_INLINE_US * 1000.0 || serial >= this.parNs) {
            return false; // too much work to take onto the game thread, or fanning out costs the game thread less
         }
         if (++this.sinceProbe >= 32) {
            this.sinceProbe = 0;
            return false; // a parallel batch now and then keeps parNs current
         }
         return true;
      }

      void sampleParallel(long ns) {
         this.parNs = this.parNs < 0.0 ? ns : this.parNs + (ns - this.parNs) * 0.125;
      }

      void sample(long ns, int count) {
         if (count <= 0) {
            return;
         }
         double v = (double)ns / count;
         this.estNs = this.estNs < 0.0 ? v : this.estNs + (v - this.estNs) * 0.125;
      }

      void count(int n) {
         this.batches++;
         this.tasks += n;
         this.maxTasks = Math.max(this.maxTasks, n);
         this.sizeHist[Math.min(15, 31 - Integer.numberOfLeadingZeros(Math.max(1, n)))]++;
         if (this.lastFrame != frame) {
            this.lastFrame = frame;
            this.frames++;
         }
      }
   }

   // ---- per frame (game thread) ----
   private static int frame;
   private static boolean routeOn;
   private static long routeFrames, routeStartNs;
   private static int samplesLeft;
   private static boolean sampling;
   private static long frameStartNs;
   private static final StringBuilder SEQ = new StringBuilder(1 << 14);

   public static final String HEADER = " fb_n fb_tasks fb_gt fb_wait fb_notify fb_inline_n fb_inline fb_help fb_first";
   private static final long[] COL = new long[9];
   private static final int C_N = 0, C_TASKS = 1, C_GT = 2, C_WAIT = 3, C_NOTIFY = 4, C_INLINE_N = 5, C_INLINE = 6, C_HELP = 7, C_FIRST = 8;

   /** Pacing.stepStart: a frame begins. */
   public static void frame() {
      if (!track() && !COLS) {
         return;
      }
      frame++;
      frameStartNs = System.nanoTime();
      if (routeOn) {
         routeFrames++;
      }
      sampling = false;
      int every = Math.max(1, Config.DEV_BATCH_STATS_EVERY);
      if (ON && routeOn && samplesLeft > 0 && routeFrames % every == every / 2) {
         samplesLeft--;
         sampling = true;
         SEQ.append("frame ").append(routeFrames).append('\n');
      }
   }

   /** GtAb.frame: this frame's columns, then reset. */
   static void append(StringBuilder sb) {
      for (long v : COL) {
         sb.append(' ').append(v);
      }
      java.util.Arrays.fill(COL, 0L);
   }

   /** Harness: the route starts; the counters restart. */
   public static void routeStart() {
      if (!ON) {
         return;
      }
      for (Site s : SITES) {
         s.batches = s.inlined = s.tasks = s.maxTasks = s.gtTasks = s.workerTasks = s.frames = 0L;
         s.notifyNs = s.gtNs = s.waitNs = s.wallNs = s.busyNs = s.inlineNs = s.helpNs = s.lateNs = 0L;
         s.arrivedSum = s.firstN = s.firstSum = s.lastSum = 0L;
         java.util.Arrays.fill(s.sizeHist, 0L);
         java.util.Arrays.fill(s.firstHist, 0L);
         java.util.Arrays.fill(s.lastHist, 0L);
         s.lastFrame = -1;
      }
      routeOn = true;
      routeFrames = 0L;
      routeStartNs = System.nanoTime();
      samplesLeft = Config.DEV_BATCH_STATS_FRAMES;
      SEQ.setLength(0);
   }

   private static void us(StringBuilder sb, long ns) {
      sb.append(ns / 1000L).append('.').append(ns % 1000L / 100L);
   }

   // ---- events from FrameBatch (game thread) ----

   /** A batch ran inline: n tasks in ns. */
   static void inlineDone(Site s, int n, long t0, long ns) {
      s.sample(ns, n);
      COL[C_INLINE_N]++;
      COL[C_INLINE] += ns;
      COL[C_GT] += ns;
      COL[C_N]++;
      COL[C_TASKS] += n;
      if (!ON) {
         return;
      }
      s.count(n);
      s.inlined++;
      s.inlineNs += ns;
      s.gtTasks += n;
      s.gtNs += ns;
      if (sampling) {
         SEQ.append("  +");
         us(SEQ, t0 - frameStartNs);
         SEQ.append(" s").append(s.id).append(' ').append(KIND[Math.max(0, s.kind)]).append(" n=").append(n).append(" INLINE gt=");
         us(SEQ, ns);
         SEQ.append('\n');
      }
   }

   /** An asynchronous batch was started (its wake took tN - t0 on this thread). */
   static void started(Site s, int n, long t0, long tN) {
      boolean stream = s.kind == STREAM; // a stream's task count is known at its join
      COL[C_NOTIFY] += tN - t0;
      COL[C_GT] += tN - t0;
      if (!stream) {
         COL[C_N]++;
         COL[C_TASKS] += n;
      }
      if (!ON) {
         return;
      }
      if (!stream) {
         s.count(n);
      }
      s.notifyNs += tN - t0;
      if (sampling) {
         SEQ.append("  +");
         us(SEQ, t0 - frameStartNs);
         SEQ.append(" s").append(s.id).append(' ').append(KIND[Math.max(0, s.kind)]).append(" n=").append(n).append(" start\n");
      }
   }

   /** An asynchronous batch left for its join (batchInline): counted, nobody woken. */
   static void deferred(Site s, int n, long t0) {
      COL[C_N]++;
      COL[C_TASKS] += n;
      COL[C_INLINE_N]++;
      if (!ON) {
         return;
      }
      s.count(n);
      s.inlined++;
      if (sampling) {
         SEQ.append("  +");
         us(SEQ, t0 - frameStartNs);
         SEQ.append(" s").append(s.id).append(' ').append(KIND[Math.max(0, s.kind)]).append(" n=").append(n).append(" DEFERRED\n");
      }
   }

   /** The game thread ran one task of the pending batch in helpOne (ns). */
   static void helped(Site s, long ns) {
      s.sample(ns, 1); // batchInline: a helped task is the game thread's cost of one task too
      COL[C_HELP] += ns;
      COL[C_GT] += ns;
      if (ON) {
         s.helpNs += ns;
         s.gtNs += ns;
         s.gtTasks++;
      }
   }

   /**
    * A batch finished on the game thread: a synchronous run (t0 dispatch, tN wake done, t1 own tasks done, t2 every task
    * done) or the join of an asynchronous one (t0 / tN its dispatch, j0 the join's start, t1 own tasks done, t2 done).
    */
   static void done(Site s, int n, boolean sync, boolean deferred, long t0, long tN, long j0, long t1, long t2, int gtTasks, long helpNs, long[] arrive, long[] lastEnd, int[] wtasks) {
      long notify = sync ? tN - t0 : 0L;
      long own = t1 - (sync ? tN : j0);
      long wait = t2 - t1;
      s.sample(own, gtTasks); // batchInline: the game thread's ns per task (its own share, or the whole of a deferred batch)
      if (!deferred) {
         s.sampleParallel((tN - t0) + helpNs + own + wait); // batchInline: what fanning this batch out cost the game thread
      }
      if (deferred) {
         COL[C_INLINE] += own;
      }
      COL[C_GT] += notify + own + wait;
      COL[C_WAIT] += wait;
      boolean counted = sync || s.kind == STREAM;
      if (sync) {
         COL[C_NOTIFY] += notify;
      }
      if (counted) {
         COL[C_N]++;
         COL[C_TASKS] += n;
      }
      if (!ON) {
         return;
      }
      if (counted) {
         s.count(n);
      }
      if (sync) {
         s.notifyNs += notify;
      }
      s.gtNs += notify + own;
      s.waitNs += wait;
      s.gtTasks += gtTasks;
      long end = t1;
      long first = Long.MAX_VALUE, last = 0L;
      int arrived = 0;
      if (arrive != null) {
         for (int k = 0; k < arrive.length; k++) {
            long e = lastEnd[k];
            if (e != 0L) {
               end = Math.max(end, e);
               s.busyNs += e - arrive[k];
               s.workerTasks += wtasks[k];
            }
         }
         for (long a : arrive) {
            if (a != 0L && a <= end) {
               arrived++;
               first = Math.min(first, a);
               last = Math.max(last, a);
            }
         }
      }
      s.wallNs += end - t0;
      s.lateNs += Math.max(0L, t2 - end); // the join returned this long after the last task ended
      s.arrivedSum += arrived;
      if (arrived > 0) {
         long f = first - t0, l = last - t0;
         s.firstN++;
         s.firstSum += f;
         s.lastSum += l;
         s.firstHist[(int)Math.min(LAT_BUCKETS, Math.max(0L, f / 1000L))]++;
         s.lastHist[(int)Math.min(LAT_BUCKETS, Math.max(0L, l / 1000L))]++;
         COL[C_FIRST] += f;
      }
      if (sampling) {
         SEQ.append("  +");
         us(SEQ, (sync ? t0 : j0) - frameStartNs);
         SEQ.append(" s").append(s.id).append(' ').append(sync ? KIND[Math.max(0, s.kind)] : "join").append(" n=").append(n);
         if (sync) {
            SEQ.append(" wake=");
            us(SEQ, notify);
         }
         SEQ.append(" gt=");
         us(SEQ, own);
         SEQ.append(" gtTasks=").append(gtTasks).append(" wait=");
         us(SEQ, wait);
         SEQ.append(" wall=");
         us(SEQ, end - t0);
         SEQ.append(" late=");
         us(SEQ, Math.max(0L, t2 - end));
         SEQ.append(" arrived=").append(arrived);
         if (arrived > 0) {
            SEQ.append(" first=");
            us(SEQ, first - t0);
            SEQ.append(" last=");
            us(SEQ, last - t0);
         }
         SEQ.append('\n');
      }
   }

   private static double pct(long[] hist, double p) {
      long total = 0L;
      for (long v : hist) {
         total += v;
      }
      if (total == 0L) {
         return -1.0;
      }
      long want = (long)Math.ceil(total * p);
      long acc = 0L;
      for (int i = 0; i < hist.length; i++) {
         acc += hist[i];
         if (acc >= want) {
            return i;
         }
      }
      return hist.length - 1;
   }

   /** Harness, at the route end: pzopt-batches.out in {@code dir}. */
   public static void write(java.io.File dir) {
      if (!ON || !routeOn) {
         return;
      }
      double fr = Math.max(1L, routeFrames);
      double secs = (System.nanoTime() - routeStartNs) / 1e9;
      StringBuilder sb = new StringBuilder(1 << 15);
      sb.append("# pzopt.BatchStats (devBatchStats): FrameBatch call sites over the route window, ").append(routeFrames).append(" frames in ")
         .append(String.format("%.1f", secs)).append(" s, frameThreads ").append(FrameBatch.THREADS).append(", batchInline ").append(Config.BATCH_INLINE)
         .append(" (").append(Config.BATCH_INLINE_US).append(" us / ").append(Config.BATCH_INLINE_TASKS).append(" tasks)\n");
      sb.append("# per frame: b/f batches, inl/f of them inline or deferred, t/b tasks a batch (max), gt us/f = the game thread inside the pool (wake + own tasks + help),"
         + " wait us/f after its own tasks (late us/f of it after the last task had ended), wake us/f (the notify), wall us/b dispatch to last task, busy us/f summed worker busy time, gt% of tasks on the game thread,"
         + " first/last p50 p90 us = arrival of the first / last worker after the dispatch (workers that came before the batch ended), arr = workers that came a batch,"
         + " est = the game thread's ns per task, sizes = batches by log2 task count (1,2-3,4-7,...)\n");
      sb.append(String.format("%-4s %-6s %7s %6s %11s %8s %8s %7s %8s %8s %8s %5s %13s %13s %5s %7s  %s%n", "id", "kind", "b/f", "inl/f", "t/b(max)", "gt", "wait", "late", "wake", "wall/b",
         "busy", "gt%", "first p50/90", "last p50/90", "arr", "est", "site / sizes"));
      java.util.List<Site> sites = new java.util.ArrayList<>(SITES);
      sites.sort((a, b) -> Long.compare(b.gtNs + b.waitNs + b.notifyNs, a.gtNs + a.waitNs + a.notifyNs));
      long totGt = 0L, totWait = 0L, totWake = 0L, totB = 0L, totBusy = 0L, totLate = 0L;
      for (Site s : sites) {
         if (s.batches == 0L) {
            continue;
         }
         totGt += s.gtNs;
         totWait += s.waitNs;
         totWake += s.notifyNs;
         totB += s.batches;
         totBusy += s.busyNs;
         totLate += s.lateNs;
         double nb = s.batches;
         double parallel = Math.max(1L, s.batches - s.inlined);
         StringBuilder sizes = new StringBuilder();
         for (int i = 0; i < s.sizeHist.length; i++) {
            if (s.sizeHist[i] != 0L) {
               sizes.append(' ').append(1 << i).append(':').append(s.sizeHist[i]);
            }
         }
         sb.append(String.format("%-4s %-6s %7.2f %6.2f %11s %8.1f %8.1f %7.1f %8.1f %8.1f %8.1f %5.1f %13s %13s %5.2f %7.0f  %s |%s%n", "s" + s.id, KIND[Math.max(0, s.kind)], nb / fr,
            s.inlined / fr, String.format("%.1f(%d)", s.tasks / nb, s.maxTasks), s.gtNs / fr / 1000.0, s.waitNs / fr / 1000.0, s.lateNs / fr / 1000.0, s.notifyNs / fr / 1000.0,
            s.wallNs / parallel / 1000.0, s.busyNs / fr / 1000.0, s.tasks == 0L ? 0.0 : 100.0 * s.gtTasks / s.tasks,
            String.format("%.0f/%.0f", pct(s.firstHist, 0.5), pct(s.firstHist, 0.9)), String.format("%.0f/%.0f", pct(s.lastHist, 0.5), pct(s.lastHist, 0.9)),
            s.arrivedSum / parallel, s.estNs, s.name, sizes));
      }
      sb.append(String.format("total: %.2f batches a frame, game thread in the pool %.1f us a frame (of which wake %.1f), waiting after its own tasks %.1f us a frame (%.1f after the last task ended), workers busy %.1f us a frame%n",
         totB / fr, totGt / fr / 1000.0, totWake / fr / 1000.0, totWait / fr / 1000.0, totLate / fr / 1000.0, totBusy / fr / 1000.0));
      sb.append("# sampled frames: +offset from the frame start (us), site, kind, tasks; a synchronous batch: wake, own tasks, wait, wall, workers arrived, first / last arrival; async: start, then join\n");
      sb.append(SEQ);
      try (java.io.FileWriter w = new java.io.FileWriter(new java.io.File(dir, "pzopt-batches.out"))) {
         w.write(sb.toString());
      } catch (java.io.IOException e) {
         Log.warn("batch stats: " + e);
      }
   }
}
