# Hidden surfaces in the chunk composite: MoreCulling / Sodium culling techniques (2026-12-05, package cull)

Minecraft-mod techniques pass, package `cull`, worktree `~/pzopt-wt/mc-cull` (branch `mc-cull` from master `4a32f003`,
Build 42.23.0-RC2 `a394c913e1`). Every number is from wrapped runs (headless gamescope 5120x2160), the pass's standard
configuration (uncapped, Enhancements off, tiered zombie updates, G1), desktop RTX 4090, `gpuSections=true`.

## Summary

The chunk-level composite draws one 1024 x 1024 quad per chunk-level texture. The quads overlap, so every screen pixel is
shaded 4.5-5.1 times, and 72-78 % of those fragments are empty texels. Each fragment reads colour and depth and writes
gl_FragDepth, so nothing is rejected early. The one technique that works and leaves the picture exactly as stock is
`compositeCull=mdisc`. It keeps a 32 x 32 coverage mask of each texture, computed on the GPU after every bake, and draws the
stock full quad, but drops every fragment whose mask cell is empty before the colour and depth reads.

- Whole runs, two a side: composite GPU -110 us a frame on the Rosewood spin and the town drive. Counting the mask pass, the
  frame's cell GPU time is -85 us (spin) and -122 us (town). Town drive fps 528.3 -> 559.8 (+6.0 %); spin fps
  418.3 -> 426.8 (+2.0 %, inside the run spread: the spin's game thread is ~88 % busy too).
- Louisville (game-thread-bound): composite GPU -201 to -243 us in-run; fps unchanged by design.
- Exact: still day and night scenes match stock to the screen grain's noise (<= 2/255, 0 px above). The in-frame dual check
  found 0 skipped fragments that would have changed anything, over 101 census frames and 33,000 masked textures (spin,
  Louisville).

Everything else in the package was either inexact, slower, below the bar, or bounded below the bar by its census.
Techniques 2 and 3 and the fog part of technique 6 were settled by census in the second round (last section): each is bounded below the bar.

## What was built

| Key | Default | What |
|---|---|---|
| `compositeCull` | empty (stock) | the composite through `pzopt.Cull`; tokens joined by `+`: `plain`, `mdisc`, `edisc`, `cells`, `rows`, `rev`, `consz`, `pre`, `disc`, `blk`, `flat` (dev bound), `none` (dev), `census` |
| `devCullAlternate`, `devCullCycle` | 0, empty | dev: rotate entries every N frames in one run; GPU section `composite.<entry>` |
| `devCullDiff` | empty | dev: per-frame crop read-back, every entry against the last frame of the first entry (5 s windows) |

Classes: `pzopt.Cull` (new); overrides `FBORenderCell` (frame entry, mask queue and `pzoptCompositeCull` at the composite
site, a copy of `pzoptCompositeMdi`'s loop with the texture's pool index), `TextureDraw` (bake start / end hooks),
`Display.swapBuffers` (dev rigs); `docs/override-edits.md` entry; `tests/pzopt/CullTest.java`.

The mask: per texture, 32 x 32 cells in a 2048 x 2048 RGBA16 atlas (32 MB), indexed by the texture's pool index. Two
full-screen passes on the render thread for each texture a bake finished, queued just before the composite: no read-back,
nothing for the game thread to wait on. Channels:
- R: some texel is not a no-op, meaning any channel above 0 or depth below the cleared 1.0. Dilated by 8 texels, which
  covers the composite's bilinear and trilinear reach with anisotropy 1.
- G: minimum depth in the cell.
- B: every texel opaque.
- A: every texel within R's reach is opaque black.

Availability: GL 4.5 and `ARB_conservative_depth`, not under `CoreGl` (Mac). The path falls back to the stock composite
whenever an Enhancement replaces the composite shader (pixelLight, relief, reflections, sunShadows / cloud shadows,
foliageSway, godRays, spriteFilter other than stock, ambient occlusion), with the combinedFbo debug option, or when
compositeMdi is on.

## Technique 1: overdraw census

Entry `census`, at most once a second, with synchronous queries. It counts:
- fragments per texture: all, non-empty, lit, visible against the final depth, depth-only;
- layers per pixel, from an additive 640 x 270 target read back once;
- for that frame's bakes: fragments written (samples passed), fragment shader invocations, primitives, and the texels left
  at the end.

| Scene | layers / px (max) | non-empty share | visible / non-empty | hidden textures (share of fragments) | empty textures | black textures (share) |
|---|---|---|---|---|---|---|
| Rosewood spin, max zoom | 4.73 (9-11) | 25.5 % | 77.6 % | 7.2 (1.7 %) | 26.5 (4.4 %) | 12 (3.1 %, max 12 %) |
| Town drive 120 km/h | 4.63 (9-13) | 24.0 % | 83.2 % | 6.8 (1.6 %) | 25.4 (4.7 %) | 2.3 (0.5 %) |
| Louisville horde | 5.10 (10-12) | 22.2 % | 83.6 % | 20.8 (5.4 %) | 54.9 (11.1 %) | 259 of 393 (67.7 %) |
| Still scene 01:00, lamps and torch | 4.48 (9) | 27.7 % | 75.9 % | 10 (3.4 %) | 21.1 (2.6 %) | 0.5 (0.15 %) |

Bakes: written / left 1.52 (spin), 1.66 (town), 1.59 (Louisville), 1.27 (night). That is, 34-40 % of the fragments a bake
writes are overwritten later in the same bake. Fragment shader invocations / written 1.3-1.7. Depth-only texels (alpha 0
with depth) are 0 in bakes and about 500 fragments a frame in the composite. In Louisville 15 of 22 census bakes produced
all-black textures (unexplored or unlit squares).

## Technique 5 family and the mask-based composites

Steady per-frame composite GPU time, in us. The first frame of every 5-frame block is dropped (see "Measurement trap").
The CI is the bootstrap 95 % interval of the difference of means against stock in the same run.

| Entry | spin1 | spin2 | spin3 | town1 | Louisville 1 | Louisville 2 | Picture |
|---|---|---|---|---|---|---|---|
| stock | 713 | 740 | 780 | 612 | 636 | 637 | reference |
| plain (own drawer, stock maths) | -42 | -40 | | -31 | | | exact |
| **mdisc** | | **-218 (-242..-192)** | **-214 (-234..-194)** | **-142 (-155..-130)** | **-243 (-260..-227)** | **-201 (-220..-184)** | **exact** |
| mdisc+edisc | | | -255 (-275..-237) | | -187 (-208..-168) | | exact |
| mdisc+blk | | | | | | -234 (-249..-218) | exact (blkLost 0) |
| mdisc+consz | | -192 | | | | | exact |
| cells | -21 | -8 | | -41 | | | rounding: <= 5/255 on ~3 px a frame |
| rows | +64 | +7 | | | | | rounding: <= 3/255 |
| cells+consz | -14 | -50 | | | | | rounding |
| cells+rev / +rev+consz | -78 / -75 | | | | | | inexact: 115k px a frame, up to 172/255 |
| cells+disc | -75 | | | | | | inexact: drops ~500 depth-only px a frame |
| cells+pre | +434 | | | | | | inexact: 324 px, up to 71/255 |
| cells+flat (dev bound, wrong depth) | -415 | | | | | | wrong by design |

Mask pass (`cullmask` section): 30 us a frame on the spin, 20 on the town drive, 16-17 in Louisville, about 15 us per baked
1024 texture. It is bound by memory reads (about 6 MB of colour and depth per texture). Per frame on the town drive: p50
1 us, p99 240 us, p99.9 288 us (bursts of bakes).

Variants:
- (a) Front to back (`rev`): blending is order-dependent at translucent texels. Visibly different; out.
- (b) Opaque depth pre-pass (`pre`): the pre-pass costs as much as the main pass; slower and inexact.
- (c) Conservative depth (`consz`, `layout(depth_greater)` with the vertex at chunk depth + the cell's minimum): no steady
  gain. In the stock back-to-front order almost nothing fails the depth test early.
- (d) Depth from the vertex for planar textures: cannot be bit-exact, because the interpolated depth differs from the
  DEPTH16 texel by rounding. The `flat` dev bound (no depth read, wrong depth) shows the depth read plus gl_FragDepth is
  about 400 us of the cells composite on the spin.
- Small-quad geometries (`cells`, one instanced quad per mask cell; `rows`, one span per row) rasterize only 29-37 % of
  stock's fragments. The extra vertices eat the saving, and splitting the quad moves texel picks by a rounding step, so they
  are not exact.
- `mdisc` keeps the stock geometry, and with it the stock interpolation. It drops empty cells in the fragment shader with
  one fetch from the small, cached atlas.

Whole runs, the key fixed by `--prop`, same build:

| Run | fps | p99 / p99.9 ms | composite mean / median | cell GPU | mask a frame |
|---|---|---|---|---|---|
| spin off 1 / off 2 | 411.1 / 425.4 | 6.3 / 14.6, 6.1 / 15.1 | 742 / 643, 702 / 629 | 2006, 1932 | - |
| spin mdisc 1 / 2 | 412.2 / 441.4 | 6.8 / 15.9, 6.5 / 13.5 | 628 / 487, 596 / 485 | 1927, 1842 | 27.8, 26.1 |
| town off 1 / off 2 | 525.0 / 531.5 | 7.4 / 12.2, 7.5 / 13.3 | 634 / 534, 621 / 523 | 1543, 1526 | - |
| town mdisc 1 / 2 | 551.6 / 567.9 | 7.9 / 13.4, 6.8 / 13.0 | 510 / 420, 527 / 424 | 1409, 1417 | 19.9, 19.4 |

GPU 92-95 % in all eight. Tails: no difference beyond the spread within a side. In a fixed configuration mdisc is 60-80 us
slower than in the in-run cycle; the cause was not found, so the whole-run figure is the one to quote.

Game thread: the drawer submits the composite in 19-25 us against stock's 46-52 us (-27 us a frame). That is below the
bar and does not matter on the GPU-bound scenes.

## Technique 4: chunk-level occlusion (Sodium section occlusion)

Not built. The census is a hard upper bound: textures with non-empty texels and 0 visible samples carry 1.6 % (town),
1.7 % (spin), 3.4 % (night) and 5.4 % (Louisville) of the stock composite's fragments. Skipping them for free saves at most
12-34 us a frame, under the 0.1 ms bar, and less on top of mdisc.

## Technique 6: darkness and fog occlusion (Sodium fog occlusion)

- Black textures are rare in a lamp-lit night (0.15 % of fragments) and in daylight (0.5-3.1 %). They are 67.7 % of
  composite fragments in the Louisville horde scene.
- `blk` (with mdisc or cells, the colour read skipped where every texel the filter can reach is opaque black) is exact:
  0 wrong fragments in 38 census frames. It measured -33 us in Louisville and -10 us on the spin (floor ~25-50 us):
  no gain.
- Not baking black textures: a black texture still holds the silhouettes' alpha and depth, so only re-bakes that leave a
  black texture black are no-ops. Hard bound in Louisville, even if every black bake were skipped for free: 2/3 of the bake
  phase = 0.13 ms game thread (< 0.2 ms) and 2/3 of 63 us bake GPU = 42 us (< 0.1 ms). Not built.
- Fog: measured in the second round (last section): the fog never reaches alpha 1.0 over a chunk texture, hard bound 0.

## Techniques 2 and 3: per-sprite opacity class and bake-time covered-sprite culling (MoreCulling, Sodium face culling)

Not built. First-round bounds below; the second round (last section) measured the covered share per bake.
- Census: 34-40 % of the fragments a bake writes are overwritten within the same bake.
- GPU bound: bake GPU is 83-130 us a frame, so <= 33-44 us a frame even if bakes were purely fragment-bound. Under the bar.
- Game-thread bound: the whole chunk-bake phase is 0.13 ms (town, 7 %), 0.19 ms (Louisville, 4 %) and 0.25 ms (spin,
  10 %, but GPU-bound). Only the sprites a bake fully covers could be saved, and the opacity test is not free, so the
  realistic gain is a fraction of that.
- This is not a hard bound on the spin. The technique stays open: opacity classes would have to come from the pack files'
  pixel data (the game's own masks are alpha > 0, not alpha = 1).

## Measurement trap (in-run alternation of composite paths)

The first frame after every switch between the stock composite and a pzopt drawer, in either direction, costs 1.1-1.9 ms
more composite GPU on NVIDIA. With 5-frame blocks, 72 % of the slow composites sat at block index 0. Means of whichever
entry follows a path switch are inflated. Drop the first frame of each block, or compare medians, before quoting a gain.
This package's first figures (-554 us on the spin) were inflated by it; every number above is corrected.

## Exactness evidence

- `devCullDiff` (1800 x 800 crop, still scenes at max zoom, 5 s windows of 46-60 frames per entry):
  - Daylight: mdisc and mdisc+consz 0 px above 2/255 in all three steady windows. The floor (stock against stock) is
    ~350k px at <= 2/255, the screen grain.
  - Night with lamps and a torch: mdisc and mdisc+edisc 0 / 0 in the steady windows.
- In-frame dual check (census entry; filtered colour and depth sampled exactly as the composite does, against the mask):
  `mdiscLost` 0 in 101 census frames / 33,000 masked textures (spin, Louisville 1 and 2); `blkLost` 0 in 38 frames.

## Verdict per key

| Key / entry | Verdict |
|---|---|
| `compositeCull=mdisc` | candidate for default on: exact, composite -110 us whole-run (-85 to -122 us with the mask pass), town fps +6.0 %; ~37 MB VRAM; mask pass up to 0.24-0.29 ms in bake-burst frames; NVIDIA only so far |
| `edisc`, `blk` | keep as dev tokens: exact, no consistent gain |
| `cells`, `rows`, `consz` | no gain |
| `rev`, `pre`, `disc` | drop: change the picture |
| `flat`, `none`, `census` | dev rigs |

## Open

- A third whole-run pair a side.
- Mesa / AMD and the Mac fallback (laptops not part of this pass); the headless shader link test, since the desktop has no
  `/tmp/glslcheck`.
- A cheaper mask pass.
- Split screen untested.
- Why mdisc is 60-80 us slower in a fixed configuration than in the cycle.

## Runs

`mc-cull-spin1`, `-spin2`, `-spin3`, `-pic1`, `-pic2`, `-night1`, `-town1`, `-lou1`, `-lou2`, `-wr-off1`, `-wr-off2`,
`-wr-on1`, `-wr-on2`, `-wr-town-off1`, `-wr-town-off2`, `-wr-town-on1`, `-wr-town-on2` (all in
`~/pzopt-wt/mc-cull/harness/runs/`). Louisville runs verified by bake counters (strongMarks 5,874 / 5,737, strongPastBudget
0), see_all=false and resolution; the settle-frame check was not possible (no recording inside gamescope). No run was
discarded.

## Second round (2026-12-05 evening): fog occlusion, per-sprite opacity classes, bake-time covered-sprite culling

Builds mc-cull-b7 to b10 (last green: b10, audit 0 mismatches, tests pass). Same configuration as above. All three items
were settled by a census: each bound is below the bar, so no skip was built.

### Technique 6c: fog occlusion (runs mc-cull-fog1, -fog2, -fog3; heavy fog, still scene, max zoom, daylight)

- New dev rig `Cull.afterFog`, hooked in `pzopt.FogPass.render` after the fog composite, census frames only. For every chunk
  texture of the census frame it counts the non-empty fragments that lie under fog at least as opaque as a threshold.
  - Least fog a pixel can get: the near fog buffer, minimum of the four bilinear texels.
  - Most fog a pixel can get (upper bound): the maximum over the near and far fog buffers.
- fog3, 14 census frames, 345 textures, 13.75 M non-empty fragments (of 49.6 M):

| Threshold | Least fog: fragments | Most fog: fragments | Whole textures (most fog) |
|---|---|---|---|
| alpha = 1.0 | 0 | 0 | 0 |
| alpha >= 252.5/255 (within 3/255) | 0.60-0.68 M (4.4-5.0 %) | 1.52-1.57 M (11.0-11.4 %) | 0, once 1 |

- Composite in that scene: stock 601 us, mdisc 481 us (-120, CI -135..-106). Fog pass 304 us, of which the rows are 148 us.
- fog1 compared the full screen with and without the composite (entry `none`). About 40 % of pixels stayed within 2/255,
  because the dim fogged scene contributes little there, not because the fog is opaque: the fog alpha never reaches 1.0.
  The fog animates: stock against its own previous frame differs by 0.7-1.6 M px over 2/255.
- Verdict: the game's fog never hides a chunk texture.
  - Texture skip: hard bound 0.
  - Per-fragment discard: at most 11.4 % of non-empty fragments (<= 69 us), and only within 3/255, so not exact.
  - It would also need the fog rows before the composite; the rows alone cost 148 us.
  - Not built.

### Technique 2: per-sprite opacity classes from the pack files

`harness/cull/opacity-classes.py` (queue job mc-cull-opacity2) reads the world packs: Tiles2x, Tiles2x.floor, Overlays2x,
JumboTrees2x, JumboTreesBigs2x, B42ChunkCaching2x, B42ChunkCaching2x.floor.

- Input: 357 MB of PNG, 39,908 sprites.
- Cost: 2.64 s to decode and 0.51 s to scan the alpha (Python / PIL / numpy, one core). In the game the scan could ride on
  the game's own page decode, or be replaced by a cache.
- Classes:
  - 0 empty.
  - 11.1 % solid (every non-empty texel opaque).
  - 88.9 % soft; soft texels are 17.2 % of all non-empty texels.
- Of 39,429 2x tiles: 120 (0.30 %) are opaque over the whole floor diamond of their square; 865 (2.2 %) lie entirely inside it.
- Cache size: 39 KB as one class byte a sprite; 106 MB as 2-bit texel masks, which an exact cover test needs.

### Technique 3: bake-time covered-sprite culling

New dev rig `devCullBakeCensus` (hook in `SpriteRenderer.buildDrawBuffer`; four bakes a second; output `O` lines of
`pzopt-cull.out`).

- Method:
  - It takes a bake's quads (rectangles and floor diamonds, all parallelograms) in submission order, with the pages' alpha
    read back from the GPU.
  - It walks them from last to first and marks a quad hidden when every pixel it would draw is already covered by an opaque
    pixel of a later quad with vertex alpha 255.
  - Depth is ignored, so this is an upper bound: a later sprite that loses the depth test hides nothing.
  - N = nearest texel. F = the texel footprint the filter can read, plus one texel on each side; this is what an exact skip
    could rely on.

| Scene | Bakes | Quads / bake | Hidden quads N / F | Hidden pixels N / F |
|---|---|---|---|---|
| Rosewood spin | 112 | 128 | 10.8 % / 2.2 % | 11.1 % / 1.9 % |
| Town drive 120 km/h | 152 | 116 | 4.9 % / 0.6 % | 5.4 % / 0.4 % |
| Louisville (bake counters healthy) | 119 | 118 | 10.2 % / 1.3 % | 10.0 % / 0.8 % |

- Bound, crediting the whole chunk-bake phase as per-sprite work and charging nothing for the cover test:
  - Game thread: spin 0.108 x 0.25 ms = 27 us; town 0.049 x 0.13 ms = 6 us; Louisville 0.102 x 0.19 ms = 19 us
    (bar 200 us).
  - GPU: spin 0.111 x 130 us = 14 us; town 0.054 x 83 us = 4.5 us; Louisville 0.10 x 63 us = 6 us (bar 100 us).
- The few sprites that could cover a whole square are consistent with the opacity classes: only 0.3 % of tiles are opaque
  over their whole floor diamond.
- Verdict: no. Following the pass's rule, the census count is the measurement: not built, so no dual check was needed.

### Verdict rows

| # | Technique | Verdict | Number |
|---|---|---|---|
| 2 | Per-sprite opacity class | not built (only feeds 3) | 11.1 % solid sprites, 0.3 % of tiles opaque over their floor diamond; 3.2 s single-core Python, cache 39 KB (classes) / 106 MB (masks) |
| 3 | Bake-time covered-sprite culling | no (census bound) | <= 4.9-10.8 % of a bake's sprites hidden (0.6-2.2 % with an exact test); <= 27 us game thread, <= 14 us GPU |
| 6c | Fog occlusion | no (hard bound) | 0 textures and 0 fragments under opaque fog; within 3/255 at most 11.4 % of fragments (<= 69 us, inexact) |

New dev pieces: key `devCullBakeCensus` (off), the `Cull.afterFog` hook in `pzopt.FogPass`, `harness/cull/opacity-classes.py`.
Runs: mc-cull-fog1, -fog2, -fog3, -bk-spin, -bk-spin2, -bk-spin3, -bk-town, -bk-lou.
