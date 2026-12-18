package pzopt;

import java.lang.reflect.Method;
import se.krka.kahlua.j2se.KahluaTableImpl;
import zombie.ui.UIElement;

/**
 * uiVerify (2026-10-14, the UI latency pass): what a UI element's last fresh render read, so a later frame can tell
 * exactly whether rendering it again would draw anything else (a read set validated instead of a timer guessed).
 *
 * <p>While a UI element renders fresh (UiRetained.freshBegin / childBegin to freshEnd, game thread only) every Lua table
 * the render reads (KahluaTableImpl rawget / iterator / len) and every Lua -> Java call it makes (MethodCaller.call: the
 * method, its receiver, its arguments, its result) is logged. A child element rendered or replayed inside the render
 * adds its own log, so a top-level element's log covers everything its recorded commands came from. Validation re-checks
 * the log: every table still has the write count it had at the end of the render (KahluaTableImpl.pzoptWrites counts
 * value-changing writes), the class tables are unchanged (pzoptMetaVersion), and every getter called (get / is / has /
 * ... with a result) returns the same value when called again with the same receiver and arguments, in order (so an
 * argument that came from an earlier call is unchanged too). The calls a render makes again on every stock UI frame are
 * the same reads made here once, without the drawing.
 *
 * <p>The mouse is a getter like any other (getMouseX / getMouseY): a log whose only differing calls read the mouse
 * position reports MOUSE, and the caller decides whether that pointer movement matters to the element (over it, held
 * button, capture, follows the pointer). A render that calls anything else with a result (a random number, a remove, a
 * constructor whose object it keeps), a void Java call that passes a game object (it may read that object's state
 * inside), or throws is OPAQUE: its element keeps uiRetained's timer rules. Tables created during the render are its
 * own locals and not tracked; a tracked table the render itself changes after reading it marks the log mutating (an
 * element animating itself: it keeps the back-off timer as a backstop).
 */
public final class UiDeps {
   public static final int VALID = 0;
   public static final int MOUSE = 1;
   public static final int INVALID = 2;
   public static final int OPAQUE = 3;

   private static final byte K_PURE = 0;
   private static final byte K_MOUSE = 1;
   private static final byte K_EFFECT = 2; // a void updater the render calls (InventoryItem.updateAge): run again before the reads after it
   private static final byte K_CLOCK = 4; // a clock read (ms since the last UI render, a timestamp): checked at the stock rate
   private static final byte K_SIG = 3;
   private static final byte K_TEXTBOX = 5; // an unfocused Java text box: its text, cursor and state, compared // a Java draw helper that reads a game object inside (DrawItemIcon): those reads, compared

   /** True while some log on this (the game) thread records; the hooks test it first. */
   public static boolean on;
   /** luaJitUiInline: the id of the log reads go to (stack[depth - 1].id), 0 when none (ids start at 1). */
   public static int topId;
   private static Thread thread;
   private static final Log[] stack = new Log[64];
   private static int depth;
   private static int callDepth;
   private static int nextId = 1;
   private static final Object NONE = new Object(); // Log.slast of a slot no key was read from yet
   /** Tables born while a top-level log recorded carry its epoch (KahluaTableImpl.pzoptDepBorn). */
   public static int epoch = 1;

   // statistics for the per-second log line
   static int statValidations;
   static long statValidateNs;
   static int statCalls;
   static int statOpaque;
   static final java.util.HashMap<String, int[]> opaqueWhy = new java.util.HashMap<>();

   private UiDeps() {
   }

   public static final class Log {
      int id;
      Method[] m = new Method[16];
      Object[] self = new Object[16];
      Object[][] args = new Object[16][];
      Object[] res = new Object[16];
      byte[] kind = new byte[16];
      int n;
      KahluaTableImpl[] tables = new KahluaTableImpl[16];
      int[] writes = new int[16];
      long[] chain = new long[16]; // the write counts of its metatable chain (lookups answered by a class)
      Object[][] skeys = new Object[16][];
      Object[][] svals = new Object[16][];
      int[] scount = new int[16];
      /**
       * Per table slot, once it holds INDEX_AT keys (kept, emptied, for the slot's next table): an open-addressing index (position + 1) of its String / Number / Boolean /
       * Character keys, the ones safeEquals compares by equals (hashCode agrees with it), so addKey's dedupe is one probe
       * instead of a scan of every key read so far (a recording render reading a big table was quadratic: 80 % of UiDeps'
       * time, 12 % of the Lua time on the 54-mod list). Other keys keep the scan.
       */
      int[][] sidx = new int[16][];
      /** Per table slot, the key addKey saw last (2026-10-26): the same key object read again is already logged. */
      Object[] slast = new Object[16];
      int nt;
      Log[] subs = new Log[4];
      int ns;
      long meta;
      boolean recorded;
      boolean opaque;
      String why;
      boolean mutating;
      boolean mouse;
      boolean selfPositioned;
      UIElement owner;
      long validFrame = -1;
      boolean validFull;
      int validResult;
      /** the first entry that differed in the last validation: "Class.method" (a table: "table") */
      String mismatch;
      Log mismatchLog;
      Object mismatchA;
      Object mismatchB;
      boolean mismatchNoisy; // the entry that differed was a learned-noisy one (checked because the element was due)
      // learned noise (kept across recordings): entries whose change did not change the output last time; checked only
      // when the element is due at the stock rate (UiDeps.skipNoisy false)
      Object[] noiseA = new Object[4];
      Object[] noiseB = new Object[4];
      int nNoise;

      boolean noisy(Object a, Object b) {
         for (int i = 0; i < nNoise; i++) {
            if (noiseA[i] == a && safeEquals(noiseB[i], b)) { // never Objects.equals: a game list's equals throws (PZArrayList)
               return true;
            }
         }
         return false;
      }

