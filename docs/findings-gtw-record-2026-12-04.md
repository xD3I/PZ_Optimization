# Findings: game-thread wall pass, draw recorders (gtw-record, 2026-12-04)

Build 42.23.0-RC1 (revision 1abdfefce2), worktree `~/pzopt-wt/gtw-record` (branch gtw-record, from port-42.23), nothing
committed. Final build `gtw-record-b16` (fourth round): bytecode audit 0 mismatches (9,625 unedited methods compared),
`test.sh` exit 0. Earlier rounds' final builds: b11 (second), b15 (third).

**Resolutions.** Runs `gtw-record-lou-check1/2/3` ran at 2400x1350 because the monitor was off; they are pilot data,
used only to hunt mismatches. Every number below is from runs at 5120x2160 through
`--wrap "gamescope --backend headless -W 5120 -H 2160 -w 5120 -h 2160 -r 240 --"`, with `resolution=5120x2160` checked
in each run's `pzopt-bench.out`.

**Louisville validity.** The settle-frame visual check was not possible (no `--record`). Instead every Louisville run
was checked for `see_all=false`, strongMarks 5,516-5,931 with strongPastBudget 0, a complete route (`route_status=complete`),
and fps in range.

**Discarded runs.** No run was thrown away. `gtw-record-lou-check1`'s files were copied by hand after the screen recorder
failed. In the Louisville whole runs, the second pair was slow on both sides; I kept it because its difference agrees with
the other pairs. The third round's b12-b14 check runs are diagnosis only: those builds had the water defect described in
section 3.

**Run budget.**
- Second round: asked for about twelve runs, took 16. Six went to diagnosing the open check classes (drive-chk-b7,
  spin-chk-b7..b10, drive-chk-b9) and ten to the final build.
- Third round: asked for about eight runs, took 13 game runs and 4 builds.
- Fourth round: at most 2 builds and 6 runs, took 1 build and 6 runs (five check runs and one paired Louisville run, all on
  b16). No whole runs were taken in the third and fourth rounds, so there was no outside load to check.

## 1. What was built

- **`devBakeRecordTrace`** (dev key, off): `pzopt.BakeTrace`. On a `devBakeRecordCheck` frame it logs every lazy light
  refresh and every bake floor and object draw with the colours it read. It classifies each check difference by the
  refreshes of its square between the recording's read and the stock re-run's.
- **Bake check made exact** (dev check only):
  - `LightTrace` gained a bake mode. The recorders' light refreshes are saved per unit and pass, undone for the re-run of
    unit k (unit k's draws and every later unit), replayed, then put back.
  - A check gate (`BakeRecord.checkGateClose` / `checkGateOpen`): on checked frames the workers record only while it is
    open and leave it at every wait. Without it the undo raced the workers still recording later units.
  - Late-light classification as in the tile check.
  - The info re-run uses the object alpha from before the worker's own info pass wrote it (`infoAlphaWrite` /
    `infoAlphaBefore`).
- **`bakeRecordParallel` light order** (behaviour inside the off-by-default key):
  - `tileRecordLightOrder`'s taint rule now covers bake units. After a deferred object, corpse or item on a square not
    yet read this pass, the unit's later objects on that square are deferred too.
  - The prediction no longer refreshes each unit's north and west neighbour squares. The unit's own object pass
    refreshes them at the stock place, after `BakeRecord.awaitNeighbourLight` waits for the chunk loop to pass the
    neighbour chunk. The wait applies only when the square is unread this pass, dirty in the native lighting and in an
    earlier chunk. A worker waits at most 20 ms; on the game thread, or on a timeout, the unit goes the stock way.
- **`tileRecordParallel` fix:** a wall's attached sprites under the cutaway (`IsoGridSquare`) read the game thread's
  render-mode field. A recorded unit therefore subtracted the chunk depth and drew at the wrong depth. They now use
  `FBORenderCell.pzoptTranslucentOnly()`.
- **Both recorders, first round:** `TextureDraw.StartShader(texd, id)` cleared the entry's uniform chain while a recorder
  ran. The fourth round extends this (below).
- **Both recorders, splice (second round):** `TileBatch`'s state fold during a recorded unit's splice now keeps the
  splice's depth mask / function scan in step with the list it compacts (section 2, count class). At a tree flush point the
  recorder hands its segment's GL state to the game thread's cache first, as a deferral does.
