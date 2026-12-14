# AMD on Windows: crashes with sun / cloud shadows, fog and god rays (2026-12-14)

Reports: GitHub #101 (sun shadows, crash at the first sunlit frame), #143 (fog pass, RX 7900 XTX, crash at the first fog
draw, `fogPass=false` stable), #114 (closed), Discord d4eh 2026-12-07 / 12-14 (RX 9060 XT, driver 32.0.32029.2010, release
25212dd7 on 42.23): "disable god rays, fog and cloud shadows" and it runs. #101, #143 and #114 all fault at
`atio6axx.dll+0xc0ead5`.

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
| `flip-amd-on-day4` | all on, shared copy of the viewport only | see below | |

DEPTH32F and the bind path of the cloud composite are close to free; the copy is the cost, so `FBORenderCell` opens a
sharing window round its late group (`AmdSafe.shareBegin` / `shareEnd`: outline finish, capsule shadows, god rays queue,
fog; none writes depth, the outline writes its stencil codes before it copies) and the fog pass reads the same copy instead
of its own blit. `flip-amd-on-fog2` (fog preset + sun shadows + god rays): fog, its depth-aware edges and the shadows drawn
as with the switches off. No GL errors in any run. This proves the new paths draw correctly; whether they stop the Windows
crash needs an AMD player on Windows.

Known side effect of `amdDepth32f`: stock `SavefileThumbnail` blits depth + stencil between its D24S8 renderbuffer and the
world framebuffer, which fails (GL_INVALID_OPERATION) with mismatched formats: at worst a one-frame glitch at a save.

## For a tester

Install the test build, turn sun shadows, cloud shadows, fog and god rays back on, play. Send `Zomboid/console.txt` either
way (it has the `amd safe:` line). If it runs, add one key at a time to `Zomboid/pzopt/options.ini` (`amdCloudNoBindless=off`,
then `amdDepthCopy=off`, then `amdDepth32f=off`, each alone) to tell which one stops the crash, so only that one stays on in
the release.
