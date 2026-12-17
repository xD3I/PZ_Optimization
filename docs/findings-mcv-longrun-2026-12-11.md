# Minecraft-mods video pass, package longrun (2026-12-11, worktree ~/pzopt-wt/vid-longrun, offline only: no game run)

# Findings: package `longrun` (Memory Leak Fix, Packet Fixer, LazyDFU, Moonrise, ServerCore, Noisium)

**1. Result.** The census's main find is a leak in our own code: with ambient occlusion or sun shadows on, every quit to the menu strands about 280–377 MB of video memory. I fixed it in code, but it has not been seen in the game. Two boot changes are built and off by default; the other techniques are already covered, below the bar, or far from any limit. The build passes, and no game run was made.

## 2. Techniques

| Technique (mod) | Status | Offline number, scene, samples | Open |
|---|---|---|---|
| **Memory Leak Fix: our code** | Fixed, key `worldExitClean`, **default on** | Runs with the Enhancements on end with 431–574 resident kept textures. At about 0.66 MB each (computed from format and size) that is 280–377 MB per world exit. From reading the code, they stay until 8,192 entries. | The leak and the fix in game (run 1) |
| **Memory Leak Fix: the game** | Not built | `TileDepthTextureAssignmentManager` re-reads its file at every quit to menu and mod-list change, never clearing: about 5 MB a copy (estimate). Also a functional bug: the first copy wins, so assignments of mods added after boot rank behind stock. | A scan lists about 130 collections that only grow on paper; I read only some |
| **Long sessions** | Dev tool built: `devLeakCensus=N`, `harness/leaktrend.py` | Idle 1,166 s: heap after collection flat at 1,712–1,726 MB. Video memory flat from mid-run to end in the recordings. A stock max-population run filled its 3 GB heap (2,887 allocation stalls); a leak there is not shown. | No recorded travel over about 60 s (run 2) |
| **LazyDFU: system specs at boot** | Built, `bootSpecsAsync`, off | The main thread waits 437 / 442 ms for `lspci` (2 JFRs). Bench of the same queries: 407–603 ms (3 JVMs). | Boot time in game; Windows |
| **LazyDFU: tile files at boot** | Built, `bootParseAsync`, off | Recorded boots: about 230–250 ms upper bound (159 runs). Bench: 416 ms in stock order; threaded, the main thread waits 33–104 ms. Parsed content identical in 4 of 4 runs. | Real saving (run 3); boots with mods |
| **LazyDFU: rest of boot** | Not built | Main menu Lua 439 ms a run (64 runs), of it 159 ms the first SQLite connection for the server list. `PacketsCache` about 69 ms: preloading it risks a class-init deadlock. | The SQLite connection is the next candidate |
| **ServerCore: synchronous stalls in play** | Bounded, not built | 2 JFRs: no game-thread file read of 1 ms or more on the measured routes, apart from first-use XML. Pooled over 159 runs: player save 37 samples in 31 runs, hot save 64 in 35 (at most one 4.5–6 ms frame per 30 s, per mc-c2me). First animal's XML: existing key `animalPreload`, off. | Hard-disk players. The 25 Hz sampler cannot time a single stall |
| **Packet Fixer** | Audited, not built | See below | Texture units and atlas not audited |
| **Moonrise leftovers** | Bounded, not built | `chunk_tick_iteration`: 0.38 % of game-thread samples in Louisville (50 runs, 57,549 samples), 0.62 % driving (14 runs, 14,846). `collisions`: 0.13 % / 0.05 %. | `nbt_rw` compared only with the hot-save numbers. `poi_lookup`, `block_counting`, `entity_tracker`, `fluid`, `sampler` and `serverlist` got no census of their own |
| **Noisium** | Covered by findings-mc-gen | – | – |

**The leak.** The AO / sun pass keys its kept textures by the render chunk's index, which the game only counts up. Leaving a world destroys all chunk textures, so the old entries are never found again. Stale entries can also queue work for dead textures, and cached building columns and trees carry over by coordinate into the next save. The fix empties these maps at world exit and tells the render thread to delete the textures, the way changing a setting live already does. It also clears two smaller caches (`BakeMips`, `AnimParallel`).

**Hard limits (Packet Fixer).**

| Limit | Past it | Nearest seen |
|---|---|---|
| 10 MB shared save buffer (map_meta, map_zone, farming and others) | The file is opened for writing before its content is serialised, so an overflow would leave it truncated | Largest local file 4.0 MB |
| 2 MB player or vehicle record | Exception; that player or vehicle is not saved | Not measured |
| 65,535 registry ids (items + entities) | Exception | Not measured |
| 32,767 distinct item stacks per container | Count wraps | Not measured |
| 1 MB network packet, 50 MB file download | Not traced | Not measured |

Serialising before opening the file would remove the truncation risk, but `IsoMetaGrid` would need a new override.

## 3. Files and build

Everything is uncommitted, in `/home/diegov/pzopt-wt/vid-longrun`.

- **New:** `src/pzopt/pzopt/WorldExit.java`, `BootParse.java` and `LeakCensus.java`; `tests/pzopt/LongSessionTest.java`; `harness/leaktrend.py`; `scripts/leak-candidates.py`.
- **Override edits** (described in `docs/override-edits.md`): `IsoWorld.KillCell`, `MainScreenState.main`, `GameWindow.initShared`, `ScriptParser.stripComments` (a local buffer instead of a shared one).
- **Helper edits:** `ChunkAo`, `BakeMips`, `AnimParallel`, `Config`. The build regenerated `pzopt_optimizations_classes.lua`.
- **Last build:** audit 10,010 methods compared, 0 mismatches. Only the two baseline tests fail (`GcChoiceTest`, `ActionEvalSettleTest`); `LongSessionTest` passes. It checks that the Java-side maps empty and the delete signal is raised, not that the GL textures are freed.
- **Bench limits:** game JRE (Zulu 25.0.1), low priority on 4 logical CPUs, 42.21's media files, no mods. The main thread's parallel work was a stand-in (parsing the item scripts), and how much the second thread slows it was not measured.
- **Merging:** no other vid worktree edits these override or helper classes (`Config.java` not checked). The main checkout has uncommitted changes in `MainScreenState.java`, `Config.java` and `docs/override-edits.md`.

## 4. Runs

`/home/diegov/pzopt-wt/vid-shared/runs/longrun.md`. Rebuild against the real RC3 jar first: the pass's compile jar stamps another revision, and such a build switches itself off.

1. **The leak:** two hands-on play runs, because no rig quits to the menu. The maintainer quits and continues twice; play mode has no god mode.
2. **Long drive:** one run, 300 s route.
3. **Boot:** two runs, about 50 s each.

## 5. Decisions for the maintainer

1. **Keep `worldExitClean` on by default?** I set it so because it fixes a plain bug of ours; `false` restores the old behaviour. I recommend shipping it once run 1 shows the memory coming back.
2. **The boot keys:** turn on `bootSpecsAsync` if run 3 confirms it (about 0.4 s on Linux). `bootParseAsync` gains less and adds a thread to the boot, so only if run 3 shows a clear saving.
3. **Report the tile-depth reload bug to the game's developers?** It affects players who change mods without restarting.
