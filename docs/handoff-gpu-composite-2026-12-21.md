# Hand-off: chunk composite GPU pass (2026-12-21, stopped on the maintainer's request)

Worktree `~/pzopt-wt/gpu-composite`, branch `gpu-composite` from master 62155e89. Nothing is committed and nothing is queued.
The last job was `gc-pic3` (19055), which finished at 13:12.

**Goal:** cut the GPU cost of the chunk composite on the 120 km/h east drive (target 1000 fps) without upscaling or
lowering any resolution, keeping the picture the same as stock. The drive's world pass before this work was composite 805 µs
of 1,603 µs (see `docs/findings-gradient-textures-2026-12-21.md` §3 in `~/pzopt-wt/gradtex`).

**Result:** the best exact variant, a 32×32-texel cell mask with fragment discard on 16-texture multi-draws, cuts the
composite from about 870 to about 700 µs a frame. That is about −0.15 ms a frame, or roughly +9 % fps. The key that turns
it on, `compositeMasked`, has never been measured as a key. The composite alone cannot reach 1000 fps: the exact composite
still costs about 600–700 µs of about 1.55 ms of GPU time, almost all of it reading the real colour (mips 1–2) and depth
(full-size 16-bit) data.

## 1. State of the worktree

The build passes: exit 0, the bytecode audit finds 0 mismatches, and the new shaders pass `glslangValidator`.
**`scripts/test.sh` has not been run.**

### Changed files

| File | Change |
|---|---|
| `src/pzopt/pzopt/Config.java` | New keys, all default off or empty (see the table below). |
| `src/pzopt/pzopt/GlModern.java` | `devMdiCycle` variants `k16m`, `mesh`, `meshg`, `meshflat`, `bboxm`, `k16mnd`, `k16mnc`, `k16mnfd`, `k16f`, `k16fdq`, `k16mdq`, `k16mcz`, `k16cz`, `k16mzp`, plus the entry `stock`. |
| `src/pzopt/pzopt/Cull.java` | `ON` also follows `compositeMasked` and `compositeMesh`. `runMasks` keeps to `compositeMaskBudget`. The fine mask (`FINE_FRAG`, an R32UI atlas, made only for `fine` variants) turned out useless. `beforeSwap` calls `CompositeMesh.beforeSwap`. |
| `src/pzopt/pzopt/CompositeMesh.java` (new) | A compute shader builds rectangle covers from the masks. Also the `devMeshDiff` picture check. |
| `src/overrides/zombie/iso/fboRenderChunk/FBORenderCell.java` ~2113 | `pzoptCull` also requires `!pzopt.GlModern.stockNow()`. Only matters for the cycle; marked, and noted in `docs/override-edits.md` ("Chunk composite GPU pass"). |
| `src/lua/client/pzopt/pzopt_optimizations_classes.lua` | An entry the build regenerated. |
| `harness/composite/cab.py` | Per-variant analysis of a cycle run: `python3 harness/composite/cab.py <run> --sections composite,world,tiles`. |
| `harness/composite/DumpShaders.java` | Dumps the shader sources for `glslangValidator`. |
| `harness/composite/patch_glmodern.py` | A one-off patch, kept for the record. |

`GlModern.java` details:
- New builder flags on a variant: `mesh` (draw rectangles), `split` (cost-split tests), `fine` (fine mask),
  `cz` (conservative depth), `zp` (opaque depth pre-pass).
- New helpers: `vertexFor()`, `drawGroups(..., reverse)`, `fineWanted()`, `meshWanted()`, `stockNow()`.
- With `compositeMasked` on, the default variant is "masked" (the same program as `k16m`) and `mdiNow()` turns on.

`devMeshDiff` reads back a screen crop every frame, compares it with the previous frame, and logs the result every 5 s per
variant pair ("A>B").

### New keys

| Key | Default | Meaning |
|---|---|---|
| `compositeMasked` | false | The composite is drawn as multi-draws of 16 textures, and every fragment in an empty 32×32-texel cell is discarded before the colour and depth reads. A texture whose mask is not ready yet is drawn whole, so the picture stays exact. |
| `compositeMaskBudget` | 4 | At most this many new masks a frame (about 35 µs each); 0 = no limit. |
| `compositeMesh` | false | Draws each texture as rectangles over its non-empty cells. Measured slower than plain masking. |
| `devMeshDiff` | "" | The picture-check rig. |

## 2. Measurements

All runs are on the desktop, uncapped, on defaults, with `gpuSections` on. Variants alternate every 250 ms inside one run,
and the first 3 frames after each switch are dropped. Composite figures are GPU µs a frame (mean). The drive is
`--mode drive --flag path=8010,11204.5/9210,11204.5 --flag kmh=120 --flag zoom=max --route-seconds 60`. Every run
completed its route and had 785–807 `[pzopt]` console lines.

### gc-cyc1 (job 19006): 639 fps for the whole run

