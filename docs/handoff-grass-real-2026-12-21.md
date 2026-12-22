# Hand-off: rendered grass (`grassReal`), stopped 2026-12-21 13:15 on the maintainer's request

Written by the coordinating session from the agent's final report. The agent's running log is `build/notes.txt`; it ends with a "STOPPED" entry.

## Status
- **Nothing committed. No queue job pending.** build13 (19059) never started; the queue reports it unknown.
- **The working tree is NOT built.** build12 (19058) failed on a `uLod` uniform name clash. The clash is fixed in the tree but has not been rebuilt.

## Goal
Replace the flat painted grass floor tiles and the painted grass tuft sprites with grass rendered blade by blade.
- Visual fidelity comes first; second, being as cheap as possible without losing fidelity.
- Every technique is implemented and profiled. Techniques that lose stay as selectable modes; the default is the best combination.

## Where it lives
- Worktree `~/pzopt-wt/grass-real`, branch `grass-real`, from master `a478ea65`.
- Helpers in `build/`:
  - `grtest.sh` runs the named tests.
  - `crops.py <run> <tag>` writes screenshot crops and lawn colour statistics.
  - `cost.py <run>` prints the in-run on/off cost, the `grass.real.*` GPU sections and the near-area colour per shot. Its phase is approximate, within ±100 ms.

## Uncommitted changes
- **`src/pzopt/pzopt/GrassReal.java` (new, ~1,300 lines)**
  - **`FIELD` GLSL**, shared by the far and near fields:
    - a G×G jittered lattice per square, with Voronoi clumps sharing height, lean and tone;
    - length-preserving quadratic Bezier blades;
    - soft tone borders from a stochastic bilinear pick between neighbouring squares;
    - erosion tufts as blade sheaves;
    - a 64-bin palette read back from the game's own grass art (light, medium and dark rows plus dirt);
    - ambient occlusion toward the root;
    - wind helpers `grSwW`, `grPh16`, `grSwQ`.
  - **Far field: the carpet**, a `GroundBake.FloorPatch` variant baked into the chunk textures.
    - An analytic march along the view ray keeps the 4 nearest blade crossings, composited front to back.
    - Noise-textured ground shows where no blade crosses.
    - It writes foliage sway's per-texel wind attribute (`pzSwTexQ` / `pzSwTexPh`), so the far field sways in the chunk composite.
  - Palette readback runs on the render thread.
  - Painted tufts are hidden from the bake (`HIDE_TUFTS`, `hideObject`).
  - Changing `CARPET_SWAY` triggers `rebakeAll`.
  - **Near field v1** (`GEN_MAKE`, `DRAW_VERTEX`, `FRAG`, `genSource`, `vertSource`) regenerates every blade with its light on a timer. It is kept as `grassRealNear=regen`.
  - **Near field v2, the default**
    - `ANIM_MAIN` is one compute pass a frame over persistent world-anchored slots (40×40 squares, wrapping), tagged by square, class and knob epoch.
    - Each blade's carpet albedo at its root pixel is cached once per view scale, under a per-frame march budget.
    - Each frame the blade's light is the lit world colour at its root divided by that cached albedo.
    - The pass also applies trails, cuts, wear, wind, Tsushima-style waves, character push and the feet rule.
    - It compacts the draw list, the moved list and the short list (for segment LOD).
    - A still test feeds an optional motion LOD.
    - `DRAW2_VERT` draws one instanced strip per blade.
    - `ERASE_FRAG` paints the ground once per pixel (depth test LESS, early fragment tests) at the carpet copy's pose.
- **`tests/pzopt/GrassRealTest.java` (new)**: knob checks, plus links on the NVIDIA driver and on Mesa of:
  - the carpet variants;
  - v1 generation and draw;
  - v2 animate, draw and erase.

  The last successful run (build11) linked 34 programs.
- **`GrassBlades.java`**
  - `Opts`: `field`, `realLightMean`, `realMotionLod`, `realRegen`, `realSegLodPx`, plus their alternation knobs.
  - `buildA` uses field mode when `GrassReal.nearOn()`.
  - `runField` (v1) and `runField2` (v2) handle buffers, epochs, the dev counter readback, erase and draw, and the GPU sections `grass.real.anim/erase/draw.A|B`.
  - **Bug fixed in the tree:** build9 put its "erase list = draw list" edit into master's own LOD draw path (~line 1226, `16L` → `o.realMotionLod ? 16L : 0L`). The tree restores `16L`. That edit is why the erase never worked in any v2 run.
- **`Sway.java`**
  - `patchTile` gets `#define PZ_SW_TEX`, the per-texel `pzSwTexQ` / `pzSwTexPh`, and the depth flag bit for those texels.
  - While `CARPET_SWAY` is on, floor starts are tagged as foliage.
  - New `markCarpetFloor(sq)`.
- **`GroundBake.java`**: `floorBegin` calls `Sway.markCarpetFloor` while `CARPET_SWAY` is on.
- **`GroundTiles.java`**: an erosion tuft sets the class map's erosion bit (G bit 16).
- **`Ground.java`, `ZombAb.java`**: feature bit `K_REAL` (`GROUND_REAL = 1L << 33`).
- **`Config.java`**: the keys below, plus the GATED entries for `grassReal`.
- **`src/overrides/zombie/iso/fboRenderChunk/FBORenderCell.java`**
  - `renderMinusFloor` returns early for hidden erosion tufts. The line carries a `// pzopt:` marker.
  - Documented in `docs/override-edits.md`, "Rendered grass: erosion tufts left out of the bake (2026-12-21)".
  - Audit: 0 mismatches.
