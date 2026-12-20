package zombie;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.ArrayList;
import zombie.core.ThreadGroups;
import zombie.core.opengl.RenderThread;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.util.Lambda;
import zombie.util.lambda.Invokers.Params0.Boolean.CallbackStackItem;
import zombie.util.lambda.Invokers.Params1.ICallback;
import zombie.util.list.PZArrayUtil;

public class MainThread {
   public static Thread mainThread;
   private static Runnable mainThreadStart;
   private static Runnable mainThreadLoop;
   private static Runnable mainThreadExit;
   private static UncaughtExceptionHandler mainThreadExceptionHandler;
   public static final Object m_contextLock = "MainThread borrowContext Lock";
   private static final ArrayList<MainThreadQueueItem> invokeOnMainQueue = new ArrayList<>();
   private static final ArrayList<MainThreadQueueItem> invokeOnMainQueue_Invoking = new ArrayList<>();
   private static boolean isInitialized;
   private static final Object m_initLock = "MainThread Initialization Lock";
   private static volatile boolean isCloseRequested;

   public static Thread init(Runnable mainThreadStart, Runnable mainThreadLoop, Runnable mainThreadExit, UncaughtExceptionHandler uncaughtExceptionHandler) {
      synchronized (m_initLock) {
         if (isInitialized) {
            return mainThread;
         }

         MainThread.mainThreadStart = mainThreadStart;
         MainThread.mainThreadLoop = mainThreadLoop;
         MainThread.mainThreadExit = mainThreadExit;
         mainThreadExceptionHandler = uncaughtExceptionHandler;
         mainThread = new Thread(ThreadGroups.Main, MainThread::mainLoop, "MainThread");
         mainThread.setUncaughtExceptionHandler(MainThread::uncaughtException);
         isInitialized = true;
         mainThread.start();
      }

      return mainThread;
   }

   public static void mainLoop() {
      if (!isInitialized) {
         throw new IllegalStateException("MainThread is not initialized.");
      }

      mainThreadStart.run();

      while (!RenderThread.isCloseRequested() && !GameWindow.closeRequested) {
         if (pzopt.StepFiber.loopUnlocked()) { // pzopt: simSlice, the step never pauses with this lock held (nothing else in the game takes it)
            flushInvokeQueue(); // pzopt
            DebugOptions.testThreadCrash(0); // pzopt
            mainThreadLoop.run(); // pzopt
         } else // pzopt
         synchronized (m_contextLock) {
            flushInvokeQueue();
            DebugOptions.testThreadCrash(0);
            mainThreadLoop.run();
         }

         isCloseRequested = RenderThread.isCloseRequested() || GameWindow.closeRequested;
         Thread.yield();
      }

      synchronized (m_initLock) {
         mainThread = null;
         isInitialized = false;
      }

      mainThreadExit.run();
      isCloseRequested = true;
   }

   private static void uncaughtException(Thread thread, Throwable e) {
      try {
         mainThreadExceptionHandler.uncaughtException(thread, e);
      } finally {
         DebugType.General.error("  Notifying InvokeOnMainQueue...");
         synchronized (invokeOnMainQueue) {
            invokeOnMainQueue_Invoking.addAll(invokeOnMainQueue);
            invokeOnMainQueue.clear();
         }

         PZArrayUtil.forEach(invokeOnMainQueue_Invoking, MainThreadQueueItem::notifyWaitingListeners);
      }
   }

   private static void flushInvokeQueue() {
      synchronized (invokeOnMainQueue) {
         if (!invokeOnMainQueue.isEmpty()) {
            invokeOnMainQueue_Invoking.addAll(invokeOnMainQueue);
            invokeOnMainQueue.clear();
         }
      }

      try {
         if (!invokeOnMainQueue_Invoking.isEmpty()) {
            long start = System.nanoTime();

            while (!invokeOnMainQueue_Invoking.isEmpty()) {
               MainThreadQueueItem item = invokeOnMainQueue_Invoking.removeFirst();
               item.invoke();
               long endJob = System.nanoTime();
               if (endJob - start > 1.0E7) {
                  break;
               }
            }

            for (int i = invokeOnMainQueue_Invoking.size() - 1; i >= 0; i--) {
               MainThreadQueueItem item = invokeOnMainQueue_Invoking.get(i);
               if (item.isWaiting()) {
                  while (i >= 0) {
                     MainThreadQueueItem item1 = invokeOnMainQueue_Invoking.removeFirst();
                     item1.invoke();
                     i--;
                  }
                  break;
               }
            }
         }
      } catch (Exception ex) {
         DebugType.General.printException(ex, LogSeverity.Error, "Thrown an %s: %s", new Object[]{ex.getClass().getTypeName(), ex.getMessage()});
      }
   }

