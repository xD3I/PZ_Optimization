# Minecraft-mods video pass, package gpu (2026-12-11, worktree ~/pzopt-wt/vid-gpu, offline only: no game run)

# Package gpu (Nvidium, VulkanMod, GPUBooster, Embeddium): findings

## Result

Most of these mods' techniques are already in our build or bounded under the bar. The census turned up two pieces of wasted video memory, and I built a key for each: `exactFramebuffers` and `emptyLevelSkip`, both off by default. By arithmetic at 5120x2160 the first saves about 360 MB and the second at most 120-380 MB depending on the scene. Neither has run in a game, so VRAM, GPU time and the picture are all open.

## Techniques

Census data comes from earlier runs: Build 42.23, December 5-6, desktop, 5120x2160.

| Technique (mod) | Status | Offline number, scene, samples | Open |
|---|---|---|---|
| Buffers no larger than needed (GPUBooster audit) | **Built: `exactFramebuffers`** | The game rounds screen-sized buffers up to powers of two, so 5120x2160 becomes 8192x4096 (confirmed in run logs). Arithmetic: 179 MB wasted per buffer with depth. World + UI = 358 MB, rain mask pair = another 358 MB. World + UI at 4K 136 MB, 1440p 75 MB, 2880x1800 51 MB, 1080p 34 MB | Resident VRAM; GPU time of smaller clears; picture |
| No section, no memory (Nvidium) | **Built: `emptyLevelSkip`** | One run per scene: 25 of ~358 on-screen chunk textures are empty in the Rosewood spin, 25 of ~352 in the town drive, 51 of ~386 in Louisville, at 7.3 MB each. Upper bound 117-183 MB (spin, town), 308-381 MB (Louisville). Composite GPU at most 31 us (spin, town), 69 us (Louisville) | How many of those it catches: it skips only levels with no objects at all, not levels hidden by a cutaway |
| Skip bakes of hidden levels (Nvidium) | Bounded, not built | December census, Louisville: at most 0.13 ms game thread and 42 us GPU even if every such bake were free | None |
| Skip drawing zombies behind buildings (Nvidium) | Could not bound | Stored data does not say what share of the ~117 models drawn per frame in Louisville is hidden | That share |
| Uploads off the render thread (VulkanMod) | Bounded, not built | Loads: 0.02 / 0.05 / 0.04 s waiting on file tasks (3 runs). Play: 58 ms of upload in a 36 s drive, the only uploads over 1 ms at world start | None |
| Bind / vertex-format caches (GPUBooster) | Bounded, not built | Louisville, 25 s, 4,003 frames, 8,409 render-thread samples at 1 ms: every bind together 0.087 ms per frame, needed ones included; redundant ones at most 0.025 ms | None |
| Direct state access (GPUBooster) | Already have (`glDsa`, off) | Measured earlier on the flip: no change | None |
| Pooled GL names (GPUBooster) | Already have (`glNoSync`, off) | `glGenTextures` is 24 us per frame (Louisville); the pool was measured twice with no fps or tail effect | None |
| Depth renderbuffers (GPUBooster) | Bounded, not built | Only the two outline blur buffers have unused depth: 44 MB in exact size at 5120x2160 | None |
| UI text batching (GPUBooster) | Bounded, not built | Inventory profile: the UI cost is Lua on the game thread; the render thread did not change | None |
| Early-Z, frames in flight, indirect draws (VulkanMod); bindless arena (Nvidium) | Already have | mdisc composite, `frameQueue`, `compositeMdi` | None |
| Compute sprite animation (VulkanMod) | Not needed | Tile animation is under 1 us per frame | None |
| Embeddium | Nothing new | A Sodium fork; a look at its source tree showed nothing beyond the December Sodium list | None |

## The two keys

**`exactFramebuffers`**
- It covers the world buffer, the offscreen UI, the rain masks and the save-thumbnail copy.
- **Picture:** computed over the usual screen sizes, the worst sampling error is 0.00012 of a texel, against a limit of 0.00195, so a 1:1 screen should come out identical.
- **Outlines are left out on purpose.** Their blur shader divides by the unrounded size, so exact buffers would have made every outline thinner.
- **Supersampling:** with `dynResMaxPct` above 100, the world buffer stays rounded.

**`emptyLevelSkip`**
- The game adds object-less "air" squares above chunks that have a taller neighbour, and each such pair of levels gets a texture the bake leaves blank. The key sends those pairs down the game's own path for fully hidden levels.
- It never touches ground levels, and asks again whenever the game marks the pair as changed.
- The check costs 127 ns per pair (JVM micro-benchmark, system JDK 26, best of 400 rounds).
- Reading the code turned up two ways an object or blood splat could have stayed invisible; both are fixed.
- The dev key `devEmptyLevelCheck` bakes the empty levels anyway and counts anything they draw.
- **Textures are pooled and never destroyed**, so it lowers the peak rather than freeing memory mid-session.

## Files and build

All in `/home/diegov/pzopt-wt/vid-gpu`, uncommitted:
- **New:** `src/pzopt/pzopt/ExactFbo.java` and `EmptyLevels.java`, with `tests/pzopt/ExactFboTest.java` and `EmptyLevelsTest.java`.
- **Edited overrides:** `FBORenderCell`, `IsoChunk`, `ImageData`, `TextureID`, `MultiTextureFBO2`, `UIManager`, `WeatherFxMask`, `SavefileThumbnail`.
- **Edited pzopt classes:** `Config`, `BloodDecals`, `Lod`.
- **Docs:** `docs/override-edits.md`. The build also regenerated `pzopt_optimizations_classes.lua`.

Last build: audit 10,008 methods compared, 0 mismatches. Only the two known failures remain (`GcChoiceTest`, `ActionEvalSettleTest`), and both new tests pass.

**Rebuild before any run.** The wrapper's compile-only jar stamps builds with revision `a394c913e1` (RC2's), so on a real RC3 or later install this build would treat itself as a mismatch and run stock. The same applies to the other packages' builds.

## Run commands

`/home/diegov/pzopt-wt/vid-shared/runs/gpu.md`:
1. **Correctness, 2 runs:** the empty-level check, and a storm screenshot with both keys on.
2. **Gain, 9 runs:** spin, town and Louisville, each with off / exact / empty.
3. **Integrated GPU, 2 runs:** the flip, `exactFramebuffers` off and on.

## Decisions for the maintainer

1. **Run set 1 when the desktop is free?** It decides whether either key is correct; set 2 is only worth running after it passes.
2. **If `exactFramebuffers` passes, should it become the default?** It should look the same, and it helps most at 4K and above or on cards short of memory.
3. **Should `emptyLevelSkip` stay in if set 2 shows under 50 MB?** I would drop it then, since it adds another state to the chunk-bake path.