- **Lua**
  - `pzopt_optimizations_options.lua`: section "Ground and grass: rendered grass", with only `grassReal` (gpu = 1).
  - `_layout.lua`: subsection "Rendered grass".
  - `_classes.lua`: regenerated.
  - The `grassReal` tip still says "With 'Grass with blades' on…", which is out of date.

## Config keys
| Key | Default | Notes |
|---|---|---|
| `grassReal` | false | master switch, live |
| `grassRealDensity` | 14 | blades per square side |
| `grassRealHeightPct` / `WidthPct` / `LeanPct` / `GainPct` / `AoPct` / `TuftHeightPct` | 100 | |
| `grassRealTufts` | true | |
| `grassRealFar` | carpet | carpet \| stock |
| `grassRealNear` | blades | blades (v2) \| regen (v1) \| off |
| `grassRealRadius` | 12 | near-field reach in squares |
| `grassRealMaxZoomPct` | 150 | |
| `grassRealMotionLod` | false | |
| `grassRealLight` | march | march \| mean; in v2, march = the cached albedo |
| `grassRealFarWind` | true | not tested in a build |
| `grassRealSegLodPx` | 10 | not built |
| `grassRealMarchBudget` | 8192 | blades a frame whose albedo is marched |
| `devGrassRealStats` | false | |
| `devGrassRealView` | 0 | 1 = coverage, 2 = flat palette |

## Measurements
Scene: the lawn at `start=8192,11449`, zoom 1, 5120×2160, RTX 4090, uncapped. Costs come from the in-run on/off alternation (`devGrassAlternate`).

| Run (job) | Technique | GPU cost | Verdict |
|---|---|---|---|
| `greal-base-20261221-112854` | baseline, painted grass | – | – |
| `greal-carpet1-20261221-113351` | carpet v1 | 0 a frame (896 bakes; palette read in 29 ms) | real blades but far too dark. After the colour fixes the lawn mean is 50.3/60.5/11.0 against 71.9/85.7/20.8 painted: ~0.7×, blue low |
| `greal-near1-20261221-114953` | near v1 | game thread 4.5–7.4 µs | smooth motion |
| `greal-near2-20261221-115813` | soft tone borders | – | the square patches are gone |
| `greal-cost1-20261221-120815` | v1, march light | +381 µs GPU, +502 µs frame | off phase 1.582 ms = 632 fps |
| `greal-cost2-20261221-121551` | v1 march vs mean light | march costs +1,016 µs more | tufts are sheaves (359 hidden); a lighter disc round the player |
| `greal-cost3` (19022) | v1 mean light | +185 µs | draw 91, erase 77, generation 24.5 µs |
| `greal-cost4-20261221-123821` (19031) | v2, first version | +209 µs | anim 40.4, draw 91.9, erase 107.3 (blended erase) |
| `greal-cost5-20261221-124657` (19040) | v2, erase once per pixel, 4-layer carpet | +175 µs (off: 1.566 ms GPU, 629 fps) | anim 36.9, erase 45, draw 91.8; near disc ~7 % brighter |
| `greal-parity1-20261221-125613` (19045) | wind 0 parity | +137 µs | near/far mean 61.3 vs 61.5; the erase did nothing there |
| `greal-cost6-20261221-130714` (19053) | far wind on | near field +143 µs (anim 41.4, draw 90.9, erase 3.6) | looks very good: the far carpet sways and feet stand in grass. Near disc ~9 % brighter because the erase never worked |

Whole-run tails, with both alternation phases mixed:

| Run | p99 | p99.9 | Frames > 33 ms (load) | 1 %-low | Jitter |
|---|---|---|---|---|---|
| cost5 | 2.2 ms | 2.9 ms | 3 | 459 fps | 0.4 ms |
| cost6 | 2.2 ms | 5.2 ms | 5 | 449 fps | 0.4 ms |
| parity1 | 2.2 ms | 2.9 ms | 3 | 456 fps | 0.5 ms |

- CPU load stayed at 26–42 % and the GPU at 23–34 W.
- Builds 7–11 (19028, 19037, 19043, 19050, 19052) passed with 0 audit mismatches.

## Dropped or demoted
- **v1 with per-frame march light**: about 1 ms of GPU. It stays as `regen`.
- **`grassRealLight=mean`**: approximate. In v2 the cached exact albedo replaces it; `mean` stays as a mode.
- **Fixed per-frame translucency and gust-sheen terms**: they made a lighter disc that the bake lacked. Removed; the glint is now only the difference from the rest pose.
- **Per-square sway**: a checker pattern. Replaced by clump phases.
- **Carpet with 2 layers**: replaced by 4.
- **Blended erase**: replaced by an opaque erase at ground depth.
- **Known gap**: v1 (`regen`) ignores the far wind and would ghost with `grassRealFarWind` on.

