# Plan: the 21 Minecraft mods of the "More minecraft optimization mods explained" video (2026-12-11)

Maintainer's request, 2026-12-11: check the mods linked in the description of https://youtu.be/67unIaJpW4A, research the
techniques they use, then have a few agents build and profile them, with no game runs for now (another session is measuring
Monster Hunter World on the desktop).

Base: master `edfde4f5` (Build 42.23.0-RC3). Worktrees `~/pzopt-wt/vid-<package>`, shared files `~/pzopt-wt/vid-shared/`
(`brief.md`, `packages/`, `notes/`, `runs/` = the run commands prepared for later, `mods/` = the mods' sources for reading).
Nothing is committed and no default changes until the maintainer decides. The first Minecraft pass
(`plan-minecraft-mod-techniques-2026-12-05.md`) covered ten other mods; none of these 21 was in it.

## The mods and what they do

| Mod | Technique | Analogue in Project Zomboid | Package |
|---|---|---|---|
| Nvidium | NVIDIA mesh shaders; last frame's visible sections drawn first, then each section's box rasterized against that depth (representative fragment test) to find newly visible ones | visibility feedback: do not bake, composite or prepare what no pixel shows | gpu |
| VulkanMod | a Vulkan renderer: transfer queue for uploads, early-Z terrain, indirect draws | texture uploads off the render thread; the rest exists (`compositeCull=mdisc`, `compositeMdi`) | gpu |
| GPUBooster | direct state access, VAO / binding caches, buffer pools, depth renderbuffers, text batching, faster maths and random numbers | redundant GL calls, never-sampled depth textures; random numbers | gpu, client |
| Embeddium | fork of Sodium 0.5.8 | covered by the first pass | gpu |
| Enhanced Block Entities, Better Block Entities | animated objects (chests, signs, beds) drawn as part of the static terrain mesh except while they animate | objects drawn per frame that look the same for seconds: parked vehicles, 3D ground items, doors | bake |
| ScalableLux | Starlight: incremental, coalesced, parallel light updates; readers see a snapshot | a light change re-bakes a whole chunk texture today: re-bake only the changed squares | bake |
| BadOptimizations | lightmap and sky colour recomputed only when an input changed; debug work skipped | per-frame climate / sky / shader-uniform work; debug option reads | bake |
| GPUShift | over the frame budget: skip some distant entities, cap new cosmetic particles | a quality governor | budget |
| ServerCore | a controller steps view / simulation distance and mob caps by the tick time; activation range; no synchronous chunk loads | the governor; animals / vehicles away from the player; disk stalls on the game thread | budget, longrun |
| Particle Core | particles culled, light cached, collisions skipped in open air, spawn reduction | fire, smoke, blood (fire was never profiled here) | budget |
| Async | entities ticked in parallel in spatial groups, with a measured cost model | zombies already (`FrameBatch`); check what is left | budget |
| Entity View Distance | per-type draw distance | bounded by the first pass at under 5 tiny quads a frame | budget |
| Ixeris | window events polled off the render thread, in batches, with GLFW queries cached; an 8 kHz mouse costs vanilla Minecraft 151 -> 12 fps on Windows | one native-to-Java call per mouse event on our render thread | client |
| StutterFix | fewer and lower-priority workers, no `Thread.yield` in the loop | thread priorities and polling loops | client |
| OptiFine | smooth fps, spread chunk loading, more chunk updates while standing, fast maths | mostly exists; work in idle frames | client |
| Memory Leak Fix | objects that outlive their world | leak audit of the game and of our own caches | longrun |
| Packet Fixer | raised protocol and buffer limits | fixed limits that large mod lists overflow | longrun |
| LazyDFU | initialise only when needed | what the boot still does too early | longrun |
| Moonrise | the Paper server's chunk system, entity lookup, collisions, block counting | mostly bounded by the first pass (Lithium, C2ME) | longrun |
| Noisium | world generation writes block storage directly | bounded by the first pass (package gen) | longrun |

## Method without runs

Census from recorded profiles (765 files from 28 November to 10 December: async-profiler JFRs, folded stacks, GPU sections),
build behind a key (default off), JVM micro-benchmark and equality test against the real game classes, and the exact run
commands prepared for later. GPU cost, picture and fps stay open until runs are allowed.

Before any run: the game folder is on Steam's `legacy41` branch since 2026-12-10 14:47, so it must go back to `pre-release`;
and that branch now holds a newer revision than RC3 (`07fd1381b1`, seen on the flip on 2026-12-11), which changes 4 of the 500
stock classes behind our overrides (LuaJavaInvoker, MultiLuaJavaInvoker, MethodCaller, MainScreenState): master needs a port.

## Outcome (2026-12-11, offline only)

All five packages reported: `findings-mcv-{gpu,bake,budget,client,longrun}-2026-12-11.md`. Nothing has run in the game, nothing is
committed, and the five worktrees are not merged. Every build passes the audit with 0 mismatches.

Built: `exactFramebuffers`, `emptyLevelSkip` (gpu); `floorDecalsDry`, dev `devBakeSig` (bake); `fireLampShare`, `fireIgniteGuard`,
`governor` / `governorFps`, harness flag `burn=N` (budget); `focusEvents` (client); `worldExitClean` (the only one on by default),
`bootSpecsAsync`, `bootParseAsync`, dev `devLeakCensus` (longrun).

Two bugs in our released code, both confirmed by reading the source, neither reproduced: the ambient occlusion / sun shadow textures
kept for a world are not freed when it is quit (fix `worldExitClean`), and with `entityUpdateParallel` a calm zombie on a burning
square catches fire on a worker thread (fix `fireIgniteGuard`).

Before any run: game back to `pre-release`, port master to `07fd1381b1`, rebuild each worktree against the real jar (the offline
builds carry RC2's revision and would switch themselves off).
