# Fast Noise and GPU world generation (mc-gen, 2026-12-05)

Pass: the Minecraft-mod techniques pass, package "gen" (Fast Noise, C2ME OpenCL). Game 42.23.0-RC2 (a394c913e1),
worktree branch mc-gen from master 4a32f003. Every key is off by default; no menu entries.

## Result

The world generator is exact to speed up: every technique tried returned the stock chunk square for square
(0 differing squares over 437 never-visited chunks a run, four runs). The three exact CPU techniques together cut the
generation of a never-visited chunk from ~551 to ~193 us (fast-noise kernel: no gain). But that time is spent on the World Streamer thread,
which is 3.3-3.7 % busy over a 120 km/h town drive, and the chunk's arrival waits ~10 ms in the streamer's
queue for ~1 ms of loading, so none of it reaches the frame. The game thread spends 0.0004 ms a frame on
generation-related work. GPU compute of the biome noise is bit-exact with fp64 but costs the render thread ~10x the
streamer time it saves.

## Where generation runs (census)

A chunk with no save file goes to `IsoChunk.LoadBrandNew` on the World Streamer thread: the authored map data of its
2x2 generation block is loaded into four chunks, all four are generated, one is kept. Every harness run rebuilds the
bench save from its template, so the chunks outside the template's area are generated in every run: the town drive
(path 8010,11204.5 / 8106,11204.5 / 8106,11965.5, 120 km/h, max zoom) generates ~437 chunks among ~2,500 loads.

| Item (run c1, 36 s route) | Count | Cost | Thread |
|---|---|---|---|
| Never-visited chunk, stock | 437 | ~935 us each (~0.41 s a route) | streamer |
| - map data of the 2x2 block | 437 | 279 us mean, p95 699 | streamer |
| - generation of the 4 chunks (stock reference) | 1,748 chunk gens | 638 us mean, 551 p50 | streamer |
| - biome noise (7 simplex layers a square) | 627 calls a never-visited chunk (with the memo) | 54 ns a call with the memo; 122 ns a square uncached | streamer |
| - basements | 437 | 18 us | streamer |
| Disk chunk load | 2,068 | 330 us | streamer |
| Foraging zone init (every load) | 2,505 | 15.7 us | streamer |
| Blending (IsoChunk.update) | 368,622 calls | 32 ns; 0.0004 ms a frame | game |
| Attachments, procedural zombies, procedural ground | 0 | 0 | - |

Other noise users: erosion's 2D noise (3 layers, 18.1 ns) at a square's first visit is at most ~2.3 us a
never-visited chunk on the game thread; climate's simplex calls are ~10 a frame (< 0.2 us); the snow noise only runs
in winter (not measured).

Streamer: sum of load time / route span 3.3-3.7 %. Queue wait of a never-visited chunk p50 9.6-12.5 ms, p95 41-48
ms; its load ~1 ms.

## Techniques

Every number below is from one run that pairs each never-visited chunk with a stock reference generation of the same
block on the same thread (`devGenCheck`: the reference is generated before or after the real one, alternating; the
order bias is about +-70 us and cancels over the run). `devGenVariants` cycles the key set per chunk so one run
pairs every technique alone and all together (run c2). Differences: trimmed (5 %) mean +- 95 % CI.

| Key | What | Paired gain per never-visited chunk | Median ratio | Exact |
|---|---|---|---|---|
| genSkipLater | stop generating the block after the target chunk (later chunks only read earlier ones in their loaded state and features only spill forward) | -188 +- 40 us | 0.675 | 0 diffs |
| genNoiseMemo | per-thread LRU of 16x16 blocks of the 7 noise values (89.6 % hit rate) | -88 +- 11 us | 0.829 | 0 diffs |
| genRegexCache | the protected-tile and floor-material globs compiled once instead of per call | -118 +- 17 us | 0.804 | 0 diffs |
| genFastSimplex | 3D simplex over flat int tables (same arithmetic) | -16 +- 9 us | 0.975 | 0 diffs, 4.8 M samples bit-identical |
| all four | | -337 +- 30 us (551 -> 193 us median) | 0.379 | 0 diffs |

Kernel micro-benchmark (test JVM): stock simplex 13.8 ns, flat-table version 13.7 ns: the JIT already produces the
fast form, so the "fast noise" kernel itself has nothing left.

