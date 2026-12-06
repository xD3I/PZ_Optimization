# Minecraft-mod techniques, package draws: the renderer plumbing of Sodium and Iris (2026-12-05)

Worktree `~/pzopt-wt/mc-draws` (branch `mc-draws`, from master 4a32f003), game 42.23.0-RC2 (a394c913e1), desktop RTX 4090
(NVIDIA 620.73.04). Every run: headless gamescope 5120x2160, uncapped, `--install opt`, standard config, the spin scene
(`route=S:450 turn=90 zoom=max`, ~450 fps, GPU 92-95 % busy). All new keys default off; nothing changed by default.

## Summary
Only the composite multi-draw (`compositeMdi`, an existing key) clears the bar on 42.23: -0.20 to -0.25 ms GPU and about
-0.12 ms render thread a frame. The shared index buffer is a consistent but smaller gain (about -0.07 ms GPU, -0.05 ms render thread).
The other techniques are each bounded at <= 0.03 ms, or measured equal to stock (no-error context, program binary cache,
parallel shader compile).

## Method
- In-run alternation by the wall clock (`devGlAlternate`, `GlModern.clockPeriod`). `devRingCycle` cycles one form per
  period (off, shared, pad, split, repeat, uniform, aa), each period paired with its neighbouring off periods; bootstrap
  95 % intervals (`harness/ringab.py`). The form `aa` changes nothing: the A/A placebo in the same run. `compositeMdi`
  variants are cycled through `devMdiCycle` and read per GPU section (`harness/glab.py`).
- Context and launch properties (no-error context, program cache, parallel compile): 3 whole launches a side,
  interleaved.
- Bar: 0.2 ms game thread, 0.1 ms GPU, 50 MB, or a tail gain over three runs a side.

## T1 census of the render thread's frame (devGlCensus, RingStats)
- About 26,700 GL calls a frame. World sprite draws: 1,400-1,850 a frame at 1.06-1.74 quads a draw (97-100 % one quad).
- Why a new draw starts (per frame): state commands between sprites 860-1,110, shader starts 455-670, a texture change
  alone 46-62, models 28-37. Only 60-110 of those breaks have the same texture as the draw before: textures are not what
  breaks the batches; the game's interleaved state commands are.
- Same value set again (per frame, of calls): glEnable 1,650 of 2,591 (GL_TEXTURE_2D 451 of 923), glEnableVertexAttribArray
  730 of 1,145, glActiveTexture 436 of 3,947, glVertexAttribPointer 356 of 848, glUniform1f 315 of 985, glDepthMask 285
  of 2,428, glUniform1i 279 of 290, glDepthFunc 194 of 1,913; glUseProgram about 0. About 4,600 a frame. Top sites:
  SpriteRenderer.StateRun.render's glEnable(GL_TEXTURE_2D) (345), VBORenderer.setVertexAttribArrays (186), the
  GLStateRenderThread restore() setters (about 350), the model / vehicle draw path (about 300).
- Ring buffer 254-519 KB a frame; sprite build 1.0-1.9 ms a frame on the render thread.
- Programs: 48 game + 2 pzopt programs per launch, 150-180 ms of render thread in all; the driver's part (compile + link)
  is about 35 ms. Most of the rest is the game's own unit preparation (about 95 ms) and uniform walk (35-85 ms).

## T2 no-error context (glNoError, pzopt.GlContext)
Asks GLFW for GLFW_CONTEXT_NO_ERROR; if the window cannot be created with the hint, it is created again without it.
The NVIDIA context came up no-error (flags 0x8, no fallback) and ran clean. 3 launches a side: frame 2.239 vs 2.200 ms
(+0.039, launch sd 0.036), GPU 2.054 vs 2.032 ms, p99 6.65 vs 6.44 ms. No gain: NVIDIA's validation is not a cost at
this call rate.

## T3 batch-break removal (bound: devRingSplit)
Each sprite quad drawn as its own draw: +185 draws a frame [+40, +375], GPU -0.012 ms [-0.055, +0.029], render thread
+8 µs [-21, +36]. One more draw costs <= 0.16 µs GPU and <= 0.2 µs render thread, so merging the 60-110 same-texture
breaks a frame is worth <= about 0.02 ms. Not built.