      void addNoise(Object a, Object b) {
         if (noisy(a, b) || nNoise >= 16) {
            return;
         }
         if (nNoise == noiseA.length) {
            noiseA = java.util.Arrays.copyOf(noiseA, nNoise * 2);
            noiseB = java.util.Arrays.copyOf(noiseB, nNoise * 2);
         }
         noiseA[nNoise] = a;
         noiseB[nNoise] = b;
         nNoise++;
      }

      public int noiseCount() {
         return nNoise;
      }
      long validNs;
      // an element that is a top-level element and some panel's child too (a mod adds it to UIManager and to a parent):
      // UIManager's fresh render and its own UIElement.render both begin its log; the inner begin / end pair is ignored
      // (counted here) instead of nesting the log in itself, which made validate recurse until the stack overflowed
      int reentry;
      boolean validating; // validate is inside this log's check: a log reached again through its subs is a cycle
      // a validation of this log threw (kept across recordings): its element keeps uiRetained's timer rules from then on
      boolean validateThrew;

      void reset(int id, UIElement owner) {
         this.id = id;
         this.owner = owner;
         for (int i = 0; i < n; i++) {
            self[i] = null;
            args[i] = null;
            res[i] = null;
         }
         for (int i = 0; i < nt; i++) {
            tables[i] = null;
            java.util.Arrays.fill(skeys[i], 0, scount[i], null);
            java.util.Arrays.fill(svals[i], 0, scount[i], null);
            scount[i] = 0;
         }
         for (int i = 0; i < ns; i++) {
            subs[i] = null;
         }
         n = 0;
         nt = 0;
         ns = 0;
         recorded = false;
         opaque = false;
         why = null;
         mutating = false;
         mouse = false;
         selfPositioned = false;
         validFrame = -1;
      }

      /** reset() keeps the learned noise and the last mismatch (learnNoise reads it after the new render). */
      public boolean verifiable() {
         return recorded && !opaque;
      }

      public boolean readsMouse() {
         return mouse;
      }

      public boolean mutating() {
         return mutating;
      }

      public boolean selfPositioned() {
         return selfPositioned;
      }

      public String why() {
         return why;
      }

      public int size() {
         if (validating) {
            return 0; // a cycle through the subs (validate's guard flag doubles as the walk's)
         }
         int s = n;
         for (int i = 0; i < nt; i++) {
            s += scount[i];
         }
         validating = true;
         try {
            for (int i = 0; i < ns; i++) {
               s += subs[i].size();
            }
         } finally {
            validating = false;
         }
         return s;
      }

      void addCall(Method method, Object self, Object[] params, Object result, byte k) {
         if (n == m.length) {
            int cap = n * 2;
            m = java.util.Arrays.copyOf(m, cap);
            this.self = java.util.Arrays.copyOf(this.self, cap);
            args = java.util.Arrays.copyOf(args, cap);
            res = java.util.Arrays.copyOf(res, cap);
            kind = java.util.Arrays.copyOf(kind, cap);
         }
         m[n] = method;
         this.self[n] = self;
         args[n] = params == null || params.length == 0 ? NO_ARGS : params.clone();
         res[n] = result;
         kind[n] = k;
         n++;
      }

      // loops=L12: what a validation looks at, made once when the recording ends. ck[0, nck): the calls without the ones that
      // repeat an earlier call (same method, receiver, arguments and recorded answer, no K_EFFECT update in between: asking
      // again gives the same answer again); ckLight[0, nLight): the only kinds a check without getters reads; op: the getters
      // called directly instead of through Method.invoke
      int[] ck = new int[16];
      int nck;
      int[] ckLight = new int[4];
      int nLight;
      byte[] op = new byte[16];
      private int[] dup;

      void plan() {
         int cnt = n;
         if (ck.length < cnt) {
            ck = new int[m.length];
            op = new byte[m.length];
         }
         nck = 0;
         nLight = 0;
         int size = Math.max(16, Integer.highestOneBit(Math.max(cnt, 1)) << 2);
         int[] h = dup;
         if (h == null || h.length < size) {
            h = dup = new int[size];
         } else {
            java.util.Arrays.fill(h, 0);
         }
         int mask = h.length - 1;
         int since = 0; // the first entry after the last update call
         for (int i = 0; i < cnt; i++) {
            byte k = kind[i];
            if (k == K_MOUSE || k == K_TEXTBOX) {
               if (nLight == ckLight.length) {
                  ckLight = java.util.Arrays.copyOf(ckLight, nLight * 2);
               }
               ckLight[nLight++] = i;
            }
            if (k == K_EFFECT) {
               since = i + 1;
            } else if (k == K_PURE) {
               op[i] = opOf(m[i]);
               int x = mix(System.identityHashCode(m[i]) * 31 + System.identityHashCode(self[i])) & mask;
               boolean repeated = false;
               for (int e; (e = h[x]) != 0; x = (x + 1) & mask) {
                  int j = e - 1;
                  if (j >= since && m[j] == m[i] && self[j] == self[i] && same(res[j], res[i]) && sameArgs(args[j], args[i])) {
                     repeated = true;
                     break;
                  }
               }
               if (repeated) {
                  continue;
               }
               h[x] = i + 1;
            }
            ck[nck++] = i;
         }
      }

      private static boolean sameArgs(Object[] a, Object[] b) {
         if (a == b) {
            return true;
         }
         if (a.length != b.length) {
            return false;
         }
         for (int i = 0; i < a.length; i++) {
            if (!same(a[i], b[i])) {
               return false;
            }
         }
         return true;
      }