Tails: p99 3.86 ms, p99.9 6.87 ms, max 18.5 ms, jitter 0.31 ms, 1 %-low 259 fps. Utilization: GPU 96–97 %, CPU 53 %
(busiest core 97 %).

| Variant | Composite µs | vs stock |
|---|---|---|
| stock | 852 | |
| k16 | 764 | −88 |
| **k16m** | **700** | **−152** (world −102, frame 1.721 → 1.619 ms) |
| mesh | 761 | −91 |
| meshg | 758 | −94 |

The mask pass costs about 21 µs a frame on average, but its p99 is about 380 µs.

### gc-cyc2 (job 19013): 605 fps, the cost split

| Variant | Composite µs | What it means |
|---|---|---|
| stock | 887 | |
| k16m | 685 | −202 vs stock |
| k16mnd (no depth read; wrong picture) | 377 | the depth read is about 310 µs |
| k16mnc (no colour read; wrong picture) | 451 | the colour read is about 235 µs |
| k16mnfd (depth not written; wrong picture) | 670 | the depth write and late depth test cost almost nothing |
| bboxm (bounding box plus discard) | 686 | no gain |
| mesh | 785 | worse |

### gc-cyc3 (job 19019): 648 fps

| Variant | Composite µs | Note |
|---|---|---|
| stock | 882 | |
| k16m | 697 | |
| k16f (fine 8-texel mask) | 701 | no gain over the 32-texel mask |
| k16mdq (test only: depth read from 1/64 of the area) | 583 | −114 vs k16m: roughly the most that shrinking the depth data could save |

Whole frame: stock 1.772 ms, k16m 1.602 ms.

### gc-cyc4 (job 19032): 603 fps

- Conservative depth saved nothing: k16mcz 714 vs k16m 710, and k16cz 773 vs k16 767.
- Whole frame: stock 1.772 ms, k16m 1.661 ms, k16mcz 1.599 ms.

### gc-cyc5 (job 19036): 587 fps

The opaque depth pre-pass (k16mzp) is slower:
- composite 901 µs, +190 vs k16m (710);
- world pass +330 µs;
- frame 1.927 ms vs stock 1.749 ms.

### Whole frame on the best variant

stock vs k16m is −0.10 to −0.17 ms across runs 1–5 (about 564 → 602–626 fps).

### Picture parity

`gc-pic1` and `gc-pic2` are not usable: in the first the player walked, and in the second the stock reference was up to
six periods old, so drift hid the variants.

**`gc-pic3` (job 19055)** used a still scene: `--mode bench --flag route=S:2 --flag hold=15 --flag zoom=max --flag
zombies=off --flag weather=clear`, comparing a 1800×800 crop at 1600,600 every frame with the previous frame.

The floor is stock>stock: 18–20 px a frame off by more than 2/255, and 3.8 px by more than 8/255. Each variant one frame
after stock (stock>X), as px a frame off by >2/255 and >8/255:

| Variant | Window 1 | Window 2 |
|---|---|---|
| k16m | 22.4 / 3.6 | 24.8 / 5.6 |
| k16 | 17.5 / 2.9 | 14.5 / 2.4 |
| mesh | 26.9 / 5.1 | 20.1 / 3.1 |
| k16mcz | 25.4 / 5.5 | 25.1 / 4.8 |
| bboxm | 21.2 / 4.2 | 22.6 / 5.1 |

Every variant sits at the floor, which matches the earlier mc-cull result that the mask discard is exact. It is not a strict
zero-pixel proof: something in the scene still moves (largest difference 126/255 in stock>stock).

## 3. Tried and dropped

| Idea | Result |
|---|---|
| Rectangle covers (`mesh`, `meshg`, `bboxm`) | 0 to +85 µs worse than plain masking. The composite is limited by the real texture data it reads, and small rectangles add wasted work at their edges. |
| Fine 8-texel mask (`k16f`) | ±0 µs. |
| Conservative depth (`cz`) | ±0 µs: the early depth test has nothing to reject. |
| Opaque depth pre-pass (`zp`) | +190 µs composite, +330 µs world. |
| Reusing last frame's composite while scrolling | Not exact: the camera moves in 0.4 px steps at zoom 2.5. |
| Skipping the depth read where the colour is empty | Not exact (mip rounding), and the fine-mask result shows there is nothing to gain. |

## 4. Where it stopped and how to resume

Next step: measure `compositeMasked` as a key (never done).

1. Run `scripts/test.sh` once.
2. Drive, whole-run A/B: one run on defaults and one with `--prop compositeMasked=true`.
   - Both use `--prop gpuSections=true --prop instrument=true --prop uncappedFps=true --prop vrr=off --option vsync=false
     --no-mangohud --no-dashboard --vmarg -Dpzopt.userOptionsFile=/home/diegov/.cache/pzopt-gpu/defaults.ini`.
   - Report fps, p99 / p99.9 / max / jitter and GPU / CPU use.
   - Check the mask pass's p99 with the budget of 4.
