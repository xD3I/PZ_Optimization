# Plan: the techniques of ten Minecraft performance mods, applied to what still limits us (2026-12-05)

Maintainer's request, 2026-12-05: read Voxy, MoreCulling, FerriteCore, EntityCulling, C2ME, Lithium, Iris and Sodium, find
what they share with the bottlenecks the game still has with the mod installed, then build and profile every technique.
Nothing is dropped before it has a measurement. The same day they added Fast Noise (zfastnoise) and C2ME OpenCL (c2me-ocl).

Base: master `4a32f003` (Build 42.23.0-RC2, revision `a394c913e1`). Work lives in `~/pzopt-wt/mc-<package>` (branch
`mc-<package>`), shared notes in `~/pzopt-wt/mc-shared/`. Nothing is committed, pushed or released, and no default changes,
until the maintainer decides.

## 1. What still limits the game (desktop, 5120x2160, uncapped, Enhancements off)

From `docs/findings-gtw-base-2026-12-04.md` and `docs/findings-gtw-integ-2026-12-04.md` (wrapped runs):

| Scene | fps | Wall | What the wall is made of |
|---|---|---|---|
| Louisville horde | 166 (212 with the off-screen tier) | game thread 96-97 %, GPU 41-44 % | draw-list building 42.5 % (per-frame tile walk 17.5, characters 11.8, bakes 4.4, cutaway / occlusion checks 3.1), zombie simulation 25 %, world and object updates 11.6 % (animals 6.8), player 6 %, Lua 3.8 %, chunk hand-off 3.5 %. Nothing indivisible above 4.5 %: the frame is flat |
| Rosewood spin | 417 | GPU 88-95 %, game thread 87-94 % | chunk composite (`gl_FragDepth` defeats early Z, every level drawn bottom to top), bakes; draw-list building is 58.6 % of the game thread |
| Town drive 120 km/h | 590 | GPU 91-96 % | composite + bakes of arriving chunks; the sprite path is bound by draw count (1.1-1.8 quads a draw) |
| Frame tails (120 lock work, October) | | game step | chunk hand-off (recalc, vehicle stories, randomized buildings, erosion, pathfinder add), first sight of a horde, G1 young pauses of 3-6 ms at 73 MB/s of allocation, frames with 20 or more bakes |
| Laptops (flip, Mac) | 40-56 | CPU saturated (Mac 87-90 %) | worker CPU itself; the December keys gave nothing there |
| Max zoom | | GPU + memory | every chunk level texture at full resolution; `farLod` measured +4.6 % and -2.3 GB but is off and unmerged |

## 2. The mods, technique by technique

Status: **done** = shipped in the mod already; **built, off** = exists behind a key or in a worktree; **new** = not built.

### Sodium (terrain renderer)

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Region arenas + multi-draw indirect | chunk-texture composite as one multi-draw (`compositeMdi`), chunk textures in arrays so a region is one draw | built, off (NVIDIA -0.33 ms GPU, AMD open) | draws |
| Compact vertex format | bytes per vertex of the sprite stream and the composite; quantized positions, packed colour | new (vertex pull was not built: draw-count bound) | draws |
| Fewer state changes, sorted batches | census of why the per-frame sprite path breaks a batch every 1.1-1.8 quads; batching where order does not matter | new | draws |
| No-error GL context | `GLFW_CONTEXT_NO_ERROR` behind a key | new | draws |
| Graph occlusion culling of sections | skip a chunk-level texture that higher levels or nearer chunks cover completely; opaque pass front to back with a real depth test | new (the GPU cull agent found only 0.05 ms of CPU cull, and named composite overdraw as the lead) | cull |
| Block face culling per region | sprites that can never be seen in a bake | new | cull |
| Fog occlusion | chunk textures that are entirely black (never seen, night) or entirely fogged are not composited or baked | new | cull |
| Animate only visible textures | animated sprites, fires, water and tile animations advanced only when on screen | new | visible |
| Particle and entity frustum culling | particles, world items, corpses, text outside the view or under a pixel at the current zoom | partly done (rain tiles, off-screen zombies) | visible |
| Chunk meshing on workers by distance, deferred updates | `BakeScheduler`, bake budget, zoom plan | done | |
| Translucency sorting on workers | `tileRecordParallel` | done (default on since today) | |
| Persistent mapped uploads, render-ahead limit | `persistentVbo`, `frameQueue` | done | |

### Iris (shader pipeline)

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Batched entity rendering | `hordeBatch` | done | |
| Shadow-pass culling (light frustum, distance) | casters outside the sun / torch frustum in `sunShadows`, `CapsuleShadow`, torch shadows | to verify | draws |
| Shader pack program cache | `glProgramBinary` disk cache and `KHR_parallel_shader_compile` for our ~hundreds of program variants (boot time, first-use hitches) | new | draws |
| Uniform and state elision | redundant GL calls per frame (census), per-frame uniforms in one block | `uniformCache` measured off; census new | draws |

