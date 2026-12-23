package zombie.core.opengl;

import java.util.ArrayDeque;
import org.joml.Matrix4f;
import zombie.core.Core;
import zombie.popman.ObjectPool;

public final class MatrixStack {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.opengl.MatrixStack");
   }

   private final int mode;
   private final ArrayDeque<Matrix4f> matrices = pzopt.Ds.MATRIX_STACKS ? null : new ArrayDeque<>(); // pzopt: dsMatrixStacks
   private final pzopt.ds.ArrayPile<Matrix4f> pzoptMatrices = pzopt.Ds.MATRIX_STACKS ? new pzopt.ds.ArrayPile<>() : null; // pzopt: dsMatrixStacks
   private final ObjectPool<Matrix4f> pool = new ObjectPool<>(Matrix4f::new, "MatrixStack.pool");

   public MatrixStack(int id) {
      this.mode = id;
   }

   public Matrix4f alloc() {
      if (Core.debug && Thread.currentThread() != RenderThread.renderThread) {
         boolean var1 = true;
      }

      return this.pool.alloc();
   }

   public void release(Matrix4f matrix) {
      this.pool.release(matrix);
   }

   public void push(Matrix4f m) {
      if (Core.debug && Thread.currentThread() != RenderThread.renderThread) {
         boolean var2 = true;
      }

      if (pzopt.Ds.MATRIX_STACKS) this.pzoptMatrices.push(m); else // pzopt
      this.matrices.push(m);
   }

   public void pop() {
      if (Core.debug && Thread.currentThread() != RenderThread.renderThread) {
         boolean m = true;
      }

      Matrix4f m = pzopt.Ds.MATRIX_STACKS ? this.pzoptMatrices.pop() : this.matrices.pop(); // pzopt
      this.pool.release(m);
   }

   public Matrix4f peek() {
      if (pzopt.Ds.MATRIX_STACKS) return this.pzoptMatrices.peek(); // pzopt
      return this.matrices.peek();
   }

   public boolean isEmpty() {
      if (pzopt.Ds.MATRIX_STACKS) return this.pzoptMatrices.isEmpty(); // pzopt
      return this.matrices.isEmpty();
   }

   public void clear() {
      while (!this.isEmpty()) {
         this.pop();
      }
   }
}