      int addTable(KahluaTableImpl t) {
         if (nt == tables.length) {
            tables = java.util.Arrays.copyOf(tables, nt * 2);
            writes = java.util.Arrays.copyOf(writes, nt * 2);
            chain = java.util.Arrays.copyOf(chain, nt * 2);
            skeys = java.util.Arrays.copyOf(skeys, nt * 2);
            svals = java.util.Arrays.copyOf(svals, nt * 2);
            scount = java.util.Arrays.copyOf(scount, nt * 2);
            sidx = java.util.Arrays.copyOf(sidx, nt * 2);
            slast = java.util.Arrays.copyOf(slast, nt * 2);
         }
         if (skeys[nt] == null) {
            skeys[nt] = new Object[8];
            svals[nt] = new Object[8];
         }
         scount[nt] = 0;
         slast[nt] = NONE;
         if (sidx[nt] != null) {
            java.util.Arrays.fill(sidx[nt], 0); // kept from an earlier recording: an empty index of the same size
         }
         tables[nt] = t;
         return nt++;
      }

      /** One field the render read (ITER: it walked the table, LEN: its length), deduplicated per table. */
      void addKey(int slot, Object key, Object value) {
         if (slast[slot] == key) {
            return; // the same key object as the last read of this table: logged then (found or added)
         }
         slast[slot] = key;
         Object[] k = skeys[slot];
         int c = scount[slot];
         int[] h = sidx[slot];
         boolean plain = plainKey(key);
         if (h != null && plain) {
            // every key equal to a plain one is plain and of its class (safeEquals is its equals), so all are in the index
            int mask = h.length - 1;
            for (int i = mix(key.hashCode()) & mask, p; (p = h[i]) != 0; i = (i + 1) & mask) {
               if (safeEquals(key, k[p - 1])) {
                  return;
               }
            }
         } else {
            for (int i = 0; i < c; i++) {
               if (safeEquals(key, k[i])) {
                  return; // the first value read is what the render saw first; later reads of a key it set itself follow from it
               }
            }
         }
         if (c == k.length) {
            skeys[slot] = k = java.util.Arrays.copyOf(k, c * 2);
            svals[slot] = java.util.Arrays.copyOf(svals[slot], c * 2);
         }
         k[c] = key;
         svals[slot][c] = value;
         scount[slot] = c + 1;
         if (h == null ? c + 1 >= INDEX_AT && KEY_INDEX : 2 * (c + 1) > h.length) {
            sidx[slot] = index(k, c + 1);
         } else if (h != null && plain) {
            insert(h, key, c);
         }
      }

      void addSub(Log l) {
         if (l == this) {
            return; // its own render drawn inside itself: its reads are already its own
         }
         for (int i = 0; i < ns; i++) {
            if (subs[i] == l) {
               return;
            }
         }
         if (ns == subs.length) {
            subs = java.util.Arrays.copyOf(subs, ns * 2);
         }
         subs[ns++] = l;
         absorb(l);
      }

      void absorb(Log l) {
         if (l.opaque && !opaque) {
            opaque = true;
            why = l.why;
         }
         mouse |= l.mouse;
         mutating |= l.mutating;
      }

      void markOpaque(String reason) {
         if (!opaque) {
            opaque = true;
            why = reason;
         }
      }
   }

   private static final Object[] NO_ARGS = new Object[0];

   /** Log.addKey: a table slot's keys get a hash index from this many on. */
   static final int INDEX_AT = 4;
   static final boolean KEY_INDEX = Config.UI_DEPS_KEY_INDEX;

   /** The keys safeEquals compares by their own equals (the index's hashCode agrees with it). */
   static boolean plainKey(Object key) {
      return key instanceof String || key instanceof Number || key instanceof Boolean || key instanceof Character;
   }

   static int mix(int h) {
      return h ^ (h >>> 16);
   }

   /** An index of the plain keys among the first c (at most a quarter full). */
   static int[] index(Object[] keys, int c) {
      int[] h = new int[Integer.highestOneBit(Math.max(c, 8) * 4 - 1) << 1];
      for (int i = 0; i < c; i++) {
         if (plainKey(keys[i])) {
            insert(h, keys[i], i);
         }
      }
      return h;
   }

   static void insert(int[] h, Object key, int pos) {
      int mask = h.length - 1;
      int i = mix(key.hashCode()) & mask;
      while (h[i] != 0) {
         i = (i + 1) & mask;
      }
      h[i] = pos + 1;
   }

   /** Validation skips the learned-noisy entries (the caller sets it per element: false when it is due at the stock rate). */
   public static boolean skipNoisy;
   /** Validation checks tables and pointer reads only (the caller re-invokes an element's getters at a cost-scaled period). */
   public static boolean skipGetters;

   /**
    * The fresh render that a validation mismatch caused drew exactly what was recorded: that entry's change was noise for
    * this element (a game-time getter read by a clock that shows minutes); from now on it is checked at the stock rate.
    */
   public static void learnNoise(Log top) {
      Log l = top.mismatchLog;
      if (l != null && (top.validResult == INVALID || top.validResult == MOUSE) && (top.mismatchA instanceof Method
         || top.mismatchA instanceof KahluaTableImpl && top.mismatchB != ITER)) {
         l.addNoise(top.mismatchA, top.mismatchB); // getters and pointer reads only: a table holds many fields, one noisy field must not hide the others
      }
   }

   /** The render a noisy entry's change caused drew something else: that entry matters after all, check it every frame. */
   public static void unlearnNoise(Log top) {
      Log l = top.mismatchLog;
      if (l != null && top.mismatchNoisy) {
         for (int i = 0; i < l.nNoise; i++) {
            if (l.noiseA[i] == top.mismatchA && safeEquals(l.noiseB[i], top.mismatchB)) { // the entry noisy() matched
               l.nNoise--;
               l.noiseA[i] = l.noiseA[l.nNoise];
               l.noiseB[i] = l.noiseB[l.nNoise];
               l.noiseA[l.nNoise] = null;
               l.noiseB[l.nNoise] = null;
               break;
            }
         }
      }
   }

