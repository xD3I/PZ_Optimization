package zombie.core.opengl;

public abstract class IOpenGLState<T extends IOpenGLState.Value> {
   protected final T currentValue = this.defaultValue();
   private boolean dirty = true;
   public final int pzoptSlot = pzopt.DrawRecorder.nextGlSlot(); // pzopt: tileRecordParallel, this state's index in a recorder's own cache

   public void set(T value) {
      if (pzopt.DrawRecorder.recording && pzopt.DrawRecorder.glSet(this, value)) { // pzopt: a recording thread checks its own cache, not the game thread's
         return; // pzopt
      } // pzopt
      if (this.dirty || !value.equals(this.currentValue)) {
         this.setCurrentValue(value);
         this.Set(value);
      }
   }

   void setCurrentValue(T value) {
      this.dirty = false;
      this.currentValue.set(value);
   }

   public void setDirty() {
      this.dirty = true;
   }

   public void restore() {
      this.dirty = false;
      this.Set(this.getCurrentValue());
   }

   T getCurrentValue() {
      return this.currentValue;
   }

   /** pzopt: hordeBatch, the cached value restore() would issue (render thread). */
   public final IOpenGLState.Value pzoptCurrent() { // pzopt
      return this.currentValue; // pzopt
   } // pzopt

   /** pzopt: a fresh value of this state's type (a recorder's own cache slot). */
   public final IOpenGLState.Value pzoptNewValue() { // pzopt
      return this.defaultValue(); // pzopt
   } // pzopt

   /** pzopt: issue the state entry for {@code value} without touching this cache (the recorder keeps its own). */
   @SuppressWarnings("unchecked") // pzopt
   public final void pzoptEmit(IOpenGLState.Value value) { // pzopt
      this.Set((T)value); // pzopt
   } // pzopt

   /** pzopt: whether the stock set would issue an entry for {@code value} against this (game-thread) cache. */
   public final boolean pzoptWouldEmit(IOpenGLState.Value value) { // pzopt
      return this.dirty || !value.equals(this.currentValue); // pzopt
   } // pzopt

   /** pzopt: take {@code value} as the current one, as the stock set does after issuing it. */
   @SuppressWarnings("unchecked") // pzopt
   public final void pzoptAdopt(IOpenGLState.Value value) { // pzopt
      this.setCurrentValue((T)value); // pzopt
   } // pzopt

   /** pzopt: the cache's state for the draw-list check: the current value (a copy goes into {@code into}) and whether it is dirty. */
   public final boolean pzoptSnapshot(IOpenGLState.Value into) { // pzopt
      into.set(this.currentValue); // pzopt
      return this.dirty; // pzopt
   } // pzopt

   /** pzopt: put back a {@link #pzoptSnapshot} (the draw-list check rolls the stock pass back). */
   public final void pzoptRestore(IOpenGLState.Value from, boolean wasDirty) { // pzopt
      this.currentValue.set(from); // pzopt
      this.dirty = wasDirty; // pzopt
   } // pzopt

   abstract T defaultValue();

   abstract void Set(T var1);

   public interface Value {
      IOpenGLState.Value set(IOpenGLState.Value var1);
   }

   /** pzopt: B227 (conditions pass), the same values? by the value's class instead of a virtual equals: seven types share that call. Both are of this state's type. */
   private static boolean pzoptBr227Same(IOpenGLState.Value a, IOpenGLState.Value b) { // pzopt
      if (a instanceof GLState.CBooleanValue x) { // pzopt
         return x.value == ((GLState.CBooleanValue)b).value; // pzopt
      } // pzopt
      if (a instanceof GLState.CIntValue x) { // pzopt
         return x.value == ((GLState.CIntValue)b).value; // pzopt
      } // pzopt
      if (a instanceof GLState.C2IntsValue x) { // pzopt
         GLState.C2IntsValue y = (GLState.C2IntsValue)b; // pzopt
         return x.a == y.a && x.b == y.b; // pzopt
      } // pzopt
      if (a instanceof GLState.CIntFloatValue x) { // pzopt
         GLState.CIntFloatValue y = (GLState.CIntFloatValue)b; // pzopt
         return x.a == y.a && x.b == y.b; // pzopt
      } // pzopt
      if (a instanceof GLState.C3IntsValue x) { // pzopt
         GLState.C3IntsValue y = (GLState.C3IntsValue)b; // pzopt
         return x.a == y.a && x.b == y.b && x.c == y.c; // pzopt
      } // pzopt
      return a.equals(b); // pzopt: the four-value types, set a few times a frame
   } // pzopt

   /** pzopt: B227, set() with that compare. */
   private void pzoptBr227_set(T value) { // pzopt
      if (pzopt.DrawRecorder.recording && pzopt.DrawRecorder.glSet(this, value)) { // pzopt
         return; // pzopt
      } // pzopt
      if (this.dirty || !pzoptBr227Same(value, this.currentValue)) { // pzopt
         this.setCurrentValue(value); // pzopt
         this.Set(value); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr227c_set(T value) { // pzopt: check, both compares
      if (!pzopt.DrawRecorder.recording || pzopt.DrawRecorder.currentRecorder() == null) { // pzopt: a recording thread leaves set() before the compare (glSet), and currentValue is the game thread's
         pzopt.Br.check(227, value.equals(this.currentValue), pzoptBr227Same(value, this.currentValue)); // pzopt
      } // pzopt
      this.pzoptStock_set(value); // pzopt
   } // pzopt

   private void pzoptStock_set(T value) { // pzopt: the agent puts the game's body here
      throw new IllegalStateException(); // pzopt
   } // pzopt

   private boolean pzoptBr227p_pzoptWouldEmit(IOpenGLState.Value value) { // pzopt: B227
      return this.dirty || !pzoptBr227Same(value, this.currentValue); // pzopt
   } // pzopt

}
