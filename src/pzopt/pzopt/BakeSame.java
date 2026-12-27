package pzopt;

import java.util.Locale;
import java.util.TreeMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL45;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLState;
import zombie.core.opengl.IOpenGLState;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * bakeSkipSame (2026-12-27): a chunk texture that would be drawn again exactly as it is keeps its picture.
 *
 * <p>Under per-pixel light a chunk texture bakes in white, but every change of what the player sees of one of its squares
 * still draws the whole texture again (a drive on the highway: 45,000 bakes against 18,000 without the enhancements), and a
 * neighbour's arrival or a cutaway re-check does the same. devBakeSig counted that 70 % of the re-bakes for light and 67 % of those
 * for trees issue the very draws the texture already holds. Whether anything changed is only known once the draws are recorded
 * (cut walls, curtains, items in reach of the eye), so the game thread records the bake as before, compares its draw list with the
 * one the texture was last drawn from, and when they are equal takes the entries out of the frame's list again: the render thread
 * and the GPU do nothing, the ambient occlusion and sun terms on the texture stay, and the kept picture (keepPicture) has no
 * rectangle to draw.
 *
 * <p>What makes it safe:
 * <ul>
 * <li>Only bakes asked for by light, trees or cutaways are candidates (by light alone while ambient occlusion or sun shadows are
 *     on); a bake for a changed object, item, corpse, blood, a new texture or an explicit redraw always runs.</li>
 * <li>The signature belongs to the texture's content. Any draw into a chunk texture starts with FBORenderChunkStart, which
 *     drops the signature; only a bake that ran from its clear to its last level stores a new one. So an appended tree or
 *     blood splat, a bake cut short, a texture handed to another chunk or resized never match.</li>
 * <li>Every kind of entry the comparison does not know (item models, bodies, liquids...) makes the bake count as different.
 *     So does a tile whose image was not loaded.</li>
 * <li>Every candidate starts from the same state (all cached GL states and shader values unknown), so equal content gives an
 *     equal list whatever was drawn before; taking the list out puts the caches back as they were.</li>
 * </ul>
 * Depths are compared with a tolerance of two millionths (a fifth of a DEPTH16 step): they are differences against the camera
 * chunk's depth and round differently when that chunk changes. The comparison is always against the draws the texture
 * really holds, so nothing adds up. devBakeSameCheck=N lets every Nth such bake run and compares the texture before and after.
 */
public final class BakeSame {
   private BakeSame() {
   }

   public static final boolean ON = Config.BAKE_SKIP_SAME && Overrides.enabled();

   /**
    * light, cutaways, trees, obscuring, redo cutaways. With ambient occlusion or sun shadows light alone: a bake for the others
    * also computes that term anew, from neighbours that have arrived since (ChunkAo.bakeEnd), the same tiles or not.
    */
   private static final long ALLOWED = 32L | 2048L | 4096L | 8192L | 16384L
      | BakeScheduler.DIRTY_NEIGHBOUR_TREES; // rebakeSettleMs gives the neighbours' trees a bit of their own

   /** A drawer in a bake that draws nothing of the picture (timing markers): not part of the comparison. */
   public interface Ignored {
   }

   /** A drawer that uploads what other draws read as well: a bake with it always runs, its texture is known afterwards. */
   interface Runs {
   }

   interface Floats {
      void put(float v);
   }

   /** The draws a texture holds. */
   private static final class Sig {
      Texture tex;
      IsoChunk chunk;
      int wx, wy, minLevel, w, h;
      boolean highRes;
      int entries, floats;
      long h1, h2;
      float[] f = new float[256];

      void put(float v) {
         if (this.floats == this.f.length) {
            this.f = java.util.Arrays.copyOf(this.f, this.floats * 2);
         }
         this.f[this.floats++] = v;
      }

      void mix(long v) {
         this.h1 = (this.h1 ^ v) * 0x9E3779B97F4A7C15L;
         this.h1 ^= this.h1 >>> 32;
         this.h2 = (this.h2 + v) * 0xC2B2AE3D27D4EB4FL;
         this.h2 = Long.rotateLeft(this.h2, 31);
      }
   }

   private static Sig[] sigs = new Sig[4096]; // by FBORenderChunk.index: what the texture holds, null = unknown
   private static Sig scratch = new Sig();