   /** A fresh render of the element owning log starts (UiRetained.freshBegin / childBegin). */
   public static void begin(Log log, UIElement owner) {
      Thread t = Thread.currentThread();
      if (depth == 0) {
         thread = t;
         epoch++;
      } else if (t != thread) {
         return;
      }
      for (int i = 0; i < depth; i++) {
         if (stack[i] == log) {
            log.reentry++; // already recording (a top-level element that is also a child): its reads stay where they go
            return;
         }
      }
      if (depth == stack.length) {
         log.reset(nextId++, owner);
         log.markOpaque("depth");
         return;
      }
      log.reset(nextId++, owner);
      if (log.validateThrew) {
         log.markOpaque("validate threw"); // its read set cannot be checked safely: stock rate (timer rules)
      }
      if (owner instanceof zombie.ui.UITextBox2 tb && !tb.isFocused()) {
         // a text box nobody types into draws its text, cursor and frame: those, compared (a focused one blinks: opaque)
         log.addCall(null, tb, null, textBoxSig(tb), K_TEXTBOX);
      } else if (owner != null && owner.getClass() != UIElement.class) {
         // a Java element (Clock, MoodlesUI, a focused text box, the map): its render reads Java state directly, no read set sees it
         log.markOpaque("java " + owner.getClass().getSimpleName());
      }
      stack[depth++] = log;
      topId = log.id;
      on = true;
   }

   /** The render that begin started ended (UiRetained.freshEnd); its table write counts are taken now. */
   public static void end(Log log) {
      if (log.reentry > 0) {
         log.reentry--; // the end of a begin that found the log already recording
         return;
      }
      if (depth == 0 || stack[depth - 1] != log) {
         return; // begin was refused (another thread, too deep) or the stack was reset after an exception
      }
      depth--;
      stack[depth] = null;
      topId = depth > 0 ? stack[depth - 1].id : 0;
      for (int i = 0; i < log.nt; i++) {
         log.writes[i] = log.tables[i].pzoptWrites;
         log.chain[i] = chainWrites(log.tables[i]);
      }
      log.meta = KahluaTableImpl.pzoptMetaVersion;
      log.recorded = true;
      if (LoopAb.L12) {
         log.plan();
      }
      statCalls += log.n;
      if (log.opaque) {
         statOpaque++;
         int[] c = opaqueWhy.get(log.why);
         if (c == null && opaqueWhy.size() < 200) {
            opaqueWhy.put(log.why, c = new int[1]);
         }
         if (c != null) {
            c[0]++;
         }
      }
      if (depth > 0) {
         stack[depth - 1].addSub(log);
      }
      on = depth > 0;
   }

   /** A child element replayed its recorded commands inside the current fresh render: its log becomes part of it. */
   public static void sub(Log log) {
      if (depth > 0 && Thread.currentThread() == thread) {
         if (!log.recorded) {
            stack[depth - 1].markOpaque("unrecorded child");
         } else {
            stack[depth - 1].addSub(log);
         }
      }
   }

   /** After the UI element loop, or after an exception left logs open: nothing records any more. */
   public static void reset() {
      while (depth > 0) {
         Log l = stack[--depth];
         stack[depth] = null;
         l.reentry = 0;
         l.markOpaque("unfinished");
      }
      topId = 0;
      on = false;
      callDepth = 0;
   }

   // ── hooks (KahluaTableImpl, MethodCaller) ─────────────────────────────────────────────────────────────────────

   /** The pseudo-keys of a walk over a table (pairs) and of its length (#). */
   public static final Object ITER = new Object();
   public static final Object LEN = new Object();

   /**
    * KahluaTableImpl: the recording render read key and got value (rawget's whole answer, its class chain included; ITER for
    * a walk, LEN for the length). A validation re-reads exactly these fields when the table or its classes changed.
    */
   /**
    * luaJitUiReadMemo: read() from a compiled read site of a constant key. The site remembers the table and the recording it
    * last logged; the same table again in the same recording is already in the log (its key and its first value), so the
    * site skips the log (a loop that reads self.x a hundred times logs it once, without a hundred addKey lookups).
    */
   /** luaJitNilCacheUi: this thread records a render now (reads go to the log topId names). */
   public static boolean recording() {
      return depth > 0 && Thread.currentThread() == thread;
   }

   public static void readSite(KahluaTableImpl t, Object key, Object value, LuaJitIc ic) {
      if (!READ_MEMO) {
         read(t, key, value);
         return;
      }
      if (Thread.currentThread() != thread || t.pzoptDepBorn == epoch || depth == 0) {
         return;
      }
      int id = stack[depth - 1].id;
      if (ic.uiTable == t && ic.uiLog == id) {
         return;
      }
      read(t, key, value);
      ic.uiTable = t;
      ic.uiLog = id;
   }

   static final boolean READ_MEMO = Config.LUA_JIT_UI_READ_MEMO;

   public static void read(KahluaTableImpl t, Object key, Object value) {
      if (LuaEffects.recording) { // lua-stream: a recorded LoadGridsquare handler call (pzopt.LuaEffects)
         LuaEffects.read(t, key, value);
         return;
      }
      if (Thread.currentThread() != thread || t.pzoptDepBorn == epoch || depth == 0) {
         return;
      }
      Log c = stack[depth - 1];
      int slot;
      if (t.pzoptDepMark != c.id) {
         t.pzoptDepMark = c.id;
         slot = c.addTable(t);
         t.pzoptDepSlot = slot;
      } else {
         slot = t.pzoptDepSlot;
      }
      c.addKey(slot, key, value);
   }

   /** The write counts of a table's metatable chain, summed (a class change shows here). */
   static long chainWrites(KahluaTableImpl t) {
      long ver = KahluaTableImpl.pzoptMetaVersion + KahluaTableImpl.pzoptMetaWrites + (KahluaTableImpl.pzoptMtSets << 32); // all only grow: any change of one moves it
      if (t.pzoptChainVer == ver) {
         return t.pzoptChainSum; // no class table changed since it was computed
      }
      boolean wasOn = on;
      on = false; // reading __index is not a read of the render
      try {
         long sum = chainWrites0(t);
         t.pzoptChainSum = sum;
         t.pzoptChainVer = ver;
         return sum;
      } finally {
         on = wasOn;
      }
   }