## Next steps
1. Build and test the tree. Expect GrassRealTest to link 34 or more programs and the audit to report 0 mismatches.
   ```
   cd ~/pzopt-wt/grass-real && python3 ~/pzopt-wt/ds-shared/tools/qmay.py desktop 120 && harness/queue.sh submit cmd --name grass-real --label greal-build13 --intent "grass-real: build (erase list fix, segment LOD)" --progress "compile" -- bash -c 'scripts/build.sh && build/grtest.sh'
   ```
2. Run `greal-cost7` with the same arguments as cost6, then `python3 build/cost.py <run>`.
   ```
   : > /tmp/greal-opts.ini; harness/queue.sh submit run --name grass-real --label greal-cost7 --install opt --resource gpu,visual-parity --intent "grass-real: cost + look after the erase fix" --progress "46 s lawn hold" -- --label greal-cost7 --mode bench --flag start=8192,11449 --flag route=E:0 --flag hold=46 --flag time_of_day=16 --flag weather=clear --flag wind=0.6 --flag wind_angle=0.8 --flag zombies=off --flag zoom=1 --route-seconds 46 --shot-at 8 --no-dashboard --prop uncappedFps=true --prop vrr=off --option vsync=false --prop foliageSway=true --prop grassReal=true --prop gpuSections=true --prop instrument=true --prop devGrassRealStats=true --prop devGrassAlternate=2000 --vmarg -Dpzopt.userOptionsFile=/tmp/greal-opts.ini
   ```
   Check three things:
   - the erase section is real (tens of µs);
   - the near disc matches the off phase within ~1 %;
   - the console's "drawn N + short M" counters.

   If the erase still does nothing, check its depth sign and bias: depth = `kC·d + cC` with `kC < 0`, so nearer means smaller.
3. In-run A/Bs through `--prop devGrassAltB=...`:
   - `realSegLodPx=0`;
   - `realMotionLod=true`;
   - the far wind's composite cost, with `devSwayAlternate=2000` and `grassRealFarWind` true vs false.
4. Techniques not done yet:
   - a mesh/task shader path for v2 (GrassBlades has `meshShader`);
   - Hi-Z or per-square occlusion pre-tests;
   - shells, fins or impostors for low-end and max zoom;
   - the BotW sheen in the far field (fade it inside the near radius; the `grassSheen` work in `~/pzopt-wt/grass-sheen` already does this in the composite);
   - far-field translucency;
   - blends and grass-overlay objects, which are still painted;
   - car and zombie trampling;
   - night, torch, rain, drive and Louisville checks (Louisville with `--record` and the CLAUDE.md check), zoom extremes, and temporal stability (`flicker.py`).
5. Colour calibration: the carpet is ~0.7× the painted brightness, with blue low. Use `devGrassRealView=2` and `grassRealGainPct`.
6. Add menu entries for the new keys and fix the `grassReal` tip.
7. Do not commit until the maintainer asks.

## Session 2 (2026-12-21 afternoon, written by the coordinator from the agent's report)

Log: `build/notes.txt`. Nothing committed; every build audit 0; `scripts/test.sh` exit 0 (GrassRealTest 44 programs).
Desktop only (flip withdrawn). Lawn `start=8192,11449`, empty user options file, uncapped.

**Near field at parity with the far lawn.** Near box ratio (on / painted far lawn, 1.000 = parity), frozen pose:
1.045 at the start -> 1.034 with `grassRealSort` (back-to-front near blades; first version collided with the anim pass's
`nShort` counter, moved to ints 20-23) -> **1.0032** with sorted blades writing no depth (57 % of pixels identical, was 30 %;
a later pass reading depth lit raised blades ~3 % lighter; a depth-only pass of the blades in front of a character's feet keeps
characters behind the grass). Night with torch 0.9986. Zoom 0.5: 85.2 vs the lawn's 81.9 with bake-scale albedo (default
`realAlbBakeScale`); the rest is the far lawn baked at half the window resolution there. Ruled out: far-lawn layers, light
estimate (`grassRealLight=grid` kept as a mode), blade depth bias, far search distance (`grassRealBackPct`), tessellation,
stale albedo. Also: palette calibration (`grassRealCalibrate`, ~3 ms once a launch), facing-term fix (~1.6 %), zero-mean wind
waves, wind-moved light read, 15 keys live, menu entries.

**Cost at rest, wind 0.6 (cost10):** near field +232 us GPU over the far lawn alone (anim 60, sort 15, erase 63, draw 124);
518.7 fps, p99 2.3, p99.9 6.7 ms, 1 %-low 444; GPU 91 %, CPU 20 %, render thread 82 % of a core. Near-disc ratio in wind 1.020.

**Blocker: moving across grass (E:300, ~17 squares/s, wind 0.6):** off 923.7 fps, p99 2.3 ms, 1 %-low 435 -> on 254.7 fps,
p99 70.7 ms, p99.9 147.6, 110 frames > 33 ms, 1 %-low 14. Cause: far-lawn chunk bakes, 4.5 ms GPU each (max 16), ~126 a second
(mostly re-bakes from tree flips and neighbour invalidations), each re-marching ~24 rows x 10 lattice cells a texel.
`grassReal` must stay off by default until fixed. Options: (a) rasterize the far lawn into the bake back to front like the near
field (~20-30 us a chunk, parity at every zoom by construction); (b) cache the far lawn per chunk level so re-bakes reuse it;
(c) short term: a grass bake counts as several bake-budget units.

