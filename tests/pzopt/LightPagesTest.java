package pzopt;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;

// test.sh: alone (reads this process's memory use)
/**
 * lightTablesTrim: only pages that hold nothing but zeros are handed back, what is written stays, and a released page
 * works again; then the same on the game's own lighting library, a real state made by its own stateBeginUpdate.
 */
public class LightPagesTest {
   private static final MemorySegment MEM = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);

   public static void main(String[] args) throws Throwable {
      if (!System.getProperty("os.name").toLowerCase().contains("linux") || !"amd64".equals(System.getProperty("os.arch"))) {
         System.out.println("LightPagesTest: Linux x86-64 only, skipped");
         return;
      }
      System.setProperty("pzopt.lightTablesTrim", "true");
      Linker l = Linker.nativeLinker();
      MethodHandle malloc = l.downcallHandle(l.defaultLookup().find("malloc").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
      int pages = 65536; // 256 MB: rss() is the whole process, the JVM's own few MB more or less must not decide (16 MB failed once, 2026-12-26)
      long bytes = pages * 4096L + 100L;
      long p = (long) malloc.invokeExact(bytes);
      MEM.asSlice(p, bytes).fill((byte) 0);
      // a byte at each edge of the block and one inside, on otherwise empty pages
      long[] marks = {p, p + 5L * 4096L + 7L, p + 2000L * 4096L, p + bytes - 1L};
      for (long m : marks) {
         MEM.set(ValueLayout.JAVA_BYTE, m, (byte) 7);
      }
      long before = rss(), freed = LightPages.release(p, bytes), after = rss();
      Check.check(freed <= (pages - 2L) * 4096L && freed >= (pages - 6L) * 4096L, "all but the written pages released: " + freed);
      Check.check(before - after > freed * 8 / 10, "the memory is back with the system: " + (before - after) + " of " + freed);
      long sum = 0L;
      for (long a = p; a < p + bytes; a++) {
         sum += MEM.get(ValueLayout.JAVA_BYTE, a);
      }
      Check.check(sum == 7L * marks.length, "what was written is still there, the rest reads zero: " + sum);
      MEM.set(ValueLayout.JAVA_INT, p + 3000L * 4096L, 42);
      Check.check(MEM.get(ValueLayout.JAVA_INT, p + 3000L * 4096L) == 42, "a released page takes a write again");
      Check.check(LightPages.release(p + 1L, 4000L) == 0L, "a block without a whole page is left alone");

      Path lib = Path.of(System.getenv().getOrDefault("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid"), "natives", "libLighting64.so");
      if (!Files.isRegularFile(lib)) {
         System.out.println("LightPagesTest: no " + lib + ", the library part skipped");
         return;
      }
      SymbolLookup lighting = SymbolLookup.libraryLookup(lib, Arena.global());
      FunctionDescriptor five = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
      FunctionDescriptor none = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
      String jni = "Java_zombie_iso_LightingJNI_";
      MethodHandle begin = l.downcallHandle(lighting.find(jni + "stateBeginUpdate").orElseThrow(), five);
      MethodHandle end = l.downcallHandle(lighting.find(jni + "stateEndUpdate").orElseThrow(), none);
      MethodHandle destroy = l.downcallHandle(lighting.find(jni + "destroy").orElseThrow(), none);
      long states = LightPages.find();
      Check.check(states > 0L, "the installed lighting library is the known one (another: read its layout again, LightPages)");
      begin.invokeExact(0L, 0L, 0, 100, 200, 19, 19); // env, class: only read for the error text
      long state = MEM.get(ValueLayout.JAVA_LONG, states);
      Check.check(state != 0L && MEM.get(ValueLayout.JAVA_BYTE, state + 0xe9L) == 0, "a new state has not begun");
      long full = rss();
      long wrong = 0L;
      try {
         LightPages.trim(0, state, 104);
      } catch (IllegalStateException e) {
         wrong = 1L;
      }
      Check.check(wrong == 1L && Math.abs(rss() - full) < 8L << 20, "another grid size than expected: nothing touched");
      LightPages.begun(0, 19);
      long left = full - rss();
      System.out.println("LightPagesTest: one state " + (full >> 20) + " MB resident in all, " + (left >> 20) + " MB given back");
      Check.check(left > 700L << 20, "most of the tables' memory is back: " + (left >> 20) + " MB");
      end.invokeExact(0L, 0L);
      Check.check(MEM.get(ValueLayout.JAVA_BYTE, state + 0xe9L) == 0, "an update without a player does not start the state");
      long t = System.nanoTime();
      for (int i = 0; i < 100; i++) {
         begin.invokeExact(0L, 0L, 0, 100, 200, 19, 19);
         LightPages.begun(0, 19);
         end.invokeExact(0L, 0L);
      }
      Check.check(System.nanoTime() - t < 100_000_000L, "a state is looked through once, not at every update until its player comes: " + (System.nanoTime() - t) / 1000L + " us");
      MEM.set(ValueLayout.JAVA_BYTE, state + 0xe9L, (byte) 1); // what the first update with a player does
      LightPages.begun(0, 19);
      destroy.invokeExact(0L, 0L);
      Check.check(MEM.get(ValueLayout.JAVA_LONG, states) == 0L, "the library frees the trimmed tables as its own");
      // a second world
      begin.invokeExact(0L, 0L, 0, 100, 200, 19, 19);
      full = rss();
      LightPages.begun(0, 19);
      Check.check(full - rss() > 700L << 20, "the next world's tables too");
   }

   private static long rss() throws Exception {
      return Long.parseLong(Files.readString(Path.of("/proc/self/statm")).split(" ")[1]) * 4096L;
   }
}