   private static long chainWrites0(KahluaTableImpl t) {
      long sum = 0L;
      se.krka.kahlua.vm.KahluaTable mt = t.getMetatable();
      for (int i = 0; i < 16 && mt instanceof KahluaTableImpl m; i++) {
         sum += m.pzoptWrites + ((long)i << 40);
         Object idx = m.rawget("__index");
         mt = idx instanceof KahluaTableImpl ix && ix != m ? ix : m.getMetatable();
      }
      return sum;
   }

   /** KahluaTableImpl.rawset: a value-changing write of {@code key} (to {@code value}, null: removed) while recording (lua-stream's order check keeps both). */
   public static void write(KahluaTableImpl t, Object key, Object value) {
      if (LuaEffects.recording) {
         LuaEffects.write(t, key, value);
         return;
      }
      write(t);
   }

   /** KahluaTableImpl: a value-changing write while recording. */
   public static void write(KahluaTableImpl t) {
      if (LuaEffects.recording) {
         LuaEffects.write(t);
         return;
      }
      if (Thread.currentThread() != thread || t.pzoptDepBorn == epoch) {
         return;
      }
      for (int i = 0; i < depth; i++) {
         if (t.pzoptDepMark == stack[i].id) {
            stack[i].mutating = true;
         }
      }
   }

   /** KahluaTableImpl constructor while recording: a table local to the render. */
   public static void created(KahluaTableImpl t) {
      if (LuaEffects.recording) {
         LuaEffects.created(t);
         return;
      }
      if (Thread.currentThread() == thread) {
         t.pzoptDepBorn = epoch;
      }
   }

   /** MethodCaller.call: before invoking; returns the depth to hand back to call / exit, -1 when not recording here. */
   public static int enter() {
      if (LuaEffects.recording) {
         return LuaEffects.enter();
      }
      if (Thread.currentThread() != thread) {
         return -1;
      }
      return callDepth++;
   }

   public static void exit(int d) {
      if (LuaEffects.recording) {
         LuaEffects.exit(d);
         return;
      }
      if (d >= 0) {
         callDepth = d;
      }
   }

   /** MethodCaller.call: the call returned (the outermost one of a render's Java calls; nested ones are inside its result). */
   public static void call(int d, Method method, Object self, Object[] params, boolean hasResult, Object result) {
      if (LuaEffects.recording) {
         LuaEffects.call(d, method, self, params, hasResult, result);
         return;
      }
      if (d != 0 || depth == 0 || LuaJitDual.ON && LuaJitDual.inShadow()) {
         return; // a devLuaJitDual shadow run's calls are not the render's (the real run logs its own)
      }
      Log c = stack[depth - 1];
      String name = method.getName();
      if (hasResult) {
         if (isMouse(name)) {
            c.addCall(method, self, params, result, K_MOUSE);
            c.mouse = true;
         } else if (isClock(name)) {
            c.addCall(method, self, params, result, K_CLOCK);
         } else if (isPure(name)) {
            c.addCall(method, self, params, result, K_PURE);
         } else {
            c.markOpaque(method.getDeclaringClass().getSimpleName() + "." + name);
         }
         return;
      }
      // a void call: drawing or setting UI state; its effect is in the recorded commands or follows from its arguments
      if (isEffect(name)) {
         c.addCall(method, self, params, null, K_EFFECT);
         return;
      }
      if (self instanceof UIElement u) {
         if (u == c.owner && (name.equals("setX") || name.equals("setY"))) {
            c.selfPositioned = true;
         }
         if (name.equals("DrawItemIcon") && params != null && params.length > 0 && params[0] instanceof zombie.inventory.InventoryItem item) {
            c.addCall(method, item, null, itemIconSig(item), K_SIG);
            return;
         }
         if (name.equals("DrawScriptItemIcon")) {
            return; // a script item: static data
         }
         if (!plainArgs(params)) {
            c.markOpaque(method.getDeclaringClass().getSimpleName() + "." + name + "(object)");
         }
         return;
      }
      if (self instanceof zombie.ui.TextManager || self instanceof zombie.core.SpriteRenderer || plainArgs(params) && isDrawOrSet(name)) {
         return;
      }
      if (valueHolder(self) && plainArgs(params)) {
         // a fade or a colour the render keeps and steers: its state follows from the logged arguments (a running fade's
         // time steps show as output changes, which keep the element rendering every frame: uiAnimate)
         return;
      }
      c.markOpaque(method.getDeclaringClass().getSimpleName() + "." + name + "(void)");
   }

   /** MethodCaller.call threw. */
   public static void threw(int d, Method method) {
      if (LuaEffects.recording) {
         LuaEffects.threw(d, method);
         return;
      }
      if (d == 0 && depth > 0 && !(LuaJitDual.ON && LuaJitDual.inShadow())) {
         stack[depth - 1].markOpaque("throws " + method.getName());
      }
   }

   /** Void calls a render makes to bring a game object's derived state up to date before reading it (time-driven, idempotent). */
   static boolean isEffect(String name) {
      return name.equals("updateAge") || name.equals("updateWetness");
   }

   /** What a UITextBox2's render shows besides its geometry (checked by the element's own geometry rules). */
   static Object[] textBoxSig(zombie.ui.UITextBox2 tb) {
      return new Object[]{tb.getText(), tb.isFocused(), tb.isEditable(), tb.getCursorPos(), tb.getCursorLine()};
   }

