# Only what can be seen is animated, walked and drawn (mc-visible, 2026-12-05)

Package `visible` of the Minecraft-mod techniques pass: Sodium's "animate only visible textures" and particle culling,
MoreCulling's rain, leaves, item-frame and sign-text culling, applied to Project Zomboid 42.23.0-RC2 (revision
`a394c913e1`) with the mod at master `4a32f003`. Worktree `~/pzopt-wt/mc-visible`, branch `mc-visible`, uncommitted.
Every key is off by default. Last green build `mc-visible-b2` (bytecode audit 9,616 unedited methods, 0 mismatches;
`scripts/test.sh` exit 0 in job `mc-visible-t2`, `VisCullTest ok`).

## Result

No technique of this package reaches the pass's bar (0.2 ms of game thread, or 0.1 ms of GPU) in our scenes. The census
explains why. The per-frame tile walk, which is 17.5 % of the Louisville game thread, is visible work: only 1.9-3 % of
its quads lie wholly outside the view and almost none are under 8 screen pixels, even at maximum zoom. World items and
corpses are drawn as 3D models and their passes are 40-80 us in total. Stock already advances most animation by render
time.

The one per-frame pass above the bar is the storm's rain-splash pass: 0.31-0.33 ms of game thread for about 500-570
splashes a frame. Its cost is mostly the per-square lighting refresh that the stock visibility test of each splash
triggers (`isCouldSee` -> `LightingJNI$JNILighting.update`, 56 % of the pass's samples), not the drawing. Only 8-12 % of
the splashes are off view.

Six keys were built. Three are exact, with a dual check reading 0: `visSplashBatch`, `visSplashCull` and
`visSquareCull`. Three change behaviour or the picture: `visSplashIdle`, `visItemMinPx` and `visTreeCull`. The best is
`visSplashBatch`: -18.5 +- 10.9 us of game thread and about -64 us of render thread a frame in the storm. Four
techniques were not built because their census is a hard upper bound below the bar (numbers below).

## Setup

All runs went through the queue on the desktop, wrapped in the headless 5120x2160 gamescope (`resolution=5120x2160`
checked in each run), in the pass's standard configuration (uncapped, Enhancements off, tiered zombie updates, G1, empty
options file).

Scenes:
- Rosewood spin: `--mode bench --flag route=S:450 --flag turn=90 --flag zoom=max --route-seconds 25`.
- Louisville horde: `--preset louisville`.
- Storm: `--preset storm`, the spin route with `weather=storm`.
- Forest spin: `--mode bench --flag start=9300,12900 --flag route=S:450 --flag turn=90 --flag zoom=max --route-seconds 25`.

Louisville run `mc-visible-c-lou` was checked by `bake_counters` (bakes=6,716, not flooded), `see_all=false` and route
complete. The settle-frame check was not possible: wrapped runs cannot record.

Instruments:
- `devVisCensus` (`pzopt.VisCensus`, file `pzopt-vis.out`, read by `harness/viscensus.py`) times each per-frame pass of
  `FBORenderCell.performRenderTiles`, plus `IsoWorld.renderWeatherFX`, `FishSchoolManager.generateSplashes` and the
  bake's tree pass. The times are booked by the alternation phase. Level 2 also scans the draw entries each pass adds
  (quads, off view, partly off view, model draws, size buckets at 1 / 2 / 4 / 8 screen px), counts squares and objects
  walked, samples the cell's per-frame update lists by class, and records the weather mask's squares against the view's
  area.
- The keys alternate in-run through `pzopt.VisAb` (GtAb bit 47, names `visNoop`, `visSquareCull`, `visSplashCull`,
  `visSplashIdle`, `visItemMinPx`, `visTreeCull`, `visSplashBatch`, `visAll`).
- Timing runs use 230 ms periods. A first 700 ms ABBA period beat with the spin's 4 s view cycle (the halves differed by
  45 % in splash count); those census runs are used for counts only.
- The paired number is the mean over 2 s blocks of (us/frame on - us/frame off), with 1.96 standard errors.
- The A/A run `mc-visible-aa-storm` (`visNoop`, 230 ms) gives the per-pass noise floor. In that same A/A, gtabsec's
  whole-game-thread paired line read +0.166 +- 0.147 ms, so whole-frame differences under about 0.2 ms are noise in the
  storm. The per-pass timers are the instrument.