   private static boolean open; // between begin and end of a texture's bake
   private static boolean candidate; // the reasons it bakes for allow a skip
   private static boolean terms; // ambient occlusion or sun shadows on the chunk textures
   private static boolean light; // asked for by light alone
   private static boolean runs; // the open bake holds a Runs drawer
   private static Sig held; // what the texture held before the clear of the open bake
   private static int index = -1, from, postFrom;
   private static GenericSpriteRenderState state;
   private static final IOpenGLState<?>[] GL = {GLState.AlphaFunc, GLState.AlphaTest, GLState.Blend, GLState.BlendFunc, GLState.BlendFuncSeparate,
      GLState.ColorMask, GLState.DepthFunc, GLState.DepthMask, GLState.DepthTest, GLState.ScissorTest, GLState.StencilFunc, GLState.StencilMask,
      GLState.StencilOp, GLState.StencilTest};
   private static final IOpenGLState.Value[] glWas = new IOpenGLState.Value[GL.length];
   private static final boolean[] glDirty = new boolean[GL.length];

   /** Game thread, the lowest level of a dirty texture, before beginRenderChunkLevel queues anything. */
   public static void begin(FBORenderLevels levels, int level, float zoom) {
      open = false;
      held = null;
      index = -1;
      if (DrawRecorder.recording && DrawRecorder.currentRecorder() != null) {
         return;
      }
      bakes++;
      terms = ChunkAo.enabled();
      candidate = !levels.isDirty(level, ~(terms ? 32L : ALLOWED), zoom);
      light = !levels.isDirty(level, ~32L, zoom);
      state = SpriteRenderer.instance.states.getPopulatingActiveState();
      from = state.numSprites;
      postFrom = state.postRender.size();
      for (int i = 0; i < GL.length; i++) {
         if (glWas[i] == null) {
            glWas[i] = GL[i].pzoptNewValue();
         }
         glDirty[i] = GL[i].pzoptSnapshot(glWas[i]);
      }
      GLState.startFrame();
      Sway.forgetRigid();
      TileBatch.closeForReplay();
      open = true;
   }

   /** Game thread, SpriteRenderer.FBORenderChunkStart: something draws into the texture {@code index} from here on. */
   public static void drawnInto(int idx, boolean clear) {
      if (idx < 0) {
         return;
      }
      if (idx >= sigs.length) {
         sigs = java.util.Arrays.copyOf(sigs, Math.max(idx + 1, sigs.length * 2));
      }
      Sig s = sigs[idx];
      sigs[idx] = null;
      if (open && clear && index < 0) {
         index = idx;
         held = s;
         if (DEV > 0 && candidate && s != null && ++checkTurn % DEV == 0) {
            checking = new Check();
         }
      } else {
         open = false;
      }
   }

   /**
    * Game thread (ChunkAo): the texture's colour gets a new light term multiplied on as new / old. That ratio ends at 2 and
    * works on 8 bits: a spot leaving full shade stays too dark until the texture is drawn again, so its next bake runs.
    */
   static void relit(int idx) {
      if (ON && idx >= 0 && idx < sigs.length && sigs[idx] != null) {
         sigs[idx] = null;
         relit++;
      }
   }

   private static boolean near(float a, float b) {
      return a == b || Math.abs(a - b) <= 2.0E-6F * Math.max(1.0F, Math.abs(a));
   }

