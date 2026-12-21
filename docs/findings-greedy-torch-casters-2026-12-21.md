# Greedy-mesh torch shadow casters: the losses fixed, hybrid the default (2026-12-21)

Worktree `~/pzopt-wt/greedy-torch`, branch `greedy-torch-exact` (from master a478ea65). Follows
`docs/findings-greedy-meshing-2026-11-28.md`, which shipped `pplShadowCasters=mesh` off by default: 18x cheaper than the
texel casters, but with three losses (no furniture shadows, no torch light through windows / doorways the god-ray roof rule
closes, seams at wall corners).

## What changed

- **Roof-closed apertures** (`GodRays`, `OccMesh`, `OccMeshMap`): `GodRays.edge()` reports the real type of a window or
  doorway the roof rule turned into a wall (`lastRoofClosed`); `build()` keeps them per slot in `slotRoofClosed` (null for
  chunks without one). `OccMesh` meshes them as their own edge sets (4: closed window, 5: closed door) flagged
  `SUN_WALL` (bit 12 of the quad's z word, the density field): the god-ray shader still reads them as walls (unchanged
  picture), the torch reads the real type and lets its light through. `GreedyMesherTest` covers random closed tables.
- **Exact fold cuts** (`TorchMeshCasters.emit` / `cuts`): a quad is split exactly at the torch's planes x = lx, y = ly,
  z = lz (the octahedral map's folds), pieces overlap by 0.005 inside a part and are extended 0.03 at their outer ends
  (never across a plane): the wall-corner seams are gone. The beam cull uses `TorchShadowMap.BEAM_MARGIN` like the cells.
  `TorchMeshCutsTest` (20,000 random `cuts`, 2,000 `emit`).
- **Region collect**: the mesh pieces come from the 1-4 regions (64 x 64 squares) the torch's range reaches, not the whole
  window's ~3,300 quads (`OccMesh.regionQuads`).
- **`pplShadowCasters=hybrid`** (new, the default): the mesh draws walls, window / door bands and ceilings; the GL 4.3
  compute cells skip every cell whose four corners lie on such a surface (`COVER_GLSL` in `TorchShadowMap`: a 64 x 64 x 2
  R8UI cover table round the torch, `TorchMeshCasters.coverTable`, rebuilt when the torch changes square or the mesh
  changes, 7-12 us). Bits: N / W wall, N / W window (bands under 0.28 and over 0.86 of a level), N / W doorway (band
  over 0.82), floor or roof of the level above. Everything else (furniture, trees, fences, frames, sloped sprites) keeps
  its texel cells. Without the compute cells (macOS GL 4.1, a link failure, the GS / VS dev bits) hybrid is texels.
- `OccMesh.wanted()` builds the occupancy for the torch only with `pixelLight`, `pplShadows` and `pplShadowMode=map`
  on, so the hybrid default costs nothing for players without per-pixel torch shadows.

## Bug found on the way

The first hybrid lit a hallway beside the room (texels / mesh / both kept it dark). The cover texture was bound on unit 1
and unbound after the pass; unit 1 holds a 2D array another pass keeps bound for the frame. It now has its own unit (55),
left bound.

## Measurements (desktop, 5K, uncapped, `devPplShadowCastersAlternate=2000`, `devPplTiming`)

Torch shadow map GPU build per frame (mean over the run's frames in that mode; "scan" = the compute cells' pass):

| scene / run | texels | mesh | both | hybrid |
|---|---|---|---|---|
| dark room, torch only (`gtorch-dark3`) | 230.5 (scan 69) | 25.7 | 257.4 | 187.7 (before the window bands) |
| dark room (`gtorch-eager`) | 212.4 (scan 66) | 22.1 | 231.1 | **180.7** (scan 66) |
| lamp-lit room (`gtorch-lit1`) | 252.3 (scan 62) | 22.2 | 281.9 | **163.9** (scan 64) |

Frame time, paired against the adjacent texels phases: mesh -172..-177 us, both +11..+16, hybrid -17..-36 us.

The record count tells where hybrid's remaining cost is: 58,208 casting cells for texels, 39,451 for hybrid. What stays
is mostly tree billboards (vertical, diagonal to the axes, levels 1-4: ~12k) and sloped sprite depth (~12k), which really
cast; each record is a 36-index box, so the draw scales with the records (~2.5 ns each).

Picture (`harness/greedy/picdiff.py`, share of pixels > 8 levels against the previous texels frame; the texels-to-texels
control shows the run's own noise):

| run | texels control | mesh | both | hybrid |
|---|---|---|---|---|
| dark room (`gtorch-dark2`) | 0.09-0.16 % | 0.79-0.81 % | 0.28-0.31 % | 0.29-0.31 % |
| lit room (`gtorch-lit1`) | 0.55-0.71 % | 0.89-0.92 % | 0.96-1.12 % | 1.09-1.26 % |

Hybrid against both differs only on an animated character (lit room, 0.11 % of pixels > 24). Both and hybrid differ from
texels where texels leaks the torch through a wall the cutaway hides (the garden beside the dark room); mesh also loses the
furniture and tree shadows.

## A wall lit through a doorway (texels' own artifact)

The side-by-side video (`docs/media/torch-casters-texels-vs-hybrid.mp4`, runs `gtorch-vid-texels` / `gtorch-vid-hybrid`,
torch sweeping at `turn=30`, aligned with `harness/greedy/align.py`) shows one more difference: with the torch aimed
through a doorway, hybrid lights a strip of the back wall behind the piano, with the doorjamb's sharp edge; texels and both
keep that wall dark. Bisect (`devPplCoverCycle=12000`, run `gtorch-coverbisect`): it follows the wall cells the cover test
skips, not the window / door bands. Four-mode sweep (`devPplShadowCastersAlternate=12000`, run `gtorch-sweep4`): the mesh
alone (walls only, no texel cells) lights the same strip with the same edge; hybrid adds the wardrobe's shadow beside it
(furniture kept). So the dark wall is the wall's own texel cells (boxes thickened along the camera direction) shading the
wall itself at that angle; hybrid's lit strip is the walls' geometry.

## Tried and dropped

- Deferring a corner's thickness (up to 32 fetches) when the corner lies on a covered surface (`devPplCoverLazy`): the
  scan grew 66 -> 81 us (kept cells recomputed their corners). Removed.

## Tools

`harness/greedy/stitch-casters-sbs.sh` (the video; `SHIFT_R` from `align.py`), `uncovered.py <texels run> <hybrid run>
<dump>` (skipped cells with no mesh piece under them; the dump writes `<dump>-mesh.bin` too: the pieces and the cover
table), `devPplCoverCycle` (which surfaces the cover test may skip, per turn), `harness/greedy/torchcasters.py <run> [--frames dir]` (per-mode GPU build incl. the scan share, paired frame-time
differences, mid-phase frames), `picdiff.py <frames>`, `records.py <run> <dump>` (classifies a
`devPplShadowDumpAt` dump's casting records; the dump now also writes `<dump>-recs.bin` and carries its mode in the name).

## The maintainer's report: a door frame and the wall beside it dark under hybrid (2026-12-21 afternoon)

In the first side-by-side, hybrid left the far west room dark: its door frame, the floor in front of it and the end of the
picture wall beside the archway. Texels lit them. Mesh-only and both were dark too (run `gtorch-sweep4`), so the mesh was the cause.

- Shadow-map dumps at the dark moment (`gtorch-darkdump-texels/hybrid`, `devPplShadowDumpAt=8.5..10.5`, world-ready + 5 s =
  route start) showed hybrid's extra occluder: a W wall at x=-4, y 0.67..2.0 relative to the torch square. The texel
  records of that line stop at y≈1.15; past it lies an open door leaf, so the edge is an opening.
- The edge probe (`devPplEdgeLog=10`, new: logs the occupancy's type and the game's flags of every edge round the torch at
  the first three cover tables) gave `-4,1 W occ 1 flags cut walls_interior_house_03_23`, with no Wall, Door or Window flag.
  `_23` is the tilesheet's corner post, a `WallSE` sprite. `GodRays.edgeType` counted the square's raw `cutW` flag as a wall,
  so the post closed the doorless archway beside it, and (-2,3) W the same way. The game's own `getWall()` skips WallSE
  objects.
- **Fix (GodRays.edgeType):** the cut flag makes a wall only if `sq.getWall(north) != null`. This changes the god rays too:
  the sun now goes through such archways. It is a correctness fix, but it has not been looked at in a god-ray scene.
  `ChunkAo` (1327, 1477, 1485), `CapsuleShadow` (1737) and `PixelLight` (691) also use the raw cut flags: a follow-up to check.
- **Also added: cut-away walls go back to the texels.** Round the player the game cuts walls down to a stub ~0.25 squares
  high (`IsoGridSquare.getPlayerCutawayFlag`: 1 = N, 2 = W). Texels cast only the stub, while the mesh cast the whole wall.
  `TorchMeshCasters.cutRun` asks for the flag of every wall square within `CUT_REACH` = 12 of the torch on its level. The
  mesh then emits only the uncut runs, and `coverTable` clears those edges' bits so the texel cells cast the stub again
  (cover copy keyed on `cutHash`). 31-35 cut squares a collect; collect 21-22 us (was ~20).
- Tried and dropped: moving the mesh wall plane 0.10 behind its line when the torch is on the camera side (`WALL_BACK`,
  for door-frame self-shadowing). There was no visible change and the cause was elsewhere, so it was reverted.
- Result, run `gtorch-vid-hybrid4` against `gtorch-vid-texels-20261221-114224`: the archway room, the door frame and the
  wall strip are lit as in texels. Hybrid GPU build 153 us vs texels 204, 562 vs 553 fps. The video
  `docs/media/torch-casters-texels-vs-hybrid.mp4` (+ .jpg) was re-stitched from these two (`SHIFT_R=-0.40`, crop
  1920:1080:1640:300, queue job 19057).

## Hand-off (stopped 2026-12-21 at the maintainer's request)

- **Worktree / branch:** `~/pzopt-wt/greedy-torch`, branch `greedy-torch-exact` from master a478ea65. **Nothing is
  committed.**
- **Uncommitted:**
  - `GodRays.java`: `slotRoofClosed` side table, `lastRoofClosed`, and the corner-post fix in `edgeType`.
  - `OccMesh.java`: `SUN_WALL`, 5 edge sets, `regionQuads`, `meshedZ0`, and `wanted()` for the torch.
  - `OccMeshMap.java`: a SUN_WALL quad reads as a wall.
  - `TorchMeshCasters.java`: the hybrid mode, region-limited collect, exact fold cuts, the cover table, the cut-away
    runs, the cover cycle and the edge log.
  - `TorchShadowMap.java`: cover unit 55, three timer stamps, the cover GLSL, and the dumps writing `-recs.bin` / `-mesh.bin`.
  - `Config.java`: `pplShadowCasters` default `hybrid`, `devPplCoverCycle`, `devPplEdgeLog`.
  - Lua: the options entry, its `EFFECTS` row and the generated classes file.
  - Tests: `TorchMeshCutsTest` (new) and `GreedyMesherTest`.
  - Docs: this file and a pointer in `findings-greedy-meshing-2026-11-28.md`.
  - `harness/greedy/*`.
  - `docs/media/torch-casters-texels-vs-hybrid.{mp4,jpg}`.
- **Keys:**
  - `pplShadowCasters` = hybrid | texels | mesh | both (default hybrid; it falls back to texels without GL 4.3 compute).
  - `pplShadowMeshPiecePct`.
  - Dev: `devPplShadowCastersAlternate`, `devPplCoverCycle`, `devPplEdgeLog`, `devPplShadowDumpAt`.
- **State:** `scripts/build.sh` passes (audit: 0 mismatches). `scripts/test.sh` exit 0 after the post fix.
- **Next steps:**
  1. Let the maintainer watch the new video and confirm the door report.
  2. Check a god-ray daylight scene with an archway beside a corner post (the edgeType change).
  3. Re-measure the four modes once (`devPplShadowCastersAlternate=12000`, `harness/greedy/torchcasters.py`).
  4. Decide on the same raw cut-flag use in ChunkAo / CapsuleShadow / PixelLight.
  5. Commit when asked.
- **Run command** (queue; add `--record`, `--route-seconds 24`, `--prop pplShadowCasters=<mode>`):
  `harness/queue.sh submit run --install opt --name "Greedy meshing optimization" --intent ... --progress ... --resource gpu -- --label <x> --mode bench --flag start=8147,11507 --flag zoom=1 --flag route=S:1 --flag speed=0.033 --flag turn=30 --flag time_of_day=23 --flag torch=on --no-dashboard --no-mangohud --option vsync=false --option uiRenderOffscreen=true --prop instrument=true --prop uncappedFps=true --prop vrr=off --prop pixelLight=true --prop pplShadows=true --prop devPplTiming=true --prop pplShadowMapCache=false --prop hdrAuto=false --vmarg -Dpzopt.userOptionsFile=$HOME/pzopt-wt/greedy-torch/build/empty-options.ini`

## Session 2 (2026-12-21 afternoon, written by the coordinator from the agent's report)

Log: `build/notes-greedy-torch.txt`. Nothing committed; build passes (audit 0 mismatches); `scripts/test.sh` passes except
`ActionEvalSettleTest` (needs > 4 cores; the agent's shell was pinned to 4 CPUs).

- **Corner-post fix vs god rays** (`devGodRaysRawCut`, `devGodRaysRawCutAlternate=N`, stats `corner-post edges N`,
  `harness/greedy/postframes.py`): daylight runs 19069 (17 h, 211 post edges) and 19078 (9 h, 921 over 5,206 builds): fix vs
  old rule differs on 0.98-1.04 % of pixels > 8, the same-rule control on 0.99-1.04 %; > 24: 0.00-0.01 %. No change above
  noise. Limit: the archway sits under an uncut roof in this view.
- **Raw cut flag elsewhere: no change needed.** CapsuleShadow.edgeHeight measures 8 columns (a post fills < 4: height 0);
  ChunkAo far field goes through the same measurement and skips WallSE posts; ChunkAo wallMask / edgeW / edgeN classify
  existing depth texels (a post is a real vertical face); PixelLight.cutWall is a re-bake trigger. GodRays is the only place
  where an edge flag alone becomes a wall quad (it also feeds VoxelLight and the torch mesh).
- **New keys, both now default on:** `pplShadowThickNeeded` (corner thickness only for corners of casting cells; same
  records; -7..12 us) and `pplShadowCellDraw = instanced | pull | faces` (default `faces`: each cell box closed with a cap,
  only torch-facing faces listed and drawn in one call). Static torch 158.8 -> 136.9 us (picture diff 0.00-0.01 % px);
  turning torch 168.9 -> 125.3 us (-26 %; method diff median 0.375 % vs frame-to-frame 0.525 %). `pull` alone +0.7 us on
  full boxes, kept as an option. Dev bits in `devPplAlternate`: 16384 scan, 32768 pull, MIN_VALUE faces, both = instanced;
  old path mask -2147434496. `TorchShadowMapShaderTest` links 148 programs on NVIDIA and Mesa.
- **Four modes re-measured** (desktop 5K, night torch, cycling 2 s; shadow map GPU us, scan in brackets):

  | Mode | Before (19075) | Now (19110) |
  |---|---|---|
  | texels | 202.3 (61.4) | 144.4 (59.7) |
  | mesh | 21.1 | 21.2 |
  | both | 209.5 (59.0) | 155.0 (58.3) |
  | hybrid | 141.6 (60.5) | 116.1 (57.2) |

  Frame time vs texels: mesh -107 ± 10 us, both +16 ± 21, hybrid -19 ± 17. Run 19110: 604-648 fps by mode, p99 2.1-2.3 ms,
  p99.9 2.6-3.0, max 8.3-9.2, jitter 0.2, 1 %-low 470; GPU 100 % at 287 W, CPU 27 %, game thread 60 % of a core (GPU-bound).
- **Video check:** 4 sampled frames of `docs/media/torch-casters-texels-vs-hybrid.mp4`: door frame and archway room alike;
  the dim walls far left outside the beam look darker on the hybrid side at ~7 s and ~12 s (separate runs, may be timing).
  Maintainer to confirm.
- **Flip (Mesa) check blocked:** jobs 19106 / 19118 / a third ended "queue: no plasmashell process: is the desktop session
  logged in?". Re-run `gtorch-flip-faces*` (command in the notes) once the flip has a desktop session.
- **Next targets:** the scan (~57 us, ~19 of it thickness), then the record draw (~59 us). Don't run `build.sh` while an own
  `--install opt` job is pending (19065 died: build emptied `build/classes` under it).

**Maintainer, 2026-12-21 evening:** "the video is perfect": the door report is confirmed fixed by the hybrid video; the darker far-left walls the agent noticed are not an issue.

**Flip (AMD) check, 2026-12-21 evening** (job 19132, Radeon 890M, Mesa 26.3.2, 1920x1080, turning torch, new defaults vs the
old path every 1 s; flip runs need the display `--env` set and no `--record`: 19128 with `--record` died at launch): torch shadow
map 1273.6 -> 929.7 us (-27 %), scan 479.3 -> 358.0 us; faces draw and the new scan link and run on Mesa, no GL errors. Run:
~178 fps, p99 12.6-12.8 ms, p99.9 19.8-22.3, 1 %-low 78; game thread 98 % of a core, GPU 70 % (game-thread bound, so no fps gain
there). No AMD picture check (needs a recording on the flip).
