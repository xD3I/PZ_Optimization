package pzopt;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * allocOwn (mc-alloc, 2026-12-05): native reads without a MemorySegment per access. LWJGL's FFM build makes a fresh
 * segment in {@code MemoryUtil.memGet*} and {@code MemorySegment.ofBuffer} until C2 happens to scalar-replace it, which it
 * did not for the hot callers the allocation census found (HordeBatch's palette compare 8.8 MB/s, InputRecorder's pad reads
 * 2.8-10 MB/s). One segment spanning the address space, made once, reads the same bytes at absolute addresses: the
 * restricted {@code reinterpret} runs once instead of per access, and nothing is allocated.
 */
public final class AllocOwn {
   private AllocOwn() {
   }

   private static MemorySegment all;

   /** The address space as one segment (address 0, length Long.MAX_VALUE). */
   public static MemorySegment everything() {
      MemorySegment s = all;
      if (s == null) {
         s = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
         all = s;
      }
      return s;
   }

   public static byte getByte(long address) {
      return everything().get(ValueLayout.JAVA_BYTE, address);
   }

   public static float getFloat(long address) {
      return everything().get(ValueLayout.JAVA_FLOAT_UNALIGNED, address);
   }
}