   /**
    * Game thread, the top level of a texture's bake, its trees drawn and nothing of the light terms queued yet: true when these
    * draws are the ones the texture holds (they are out of the frame's list again; the caller closes the bake without drawing).
    */
   public static boolean end(FBORenderChunk rc, IsoChunk c, FBORenderLevels levels) {
      if (!open || rc == null || rc.index != index || state != SpriteRenderer.instance.states.getPopulatingActiveState() || state.numSprites < from) {
         open = false;
         checking = null;
         return false;
      }
      open = false;
      long t0 = Config.INSTRUMENT ? System.nanoTime() : 0L;
      Sig s = scratch;
      s.entries = s.floats = 0;
      s.h1 = 0x243F6A8885A308D3L;
      s.h2 = 0x13198A2E03707344L;
      boolean known = true;
      for (int z = rc.getMinLevel(); z <= rc.getTopLevel(); z++) {
         if (levels.isDelayedLoading(z)) {
            known = false; // a tile's image is still loading: this texture is not finished
         }
      }
      TextureDraw[] sprites = state.sprite;
      Object[] styles = state.style;
      runs = false;
      if (known && rc.getMinLevel() <= 0 && rc.getTopLevel() >= 0) {
         GroundBake.bakeKey(c, s::mix);
      }
      for (int i = from, n = state.numSprites; known && i < n; i++) {
         known = add(s, sprites[i], styles[i]);
      }
      Check check = checking;
      checking = null;
      if (!known) {
         if (candidate) {
            unknown++;
         }
         times(t0);
         return false; // the texture's signature stays dropped
      }
      s.tex = rc.tex;
      s.chunk = c;
      s.wx = c.wx;
      s.wy = c.wy;
      s.minLevel = rc.getMinLevel();
      s.w = rc.w;
      s.h = rc.h;
      s.highRes = rc.highRes;
      Sig old = held;
      held = null;
      boolean same = false;
      if (candidate) {
         candidates++;
         if (runs) {
            uploads++;
         } else if (terms && !ChunkAo.has(rc.index)) {
            noHistory++; // its first shadow term is still to come, this bake may bring it
         } else if (old == null || old.tex != s.tex || old.chunk != c || old.wx != s.wx || old.wy != s.wy || old.minLevel != s.minLevel || old.w != s.w || old.h != s.h || old.highRes != s.highRes) {
            noHistory++;
         } else if (old.entries != s.entries || old.floats != s.floats) {
            diffCount++;
         } else if (old.h1 != s.h1 || old.h2 != s.h2) {
            diffExact++;
         } else {
            same = true;
            for (int i = 0; i < s.floats; i++) {
               if (!near(old.f[i], s.f[i])) {
                  same = false;
                  diffDepth++;
                  break;
               }
            }
         }
      }
      if (same) {
         sigs[index] = old;
         if (check != null) {
            check.rc = rc;
            check.ao = (light ? "light only, " : "") + ChunkAo.describe(rc.index);
            pendingCheck = check; // this one runs, and is compared
            same = false;
         } else {
            takeOut();
            skipped++;
         }
      } else {
         sigs[index] = s;
         scratch = old == null ? new Sig() : old;
         scratch.tex = null;
         scratch.chunk = null;
      }
      times(t0);
      return same;
   }

   /** The bake's entries out of the frame's list: what they hold released as after a frame, the caches as before it. */
   private static void takeOut() {
      GenericSpriteRenderState st = state;
      java.util.ArrayList<TextureDraw> post = st.postRender;
      for (int i = postFrom; i < post.size(); i++) {
         post.get(i).postRender();
      }
      while (post.size() > postFrom) {
         post.remove(post.size() - 1);
      }
      for (int i = from; i < st.numSprites; i++) {
         TextureDraw t = st.sprite[i];
         t.drawer = null;
         t.future = null;
         t.tex = null;
         t.tex1 = null;
         t.tex2 = null;
      }
      st.numSprites = from;
      for (int i = 0; i < GL.length; i++) {
         GL[i].pzoptRestore(glWas[i], glDirty[i]);
      }
      Sway.forgetRigid();
      Sway.takeMask();
      TileBatch.closeForReplay();
   }

   /** Tests: 1 = the two lists draw the same, 0 = they differ, -1 = one holds an entry that is not compared. */
   static int compare(TextureDraw[] a, TextureDraw[] b) {
      Sig x = new Sig(), y = new Sig();
      for (TextureDraw t : a) {
         if (!add(x, t, null)) return -1;
      }
      for (TextureDraw t : b) {
         if (!add(y, t, null)) return -1;
      }
      if (x.entries != y.entries || x.floats != y.floats || x.h1 != y.h1 || x.h2 != y.h2) {
         return 0;
      }
      for (int i = 0; i < x.floats; i++) {
         if (!near(x.f[i], y.f[i])) return 0;
      }
      return 1;
   }

   // ---- one entry ----

   private static long pair(int a, int b) {
      return (long)a << 32 | b & 0xFFFFFFFFL;
   }

   /** A screen position in the texture, to a 64th of a pixel. */
   private static int pos(float v) {
      return Math.round(v * 64.0F);
   }

   private static long bits(float a, float b) {
      return pair(Float.floatToIntBits(a), Float.floatToIntBits(b));
   }

