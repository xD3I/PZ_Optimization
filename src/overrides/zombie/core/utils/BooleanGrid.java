package zombie.core.utils;

import java.io.Serializable;
import java.nio.ByteBuffer;
import java.util.Arrays;

public class BooleanGrid implements Serializable, Cloneable {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.utils.BooleanGrid"); // pzopt
   }

   private static final long serialVersionUID = 1L;
   private final int width;
   private final int height;
   private final int bitWidth;
   private final int[] value;

   public BooleanGrid(int width, int height) {
      this.bitWidth = width;
      this.width = width / 32 + (width % 32 != 0 ? 1 : 0);
      this.height = height;
      this.value = new int[this.width * this.height];
   }

   public BooleanGrid clone() throws CloneNotSupportedException {
      BooleanGrid ret = new BooleanGrid(this.bitWidth, this.height);
      System.arraycopy(this.value, 0, ret.value, 0, this.value.length);
      return ret;
   }

   public void copy(BooleanGrid src) {
      if (src.bitWidth != this.bitWidth || src.height != this.height) {
         throw new IllegalArgumentException("src must be same size as this: " + String.valueOf(src) + " cannot be copied into " + String.valueOf(this));
      }
      System.arraycopy(src.value, 0, this.value, 0, src.value.length);
   }

   public void clear() {
      Arrays.fill(this.value, 0);
   }

   public void fill() {
      Arrays.fill(this.value, -1);
   }

   private int getIndex(int x, int y) {
      if (x < 0 || y < 0 || x >= this.width || y >= this.height) {
         return -1;
      }
      return x + y * this.width;
   }

   public boolean getValue(int x, int y) {
      if (x >= this.bitWidth || x < 0 || y >= this.height || y < 0) {
         return false;
      }
      int xx = x / 32;
      int xxx = 1 << (x & 0x1F);
      int idx = this.getIndex(xx, y);
      if (idx == -1) {
         return false;
      }
      int v = this.value[idx];
      return (v & xxx) != 0;
   }

   /** pzopt: loops=B2, 32 values of a row from any x on; what lies outside the grid is false, as in getValue. */
   private int pzoptBits(int x, int y) { // pzopt: loops=B2
      int word = x >> 5, shift = x & 31; // pzopt: loops=B2
      int low = this.pzoptWord(word, y); // pzopt: loops=B2
      return shift == 0 ? low : low >>> shift | this.pzoptWord(word + 1, y) << 32 - shift; // pzopt: loops=B2
   } // pzopt: loops=B2

   private int pzoptWord(int word, int y) { // pzopt: loops=B2
      if (word < 0 || word >= this.width) return 0; // pzopt: loops=B2
      int v = this.value[y * this.width + word]; // pzopt: loops=B2
      return word == this.width - 1 && (this.bitWidth & 31) != 0 ? v & (1 << (this.bitWidth & 31)) - 1 : v; // pzopt: loops=B2
   } // pzopt: loops=B2

   /** pzopt: loops=B2, this new, empty grid takes the rectangle of {@code src} that starts at (x, y). */
   public void pzoptCopy(BooleanGrid src, int x, int y) { // pzopt: loops=B2
      int tail = (this.bitWidth & 31) != 0 ? (1 << (this.bitWidth & 31)) - 1 : -1; // pzopt: loops=B2
      for (int row = Math.max(0, -y), end = Math.min(this.height, src.height - y); row < end; row++) { // pzopt: loops=B2
         for (int word = 0; word < this.width; word++) { // pzopt: loops=B2
            this.value[row * this.width + word] = src.pzoptBits(x + word * 32, y + row) & (word == this.width - 1 ? tail : -1); // pzopt: loops=B2
         } // pzopt: loops=B2
      } // pzopt: loops=B2
   } // pzopt: loops=B2

   public void setValue(int x, int y, boolean newValue) {
      if (x >= this.bitWidth || x < 0 || y >= this.height || y < 0) {
         return;
      }
      int xx = x / 32;
      int xxx = 1 << (x & 0x1F);
      int idx = this.getIndex(xx, y);
      if (idx == -1) {
         return;
      }
      if (newValue) {
         this.value[idx] |= xxx; // pzopt: decompiler fix, one array read as in the jar
      } else {
         this.value[idx] &= ~xxx; // pzopt: decompiler fix, one array read as in the jar
      }
   }

   public final int getWidth() {
      return this.width;
   }

   public final int getHeight() {
      return this.height;
   }

   public String toString() {
      return "BooleanGrid [width=" + this.width + ", height=" + this.height + ", bitWidth=" + this.bitWidth + "]";
   }

   public void LoadFromByteBuffer(ByteBuffer cache) {
      int w = this.width * this.height;
      for (int x = 0; x < w; ++x) {
         this.value[x] = cache.getInt();
      }
   }

   public void PutToByteBuffer(ByteBuffer cache) {
      int w = this.width * this.height;
      for (int x = 0; x < w; ++x) {
         cache.putInt(this.value[x]);
      }
   }

   /** pzopt: B599, the range asked once. */
   public boolean pzoptBr599p_getValue(int x, int y) {
      int at = x >> 5;
      return (x | y) >= 0 && x < this.bitWidth && y < this.height && at < this.width && (this.value[at + y * this.width] & 1 << x) != 0;
   }

   /** pzopt: B599 */
   public void pzoptBr599_setValue(int x, int y, boolean newValue) {
      int at = x >> 5;
      if ((x | y) >= 0 && x < this.bitWidth && y < this.height && at < this.width) {
         at += y * this.width;
         this.value[at] = newValue ? this.value[at] | 1 << x : this.value[at] & ~(1 << x);
      }
   }

   public void pzoptBr599c_setValue(int x, int y, boolean newValue) { // pzopt: check, the word the game leaves is the one ours would write
      int at = x >> 5;
      boolean in = (x | y) >= 0 && x < this.bitWidth && y < this.height && at < this.width;
      at += y * this.width;
      int ours = in ? newValue ? this.value[at] | 1 << x : this.value[at] & ~(1 << x) : 0;
      this.pzoptStock_setValue(x, y, newValue);
      if (in) {
         pzopt.Br.check(599, ours, this.value[at]);
      }
   }

   public void pzoptStock_setValue(int x, int y, boolean newValue) { // pzopt
      throw new IllegalStateException();
   }

}