## T4 multi-draw composite (compositeMdi; Sodium's region arenas)
Within one run, stock against 16 / 8 / 4 / 2 / 1 textures a multi-draw and kall (one bindless multi-draw for the whole
composite, the region-arena bound):
| variant | composite GPU vs stock (749 µs) | composite render thread vs stock (144 µs) | whole-frame GPU |
|---|---|---|---|
| k16 | -165 µs [-184, -145] | -127 µs | -0.228 ms [-0.286, -0.171] |
| k8 | -151 µs | -104 µs | -0.243 ms [-0.300, -0.188] |
| k4 | -127 µs | -123 µs | -0.204 ms |
| k2 | -78 µs | -121 µs | -0.124 ms |
| k1 | +21 µs [-3, +45] | -116 µs | 0.000 ms |
| kall | -159 µs [-180, -138] | -91 µs | -0.211 ms |
Frame time: k16 -0.204 ms [-0.307, -0.101], k8 -0.254 ms [-0.356, -0.160]. The GPU gain comes from batching textures
(k1, one texture a multi-draw, gets the render-thread saving but nothing on the GPU), and a single multi-draw over all
textures adds nothing over 16. Clears the bar on this GPU. The earlier flip (AMD) reading of +0.15 ms is still open.

## T5 compact vertex format (bound: devRingPad)
Each vertex padded from 36 to 72 bytes: ring writes +162 µs [+95, +245], sprite build +166 µs [+45, +299], GPU
+0.010 ms [-0.044, +0.057]. A packed format with half the bytes is therefore worth at most about 0.08 ms of render
thread and nothing measurable on the GPU. Not built.

## T6 program binary cache and parallel compile (programCache, shaderParallelCompile)
The cache keys each linked program's glGetProgramBinary by driver strings + unit types + attribute bindings + final
source (ProgramCacheKeyTest) and loads it with glProgramBinary. Hit launches loaded 50 of 50 programs (binary load
31-39 ms). 3 launches a side: boot 6.19 vs 6.18 s, program builds 172 vs 162 ms, load 5.50 vs 5.59 s. The cache can only
remove the driver's part (about 35 ms), and NVIDIA's binary load costs about as much. KHR_parallel_shader_compile (all of a
program's units issued before the first status query): boot 6.38 s, builds 161 ms. No gain for either on NVIDIA (its
own shader disk cache is warm). A first launch with the cache stores the binaries (+12-60 ms). The directory is
emptied on every pzopt build change. Not measured on Mesa / the laptops.

## T7 uniform and state elision (bound: devGlRepeat; uniformCache re-measured)
A doubling trampoline repeats 11 setters (glEnable ... glUniform1i) with the same arguments (about 14k extra same-value
calls a frame): render thread +73 µs [+47, +104] (about 5 ns a call), GPU +0.031 ms [-0.014, +0.083]. Eliding the
4,600 real repeats is therefore worth at most about 0.025 ms render thread. `uniformCache`: GPU -0.008 ms
[-0.062, +0.054], build -6 µs. Not built (caveat: a driver that re-validates after any same-value call is not captured
by doubling).

## T8 shadow-pass culling (bound: devSunAlternate)
With sunShadows and 120 extra characters, the capsule shadow pass costs +108 µs mean / +125 µs median of GPU
(4,093 / 4,171 frames). The pass already draws only on-screen models, culls each caster by reach and sun cone, and the
static sun shadow is baked. More culling can return only part of that 0.11-0.125 ms. Not built. The torch shadow map
(night) was not measured.

## T9 shared index buffer (ringSharedIndex, pzopt.RingIndex)
One static index buffer (0,1,2, 0,2,3 for 8,192 quads); a quad with the other diagonal writes its vertices rotated by
one: same triangles, same vertex order. No index writes and no index-buffer map / unmap per vertex buffer.
In-run cycle (41 pairs): GPU -0.073 ms [-0.153, -0.010], frame -0.075 ms [-0.248, +0.062], sprite build -49 µs
[-120, -3]; >4.17 ms frames 1.39 vs 1.92 %. Separate on/off run (50 pairs): GPU -0.055 ms [-0.112, -0.003], build
-83 µs [-129, -39]. Real, under the 0.1 ms GPU bar on its own.

## Not measured
Mesa / AMD / the laptops (program cache, parallel compile and the no-error context may differ there; compositeMdi's flip
regression is open); the torch shadow map; game-thread effects (none of these touch the game thread).
