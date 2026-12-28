# The finished ground kept from frame to frame (2026-12-26)

**Result.** `keepPicture` (off by default): the uncapped 120 km/h east drive on the RTX 4090 at 5120x2160 went from 834 fps (825 / 840 / 836) to 1,152 fps (1,129 / 1,183 / 1,101 / 1,194), p99 3.4 to 3.0 ms,
p99.9 6.0 to 5.0 ms, worst frame unchanged (17-20 ms). GPU load 97 -> 81 %, game thread 66 -> 81 % of a core. Spin 489 to 584 fps, zoom cycle 715 to 851 (one run a side). No `-Ddebug=true`, finish pass on, on both sides.

**Why.** Every frame laid 305-335 chunk pictures over the whole screen: about 700 us of GPU time, the largest single part of the frame. On the drive only 0.3-0.5 of them change a frame.

**Ceiling, measured first** (with `-Ddebug=true`, so only for the comparison): composite 779 us. Putting a kept picture back: shader copy of colour and depth 133 us, colour alone 53, depth alone 77,
`glCopyImageSubData` 304, blit 270. What is drawn afterwards got 0-20 us slower.

**How.** The picture is screen-sized (RGBA8 and 32-bit float depth, 88 MB at 5K) and wraps around, so scrolling is an offset. A frame redraws the strips the camera uncovered and the rectangles of chunk pictures
that were baked, appended to, came, went or moved: 0.3-0.4 % of the screen on the drive, about 2 % in a storm. One pass then copies colour and depth into the world buffer. Depth is kept relative to a fixed chunk; the
whole picture is redrawn when the camera's chunk is too far from it, after a zoom, or when over 70 % of the screen changed.

**Camera.** Scrolling needs whole-pixel steps (`cameraWholePixels`, switched on by `keepPicture`). The rest of the step goes to the model cameras, so models and ground stay within 0.03 px of each other. Cost, one run a side
at zoom 2.5: ground unevenness 0.51 to 0.64 px rms, car 0.50 to 0.63 px. Not judged by eye in motion.

**Split** (`gpuSections`, `devKeepAlternate=200`): composite 695 us old, 155 us new (copy 123 us; redraw 44 us when needed).

**Parity** (`devKeepCheck=10`, against a full redraw under the same camera): 12,950 frames over drive, spin, zoom cycle, night with torch and storm, no patch (more than 64 differing pixels in a 64 x 64 tile; worst 58).
Scattered single pixels: on the drive 0.001 % differ by more than one colour step (some by up to 197), 0.01 % in depth by more than a square. Probably rounding between chunk pictures at nearly equal depth; not proven.

Checked again by the coordinator in scenes not used before: a rainy evening drive through Rosewood (`co-kp-town`, 1,700 frames, worst tile 35 px) and a morning walk through town at zoom 1.5 (`co-kp-walk`, 1,600 frames,
worst tile 10 px): no patch.

**Falls back to today's path:** split screen, HDR, upscaling, far-level pictures, macOS, an unexpected viewport, thumbnails, any error (by code, not run); a frame in which the zoom moves (seen). Whatever switches
`compositeMdi` off (per-pixel light, relief, reflections, sun shadows, sway, god rays, sprite filter, ambient occlusion) makes `keepPicture` do nothing.

**For later work:** code that writes into a chunk picture outside the normal bake must call `KeepPicture.chunkEnd`, or the change shows only when that picture is drawn again.

**Open.** AMD, Intel, Windows, split screen, multiplayer, mods, snow, the menu entries. The game thread is now the busier side (94-96 % in the spin and the zoom cycle). One drive (kp-on4) ended in a null building error in
chunk loading, in code this change does not touch.

**Runs** (harness/runs/): kp-off1..3, kp-on1, 2, 3, 5 (kp-on4 invalid), kp-spin-off / on, kp-zoom-off / on, kp-ab1, kp-probe1, kp-chk2, kp-chk-spin, kp-chk-zoom, kp-chk-night, kp-chk-storm, kp-still, kp-jit-off / on, kp-smoke.
