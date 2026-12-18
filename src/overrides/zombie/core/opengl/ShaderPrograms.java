package zombie.core.opengl;

import gnu.trove.map.hash.TIntObjectHashMap;

public final class ShaderPrograms {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.opengl.ShaderPrograms");
   }

   private static ShaderPrograms instance;
   private final TIntObjectHashMap<ShaderProgram> programById = new TIntObjectHashMap();
   private ShaderProgram[] pzoptById = new ShaderProgram[256]; // pzopt: dsProgramId, the same entries by their (small) GL name; render thread

   public static ShaderPrograms getInstance() {
      if (instance == null) {
         instance = new ShaderPrograms();
      }

      return instance;
   }

   private ShaderPrograms() {
      this.programById.setAutoCompactionFactor(0.0F);
   }

   public void registerProgram(ShaderProgram shaderProgram) {
      if (shaderProgram.getShaderID() != 0) {
         int id = shaderProgram.getShaderID(); // pzopt: dsProgramId
         if (!pzopt.Ds.V_PROGRAM_SOLO || id < 0 || id >= 65536) this.programById.put(shaderProgram.getShaderID(), shaderProgram); // pzopt: variant solo
         if (pzopt.Ds.PROGRAM_ID && id > 0 && id < 65536) { // pzopt
            if (id >= this.pzoptById.length) this.pzoptById = java.util.Arrays.copyOf(this.pzoptById, Math.max(id + 1, this.pzoptById.length * 2)); // pzopt
            this.pzoptById[id] = shaderProgram; // pzopt
            if (pzopt.Ds.CHECK) pzopt.Ds.extra(pzopt.Ds.F_PROGRAM_ID, 1); // pzopt: devDsCheck
         } // pzopt
      }
   }

   public void unregisterProgram(ShaderProgram shaderProgram) {
      if (shaderProgram.getShaderID() != 0) {
         this.programById.remove(shaderProgram.getShaderID());
         int id = shaderProgram.getShaderID(); // pzopt: dsProgramId
         if (id > 0 && id < this.pzoptById.length) this.pzoptById[id] = null; // pzopt
      }
   }

   public ShaderProgram getProgramByID(int shaderID) {
      if (pzopt.Ds.PROGRAM_ID) return this.pzoptProgram(shaderID); // pzopt: dsProgramId
      return (ShaderProgram)this.programById.get(shaderID);
   }

   private ShaderProgram pzoptProgram(int shaderID) { // pzopt: the other half of the method above, which stays small enough to be inlined
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_PROGRAM_ID) : 0L; // pzopt: devDsCost
         ShaderProgram[] a = this.pzoptById; // pzopt
         ShaderProgram p = pzopt.Ds.programIdOn() && shaderID >= 0 && shaderID < 65536 ? shaderID < a.length ? a[shaderID] : null : (ShaderProgram)this.programById.get(shaderID); // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_PROGRAM_ID, t); // pzopt
         if (pzopt.Ds.CHECK) pzopt.Ds.checkSame(pzopt.Ds.F_PROGRAM_ID, this.programById.get(shaderID), p, "program"); // pzopt
      return p; // pzopt
   } // pzopt
}