New keys: `grassRealSort` (live, on), `grassRealCalibrate` (on), `grassRealWaveZeroMean` (on), `grassRealLight`
(march | grid | root | mean), `grassRealLayers` (4), `grassRealBackPct` (30), `devGrassRealFreeze`; dev knobs `realDepthWrite`,
`realSort`, `realAlbBakeScale`, `realAlbEveryFrame`, `realEraseMargin`, `realDepthOnFloor`, `devStop=3`.

Not yet measured: `realSegLodPx=0`, `realMotionLod` with the sort, far-wind composite cost, mesh-shader / Hi-Z, shells /
impostors, far sheen / translucency, trampling by cars and zombies, rain, drive, Louisville, zoom >= 2, flicker.py, Mesa / flip.
Open: which depth-reading pass lightens raised geometry (may affect other features).

## Session 3, grass-rast (2026-12-21 evening): rasterized far lawn

Worktree `~/pzopt-wt/grass-rast`, branch `grass-rast`, uncommitted. Iteration log `build/notes.txt`; GPU sections `build/rastsec.py <run>`.
Final check job 19267: bytecode audit 0 / 16,146 methods, branch forms 0 errors, GrassRealTest 78 programs (NVIDIA + Mesa).

**What it does.** At each chunk bake the chunk's blades plus a margin are drawn as geometry, back to front, into four scratch
textures: compute lists the blades, a counting sort by root x+y, then one indirect instanced draw. The floor shader variant reads
those textures instead of marching. `pzopt.GrassRaster` (new); `GroundBake` (raster hook in bakeBegin, `anyRoots`, `floorPrograms`),
`GrassReal` (`farMarch` / `farBaked`, patch registration, `grCarpetRows`, GR_ROWS anim variant), `GrassBlades` (`animRows` recompile),
`Ssr.boundProgramKnown()` (never queries the driver). Without GL 4.3 it falls back to the carpet march.

Keys: `grassRealFar` = raster (default now) | carpet | stock; `grassRealRasterOrder` = root (default) | rows;
`grassRealRasterExact` = false (default) | true.

**Moving: E:300 lawn walk, wind 0.6, uncapped, no MangoHud**

| run | fps | p99 | p99.9 | frames > 33 ms | 1%-low | GPU / CPU |
|---|---|---|---|---|---|---|
| grassReal off | 923.7 | 2.3 ms | 6.0 ms | 1 | 435 | 94-99 % / 28 % |
| carpet | 254.7 | 70.7 ms | 147.6 ms | 110 | 14 | 99 % / 11 % |
| raster (grast-move2) | 614.8 | 3.6 ms | 8.6 ms | 0 | 279 | 100 % / 14 % |

- A raster bake is 61 us GPU (p50 50, p99 366) against the carpet's 4,531 us; at 138 bakes/s under 1 % of the GPU.
- Render-thread trap: the pass first cost 499 us CPU a bake (p99 3.9 ms) from two driver round trips, a `glGetUniformLocation`
  per floor program and `glGetInteger` in `Ssr.boundProgram()`. Without them 7.2 us mean.
- The rest of the gap to off is the near field while walking, ~0.54 ms GPU a frame: root-albedo march 307 us (its per-frame
  budget), draw 117, erase 53, sort 17.

**At rest, wind 0.6 (grast-cost1):** +240 us frame / +242 us GPU (carpet +232); 496.7 fps, p99 2.4, p99.9 6.8, 1%-low 422.
Calm air: +229..239 us, i.e. the carpet's cost within noise.

**Parity (near-box ratio, near field vs lawn)**

| scene | carpet | raster |
|---|---|---|
| day, calm | 1.0032 / 1.0034 | 1.0106-1.0128 |
| night, torch + lights | 0.9986 | 1.0064 |
| zoom 0.5 | 1.040-1.053 | 1.0464 |
| day, wind 0.6 (ring avg) | 1.020 | 1.028 |

The rasterized lawn itself matches the carpet (1.0003, no shift, no seams). The near field comes out ~0.9 % brighter:
~+0.4 % from slightly brighter raster roots, ~+0.5 % from the near field's per-blade light (world colour / marched albedo)
amplifying single-pixel differences (2.8 % of pixels differ by > 8 levels). `grassRealLight=grid` gives 1.0083 for +13 us.
No effect on the ratio: `grassRealRasterExact`, `grassRealRasterOrder=rows`, limiting the raster to the march's reach.

**Next**
1. Take the near field's root albedo from the raster (write each blade's unlit colour + coverage at its root pixel into a
   per-lattice-cell cache right after the draw): exact light by construction and the ~250 us/frame albedo march gone.
2. Lighter: `grassRealLight=grid` with raster.
3. Exact parity now: `GRASS_REAL_FAR` back to `"carpet"` (Config.java ~3322), with the walk regression.

## Session 4, grass-rast (2026-12-21 night): near-field albedo from the raster

Maintainer accepted the raster look and asked for the follow-up. Final check job 19298: audit 0 / 16,146, branch forms 0,
GrassRealTest 82 programs (NVIDIA + Mesa). Runs `harness/runs/grast-alb-*`.