   /** What UIElement.DrawItemIcon reads of the item (its texture, tint, masks, fluid colour and level). */
   static Object[] itemIconSig(zombie.inventory.InventoryItem item) {
      zombie.entity.components.fluids.FluidContainer fc = item.getFluidContainer();
      if (fc == null && item.getWorldItem() != null) {
         fc = item.getWorldItem().getFluidContainer();
      }
      zombie.core.Color col = fc != null ? fc.getColor() : null;
      return new Object[]{item.getTex(), item.getR(), item.getG(), item.getB(), item.getTextureColorMask(), item.getTextureFluidMask(),
         fc, col == null ? null : col.r, col == null ? null : col.g, col == null ? null : col.b,
         fc == null ? null : fc.getAmount(), fc == null ? null : fc.getCapacity()};
   }

   /** Clock reads: a render that reads one animates with time; like stock it is checked at the stock rate, its data at once. */
   static boolean isClock(String name) {
      return name.equals("getMillisSinceLastRender") || name.equals("getTimestampMs") || name.equals("getTimestamp")
         || name.equals("getTimeInMillis") || name.equals("getCurrentTimeMillis") || name.equals("getMillis");
   }

   static boolean isMouse(String name) {
      return name.equals("getMouseX") || name.equals("getMouseY") || name.equals("getMouseXScaled") || name.equals("getMouseYScaled");
   }

   static boolean isPure(String name) {
      return name.startsWith("get") || name.startsWith("is") || name.startsWith("has") || name.startsWith("can")
         || name.startsWith("contains") || name.equals("size") || name.startsWith("Measure") || name.startsWith("measure")
         || name.equals("instanceof") || name.equals("instof") || name.equals("tostring") || name.equals("equals") || name.startsWith("Get")
         || name.startsWith("Is") || name.startsWith("have") || name.startsWith("are") || name.equals("fraction") || name.startsWith("clamp")
         || name.startsWith("mayDegrade") || name.equals("needToBeLearn") || name.equals("WrapText");
   }

   /** Java objects a render owns and steers through void calls (a button's fade, a colour it interpolates into). */
   private static boolean valueHolder(Object self) {
      return self instanceof zombie.ui.UITransition || self instanceof zombie.core.textures.ColorInfo || self instanceof zombie.core.Color;
   }

   private static boolean isDrawOrSet(String name) {
      return name.startsWith("Draw") || name.startsWith("draw") || name.startsWith("render") || name.startsWith("Render");
   }

   private static boolean plainArgs(Object[] params) {
      if (params == null) {
         return true;
      }
      for (Object p : params) {
         if (p != null && !plain(p)) {
            return false;
         }
      }
      return true;
   }

   /** Values a void drawing / UI call can take without hiding a read: numbers, text, flags, textures, fonts, colours, tables. */
   private static boolean plain(Object p) {
      return p instanceof Number || p instanceof String || p instanceof Boolean || p instanceof Enum<?>
         || p instanceof zombie.core.textures.Texture || p instanceof KahluaTableImpl || p instanceof UIElement
         || p instanceof zombie.core.Color || p instanceof zombie.ui.UIFont || p instanceof se.krka.kahlua.vm.LuaClosure
         || p instanceof zombie.core.textures.ColorInfo || p instanceof zombie.ui.UITransition;
   }

   // ── validation ───────────────────────────────────────────────────────────────────────────────────────────────

   /** VALID, MOUSE (only pointer reads differ), INVALID or OPAQUE; memoised per frame. */
   public static int validate(Log log, long frame) {
      if (!log.recorded || log.opaque) {
         return OPAQUE;
      }
      if (log.validFrame == frame && log.validFull == !skipGetters) {
         return log.validResult;
      }
      if (log.validating) {
         return OPAQUE; // reached again through its own subs (a cycle): no verdict, the element renders fresh
      }
      long t0 = System.nanoTime();
      boolean wasOn = on;
      on = false; // a validation inside a recording render (a child's) reads tables and calls getters: not the render's reads
      int r;
      log.validating = true;
      try {
         r = check(log, frame);
      } catch (RuntimeException e) {
         r = checkThrew(log, e);
      } finally {
         log.validating = false;
         on = wasOn;
      }
      log.validNs = System.nanoTime() - t0;
      statValidations++;
      statValidateNs += log.validNs;
      log.validFrame = frame;
      log.validResult = r;
      log.validFull = !skipGetters;
      return r;
   }

   // loops=L12: the getters of UIElement a render asks most, by a small number
   private static final byte OP_INVOKE = 0;
   private static final String[] OPS = {null, "getWidth", "getHeight", "getX", "getY", "getAbsoluteX", "getAbsoluteY", "getXScroll", "getYScroll",
      "getScrollHeight", "isVisible", "isMouseOver", "isReallyVisible", "getParent", "isCapture", "isEnabled"};
   private static final java.util.IdentityHashMap<Method, Byte> OP_OF = new java.util.IdentityHashMap<>(); // game thread

   private static byte opOf(Method m) {
      Byte b = OP_OF.get(m);
      if (b == null) {
         byte r = OP_INVOKE;
         if (m.getDeclaringClass() == UIElement.class && m.getParameterCount() == 0) {
            for (byte i = 1; i < OPS.length; i++) {
               if (OPS[i].equals(m.getName())) {
                  r = i;
               }
            }
         }
         OP_OF.put(m, b = r);
      }
      return b;
   }

   /** The getter of log entry {@code i}, called again. */
   private static Object call(Log log, int i, byte op) throws Throwable {
      if (op == OP_INVOKE) {
         return log.m[i].invoke(log.self[i], log.args[i]);
      }
      UIElement u = (UIElement)log.self[i];
      return switch (op) {
         case 1 -> u.getWidth();
         case 2 -> u.getHeight();
         case 3 -> u.getX();
         case 4 -> u.getY();
         case 5 -> u.getAbsoluteX();
         case 6 -> u.getAbsoluteY();
         case 7 -> u.getXScroll();
         case 8 -> u.getYScroll();
         case 9 -> u.getScrollHeight();
         case 10 -> u.isVisible();
         case 11 -> u.isMouseOver();
         case 12 -> u.isReallyVisible();
         case 13 -> u.getParent();
         case 14 -> u.isCapture();
         default -> u.isEnabled();
      };
   }