- GPU and render-thread costs come from `--prop gpuSections=true` (`pzopt-gpusections.out`). The rain-splash section and
  the bake's `bake.trees` section are split by phase (`.von` / `.voff`) while a `vis*` key alternates.

## Census (technique 1)

Microseconds of game thread per frame. Census runs at level 2 include the scan's own cost.

| Pass | Spin (480 fps) | Louisville (198 fps) | Storm (339-365 fps) | Forest (580 fps) |
|---|---|---|---|---|
| translucent objects (tile walk) | 266-273 | 369-381 | 276-308 | 246-250 |
| translucent floors | 130-144 | 154-166 | 91 | 300-305 |
| moving objects | 27 | 150-186 (zombies) | 28 | 1 |
| world items | 41-43 | 41-49 | 40-51 | 3.5 |
| rain splashes | 9.9 (dry) | 16.6 (dry) | 311-337 | 3.1 |
| weather (rain particles) | 31-34 | 35-43 | 44-57 | 2.5 |
| puddles | 0.1 | 0.5 | 178-195 | 0.1 |
| corpses + corpse shadows | 24 | 20 | 23-33 | 10 |
| baked-tree pass | 9 | 10-12 | 13-18 | 22 |
| fish splashes | 11.5 | 11.4 | 12-13 | 10-12 |
| animated attachments + flies | 3 | 6.5 | 3.5 | 0.2 |

What the passes emit and walk:
- **Translucent pass:** 873 / 863 / 900 / 1,809 quads a frame (spin / Louisville / storm / forest); 1.9-3.8 % wholly
  off view, 2-3.5 % partly off view.
- **Tiny quads:** at most 4.6 quads a frame are 8 px or smaller in screen pixels at maximum zoom (2.5 in Louisville, 0 in
  the forest). None are 1 px or smaller.
- **Square walk of the translucent pass:** about 1,950-2,100 listed squares a frame, of which 806-1,856 pass the stock
  on-screen test.
- **World items:** 78-107 a frame, every one a model draw (3D ground items), no quads. The items, corpses and
  corpse-shadow walks test the chunk level only. Of the squares they walk, 12-15 % lie wholly outside the view: items
  57-60 squares a frame (8.5 off view), corpses 12-13 (3.2 off view) in the storm.
- **Objects at alpha 0** in the translucent pass: 17-37 a frame (spin, storm), 78-87 (Louisville).
- **Per-frame update lists** (sampled every 64 frames): about 210-233 static updaters (IsoLightSwitch about 186) and
  49-73 processed objects (IsoStove 29-31, washers, 1-3 barbecues, about 1 fireplace); 65-90 % on screen.

GPU per frame (whole run, after the first quarter), Louisville / storm:
- translucent: 373 / 481 us
- weather (fx): 158 / 190-194 us
- puddles: 4 / 212 us
- items: 15 / 24 us
- rain splashes: 1.4 / 13-15 us

Forest: translucent 98 us, baked trees about 18 us.

## Techniques

### 2. Animate only what is visible (Sodium)

Not built: the census is a hard upper bound. In 42.23, static tile animation is driven by the render: the sprite
instance's update is empty, and the frame advances while drawing, from time. Corpse flies use one global frame counter;
water splashes and rain splashes are time-based and advance only when drawn. The only animation advances inside object
updates are in `IsoFire`, `IsoBarbecue` and `IsoFireplace` (`update()` adds `animFrameIncrease * dt` per attached
sprite). The sampled update lists hold about 1-4 such objects a frame, so a visibility gate would save under 1 us a
frame. The rest of those objects' updates (sound, burning, lights) is simulation and belongs to package `world`.

### 3. Particle culling (Sodium)

Rain particles are already one draw per screen cell (`rainTiles`). What is left in the storm:
- the weather pass: 44-57 us game thread, about 190 us GPU;
- splashes: 0.31-0.33 ms game thread, 13-15 us GPU;
- puddles: 0.18-0.19 ms game thread, 0.21 ms GPU (outside this package);
- fish splashes: 12 us.