Allocation: the generation of a never-visited chunk allocates ~1,100 KB stock, 293 KB with all four keys (the map-data load
~640 KB on top, unchanged). Over a route that is ~350 MB, ~10 MB/s of a run's 131-155 MB/s; the young-pause rate
and length did not move beyond the run spread.

### Ahead of need (genNoiseAheadCpu, run c4)

The streamer's job queue asks for the noise of each queued chunk's block; a background thread (minimum priority)
computes it. 650 blocks computed, 118 used, 2 not ready (98 % coverage), latency 2.0 ms mean. It removes the memo's
misses (28,544 -> 512 squares) and ~5.7 ms of streamer time a route at a cost of 39.6 ms of another core: most
queued chunks load from disk and never need the noise.

### GPU compute (genNoiseGpu, run c3)

The same requests go to a GL 4.3 compute shader (fp64, every double `precise`, the stock constants passed as
doubles): 64 blocks a batch, 4 batches in flight, dispatched and collected on the render thread after the swap,
fences polled without waiting, results in a persistent mapped buffer.

| Measure | Value |
|---|---|
| Per-sample check vs CPU (every served value) | 179,200 values, 0 bit differences, max abs 0.0 |
| Per-chunk check vs stock generation | 435 chunks, 0 differing squares |
| Coverage | 100 of 120 needed blocks ready in time (83 %) |
| Latency request -> ready | 28.7 ms mean, 147 ms max (~18 frames at ~640 fps) |
| GPU time | 1.0 ms a route (57 batches, ~18 us a batch) |
| Render thread | ~30 ms a route (~0.5 ms a batch: readback and conversion) + one 72 ms frame at first use (compile) |
| Streamer time saved | ~2.9 ms a route (memo misses 28,544 -> 5,120 squares) |

The GPU computes the noise 20-40x faster than the CPU, but there is only ~3 ms of it a route, on a thread that is
idle 96 % of the time, and the round trip costs the render thread 10x that. Dropped.

### GPU compute for other data-parallel CPU work (T8)

The round trip measured above has a floor of one frame: the game thread runs a frame ahead of the render thread,
a dispatch can only be collected after the next swap without a blocking wait, and the copy back costs the render
thread ~0.5 ms a batch. Candidates:

| Work | Cost | Why a round trip cannot pay |
|---|---|---|
| Zombie bone math (Louisville, entity census) | 0.154 ms game thread, 1.68 ms on the workers a frame | needed in the same frame for drawing; already off the game thread; GPU skinning would be a render change, not a round trip |
| Zombie separation / post-update (game-thread profile) | ~2 % of the game thread each | branchy, reads the object graph; not data-parallel |
| Animal line of sight | ~0.35 ms | grid walks with early outs, result needed in the frame |
| Erosion first-visit noise | ~2.3 us a never-visited chunk | too small |
| Climate noise | < 0.2 us a frame | too small |
| Lighting | native library, already on workers | not Java; no data to hand over without a copy of the grid |

## Frame metrics (single runs, town drive, uncapped, 5120x2160)

| Run | fps | p99 | p99.9 | jitter | CPU load | GPU load | game thread |
|---|---|---|---|---|---|---|---|
| c1 skip+memo+regex | 646.8 | 6.8 ms | 12.5 ms | 0.3 ms | 40 % | 93 % | 88 % of a core |
| c2 variants | 646.4 | 6.8 | 13.0 | 0.3 | 30 % | 94 % | 86 % |
| c3 + GPU noise | 634.5 | 6.9 | 13.2 | 0.4 | 46 % | 93 % | 90 % |
| c4 + CPU ahead | 639.8 | 6.9 | 12.3 | 0.4 | 35 % | 93 % | 88 % |

These runs are GPU-bound (93 %); fps is below 240 only on the uncapped scale; the generation keys act off the frame
path, so no 3-a-side tail comparison was run.

## Not measured

- A new world's first load (~361 never-visited chunks): estimated ~0.12 s of streamer time saved, not run (the
  new-game rig writes a save that has to be removed by hand).
- Procedural ground generation (never runs on the authored map: 0 chunks).
- The winter snow noise.
- Laptops.
