# Findings: the frame packet (gtw-extract, 2026-12-04)

Game 42.23.0-RC1 (revision 1abdfefce2). Worktree `~/pzopt-wt/gtw-extract` (branch gtw-extract from port-42.23 babd8c6f),
uncommitted. The design is in `docs/plan-frame-packet.md`. Every key here is new, dev-only and off by default.

**Resolution.** The desktop monitor was off. Runs before 05:10 rendered at 2400x1350 and are pilot data only. Every
number this document rests on comes from 5120x2160 runs inside a headless gamescope (`--wrap "gamescope --backend
headless -W 5120 -H 2160 -w 5120 -h 2160 -r 240 --"`). Wrapped runs compare only with wrapped runs. `--record` could not
run, so **the Louisville settle-frame check was not possible**. Each Louisville run was verified instead by
`bake_counters=` (strongMarks 5,638-5,729, strongPastBudget 0), `see_all=false`, `route_status=complete` and its fps.

## Summary

- After update N+1, a re-run of frame N's translucent tile pass reproduces 99.94-99.985 % of its draw entries, provided
  the re-run gets frame N's camera, clock and GL state. This holds on the Louisville horde, the spin and the 120 km/h town
  drive at 5120x2160.
- The few remaining differences come from a short, closed list of causes: chunks the streamer unloaded, square object
  lists that changed, a broken window's sprite, the light (the lighting pass rewrote it between the two runs), and
  wind-sway offsets. None of the 15.8 M object checks found an alpha written by the update.
- The moving objects are the opposite: 18-38 % of them change every frame.
- The packet a translucent pass needs is small: the frame header plus the light of its listed squares, 52-106 KB, copied
  in 0.03-0.08 ms. But the pass reads the live objects, so it can only overlap the next update if nothing writes those
  objects meanwhile. That takes a write barrier or a deep copy, and the shallow copy alone costs a third of the pass.
- No overlap could be made exact in this session, so none was shipped (package task 5). The deliverable is the measured
  design plus the oracle's upper bound: skipping the pass frees 1.57 ± 0.78 ms of wall time per frame on Louisville at 5K
  (paired), against an A/A placebo of +0.05 ± 0.51 ms, and 0.86 ± 0.09 ms on the spin.

## The rig: `devExtractCheck=N` (pzopt.ExtractCheck)

Every Nth frame (N = 30 in all runs), single player, stock path only (`tileRecordParallel` off), the rig records each
level's translucent tile pass (`renderTranslucentObjects`, non-floor) three times:

- **A** is the real pass of frame N, recorded at its place. Its entries are copied out per chunk unit and per object,
  together with the object's sprite and a hash of its square's cached light.
- **C0** is the control. It runs right after A from the same inputs: alphas put back as before A, the 14 GLState caches,
  the depth carry, a fresh tree batch, and the tile batch closed. It is then rolled back. It must equal A.
- **C** runs at the start of frame N+1's `IsoWorld.renderInternal`, after N+1's update and after `prePopulating`, with
  frame N's state:
  - `IsoCamera.frameState`, including frame N's frame count, so C never stamps a memo the real N+1 pass would reuse;
  - the whole `PlayerCamera` (offsets, pan, `fixJigglyModels`, matrices);
  - GameTime's multipliers, including the private one the alpha steps read;
  - `IsoSprite.alphaStep` and the global sprite offsets;
  - the GL caches, the depth carry and the chunk list;
  - each object's alpha and target alpha, unless the update wrote them (counted).

  Chunks no longer in the grid are skipped and counted as "gone". C is rolled back the way devDrawListCheck rolls back its
  stock pass.

Comparison: units are compared structurally first (object sequence, entry count, sizes of the three cached square lists).
Then entries are compared field by field, aware of the entry type, so stale fields of reused TextureDraws do not count.
Each differing entry is attributed to its object and to the first matching cause: light hash changed, sprite changed,
alpha written by the update, object has render effects, or other.

The moving objects drawn in frame N (`pzoptRenderOnScreenObject`) are fingerprinted (position, animation angle, alpha,
current state, square) and compared after N+1's update.

Two packet copy costs are timed in frame N, right after A:
- a shallow copy of every object on the pass's listed squares (object, sprite, alpha, target, layer, sx, light hash);
- the minimal packet: frame header plus the listed squares' light (`JNILighting.pzoptCopyLight`).

