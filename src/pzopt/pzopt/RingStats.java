package pzopt;

/**
 * Instrumented runs (2026-11-28, the vertex-pulling question): what the per-frame sprite path's vertex side costs. The
 * render thread turns every queued TextureDraw into four 36-byte vertices and six 16-bit indices in the sprite ring buffer
 * (SpriteRenderer.RingBuffer.add), then executes the state runs (binds, shader starts, the draws and every generic drawer
 * queued between the sprites: bakes, models, the composite...). Logged every 5 s with the epoch: frames, quads a frame
 * (world state and UI state), the ring buffer's bytes a frame, the render thread's time a frame in the whole build, the part
 * spent executing the runs, the rest (vertex writes, run bookkeeping, map / unmap), and VBORenderer's uploads a frame.
 * Render thread only; no cost when instrument is off.
 */
public final class RingStats {
   public static final boolean ON = Config.INSTRUMENT;
   private static long frames, quads, uiQuads, idx, uiIdx, buildNs, uiBuildNs, runNs, uiRunNs, vboBytes, vboIdx, vboFlushes, lastLogNs;
   private static boolean inUi, inBuild;
   private static long nestedRunNs;

   private RingStats() {
   }

   /** SpriteRenderer.buildStateDrawBuffer / buildStateUIDrawBuffer start. */
   public static long begin(boolean ui) {
      if (!ON) {
         return 0L;
      }
      inUi = ui;
      inBuild = true;
      nestedRunNs = 0L;
      return System.nanoTime();
   }

   /** ... and end. */
   public static void end(boolean ui, long t0) {
      if (!ON) {
         return;
      }
      long dt = System.nanoTime() - t0;
      inBuild = false;
      if (ui) {
         uiBuildNs += dt;
         uiRunNs += nestedRunNs;
         frameUiNs = dt;
      } else {
         buildNs += dt;
         runNs += nestedRunNs;
         frames++;
         if (GlQuery.ON) GlQuery.frame(dt);
         Ds.ringFrame(dt); // dsRingOps alternating
         if (RingIndex.ALT) {
            long per = RingIndex.period;
            if (per != abPeriod) {
               abFlush();
               abPeriod = per;
               abPhase = RingIndex.phase;
            }
            abFrames++;
            abQuads += frameQuads;
            abBuildNs += dt;
            abRunNs += nestedRunNs;
            abUiNs += frameUiNs;
            abDraws += frameDraws;
         }
         frameQuads = frameUiNs = frameDraws = 0L;
         long now = System.nanoTime();
         if (now - lastLogNs > 5_000_000_000L) {
            if (lastLogNs != 0L && frames > 0) {
               double f = frames;
               Log.info(String.format(java.util.Locale.ROOT,
                  "ring stats: epoch_ms=%d frames=%d world quads/f=%.0f bytes/f=%.0f build us/f=%.1f runs us/f=%.1f writes us/f=%.1f | ui quads/f=%.0f build us/f=%.1f runs us/f=%.1f | vbo flushes/f=%.1f bytes/f=%.0f",
                  System.currentTimeMillis(), frames, quads / f, (quads * 4L * 36L + idx * 2L) / f, buildNs / 1e3 / f, runNs / 1e3 / f, (buildNs - runNs) / 1e3 / f,
                  uiQuads / f, uiBuildNs / 1e3 / f, uiRunNs / 1e3 / f, vboFlushes / f, (vboBytes + vboIdx) / f));
            }
            if (lastLogNs != 0L && frames > 0) {
               censusLog(frames);
            }
            censusReset();
            lastLogNs = now;
            frames = quads = uiQuads = idx = uiIdx = buildNs = uiBuildNs = runNs = uiRunNs = vboBytes = vboIdx = vboFlushes = 0L;
         }
         GlCensus.frame();
         ShaderCensus.frame();
      }
   }

