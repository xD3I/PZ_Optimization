package pzopt;

import java.lang.reflect.Field;
import java.util.ArrayList;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

/** A world of one loaded chunk at 0, 0 for the loop tests: the game's own cell and chunk map, made without their constructors. */
final class LoopWorld {
   static final sun.misc.Unsafe UNSAFE = unsafe();
   final IsoChunk chunk = make(IsoChunk.class);
   final IsoCell cell = make(IsoCell.class);

   LoopWorld(int min, int max) {
      IsoChunkMap map = make(IsoChunkMap.class);
      IsoChunk[] chunks = new IsoChunk[IsoChunkMap.chunkGridWidth * IsoChunkMap.chunkGridWidth];
      chunks[0] = this.chunk;
      put(map, "chunksSwapA", chunks);
      put(map, "chunksSwapB", chunks);
      map.worldX = map.worldY = IsoChunkMap.chunkGridWidth / 2; // the chunk at 0, 0 is the map's first
      this.chunk.loaded = true;
      this.levels(min, max);
      put(this.cell, "chunkMap", new IsoChunkMap[] {map, map, map, map});
      IsoWorld world = make(IsoWorld.class);
      world.currentCell = this.cell;
      IsoWorld.instance = world;
      Check.check(this.cell.getGridSquare(3, 4, min) == this.square(3, 4, min) && this.cell.getGridSquare(3, 4, max + 1) == null, "a world of one chunk");
   }

   void levels(int min, int max) {
      this.chunk.minLevel = min;
      this.chunk.maxLevel = max;
      this.chunk.squares = new IsoGridSquare[max - min + 1][64];
      for (int z = min; z <= max; z++) {
         for (int i = 0; i < 64; i++) {
            this.chunk.squares[z - min][i] = this.newSquare(i & 7, i >> 3, z);
         }
      }
   }

   IsoGridSquare square(int x, int y, int z) {
      return this.chunk.squares[z - this.chunk.minLevel][y * 8 + x];
   }

   IsoGridSquare newSquare(int x, int y, int z) {
      IsoGridSquare s = make(IsoGridSquare.class);
      s.x = x;
      s.y = y;
      s.z = z;
      s.chunk = this.chunk;
      put(s, "objects", new ArrayList<>());
      return s;
   }

   @SuppressWarnings("unchecked")
   static <T> T make(Class<T> c) {
      try {
         return (T)UNSAFE.allocateInstance(c);
      } catch (InstantiationException e) {
         throw new IllegalStateException(e);
      }
   }

   static void put(Object o, String name, Object value) {
      for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
         try {
            UNSAFE.putObject(o, UNSAFE.objectFieldOffset(c.getDeclaredField(name)), value);
            return;
         } catch (NoSuchFieldException e) {
            // in a class above
         }
      }
      throw new IllegalStateException("no field " + name);
   }

   private static sun.misc.Unsafe unsafe() {
      try {
         Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
         f.setAccessible(true);
         return (sun.misc.Unsafe)f.get(null);
      } catch (ReflectiveOperationException e) {
         throw new IllegalStateException(e);
      }
   }
}