- **Tile check fixes (second round, dev check only):** the alpha snapshot restores `IsoObject.neverDoneAlpha`; the async
  re-run of level z starts from level z's dispatch state only and every level gets its after-recording state back after
  it. Check-only probes: tree flushes that moved the GL cache, lamp alpha writes while recording, recorded draws of a
  still-fading shared sprite instance; the count-class log prints both lists' state values and which entries a deferred
  draw wrote.
- **Third round, both recorders, water geometry** (`IsoGridSquare.getWater`; section 3): while a recorder runs, a made,
  current geometry is returned without writing anything. The stock body (moved to `pzoptGetWater`) runs under a lock on
  `IsoWaterGeometry.pool` otherwise, on every thread. A recording thread that needed it marks its unit
  (`DrawRecorder.unitNotReady`), which goes the stock way afterwards: a bake unit through BakeRecord's skip, a tile unit
  through `TileRecord.Failures`. `IsoGridSquare.pzoptWaterReady()` lets `TileRecord.deferReason` defer an object on such a
  square first (reason "water").
- **Third round, `tileRecordParallel`, failed units** (`TileRecord.Failures`): a unit's exception is caught in `record()`.
  A not-ready unit is drawn the stock way at its own place in the splice. Any other exception sends every unit of the
  frame the stock way and turns the recorder off after the frame (logged). Test `tests/pzopt/TileRecordFailuresTest`.
- **Third round, `tileRecordParallel`, two light / layer order rules:**
  - A floor decal kept per frame whose square (or, on a force-render square, the level below) is unread this lighting
    pass is deferred (`TileRecord.decalLightUnread`, reason "lightOrder").
  - A roof tile on a square a W / N neighbour chunk's roof may draw joined (`FBORenderCell.pzoptRoofJoinTarget`) is
    deferred whatever its layer, and its layer is tested at the splice (`TileRecord.deferRoofIf`, `LayerIf`; one line in
    `FBORenderCell.renderTranslucent(square, layer)`).
- **Fourth round, both recorders, stale uniform chains** (`TextureDraw.StartShader(texd, id)`; section 2, start class):
  with either recorder key on, a start without uniforms always clears the slot object's drawer, whether or not a unit is
  recording at that moment. `TileBatch.staleDrawer` counts and logs where a slot still held one.
- **Check only:**
  - The alpha snapshot also keeps each object's render info (layer, target alpha, cutaway flags).
  - Probes behind `devDrawListCheck`:
    - the light watch: the squares a recorded floor decal read unrefreshed, and who refreshed them next (one line in
      `LightingJNI`'s check branch);
    - the roof probe: every game-thread roof draw at the re-run and at the splice, printed for a differing pass (two lines
      in `FBORenderCell`);
    - the start-class around-print (fourth round): entries ±6 on both sides with type, program, merged-start flag, uniform
      chain, vertex depth pair, TileBatch's decision for each start (stock or merged, start key, usable flag, batch
      open / bound, thread), and the deferred object with its reason.
