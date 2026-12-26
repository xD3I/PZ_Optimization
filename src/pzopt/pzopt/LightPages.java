package pzopt;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * lightTablesTrim (2026-12-25): the game's lighting library keeps, per player, a result table for each of 64 levels, twice
 * (one is written while the other is read): 370 bytes a square over the whole 152 x 152 grid, 1,044 MB, allocated and
 * zero-filled when the world loads, whatever is built there. This hands the pages that hold only zeros back to Linux
 * (madvise MADV_DONTNEED) right after a set was created. The memory stays reserved and reads as zeros again, a page
 * comes back when something is written to it: nothing the library computes can change.
 *
 * <p>Why nothing can be writing meanwhile: the library's update thread skips a state until its byte 0xe9 is set. The
 * constructor clears it; stateEndUpdate sets it at the end of the first update that brought the player. This runs on the
 * game thread between stateBeginUpdate and that call, only while the byte is 0, and once a state.
 *
 * <p>The offsets are those of one library file (the same in Linux builds 42.20.4 to 42.23), so its SHA-256 is checked, then every
 * table's own size against the grid's. Anything else, or not Linux: off, the memory stays as the game has it.
 */
public final class LightPages {
   private LightPages() {
   }

   static final String SHA256 = "6675426d721c66cd303ec79307367eb7b37a1dafce651cce178efeb04a6bfd50";
   private static final long STATES = 0x2c5e0L; // DATA: LightingState*[4]
   private static final long BEGUN = 0xe9L; // LightingState: an update with a player in it was handed to the update thread
   private static final long[] SETS = {0x138908L, 0x13c508L}; // LightingState: ResultLevel[64], read and written
   private static final int LEVELS = 64;
   private static final long LEVEL_SIZE = 0xf0L;
   /** ResultLevel's arrays: offset of the pointer, bytes a square. The two of 144 are the lights that reach a square. */
   private static final long[][] ARRAYS = {{0xc8, 144}, {0xd0, 144}, {0x30, 4}, {0x38, 4}, {0x40, 4}, {0x48, 4}, {0x50, 4}, {0x58, 4}, {0x60, 4},
         {0x68, 4}, {0x70, 4}, {0x78, 4}, {0x80, 4}, {0x88, 4}, {0x90, 4}, {0x98, 4}, {0xa0, 4}, {0xa8, 4}, {0xb0, 4}, {0xb8, 4}, {0xc0, 4},
         {0x10, 1}, {0x18, 1}, {0x20, 1}, {0x28, 1}, {0xd8, 1}};
   static final long PAGE = 4096L;
   private static final int MADV_DONTNEED = 4;

   private static final MemorySegment MEM = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
   private static final MemorySegment ZEROS = Arena.global().allocate(PAGE, PAGE);
   private static MethodHandle madvise;
   private static final long[] done = new long[4]; // per player: the state already looked at, 0 once it has begun
   private static long states; // address of DATA; 0 = not looked up yet, -1 = off for this session

   /** LightingJNI, after stateBeginUpdate: a state that was just created gives its empty pages back. */
   public static void begun(int player, int gridWidth) {
      if (LightEngine.JAVA || !Config.LIGHT_TABLES_TRIM && !Config.DEV_LIGHT_TABLES_LOG || states < 0L || player < 0 || player > 3) {
         return;
      }
      if (states == 0L) {
         states = find();
         if (states < 0L) {
            return;
         }
      }
      long state = MEM.get(ValueLayout.JAVA_LONG, states + 8L * player);
      if (state == 0L || MEM.get(ValueLayout.JAVA_BYTE, state + BEGUN) != 0) {
         done[player] = 0L; // the next world's state may get the same address
         return;
      }
      if (done[player] == state) {
         return; // still waiting for its player
      }
      done[player] = state;
      try {
         if (Config.DEV_LIGHT_TABLES_LOG) {
            watch(state, gridWidth * 8);
         }
         if (Config.LIGHT_TABLES_TRIM) {
            trim(player, state, gridWidth * 8);
         }
      } catch (Throwable t) {
         states = -1L;
         Log.warn("lightTablesTrim: " + t + "; off");
      }
   }

   /** Bytes handed back. Every table is checked before the first page is touched. */
   static long trim(int player, long state, int squares) throws Throwable {
      long t0 = System.nanoTime();
      for (long set : SETS) {
         for (int l = 0; l < LEVELS; l++) {
            long level = state + set + l * LEVEL_SIZE;
            if (MEM.get(ValueLayout.JAVA_INT, level) != squares || MEM.get(ValueLayout.JAVA_INT, level + 4) != squares) {
               throw new IllegalStateException("a light table is not " + squares + " squares wide");
            }
         }
      }
      long n = (long) squares * squares, all = 0L, freed = 0L;
      for (long set : SETS) {
         for (int l = 0; l < LEVELS; l++) {
            for (long[] a : ARRAYS) {
               all += n * a[1];
               freed += release(MEM.get(ValueLayout.JAVA_LONG, state + set + l * LEVEL_SIZE + a[0]), n * a[1]);
            }
         }
      }
      Log.info("lightTablesTrim: player " + player + ": " + (freed >> 20) + " of " + (all >> 20) + " MB of empty light tables given back in "
            + (System.nanoTime() - t0) / 1_000_000L + " ms");
      return freed;
   }

