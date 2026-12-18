package zombie.Lua;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Platform;
import se.krka.kahlua.vm.Prototype;
import zombie.UsedFromLua;
import zombie.debug.DebugType;
import zombie.util.IPooledObject;
import zombie.util.Pool;
import zombie.util.PooledObject;

@UsedFromLua
public final class LuaEventManager implements JavaFunction {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoaded("zombie.Lua.LuaEventManager");
   }

   public static final ArrayList<LuaClosure> OnTickCallbacks = new ArrayList<LuaClosure>();
   private static Object[][] a1 = new Object[1][1];
   private static Object[][] a2 = new Object[1][2];
   private static Object[][] a3 = new Object[1][3];
   private static Object[][] a4 = new Object[1][4];
   private static Object[][] a5 = new Object[1][5];
   private static Object[][] a6 = new Object[1][6];
   private static Object[][] a7 = new Object[1][7];
   private static Object[][] a8 = new Object[1][8];
   private static int a1index;
   private static int a2index;
   private static int a3index;
   private static int a4index;
   private static int a5index;
   private static int a6index;
   private static int a7index;
   private static int a8index;
   private static final ArrayList<Event> EventList = new ArrayList<Event>();
   private static final HashMap<String, Event> EventMap = new HashMap<String, Event>();
   private static final ArrayList<QueuedEvent> QueuedEvents = new ArrayList<QueuedEvent>();

   private static boolean IsMainThread() {
      return LuaManager.thread.debugOwnerThread == Thread.currentThread();
   }

   private static void AddQueuedEvent(QueuedEvent qe) {
      synchronized (QueuedEvents) {
         QueuedEvents.add(qe);
      }
   }

   private static void QueueEvent(Event e) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2, Object p3) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      qe.a.add(p3);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2, Object p3, Object p4) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      qe.a.add(p3);
      qe.a.add(p4);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2, Object p3, Object p4, Object p5) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      qe.a.add(p3);
      qe.a.add(p4);
      qe.a.add(p5);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      qe.a.add(p3);
      qe.a.add(p4);
      qe.a.add(p5);
      qe.a.add(p6);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      qe.a.add(p3);
      qe.a.add(p4);
      qe.a.add(p5);
      qe.a.add(p6);
      qe.a.add(p7);
      LuaEventManager.AddQueuedEvent(qe);
   }

   private static void QueueEvent(Event e, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7, Object p8) {
      QueuedEvent qe = QueuedEvent.EventPool.alloc();
      qe.e = e;
      qe.a.add(p1);
      qe.a.add(p2);
      qe.a.add(p3);
      qe.a.add(p4);
      qe.a.add(p5);
      qe.a.add(p6);
      qe.a.add(p7);
      qe.a.add(p8);
      LuaEventManager.AddQueuedEvent(qe);
   }

   public static void RunQueuedEvents() {
      synchronized (QueuedEvents) {
         LuaEventManager.RunQueuedEventsInternal();
      }
   }

   private static void RunQueuedEventsInternal() {
      for (int i = 0; i < QueuedEvents.size(); ++i) {
         QueuedEvent qe = QueuedEvents.get(i);
         switch (qe.a.size()) {
            case 0:
               qe.e.trigger(LuaManager.env, LuaManager.caller, null);
               break;
            case 1:
               LuaEventManager.RunQueuedEvent(qe, a1index, a1);
               break;
            case 2:
               LuaEventManager.RunQueuedEvent(qe, a2index, a2);
               break;
            case 3:
               LuaEventManager.RunQueuedEvent(qe, a3index, a3);
               break;
            case 4:
               LuaEventManager.RunQueuedEvent(qe, a4index, a4);
               break;
            case 5:
               LuaEventManager.RunQueuedEvent(qe, a5index, a5);
               break;
            case 6:
               LuaEventManager.RunQueuedEvent(qe, a6index, a6);
               break;
            case 7:
               LuaEventManager.RunQueuedEvent(qe, a7index, a7);
               break;
            case 8:
               LuaEventManager.RunQueuedEvent(qe, a8index, a8);
         }

         QueuedEvent.EventPool.release((IPooledObject)qe);
      }

      QueuedEvents.clear();
   }

   private static void RunQueuedEvent(QueuedEvent qe, int index, Object[][] ax) {
      if (index == ax.length) {
         ax = (Object[][])Arrays.copyOf(ax, ax.length * 2);

         for (int n = index; n < ax.length; ++n) {
            ax[n] = new Object[3];
         }
      }

      Object[] a = ax[index];

      for (int i = 0; i < qe.a.size(); ++i) {
         a[i] = qe.a.get(i);
      }

      ++index;

      try {
         qe.e.trigger(LuaManager.env, LuaManager.caller, a);
      } catch (Throwable throwable) {
         for (int i = 0; i < qe.a.size(); ++i) {
            a[i] = null;
         }

         qe.e = null;
         qe.a.clear();
         throw throwable;
      }

      for (int i = 0; i < qe.a.size(); ++i) {
         a[i] = null;
      }

      qe.e = null;
      qe.a.clear();
   }

   /** pzopt: luaSilentSkip (zombie redesign, f8-zomb2), game thread: whether any Lua function listens to this event now. */
   public static boolean pzoptHasListeners(String event) { // pzopt
      synchronized (EventMap) { // pzopt
         Event e = EventMap.get(event); // pzopt
         return e != null && !e.callbacks.isEmpty(); // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: luaZombieHz (pzopt.LuaZombie), game thread: the event object of this name, or null (no checkEvent side effects). */
   public static Event pzoptEvent(String event) { // pzopt
      synchronized (EventMap) { // pzopt
         return EventMap.get(event); // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: luaZombieHz, the monitor triggerEvent holds while it dispatches (pzopt.LuaZombie's dispatch holds it too). */
   public static Object pzoptEventLock() { // pzopt
      return EventMap; // pzopt
   } // pzopt

   private static Event checkEvent(String event) {
      Event e = EventMap.get(event);
      if (e == null) {
         DebugType.Lua.println("LuaEventManager: adding unknown event \"" + event + "\"");
         e = LuaEventManager.AddEvent(event);
      }

      if (e.callbacks.isEmpty()) {
         return null;
      } else {
         return e;
      }
   }

   public static void triggerEvent(String event) {
      // pzopt: entityUpdateParallel. A frame worker mid-batch never dispatches a Lua event: the main-thread path
      // below writes the shared static argument slots a1..a8/a1index..a8index and the off-thread path takes the
      // EventMap monitor and queues into a shared pool. With entityUpdateLuaReplay (default on) the dispatch is
      // captured and the game thread replays it in queue order after the join; with it off, counted and dropped,
      // first occurrence logged with its stack.
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel
         pzopt.UpdateBatch.captureLuaEvent(event); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         if (LuaManager.env == null) {
            return;
         }

         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e);
            return;
         }

         e.trigger(LuaManager.env, LuaManager.caller, null);
      }
   }

   public static void triggerEvent(String event, Object param1) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         if (LuaManager.env == null) {
            return;
         }

         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1);
            return;
         }

         if (a1index == a1.length) {
            a1 = (Object[][])Arrays.copyOf(a1, a1.length * 2);

            for (int n = a1index; n < a1.length; ++n) {
               LuaEventManager.a1[n] = new Object[1];
            }
         }

         Object[] a = a1[a1index];
         a[0] = param1;
         ++a1index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a1index;
            a[0] = null;
         }
      }
   }

   public static void triggerEventGarbage(String event, Object param1) {
      LuaEventManager.triggerEvent(event, param1);
   }

   public static void triggerEventUnique(String event, Object param1) {
      LuaEventManager.triggerEvent(event, param1);
   }

   public static void triggerEvent(String event, Object param1, Object param2) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2);
            return;
         }

         if (a2index == a2.length) {
            a2 = (Object[][])Arrays.copyOf(a2, a2.length * 2);

            for (int n = a2index; n < a2.length; ++n) {
               LuaEventManager.a2[n] = new Object[2];
            }
         }

         Object[] a = a2[a2index];
         a[0] = param1;
         a[1] = param2;
         ++a2index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a2index;
            a[0] = null;
            a[1] = null;
         }
      }
   }

   public static void triggerEventGarbage(String event, Object param1, Object param2) {
      LuaEventManager.triggerEvent(event, param1, param2);
   }

   public static void triggerEvent(String event, Object param1, Object param2, Object param3) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2, param3); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2, param3);
            return;
         }

         if (a3index == a3.length) {
            a3 = (Object[][])Arrays.copyOf(a3, a3.length * 2);

            for (int n = a3index; n < a3.length; ++n) {
               LuaEventManager.a3[n] = new Object[3];
            }
         }

         Object[] a = a3[a3index];
         a[0] = param1;
         a[1] = param2;
         a[2] = param3;
         ++a3index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a3index;
            a[0] = null;
            a[1] = null;
            a[2] = null;
         }
      }
   }

   public static void triggerEventGarbage(String event, Object param1, Object param2, Object param3) {
      LuaEventManager.triggerEvent(event, param1, param2, param3);
   }

   public static void triggerEvent(String event, Object param1, Object param2, Object param3, Object param4) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2, param3, param4); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2, param3, param4);
            return;
         }

         if (a4index == a4.length) {
            a4 = (Object[][])Arrays.copyOf(a4, a4.length * 2);

            for (int n = a4index; n < a4.length; ++n) {
               LuaEventManager.a4[n] = new Object[4];
            }
         }

         Object[] a = a4[a4index];
         a[0] = param1;
         a[1] = param2;
         a[2] = param3;
         a[3] = param4;
         ++a4index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a4index;
            a[0] = null;
            a[1] = null;
            a[2] = null;
            a[3] = null;
         }
      }
   }

   public static void triggerEventGarbage(String event, Object param1, Object param2, Object param3, Object param4) {
      LuaEventManager.triggerEvent(event, param1, param2, param3, param4);
   }

   public static void triggerEvent(String event, Object param1, Object param2, Object param3, Object param4, Object param5) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2, param3, param4, param5); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2, param3, param4, param5);
            return;
         }

         if (a5index == a5.length) {
            a5 = (Object[][])Arrays.copyOf(a5, a5.length * 2);

            for (int n = a5index; n < a5.length; ++n) {
               LuaEventManager.a5[n] = new Object[5];
            }
         }

         Object[] a = a5[a5index];
         a[0] = param1;
         a[1] = param2;
         a[2] = param3;
         a[3] = param4;
         a[4] = param5;
         ++a5index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a5index;
            a[0] = null;
            a[1] = null;
            a[2] = null;
            a[3] = null;
            a[4] = null;
         }
      }
   }

   public static void triggerEvent(String event, Object param1, Object param2, Object param3, Object param4, Object param5, Object param6) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2, param3, param4, param5, param6); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2, param3, param4, param5, param6);
            return;
         }

         if (a6index == a6.length) {
            a6 = (Object[][])Arrays.copyOf(a6, a6.length * 2);

            for (int n = a6index; n < a6.length; ++n) {
               LuaEventManager.a6[n] = new Object[6];
            }
         }

         Object[] a = a6[a6index];
         a[0] = param1;
         a[1] = param2;
         a[2] = param3;
         a[3] = param4;
         a[4] = param5;
         a[5] = param6;
         ++a6index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a6index;
            a[0] = null;
            a[1] = null;
            a[2] = null;
            a[3] = null;
            a[4] = null;
            a[5] = null;
         }
      }
   }

   public static void triggerEvent(String event, Object param1, Object param2, Object param3, Object param4, Object param5, Object param6, Object param7) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2, param3, param4, param5, param6, param7); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2, param3, param4, param5, param6, param7);
            return;
         }

         if (a7index == a7.length) {
            a7 = (Object[][])Arrays.copyOf(a7, a7.length * 2);

            for (int n = a7index; n < a7.length; ++n) {
               LuaEventManager.a7[n] = new Object[7];
            }
         }

         Object[] a = a7[a7index];
         a[0] = param1;
         a[1] = param2;
         a[2] = param3;
         a[3] = param4;
         a[4] = param5;
         a[5] = param6;
         a[6] = param7;
         ++a7index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a7index;
            a[0] = null;
            a[1] = null;
            a[2] = null;
            a[3] = null;
            a[4] = null;
            a[5] = null;
            a[6] = null;
         }
      }
   }

   public static void triggerEvent(String event, Object param1, Object param2, Object param3, Object param4, Object param5, Object param6, Object param7, Object param8) {
      if (pzopt.UpdateBatch.onWorkerNow()) { // pzopt: entityUpdateParallel, see triggerEvent(String)
         pzopt.UpdateBatch.captureLuaEvent(event, param1, param2, param3, param4, param5, param6, param7, param8); // pzopt: entityUpdateLuaReplay -- captured on the worker, replayed in queue order on the game thread after the join (counted and dropped when the key is off)
         return; // pzopt: entityUpdateParallel
      } // pzopt: entityUpdateParallel

      if (pzopt.LuaCoverage.ON) { // pzopt: devLuaCoverage, measurement: this dispatch counted (pzopt.LuaCoverage)
         pzopt.LuaCoverage.fire(event); // pzopt: devLuaCoverage
      } // pzopt: devLuaCoverage

      synchronized (EventMap) {
         Event e = LuaEventManager.checkEvent(event);
         if (e == null) {
            return;
         }

         if (!LuaEventManager.IsMainThread()) {
            LuaEventManager.QueueEvent(e, param1, param2, param3, param4, param5, param6, param7, param8);
            return;
         }

         if (a8index == a8.length) {
            a8 = (Object[][])Arrays.copyOf(a8, a8.length * 2);

            for (int n = a8index; n < a8.length; ++n) {
               LuaEventManager.a8[n] = new Object[8];
            }
         }

         Object[] a = a8[a8index];
         a[0] = param1;
         a[1] = param2;
         a[2] = param3;
         a[3] = param4;
         a[4] = param5;
         a[5] = param6;
         a[6] = param7;
         a[7] = param8;
         ++a8index;

         try {
            e.trigger(LuaManager.env, LuaManager.caller, a);
         } finally {
            --a8index;
            a[0] = null;
            a[1] = null;
            a[2] = null;
            a[3] = null;
            a[4] = null;
            a[5] = null;
            a[6] = null;
            a[7] = null;
         }
      }
   }

   public static Event AddEvent(String name) {
      Event event = EventMap.get(name);
      if (event != null) {
         return event;
      } else {
         event = new Event(name, EventList.size());
         EventList.add(event);
         EventMap.put(name, event);
         Object o = LuaManager.env.rawget("Events");
         if (o instanceof KahluaTable) {
            KahluaTable table = (KahluaTable)o;
            event.register(LuaManager.platform, table);
         } else {
            DebugType.Lua.error("ERROR: 'Events' table not found or not a table");
         }

         return event;
      }
   }

   private static void AddEvents() {
      AddEvent("OnGameBoot");
      AddEvent("OnPreGameStart");
      AddEvent("OnTick");
      AddEvent("OnTickEvenPaused");
      AddEvent("OnRenderUpdate");
      AddEvent("OnFETick");
      AddEvent("OnGameStart");
      AddEvent("OnPreUIDraw");
      AddEvent("OnPostUIDraw");
      AddEvent("OnCharacterCollide");
      AddEvent("OnKeyStartPressed");
      AddEvent("OnKeyPressed");
      AddEvent("OnContextKey");
      AddEvent("OnObjectCollide");
      AddEvent("OnNPCSurvivorUpdate");
      AddEvent("OnPlayerUpdate");
      AddEvent("OnZombieUpdate");
      AddEvent("OnZombieCreate");
      AddEvent("OnTriggerNPCEvent");
      AddEvent("OnMultiTriggerNPCEvent");
      AddEvent("OnLoadMapZones");
      AddEvent("OnLoadedMapZones");
      AddEvent("OnAddBuilding");
      AddEvent("OnCreateLivingCharacter");
      AddEvent("OnChallengeQuery");
      AddEvent("OnClickedAnimalForContext");
      AddEvent("OnFillInventoryObjectContextMenu");
      AddEvent("OnPreFillInventoryObjectContextMenu");
      AddEvent("OnFillWorldObjectContextMenu");
      AddEvent("OnPreFillWorldObjectContextMenu");
      AddEvent("OnRefreshInventoryWindowContainers");
      AddEvent("OnGamepadConnect");
      AddEvent("OnGamepadDisconnect");
      AddEvent("OnJoypadActivate");
      AddEvent("OnJoypadActivateUI");
      AddEvent("OnJoypadBeforeDeactivate");
      AddEvent("OnJoypadDeactivate");
      AddEvent("OnJoypadBeforeReactivate");
      AddEvent("OnJoypadReactivate");
      AddEvent("OnJoypadRenderUI");
      AddEvent("OnJoypadDebugRenderUIOptionSet");
      AddEvent("OnMakeItem");
      AddEvent("OnWeaponHitCharacter");
      AddEvent("OnWeaponSwing");
      AddEvent("OnWeaponHitTree");
      AddEvent("OnWeaponHitXp");
      AddEvent("OnWeaponSwingHitPoint");
      AddEvent("OnPlayerAttackFinished");
      AddEvent("OnLoginState");
      AddEvent("OnLoginStateSuccess");
      AddEvent("OnCharacterCreateStats");
      AddEvent("OnLoadSoundBanks");
      AddEvent("OnObjectLeftMouseButtonDown");
      AddEvent("OnObjectLeftMouseButtonUp");
      AddEvent("OnObjectRightMouseButtonDown");
      AddEvent("OnObjectRightMouseButtonUp");
      AddEvent("OnDoTileBuilding");
      AddEvent("OnDoTileBuilding_Keyboard");
      AddEvent("OnDoTileBuilding_Joypad");
      AddEvent("RenderOpaqueObjectsInWorld");
      AddEvent("OnConnectFailed");
      AddEvent("OnConnected");
      AddEvent("OnDisconnect");
      AddEvent("OnConnectionStateChanged");
      AddEvent("OnQRReceived");
      AddEvent("OnGoogleAuthRequest");
      AddEvent("OnScoreboardUpdate");
      AddEvent("OnMouseMove");
      AddEvent("OnMouseDown");
      AddEvent("OnMouseUp");
      AddEvent("OnRightMouseDown");
      AddEvent("OnRightMouseUp");
      AddEvent("OnMouseWheel");
      AddEvent("OnNewSurvivorGroup");
      AddEvent("OnPlayerSetSafehouse");
      AddEvent("OnLoad");
      AddEvent("AddXP");
      AddEvent("LevelPerk");
      AddEvent("LogLevelPerk");
      AddEvent("OnSave");
      AddEvent("OnMainMenuEnter");
      AddEvent("OnGameStateEnter");
      AddEvent("OnPreMapLoad");
      AddEvent("OnPostFloorSquareDraw");
      AddEvent("OnPostFloorLayerDraw");
      AddEvent("OnPostTilesSquareDraw");
      AddEvent("OnPostTileDraw");
      AddEvent("OnPostWallSquareDraw");
      AddEvent("OnPostCharactersSquareDraw");
      AddEvent("OnCreateUI");
      AddEvent("OnMapLoadCreateIsoObject");
      AddEvent("OnCreateSurvivor");
      AddEvent("OnCreatePlayer");
      AddEvent("OnPlayerDeath");
      AddEvent("OnZombieDead");
      AddEvent("OnCharacterDeath");
      AddEvent("OnCharacterMeet");
      AddEvent("OnSpawnRegionsLoaded");
      AddEvent("OnPostMapLoad");
      AddEvent("OnAIStateExecute");
      AddEvent("OnAIStateEnter");
      AddEvent("OnAIStateExit");
      AddEvent("OnAIStateChange");
      AddEvent("OnPlayerMove");
      AddEvent("OnInitWorld");
      AddEvent("OnNewGame");
      AddEvent("OnIsoThumpableLoad");
      AddEvent("OnIsoThumpableSave");
      AddEvent("ReuseGridsquare");
      AddEvent("LoadGridsquare");
      AddEvent("LoadChunk");
      AddEvent("EveryOneMinute");
      AddEvent("EveryTenMinutes");
      AddEvent("EveryDays");
      AddEvent("EveryHours");
      AddEvent("OnDusk");
      AddEvent("OnDawn");
      AddEvent("OnEquipPrimary");
      AddEvent("OnEquipSecondary");
      AddEvent("OnClothingUpdated");
      AddEvent("OnWeatherPeriodStart");
      AddEvent("OnWeatherPeriodStage");
      AddEvent("OnWeatherPeriodComplete");
      AddEvent("OnWeatherPeriodStop");
      AddEvent("OnRainStart");
      AddEvent("OnRainStop");
      AddEvent("OnAmbientSound");
      AddEvent("OnWorldSound");
      AddEvent("OnResetLua");
      AddEvent("OnModsModified");
      AddEvent("OnSeeNewRoom");
      AddEvent("OnNewFire");
      AddEvent("OnFillContainer");
      AddEvent("OnChangeWeather");
      AddEvent("OnRenderTick");
      AddEvent("OnDestroyIsoThumpable");
      AddEvent("OnPostSave");
      AddEvent("OnResolutionChange");
      AddEvent("OnWaterAmountChange");
      AddEvent("OnClientCommand");
      AddEvent("OnServerCommand");
      AddEvent("OnProcessTransaction");
      AddEvent("OnProcessAction");
      AddEvent("OnContainerUpdate");
      AddEvent("OnObjectAdded");
      AddEvent("OnObjectAboutToBeRemoved");
      AddEvent("onLoadModDataFromServer");
      AddEvent("OnGameTimeLoaded");
      AddEvent("OnCGlobalObjectSystemInit");
      AddEvent("OnSGlobalObjectSystemInit");
      AddEvent("OnWorldMessage");
      AddEvent("OnKeyKeepPressed");
      AddEvent("SendCustomModData");
      AddEvent("ServerPinged");
      AddEvent("OnServerStarted");
      AddEvent("OnLoadedTileDefinitions");
      AddEvent("OnPostRender");
      AddEvent("DoSpecialTooltip");
      AddEvent("OnCoopJoinFailed");
      AddEvent("OnServerWorkshopItems");
      AddEvent("OnVehicleDamageTexture");
      AddEvent("OnCustomUIKey");
      AddEvent("OnCustomUIKeyPressed");
      AddEvent("OnCustomUIKeyReleased");
      AddEvent("OnTileObjectAdded");
      AddEvent("OnDeviceText");
      AddEvent("OnRadioInteraction");
      AddEvent("OnLoadRadioScripts");
      AddEvent("OnAcceptInvite");
      AddEvent("OnCoopServerMessage");
      AddEvent("OnReceiveUserlog");
      AddEvent("OnAdminMessage");
      AddEvent("ReceiveFactionInvite");
      AddEvent("AcceptedFactionInvite");
      AddEvent("ReceiveSafehouseInvite");
      AddEvent("AcceptedSafehouseInvite");
      AddEvent("ViewTickets");
      AddEvent("ViewBannedIPs");
      AddEvent("ViewBannedSteamIDs");
      AddEvent("SyncFaction");
      AddEvent("SyncFactionServer");
      AddEvent("RefreshCheats");
      AddEvent("OnReceiveItemListNet");
      AddEvent("OnMiniScoreboardUpdate");
      AddEvent("OnSafehousesChanged");
      AddEvent("OnWarUpdate");
      AddEvent("RequestTrade");
      AddEvent("AcceptedTrade");
      AddEvent("RequestMedicalCheck");
      AddEvent("AcceptedMedicalCheck");
      AddEvent("TradingUIAddItem");
      AddEvent("TradingUIRemoveItem");
      AddEvent("TradingUIUpdateState");
      AddEvent("OnGridBurnt");
      AddEvent("OnPreDistributionMerge");
      AddEvent("OnDistributionMerge");
      AddEvent("OnPostDistributionMerge");
      AddEvent("MngInvReceiveItems");
      AddEvent("OnTileRemoved");
      AddEvent("OnServerStartSaving");
      AddEvent("OnServerFinishSaving");
      AddEvent("OnMechanicActionDone");
      AddEvent("OnClimateTick");
      AddEvent("OnThunderEvent");
      AddEvent("OnEnterVehicle");
      AddEvent("OnSteamGameJoin");
      AddEvent("OnTabAdded");
      AddEvent("OnSetDefaultTab");
      AddEvent("OnTabRemoved");
      AddEvent("OnAddMessage");
      AddEvent("SwitchChatStream");
      AddEvent("OnChatWindowInit");
      AddEvent("OnAlertMessage");
      AddEvent("OnInitSeasons");
      AddEvent("OnClimateTickDebug");
      AddEvent("OnInitModdedWeatherStage");
      AddEvent("OnUpdateModdedWeatherStage");
      AddEvent("OnClimateManagerInit");
      AddEvent("OnPressReloadButton");
      AddEvent("OnPressRackButton");
      AddEvent("OnPressWalkTo");
      AddEvent("OnHitZombie");
      AddEvent("OnBeingHitByZombie");
      AddEvent("OnServerStatisticReceived");
      AddEvent("OnDynamicMovableRecipe");
      AddEvent("OnInitGlobalModData");
      AddEvent("OnReceiveGlobalModData");
      AddEvent("OnInitRecordedMedia");
      AddEvent("onUpdateIcon");
      AddEvent("preAddForageDefs");
      AddEvent("preAddSkillDefs");
      AddEvent("preAddZoneDefs");
      AddEvent("preAddCatDefs");
      AddEvent("preAddItemDefs");
      AddEvent("onAddForageDefs");
      AddEvent("onFillSearchIconContextMenu");
      AddEvent("onItemFall");
      AddEvent("OnTemplateTextInit");
      AddEvent("OnPlayerGetDamage");
      AddEvent("OnWeaponHitThumpable");
      AddEvent("OnFishingActionMPUpdate");
      AddEvent("OnThrowableExplode");
      AddEvent("OnSourceWindowFileReload");
      AddEvent("OnSpawnVehicleStart");
      AddEvent("OnSpawnVehicleEnd");
      AddEvent("OnMovingObjectCrop");
      AddEvent("OnOverrideSearchManager");
      AddEvent("OnSleepingTick");
      AddEvent("OnRolesReceived");
      AddEvent("OnNetworkUsersReceived");
      AddEvent("OnServerCustomizationDataReceived");
      AddEvent("OnDeadBodySpawn");
      AddEvent("OnAnimalTracks");
      AddEvent("OnItemFound");
      AddEvent("SetDragItem");
      AddEvent("OnSteamServerResponded");
      AddEvent("OnSteamServerResponded2");
      AddEvent("OnSteamServerFailedToRespond2");
      AddEvent("OnSteamRulesRefreshComplete");
      AddEvent("OnSteamRefreshInternetServers");
      AddEvent("OptionControllerButtonStyleChanged");
      AddEvent("OptionGamepadBindingPresetChanged");
      AddEvent("OnElectricityChanged");
   }

   public static void clear() {
   }

   public static void register(Platform platform, KahluaTable environment) {
      KahluaTable table = platform.newTable();
      environment.rawset("Events", table);
      LuaEventManager.AddEvents();
      pzopt.LuaZombie.registerEvents(); // pzopt: luaZombieBatchApi, Events.OnZombieUpdateBatch for mods that use it
   }

   public static void reroute(Prototype prototype, LuaClosure luaClosure) {
      for (int n = 0; n < EventList.size(); ++n) {
         Event e = EventList.get(n);

         for (int m = 0; m < e.callbacks.size(); m++) {
            LuaClosure c = e.callbacks.get(m);
            if (c.prototype.origin.filename().equals(prototype.origin.filename()) && c.prototype.name.equals(prototype.name)) {
               e.callbacks.set(m, luaClosure);
            }
         }
      }
   }

   public static void Reset() {
      for (int n = 0; n < EventList.size(); ++n) {
         Event e = EventList.get(n);
         e.callbacks.clear();
      }

      EventList.clear();
      EventMap.clear();
   }

   public static void getEvents(ArrayList<Event> eventList, HashMap<String, Event> eventMap) {
      eventList.clear();
      eventList.addAll(EventList);
      eventMap.clear();
      eventMap.putAll(EventMap);
   }

   public static void setEvents(ArrayList<Event> eventList, HashMap<String, Event> eventMap) {
      EventList.clear();
      EventList.addAll(eventList);
      EventMap.clear();
      EventMap.putAll(eventMap);
   }

   public static void ResetCallbacks() {
      for (int n = 0; n < EventList.size(); ++n) {
         Event e = EventList.get(n);
         e.callbacks.clear();
      }
   }

   @Override
   public int call(LuaCallFrame callFrame, int nArguments) {
      return 0;
   }

   private int OnTick(LuaCallFrame callFrame, int nArguments) {
      return 0;
   }

   public static class QueuedEvent extends PooledObject {
      public static final Pool<QueuedEvent> EventPool = new Pool<QueuedEvent>(QueuedEvent::new);
      public Event e;
      public final ArrayList<Object> a = new ArrayList<Object>();
   }

   private static volatile java.util.concurrent.ConcurrentHashMap<String, Event> pzoptBr433Seen = new java.util.concurrent.ConcurrentHashMap<>(); // pzopt: B433, the events by name, read without the lock; a new map after Reset / setEvents

   private static boolean pzoptBr433Idle(String event) { // pzopt: B433, a known event nobody listens to
      if (event == null || pzopt.LuaCoverage.ON || pzopt.UpdateBatch.onWorkerNow()) { // pzopt
         return false; // pzopt
      } // pzopt
      java.util.concurrent.ConcurrentHashMap<String, Event> seen = pzoptBr433Seen; // pzopt: read before the game's map: what was looked up before a reset lands in the old one
      Event e = seen.get(event); // pzopt
      if (e == null) { // pzopt
         synchronized (EventMap) { // pzopt
            e = EventMap.get(event); // pzopt
         } // pzopt
         if (e == null) { // pzopt
            return false; // pzopt
         } // pzopt
         seen.put(event, e); // pzopt
      } // pzopt
      return e.callbacks.isEmpty(); // pzopt
   } // pzopt

   private static void pzoptBr433Check(String event) { // pzopt: check, the game finds the same event and no listener
      if (pzoptBr433Idle(event)) { // pzopt
         synchronized (EventMap) { // pzopt
            Event e = EventMap.get(event); // pzopt
            pzopt.Br.check(433, true, e != null && e == pzoptBr433Seen.get(event) && e.callbacks.isEmpty()); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   public static void pzoptBr433_triggerEvent(String event) { // pzopt: B433
      if (!pzoptBr433Idle(event)) { // pzopt
         pzoptStock_triggerEvent(event); // pzopt
      } // pzopt
   } // pzopt

   public static void pzoptBr433c_triggerEvent(String event) { // pzopt: check
      pzoptBr433Check(event); // pzopt
      pzoptStock_triggerEvent(event); // pzopt
   } // pzopt

   public static void pzoptStock_triggerEvent(String event) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   public static void pzoptBr433_triggerEvent(String event, Object param1) { // pzopt: B433
      if (!pzoptBr433Idle(event)) { // pzopt
         pzoptStock_triggerEvent(event, param1); // pzopt
      } // pzopt
   } // pzopt

   public static void pzoptBr433c_triggerEvent(String event, Object param1) { // pzopt: check
      pzoptBr433Check(event); // pzopt
      pzoptStock_triggerEvent(event, param1); // pzopt
   } // pzopt

   public static void pzoptStock_triggerEvent(String event, Object param1) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   public static void pzoptBr433_triggerEvent(String event, Object param1, Object param2) { // pzopt: B433
      if (!pzoptBr433Idle(event)) { // pzopt
         pzoptStock_triggerEvent(event, param1, param2); // pzopt
      } // pzopt
   } // pzopt

   public static void pzoptBr433c_triggerEvent(String event, Object param1, Object param2) { // pzopt: check
      pzoptBr433Check(event); // pzopt
      pzoptStock_triggerEvent(event, param1, param2); // pzopt
   } // pzopt

   public static void pzoptStock_triggerEvent(String event, Object param1, Object param2) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   public static void pzoptBr433_triggerEvent(String event, Object param1, Object param2, Object param3) { // pzopt: B433
      if (!pzoptBr433Idle(event)) { // pzopt
         pzoptStock_triggerEvent(event, param1, param2, param3); // pzopt
      } // pzopt
   } // pzopt

   public static void pzoptBr433c_triggerEvent(String event, Object param1, Object param2, Object param3) { // pzopt: check
      pzoptBr433Check(event); // pzopt
      pzoptStock_triggerEvent(event, param1, param2, param3); // pzopt
   } // pzopt

   public static void pzoptStock_triggerEvent(String event, Object param1, Object param2, Object param3) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   public static void pzoptBr433_triggerEvent(String event, Object param1, Object param2, Object param3, Object param4) { // pzopt: B433
      if (!pzoptBr433Idle(event)) { // pzopt
         pzoptStock_triggerEvent(event, param1, param2, param3, param4); // pzopt
      } // pzopt
   } // pzopt

   public static void pzoptBr433c_triggerEvent(String event, Object param1, Object param2, Object param3, Object param4) { // pzopt: check
      pzoptBr433Check(event); // pzopt
      pzoptStock_triggerEvent(event, param1, param2, param3, param4); // pzopt
   } // pzopt

   public static void pzoptStock_triggerEvent(String event, Object param1, Object param2, Object param3, Object param4) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   public static void pzoptBr433k_Reset() { // pzopt: B433, the events are others from here on
      pzoptStock_Reset(); // pzopt
      pzoptBr433Seen = new java.util.concurrent.ConcurrentHashMap<>(); // pzopt
   } // pzopt

   public static void pzoptStock_Reset() { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   public static void pzoptBr433k_setEvents(ArrayList<Event> eventList, HashMap<String, Event> eventMap) { // pzopt: B433, the events are others from here on
      pzoptStock_setEvents(eventList, eventMap); // pzopt
      pzoptBr433Seen = new java.util.concurrent.ConcurrentHashMap<>(); // pzopt
   } // pzopt

   public static void pzoptStock_setEvents(ArrayList<Event> eventList, HashMap<String, Event> eventMap) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