- **GtAb sections:** `bakeLoop` (the chunk loop) and `bakePrep` (the prediction).
- **Tests:** `tests/pzopt/BakeCheckOrderTest` (the undo order), `tests/pzopt/TileRecordFailuresTest` (failed units).
- **Docs:** `docs/override-edits.md` section "bakeRecordParallel: stock light order and an exact check" (all the fixes
  above; the later rounds' at its end).

No new feature keys and no menu entries; no existing default changed.

**Files touched in the third round** (against `snapshots/record-r2`): `src/overrides/zombie/iso/IsoGridSquare.java`,
`src/overrides/zombie/iso/LightingJNI.java`, `src/overrides/zombie/iso/fboRenderChunk/FBORenderCell.java`,
`src/pzopt/pzopt/DrawRecorder.java`, `src/pzopt/pzopt/TileRecord.java`, `src/pzopt/pzopt/BakeRecord.java`,
`tests/pzopt/TileRecordFailuresTest.java` (new), `docs/override-edits.md`.

**Files touched in the fourth round** (against `snapshots/record-r3`): `src/overrides/zombie/core/textures/TextureDraw.java`,
`src/pzopt/pzopt/TileBatch.java`, `src/pzopt/pzopt/TileRecord.java`, `docs/override-edits.md`.
`src/lua/client/pzopt/pzopt_optimizations_classes.lua` is regenerated by `build.sh` in both rounds, not edited by hand.

## 2. Tile recorder (`tileRecordParallel`)

### Check results

| Run | Build | Passes | Entries | Differences |
|---|---|---|---|---|
| Louisville `gtw-record-lou-chk5k` | b4 | 5,324 | 2,846,200 | 0 (late-light 0) |
| Spin `gtw-record-spin-chk5k-b6` (bake recorder off) | b6 | 13,034 | 5,909,989 | 11,259 |
| Town drive `gtw-record-drive-chk5k-b5` | b5 | 29,463 | 7,317,445 | 9,166 |
| Town drive `gtw-record-drive-chk-b9` | b9 | 32,285 | 8,159,635 | 0 |
| Spin `gtw-record-spin-chk-b11` (light trace on) | b11 | 10,426 | 4,730,032 | 0 |
| Spin `gtw-record-spin-chk-b12`, `-b13a`, `-b13b` (no trace) | b12-b13 | 7,665 / 7,700 / 7,623 | 3.5 M each | 3,082 / 936 / 923 (roof class) |
| Spin `gtw-record-spin-chk-b15a` / `b` / `c` | b15 | 7,782 / 7,794 / 7,676 | 3.55-3.59 M each | 1 / 1 / 0 (start class) |
| Louisville `gtw-record-lou-chk-b15` | b15 | 2,455 | 1,336,531 | 0 |
| Town drive `gtw-record-drive-chk-b15` | b15 | 21,027 | 5,029,878 | 2 (start class) |
| **Town drive `gtw-record-drive-chk-b16`** | **b16 (final)** | **20,826** | **4,942,828** | **0** |
| **Spin `gtw-record-spin-chk-b16a`** | **b16 (final)** | **7,745** | **3,527,528** | **0** |
| **Spin `gtw-record-spin-chk-b16b`** | **b16 (final)** | **7,727** | **3,505,361** | **0** |
| **Spin `gtw-record-spin-chk-b16c`** | **b16 (final)** | **7,645** | **3,555,696** | **0** |
| **Louisville `gtw-record-lou-chk-b16`** | **b16 (final)** | **2,457** | **1,336,161** | **0** |

The b11-b16 runs had both recorders and both checks on (`devDrawListCheck=7`, `devBakeRecordCheck=4`) and the per-class
log cap; no light trace from b12 on. Every b16 run ended with `route_status=complete`, `see_all=false`, strongPastBudget 0
(Louisville strongMarks 5,870). No unit failed and no exception was swallowed in any b16 run. The b16 runs total
14,867,574 checked entries with 0 differences.

The difference classes found on the way, in the order they were closed:

1. **Attached-sprite depth** (fixed in b5; recorded path). The recorded depth uniform was 0.014 where stock had 0.245:
   drawn at the wrong depth, visible.
2. **Count class** (fixed in b9; recorded path, not visible).
   - What the check saw: the recorded list had one extra depth-function entry right after a boulder's draw, which shifted
     the rest of the pass. About 65 differences per affected pass, in 1.3 % of passes, with the bake recorder off too.
     The logged values showed stock `[draw boulders_57][blend][blend]` against recorded
     `[draw boulders_57][glDepthFunc(515)][blend][blend]`.
   - Cause: `TileBatch`'s fold joins consecutive tile draws and drops the depth state entries between them when they end
     at the value the last draw had, compacting the frame's list. During a recorded unit's splice, the scan point that
     tracks the depth function stayed past the compacted end. Entries the game thread wrote there next (a segment's first
     state sets, issued at the splice; a deferred draw's own entries) were never read. The splice's depth function for the
     next tile draw was therefore stale, and that draw's fold kept a trailing `glDepthFunc(515)` that stock's fold drops.
   - Effect: the extra entry sets the value the GL state already had, so nothing on screen changed. With the values the
     other way round, the fold would have dropped a set the following draws needed (wrong depth test, visible); no such
     case was logged.
   - Fix: a fold during a splice now reads the unread entries first, and the scan goes on from the compacted end.
   - The first hypothesis, the tree flush at the splice moving the GL cache behind the recorder's back, was ruled out:
     0 of about 2 M flushes moved it.
3. **Street-lamp alpha** (closed in b8; check artifact). The writer is the lamp's own first `IsoObject.updateAlpha`
   (`neverDoneAlpha`: alpha set to 0, then one step) inside its render, which the recording runs; the lamp's "on"
   overlay drawn after it reads about 0.004, 1/255, as stock does. The check's snapshot put the alpha back but not the
   flag the recording had cleared, so the re-run skipped the zeroing and drew 255. The snapshot now restores the flag.
4. **Joined roof tile** (two causes; the second is a real recorder difference, closed in b15).
   - b11 fixed a check artifact: before re-running level z the check rewound every level's alpha and gave back only
     level z's. Its 0 came with the light trace, though, and without the trace the class returned in every b12-b14 run
     except one (b14), one or two passes each.
   - The third-round roof probe showed the real cause on an overhang roof row (`roofs_03_38`, fading between alpha 0.05
     and 1 as the player passes).
     - At a chunk edge, the roof tile in the last column draws its east neighbour joined (`renderJoinedRoofTile`). That
       draw recomputes the neighbour's render info, layer included: Translucent while it fades, MinusFloor once it is
       opaque.
     - Roof tiles are deferred, so that joined draw runs on the game thread at the splice, and in stock order before the
       neighbour chunk's pass tests the layer. The neighbour's recording tested it earlier, with the old layer.
     - Both outcomes were logged: a roof tile drawn by the recording that stock skipped, and one stock drew that the
       recording skipped. Each was about 2,100 shifted entries in one pass of a spin run. On screen that is one roof tile
       at a chunk edge drawn or left out for one frame while it fades: visible as a one-frame blink, if noticed.
   - Fix (b15): a roof tile on a square such a joined draw can reach (`pzoptRoofJoinTarget`, the rule the bake recorder
     already uses) is deferred whatever its layer, and its layer is tested at the splice, in stock order (`deferRoofIf`;
     15,000-16,000 such deferrals per spin run, 73,000 in the drive). 0 in every run since.
5. **Floor decal colour** (`trash_01_8`; rule added in b14, not proven by the runs).
   - Seen as one entry in b8, b9 and the integration run (gtw-integ-b4, 1 in 4,674,694, recorded black against stock
     grey), all without the light trace; 0 of 2 with the trace.
   - Mechanism: the decal is kept per frame on a square with puddles (`floorDecalsPerFrame`). It takes its colour from
     its square's cached light without a refresh (`sanitizeLightInfo` → `getLightInfo`); on a force-render square it
     reads the level below's. Puddles read the corner light (`getVertLight`), also without a refresh. So the only light
     reads are of the decal's own square (or the one below), not the corner squares, and none of them refreshes. Read
     before that square's refresh in this lighting pass, the value is the last pass's. Stock may refresh the square
     earlier in its order through a draw the recording does not see in time: a deferred object of an earlier unit, run
     at the splice, or another unit's neighbour read. The object rules cover objects that refresh, not a decal that only
     reads.
   - Fix (b14): such a decal (its square, or the one below, unread this pass) is deferred and drawn at the splice at its
     stock place (`decalLightUnread`).
   - The light-watch probe never caught a case: the decal did not differ in any no-trace spin run since b12 (0 of 3 before
     the rule, 0 of 9 with it). The rule is in, but these runs cannot show it was needed or that it suffices.
6. **Start class: a stale uniform chain** (fixed in b16; mechanism inferred, not seen in an around-print).
   - What the check saw (b14-b15: 6 entries in about 30 M, entries 3-9 of a pass, never in b8-b13): one `StartShader`
     entry, same program and arguments on both sides, with a `ShaderUniformSetter` drawer on the stock side and none on the
     recorded side.
   - The condition: stock reuses a list slot's `TextureDraw` object and expects its `drawer` to be null when a start
     without uniforms is written (postRender clears it).
     - With the recorders, slot objects can still hold a pooled uniform chain: a recorder's entry object moved into the
       frame, a slot the check rolled back, or a fold's dropped entry.
     - Since the first round, the start cleared that drawer only while `DrawRecorder.recording`. The async splice and the
       check's stock re-run run after the join, with the flag off, so a start written there kept the stale chain.
     - The recorded entry had been written on a worker with the flag on, so it had none.
     - It is not the tile batch's continuity state: both sides took the same start.
   - Evidence: the fourth-round log counts starts that found a stale chain on a frame slot (game thread). It found 468 in
     the drive and 241-274 per spin run, 121 in Louisville. All were tile-depth chains (zDepth, drawPixels as a no-op at
     location −1, the depth blend pair), found on shader ends in the bake floors and on the chunk composite's start.
     With the clear in place the class was 0 in all five b16 runs, after 5 entries in 5 of the 8 b14-b15 runs.
   - The around-print went in with the fix in the same build, so it never fired: no differing entry was printed.
   - Why it showed only from b14 on is not established. The round-3 deferrals put more stock draws at the splice.
   - Same draw? Under a merged tile start, the patched program takes depth and the blend pair from the vertices
     (`pzoptVD > 0.5`) and does not read the zDepth / blend uniforms; drawPixels in these chains is a no-op. On a merged
     start the picture is therefore the same.
     - For the six original entries this is not proven: their values were never printed.
     - A stray chain applied on other programs (the chunk composite start, shader ends) was not checked.
     - The chain is pooled and owned by another entry, so it is a hazard either way.
   - Fix: with either recorder key on, the start always clears the slot's drawer (`TextureDraw.StartShader(texd, id)`).
     Unchanged with both keys off. Whether stale chains also occur with both keys off was not measured.

The check log only shows the first 20 differing passes. On b4 those hid the count class behind the depth class, so the
check now has a separate cap per class.

### When a unit throws (third round)

Before b12, an exception inside a tile unit ended its batch task. The splice still spliced what the unit had recorded so
far, so that frame lacked the unit's later draws, and the recorder went off from the next frame (`failed`). A unit that
throws was therefore not redone, and that frame was wrong.

Since b12, `TileRecord.record` catches the exception into `TileRecord.Failures`:
- A `NotReady` unit (lazily created state, section 3) is drawn the stock way at its own place in the splice, after its
  lazy-lighting side effects (`LightingDefer.applyOne`). The rest of the frame is spliced.
- Any other exception sends every unit of that frame the stock way, drops the weather unit, and turns the recorder off
  after the frame (logged with the stack).
- Known residue of a redo: the objects the unit drew before it threw step their alpha fade twice that frame.
- Test: `tests/pzopt/TileRecordFailuresTest`.
- In the game runs the path was never taken (units redone 0, failed frames 0 in every b12-b16 run): objects on squares
  whose water geometry is not made are deferred first (about 3,000 a spin run).

The tile recorder reaches the same kind of hole as the bake recorder: every recorded sprite draw calls `getWater()` in
`IsoSprite.prepareToRenderSprite`, and floor decals reach `IsoPuddlesGeometry` (whose `init` calls it too). It is now
covered by the deferral and by the per-unit redo. No other lazily created field was found in the recorded path, but the
search was by reading the paths named here, not exhaustive.

### Cost and gain

Runs: `gtw-record-lou-tab`, `lou-ab2`, `spin-ab2`, `drive-ab2` (b3). Paired 230 ms alternation; placebo
`bakePrepParallel` at the same period with both recorders on (`*-aa` runs). Values are ms per frame with a 95 % interval.

| Scene | Game-thread CPU | Wall | Tile-walk section | Translucent pass | Splice cost | Workers' CPU | fps on / off | p99 on / off | Placebo game-thread CPU |
|---|---|---|---|---|---|---|---|---|---|
| Louisville | −0.86 ± 0.53 | −0.82 ± 0.61 | −0.75 ± 0.20 | −0.82 ± 0.06 | +0.39 | +0.4 median (noisy) | 167 / 143 | 15.9 / 16.2 | −0.07 ± 0.60 (section ±0.10) |
| Spin | −0.51 ± 0.13 | −0.42 ± 0.13 | −0.39 ± 0.07 | −0.49 ± 0.04 | +0.29 | +0.9 | 433 / 370 | 6.2 / 7.0 | +0.02 ± 0.06 |
| Town drive | −0.38 ± 0.17 (median −0.17) | −0.30 ± 0.17 | −0.29 ± 0.12 | −0.40 ± 0.13 | +0.21 | +0.8 | 616 / 585 | 6.9 / 7.7 | +0.05 ± 0.05 |

In the drive, the plain on/off means of game-thread CPU differ by only −0.15 ms.

**Louisville paired runs on the later builds** (same set-up):

| Section (ms per frame) | b11 `lou-ab2-b11` | b16 `lou-ab2-b16` (final) |
|---|---|---|
| Game-thread CPU | −0.57 ± 0.51 (median −1.05) | −0.52 ± 0.55 (median −0.83) |
| Wall | −0.51 ± 0.62 | −0.46 ± 0.59 |
| Tile walk (`performRenderTiles`) | −0.59 ± 0.13 | −0.50 ± 0.13 |
| Translucent pass | −0.69 ± 0.05 | −0.62 ± 0.07 |
| Splice | +0.39 ± 0.03 | +0.59 ± 0.03 |
| Record bookkeeping | +0.08 | +0.02 ± 0.01 |
| Floor pass | −0.01 ± 0.03 | −0.01 ± 0.01 |

- Validity: b11 see_all=false, strongMarks 5,765; b16 see_all=false, strongMarks 5,608, strongPastBudget 0, route
  complete.
- The splice costs 0.2 ms more than on b11 (and b3, +0.387): the third round's deferrals (roof tiles on join targets,
  decals on unread squares, objects on squares without water geometry) are drawn by stock code on the game thread at the
  splice. The tile walk keeps −0.50 ms.
- The placebo's floor is the b3 measurement, not re-run: game-thread CPU −0.07 ± 0.60, ±0.10 ms on a section. The tile-walk
  saving stays well above it; the whole-game-thread figure stays inside the run's own spread, as before.
- One paired run, without an outside-load check; the alternation cancels steady outside load.

**Louisville 3+3 whole runs** (b4; order on/off, off/on, on/off):
- On: 169.4, 143.4, 173.9 fps.
- Off: 158.5, 130.5, 159.6 fps.
- Per pair +10.9 / +12.9 / +14.3 fps; mean frame time −0.54 ms; p99 16.6 vs 18.4 ms.

**Spin 3+3 whole runs** (b11, `gtw-record-spin-w-*-b11`, bake recorder off; order on/off, off/on, on/off):

| Run | fps | p99 / p99.9 ms | 1 %-low | Game-thread load | GPU load | Process CPU |
|---|---|---|---|---|---|---|
| on1 | 407.9 | 6.5 / 14.7 | 153 | 78 % | 94 % (96 % sysmon) | 435 % |
| off1 | 401.1 | 6.9 / 15.0 | 145 | 88 % | 92 % (94 %) | 364 % |
| off2 | 411.5 | 6.4 / 14.9 | 156 | 88 % | 92 % (96 %) | 363 % |
| on2 | 395.6 | 6.8 / 15.9 | 147 | 81 % | 94 % (97 %) | 447 % |
| on3 | 405.4 | 6.9 / 14.2 | 146 | 80 % | 94 % (97 %) | 454 % |
| off3 | 384.6 | 7.3 / 15.1 | 137 | 90 % | 90 % (92 %) | 373 % |

- Mean 403.0 fps on against 399.1 off (pairs +6.8 / −15.9 / +20.8): no fps difference outside the noise.
- The uncapped spin at 5120x2160 is GPU-bound (GPU 92-97 %). The 0.5 ms the recorder takes off the game thread shows as
  game-thread headroom (load 88-90 % → 78-81 %), paid with about 0.8 core of worker CPU, not as frames.
- It is under 240 fps nowhere here; the gain shows in fps only where the game thread is the wall (Louisville: +12.7 fps).
- Not re-run on b16.

**Sub-keys:** not alternated one by one (no runs left). From the sections, recording the weather mask saves about
0.05 ms in Louisville and the spin, and recording the floor pass about 0.03 ms (b16 Louisville: floor pass −0.01 ± 0.01).
No sub-key was seen to cost more than it gives, but this is not measured; it is open.

**Recommendation:** candidate for default on.
- The tile check reads 0 on the final build in the spin (three runs), the town drive and Louisville: 14.9 M entries
  without the light trace.
- The real classes found on the way are fixed: depth, count, joined-roof layer order, failed units, water race, stale
  uniform chains.
- The gain holds after the extra deferrals (tile walk −0.50 ms in Louisville), real where the game thread is the wall and
  neutral where the GPU is.
- Caveats: the start-class mechanism is inferred, not printed; the decal rule is unproven by the runs.

## 3. Bake recorder (`bakeRecordParallel`)

### Root cause (first and second round)

The pilot run had 20 differences in 235,351 entries (integ-r8: 31 in 86,519). The trace sorted them into:
- (a) check artifacts: a later refresh by the unit's own object pass, read by the stock re-run;
- (b) deferred objects whose stock code refreshes their square at the splice;
- (c) 53 prediction refreshes of neighbour squares that moved changed light ahead of an earlier chunk's bake. These were
  real and invisible to the check.

After the first fixes, three check-only artifacts appeared: the undo racing the workers, a worker's alpha write read by
the info re-run, and the stale uniform chain on shader starts.

### The worker crash (third round)

**What happened.** In my own `gtw-record-drive-chk-b11` at f:6661, and in the merged `gtw-integ-b4` town drive at f:12077,
a bake worker died. The exception was a `NullPointerException`: `IsoWaterGeometry.isValid()` was called on null, because
`IsoGridSquare.getWater()` returned null inside `IsoSprite.prepareToRenderSprite`. The stack:
- `BakeRecord.record`
- `bakeDraw`
- `pzoptBakeFloors` → `renderFloor` → `IsoObject.renderFloorTile`
- `FBORenderCell.renderSeamFix2_Floor` (a neighbour square's seam floor)
- `IsoSprite.render` → `prepareToRenderSprite`

**Who makes the water object, where and when.** `getWater()` makes it itself, lazily, on whatever thread calls it:
- It takes an `IsoWaterGeometry` from `IsoWaterGeometry.pool`, a plain unsynchronized `ObjectPool`, and inits it. The init
  also hides the square's water objects.
- When the chunk's adjacent-chunk counter has moved and the square has water or shore, it first puts the old one back in
  the pool (`clearWater()` sets the field to null) and makes a new one.
- Stock calls it only on the game thread, at the draw: in the bake's floor and seam passes, the translucent pass's layer
  checks, the puddles. Its first call is at the first such draw in stock order.
- Nothing in stock order makes it before the bake. The bake makes it.

**Why it failed.** With the recorder, several bake workers (and the game thread at its splices) call `getWater()` on the
same square at once; a seam-fix floor draws the neighbour square, so two units reach one square. `prepareToRenderSprite`
calls it twice in one condition. One thread saw a geometry at the first call; another thread's `clearWater()` set the
field to null before the second call. A pool object could also have ended up on two squares, or have been initialised
twice.

**What happened on the failing frame.**
- The failing unit was drawn the stock way at its splice (`u.failure` → stock path), so its own chunk level was right.
- From the next frame, `bakeRecordParallel` set `failed` and every bake was stock: no wrong picture after the fall-back.
- Units that recorded on other workers in the same frame were spliced normally; any wrong output there was not checked.
  Their pool objects may have been shared with the failing square for a while. Whether anything was drawn wrong before
  the fall-back is not established.
- The drive's bake check therefore counted only up to the crash (b11: 97 checks).

**The fix (b15).** While a recorder runs:
- `getWater()` returns a made, current geometry without writing anything. A stale dry one is returned too; stock only
  re-stamps its counter.
- Otherwise the stock body runs under a lock on the pool, on every thread including the game thread. A recording thread
  that needed it marks its unit, which goes the stock way afterwards:
  - a bake unit through BakeRecord's skip, after its info pass or after its draws;
  - a tile unit through `TileRecord.Failures`.
- Nothing throws from inside stock code. The b12-b14 version threw. `IsoPuddlesGeometry.recalcIfNeeded` catches and logs
  every `Throwable`: it logged about 360 `BakeRecord$Skip` per spin run and 686 in the drive, and went on with half-made
  puddle geometry for those squares (b12-b14 only, a defect of those builds).
- On b15 and b16: 0 such log lines, 0 failed units, the whole drive route with the bake recorder on, the bake check 0.

**Cost.** The water rule sends a share of bake units the stock way:
- Spin: about 900-1,100 of 2,600-8,000 units per 25 s period, against about 60 on b11.
- Louisville: 1,307 of 7,045, against 231 of 5,885.
- Drive: 200-700 a period, while the recorder now stays on for the whole route.
- Most are squares first drawn by a bake and shore squares whose init returns null, which go through the slow path every
  time.

### Check results after the fixes (5120x2160)

| Scene | Build | Checks | Entries | Differences | Info checks |
|---|---|---|---|---|---|
| Louisville | b4 | 2,763 | 350,421 | 0 | 0 differences |
| Spin | b4 | 4,923 | 767,285 | 0 | 0 differences |
| Spin | b5 | 4,828 | 753,102 | 0 | 0 differences |
| Town drive | b4 | 5,826 | 873,348 | 0 | 0 differences |
| Town drive | b5 | 5,951 | 897,165 | 0 | 0 differences |
| Louisville | b11 | 1,402 | 189,694 | 0 | 0 differences |
| Spin | b11 | 1,450 | 237,127 | 0 | 0 differences |
| Town drive | b11 | 97 | 14,773 | 0 (to the crash at f:6661) | 0 differences |
| Spin (three runs) | b15 | 1,745 / 1,713 / 1,776 | 268,453 / 268,205 / 261,039 | 0 | 0 differences |
| Louisville | b15 | 1,423 | 187,081 | 0 | 0 differences |
| Town drive | b15 | 159 | 33,150 | 0 (whole route, no unit failed) | 0 differences |
| Spin (three runs) | b16 (final) | 1,832 / 1,958 / 1,776 | 273,971 / 296,953 / 262,753 | 0 | 0 differences |
| Louisville | b16 (final) | 1,499 | 191,944 | 0 | 0 differences |
| Town drive | b16 (final) | 165 | 37,921 | 0 (whole route) | 0 differences |

(Both checks were on in the b11-b16 runs; the tile check's re-runs leave the bake check fewer frames.) Gate timeouts and
late-light differences were 0 in every run.

**Cost of exactness (b4-b11):** neighbour waits sent units the stock way in Louisville 312 of 11,785 units, spin 262 of
19,917, drive 498 of 23,858. In Louisville the taint rule added 1,728 deferrals. The water rule adds the shares above.

### Gain

Group 2, 370 ms, in the same runs:

| Scene | Chunk loop | Prediction | Net | Game-thread CPU |
|---|---|---|---|---|
| Louisville | −0.22 ± 0.12 | +0.06 | about −0.15 | −0.14 ± 0.62 |
| Louisville, b11 | −0.15 ± 0.06 | +0.05 | about −0.10 | −0.14 ± 0.60 |
| Louisville, b16 (final) | −0.15 ± 0.10 | +0.07 ± 0.01 | about −0.09 | −0.08 ± 0.64 |
| Spin | −0.10 | +0.06 | −0.04 | +0.02 ± 0.15 |
| Town drive | −0.11 | +0.04 | −0.06 | −0.10 ± 0.09 |

Under the 0.2 ms bar everywhere, so no whole runs were taken.

**Recommendation:** exact and no longer crashing, but not worth turning on; keep it off, or drop it.

## 4. What draw-list work is left

Profile with both recorders on: Louisville `gtw-record-lou-aa`, 25 Hz stack samples (safepoint-biased, used only to see
where time goes). `performRenderTiles` is about 21 % of game-thread time:

| Piece | Share of game thread | Time |
|---|---|---|
| Characters (the chars agent's area) | 4.4 % | — |
| Chunk loop | 3.8 % | 0.24 ms + 0.06 prediction |
| Translucent splice | 3.8 % | 0.38 ms Louisville (both splices; 0.59 on b16), 0.29 spin, 0.15-0.21 drive |
| Floor splice | 3.5 % (half of it waiting for workers) | |
| Chunk composite | 2.0 % | about 0.12 ms |
| Items | 1.1 % | — |
| Water | 0.8 % | — |

Within the splice, the tile-batch merge replay plus the GL-state emits are about three quarters of the cost (b3 profile);
on b16 the deferred draws at the splice add about 0.2 ms more.

**Next pass worth recording:**
- Move the batch merge and the GL-state replay to the workers, against a predicted starting state, so the splice only
  fixes the boundary entry. Estimated 0.15-0.25 ms in Louisville.
- Only a splice-free design, where the render thread reads the recorded segments directly, clears 0.2 ms with margin, and
  that overlaps the frame-packet (extract) work.
- Not built; the maintainer decides.
- Lessons from the count and start classes: anything replaying the fold must follow the list it compacts, and any entry
  object moved between lists must not carry its drawer along.

## 5. Open

- The start class's mechanism is inferred, not printed. The around-print is in place behind `devDrawListCheck` and will
  print any new occurrence.
- Whether stale uniform chains occur with both recorder keys off, and what a stray chain does on a program other than a
  merged tile start, was not measured.
- The floor-decal rule: in place, but the decal did not occur in any run since b12, with or without it.
- The tile sub-keys, not alternated one by one.
- Town-drive whole runs, not taken (the drive's paired numbers are in section 2); spin and Louisville whole runs not
  re-taken on b16.
- Whether anything was drawn wrong on the frames of the bake crash before the fall-back (b11 and earlier builds).