   /** devLoopCheck: a call the plan leaves out must still give its recorded answer whenever its twin does (checked after a pass that found no difference). */
   private static void checkPlan(Log log) {
      for (int i = 0, c = 0; i < log.n; i++) {
         if (c < log.nck && log.ck[c] == i) {
            c++;
            continue;
         }
         boolean same;
         try {
            same = same(log.m[i].invoke(log.self[i], log.args[i]), log.res[i]);
         } catch (Throwable t) {
            same = false;
         }
         java.lang.reflect.Method m = log.m[i];
         LoopCheck.count(LoopAb.I_L12, same, () -> m.getDeclaringClass().getSimpleName() + "." + m.getName());
      }
   }

   private static int check(Log log, long frame) {
      for (int i = 0; i < log.nt; i++) {
         KahluaTableImpl t = log.tables[i];
         long ch = chainWrites(t);
         if (t.pzoptWrites == log.writes[i] && ch == log.chain[i]) {
            continue;
         }
         // the table or a class changed: are the fields the render read still what it read?
         boolean skipped = false;
         Object[] keys = log.skeys[i];
         Object[] vals = log.svals[i];
         for (int k = 0; k < log.scount[i]; k++) {
            Object key = keys[k];
            boolean same = key == ITER ? false : key == LEN ? same(t.len(), vals[k]) : same2(t.rawget(key), vals[k]);
            if (same) {
               continue;
            }
            boolean noisy = key != ITER && log.nNoise > 0 && log.noisy(t, key);
            if (skipNoisy && noisy) {
               skipped = true;
               continue;
            }
            Object type = t.rawget("Type");
            log.mismatch = "table:" + (type instanceof String ts ? ts : "?") + "." + (key == ITER ? "pairs" : key == LEN ? "#" : describe(key));
            log.mismatchLog = log;
            log.mismatchA = t;
            log.mismatchB = key;
            log.mismatchNoisy = noisy;
            return INVALID;
         }
         if (!skipped) {
            log.writes[i] = t.pzoptWrites; // the fields it read are unchanged: the fast path holds again
            log.chain[i] = ch;
         }
      }
      int result = VALID;
      Log mouseLog = null;
      Object mouseA = null;
      Object mouseB = null;
      boolean mouseNoisy = false;
      boolean plan = LoopAb.on(LoopAb.I_L12);
      boolean light = plan && skipGetters;
      int[] order = light ? log.ckLight : log.ck;
      int calls = light ? log.nLight : plan ? log.nck : log.n;
      for (int c = 0; c < calls; c++) {
         int i = plan ? order[c] : c;
         if (skipGetters && log.kind[i] != K_MOUSE && log.kind[i] != K_TEXTBOX) {
            continue;
         }
         boolean noisy = log.kind[i] == K_CLOCK || log.nNoise > 0 && log.noisy(log.m[i], log.self[i]);
         if (skipNoisy && noisy) {
            continue;
         }
         Object now;
         if (log.kind[i] == K_TEXTBOX) {
            Object[] was = (Object[])log.res[i];
            Object[] sig = textBoxSig((zombie.ui.UITextBox2)log.self[i]);
            for (int k = 0; k < sig.length; k++) {
               if (!same(sig[k], was[k]) && sig[k] != was[k]) {
                  log.mismatch = "text box";
                  log.mismatchLog = log;
                  log.mismatchA = log.self[i];
                  log.mismatchB = "textbox";
                  log.mismatchNoisy = false;
                  return INVALID;
               }
            }
            continue;
         }
         if (log.kind[i] == K_SIG) {
            Object[] was = (Object[])log.res[i];
            Object[] sig = itemIconSig((zombie.inventory.InventoryItem)log.self[i]);
            for (int k = 0; k < sig.length; k++) {
               if (sig[k] != was[k] && !same(sig[k], was[k])) {
                  log.mismatch = "DrawItemIcon";
                  log.mismatchLog = log;
                  log.mismatchA = log.m[i];
                  log.mismatchB = log.self[i];
                  log.mismatchNoisy = noisy;
                  return INVALID;
               }
            }
            continue;
         }
         try {
            now = plan && log.kind[i] == K_PURE ? call(log, i, log.op[i]) : log.m[i].invoke(log.self[i], log.args[i]);
         } catch (Throwable t) {
            return INVALID;
         }
         if (log.kind[i] == K_EFFECT) {
            continue;
         }
         if (!same(now, log.res[i])) {
            if (log.kind[i] != K_MOUSE) {
               log.mismatch = log.m[i].getDeclaringClass().getSimpleName() + "." + log.m[i].getName();
               log.mismatchLog = log;
               log.mismatchA = log.m[i];
               log.mismatchB = log.self[i];
               log.mismatchNoisy = noisy;
               return INVALID;
            }
            if (mouseLog == null) {
               mouseLog = log;
               mouseA = log.m[i];
               mouseB = log.self[i];
               mouseNoisy = noisy;
            }
            result = MOUSE;
         }
      }
      if (LoopCheck.ON && plan && !light && !skipNoisy && result == VALID) {
         checkPlan(log);
      }
      for (int i = 0; i < log.ns; i++) {
         int s = validate(log.subs[i], frame);
         if (s == INVALID || s == OPAQUE) {
            log.mismatch = log.subs[i].mismatch;
            log.mismatchLog = s == INVALID ? log.subs[i].mismatchLog : null;
            log.mismatchA = log.subs[i].mismatchA;
            log.mismatchB = log.subs[i].mismatchB;
            log.mismatchNoisy = log.subs[i].mismatchNoisy;
            return INVALID;
         }
         if (s == MOUSE) {
            if (mouseLog == null) {
               mouseLog = log.subs[i].mismatchLog;
               mouseA = log.subs[i].mismatchA;
               mouseB = log.subs[i].mismatchB;
               mouseNoisy = log.subs[i].mismatchNoisy;
            }
            result = MOUSE;
         }
      }
      if (result == MOUSE) {
         log.mismatch = "mouse";
         log.mismatchLog = mouseLog;
         log.mismatchA = mouseA;
         log.mismatchB = mouseB;
         log.mismatchNoisy = mouseNoisy;
      }
      return result;
   }

