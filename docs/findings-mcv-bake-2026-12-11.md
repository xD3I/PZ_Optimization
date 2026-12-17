# Minecraft-mods video pass, package bake (2026-12-11, worktree ~/pzopt-wt/vid-bake, offline only: no game run)

## 1. Result

With default options, none of the five techniques reaches 0.2 ms on the game thread. Removing every lighting re-bake would save at most 0.12 ms, or 0.17 ms with a moving torch. The exception is the maintainer's pixelLight configuration, where lighting re-bakes cost 0.4–0.9 ms game thread plus 0.4–1.0 ms render thread per frame. The share of those that redraw an identical picture is unknown until a run.

I built two keys, both default off. `floorDecalsDry` bakes floor decals while no puddles are drawn. `devBakeSig` is the dirty-square / unchanged-bake counter the package asked for. Neither has run in the game.

## 2. Techniques

All numbers come from finished runs: pacing and bake logs over 25 s routes, or 1 ms CPU samples. The mods' source was not read. GT = game thread, RT = render thread.

| Technique (mod) | Status | Offline number (scene, samples) | Open |
|---|---|---|---|
| Objects drawn per frame that look static (EBE / BBE) | **built `floorDecalsDry`** | The per-frame translucent pass mostly draws 205–410 tiles in town (27–65 late in the drive). Part of them are floor decals held back only to avoid puddle z-fighting: manholes and road markings 39–221, litter 10–55, glass 1–22 (`mci-spin-E-2`, `mci-town-E-2`). These are tileset counts; not every tile in a set lies flat. The puddle pass drew nothing in the dry spin (`puddle cache: frames=0`). Nearest measured cost, from 2026-10-05: about 200 extra tiles in rain, 377 → 352 fps on the spin, i.e. 0.19 ms over four noisy pairs. | Real gain; picture check |
| Parked vehicles as images (EBE) | bounded, not built | Drawing all vehicles: GT 21–25 us, RT 24–36 us. Vehicle updates are 58–143 us, but that is simulation (Louisville 23,270 samples, spin 13,269). | none |
| World items, corpses, doors, curtains, windows (EBE) | bounded, not built | GT: items 35–51 us, doors 18–34, curtains 5–9, corpses 4–11, windows 2–3 | none |
| Partial re-bake of dirty squares (ScalableLux) | **counter built (`devBakeSig`)**; re-bake itself bounded, not built for default options | Table below | Changed area per bake; no-op share under pixelLight |
| Lighting engine called only for changed chunks (ScalableLux) | already have | Chunk reads are gated by the engine's chunk-dirty flag (`lightInfoChunkGate`, `lightInfoOncePerFrame`). What remains: light reads 60–112 us, `LightingJNI.update` 123 us. | none |
| No recomputation when inputs are unchanged (BadOptimizations) | bounded, not built | Over 20 us: weather mask 52–101, UI update 53–64, UI render 42–43, moodles 14–23. Under: climate 8–10, clock 3, render settings 2, option getters 1. | none |
| Debug work while debug is off (BadOptimizations) | bounded, not built | At most about 75 us in total: option getters 15–17, profiler 11–39, string building 10–20, log 1–4 | none |
| Toast / entity-flag micro caches (BadOptimizations) | not built | Not looked for separately; no such branch stood out in the profiles | none |

**Lighting-only re-bakes per frame**

| Run | Bakes | GT us | RT us |
|---|---|---|---|
| spin `mci-spin-E-2` | 0.83 | 65 | 33 |
| town drive `mci-town-E-2` | 0.54 | 41 | 19 |
| Louisville `lou-ours-mh` | 1.31 | 110 | 28 |
| storm `mci-chk-storm` | 1.53 | 118 | 56 |
| moving torch `greedy-torch1` (November build) | 1.93 | 174 | 40 |
| **maintainer's options, storm `rc3-storm2`** | 6.93 | **883** | **960** |
| **maintainer's options, drive `rc3-drive2`** | 3.55 | **405** | **432** |