   private static boolean image(Sig s, Texture t) {
      if (t == null) {
         s.mix(0L);
         return true;
      }
      if (t.getTextureId() == null) {
         return false;
      }
      s.mix(System.identityHashCode(t));
      s.mix(t.getID()); // (a tile's image can be replaced under it)
      return t.isReady();
   }

   /** Adds an entry to the signature; false when it cannot be compared. */
   private static boolean add(Sig s, TextureDraw t, Object style) {
      TextureDraw.Type type = t.type;
      if (type == null) {
         return false;
      }
      if (type == TextureDraw.Type.DrawModel && t.drawer instanceof Ignored) {
         return true;
      }
      if (type == TextureDraw.Type.DrawModel && t.drawer instanceof Runs) {
         runs = true;
         return true;
      }
      s.entries++;
      s.mix(pair(type.ordinal(), System.identityHashCode(style)));
      switch (type) {
         case glDraw:
            if (t.drawer != null || !image(s, t.tex) || !image(s, t.tex1) || !image(s, t.tex2)) {
               return no(t);
            }
            s.mix(pair(t.col0, t.singleCol ? t.col0 : t.col1));
            s.mix(t.singleCol ? 1L : pair(t.col2, t.col3));
            s.mix((t.flipped ? 1L : 0L) | (t.pzoptVD ? 2L : 0L) | (long)t.useAttribArray << 8);
            s.mix(pair(pos(t.x0), pos(t.y0)));
            s.mix(pair(pos(t.x1), pos(t.y1)));
            s.mix(pair(pos(t.x2), pos(t.y2)));
            s.mix(pair(pos(t.x3), pos(t.y3)));
            s.mix(bits(t.u0, t.v0));
            s.mix(bits(t.u1, t.v1));
            s.mix(bits(t.u2, t.v2));
            s.mix(bits(t.u3, t.v3));
            if (t.tex1 != null) {
               s.mix(bits(t.tex1U0, t.tex1V0));
               s.mix(bits(t.tex1U1, t.tex1V1));
               s.mix(bits(t.tex1U2, t.tex1V2));
               s.mix(bits(t.tex1U3, t.tex1V3));
               s.mix(pair(t.tex1Col0, t.tex1Col1));
               s.mix(pair(t.tex1Col2, t.tex1Col3));
            }
            if (t.tex2 != null) {
               s.mix(bits(t.tex2U0, t.tex2V0));
               s.mix(bits(t.tex2U1, t.tex2V1));
               s.mix(bits(t.tex2U2, t.tex2V2));
               s.mix(bits(t.tex2U3, t.tex2V3));
            }
            s.put(t.z);
            s.put(t.chunkDepth);
            if (t.pzoptVD) {
               s.put(t.pzoptVDFront);
               s.put(t.pzoptVDFar);
            }
            return true;
         case glDepthFunc: case glEnable: case glDisable: case glStencilMask: case glBlendEquation: case glDepthMask: case glBind:
         case glIgnoreStyles: case glClear:
            s.mix(t.a);
            return true;
         case glBlendFunc:
            s.mix(pair(t.a, t.b));
            return true;
         case FBORenderChunkStart:
            s.mix(pair(t.a, t.b));
            return true;
         case glStencilFunc: case glStencilOp:
            s.mix(pair(t.a, t.b));
            s.mix(t.c);
            return true;
         case glBlendFuncSeparate: case glViewport:
            s.mix(pair(t.a, t.b));
            s.mix(pair(t.c, t.d));
            return true;
         case glAlphaFunc:
            s.mix(pair(t.a, Float.floatToIntBits(t.f1)));
            return true;
         case glColorMask:
            s.mix(pair(t.a, t.b));
            s.mix(pair(t.c, Float.floatToIntBits(t.x0)));
            return true;
         case glDoStartFrame: case glDoStartFrameFlipY:
            s.mix(pair(t.a, t.b));
            s.mix(pair(t.c, Float.floatToIntBits(t.f1)));
            return true;
         case glDoEndFrame:
            return true;
         case StartShader:
            s.mix(pair(t.a, t.pzoptVDStart ? 1 : 0));
            s.mix(t.c);
            for (TextureDraw.GenericDrawer d = t.drawer; d != null;) {
               if (!(d instanceof ShaderUniformSetter u)) {
                  return no(t);
               }
               s.mix(u.pzoptKey());
               for (int k = 0, n = u.pzoptFloats(); k < n; k++) {
                  s.put(u.pzoptFloat(k));
               }
               d = u.pzoptNext();
            }
            return true;
         case DrawModel:
            if (t.future == null) {
               if (t.drawer == Sway.RESET) {
                  s.mix(1L);
                  return true;
               }
               if (t.drawer instanceof TreeBake.Drawer d) {
                  return d.key(s::mix, s::put);
               }
               if (t.drawer instanceof BloodDecals.Drawer d) {
                  return d.key(s::mix, s::put);
               }
               if (t.drawer instanceof GroundCover.Drawer d) {
                  d.key(s::mix);
                  return true;
               }
               if (t.drawer instanceof GroundTracks.MirrorCopy m) {
                  s.mix(2L + m.slot); // (what it copies: GroundBake.bakeKey's version)
                  return true;
               }
               if (t.drawer instanceof GrassRaster.Pass p) {
                  s.mix(pair(p.wx, p.wy)); // (what it reads: GroundBake.bakeKey)
                  s.mix(p.roots ? 4L : 3L);
                  return true;
               }
            }
            return no(t);
         default:
            return no(t);
      }
   }