   static int statThrew;
   private static boolean loggedThrew;

   /**
    * check threw (a getter's receiver, a table key or a draw helper's object misbehaved): nothing escapes into the frame.
    * The element renders fresh now (INVALID) and keeps the timer rules from then on (stock rate); logged once a session.
    */
   private static int checkThrew(Log log, RuntimeException e) {
      statThrew++;
      log.validateThrew = true;
      log.markOpaque("validate threw");
      log.mismatch = "threw " + e.getClass().getSimpleName();
      log.mismatchLog = null;
      log.mismatchA = null;
      log.mismatchB = null;
      log.mismatchNoisy = false;
      if (!loggedThrew) {
         loggedThrew = true;
         StackTraceElement[] st = e.getStackTrace();
         StringBuilder b = new StringBuilder("uiVerify: a read-set validation threw ").append(e);
         for (int i = 0; i < Math.min(6, st.length); i++) {
            b.append(i == 0 ? " at " : " < ").append(st[i]);
         }
         b.append(" (the element renders at the stock rate; logged once)");
         try {
            pzopt.Log.warn(b.toString());
         } catch (RuntimeException ignored) {
            // no logger (a unit test without the game's log): the verdict above still holds
         }
      }
      return INVALID;
   }

   /**
    * Equality of two recorded values that cannot throw (a learned-noisy receiver, a table key, a table value written
    * over): identity, then numbers / text / flags / characters by value, indexed lists element by element (identity or
    * those values: AbstractList.equals walks iterators, and zombie.util.list.PZArrayList's throw, Workshop report
    * 2026-10-19), other collections and maps by identity, any other object by its equals with whatever it throws read
    * as "different". Different only ever means "check it" / "count the write": never a missed change.
    */
   public static boolean safeEquals(Object a, Object b) {
      if (a == b) {
         return true;
      }
      if (a == null || b == null) {
         return false;
      }
      if (a instanceof Number || a instanceof String || a instanceof Boolean || a instanceof Character) {
         return a.equals(b);
      }
      if (a instanceof java.util.Collection<?> || a instanceof java.util.Map<?, ?> || b instanceof java.util.Collection<?>
         || b instanceof java.util.Map<?, ?>) {
         return a instanceof java.util.List<?> la && a instanceof java.util.RandomAccess && b instanceof java.util.List<?> lb
            && b instanceof java.util.RandomAccess && listsEqual(la, lb);
      }
      Class<?> c = a.getClass();
      for (int i = 0; i < nBadEquals; i++) {
         if (badEquals[i] == c) {
            return false; // its equals threw before: identity only (no exception a frame)
         }
      }
      try {
         return a.equals(b);
      } catch (RuntimeException e) {
         if (nBadEquals < badEquals.length) {
            badEquals[nBadEquals++] = c;
         }
         return false;
      }
   }

   private static final Class<?>[] badEquals = new Class<?>[16];
   private static int nBadEquals;

   private static boolean listsEqual(java.util.List<?> a, java.util.List<?> b) {
      try {
         int n = a.size();
         if (n != b.size()) {
            return false;
         }
         for (int i = 0; i < n; i++) {
            Object x = a.get(i);
            Object y = b.get(i);
            if (x != y && (x == null || y == null || !(x instanceof Number || x instanceof String || x instanceof Boolean
               || x instanceof Character) || !x.equals(y))) {
               return false;
            }
         }
         return true;
      } catch (RuntimeException e) {
         return false; // changed while compared (another thread), or a get that throws
      }
   }

   /** A table key for the mismatch text: never its toString (a Java object's may walk a list or throw). */
   private static String describe(Object key) {
      return key instanceof String || key instanceof Number || key instanceof Boolean ? String.valueOf(key)
         : key == null ? "nil" : key.getClass().getSimpleName();
   }

   /** A table field: numbers, text and flags by value, tables, functions and objects by identity. */
   static boolean same2(Object a, Object b) {
      return a == b || a != null && b != null && (a instanceof Double || a instanceof String || a instanceof Boolean) && a.equals(b);
   }

   static boolean same(Object a, Object b) {
      if (a == b) {
         return true;
      }
      if (a == null || b == null) {
         return false;
      }
      if (a instanceof Number || a instanceof String || a instanceof Boolean || a instanceof Character) {
         return a.equals(b);
      }
      return false;
   }

   /** The per-second line: validations, their total time, calls logged, opaque logs and their most common reasons. */
   static String stats() {
      StringBuilder b = new StringBuilder();
      b.append("validations=").append(statValidations).append(" validate_us=").append(statValidateNs / 1000L)
         .append(" calls=").append(statCalls).append(" opaque=").append(statOpaque);
      if (statThrew > 0) {
         b.append(" threw=").append(statThrew);
      }
      if (!opaqueWhy.isEmpty()) {
         java.util.List<java.util.Map.Entry<String, int[]>> l = new java.util.ArrayList<>(opaqueWhy.entrySet());
         l.sort((x, y) -> y.getValue()[0] - x.getValue()[0]);
         b.append(" why=");
         for (int i = 0; i < Math.min(5, l.size()); i++) {
            b.append(i == 0 ? "" : ",").append(l.get(i).getKey()).append(':').append(l.get(i).getValue()[0]);
         }
      }
      statValidations = 0;
      statValidateNs = 0L;
      statCalls = 0;
      statOpaque = 0;
      statThrew = 0;
      opaqueWhy.clear();
      return b.toString();
   }
}
