# FerriteCore's techniques on Project Zomboid: what stays alive (mc-ferrite, 2026-12-05)

Package `ferrite` of the Minecraft-mod techniques pass. Worktree `~/pzopt-wt/mc-ferrite`, branch `mc-ferrite` from master
`4a32f003`, game 42.23.0-RC2. Every run in the headless 5120x2160 gamescope, the pass's standard configuration (uncapped,
Enhancements off, tiered zombie updates, G1). Nothing committed; every key off by default.

## Result

The Louisville horde holds 1.77 GB of live heap after a full GC at the route end (0.70 GB at the menu). 355 MB of it is
animation clip keyframes: 3.1 M `Keyframe`, each with its own position, rotation and scale objects, most of them repeats.
`ferriteKeyframeShare` shares the bit-identical vectors and quaternions within each file: -116.5 MB live heap, exact, for
0.30 s of main-thread time on a boot that re-imports the clips. `ferriteSlotKeys` shares the lower-cased animation variable
keys: -22 MB. Both: -134 MB at route end (-7.6 %). Zero-code variants: compact object headers (bundled Zulu 25) -145 MB
(-8.2 %), G1 string deduplication -50 MB. Frame time unchanged in the timed pairs. Everything else the census found is
below the 50 MB bar by its own upper bound.

## Census

`pzopt.HeapCensus` (`devHeapCensus=<preworld,worldready,routestart,routeend|all>`, `devHeapDump=<point>=<path>`) writes
pools before / after a full GC, RSS, world counts, PropertyContainer sharing, the class histogram, and a per-field census of
IsoGridSquare / IsoObject / IsoSprite. `tools/HeapOwners.java` reads a heap dump in a streaming pass (41 M objects in 9 s at
-Xmx5g, as a queue job): bytes by owning class and field, identical-content instances per owner field, strings, list
slack. `harness/heapcmp.py <runA> <runB>` compares two runs' census point by point. Note: `preworld` comes before every
clip is loaded; compare clip memory at `worldready` or later.

Louisville, route end (keys off, 41.0 M objects, 1,757 MB):

| holder | MB | repeats |
|---|---|---|
| animation clip keyframes (Keyframe + Quaternion + 2 Vector3f) | 355.0 | Vector3f: 665 k distinct of 6.8 M |
| per-character animation state | ~230 | mutable |
| Lua tables | 74.5 | |
| IsoMetaChunk / IsoMetaCell | 78.6 | zones arrays 20.7 MB in repeats |
| texture picking masks (BooleanGrid) | 60.2 | page masks already shared; 4.4 MB duplicates |
| IsoGridSquare (49.5 k) | 38.0 | |
| ShaderParameter Matrix4f | 37.5 | |
| PropertyContainer (113,811) | 30.8 | arrays ~19 MB in repeats |
| chunk render levels (NLevels) | 24.5 | mostly empty lists, 3 of 4 player slots unused |
| animation variable slot keys | ~21 | 108 texts for 226,703 Bool keys |
| ColorInfo | 20.2 | 60 distinct of 662 k |
| CharacterTraits | 15.3 | |
| ItemPickerItem | 13.3 | 15,645 distinct of 581 k |

Live heap: 696 MB menu, 1,189 world ready, 1,496 route start, 1,774 route end. Town drive (keys on): 1,123 -> 1,184 MB over
the 60 s route (+60.7 MB: chunk pool 362 -> 393 chunks with their render levels, vehicle clips loaded on the way, zombies).
Square pool while driving: cache empty, 2,379-30,730 squares created per 2 s, two thirds of the leaving squares not returned.

## Verdicts

| technique | key / variant | measured | noise / bound | verdict |
|---|---|---|---|---|
| keyframe vectors | `ferriteKeyframeShare` | -116.5 MB route end, -109.5 world ready | residual +4.5 MB | candidate default on |
| slot key strings | `ferriteSlotKeys` | -22.1 MB | ±4.5 MB | below bar |
| string dedup (zero code) | `-XX:+UseStringDeduplication` | -50.2 MB, no visible CPU | single run | at bar |
| compact headers (zero code) | `-XX:+UseCompactObjectHeaders` | -144.7 MB (-8.2 %) | single run | candidate |
| shared property tables | - | <= 19 MB | bound | no |
| empty lists / render levels | - | <= ~24 MB | bound | no |
| zones, ColorInfo, ItemPicker, masks | - | 20.7 / 20.2 / 13.0 / 4.4 MB | bound | no |
| load leftovers | - | 7.4 + 15.7 + 4.4 MB | bound | no |
| chunk churn | - | squares ~19 % of 0.50 MB per chunk | bound < 20 % | no |
| QPS scratch per character | - | 43.4 MB | bound | no |

## Keyframe sharing, and why it is exact

`pzopt.KeyframeShare`: one open-addressing table per animation file, keyed by the raw float bits (so -0.0 / 0.0 and NaN
payloads stay distinct), dropped when the file is done. Nothing is retained, and no lock is shared between threads. Two
paths feed it: `AnimClipCache.read` (cache hits) and the stock importer's completion in the `AnimationAssetManager` override
(cache misses), before the clip is reported loaded. Ragdoll clips are skipped. Clip keyframes are read-only after load:
the sampler reads them into scratch objects through `Keyframe.get` / `lerp`. The writers are the importer (before the clip
exists), the per-character ragdoll clip and static scratch keys, none of which is shared. Stock `CopyFrames` already
shares a scale vector. Test: `tests/pzopt/FerriteShareTest`.

Trap: the clip cache directory is keyed by a build key that changes with every dirty build and is shared by every install.
During the pass almost every boot re-imported the clips (hits = 0), so the cache-hit path's CPU cost is unmeasured.

## Frame time (one run a side)

| run | keys | fps | mean ms | p99 | p99.9 | max | >33 ms | 1 %-low | G1 pauses |
|---|---|---|---|---|---|---|---|---|---|
| mc-ferrite-time-lou-off-20261205-193435 | off | 191.0 | 5.2 | 14.4 | 26.3 | 45.8 | 3 | 69 | 6 / 92 ms |
| mc-ferrite-time-lou-on-20261205-194304 | on | 195.9 | 5.1 | 14.9 | 30.4 | 41.9 | 4 | 67 | 6 / 128 ms |
| mc-ferrite-time-town-off-20261205-195332 | off | 629.5 | 1.6 | 7.0 | 13.4 | 36.1 | 1 | 143 | 10 / 100 ms |
| mc-ferrite-time-town-on-20261205-200255 | on | 650.0 | 1.5 | 6.3 | 11.6 | 24.5 | 0 | 158 | 11 / 88 ms |

Both Louisville runs are valid (5120x2160, see_all=false, strongMarks ~5,700, strongPastBudget 0); both drives completed.
No tail claim either way.

## Open

- The cache-hit path's load CPU; moving the import-path sharing (0.30 s) off the main thread.
- Compact headers and string dedup: timed 3-a-side pairs and the laptops (flip Mesa, Mac).
- Whether the drive's +60.7 MB per minute levels off on a longer drive.
- After sharing, keyframes still hold ~210 MB. Packing clip tracks into float arrays is a structural sampler change,
  outside this package.
