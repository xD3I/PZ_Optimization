package zombie.util.io;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentLinkedDeque;
import zombie.core.utils.Bits;
import zombie.debug.DebugLog;

public final class BitHeader {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.util.io.BitHeader");
   }

   private static final ConcurrentLinkedDeque<BitHeader.BitHeaderByte> pool_byte = pzopt.Ds.STREAM_POOLS ? null : new ConcurrentLinkedDeque<>(); // pzopt: dsStreamPools
   private static final pzopt.ds.LocalPool<BitHeader.BitHeaderByte> pzopt_byte = pzopt.Ds.STREAM_POOLS ? new pzopt.ds.LocalPool<>() : null; // pzopt: dsStreamPools
   private static final ConcurrentLinkedDeque<BitHeader.BitHeaderShort> pool_short = pzopt.Ds.STREAM_POOLS ? null : new ConcurrentLinkedDeque<>(); // pzopt: dsStreamPools
   private static final pzopt.ds.LocalPool<BitHeader.BitHeaderShort> pzopt_short = pzopt.Ds.STREAM_POOLS ? new pzopt.ds.LocalPool<>() : null; // pzopt: dsStreamPools
   private static final ConcurrentLinkedDeque<BitHeader.BitHeaderInt> pool_int = pzopt.Ds.STREAM_POOLS ? null : new ConcurrentLinkedDeque<>(); // pzopt: dsStreamPools
   private static final pzopt.ds.LocalPool<BitHeader.BitHeaderInt> pzopt_int = pzopt.Ds.STREAM_POOLS ? new pzopt.ds.LocalPool<>() : null; // pzopt: dsStreamPools
   private static final ConcurrentLinkedDeque<BitHeader.BitHeaderLong> pool_long = pzopt.Ds.STREAM_POOLS ? null : new ConcurrentLinkedDeque<>(); // pzopt: dsStreamPools
   private static final pzopt.ds.LocalPool<BitHeader.BitHeaderLong> pzopt_long = pzopt.Ds.STREAM_POOLS ? new pzopt.ds.LocalPool<>() : null; // pzopt: dsStreamPools
   public static final boolean DEBUG = true;

   private static BitHeader.BitHeaderBase getHeader(BitHeader.HeaderSize type, ByteBuffer buffer, boolean isWrite) {
      if (type == BitHeader.HeaderSize.Byte) {
         BitHeader.BitHeaderByte header = pzopt.Ds.STREAM_POOLS ? pzopt_byte.poll() : pool_byte.poll(); // pzopt
         if (header == null) {
            header = new BitHeader.BitHeaderByte();
         }

         header.setBuffer(buffer);
         header.setWrite(isWrite);
         return header;
      } else if (type == BitHeader.HeaderSize.Short) {
         BitHeader.BitHeaderShort header = pzopt.Ds.STREAM_POOLS ? pzopt_short.poll() : pool_short.poll(); // pzopt
         if (header == null) {
            header = new BitHeader.BitHeaderShort();
         }

         header.setBuffer(buffer);
         header.setWrite(isWrite);
         return header;
      } else if (type == BitHeader.HeaderSize.Integer) {
         BitHeader.BitHeaderInt header = pzopt.Ds.STREAM_POOLS ? pzopt_int.poll() : pool_int.poll(); // pzopt
         if (header == null) {
            header = new BitHeader.BitHeaderInt();
         }

         header.setBuffer(buffer);
         header.setWrite(isWrite);
         return header;
      } else if (type == BitHeader.HeaderSize.Long) {
         BitHeader.BitHeaderLong header = pzopt.Ds.STREAM_POOLS ? pzopt_long.poll() : pool_long.poll(); // pzopt
         if (header == null) {
            header = new BitHeader.BitHeaderLong();
         }

         header.setBuffer(buffer);
         header.setWrite(isWrite);
         return header;
      } else {
         return null;
      }
   }

   private BitHeader() {
   }

   public static void debug_print() {
      DebugLog.log("*********************************************");
      DebugLog.log("ByteHeader = " + (pzopt.Ds.STREAM_POOLS ? pzopt_byte.size() : pool_byte.size())); // pzopt
      DebugLog.log("ShortHeader = " + (pzopt.Ds.STREAM_POOLS ? pzopt_short.size() : pool_short.size())); // pzopt
      DebugLog.log("IntHeader = " + (pzopt.Ds.STREAM_POOLS ? pzopt_int.size() : pool_int.size())); // pzopt
      DebugLog.log("LongHeader = " + (pzopt.Ds.STREAM_POOLS ? pzopt_long.size() : pool_long.size())); // pzopt
   }

   public static BitHeaderWrite allocWrite(BitHeader.HeaderSize size, ByteBuffer buffer) {
      return allocWrite(size, buffer, false);
   }

   public static BitHeaderWrite allocWrite(BitHeader.HeaderSize size, ByteBuffer buffer, boolean allocOnly) {
      BitHeaderWrite header = getHeader(size, buffer, true);
      if (!allocOnly) {
         header.create();
      }

      return header;
   }

   public static BitHeaderRead allocRead(BitHeader.HeaderSize size, ByteBuffer buffer) {
      return allocRead(size, buffer, false);
   }

   public static BitHeaderRead allocRead(BitHeader.HeaderSize size, ByteBuffer buffer, boolean allocOnly) {
      BitHeaderRead header = getHeader(size, buffer, false);
      if (!allocOnly) {
         header.read();
      }

      return header;
   }

   public abstract static class BitHeaderBase implements BitHeaderRead, BitHeaderWrite {
      protected boolean isWrite;
      protected ByteBuffer buffer;
      protected int startPos = -1;

      protected void setBuffer(ByteBuffer buffer) {
         this.buffer = buffer;
      }

      protected void setWrite(boolean isWrite) {
         this.isWrite = isWrite;
      }

      public int getStartPosition() {
         return this.startPos;
      }

      protected void reset() {
         this.buffer = null;
         this.isWrite = false;
         this.startPos = -1;
         this.reset_header();
      }

      public abstract int getLen();

      public abstract void release();

      protected abstract void reset_header();

      protected abstract void write_header();

      protected abstract void read_header();

      protected abstract void addflags_header(int var1);

      protected abstract void addflags_header(long var1);

      protected abstract boolean hasflags_header(int var1);

      protected abstract boolean hasflags_header(long var1);

      protected abstract boolean equals_header(int var1);

      protected abstract boolean equals_header(long var1);

      public void create() {
         if (this.isWrite) {
            this.startPos = this.buffer.position();
            this.reset_header();
            this.write_header();
         } else {
            throw new RuntimeException("BitHeader -> Cannot write to a non write Header.");
         }
      }

      public void write() {
         if (this.isWrite) {
            int curPos = this.buffer.position();
            this.buffer.position(this.startPos);
            this.write_header();
            this.buffer.position(curPos);
         } else {
            throw new RuntimeException("BitHeader -> Cannot write to a non write Header.");
         }
      }

      public void read() {
         if (!this.isWrite) {
            this.startPos = this.buffer.position();
            this.read_header();
         } else {
            throw new RuntimeException("BitHeader -> Cannot read from a non read Header.");
         }
      }

      public void addFlags(int flags) {
         if (this.isWrite) {
            this.addflags_header(flags);
         } else {
            throw new RuntimeException("BitHeader -> Cannot set bits on a non write Header.");
         }
      }

      public void addFlags(long flags) {
         if (this.isWrite) {
            this.addflags_header(flags);
         } else {
            throw new RuntimeException("BitHeader -> Cannot set bits on a non write Header.");
         }
      }

      public boolean hasFlags(int flags) {
         return this.hasflags_header(flags);
      }

      public boolean hasFlags(long flags) {
         return this.hasflags_header(flags);
      }

      public boolean equals(int flags) {
         return this.equals_header(flags);
      }

      public boolean equals(long flags) {
         return this.equals_header(flags);
      }
   }

   public static class BitHeaderByte extends BitHeader.BitHeaderBase {
      private byte header;

      private BitHeaderByte() {
      }

      @Override
      public void release() {
         this.reset();
         if (pzopt.Ds.STREAM_POOLS) BitHeader.pzopt_byte.offer(this); else // pzopt
         BitHeader.pool_byte.offer(this);
      }

      @Override
      public int getLen() {
         return Bits.getLen(this.header);
      }

      @Override
      protected void reset_header() {
         this.header = 0;
      }

      @Override
      protected void write_header() {
         this.buffer.put(this.header);
      }

      @Override
      protected void read_header() {
         this.header = this.buffer.get();
      }

      @Override
      protected void addflags_header(int flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected void addflags_header(long flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(int flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(long flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean equals_header(int flags) {
         return this.header == flags;
      }

      @Override
      protected boolean equals_header(long flags) {
         return this.header == flags;
      }
   }

   public static class BitHeaderInt extends BitHeader.BitHeaderBase {
      private int header;

      private BitHeaderInt() {
      }

      @Override
      public void release() {
         this.reset();
         if (pzopt.Ds.STREAM_POOLS) BitHeader.pzopt_int.offer(this); else // pzopt
         BitHeader.pool_int.offer(this);
      }

      @Override
      public int getLen() {
         return Bits.getLen(this.header);
      }

      @Override
      protected void reset_header() {
         this.header = 0;
      }

      @Override
      protected void write_header() {
         this.buffer.putInt(this.header);
      }

      @Override
      protected void read_header() {
         this.header = this.buffer.getInt();
      }

      @Override
      protected void addflags_header(int flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected void addflags_header(long flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(int flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(long flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean equals_header(int flags) {
         return this.header == flags;
      }

      @Override
      protected boolean equals_header(long flags) {
         return this.header == flags;
      }
   }

   public static class BitHeaderLong extends BitHeader.BitHeaderBase {
      private long header;

      private BitHeaderLong() {
      }

      @Override
      public void release() {
         this.reset();
         if (pzopt.Ds.STREAM_POOLS) BitHeader.pzopt_long.offer(this); else // pzopt
         BitHeader.pool_long.offer(this);
      }

      @Override
      public int getLen() {
         return Bits.getLen(this.header);
      }

      @Override
      protected void reset_header() {
         this.header = 0L;
      }

      @Override
      protected void write_header() {
         this.buffer.putLong(this.header);
      }

      @Override
      protected void read_header() {
         this.header = this.buffer.getLong();
      }

      @Override
      protected void addflags_header(int flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected void addflags_header(long flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(int flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(long flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean equals_header(int flags) {
         return this.header == flags;
      }

      @Override
      protected boolean equals_header(long flags) {
         return this.header == flags;
      }
   }

   public static class BitHeaderShort extends BitHeader.BitHeaderBase {
      private short header;

      private BitHeaderShort() {
      }

      @Override
      public void release() {
         this.reset();
         if (pzopt.Ds.STREAM_POOLS) BitHeader.pzopt_short.offer(this); else // pzopt
         BitHeader.pool_short.offer(this);
      }

      @Override
      public int getLen() {
         return Bits.getLen(this.header);
      }

      @Override
      protected void reset_header() {
         this.header = 0;
      }

      @Override
      protected void write_header() {
         this.buffer.putShort(this.header);
      }

      @Override
      protected void read_header() {
         this.header = this.buffer.getShort();
      }

      @Override
      protected void addflags_header(int flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected void addflags_header(long flags) {
         this.header = Bits.addFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(int flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean hasflags_header(long flags) {
         return Bits.hasFlags(this.header, flags);
      }

      @Override
      protected boolean equals_header(int flags) {
         return this.header == flags;
      }

      @Override
      protected boolean equals_header(long flags) {
         return this.header == flags;
      }
   }

   public enum HeaderSize {
      Byte,
      Short,
      Integer,
      Long;
   }
}
