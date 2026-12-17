# AMD on Windows: crashes with sun / cloud shadows, fog and god rays (2026-12-14)

Reports: GitHub #101 (sun shadows, crash at the first sunlit frame), #143 (fog pass, RX 7900 XTX, crash at the first fog
draw, `fogPass=false` stable), #114 (closed), Discord d4eh 2026-12-07 / 12-14 (RX 9060 XT, driver 32.0.32029.2010, release
25212dd7 on 42.23): "disable god rays, fog and cloud shadows" and it runs. #101, #143 and #114 all fault at
`atio6axx.dll+0xc0ead5`.

## Status (2026-12-15): cause found by the tester, fixed, released (`b42.23.0-20261215-1158-a2c716a1`)

d4eh (RX 9060 XT, driver 32.0.32029.2010) isolated the crash in a standalone LWJGL program and sent a patch:
**AMD's Windows OpenGL driver crashes when a draw runs with `GL_ALPHA_TEST` enabled and a fragment shader that has no colour
output at location 0** (an empty shader, `gl_FragDepth` only, or outputs from location 1 on). The sprite renderer leaves the alpha
test on (`glAlphaFunc(GL_GREATER, 0)`), and these passes drew that way:

| Pass | Shader | Colour output before | Found by | Seen as |
|---|---|---|---|---|
| Sun shadow atlas, tile clear | `ShadowAtlas.CLEAR_FRAG` | none | tester | trace ends at `ShadowAtlas$Flush` (#101) |
| God rays mesh map, solids | `OccMeshMap.DEPTH_FRAG` | none | tester | trace ends at `godrays meshmap` |
| Fog, depth downsample | `FogPass.DOWN_FRAG` | location 1 only | tester | very likely #143 (first fog draw) |
| Torch shadow map | `TorchShadowMap.CELL_FRAG` | none | tester | not seen in a trace |
| Target outline, far crowd's hidden parts | `OccludedOutline.ATLAS_FRAG` | none (`gl_FragDepth`) | our scan afterwards | not reported |

Fix: each shader writes `vec4(1.0)` to output 0, which passes the alpha test; the target has no colour buffer there, or colour
writes are masked, so nothing more is drawn. The mesh map's crowns (`CROWN_FRAG`) wrote a lone float, whose alpha is undefined; it
writes alpha 1 now. `Ssr.MOVING_FRAG` has no output either, but its pass switches the alpha test off. `tests/pzopt/FragmentOutputTest`
fails the test run when a fragment shader constant has no colour output 0 (it names all five on the code before the fix).

Evidence from the tester: standalone, the four original shaders crash and the fixed ones run, two rounds each; 15 of the 16 latest game
crashes in their event log are at `+0xc0ead5`, the 16th at `+0x1f4ac1b` (the cloud shadow compiler crash, separate). In the game,
the fixed build with `godRaysVis` and `sunShadowMeshes` back at their defaults: 30,259 frames in about 6 minutes, normal exit, all four passes ran
(fog for at most the last minute and a half).

| Switch | Now | Why |
|---|---|---|
| `amdCloudNoBindless` | auto, keep | the separate crash in the driver's shader compiler; confirmed on build 1 |
| `amdDepth32f`, `amdDepthCopy` | auto, probably not needed | guesses at the crash explained above; every tester run so far had them on. Turn the default off once an AMD Windows player ran with both `off` |
| `amdTrace` | off by default (was auto) | it called `glFinish` before every pass for the first 60 s; `amdTrace=on` brings it back |

Before / after on the desktop (RTX 4090, 5120x2160, uncapped, spinning S:450 route, runs `amdalpha2-{base,fix}-{day,night}`, one run each):

| Scene | fps before | fps after | p99 before | p99 after |
|---|---|---|---|---|
| Day 15:00, heavy fog, max zoom | 156.8 | 166.9 | 17.1 ms | 17.5 ms |
| Night 01:00, torch, lamps, crowd=60 | 336.2 | 336.4 | 7.9 ms | 8.0 ms |

GPU per draw is unchanged (torch map 207.0 / 207.6 us by day, 214.9 / 215.3 at night; fog 297.2 / 295.5; outline 14.0 / 14.3 and 13.6 / 12.9), fog, torch
shadow and lamps look the same in recording frames, and the mesh map, sun atlas, torch map and outline passes all ran without a
failure line. The first launch compiles the changed shaders once.

Not confirmed yet: the outline fix on AMD Windows, a second AMD card (#101, #114, #143), and the two depth switches off.
Also fixed from the report: `scripts/bytecode-audit.py` compared 0 methods on Windows and passed (path separator, command line
length); it now works in batches and fails when it compared nothing.

The sections below are the investigation as it went; their guesses at the cause (feedback loop, 24-bit depth) are superseded.

## What the logs and the dump show

Two different crashes, both inside AMD's OpenGL driver:

1. **Cloud shadows on: dies while the world loads.** Every such console stops right after `cloud shadows: patched into
   media/shaders/chunkShader.frag (kept terms bindless)`. d4eh's 9.4 GB full dump (12-07) is a null read
   (0xc0000005) at `atio6axx.dll+0x1f4ac1b` on a driver-internal thread whose stack (376 atio frames) and strings
   (`lpc_fragment_`, `lpc_fragment_7`) are the driver's shader compiler compiling a fragment shader. Every patched chunk
   composite in the dump's memory is the bindless variant (`#version 420` + `GL_ARB_bindless_texture : require` +
   `PZC_HANDLE_INTS`, sampler2D built from two uint halves). AMD's offline compiler (RGA 2.15, gfx1200) builds all 14
   variants without error: the crash is in the Windows GL driver's own path, not in the GLSL.
2. **Cloud shadows off, sun shadows on: dies 1-4 s into the world**, right after `capsule shadows: pass ready` (#101), or
   right after `god rays: buffer 480x270 RGBA8` with god rays on. #143 dies at the first fog draw. All three passes
   sample the scene depth texture that `FogPass.sceneDepthAsTexture` puts in place of the world framebuffer's
   DEPTH24_STENCIL8 renderbuffer:
   - the capsule shadows and the fog composite (below 100 %) bind it **while drawing into the framebuffer it is attached
     to** (a rendering feedback loop: undefined in GL, tolerated by NVIDIA and Mesa); the occluded outline reads its
     stencil the same way;
   - the god rays read it into their own buffer (no feedback loop), and still crashed: AMD hardware has no 24-bit depth
     (their Vulkan drivers do not even offer D24S8), so the GL driver emulates it and converts on sampled reads.

No AMD card on Windows here, so each cause is a switch (`pzopt.AmdSafe`), `auto` = on only for AMD's driver on Windows
(GL_VENDOR ATI / AMD, renderer not Mesa), `on` / `off` forced, in `Zomboid/pzopt/options.ini`:

| Key | What it changes |
|---|---|
| `amdDepth32f` | the scene depth texture is DEPTH32F_STENCIL8 (no emulated 24-bit depth) |
| `amdDepthCopy` | capsule shadows, god rays, the outline and the fog read a blitted copy of the depth / stencil (one copy of the viewport a frame) |
| `amdCloudNoBindless` | cloud shadows patch the chunk composite without bindless handles (the texture-bind path: no sun-step fade) |

The console prints one line: `amd safe: vendor "...", renderer "...", AMD on Windows true|false; amdDepth32f ...`.

## Checked on the flip (Radeon 890M, Mesa radeonsi, Linux) with all three forced on

Church-square walk at max zoom (sun + cloud shadows, god rays, every Visuals key), 1920x1080, GPU time from the overlay's
timer query (median, last two thirds of the run):

| Run | Switches | GPU ms p50 | fps |
|---|---|---|---|
| `flip-amd-off-day2` | all off | 8.85 | 96 |
| `flip-amd-nocopy-day` | depth32f + cloudNoBindless | 9.00 | 93 |
| `flip-amd-on-day2` | all on, a blit per pass (four a frame) | 11.35 | 58 |
| `flip-amd-on-day3` | all on, one copy shared by the late group | 10.01 | 83 |
| `flip-amd-on-day4` | all on, shared copy of the viewport only (window racy, see below) | 9.28 | 91 |
| `flip-amd-v2-cost` | all on, the window queued in the render stream | 8.95 | 98 |

DEPTH32F and the bind path of the cloud composite are close to free; the copy is the cost, so `FBORenderCell` opens a
sharing window round its late group (`AmdSafe.shareBegin` / `shareEnd`: outline finish, capsule shadows, god rays queue,
fog; none writes depth, the outline writes its stencil codes before it copies) and the fog pass reads the same copy instead
of its own blit. `flip-amd-on-fog2` (fog preset + sun shadows + god rays): fog, its depth-aware edges and the shadows drawn
as with the switches off. No GL errors in any run. This proves the new paths draw correctly; whether they stop the Windows
crash needs an AMD player on Windows.

Known side effect of `amdDepth32f`: stock `SavefileThumbnail` blits depth + stencil between its D24S8 renderbuffer and the
world framebuffer, which fails (GL_INVALID_OPERATION) with mismatched formats: at worst a one-frame glitch at a save.

## First test build on the RX 9060 XT (d4eh, 2026-12-14 evening, pre-release amd-test-e5280432-20261214)

Three logs, all three switches on by `auto`:

- **Cloud shadows: fixed.** Every load passed the patched `chunkShader.frag` (no bindless now) into the world; before, every
  load died right there.
- God rays on: the copy was made, then the game died right after `god rays: buffer 480x270`, as before. Reading a DEPTH32F
  copy (no feedback loop) still crashes there, so neither the feedback loop nor the 24-bit format explains the god rays.
- God rays off: `depth copy blit failed (GL error 0x506)`, the passes fell back to the scene's own depth and the game died at
  the first fog draw (#143). The check read `glGetError` without draining it first: the 0x506 was most likely an earlier
  draw's, and it turned the copy off for the session. Fixed (drained before the blit).
- God rays and fog off: died ~4 s into the world. With the same features off and the stock D24S8 / in-place reads the game
  had run (d4eh's earlier bisect), so DEPTH32F or the copy may add a crash of its own, unless this one was random.

Two bugs of the first build: the sharing window (`shareBegin` / `shareEnd`) ran on the game thread while it recorded the
frame, but the copies happen later on the render thread, so the window was racy (now two queued drawers); and the stale-error
check above.

## The GL trace (`amdTrace`, second test build)

The driver kills the game without a Java trace, and d4eh has SSR, pixel and voxel light, entity shadows and the occlusion mesh
on too, so the logs cannot say which pass dies. `amdTrace` (auto = AMD on Windows, the first `amdTraceSeconds` = 60 s of the
world): before every pzopt drawer the render thread runs (hook in `TextureDraw`'s generic drawer case), every GPU section of
the frame (`GpuSections` begin / end / markNow, queued even with GPU sections off), every god rays stage (`GodRays.Timing`)
and every depth copy, it calls `glFinish` and writes the name to `Zomboid/pzopt/gl-trace.txt` with an unbuffered write
(rolls over to `gl-trace.old.txt` at 8 MB). The last line names the pass whose CPU calls or GPU work killed the driver.
Flip, `flip-amd-v2-trace`: 738 frames in 20 s, ~210 lines a frame (4 MB), the late group shows one `depth copy` and the god
rays' `shared` reuse each frame.

## Second test build on the RX 9060 XT (d4eh, 14:38, recommended optimizations + every enhancement)

`gl-trace.txt` (124 lines, world frame 0) ends:

```
695 f0 CapsuleShadow$Frame
746 f0 depth copy (fbo 259)
749 f0 GodRays$Frame
775 f0 godrays update
777 f0 godrays meshmap
```

The console has `occ mesh map: 4096^2 DEPTH16 + crowns 1024^2 x 3 R32F ready` (shaders linked), so the first
`OccMeshMap.render` kills the driver. Capsule shadows and the depth copy ran and finished on the GPU before it. The mesh
map draws attributeless (`gl_VertexID` into an `RGBA32I` texture buffer of quads; the capsule shadows also draw attributeless
and survive) into a 4096² DEPTH16 target, then the "crowns" into three R32F targets with per-target blend equations ADD /
MAX / MIN (`glBlendEquationi`). `godRaysVis=mesh` became the default in 52286a9f, which is when d4eh's god rays crash began
(12-07); `dda` never draws this map.

## For a tester

Install the test build, turn sun shadows, cloud shadows, fog and god rays back on, play. Send `Zomboid/console.txt` and
`Zomboid/pzopt/gl-trace.txt` (plus `gl-trace.old.txt` if there is one) either way. If it runs, add one key at a time to `Zomboid/pzopt/options.ini` (`amdCloudNoBindless=off`,
then `amdDepthCopy=off`, then `amdDepth32f=off`, each alone) to tell which one stops the crash, so only that one stays on in
the release.