### Voxy (far level of detail)

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Lower-detail far geometry | `farLod` (half-resolution chunk textures from zoom 2.0) | built, off, on 42.22: port + re-measure | lod |
| LoDs built as you explore, kept on disk | a persistent impostor of every baked chunk (quarter resolution, per save); drawn where the chunk is not loaded or not baked yet: streaming holes while driving, the screen edge at max zoom | new | lod |
| Hierarchical LoD | 2x2 / 4x4 chunk impostors merged into one quad at far zoom (draw count, overdraw) | new | lod |
| GPU-driven draws (MDI, HiZ) | composite through `compositeMdi`; HiZ culling had no CPU cost to remove | built, off / dead end, re-checked with LoD | lod |

### MoreCulling

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Per-model transparency bit, cached at load | per-sprite opacity class and coverage mask from the texture alpha, computed on a worker, cached on disk | new | cull |
| Aggressive face culling against non-full shapes | bake-time culling of a sprite fully covered by later opaque sprites | new | cull |
| Leaves culling | trees hidden behind other crowns in a forest bake; per-frame trees under the cutaway | new | visible |
| Item frame, sign text, painting, map culling | world items, small decals, world text under a pixel or hidden | new | visible |
| Rain / snow culling | rain cells that no pixel can show (roofed view, indoor camera) | partly done (`rainTiles`, mask idle skip) | visible |

### EntityCulling

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Async ray-cast visibility of entities | zombies that are on screen but not seen (alpha 0 behind buildings): today they are FULL tier and go through draw preparation | new (the Louisville preset uses `see_all`, so no bench shows it) | entcull |
| Tick culling of unseen entities | cosmetic work (pose, skinning, model slots, shadows, outlines) skipped for unseen characters, simulation untouched | new | entcull |
| Block-entity culling | objects, corpses and vehicles in rooms or behind walls the player cannot see | new | entcull |

### C2ME

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Chunk stages on all cores with neighbour locks | the game-thread hand-off of an arriving chunk (recalc, stories, erosion, pathfinder) split into worker stages | partly (`handoffRecalcFast`, hand-off scheduler); parallel stages new | c2me |
| Priority by distance and direction | hand-off and bake order by the direction of travel | new | c2me |
| Parallel serialization | save / hot-save compression off the game thread | mostly done (stock queues cell saves since 42.21) | c2me |
| No-tick view distance | chunks kept for drawing only | see lod | lod |
| Native / SIMD math | Vector API for bone and skinning math on the workers (laptops are CPU-saturated) | new | entity |

### Lithium

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Sleeping block entities | `IsoCell.processIsoObject` and the other per-frame object lists: objects whose update is a no-op sleep until woken | new | world |
| Change notifications instead of polling | electricity / generator / light-switch / container polls | partly (`lightSwitchCheckFrames`) | world |
| Block tracking per section | per-chunk "has any" counters that let area scans return at once | new | world |
| Random tick and precipitation early-outs | erosion, regions, weather systems that roll a chance after the expensive part | partly (`rainSplashesFast`) | world |
| Profiler lookups skipped when off | 143 `GameProfiler` areas wrap hot paths | new | world |
| AI memory-change tracking | action-state transitions re-evaluated only when a variable they read changed | new (`actionEvalParallel` evaluates all, on workers) | entity |
| Collision and nearby-entity retrieval by type | separation, `getNearby` scans | partly (`edgeTestFast`) | entity |
| Faster ray casts | `LosUtil.lineClear` with a per-chunk blocker summary and direct square access | partly (animal snapshot, player LOS) | entity |
| Inlined chunk / block access | `getGridSquare` and neighbour access paths | partly (`lookupMemo`, `mapCellFast`) | entity |
| Math tables, inlining | trig and vector math hot in the zombie update | new | entity |
| Equipment change tracking | per-frame "did it change" checks on characters | partly (`bodyModelCache`) | entity |
| Allocation removal (enum `values()`, streams, lambdas, boxing) | 390 `values()` and 100 `stream()` sites in game code; allocation is 73 MB/s | partly (96 -> 73 MB/s in October) | alloc |
| fastutil collections | boxed-key maps on hot lookups | partly | alloc |

### FerriteCore (memory)

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Shared property maps and neighbour tables | `PropertyContainer` per square / object, per-square lists | new | ferrite |
| Deduplicated predicates, models, quads | identical per-object data (sprite lists, masks, visuals) | new | ferrite |
| String instance reduction | names and types read from saves and scripts | new | ferrite |
| Shape cache deduplication | texture alpha masks, collision data | new | ferrite |
| Half-loaded chunk data dropped | buffers kept after a chunk is loaded | new | ferrite |