Output: one row per checked frame in `pzopt-extract.out`, plus difference kinds and classes every 20 rows, read with
`harness/extract.py <run>`. The render map is `harness/extract.py <run> --map`. It reads the new `devFrameSections`
sections (`x_world`, `x_ui`, `x_chunks`, `x_composite`, `x_players`, `x_water`, `x_zloop`, `x_tail`, `x_postframe`,
`x_rig`) and leaves out frames that carried rig time.

Side effects: C makes some squares' lazy light refresh run a few hundred µs earlier in frame N+1 than stock. The values
are the same, because the native data only changes at `LightingJNI.update`. The rig costs about 1.7-3 ms on a checked
frame, replays included; those frames are left out of the map.

The rig is sound. The control read 0 differences in 2.28 M entries on Louisville and the drive at 5K. On the spin it read
14 in 1.35 M: light switches and fridges whose colour on an immediate re-draw differs from their first draw, an artefact
of drawing an object twice in one frame. The same objects make up the "other" cause below.

## Pilot runs at 2400x1350 (not comparable; they shaped the rig)

- `gtw-extract-lou-rig1` (b1): the control read 0 / 258 k, but A vs C showed 7.0 % of entries differing, almost all
  "draw position" on static objects. Cause: `IsoSprite.prepareToRenderSprite` adds
  `IsoCamera.cameras[p].fixJigglyModelsX/Y * zoom` live, and that value is not in `FrameState`. b2 therefore also replays
  the PlayerCamera (`pzoptSave` / `pzoptLoad`). This is a real packet-header item: the camera state the passes read is
  more than `FrameState`.
- `gtw-extract-lou-rig2` (b2): 8 / 243,590 entries differ (light 6, other 2).
- `gtw-extract-spin-rig2` (b2): 163 / 861,016 differ (one swaying plant 153, light 10). This led to the "effects" cause
  in b3.
- Pilot render maps: translucent pass 0.32 ms (Louisville) and 0.24 ms (spin), against 0.93 / 0.63 ms at 5K. The
  resolution roughly triples this package's work.

## Results at 5120x2160 (b3; b4 is the same code plus the test run)

### Render map (ms per frame, route window, rig frames left out)

| | Louisville `lou-rig3` | spin `spin-rig3` | drive `drive-rig3` |
|---|---|---|---|
| wall / game-thread CPU | 6.96 / 6.73 | 2.51 / 2.39 | 1.66 / 1.51 |
| logic (the update) | 3.73 | 0.82 | 0.59 |
| renderInternal | 2.93 | 1.53 | 0.94 |
| x_world | 2.77 | 1.46 | 0.79 |
| sceneCull | 0.30 | 0.01 | 0.01 |
| cellRender outside the tile render | 0.47 | 0.22 | 0.16 |
| x_chunks (with bakes) | 0.34 | 0.24 | 0.15 |
| composite / players / moving / water | 0.07 / 0.10 / 0.18 / 0.03 | 0.04 / 0.08 / 0.03 / 0.02 | 0.04 / 0.04 / 0.02 / 0.01 |
| x_zloop (tl_pass + tl_floor) | 1.13 (0.93 + 0.16) | 0.73 (0.63 + 0.08) | 0.36 (0.31 + 0.03) |
| weather | 0.13 | 0.08 | 0.00 |
| x_ui | 0.05 | 0.02 | 0.05 |
| x_postframe (lighting update inside) | 0.16 (0.15) | 0.10 (0.09) | 0.07 (0.06) |
| fps (with the rig at N=30) | 135 | 370 | 574 |

### Rig rates

| | Louisville | spin | drive |
|---|---|---|---|
| checked frames / entries | 112 / 558,123 | 309 / 1,345,703 | 695 / 1,719,164 |
| control differences | 0 | 14 | 0 |
| A vs C entries differing | 81 (0.015 %) | 722 (0.054 %) | 983 (0.057 %) |
| units differing | 16 / 96,632 | 191 / 196,825 | 327 / 315,932 |
| objects differing | 33 / 97,201 | 334 / 263,006 | 489 / 302,608 |
| gone (chunk left the grid) | 0 | 0 | 211 |
| objSet (objects on a square changed) | 18 | 0 | 57 |
| count (same objects, one entry more or fewer; not characterised further) | 23 | 299 | 325 |
| light | 34 | 47 | 11 |
| sprite | 4 | 0 | 0 |
| render effects (wind) | 0 | 363 | 359 |
| other (re-draw quirk) | 2 | 13 | 20 |
| alpha written by the update | 0 / 3.17 M | 0 / 5.76 M | 0 / 6.81 M |
| camera moved from N to N+1 | 69 / 112 | 100 / 309 | 695 / 695 |
| moving objects drawn per frame | 1,838 | 36 | 16 |
| movers moved / turned / alpha / state / square | 15 / 8 / 4 / 0.6 / 0.3 % | 5 / 20 / 12 / 19 / 0.1 % | 19 / 19 / 15 / 12 / 0.6 % |
| shallow copy of the pass's objects | 0.336 ms, 5,158 objects (65 ns) | 0.278 ms, 5,537 (50 ns) | 0.121 ms, 2,520 (48 ns) |
| minimal packet (header + light) | 0.081 ms, 2,042 squares, ~106 KB | 0.059 ms, 1,976, ~103 KB | 0.027 ms, 996, ~52 KB |
| mover fingerprint (with identity map) | 0.210 ms | 0.004 ms | 0.002 ms |