   private static boolean no(TextureDraw t) {
      if (Config.INSTRUMENT && candidate) {
         WHY.merge(t.type + (t.drawer == null ? "" : " " + t.drawer.getClass().getName().replaceAll(".*\\.", "")), 1L, Long::sum);
      }
      return false;
   }

   // ---- devBakeSameCheck: such a bake run after all, the texture before and after ----

   private static final int DEV = Config.DEV_BAKE_SAME_CHECK;
   private static int checkTurn;
   private static Check checking, pendingCheck;
   private static long checkRuns, checkColour, checkDepth;

   private static final int[] checkSizes = new int[4]; // equal, under 100 px (blades of one depth, drawn in another order), under 1000, more
   private static int dumps;

   private static void dump(java.nio.ByteBuffer b, int w, int h, String what) {
      try {
         java.awt.image.BufferedImage im = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
         for (int i = 0; i < w * h; i++) {
            im.setRGB(i % w, i / w, (b.get(i * 4) & 255) << 16 | (b.get(i * 4 + 1) & 255) << 8 | b.get(i * 4 + 2) & 255);
         }
         javax.imageio.ImageIO.write(im, "png", new java.io.File(System.getProperty("java.io.tmpdir"), "pzopt-bakesame-" + dumps + "-" + what + ".png"));
      } catch (Throwable t) {
         Log.warn("bakeSame check: " + t);
      }
   }

   private static final class Check {
      FBORenderChunk rc;
      java.nio.ByteBuffer colour, depth;
      String ao;
      int w, h;
   }

   /** Game thread, right before beginRenderChunkLevel (dev only): the texture as it is, if this bake is to be compared. */
   public static void checkBefore(FBORenderChunk rc) {
      if (DEV <= 0 || rc == null || !open || !candidate) {
         return;
      }
      Sig s = rc.index >= 0 && rc.index < sigs.length ? sigs[rc.index] : null;
      if (s == null || (checkTurn + 1) % DEV != 0) {
         return;
      }
      Check c = beforeCheck = new Check();
      SpriteRenderer.instance.drawGeneric(new Marker() {
         @Override
         public void render() {
            c.w = rc.tex.getWidthHW();
            c.h = rc.tex.getHeightHW();
            c.colour = read(rc.tex, c.w, c.h, false);
            c.depth = read(rc.depth, c.w, c.h, true);
         }
      });
   }

   private static Check beforeCheck;

   private abstract static class Marker extends TextureDraw.GenericDrawer implements Ignored {
   }

   private static java.nio.ByteBuffer read(Texture t, int w, int h, boolean depth) {
      java.nio.ByteBuffer b = BufferUtils.createByteBuffer(w * h * (depth ? 2 : 4));
      GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
      GL45.glGetTextureSubImage(t.getID(), 0, 0, 0, 0, w, h, 1, depth ? GL11.GL_DEPTH_COMPONENT : GL11.GL_RGBA, depth ? GL11.GL_UNSIGNED_SHORT : GL11.GL_UNSIGNED_BYTE, b);
      GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
      return b;
   }