### Fast Noise and C2ME OpenCL (procedural generation)

Build 42 has its own generator (`zombie.iso.worldgen`, 68 classes: generated ground, blending with the authored map,
attachments, veins, roads, zombie Voronoi) and other noise users (erosion, fog, climate, population). Whether it costs
anything in our scenes is the package's first measurement.

| Technique | Our analogue | Status | Package |
|---|---|---|---|
| Assumption-based fill instead of the generic path (Fast Noise) | generation, blending and attachment stages writing squares directly, counters once per chunk, tile lookups cached | new (`WorldGenUtils` is overridden, `pzopt.ZombieNoise` exists) | gen |
| Precalculated data, cached block-state information (Fast Noise) | per-seed / per-cell tables, per-chunk results reused across stages | new | gen |
| Fewer allocations, no palette resizing (Fast Noise) | per-chunk scratch, packed coordinates, presized containers | new | gen |
| Faster noise kernels | batched, bit-identical simplex / Perlin / Voronoi; Vector API as an option | new | gen |
| Data-parallel stages on the GPU (C2ME OpenCL) | the largest generation stage as a compute kernel, with its precision and read-back measured | new | gen |
| The same beyond generation | other data-parallel CPU loops that run while the GPU idles in the horde (pose math, fog masks, erosion fields, separation) | new | gen |

## 3. Packages

One agent and one worktree per package. Every package starts with a census that sizes each of its techniques in our scenes,
then builds each technique behind a new key (default off), then measures it. A technique may only be marked "no" with a
number: the measured gain of the built key, or, where it cannot be built, the measured upper bound and the reason.

| Package | Mods | Target | Scenes |
|---|---|---|---|
| `cull` | MoreCulling, Sodium | GPU: composite overdraw; game thread: bake size | spin, town drive, Louisville, night |
| `visible` | Sodium, MoreCulling | game thread: per-frame tile walk, objects, particles, text | spin, Louisville, storm, forest drive |
| `entcull` | EntityCulling | game thread: characters draw 11.8 % + zombie pose work; GPU: models | a horde with sight on (no `see_all`) |
| `lod` | Voxy, C2ME | GPU and VRAM at wide zoom; holes while driving | zoom cycle, max-zoom spin, drive 120 |
| `draws` | Sodium, Iris | GPU / render thread: draw count, state changes, context, shader programs | spin, town drive, boot |
| `world` | Lithium | game thread: world and object updates 11.6 % | Louisville, town, storm |
| `entity` | Lithium, C2ME | game thread + workers: zombie simulation 25 %, ray casts, square access, bone math | Louisville, flip / Mac later |
| `alloc` | Lithium | frame tails: allocation rate, young pauses | Louisville, town drive |
| `ferrite` | FerriteCore | RAM, chunk-load churn, GC survivors | Louisville, long drive |
| `c2me` | C2ME | frame tails: chunk hand-off bursts | town drive, drive 120 |
| `gen` | Fast Noise, C2ME OpenCL | generation and noise when a chunk arrives; CPU work moved to an idle GPU | drive into never-visited terrain, town drive, Louisville |

## 4. Method

- Runs go through each worktree's `harness/queue.sh`, one at a time, inside the headless 5120x2160 gamescope of the
  December pass (comparable with its numbers, invisible on the maintainer's screen), in the player configuration
  (uncapped, Enhancements off, tiered zombie updates, G1).
- Game-thread techniques: within-run alternation (`pzopt.GtAb`), paired differences, an A/A placebo in the same scene,
  whole runs last. GPU techniques: `gpuSections` with in-run alternation. Memory: heap class histograms and JFR allocation
  samples at fixed route points. Tails: `frame-causes.py` over at least three runs a side.
- An exact change carries a dual-evaluation check that reads 0 differences; a change of the picture carries captured
  frames of both arms; a behaviour change stays an option and is checked with the brawl / horde-shoot rigs.
- The bar: 0.2 ms of game-thread time, 0.1 ms of GPU time or 50 MB in the scene the technique targets, or a measured
  tail gain over three runs a side. Below it the key is recorded as "no gain" with its number and stays off.
- Each package ends with build + audit + tests green and a findings document `docs/findings-mc-<package>-2026-12-05.md`.
  The coordinator merges every key that is exact or approved into `~/pzopt-wt/mc-integ`, re-runs the checks and the
  three scenes there, and lists the default candidates for the maintainer.

## Outcome (2026-12-06)

All eleven packages and the integration ran. The per-technique verdicts are in each worktree's
`docs/findings-mc-<package>-2026-12-05.md` (`~/pzopt-wt/mc-<package>`), the merged tree and the combined measurements in
`~/pzopt-wt/mc-integ/docs/findings-mc-integ-2026-12-05.md`. Nothing is committed and no default changed.