   public static void invokeOnMainThread(Runnable toInvoke) throws MainThreadQueueException {
      MainThreadQueueItem queueItem = MainThreadQueueItem.alloc(toInvoke);
      queueItem.setWaiting();
      queueInvokeOnMainThread(queueItem);

      try {
         queueItem.waitUntilFinished(() -> !isCloseRequested && !GameWindow.gameThreadExited);
      } catch (InterruptedException ex) {
         DebugType.General.error("Thread Interrupted while waiting for queued item to finish:" + queueItem);
      }

      Throwable t = queueItem.getThrown();
      if (t != null) {
         throw new MainThreadQueueException(t);
      }
   }

   public static boolean invokeQueryOnMainThread(zombie.util.lambda.Invokers.Params0.Boolean.ICallback callback) {
      if (mainThread == Thread.currentThread()) {
         return callback.accept();
      }

      if (!isInitialized) {
         for (int i = 0; i < 1048576 && !isInitialized && !Thread.interrupted(); i++) {
            Thread.yield();
         }

         if (!isInitialized) {
            return false;
         }
      }

      CallbackStackItem invoker = Lambda.invokerBoolean(callback);
      invokeOnMainThread(invoker);
      boolean result = invoker.getAsBoolean();
      invoker.release();
      return result;
   }

   public static <T1> void invokeOnMainThread(T1 val1, ICallback<T1> invoker) {
      Lambda.capture(val1, invoker, (stack, lVal1, lInvoker) -> invokeOnMainThread(stack.invoker(lVal1, lInvoker)));
   }

   public static <T1, T2> void invokeOnMainThread(T1 val1, T2 val2, zombie.util.lambda.Invokers.Params2.ICallback<T1, T2> invoker) {
      Lambda.capture(val1, val2, invoker, (stack, lVal1, lVal2, lInvoker) -> invokeOnMainThread(stack.invoker(lVal1, lVal2, lInvoker)));
   }

   public static <T1, T2, T3> void invokeOnMainThread(T1 val1, T2 val2, T3 val3, zombie.util.lambda.Invokers.Params3.ICallback<T1, T2, T3> invoker) {
      Lambda.capture(val1, val2, val3, invoker, (stack, lVal1, lVal2, lVal3, lInvoker) -> invokeOnMainThread(stack.invoker(lVal1, lVal2, lVal3, lInvoker)));
   }

   public static <T1, T2, T3, T4> void invokeOnMainThread(
      T1 val1, T2 val2, T3 val3, T4 val4, zombie.util.lambda.Invokers.Params4.ICallback<T1, T2, T3, T4> invoker
   ) {
      Lambda.capture(
         val1,
         val2,
         val3,
         val4,
         invoker,
         (stack, lVal1, lVal2, lVal3, lVal4, lInvoker) -> invokeOnMainThread(stack.invoker(lVal1, lVal2, lVal3, lVal4, lInvoker))
      );
   }

   public static void queueInvokeOnMainThread(Runnable runnable) {
      queueInvokeOnMainThread(MainThreadQueueItem.alloc(runnable));
   }

   public static void queueInvokeOnMainThread(MainThreadQueueItem queueItem) {
      if (!isInitialized) {
         synchronized (m_initLock) {
            if (!isInitialized) {
               queueItem.invoke();
               return;
            }
         }
      }

      if (mainThread == Thread.currentThread()) {
         queueItem.invoke();
      } else {
         synchronized (invokeOnMainQueue) {
            invokeOnMainQueue.add(queueItem);
         }
      }
   }

   public static void shutdown() {
   }

   public static boolean isRunning() {
      return isInitialized;
   }

   public static void busyWait() {
      if (Thread.currentThread() == GameWindow.gameThread) {
         flushInvokeQueue();
      }
   }
}
