package zombie.viewCone;

import org.lwjgl.opengl.GL13;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.Shader;
import zombie.core.opengl.ShaderProgram;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;

public class ChunkRenderShader extends Shader {
   public ChunkRenderShader(String name) {
      super(name);
      pzopt.Overrides.onClassLoadedQuiet("zombie.viewCone.ChunkRenderShader"); // pzopt: marker so the game log shows the loose class was loaded
   }

   public void startMainThread(TextureDraw texd, int playerIndex) {
   }

   public void startRenderThread(TextureDraw texd) {
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.begin(); // pzopt: devCompositeTiming
      this.getProgram().setValue("DEPTH", texd.tex1, 1);
      GL13.glActiveTexture(33984);
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      Texture.lastTextureID = 0;
      SpriteRenderer.ringBuffer.shaderChangedTexture1();
      this.getProgram().setValue("chunkDepth", texd.chunkDepth);
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(0); // pzopt
      pzopt.PixelLight.chunkDraw(this, texd); // pzopt: pixelLight, a chunk texture no light reaches switches to the light-free variant; the first draw of a frame on a program sets its light uniforms (viewport as drawn)
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(1); // pzopt
      pzopt.Ssr.chunkDraw(texd); // pzopt: reflections, the composite's scatter uniforms (once per program per frame)
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(2); // pzopt
      pzopt.CloudShadow.chunkDraw(texd); // pzopt: cloudShadows, the cloud uniforms (once per program per frame) and this texture's direct-sun share
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(3); // pzopt
      pzopt.Relief.chunkDraw(texd); // pzopt: relief, this texture's relief code and the key light for the sun / moon relief (set when they change)
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(4); // pzopt
      pzopt.GodRays.chunkDraw(); // pzopt: god rays, the haze uniforms (once per program per frame)
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(5); // pzopt
      pzopt.Sway.chunkDraw(this, texd); // pzopt: foliage sway, the variant for a texture with swaying plants, the wind (once per program per frame) and its sway attributes
      if (pzopt.CompositeTiming.ON) pzopt.CompositeTiming.step(6); // pzopt
      pzopt.SpriteFilter.afterChunkStart(); // pzopt: sprite filter, the chunk texture's bind that follows takes the composite's magnification filter
      if (pzopt.CompositeTiming.ON) { pzopt.CompositeTiming.step(7); pzopt.CompositeTiming.end(); } // pzopt
   }

   public void onCompileSuccess(ShaderProgram sender) {
      this.Start();
      sender.setSamplerUnit("DIFFUSE", 0);
      sender.setSamplerUnit("DEPTH", 1);
      this.End();
   }

   /** pzopt: B359 (conditions pass), the pass hooks that have work, asked once a render frame and after a shader was compiled (pzopt.Br.chunkHooks). */
   private static int pzoptBr359Frame = -1, pzoptBr359Epoch = -1, pzoptBr359Hooks; // pzopt

   private static int pzoptBr359Mask() { // pzopt
      if (pzoptBr359Frame != pzopt.Br.renderFrames || pzoptBr359Epoch != pzopt.Br.shaderEpoch) { // pzopt
         pzoptBr359Frame = pzopt.Br.renderFrames; // pzopt
         pzoptBr359Epoch = pzopt.Br.shaderEpoch; // pzopt
         pzoptBr359Hooks = pzopt.BrHooks.chunkHooks(); // pzopt
      } // pzopt
      return pzoptBr359Hooks; // pzopt
   } // pzopt

   private void pzoptBr359_startRenderThread(TextureDraw texd) { // pzopt
      if (pzopt.CompositeTiming.ON) { // pzopt
         this.pzoptStock_startRenderThread(texd); // pzopt
         return; // pzopt
      } // pzopt
      this.getProgram().setValue("DEPTH", texd.tex1, 1); // pzopt
      GL13.glActiveTexture(33984); // pzopt
      SpriteRenderer.ringBuffer.restoreBoundTextures = true; // pzopt
      Texture.lastTextureID = 0; // pzopt
      SpriteRenderer.ringBuffer.shaderChangedTexture1(); // pzopt
      this.getProgram().setValue("chunkDepth", texd.chunkDepth); // pzopt
      int hooks = pzoptBr359Mask(); // pzopt
      if (hooks != 0) { // pzopt
         this.pzoptBr359Run(texd, hooks); // pzopt
      } // pzopt
      pzopt.SpriteFilter.afterChunkStart(); // pzopt
   } // pzopt

   private void pzoptBr359Run(TextureDraw texd, int hooks) { // pzopt
      if ((hooks & 1) != 0) { // pzopt
         pzopt.PixelLight.chunkDraw(this, texd); // pzopt
      } // pzopt
      if ((hooks & 2) != 0) { // pzopt
         pzopt.Ssr.chunkDraw(texd); // pzopt
      } // pzopt
      if ((hooks & 4) != 0) { // pzopt
         pzopt.CloudShadow.chunkDraw(texd); // pzopt
      } // pzopt
      if ((hooks & 8) != 0) { // pzopt
         pzopt.Relief.chunkDraw(texd); // pzopt
      } // pzopt
      if ((hooks & 16) != 0) { // pzopt
         pzopt.GodRays.chunkDraw(); // pzopt
      } // pzopt
      if ((hooks & 32) != 0) { // pzopt
         pzopt.Sway.chunkDraw(this, texd); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr359c_startRenderThread(TextureDraw texd) { // pzopt: check, the hooks as they stand at this draw
      pzopt.Br.check(359, pzopt.BrHooks.chunkHooks(), pzoptBr359Mask()); // pzopt
      this.pzoptStock_startRenderThread(texd); // pzopt
   } // pzopt

   private void pzoptStock_startRenderThread(TextureDraw texd) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