**What it does.** After the raster draw a compute pass (`GrassRaster.ALB_MAIN`) takes each listed blade rooted on the chunk's
own squares, reads the bake's unlit colour and wind attribute at its root texel and stores them per lattice cell in a cache
(RG32UI, unit 54, ~14.5 MB, toroidal over 96 squares, square-tagged so a reused slot reads as a miss; cleared with
`glClearTexImage`). The near field's animate pass (`GR_ALBC`) reads it: exact per-blade light, bake scale at zoom 0.5 too.
A miss falls back to the epoch cache / budgeted march; every stats run logged `marched 0, budget asks 0`.
Key `grassRealAlbedo` = raster (default) | march, next launch.

| parity (near box) | carpet | raster + march | raster + cache |
|---|---|---|---|
| day, calm | 1.0034 | 1.0128 | 0.9975 |
| night, torch + lights | 0.9986 | 1.0064 | 0.9935 |
| zoom 0.5 | 1.040-1.053 | 1.0464 | 0.9997 |
| day, wind 0.6 | 1.020 | 1.028 | 1.014 |

| walk E:300, wind 0.6 | fps | p99 | p99.9 | > 33 ms | 1%-low |
|---|---|---|---|---|---|
| grassReal off | 923.7 | 2.3 | 6.0 | 1 | 435 |
| raster + march | 614.8 | 3.6 | 8.6 | 0 | 279 |
| raster + cache | 685.2 | 3.0 | 8.0 | 0 | 335 |

(A peer's encode ran outside the queue during the cache walk: CPU 25 %.) At rest, wind 0.6: +238 us frame / +240 us GPU
(485 fps, p99 2.5); calm +228, night +236, zoom 0.5 +298. Animate pass at rest 50-55 us (68); raster bake +5 us median.

Next: the wind residual (1.014; the wind-displaced colour read in the animate pass); shrink the cache to 64 squares for
low-VRAM machines if needed.

## Black squares in the maintainer's game (2026-12-21 21:40): texture-unit clash, fixed

With `groundHexTiling=true` every tiled non-grass floor (paths, sand, dirt patches) drew black (white glint dots on top).
GrassRaster's targets sat on units 61, 62, 63, 59; GroundTilingPatch's samplers are 60-63 (sprite, art array, gauss, LUT) in the
same floor variant (`tracks-grass+tilinghpb+grassRaster`), so the raster's binds replaced the tiling art. The agents measured with
an empty options file, so no run had tiling on. Fix: raster units 64-67; `GroundBake.register` warns on any sampler-unit clash
between patches (`unitClashes`), GrassRealTest checks it. Repro with the maintainer's options file at rest14's spot: near-black
pixels 17.7 % -> 0.78 % (grassReal off 0.75 %); runs `bsq-user`, `bsq-nogr`, `bsq-user-fix`; build 19312 (audit 0, GrassRealTest 82).
Lesson: test a new floor patch with the maintainer's ground keys, not only an empty options file.

## STOP 2026-12-21 23:35: state for tomorrow (maintainer: "stop the work and write down the progress")

Tree `~/pzopt-wt/grass-rast` (branch grass-rast), **everything uncommitted** (grass-real + raster far lawn + raster albedo
cache + black-square unit fix + edges WIP + far waves). Last build ge-build5b (23:24): audit 0 / 16,146, branch forms 0,
GrassRealTest 82 programs; the tree builds. No queue jobs left. CPU pinning undone. Pictures and the option files used
are copied to `build/handoff-media/` (the /tmp originals may not survive a reboot).

**Installs.** Desktop game: the last `--install opt` run of this tree (ge-build5b era: includes `grassRealEdges=true`,
whose build 5 fade is UNVERIFIED). Flip: copied by hand over ssh at ~22:30 (black-square fix, before the waves and edge
build 5; grassReal off there until ticked). Sister tree `~/pzopt-wt/grass-cache` (approach b) is kept as a record only.

**Maintainer's verdicts today:** the raster look is fine; wind-w1-rest (`grassRealFarWaves=true`) "looks perfect";
the near circle's brightness while moving is "really distracting" (their options had `grassRealNear=regen`,
`grassRealLight=mean`; they were told to set blades / march).

### Wind (log `build/notes-wind.txt`, section "STATE AT STOP")
- Why the far lawn looked frozen: the near field's motion is mostly rolling waves that fade at the circle edge; the baked
  far lawn only had foliage sway's lean + oscillation, and the composite's inverse lookup shrinks it further in a dense
  lawn (at rest, wind 0.6: 1.28 px block shift inside the circle, 0.08 px outside).
- Built: `grassRealFarWaves` (live, default on, menu "Rendered grass: rolling waves everywhere"): the chunk composite rolls
  every swaying grass texel with the near field's wave formula on one shared clock; the near field folds the same waves
  into its far-copy displacement. Files: Sway, GrassBlades, GrassReal, Config, pzopt_optimizations_options.lua.
  Outside the circle 0.08 -> 0.21 px; ring 10-12 squares 0.38 -> 0.71 px. Rigs `build/wind.py`, `swayamp.py`,
  `walkring.py --alt` (near on vs off at the same world pixels while walking).