No fire or smoke particles occur in the scenes. The splash pass's profile (`subtree.py`, 11.3 % of game-thread samples):
- `isCouldSee` -> `JNILighting.update`: 6.3 % (`updateFBORenderChunk` 4.8)
- `IsoChunk.getCutawayDataForLevel`: 2.5 %
- `SpriteRenderer.render`: 1.0 %
- `StartShader`: 0.3 %

- **`visSplashCull`** (exact). A splash whose quad, grown by 64 px, touches no pixel of the view is not drawn. The test
  runs after the stock random offsets, so the game's random stream and the square's splash state are the stock ones.
  - Check `devVisCheck`: 176,063 culled quads drawn anyway, 0 touching the view.
  - Storm: -5.84 +- 10.13 us a frame (A/A on that pass: +10.30 +- 15.60). 8.2 % of the splashes were culled (41 of 502
    a frame).
  - A cull before `isCouldSee` would also skip the lighting refresh, but it is bounded by the same 8-12 % of the pass:
    25-40 us.
  - **No gain.**
- **`visSplashBatch`** (exact). Stock emits a shader start and four GL state calls for every splash. The shader start is
  one draw entry each and splits the render thread's batch at every splash. With the key on, a splash drawn while the
  draw list still ends at the previous splash's quad (nothing drawn or set in between, same frame and player) skips
  those calls. Textures come from a per-frame-index array instead of a by-name lookup.
  - Check: 2,135,195 kept splashes whose skipped calls were made anyway in check mode; 0 added anything beyond the
    shader start.
  - Storm, run `mc-visible-t-storm-batch`: 468 of 470 splashes a frame kept their state.
  - Splash pass: -18.54 +- 10.90 us game thread (A/A on that pass: +10.30 +- 15.60).
  - Render thread: -64 us a frame (20.5 vs 32.4 us per section call, 5.4 calls a frame). GPU: about -2 us.
  - gtabsec paired whole game thread: +0.025 +- 0.107 ms (noise).
  - **Below the bar. Keep as an option.** It is the only change of this package with a clear render-thread effect.
- **`visSplashIdle`** (behaviour change). The rain-splash walk over every on-screen chunk level is skipped after 600 dry
  frames.
  - Louisville -16.85 +- 2.25 us, spin -9.76 +- 0.96 us (the pass draws nothing when dry).
  - What changes for the player: a chunk level that was loaded during the last rain and not seen since may show the tail
    of an old splash for under half a second when the rain returns.
  - **No gain.**

### 4. Rain or snow where no pixel shows it (MoreCulling)

Not built: the census is a hard upper bound. In the isometric view rain falls in front of roofs, so only the stock
precipitation mask hides it (interiors shown by the cutaway, and the building the player is in). The mask covers
424-454 squares of a 16,875-square view: 2.5-2.7 % in the storm, with precipitation drawn in 100 % of its frames. A cull
of rain cells under the mask is bounded by about 2.7 % of the weather pass: 5 us GPU and 1.5 us game thread. Only
outdoor routes were measured; a camera indoors masks more and is not measured.

### 5. Sub-pixel and tiny things by zoom (MoreCulling)

- Even at maximum zoom, no quad of any per-frame pass is 1 px or smaller, and at most 4.6 a frame are 8 px or smaller.
- Splashes are 8-13 px at maximum zoom, all the same size, so a pixel threshold removes all of them or none.
- **`visItemMinPx`** (changes the picture). It was built to learn each item's size from the quads of its first draw. With
  3D ground items (the default) every world item is a model draw with no quads, so the rule never fires.
  - The whole items pass is 41-51 us game thread and 15-24 us GPU in Louisville and the storm. Removing every item would
    stay below the bar.
  - **No gain by bound.** No picture capture was needed: nothing was removed.