   // ---- 2026-12-05: a render-thread key alternates (devGlAlternate with ringSharedIndex / devRingPad / uniformCache): one
   // row per alternation period in pzopt-ringab.out (epoch_ms period phase frames quads build_us runs_us ui_us; phase 1 = on)
   private static java.io.PrintWriter abOut;
   private static long abPeriod = Long.MIN_VALUE, abFrames, abQuads, abBuildNs, abRunNs, abUiNs, frameQuads, frameUiNs, abDraws, frameDraws;
   private static int abPhase;

   private static void abFlush() {
      if (abFrames > 0) {
         try {
            if (abOut == null) {
               abOut = new java.io.PrintWriter(new java.io.FileWriter(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-ringab.out")));
               abOut.println("# epoch_ms period phase frames quads build_us runs_us ui_us draws (totals of the period; phase 1 = keys on, or the devRingCycle form code)");
            }
            abOut.println(String.format(java.util.Locale.ROOT, "%d %d %d %d %d %.1f %.1f %.1f %d", System.currentTimeMillis(), abPeriod, abPhase, abFrames, abQuads, abBuildNs / 1e3,
               abRunNs / 1e3, abUiNs / 1e3, abDraws));
            abOut.flush();
         } catch (Exception e) {
            Log.warn("ring stats: pzopt-ringab.out: " + e);
         }
      }
      abFrames = abQuads = abBuildNs = abRunNs = abUiNs = abDraws = 0L;
   }

   // ---- 2026-12-05 (package draws of the Minecraft-mod pass): why the batcher starts a new draw ----
   // Read at build time (RingBuffer.add order = the frame's command order). A "draw" is a run of sprite quads that reaches
   // glDrawRangeElements; it starts because commands came between two sprites (which kind), because a texture / style /
   // attribute mode changed between two consecutive sprites, or because a ring buffer filled up (first).
   private static final String[] CTX = {"world", "bake", "ui"};
   private static final String[] CAUSES = {"first/bufferFull", "drawer/model", "shaderStart", "uniform", "texParam/bind", "state", "frame/fbo", "otherOp", "tex0", "tex1", "tex2",
      "style", "attrib"};
   private static final int C_FIRST = 0, C_MODEL = 1, C_SHADER = 2, C_UNIFORM = 3, C_TEXPARAM = 4, C_STATE = 5, C_FRAME = 6, C_OTHER = 7, C_TEX0 = 8, C_TEX1 = 9, C_TEX2 = 10,
      C_STYLE = 11, C_ATTRIB = 12;
   private static final long[][] cause = new long[3][CAUSES.length], sameTex = new long[3][CAUSES.length], hist = new long[3][4];
   private static final long[] cDraws = new long[3], cQuads = new long[3], qTex1 = new long[3], qTex2 = new long[3], qVd = new long[3], qRect = new long[3], qOneCol = new long[3],
      sameProg = new long[3], startsSameProg = new long[3], starts = new long[3];
   private static final long[] opCount = new long[zombie.core.textures.TextureDraw.Type.values().length];
   private static final zombie.core.textures.TextureDraw.Type[] TYPES = zombie.core.textures.TextureDraw.Type.values();
   private static int opsMask, pendingQuads, pendingCtx = -1, progNow, progAtQuads;
   private static boolean bake;
   private static Object lastQuadTex;

   private static int ctx() {
      return inUi ? 2 : bake ? 1 : 0;
   }

   private static int opClass(zombie.core.textures.TextureDraw.Type t) {
      switch (t) {
         case DrawModel: case DrawSkyBox: case DrawWater: case DrawPuddles: case DrawParticles: case drawTerrain: case DrawQueued: case RenderQueued: case DrawImGui:
            return C_MODEL;
         case StartShader:
            return C_SHADER;
         case ShaderUpdate:
            return C_UNIFORM;
         case glTexParameteri: case glBind: case BindActiveTexture: case glGenerateMipMaps:
            return C_TEXPARAM;
         case glStencilFunc: case glAlphaFunc: case glStencilOp: case glEnable: case glDisable: case glColorMask: case glStencilMask: case glBlendFunc: case glBlendEquation:
         case glBlendFuncSeparate: case glDepthMask: case glDepthFunc: case glIgnoreStyles:
            return C_STATE;
         case glBuffer: case glClear: case glBindFramebuffer: case glDoStartFrame: case glDoStartFrameText: case glDoEndFrame: case glViewport: case glDoStartFrameFx:
         case glDoEndFrameFx: case glClearColor: case glClearDepth: case FBORenderChunkStart: case FBORenderChunkEnd: case glDoStartFrameNoZoom: case glDoStartFrameFlipY:
         case glLoadIdentity: case pushIsoView: case popIsoView: case NewFrame: case releaseFBORenderChunkLock:
            return C_FRAME;
         default:
            return C_OTHER;
      }
   }

   private static void flushRun() {
      if (pendingCtx >= 0 && pendingQuads > 0) {
         hist[pendingCtx][pendingQuads == 1 ? 0 : pendingQuads <= 4 ? 1 : pendingQuads <= 16 ? 2 : 3]++;
         cDraws[pendingCtx]++;
         if (pendingCtx != 2) {
            frameDraws++;
         }
      }
      pendingQuads = 0;
      pendingCtx = -1;
   }

   /** RingBuffer.prepareCurrentRun: a command that is not a sprite (it joins the current run's command list). */
   public static void op(zombie.core.textures.TextureDraw d) {
      zombie.core.textures.TextureDraw.Type t = d.type;
      opCount[t.ordinal()]++;
      opsMask |= 1 << opClass(t);
      if (t == zombie.core.textures.TextureDraw.Type.StartShader) {
         int c = ctx();
         starts[c]++;
         if (d.a == progNow) {
            startsSameProg[c]++;
         }
         progNow = d.a;
      } else if (t == zombie.core.textures.TextureDraw.Type.FBORenderChunkStart) {
         bake = true;
      } else if (t == zombie.core.textures.TextureDraw.Type.FBORenderChunkEnd) {
         bake = false;
      }
   }

   /** RingBuffer.prepareCurrentRun: a new state run starts with this entry (the flags: what differs from the run before). */
   public static void runStart(zombie.core.textures.TextureDraw d, boolean first, boolean attrib, boolean tex0, boolean tex1, boolean tex2) {
      if (d.type != zombie.core.textures.TextureDraw.Type.glDraw) {
         return;
      }
      flushRun();
      int c = ctx(), k;
      if (first) {
         k = C_FIRST;
      } else if (opsMask != 0) {
         k = C_OTHER;
         for (int i = C_MODEL; i <= C_OTHER; i++) {
            if ((opsMask & 1 << i) != 0) {
               k = i;
               break;
            }
         }
         if (d.tex == lastQuadTex) {
            sameTex[c][k]++;
         }
         if (k == C_SHADER && progNow == progAtQuads) {
            sameProg[c]++;
         }
      } else if (attrib) {
         k = C_ATTRIB;
      } else if (tex0) {
         k = C_TEX0;
      } else if (tex1) {
         k = C_TEX1;
      } else if (tex2) {
         k = C_TEX2;
      } else {
         k = C_STYLE;
      }
      cause[c][k]++;
      opsMask = 0;
      lastQuadTex = d.tex;
      progAtQuads = progNow;
      pendingCtx = c;
   }

   /** RingBuffer.add: a sprite quad written into the buffer. */
   public static void quad(zombie.core.textures.TextureDraw d) {
      int c = pendingCtx >= 0 ? pendingCtx : ctx();
      pendingQuads++;
      cQuads[c]++;
      if (d.tex1 != null) {
         qTex1[c]++;
      }
      if (d.tex2 != null) {
         qTex2[c]++;
      }
      if (d.pzoptVD) {
         qVd[c]++;
      }
      if (d.x0 == d.x3 && d.x1 == d.x2 && d.y0 == d.y1 && d.y2 == d.y3) {
         qRect[c]++;
      }
      if (d.getColor(1) == d.col0 && d.getColor(2) == d.col0 && d.getColor(3) == d.col0) {
         qOneCol[c]++;
      }
   }

   private static void censusLog(long fr) {
      flushRun();
      double f = fr;
      for (int c = 0; c < 3; c++) {
         if (cQuads[c] == 0) {
            continue;
         }
         double q = cQuads[c], dr = Math.max(1L, cDraws[c]);
         StringBuilder sb = new StringBuilder(512);
         sb.append(String.format(java.util.Locale.ROOT,
            "ring census %s: draws/f=%.1f quads/f=%.1f quads/draw=%.2f | draws of 1 quad %.0f%%, 2-4 %.0f%%, 5-16 %.0f%%, 17+ %.0f%% | new draw because (per frame; same texture as the draw before)",
            CTX[c], cDraws[c] / f, q / f, q / dr, 100.0 * hist[c][0] / dr, 100.0 * hist[c][1] / dr, 100.0 * hist[c][2] / dr, 100.0 * hist[c][3] / dr));
         for (int k = 0; k < CAUSES.length; k++) {
            if (cause[c][k] > 0) {
               sb.append(String.format(java.util.Locale.ROOT, " %s=%.1f", CAUSES[k], cause[c][k] / f));
               if (k >= C_MODEL && k <= C_OTHER) {
                  sb.append(String.format(java.util.Locale.ROOT, "(%.1f)", sameTex[c][k] / f));
               }
            }
         }
         sb.append(String.format(java.util.Locale.ROOT,
            " | shader starts/f=%.1f, same program as the start before %.1f, draws after a restart of the program already in use %.1f | quads with tex1 %.1f%%, tex2 %.1f%%, depth pair %.1f%%, axis-aligned %.1f%%, one colour %.1f%%",
            starts[c] / f, startsSameProg[c] / f, sameProg[c] / f, 100.0 * qTex1[c] / q, 100.0 * qTex2[c] / q, 100.0 * qVd[c] / q, 100.0 * qRect[c] / q, 100.0 * qOneCol[c] / q));
         Log.info(sb.toString());
      }
      Integer[] order = new Integer[opCount.length];
      for (int i = 0; i < order.length; i++) {
         order[i] = i;
      }
      java.util.Arrays.sort(order, (a, b) -> Long.compare(opCount[b], opCount[a]));
      StringBuilder sb = new StringBuilder("ring census commands/f:");
      for (int i = 0; i < 16 && opCount[order[i]] > 0; i++) {
         sb.append(String.format(java.util.Locale.ROOT, " %s=%.1f", TYPES[order[i]], opCount[order[i]] / f));
      }
      Log.info(sb.toString());
   }

   private static void censusReset() {
      for (int c = 0; c < 3; c++) {
         java.util.Arrays.fill(cause[c], 0L);
         java.util.Arrays.fill(sameTex[c], 0L);
         java.util.Arrays.fill(hist[c], 0L);
         cDraws[c] = cQuads[c] = qTex1[c] = qTex2[c] = qVd[c] = qRect[c] = qOneCol[c] = sameProg[c] = startsSameProg[c] = starts[c] = 0L;
      }
      java.util.Arrays.fill(opCount, 0L);
   }

   /** RingBuffer.render start: the buffer's vertices / indices so far (four vertices a quad). */
   public static long renderBegin(int vertexCursor, int indexCursor) {
      if (!ON) {
         return 0L;
      }
      if (inUi) {
         uiQuads += vertexCursor >> 2;
         uiIdx += indexCursor;
      } else {
         quads += vertexCursor >> 2;
         idx += indexCursor;
         frameQuads += vertexCursor >> 2;
      }
      return System.nanoTime();
   }

   /** RingBuffer.render end. */
   public static void renderEnd(long t0) {
      if (ON && inBuild) {
         nestedRunNs += System.nanoTime() - t0;
      }
   }

   /** VBORenderer.flush: the bytes of vertices and indices uploaded. */
   public static void vbo(int vertexBytes, int indexBytes) {
      if (ON) {
         vboBytes += vertexBytes;
         vboIdx += indexBytes;
         vboFlushes++;
      }
   }
}
