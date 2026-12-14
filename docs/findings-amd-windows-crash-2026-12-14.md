# AMD on Windows: crashes with sun / cloud shadows, fog and god rays (2026-12-14)

Reports: GitHub #101 (sun shadows, crash at the first sunlit frame), #143 (fog pass, RX 7900 XTX, crash at the first fog
draw, `fogPass=false` stable), #114 (closed), Discord d4eh 2026-12-07 / 12-14 (RX 9060 XT, driver 32.0.32029.2010, release
25212dd7 on 42.23): "disable god rays, fog and cloud shadows" and it runs. #101, #143 and #114 all fault at
`atio6axx.dll+0xc0ead5`.

## Status (2026-12-14, 20:00)

| Crash | Cause found | Fix | Confirmed on AMD Windows |
|---|---|---|---|
| Cloud shadows on: dies while the world loads | AMD's shader compiler on the bindless cloud-patched chunk composite (crash dump) | `amdCloudNoBindless` | **yes** (d4eh, build 1: every load reached the world) |
| God rays on: dies in the first world frame | the god rays' mesh map (`OccMeshMap.render`, `godRaysVis=mesh`, default since 52286a9f), its first draw (GL trace, build 2) | none yet; `godRaysVis=dda` is the candidate | waiting: d4eh tries `godRaysVis=dda` |
| Fog pass (#143) | reading the scene depth while drawing into it (suspected) | `amdDepthCopy` | not yet: build 1 turned its copy off on a stale GL error (fixed in build 2) |
| Sun shadows (#101) | unclear: capsule shadows + the depth copy ran fine in d4eh's build-2 trace | — | d4eh had played with sun shadows on and god rays / fog / clouds off |
| God rays + fog off, ~4 s in (build 1, 13-55) | unknown; maybe one of the new switches (DEPTH32F / copy) | — | waiting: d4eh's god-rays-off run with the trace |

Builds: pre-release 1 `amd-test-e5280432-20261214` (replaced), pre-release 2 `amd-test-513d7487-20261214` (switches + GL trace).
GitHub: test-build comments on #101 / #143 (17:34, still point at build 1), no replies; build 2 zip downloaded 3 times.
Next: d4eh's `godRaysVis=dda` and god-rays-off results, then build 3 = god rays on `dda` automatically on AMD + Windows, finer
trace marks inside `OccMeshMap.render` (buffer upload, solid draw, crown draw) to fix the mesh path itself, and whatever the
god-rays-off trace shows; then keep only the switches that matter, merge, release.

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