   /** Game thread, after endRenderChunkLevel (dev only): the comparison of a bake that would have been skipped. */
   public static void checkAfter() {
      Check p = pendingCheck, c = beforeCheck;
      pendingCheck = null;
      beforeCheck = null;
      if (p == null || c == null) {
         return;
      }
      FBORenderChunk rc = p.rc;
      String ao = "before: " + p.ao + "; after: " + ChunkAo.describe(rc.index);
      SpriteRenderer.instance.drawGeneric(new Marker() {
         @Override
         public void render() {
            if (c.colour == null) {
               return;
            }
            java.nio.ByteBuffer a = read(rc.tex, c.w, c.h, false), d = read(rc.depth, c.w, c.h, true);
            long bad = 0L, badDepth = 0L;
            int max = 0, maxDepth = 0;
            long lighter = 0L, darker = 0L;
            for (int i = 0; i < c.w * c.h; i++) {
               int m = 0;
               for (int k = 0; k < 4; k++) {
                  m = Math.max(m, Math.abs((a.get(i * 4 + k) & 255) - (c.colour.get(i * 4 + k) & 255)));
               }
               int e = Math.abs((d.getShort(i * 2) & 0xFFFF) - (c.depth.getShort(i * 2) & 0xFFFF));
               max = Math.max(max, m);
               maxDepth = Math.max(maxDepth, e);
               if (m > 1) {
                  bad++;
                  if ((a.get(i * 4 + 1) & 255) > (c.colour.get(i * 4 + 1) & 255)) lighter++; else darker++;
               }
               if (e > 2) badDepth++;
            }
            checkRuns++;
            if (bad > 0L) checkColour++;
            if (badDepth > 0L) checkDepth++;
            checkSizes[bad == 0L ? 0 : bad < 100L ? 1 : bad < 1000L ? 2 : 3]++;
            if (bad >= 1000L && dumps < 4) {
               dumps++;
               dump(c.colour, c.w, c.h, "before");
               dump(a, c.w, c.h, "after");
               Log.info("bakeSame check: pictures " + dumps + " of chunk " + rc.chunk.wx + "," + rc.chunk.wy + " in " + System.getProperty("java.io.tmpdir") + ", " + bad + " px; " + ao);
            }
            if (bad + badDepth > 0L && checkColour + checkDepth < 40L) {
               Log.info("bakeSame check: chunk " + rc.chunk.wx + "," + rc.chunk.wy + " level " + rc.getMinLevel() + " " + c.w + "x" + c.h + ": colour differs by more than 1 step in "
                  + bad + " px (largest " + max + "), depth by more than 2 steps in " + badDepth + " px (largest " + maxDepth + "); after the bake lighter " + lighter + " darker " + darker + "; " + ao);
            }
         }
      });
   }

   // ---- counters ----

   private static long bakes, relit, candidates, skipped, unknown, noHistory, uploads, diffCount, diffExact, diffDepth, ns, logAt;
   private static final TreeMap<String, Long> WHY = new TreeMap<>();

   private static void times(long t0) {
      if (!Config.INSTRUMENT) {
         return;
      }
      long now = System.nanoTime();
      ns += now - t0;
      if (now < logAt) {
         return;
      }
      boolean first = logAt == 0L;
      logAt = now + 5_000_000_000L;
      if (first) {
         return;
      }
      Log.info(stats());
   }

   public static String stats() {
      long c = Math.max(1L, candidates);
      return String.format(Locale.ROOT, "bakeSkipSame: textures baked %d, candidates %d (and %d with draws that are not compared %s), the same as before %d (%.0f %%); the others: no record %d (%d light terms applied outside a bake), a ground class upload %d, "
            + "another number of draws %d, another draw %d, another depth %d; %.1f us each%s", bakes, candidates, unknown, WHY, skipped + checkSkips(), 100.0 * (skipped + checkSkips()) / c, noHistory, relit, uploads, diffCount, diffExact, diffDepth,
         ns / 1e3 / Math.max(1L, bakes), DEV > 0 ? "; checked " + checkRuns + ", colour differs in " + checkColour + " (under 100 px " + checkSizes[1] + ", under 1000 " + checkSizes[2] + ", more " + checkSizes[3] + "), depth in " + checkDepth : "");
   }

   private static long checkSkips() {
      return checkRuns;
   }

   /** pzopt.WorldExit (game thread): the chunk textures this knows are destroyed. */
   static void worldExit() {
      java.util.Arrays.fill(sigs, null);
      open = false;
      held = null;
   }
}