### Oracle and placebo (paired 230 ms alternation through `pzopt.ExtractAb`, GtAb bit 40)

| run (5K) | key | on / off frames | wall on - off (means) | paired wall | paired GT CPU |
|---|---|---|---|---|---|
| `lou-oracle1` (131 fps) | extractSkipTranslucent | 1850 / 1435 | -1.89 ms (tl_pass 0 vs 1.22) | **-1.57 ± 0.78 ms** | -1.60 ± 0.73 ms |
| `lou-placebo1` (156 fps) | bakePrepParallel (A/A) | 1882 / 1940 | -0.02 ms | +0.05 ± 0.51 ms | +0.10 ± 0.49 ms |
| `spin-oracle1` (518 fps) | extractSkipTranslucent | | -0.81 ms (tl_pass 0 vs 0.63) | **-0.86 ± 0.09 ms** | -0.84 ± 0.08 ms |

The oracle is an upper bound, not a gain: its "on" half draws no translucent tiles. It shows what moving the pass off the
critical path at zero extract cost would free.

The oracle run was slower overall than the placebo run (131 against 156 fps; its off-half logic was 4.6 against 3.2 ms).
That is variance between runs. Its within-run paired difference lies outside the placebo's interval.

No whole runs (3 on / 3 off) were taken: there is no candidate key to measure.

## Why no prototype overlap shipped (task 5)

- **The translucent pass beside update N+1, pipelined.** Its inputs are final in 99.94-99.985 % of entries, but the
  update does write them: square object lists, a window's sprite, chunk unloads, light, wind offsets. A worker iterating
  a square's object list while the update adds to it throws or tears. That is rare, but not exact. Making it exact needs
  either a write barrier or a deep copy:
  - write barrier: every writer of those structures, including Lua-reachable ones, marks its unit, and the update joins
    the workers before the first such write;
  - deep copy: the shallow copy alone costs 0.12-0.34 ms, a third of the pass, and still reads sprites and properties
    live.

  Either is weeks of work and touches paths mods can reach. Handing frame N off after update N+1 would also present
  every frame one update later (+3.7 ms on Louisville). That is a behaviour change; it was not built.
- **Speculative recording plus validation:** the validation would have to cover everything the pass reads. The rig's own
  validation costs about twice the pass.
- **Moving objects:** 18-38 % change every frame, so only proxies work (the chars package / CharDraw).
- **Lua UI and render events:** stay on the game thread (one Lua VM).
- **tileRecordParallel** (record package) already overlaps this pass with the game thread's own later render work, with
  no latency change. A packet only adds the part that its join still waits for.

## Discarded and superseded runs

No Louisville run was thrown out: none was flooded (strongMarks 5,638-6,129, strongPastBudget 0). Superseded:
`lou-rig1` (rig before the camera fix, pilot resolution), `lou-rig2` and `spin-rig2` (pilot resolution), and the
2400x1350 render maps.

## Recommendation per key

| key | kind | recommendation |
|---|---|---|
| `devExtractCheck` (int, 0) | dev rig | keep off; it is the tool for any packet work (extend it to compare a packet-fed recording with a stock re-run) |
| `extractSkipTranslucent` (ExtractAb, alternation only) | dev oracle | never a player key: its "on" half draws no translucent tiles |
| `extractNoop` (ExtractAb) | placebo | dev only |
| GtAb sections `x_*` (devFrameSections) | dev timers | keep; no cost unless devFrameSections / devGtAlternate is set |

Candidates for default on: none.
