package pzopt;

import java.io.PrintWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Dev rig ({@code devSoundMeter}): what comes out of the game's mix, for machines where the harness cannot record it (the Mac). FMOD's own level meter on the
 * last unit of the master bus, read on a thread of ours about twice a mixed block; one line a block into {@code pzopt-mix.out}: the time, FMOD's sample clock
 * (against the wall clock: dropouts), level and highest sample of the first two channels behind the limiter, what FMOD says of its own CPU use.
 * No wav: a unit with a callback of ours is not possible, FMOD's mixer thread has too small a stack for the JVM (it aborts with "Could not attach
 * thread for upcall", tried 2026-12-20).
 */
final class MixMeter {
   private static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;
   private static final ValueLayout.OfInt I = ValueLayout.JAVA_INT;
   private static final ValueLayout.OfLong P = ValueLayout.JAVA_LONG;
   static volatile boolean stop;

   private MixMeter() {
   }

   /** In the game: {@code Zomboid/pzopt-mix.out}, whole once the game has quit. */
   static void startGame() {
      try {
         long master = fmod.javafmod.FMOD_System_GetMasterChannelGroup();
         FmodCore f = new FmodCore(null, null);
         f.systemOf(master);
         Thread t = start(f, master, Path.of(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-mix.out"));
         Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            stop = true;
            try {
               t.join(500);
            } catch (InterruptedException e) {
               Thread.currentThread().interrupt();
            }
         }, "pzopt-sound-meter-stop"));
      } catch (Throwable e) {
         Log.warn("sound meter: " + e);
      }
   }

   /** {@code f}: an own one, nobody else's scratch memory. */
   static Thread start(FmodCore f, long master, Path file) {
      Thread t = new Thread(() -> {
         try {
            run(f, master, file);
         } catch (Throwable e) {
            Log.warn("sound meter: " + e);
         }
      }, "pzopt-sound-meter");
      t.setDaemon(true);
      t.start();
      return t;
   }

   private static void run(FmodCore f, long master, Path file) throws Throwable {
      var A = ValueLayout.ADDRESS;
      MethodHandle enable = f.c("FMOD_DSP_SetMeteringEnabled", P, I, I), read = f.c("FMOD_DSP_GetMeteringInfo", P, A, A), clock = f.c("FMOD_ChannelGroup_GetDSPClock", P, A, A), cpu = f.c("FMOD_System_GetCPUUsage", P, A),
            playing = f.c("FMOD_System_GetChannelsPlaying", P, A, A);
      MemorySegment m = Arena.global().allocate(272, 8), c = Arena.global().allocate(8, 8), u = Arena.global().allocate(32, 8), n = Arena.global().allocate(8, 8);
      long dsp = 0, last = -1;
      int[] format = f.mixFormat();
      try (PrintWriter o = new PrintWriter(Files.newBufferedWriter(file))) {
         o.println("# mix " + format[0] + " Hz, speaker mode " + format[1]);
         o.println("epoch_ms,nano_ms,samples,channels,rms_l,rms_r,peak_l,peak_r,peak_other,cpu_mix,cpu_update,cpu_conv,voices,real");
         while (!stop) {
            long head = f.dspAt(master, 0); // the output end; the limiter may come later
            if (head != dsp) {
               dsp = head;
               f.ok("SetMeteringEnabled", (int) enable.invokeExact(dsp, 0, 1));
            }
            if ((int) clock.invokeExact(master, c, MemorySegment.NULL) == 0 && c.get(P, 0) != last && (int) read.invokeExact(dsp, MemorySegment.NULL, m) == 0) {
               last = c.get(P, 0);
               int ch = m.get(ValueLayout.JAVA_SHORT, 260);
               float other = 0;
               for (int i = 2; i < Math.min(32, ch); i++) {
                  other = Math.max(other, m.get(F, 4 + i * 4L));
               }
               int e = (int) cpu.invokeExact(f.system, u), v = (int) playing.invokeExact(f.system, n, n.asSlice(4));
               o.printf(Locale.ROOT, "%d,%.2f,%d,%d,%.5f,%.5f,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f,%d,%d%n", System.currentTimeMillis(), System.nanoTime() / 1e6, last, ch, m.get(F, 132), m.get(F, 136), m.get(F, 4), m.get(F, 8), other,
                     u.get(F, 0), u.get(F, 12), u.get(F, 16) + u.get(F, 20), n.get(I, 0), n.get(I, 4));
            }
            Thread.sleep(8);
         }
      }
   }
}