- Circle brightness while walking (near on / off, 1.000 = invisible): maintainer's exact options (regen / mean) 0.884;
  blades / march + their other keys ~+2.5 % walking, +13 % at rest calm; only foliageSway + grassReal 1.004.
  => regen / mean are not seamless (proposal: retire them from the menu); one of the maintainer's other ground keys
  breaks parity, suspect `groundTracks` (wear flattens near blades, the raster bake doesn't), unconfirmed.
- Runs: `wind-w1-rest-20261221-225129` (the "perfect" one) / `wind-w0-rest-20261221-224609`, walks
  `wind-w0-walk-20261221-225442` / `wind-w1-walk-20261221-230532`, parity `wind-alt-*`, unanalysed `wind-night*`, `wind-z05*`.
- Next: (1) wind-alt-b-calmrest with `groundTracks=false`, then fix the key found, re-check rest + walk; (2) analyse night
  and zoom 0.5; (3) cost of the waves on/off at rest and walking (gpuSections + instrument); (4) build + test.

### Edges (log `build/notes-edges.txt`, section "23:30 STOPPED")
- Hatching / black next to sand and paths = the unit clash (fixed, run 19314).
- Hard curve where grass meets dirt / sand / gravel: partly grassy squares rooted blades over the whole square and the
  piece's alpha clipped them; the bare neighbour never showed blades.
- Flat lighter band with a staircase on the road verge: the map puts grass pieces on asphalt squares and
  `GroundBake.floorBegin` refused non-natural floors, so they drew stock (painted).
- Dotted lines along square boundaries: cause not found, not reproduced in staged shots.
- Built, key `grassRealEdges` (default true, next launch; false = the old edges exactly): `GroundTiles.grassPieces`
  (piece shape bits); GrassRaster `GEN_MAIN` roots blades on partly grassy and asphalt-with-grass squares only where the
  pieces lie (soft border) and also into the B target; piece bits in a 32x32 texture on **unit 68** + `grEdgeReg`;
  GroundBake `floorBegin` / `floorEnd` / `shader` / `seamShader` give the variant to the pieces only on asphalt;
  GroundFieldRig layout `ground_field=R,road` (staged rural road with grass half pieces; real road spots of the bench
  save render black where unseen).
- State: road pieces are blades now, but builds 2-4 showed asphalt in diamond patches (the half of the road square
  outside the piece, blades leaning over bare asphalt inside the trimmed sprite box). Build 5 adds a fade for it, NOT
  yet seen in a run. Crops in `build/handoff-media/`: ge-rig-ab-road (old), ge-rig-ab4-road / -path (build 4), ge-u1-z1.
- Next: (1) build 5 on the road rig + plain scene (gravel / sand vs ge-unitfix1); (2) parity + cost with an empty options
  file (args of grast-alb-rest1 / -move1 / -cost, queue dirs 19280 / 19285 / 19295; pixdiff.py, disc.py, cost.py);
  (3) dotted lines at the maintainer's spot (devGrassRealView=1, devGroundView=1); (4) near field doesn't know the edge
  shapes / road pieces (coordinate with wind); (5) build + test. If build 5 doesn't look right: `grassRealEdges=false`
  before any release.

### Before merging / release (not asked yet)
Retire or fix `regen` / `mean`; settle the parity break with the maintainer's ground keys; cost of waves + edges; test
every new floor patch with the maintainer's ground keys (black-square lesson); flip / AMD check in game; commit + merge.

## 2026-12-22 morning (one session, both strands in this tree, uncommitted)

Maintainer's objective: "make all the grass on screen react the same way as the grass that is currently near the player in a circle".

- **Patch order was wrong (fixed).** The floor variant ran its patches in registration order (= class load order); with `groundTracks` on, ground
  tiling ran after the grass patch and painted its grass art over the whole far lawn. The near blades then stood in a circle on a flat lawn, and the
  grass pieces on gravel showed no blades. `GroundBake.FloorPatch.order()` (grass = 100, last). Runs g6-plain (broken) / g7-plain (fixed).
- **Edges:** one signed-distance field (`GrassReal.EDGE`, `grEdgeD`) roots the blades, paints the ground and fades other pieces; class map RGBA8
  with the piece shapes. g7-plain: gravel, kerb and lawn corners follow curves with real blades. The road rig needs a rerun on this build.
- **The circle's brightness (fixed):** `groundTracks` wear was applied to the near blades only. Near on / off at rest, maintainer keys, calm:
  1.005 inside 8 squares (1.129 before), 1.000 outside (g7-calm). Walking in wind: 1.035 inside (g7-walk), still open.
- **The far lawn's sway (open):** same formula, but the same lawn pixels move only ~0.3x as much with the near blades off as on
  (`build/motionab.py`, a still `devGrassAlternate` run), at rest pose and in calm air too. The forward search's length is not it (10 vs 24 px equal:
  g8-s10 / g8-s24). `build/swayamp.py` drops large motion (its correlation gate), do not judge by it.
- Per-frame near blades: +226 us at radius 12, +470 us at 19 (rad12 / rad19): a full-screen near field is too dear.
- (2026-12-22 10:28) The devSwayView readings of g8-view .. g10 are void: with pixelLight the tint was never applied (fragColor), then its shader did not compile (twin=0). Check 'twin=' > 0 in pzopt-bench.out before reading a view.
- (2026-12-22 11:00) Far sway, causes found and fixed: tips under half a texel left no weight (`devGrassAttrPct` 15); the stored weight was t^2, the near
  blade's curve is 0.4 t + 0.6 t^2 (`grSwQ`); the composite moved in whole pixels (now between two texels, `pzSwFr`). True motion (`build/flowab.py`,
  brightness constancy) far / near: 0.27 -> 0.58 median, 0.29 -> 0.68 p90 (g8-s24 -> g15-ab). Left: contrast 0.7 of the near blades (sheen? the
  bilinear blend?) and near / far brightness 1.02 in wind.