3. Rosewood spin, in-run:
   `--mode bench --flag route=S:450 --flag turn=90 --flag zoom=max --route-seconds 25 --prop compositeCull=mdisc
   --prop devGlAlternate=250 --prop devGlAlternateKeys=compositeMdi --prop devMdiCycle=stock,k16,k16m`, then `cab.py`.
4. Submit each run from the worktree:
   - Check first with `python3 ~/pzopt-wt/ds-shared/tools/qmay.py desktop <secs>`.
   - Then `cd ~/pzopt-wt/gpu-composite && A=(...); harness/queue.sh submit run --install opt --name gpu-composite
     --intent "..." --progress "..." --resource gpu --goal "..." -- "${A[@]}"`.
   - Don't wrap the submit in `timeout`: job 19024 was lost that way.
5. Possible exact follow-up: store the composite's depth more compactly, for example 8-bit differences per block with a
   16-bit fallback. It is worth at most about 114 µs going by `k16mdq`, it is complex, and its exactness needs a check rig.
6. A cheaper mask pass (a compute shader instead of the 128² fragment loop) would cut the mask pass's p99 spikes
   (~380 µs).

### Open for the maintainer

- `compositeMasked` could be default on for NVIDIA once the drive A/B confirms it. It depends on `compositeMdi`'s GL 4.3
  multi-draw path, which is still off by default because AMD is untested.

## 5. Session 2 (2026-12-21 afternoon, written by the coordinator from the agent's report)

Log: `build/notes-gpu-composite.txt`. Nothing committed; audit 0 mismatches; `scripts/test.sh` passes except
`ActionEvalSettleTest` (fails under the session's 4-CPU pin; unrelated).

**Verdict: `compositeMasked` stays off.** Whole-run drives (desktop, 120 km/h east, uncapped):

| Configuration | fps per run | p99 / p99.9 / max ms | jitter ms | GPU |
|---|---|---|---|---|
| defaults | 582.8 / 592.1 / 595.9 | 3.27 / 8.51 / 19.9 (best 2.99 / 7.43) | 0.27-0.28 | 97-99 % |
| compositeMasked (old mask pass) | 584.4 / 579.8 | 3.19-3.63 / 7.64-8.05 / 15.5-17.1 | 0.32-0.34 | 98-99 % |
| compositeMasked + compute mask | 588.4 / 583.9 | 3.12-3.25 / 7.63-8.41 | 0.31 | 99 % |
| compositeMdi alone (k16) | 612.4 / 608.0 | 2.83-2.87 / 6.59-7.45 | 0.23-0.25 | 98-99 % |

- In-run cycles favour k16m (drive -157 us vs stock, k16 -86; spin -327 us / -13.5 %, k16 -210; overlay spin 415 / 455 / 478 fps),
  but the key in whole runs has 8 % slow composite frames (~1500 us) vs 4.5 % on defaults; cause not found. Section times are
  unreliable here (in slow frames the composite section absorbs neighbouring work): use world total, frame interval, fps.
- New, default off: `compositeMaskCompute` (mask pass as compute; exact, `devMaskCheck` 10,355 masks 0 cells differ; desktop
  mean 19 -> 10 us, p99 111 -> 57; flip mean 368 -> 64 us, p99 3.1 -> 0.67 ms), `compositeMaskLate` (masks built before the swap:
  no 300 us spikes waiting on the bakes, -16 us), dev `devMaskCycle` / `devMaskPeriod`. `FragmentOutputTest` allows `Cull.FINE_FRAG`.
- **Flip / Mesa bug fixed:** the masked shader needs 33 samplers, Mesa allows 32: link failed and the composite drew nothing
  (black world, only trees / cars / lamps). `GlModern` now retries with 15 textures a draw, then the plain 16-texture variant,
  then the stock composite from the next frame. The same draw-nothing-on-failed-link exists for `compositeMdi` on master.
- Flip runs (890M, game-thread bound 91-93 %, GPU 62-71 %, single runs): defaults 214.3 fps (composite 1438 us), masked 217.7
  (1441 + mask 368), compositeMdi 226.0 (1541), masked + compute mask 234.8 (1445 + 64). The mask saves no GPU on AMD.
- Video of the flip masked drive (in-game devCapture, AV1 PQ, 960x540, 14.4 s):
  `harness/runs/flip-gc-flip-msk-cap-20261221-160806/flip-compositeMasked-drive.mp4`.
- Flip queue: `plasma-plasmashell.service` is masked there, the queue reads the display from plasmashell; workaround `--env
  DISPLAY=:0 WAYLAND_DISPLAY=wayland-1 XAUTHORITY=/run/user/1000/xauth_FHVPwl`, flip jobs under `PZQ_SESSION=gpu-composite-flip`.
- Not done: compact depth storage (wait until the masked key's whole-run gap is explained).
- For the maintainer: `compositeMdi` default on for NVIDIA (+3-4 % drive, -9 % spin frame time; on AMD it now links and draws).