- **`visSquareCull`** (exact). This is the exact sub-case "walked but wholly outside the view". The items, corpses and
  corpse-shadow walks test only the chunk level. The key skips a square whose screen point is more than 256 px left or
  right of the view, 256 px above it, or 384 px below it.
  - Check: models carry no rectangle, so each item or corpse of a skipped square is placed at its own world position and
    must be beyond a model's reach of the view. 98,645 objects checked, 0 near the view; 176,063 splash quads and 82,478
    model draws in the same run.
  - Storm: items -9.17 +- 4.91 us, corpses -4.71 +- 3.10, corpse shadows -1.56 +- 0.92: about -15 us a frame. A/A on
    the same passes: +0.47 +- 1.68, +0.48 +- 2.00, +0.66 +- 0.37.
  - **No gain.** The three passes total 62-79 us.
- World text and signs were not separated: no text pass shows in the census.

### 6. Leaves culling (MoreCulling)

- **`visTreeCull`** (changes the picture). A baked tree is left out of the chunk-texture bake when at least N of the six
  squares one and two rows toward the camera hold a tree at least as large.
  - Forest spin, N = 4, run `mc-visible-c-forest`: 16.5 baked trees a frame, 16,042 bakes in the run, and 0 trees met
    the rule.
  - The whole baked-tree pass costs 21.7 us game thread a frame (paired -0.51 +- 1.86) and about 18 us GPU
    (`bake.trees`: 9.6 on / 8.5 off, per frame of the whole run).
  - A looser rule cannot reach the bar. **No gain by bound.**
- Per-frame trees (the tree cutaway near the player): 47 a frame in the forest's translucent pass. `IsoTree.render` is
  about 31 us of game thread a frame, mostly its own visibility tests (`countObscuredSeenSquares`, `bCanSee` -> lighting
  refresh). The translucent pass's whole GPU cost there is 98 us. Not built: the bound is below the bar.

### 7. Entity-like static objects off screen

Stock tests `isOnScreen()` per moving object, and the draw preparation already runs on a worker (`charDrawPrep`). The
moving-objects pass is 27-28 us a frame on the spin and in the storm (49-52 listed, 32-34 on screen), vehicles and
players included. Louisville's 150-186 us is zombies, package `entcull`. Corpses and world items are covered by
`visSquareCull` above. Not built: the bound is below the bar.

## What changes for players, Lua mods and multiplayer

- With every key off (the default): nothing changes. The census timers are one static-final test each.
- `visSplashBatch`, `visSplashCull` and `visSquareCull`: same picture, same simulation, verified by the dual checks.
- `visSplashIdle`: the stale-splash case above.
- `visItemMinPx` and `visTreeCull`: change the picture, and in these scenes removed nothing.
- No key touches Lua or the simulation, and none adds a worker path, so multiplayer is unaffected beyond the drawing.

## Open

- The storm's splash cost is mostly the lazy per-square lighting refresh behind the stock `isCouldSee`. That is a
  lighting question (packages `world` and `cull`), not a visibility one.
- The storm's puddle pass (0.18 ms game thread, 0.21 ms GPU) is above the bar and outside this package.
- Not measured: an indoor camera for the rain mask bound; scenes with fires; the laptops (Mesa, Mac).

## Runs (all at 5120x2160, wrapped)

| Run | Build | Purpose |
|---|---|---|
| `mc-visible-c-spin-20261205-171351` | b1 | spin census, level 2, check |
| `mc-visible-c-lou-20261205-172545` | b1 | Louisville census, gpuSections |
| `mc-visible-c-storm-20261205-174041` | b1 | storm census; 700 ms aliasing found, used for counts only |
| `mc-visible-t-storm-batch-20261205-181916` | b2 | `visSplashBatch` timing |
| `mc-visible-k-storm-20261205-183544` | b2 | dual checks |
| `mc-visible-t-storm-cull-20261205-185226` | b2 | `visSplashCull` + `visSquareCull` timing |
| `mc-visible-aa-storm-20261205-190915` | b2 | A/A placebo |
| `mc-visible-c-forest-20261205-192341` | b2 | forest census, `visTreeCull` |

No run was thrown away. The 700 ms census runs' on/off timing differences are not used.

## Recommendation per key

| Key | Recommendation |
|---|---|
| `visSplashBatch` | keep as an option (exact, below the bar) |
| `visSplashCull`, `visSquareCull`, `visSplashIdle` | no gain: drop or keep off |
| `visItemMinPx`, `visTreeCull` | no gain by bound: drop or keep off |
| `devVisCensus`, `devVisCheck` | keep as dev tools |