In the slowest 1 % of frames they are only 0.15–0.36 ms of 8–19 ms under default options, so removing them would not fix the spikes.

**Why the pixelLight case stands out.** Under pixelLight the texture is baked unlit, so lighting re-bakes come from squares changing visibility. The existing filter `pplVisRebakeFilter` skips most of them (200 → 221 fps in October), but it left whole chunks at their old brightness. I did not guess a corrected filter. `devBakeSig` groups lighting re-bakes by visibility transition and reports how many drew the same entries, which shows the transitions that look safe to skip.

**Partial re-bake design, if the counter supports it.**
- Scissor to the union of the dirty squares' sprite boxes and draw only entries touching it.
- Exclude textures with baked trees, AO or sun shadows at first; their content crosses square and chunk borders.
- A simpler variant drops a finished bake whose entries equal the previous one's. It saves RT and GPU time only, and must also drop that bake's AO job or the AO darkens twice.

**Limits of the counter.**
- It cannot see inside custom drawers (item models, the AO job); it reports how many there were.
- It rounds shader uniforms to 1/1000.
- When two bakes have different entry counts, everything after the first difference counts as changed.

## 3. Files and build

All in `/home/diegov/pzopt-wt/vid-bake`, uncommitted:
- `/home/diegov/pzopt-wt/vid-bake/src/pzopt/pzopt/BakeSig.java` (new)
- `/home/diegov/pzopt-wt/vid-bake/src/pzopt/pzopt/FloorDecals.java`, `Config.java` (two keys) and `GtAb.java` (one line) in the same folder
- `/home/diegov/pzopt-wt/vid-bake/src/overrides/zombie/iso/fboRenderChunk/FBORenderCell.java`
- `/home/diegov/pzopt-wt/vid-bake/src/overrides/zombie/iso/LightingJNI.java` (counter hooks only)
- `/home/diegov/pzopt-wt/vid-bake/src/lua/client/pzopt/pzopt_optimizations_classes.lua` (changed, not edited by hand; presumably regenerated by the build)
- `/home/diegov/pzopt-wt/vid-bake/tests/pzopt/BakeSigTest.java` (new)
- `/home/diegov/pzopt-wt/vid-bake/harness/bake/bakecensus.py` and `collapsed.py` (new)
- `/home/diegov/pzopt-wt/vid-bake/docs/override-edits.md`

Last build (17:03): exit 0, audit 10,011 compared, 0 mismatches. Tests: `BakeSigTest` passes; only the two baseline failures (`GcChoiceTest`, `ActionEvalSettleTest`). `BakeSigTest` covers the comparison logic and the dry/wet bookkeeping, not the hooks in the game. There is no JVM micro-benchmark; `floorDecalsDry`'s cost is draw calls, which need a run.

## 4. Runs

`/home/diegov/pzopt-wt/vid-shared/runs/bake.md`: three 25 s spin runs, none started.
1. `floorDecalsDry` alternating every 4 s within one run: the frame-time gain.
2. `devBakeSig` with pixelLight: what share of re-bakes draws nothing new, and from which visibility changes.
3. `devBakeSig` with default options: dirty squares and changed area, the bound on a partial re-bake.

Notes: `/home/diegov/pzopt-wt/vid-shared/notes/bake.md`.

## 5. Decisions for the maintainer

1. **Should `floorDecalsDry` become a default?** Not before run 1 shows a gain and the pictures match. Baked decals in dry weather are how the mod drew them before 2026-10-05. The risk is the moment rain starts: until a texture re-bakes, its decals sit under new puddles.
2. **Is pixelLight re-bake work worth continuing?** Run 2 decides. A high identical share justifies a corrected visibility filter or dropping identical bakes. A low one closes the item.
3. **Close the other techniques?** I recommend yes.
