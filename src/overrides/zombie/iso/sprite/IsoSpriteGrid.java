package zombie.iso.sprite;

import zombie.UsedFromLua;

@UsedFromLua
public final class IsoSpriteGrid {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.sprite.IsoSpriteGrid"); // pzopt
   }

   private final IsoSprite[] sprites;
   private final int width;
   private final int height;
   private final int levels;

   private static final java.util.concurrent.atomic.AtomicInteger pzoptAges = new java.util.concurrent.atomic.AtomicInteger(); // pzopt: loops=L57, a number no other grid and no earlier content of this one has; a sprite keeps its place under it
   private volatile int pzoptAge = pzopt.LoopAb.L57 ? pzoptAges.incrementAndGet() : 0; // pzopt: loops=L57, a number no other grid and no earlier content of this one has; a sprite keeps its place under it

   public IsoSpriteGrid(int width, int height, int levels) {
      this.sprites = new IsoSprite[width * height * levels];
      this.width = width;
      this.height = height;
      this.levels = levels;
   }

   public IsoSpriteGrid(int width, int height) {
      this(width, height, 1);
   }

   public IsoSprite getAnchorSprite() {
      for (int i = 0; i < this.getWidth() * this.getHeight(); i++) {
         IsoSprite sprite = this.sprites[i];
         if (sprite != null) {
            return sprite;
         }
      }

      return null;
   }

   public IsoSprite getSprite(int x, int y, int z) {
      return this.isValidXYZ(x, y, z) ? this.sprites[this.getSpriteIndex(x, y, z)] : null;
   }

   public IsoSprite getSprite(int x, int y) {
      return this.getSprite(x, y, 0);
   }

   public void setSprite(int x, int y, int z, IsoSprite sprite) {
      if (this.isValidXYZ(x, y, z)) {
         this.sprites[this.getSpriteIndex(x, y, z)] = sprite;
         if (pzopt.LoopAb.L57) this.pzoptAge = pzoptAges.incrementAndGet(); // pzopt: loops=L57, after the write: a place kept under the new number was sought in the new content
      }
   }

   public void setSprite(int x, int y, IsoSprite sprite) {
      this.setSprite(x, y, 0, sprite);
   }

   public int getSpriteIndex(IsoSprite sprite) {
      if (sprite != null && pzopt.LoopAb.on(pzopt.LoopAb.I_L57)) { // pzopt: loops=L57
         return this.pzoptSpriteIndex(sprite); // pzopt: loops=L57
      } // pzopt: loops=L57
      for (int i = 0; i < this.sprites.length; i++) {
         IsoSprite sprite1 = this.sprites[i];
         if (sprite1 != null && sprite1 == sprite) {
            return i;
         }
      }

      return -1;
   }

   private int pzoptSpriteIndex(IsoSprite sprite) { // pzopt: loops=L57
         long kept = sprite.pzoptGridAt; // pzopt: loops=L57
         int age = this.pzoptAge; // pzopt: loops=L57, read once, before the search
         if ((int)(kept >>> 32) != age) { // pzopt: loops=L57
            int at = this.sprites.length - 1; // pzopt: loops=L57
            int found = -1; // pzopt: loops=L57
            for (; at >= 0; at--) if (this.sprites[at] == sprite) found = at; // pzopt: loops=L57
            sprite.pzoptGridAt = kept = (long)age << 32 | found & 0xFFFFFFFFL; // pzopt: loops=L57
         } else if (pzopt.LoopCheck.ON) { // pzopt: loops=L57
            int first = -1; // pzopt: loops=L57
            for (int i = this.sprites.length - 1; i >= 0; i--) if (this.sprites[i] == sprite) first = i; // pzopt: loops=L57
            pzopt.LoopCheck.count(pzopt.LoopAb.I_L57, first == (int)kept); // pzopt: loops=L57
         } // pzopt: loops=L57
         return (int)kept; // pzopt: loops=L57
   } // pzopt: loops=L57

   public int getSpriteGridPosX(IsoSprite sprite) {
      int index = this.getSpriteIndex(sprite);
      if (index >= 0) {
         index %= this.getWidth() * this.getHeight();
         return index % this.getWidth();
      } else {
         return -1;
      }
   }

   public int getSpriteGridPosY(IsoSprite sprite) {
      int index = this.getSpriteIndex(sprite);
      if (index >= 0) {
         index %= this.getWidth() * this.getHeight();
         return index / this.getWidth();
      } else {
         return -1;
      }
   }

   public int getSpriteGridPosZ(IsoSprite sprite) {
      int index = this.getSpriteIndex(sprite);
      return index >= 0 ? index / (this.getWidth() * this.getHeight()) : -1;
   }

   public IsoSprite getSpriteFromIndex(int index) {
      return index >= 0 && index < this.getSpriteCount() ? this.sprites[index] : null;
   }

   public int getWidth() {
      return this.width;
   }

   public int getHeight() {
      return this.height;
   }

   public int getLevels() {
      return this.levels;
   }

   public boolean validate() {
      if (this.getLevels() == 0) {
         return false;
      }

      for (int z = 0; z < this.getLevels(); z++) {
         int levelStartIndex = z * this.getWidth() * this.getHeight();
         boolean bLevelEmpty = true;

         for (int i = 0; i < this.getWidth() * this.getHeight(); i++) {
            if (this.sprites[levelStartIndex + i] != null) {
               bLevelEmpty = false;
               break;
            }
         }

         if (bLevelEmpty) {
            return false;
         }
      }

      return true;
   }

   public int getSpriteCount() {
      return this.sprites.length;
   }

   public IsoSprite[] getSprites() {
      return this.sprites;
   }

   public boolean isValidXYZ(int x, int y, int z) {
      return x >= 0 && x < this.getWidth() && y >= 0 && y < this.getHeight() && z >= 0 && z < this.getLevels();
   }

   public int getSpriteIndex(int x, int y, int z) {
      return this.isValidXYZ(x, y, z) ? x + y * this.getWidth() + z * this.getWidth() * this.getHeight() : -1;
   }
}