- (2026-12-22 11:10) g17: search bounded to 45 % of a full-weight tip (`devSwayLawnWmaxPct`), steeper texel blend (`devSwayLawnFrPct` 170). Motion far / near
  0.60 median, 0.69 p90; contrast 0.70 (the blend slope did not help, the sheen is not it: g16-nosheen); near / far brightness 1.02 in wind at rest.
  Cost of the forward sway at rest, 5K, separate runs: 403 fps off, 349 first version, 368 now (~0.23 ms). Clip for the maintainer: build/out/grass-wind-walk.mp4.
  Queued: g17-rig (edges), g17-walkab, g17-z05, g17-night.
- (2026-12-22 11:30) Maintainer on the g17 clip: "yes I can still see the circle". Next: one renderer for the whole lawn, `grassRealNear=off` (no per-frame
  field at all), with `devSwayLawnGainPct` to bring its motion to the near blades' strength. Lost with it: trails / cut grass (near field only).
- (2026-12-22 11:45) Maintainer on g17: the circle shows AND the grass flickers in brightness while walking. Measured (`build/flicker.py`, ground-registered
  16 px blocks): 2.3-2.6 % a frame inside the circle, 0.6 % outside; `grassRealNear=off` (g19-one) 0.75-0.86 % inside. Cause: a near blade's light is one
  texel's lit colour over its albedo, a random factor per blade that changes with the camera's sub-texel position. The same noise is what made the near
  blades look bolder (contrast 0.69 without wind too). Now each baked blade has a fixed brightness of its own (`devGrassBladeVarPct`, from its root).
  `build/walkring.py` registered walks with the wrong sign until 11:40: earlier walking on/off figures (1.035, 1.046) are off (1.048 wind, 1.042 calm).
  Sway gain 150 %: motion ratio only 0.60 -> 0.63 (the near side's figure contains its flicker, so the ratio understates the far lawn).
- (2026-12-22 11:50) g20 (`grassRealNear=off`, `devGrassBladeVarPct` 100, `devSwayLawnGainPct` 150): flicker 0.8-0.9 % near the player, 0.7 % outside; contrast
  against the near blades 0.69 -> 0.75 (x), 0.76 -> 0.79 (y). Clip: build/out/grass-one-renderer-walk2.mp4 (g19 without the variation: ...-walk.mp4).
  Waiting for the maintainer's verdict. If accepted: `grassRealNear` default off, gain into a real default, trails + cut grass over the whole screen.
- (2026-12-22 12:20) ACCEPTED by the maintainer ("the video looks great" on g20-one, "looks good" on g23-walk = build/out/grass-trails-walk.mp4): one renderer
  for the whole lawn. `grassRealNear` is not read any more (dev key `devGrassNear`, default off; the maintainer's saved `regen` is ignored), the old grass
  blades are off while `grassReal` is on (they were still drawn round the player in g19 / g20), sway gain 150 %, blade brightness variation 100 %.
  Trails + cut grass over the whole screen: `GrassBlades.LawnTrails` (stamps within `devGrassTrailReach` 32 squares, chunk list) read by the sway composite
  (`pzSwTrail`, `pzSwTr`; only on chunks that hold one); trodden blades 22 % lighter (`devGrassTrailTintPct`); `devGrassCutTest` stamps a cut every 2 s.
  g22 is void: the sway twin did not compile (use before declaration), the lawn stood still. GrassRealTest now links the twins (stock composite with the
  driver and Mesa, the dumped full ones in build/composites with the driver). ALWAYS check `twin=` > 0 in pzopt-bench.out.
  Open: gap fill (`devSwayLawnFill`, g24-*), flip / AMD, zoom 0.5, cost moving, real melee swing, docs/override-edits.md, merge with master.
- (2026-12-22 12:30) g24: gap fill (`devSwayLawnFill` 0 / 15 / 30) changes nothing (contrast x 11.3-11.4 each; without sway 15.3, y 7.6 against 7.8): off by default.
  The sway's loss is horizontal only: suspect the blend between two texels (`devSwayLawnFrPct`, 170): g25-fr400 / g25-fr1000. Flip offline since 10:43.
- (2026-12-22 12:45) g25: steeper blend (`devSwayLawnFrPct` 400 / 1000) contrast x 11.5 / 11.6 (11.4 before, 15.3 without sway): no gain, look left as accepted.
  g26 cost split at rest, desktop 5K, single runs: no grass effects 462 fps, without the forward search 439, full 388, full without trails 385: the search is
  ~0.30 of the 0.41 ms, trails free. g24-z05 fine (flicker 0.71-0.78 %), g24-move 354 fps against 425 (old blades on in the latter).
  Flip runs: `build/qf.sh` with `PZQ_SESSION=<sid>-flip` (submit one by one: parallel submits race), options in the flip's ~/pzopt-grass-opts; g27-amd-*.
- (2026-12-22 13:00) g27 on the flip (890M, Mesa 26.3, 1080p, power-saver): the full twins compile, lawn / edges / trails look as on the desktop, 93 fps in the
  bm.ini walk. With only the grass keys on (stock composite, `variant=` counts the sway draws, `twin=` stays 0): none 304 fps, lawn 275, without the search
  276. Fixed: the blend / tint line missed the stock composite's 3-argument fetch (whole-pixel steps, no trail tint without pixelLight); GrassRealTest checks it.
- (2026-12-22 13:05) g28 on the flip with bm.ini (all effects, 1080p, power-saver, single runs): lawn 129 fps, without the forward search 150: the search costs ~1 ms
  there (nothing with the stock composite in g27). Flicker 0.67-0.79 % at every distance (build/flicker.py now knows the 1080p centre). `devSwayLawnGather`
  (on): two weights a lookup, phase only for blades that can reach; same picture by construction; A/B g31-*. Real melee swing: g29 not conclusive, g30 counts cuts
  (`grass cut:` lines, trailStamps / cutStamps / cutSwings in the sway stats).
- (2026-12-22 13:15) g30: real swings (hammer, bat, sledgehammer, knife, axe) cut the grass (10 swings counted); the patch is hardly visible at play distance.
  The maintainer: "leave the cut grass as is" - no tint for cut blades.
- (2026-12-22 14:20) g31 A/B (old, new, new, old): `devSwayLawnGather` is slower on both machines (desktop 387 -> 374 fps, flip 127 -> 123): off. The lookups are not
  the cost. g32: the search capped at 1 / 6 steps (`devSwayLawnSteps`) on the flip, to tell the loop from the fixed part.
- (2026-12-22 14:35) g32 on the flip, single runs: search capped at 1 step 131 fps, 6 steps 136, 24 steps 121 (150 without the forward sway): most of the cost is
  not the loop's length (nor its lookups, g31): what the forward path adds to pixelLight's twin (open; with the stock composite it was free, g27). Left as is.
  Merge: ~/pzopt-wt/grass-merge = origin/master 619ae5d1 + this tree's diff (uncommitted).
- (2026-12-22 14:50) Merged with master 619ae5d1 in ~/pzopt-wt/grass-merge (uncommitted; from here on that tree is the one to edit). The promo video for YouTube (like the
  3D sound one, `harness/sound3d/promo.py`) is made by an agent: script in harness/grass-promo/, output in ~/Videos/pz-real-grass/. Do not rebuild while it records.
- (2026-12-22 15:00) gm1 (merged tree): build, GrassRealTest and scripts/test.sh pass; walk with the maintainer's saved settings: twin > 0, flicker 0.64-0.77 % at every
  distance. Ready to commit when the maintainer says so. Told the liquid session how to combine (grassReal + foliageSway, scene, wind source).
- (2026-12-22 15:15) Two bugs found while the promo was recorded, both fixed (gm3-build, gm4-build):
  1. The trail lightened concrete beside a lawn. Bare ground there carries weight 1 like the soil between the blades; it now carries phase 15 as well
     (GrassRaster), Sway.pzSwLawn keeps such a texel in place and takes no trail tint from it. gm2 cleared the tint only for the texel at rest: at
     weight 1 the trail's own move is over a pixel, so the concrete still landed as a "trodden blade".
  2. Anything drawn in the floor layer on top of the ground tile was painted over with lawn: the stands' trailer bed (industry_railroad_05, a second
     solidfloor on the square), rails (industry_railroad_01-04, RenderLayer Floor), graves (location_community_cemetary_01). GroundBake.floorBegin
     now marks every object that is not sq.getFloor() as a piece (CUR[2]), and the pieces' colour test for grass asks for g - b > 0.05.
     The dark V-shaped line in front of the stands was the AO of the hidden trailer bed.
  Checks: gm3-path-twin/-stock, gm4-stands, gm4-standsg, gm4-rails (8395,7944), gm4-graves (8289,11430).
- (2026-12-22 15:45) gm5b-build: rails on a dirt square with a lawn's edge were cut along the edge field (an attached piece gives way to it, meant for road
  markings). GroundBake piece 4 = PZG_PIECE 2 + PZG_OBJECT: an object of its own with no ground material in its sprite; no grass colour test, no giving way at
  an edge. Two more programs a variant; GrassRaster.PROGS holds 11. Checks: gm5-rails, gm5-stands; GrassRealTest links piece 4 too (102 programs).
  Left as is: a dirt patch's edge against the lawn is as straight as the map's own corner pieces (blends_natural k 1-4); groundHeightBlend rounds it without grassReal.
- (2026-12-22 15:10) the old blades removed (maintainer): `GrassBlades`, `GrassBladesTest`, `tools/GrassRig.java`, the near field of `GrassReal`, the root-albedo cache of `GrassRaster`, all `grassBlade*` keys and the near-only `grassReal*` / `devGrass*` ones. What the lawn needs is `pzopt.GrassTrails` (trail map, stamps, shader helpers, `find=lawn`). Backup of the state before: `build/before-blades-removal/`.
- (2026-12-22 15:20) gm6: build, bytecode audit, GrassRealTest (80 programs) and scripts/test.sh pass; walks gm6-own (saved settings with the old grassBlades=true) and gm6-only: twin / variant > 0, trailStamps 285 / 277, flicker 0.6-0.8 %. The food stands' black inside for ~2 s when their roof opens is the game's own (gm6-stock, enabled=false, the same). AMD laptop not re-tested since the gm2..gm6 changes.
