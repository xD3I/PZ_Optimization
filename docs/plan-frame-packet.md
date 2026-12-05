# Plan: the frame packet (build draw lists beside the next simulation step)

gtw-extract, 2026-12-04, game 42.23.0-RC1 (revision 1abdfefce2), worktree `~/pzopt-wt/gtw-extract` (branch gtw-extract from
port-42.23). Findings, runs and the rig in detail: `docs/findings-gtw-extract-2026-12-04.md`.

**Resolution.** Every number in this plan was measured at **5120x2160** inside a headless gamescope (`--wrap "gamescope
--backend headless -W 5120 -H 2160 -w 5120 -h 2160 -r 240 --"`, the desktop monitor was off), standard config of the pass
(uncapped, enhancements off, tiered zombie updates, G1). Wrapped runs compare only with wrapped runs (Louisville 145.8 fps
wrapped against 125.7 on the real desktop in the December configuration). Runs before 05:10 were at 2400x1350 (pilot data,
named as such in the findings). All game-thread numbers are means per frame over the route window, frames that carried rig
work left out.

## 1. Where the game thread spends a frame (render map, 42.23)

New `devFrameSections` sections (`x_world`, `x_ui`, `x_chunks`, `x_composite`, `x_players`, `x_water`, `x_zloop`, `x_tail`,
`x_postframe`, `x_rig`) beside the existing ones, read with `harness/extract.py <run> --map`. In frame order, ms per frame:

| step (frame order) | Louisville | spin | town drive | what it reads that the next update writes (rig, §2) |
|---|---|---|---|---|
| frame wall / game-thread CPU | 6.96 / 6.73 | 2.51 / 2.39 | 1.66 / 1.51 | |
| logic (update N) | 3.73 | 0.82 | 0.59 | (the writer) |
| finishAnimation + pre-render hooks | 0.05 | 0.00 | 0.00 | |
| renderInternal (all of the game thread's render) | 2.93 | 1.53 | 0.94 | |
| . startFrame (prePopulating) | 0.17 | 0.02 | 0.01 | none (GL-state start) |
| . x_world (IsoWorld.render) | 2.77 | 1.46 | 0.79 | |
| . . sceneCull | 0.30 | 0.01 | 0.01 | positions, alphas of movers |
| . . cellRender: chunk checks, cutaway, occlusion | 0.47 | 0.22 | 0.16 | camera, player square, building state |
| . . x_chunks (chunk loop with bakes) | 0.34 | 0.24 | 0.15 | squares / objects of dirty levels; chunk grid (streamer) |
| . . x_composite | 0.07 | 0.04 | 0.04 | chunk textures (render-side) |
| . . x_players (players, corpses, items, puddles) | 0.10 | 0.08 | 0.04 | player / corpse / item state |
| . . renderMovingObjects | 0.18 | 0.03 | 0.02 | **every mover: 18-38 % change per frame** |
| . . x_water (water, attachments, flies) | 0.03 | 0.02 | 0.01 | |
| . . x_zloop | 1.13 | 0.73 | 0.36 | |
| . . . tl_floor (translucent floors) | 0.16 | 0.08 | 0.03 | (same kind as tl_pass) |
| . . . **tl_pass (translucent tile pass)** | **0.93** | **0.63** | **0.31** | **0.015-0.06 % of its entries (§2)** |
| . . weather | 0.13 | 0.08 | 0.00 | weather / climate state |
| . x_ui (UIManager.render, Lua) | 0.05 | 0.02 | 0.05 | anything (Lua) |
| x_postframe (onRender, LightingThread.update, queued Lua events) | 0.16 | 0.10 | 0.07 | it is itself a writer (light) |

The render is 42 % of the game thread on Louisville, 61 % on the spin, 57 % on the drive. The translucent tile pass is the
largest single pass (13 %, 25 %, 19 % of the frame). The 2400x1350 pilot read 0.32 / 0.24 ms for it: the resolution
triples the work this pass does, so 2400x1350 numbers understate this package by about 3x.

## 2. What the next update changes (the rig, `devExtractCheck=N`)

`pzopt.ExtractCheck`: every Nth frame the stock translucent tile pass of each level is recorded at its place (A), re-run at
once from the same inputs (C0, the control) and re-run at the start of frame N+1's world render, after N+1's update, with
frame N's camera (FrameState and the whole PlayerCamera, incl. `fixJigglyModels`), frame clock (GameTime multipliers incl.
the private one, `IsoSprite.alphaStep`, sprite offsets), GL state cache, depth carry, chunk list and the objects' alphas
(C). C0 and C are rolled back from the draw list; entries are compared field by field and every difference is given a
cause. N = 30. 5120x2160:

| | Louisville | spin | town drive |
|---|---|---|---|
| checked frames | 112 | 309 | 695 |
| entries compared | 558,123 | 1,345,703 | 1,719,164 |
| control C0 differences | 0 | 14 (light-switch / fridge colour on a re-draw) | 0 |
| **A vs C differences** | **81 (0.015 %)** | **722 (0.054 %)** | **983 (0.057 %)** |
| . chunk left the grid (streamer) | 0 | 0 | 211 |
| . objects on a square changed (added / removed) | 18 | 0 | 57 |
| . same objects, +-1 entry | 23 | 299 | 325 |
| . square light (LightingJNI.update ran between) | 34 | 47 | 11 |
| . sprite changed (a window broke) | 4 | 0 | 0 |
| . render effects (wind sway offsets) | 0 | 363 | 359 |
| . other (the control's re-draw quirk) | 2 | 13 | 20 |
| objects' alpha written by the update | 0 of 3.2 M | 0 of 5.8 M | 0 of 6.8 M |
| camera moved between N and N+1 | 69 of 112 | 100 of 309 | 695 of 695 |
| movers drawn a frame | 1838 | 36 | 16 |
| . moved / turned / alpha / state changed | 15 / 8 / 4 / 0.6 % | 5 / 20 / 12 / 19 % | 19 / 19 / 15 / 12 % |

Reading: once the frame's own globals are carried, the translucent tile pass of frame N is a function of state the next
update almost never writes: 1 entry in 1,700-7,000. What it does write is a short, closed list: the chunk grid (streamer),
square object lists, a sprite swap, the light (the lighting pass between the two), wind offsets. The moving objects are the
opposite: a fifth to a third of them change every frame, so they can only come from a copy (or a proxy filled at extract).

## 3. The packet

### What it holds (sizes measured per frame at 5120x2160)

1. **Header** (~0.5 KB): `IsoCamera.FrameState`, the PlayerCamera's 23 floats and two matrices, GameTime's multipliers,
   `IsoSprite.alphaStep` / `globalOffsetX/Y`, the 14 GLState caches, `TextureDraw.nextZ / nextChunkDepth`, the frame's
   millisecond time, the climate's wind clock. The rig shows this set is complete for the tile pass (C reproduces A).
2. **Light** of every square a pass lists (lightInfo 4 floats, 8 vertex lights, vis: 52 B a square): 2,042 squares /
   106 KB Louisville, 1,976 / 103 KB spin, 996 / 52 KB drive. Copy **0.081 / 0.059 / 0.027 ms**. The lazy light refresh
   (JNI, `checkRoomSeen` side effects) stays on the game thread and runs at extract, where the stock pass ran it: a move,
   not a new cost.
3. **Chunk / level lists** of the frame (the units, `chunksWithTranslucentNonFloor`, the three cached square lists per
   level) and the live-chunk set: references, a few KB.
4. **Per-object render state** for objects the update may write: alpha / target alpha (written 0 times in 15.8 M object
   checks, so only as a guard), sprite, render-effect offsets. A shallow copy of every listed object (object ref, sprite,
   alpha, target, layer, sx, square light ref) costs **0.336 / 0.278 / 0.121 ms** for 5,158 / 5,537 / 2,520 objects
   (65 / 50 / 48 ns an object): a third of the pass it would replace (0.93 / 0.63 / 0.31 ms).
5. **Mover proxies**: position, facing, alpha, state, square, animation frame, model slot. Models already have one
   (`ModelSlotRenderData`, filled on the game thread, read by the render thread). The rig's fingerprint of the drawn movers
   (with an identity map) costs 0.21 ms for 1,838 movers on Louisville (115 ns each).

Total ~0.3-0.5 MB a frame on Louisville, the order of the published engines' packets.

### Which passes can read only the packet

- **Translucent tile pass (tl_pass) and translucent floors (tl_floor)**: yes, with header + light + chunk lists, *provided
  the objects are not written while the pass reads them* (§4, blocker 1). Exactness evidence: §2.
- **Chunk loop / bakes (x_chunks)**: they record FBO-bound entries (no render context needed on the game thread) but read
  whole dirty chunk levels; dirty levels are exactly what the update just changed. Keep bakes in the serial extract part
  (or behind bakeRecordParallel, the record package).
- **Moving objects, players, corpses, items**: only from proxies (blocker 3).
- **Cull, cutaway, occlusion, chunk checks** (0.30 + 0.47 ms Louisville): they *produce* packet content (visible lists,
  cutaway flags) from the final simulation state; they belong to the serial extract.
- **Weather** (0.13 ms): reads the climate state the update steps; small; extract.
- **Lua UI and render events** (`OnPostRender`, `OnPreUIDraw` / `OnPostUIDraw`, `UIManager.render`): stay on the game thread
  at today's place (one Lua VM, mods read live state). 0.05 ms at 5K with the bench's UI; more with a mod-heavy UI.

### Where the splice and the hand-off happen

Today: update N -> render N (game thread builds list N) -> `pushFrameDown` (hand-off) -> update N+1, while the render thread
draws list N. With the packet: update N -> **extract N** (serial: cull, cutaway, bakes, light refresh, the packet copy,
Lua render events, UI into `stateUi`) -> the game thread starts update N+1 while **workers build N's world list from the
packet** -> the last worker splices N's units in order (DrawRecorder / TileRecord splice, as tileRecordParallel does today)
and hands N off. The SpriteRenderer ring needs one more state in flight (a list being built by workers while the game
thread populates the next one): `SpriteRendererStates` holds populating / ready / rendering / rendered today.

### Latency and pacing

A frame is not presented later *by design*: frame N is handed off when its list is complete, which is extract + the
workers' build, against the game thread's own build today. It is later only if the workers build slower than the game
thread did (they share cores with the update's own workers), and earlier if the build is split over several workers.
What changes is that update N+1 now overlaps frame N's list building, so frames come more often; input sampled in update
N reaches the screen after the same render work as today. **A variant that hands frame N off only after update N+1 (the
simplest pipeline) presents every frame one update later (+3.7 ms on Louisville, +0.6-0.8 ms on the spin / drive): that
is a behaviour change and needs the maintainer's approval; this plan does not propose it.**

### Switches and the exactness rig

- `framePacket` (future, default off), single player only; `framePacketPasses` to move passes one at a time.
- Exactness rig: `devExtractCheck=N` as built here, extended to compare the packet-fed recording with a stock re-run at
  the same point (as devDrawListCheck does for tileRecordParallel). The bar: 0 differences in Louisville, the spin and the
  town drive, apart from causes the packet carries by construction.
- Paired measurement: `ExtractAb` (GtAb bit 40), `devGtAlternate=230`; A/A placebo `bakePrepParallel`.

## 4. Blockers, ranked by the time they would free (5120x2160)

The oracle (`extractSkipTranslucent`, its "on" half skips the pass) gives the upper bound of moving it off the game thread
at zero cost. Measured with paired 230 ms alternation: **Louisville -1.57 ± 0.78 ms wall a frame** (GT CPU -1.60 ± 0.73;
the pass read 1.22 ms in that run's off half) against an A/A placebo (`bakePrepParallel`) of +0.05 ± 0.51 ms. **Spin:
-0.86 ± 0.09 ms** (pass 0.63 ms). Ranking:

1. **Concurrent writes of the live world by update N+1 while workers read it** (frees: every pass that reads objects;
   tl_pass + tl_floor = 1.09 / 0.71 / 0.34 ms). The rig shows the update writes the tile pass's inputs rarely (§2), but
   rare is not exact: a square's object list changed under a worker's iteration throws or tears, a broken window swaps its
   sprite mid-draw. Two ways out, both large: (a) a write barrier: every writer of square object lists, sprites, render
   effects and alphas (Java and Lua-reachable) marks its chunk level, and the update joins the workers before the first
   such write (the stock dirty marking for re-bakes covers part of it); (b) a deep copy of the objects' render state
   (0.12-0.34 ms shallow already: a third of the pass, so the gain shrinks to two thirds). Work: weeks; risk: mods.
2. **Mover proxies** (frees renderMovingObjects + players + characters' prep: 0.28 ms Louisville, 0.1 ms spin / drive):
   18-38 % of movers change each frame. ModelSlotRenderData covers models; atlas zombies and the stock virtual chain need a
   copy (~115 ns each measured with the rig's hashing, less without). Work: medium (CharDraw already splits prep and draw).
3. **Hand-off with a list in flight** (prerequisite for any of it): one more SpriteRenderState, the splice of worker units
   into a state the game thread no longer populates, GL-state-cache continuity at the splice (the packet header carries
   it), UI list ordering. Work: medium; frees nothing by itself.
4. **Light**: refresh at extract on the game thread (cost-neutral move) and copy 52 B a square (0.03-0.08 ms). Work: small.
5. **Chunk lifetime**: the streamer unloads chunks during the update (211 entries on the drive): the packet must hold the
   chunk's units alive or the unload must wait for the build. Work: small-medium.
6. **Render effects (wind sway)**: offsets copied per object with effects (~360 entries on the spin / drive). Work: small.
7. **Lua render events and UI** stay serial (0.05 ms here; a mod UI can be several ms). Not removable.

Amdahl: with every packet-able pass off the game thread (x_world minus cull / cutaway / bakes = ~1.6 ms of 6.96 on
Louisville) the frame could fall to ~5.3 ms (+30 % fps) if the workers and the render thread keep up; the first step
(the translucent pass, blocker 1) is bounded by the oracle: ~1.6 ms Louisville, ~0.9 ms spin, minus the extract (light
0.03-0.08 ms, plus whatever blocker 1's solution costs: up to 0.12-0.34 ms for a shallow copy).

## 5. Recommended order

1. Blocker 3 (hand-off with a list in flight) and blocker 4 (light at extract), measured with the oracle's method: they free
   nothing alone but are the frame for everything else.
2. Blocker 1 for the translucent passes only, with the write barrier limited to the writers the rig found (square object
   list add / remove, sprite swaps, chunk unload, render effects) plus a conservative join before any Lua event of
   update N+1. `devExtractCheck` extended to the packet-fed recording must read 0 in the three scenes.
3. Blocker 2 (mover proxies) together with the chars package.
Before any of it: measure how much of the same pass tileRecordParallel (record package) already hides without a latency
question. The packet only adds the part its join still waits for.