   /** devLightTablesLog: every 5 s how much of the tables is in memory (the big arrays, the small ones), per level those that are. */
   private static void watch(long state, int squares) {
      long n = (long) squares * squares;
      long[][] at = new long[2 * LEVELS][ARRAYS.length];
      for (int l = 0; l < at.length; l++) {
         for (int a = 0; a < ARRAYS.length; a++) {
            at[l][a] = MEM.get(ValueLayout.JAVA_LONG, state + SETS[l / LEVELS] + l % LEVELS * LEVEL_SIZE + ARRAYS[a][0]);
         }
      }
      Thread t = new Thread(() -> {
         try (java.io.RandomAccessFile map = new java.io.RandomAccessFile("/proc/self/pagemap", "r")) {
            while (true) {
               long big = 0L, small = 0L, swapped = 0L;
               StringBuilder levels = new StringBuilder();
               for (int l = 0; l < at.length; l++) {
                  long level = 0L;
                  for (int a = 0; a < ARRAYS.length; a++) {
                     long first = at[l][a] + PAGE - 1L >> 12, pages = (at[l][a] + n * ARRAYS[a][1] >> 12) - first;
                     byte[] b = new byte[(int) pages * 8];
                     map.seek(first * 8L);
                     map.readFully(b);
                     long in = 0L;
                     for (int i = 7; i < b.length; i += 8) { // little endian: bit 63 present, 62 swapped
                        in += b[i] >>> 7 & 1;
                        swapped += b[i] >>> 6 & 1;
                     }
                     if (a < 2) {
                        big += in;
                     } else {
                        small += in;
                     }
                     level += in;
                  }
                  if (level >= 256L) {
                     levels.append(' ').append(l / LEVELS).append(':').append(l % LEVELS - 32).append('=').append(level >> 8);
                  }
               }
               String huge = Files.readAllLines(Path.of("/proc/self/smaps_rollup")).stream().filter(x -> x.startsWith("AnonHuge")).findFirst().orElse("");
               Log.info("light tables in memory: big " + (big >> 8) + " small " + (small >> 8) + " swapped " + (swapped >> 8) + " MB, " + huge.replaceAll("\\s+", " ")
                     + " epoch_ms=" + System.currentTimeMillis() + " MB by set:level" + levels);
               Thread.sleep(5000L);
            }
         } catch (Throwable e) {
            Log.warn("devLightTablesLog: " + e);
         }
      }, "pzopt-light-tables-log");
      t.setDaemon(true);
      t.start();
   }

   /** Gives the whole pages inside [address, address + bytes) that hold only zeros back; the bytes released. */
   static long release(long address, long bytes) throws Throwable {
      long end = address + bytes & -PAGE, freed = 0L, from = -1L;
      if (address == 0L) {
         return 0L;
      }
      for (long p = address + PAGE - 1L & -PAGE; p <= end; p += PAGE) {
         boolean empty = p < end && MemorySegment.mismatch(MEM, p, p + PAGE, ZEROS, 0L, PAGE) < 0L;
         if (empty && from < 0L) {
            from = p;
         } else if (!empty && from >= 0L) {
            if ((int) madvise().invokeExact(from, p - from, MADV_DONTNEED) == 0) {
               freed += p - from;
            }
            from = -1L;
         }
      }
      return freed;
   }

   private static MethodHandle madvise() {
      if (madvise == null) {
         Linker l = Linker.nativeLinker();
         madvise = l.downcallHandle(l.defaultLookup().find("madvise").orElseThrow(),
               FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));
      }
      return madvise;
   }

   /** The address of the loaded library's state pointers, -1 when this is not the library the offsets are from. */
   static long find() {
      if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux") || !"amd64".equals(System.getProperty("os.arch"))) {
         return -1L;
      }
      try {
         for (String line : Files.readAllLines(Path.of("/proc/self/maps"))) {
            // start-end perms offset dev inode path
            String[] f = line.split("\\s+", 6);
            if (f.length < 6 || !f[5].endsWith("/libLighting64.so") || Long.parseLong(f[2], 16) != 0L) {
               continue;
            }
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(f[5]))));
            if (!SHA256.equals(sha)) {
               Log.info("lightTablesTrim: another lighting library (" + sha.substring(0, 12) + "), its tables stay as they are");
               return -1L;
            }
            if (pageSize() != PAGE) {
               return -1L;
            }
            return Long.parseUnsignedLong(f[0].substring(0, f[0].indexOf('-')), 16) + STATES;
         }
         Log.info("lightTablesTrim: no lighting library found in memory; off");
      } catch (Throwable t) {
         Log.warn("lightTablesTrim: " + t + "; off");
      }
      return -1L;
   }

   private static int pageSize() throws Throwable {
      Linker l = Linker.nativeLinker();
      return (int) l.downcallHandle(l.defaultLookup().find("getpagesize").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT)).invokeExact();
   }
}
