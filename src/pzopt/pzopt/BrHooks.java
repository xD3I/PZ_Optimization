package pzopt;

import zombie.core.textures.TextureDraw;

/** Conditions pass (2026-12-17), B359: which passes have work at a chunk texture's draw, as one int. Render thread. */
public final class BrHooks {
   /** B221: classes the Lua side may not touch, per class. */
   public static final java.util.concurrent.ConcurrentHashMap<Class<?>, Boolean> DISALLOWED = new java.util.concurrent.ConcurrentHashMap<>();

   private BrHooks() {
   }

   /** 1 PixelLight, 2 Ssr, 4 CloudShadow, 8 Relief, 16 GodRays, 32 Sway: the order ChunkRenderShader calls them in. */
   public static int chunkHooks() {
      return (PixelLight.brChunk() ? 1 : 0) | (Ssr.brChunk() ? 2 : 0) | (CloudShadow.brChunk() ? 4 : 0) | (Relief.brChunk() ? 8 : 0) | (GodRays.brChunk() ? 16 : 0)
         | (Sway.brChunk() ? 32 : 0);
   }

   private static final ThreadLocal<TextureDraw> SCRATCH = new ThreadLocal<>();

   /** check mode: a second quad with the fields a tile shaper reads. */
   public static TextureDraw scratch(TextureDraw a) {
      TextureDraw b = SCRATCH.get();
      if (b == null) {
         SCRATCH.set(b = new TextureDraw());
      }
      b.tex = a.tex; b.tex1 = a.tex1; b.tex2 = a.tex2;
      b.x0 = a.x0; b.x1 = a.x1; b.x2 = a.x2; b.x3 = a.x3; b.y0 = a.y0; b.y1 = a.y1; b.y2 = a.y2; b.y3 = a.y3;
      b.u0 = a.u0; b.u1 = a.u1; b.u2 = a.u2; b.u3 = a.u3; b.v0 = a.v0; b.v1 = a.v1; b.v2 = a.v2; b.v3 = a.v3;
      b.tex1U0 = a.tex1U0; b.tex1U1 = a.tex1U1; b.tex1U2 = a.tex1U2; b.tex1U3 = a.tex1U3; b.tex1V0 = a.tex1V0; b.tex1V1 = a.tex1V1; b.tex1V2 = a.tex1V2; b.tex1V3 = a.tex1V3;
      b.tex2U0 = a.tex2U0; b.tex2U1 = a.tex2U1; b.tex2U2 = a.tex2U2; b.tex2U3 = a.tex2U3; b.tex2V0 = a.tex2V0; b.tex2V1 = a.tex2V1; b.tex2V2 = a.tex2V2; b.tex2V3 = a.tex2V3;
      b.col0 = a.col0; b.col1 = a.col1; b.col2 = a.col2; b.col3 = a.col3;
      return b;
   }

   private static long hash(TextureDraw a) {
      float[] f = {a.x0, a.x1, a.x2, a.x3, a.y0, a.y1, a.y2, a.y3, a.u0, a.u1, a.u2, a.u3, a.v0, a.v1, a.v2, a.v3, a.tex1U0, a.tex1U1, a.tex1U2, a.tex1U3, a.tex1V0, a.tex1V1, a.tex1V2, a.tex1V3,
         a.tex2U0, a.tex2U1, a.tex2U2, a.tex2U3, a.tex2V0, a.tex2V1, a.tex2V2, a.tex2V3};
      return java.util.Arrays.hashCode(f) * 31L + a.col0 * 0x9E3779B97F4A7C15L + a.col1 * 0xC2B2AE3D27D4EB4FL + a.col2 * 0x165667B19E3779F9L + a.col3 * 0x27D4EB2F165667C5L + System.identityHashCode(a.tex1) * 7L + System.identityHashCode(a.tex2);
   }

   public static void same(int id, TextureDraw game, TextureDraw ours) {
      Br.check(id, hash(game), hash(ours));
   }
}
