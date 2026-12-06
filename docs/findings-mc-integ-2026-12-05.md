# Minecraft-mod techniques pass: integration (mc-integ, 2026-12-05/06)

Merged tree `~/pzopt-wt/mc-integ` (uncommitted, unstaged), baseline `~/pzopt-wt/mc-base` (master 4a32f003). Game 42.23.0-RC2 a394c913e1. Desktop: RTX 4090, 16 cores.

Every timed run uses the same setup:
- headless gamescope at 5120x2160, uncapped, `--install opt`, `--prop gpuSections=true`;
- the standard pass configuration;
- the players' tuned G1, 13 flags: MaxGCPauseMillis=5, G1NewSizePercent=2, G1MaxNewSizePercent=4, MaxTenuringThreshold=0, ReservedCodeCacheSize=512m, SweeperThreshold=50, -G1UseAdaptiveIHOP, IHOP=70, G1MixedGCCountTarget=24, G1MixedGCLiveThresholdPercent=50, G1HeapWastePercent=10, plus UnlockExperimentalVMOptions and IgnoreUnrecognizedVMOptions.

Every number is over the route window.

## 1. Merge

I applied the eleven patches one at a time with `git apply --3way`, in this order: cull, visible, entcull, lod, draws, world, entity, alloc, ferrite, c2me, gen. `docs/override-edits.md` was left out of the patches and appended by hand. Each patch's conflicts were resolved before the next patch, and nothing is staged at the end. New files came from the tars, with no overlaps; the eleven package findings files are in `docs/`.

Conflicts and how each was resolved (both sides kept every time):
- **`FBORenderCell`, players / corpse shadows:** visible's `VisCensus` wrap and entcull's `EntCull` corpse-pass timer. The timer goes around the wrapped call.
- **`FBORenderCell`, translucent square loop:** both census lines.
- **`FBORenderCell`, chunk composite:**
  - lod's `Lod.composite` impostors come first, outside the composite GPU section, as in mc-lod.
  - Then cull's mask queue, `gtBegin` / `gtEnd` and its section wrap.
  - Then `LodCensus.frame` after the composite.
- **`TextureDraw` `FBORenderChunkStart` / `End`:** `Cull.chunkStart` / `chunkEnd` run first, then `FarLod.chunkStartRender` / `chunkEndRender`.
- **`Config.java`:** all appended blocks kept. No existing default changed; every new switch is off.
- **`scripts/build.sh` and `regen-overrides.sh` OVERRIDES:** the union of all packages. New entries: ShaderProgram, AbstractPerformanceProfileProbe, Food, Clothing, ZombieIdleState, PathFindState, AnimationVariableSlot, WorldGenChunk.
- **`GtAb.java`:**
  - All seven `m |= XAb.bit(k)` lines kept.
  - The header line lists the sections and c2me's ten names (SECTIONS = 81), then ZombTiming, BatchStats, WaitStats, EntTiming and AllocStats. That matches the append order.
- **`docs/override-edits.md`:** the eleven sections in package order, then an integration section.

**GtAb bit 47:** no code change was needed.
- Each of VisAb, EntCullAb, LodAb, EntityAb, AllocAb, C2meAb and WorldAb keeps its own name table and parses `devGtAlternateKeys` / `Keys2` itself.
- `bit()` only returns bit 47, so GtAb's group alternates and its timers run.
- All 159 names across the tables are distinct (checked by script). A mixed key list therefore alternates exactly the keys it names, and every placebo (`*Noop`) alternates nothing else.
- Nothing reads bit 47 as a feature switch.

**Builds:**

| Label | What | Result |
|---|---|---|
| `mc-base-b1` | baseline build | green: audit 9,623 compared / 1,004 skipped / 0 mismatches, 1,669 classes |
| `mc-integ-b1` | merged tree | green: audit 10,012 / 1,046 / 0 mismatches, 1,759 classes; compiled first time |
| `mc-integ-t1` | `scripts/test.sh` | exit 0, all 14 package tests pass; log in `build/test-b1.log` |
| `mc-integ-b2` | adds `devMdiMask` (section 6) | green: audit 10,012 / 1,046 / 0 mismatches |

## 2. Keys-off parity (mc-base against mc-integ, all keys off)

| Scene | mc-base fps | mc-integ fps | Tails, base / integ | Verdict |
|---|---|---|---|---|
| Spin (2 a side) | 395.2 / 423.9 | 411.3 / 413.9 | p99.9 13.0 / 12.9 ms | parity |
| Town drive (2 a side) | 528.8 / 528.9 | 530.2 / 526.7 | p99 8.0 / 7.9 ms | parity |
| Louisville (6 a side) | mean 190.0 (sd 10.0) | mean 186.6 (sd 12.2) | p99 15.03 / 15.19; p99.9 23.6 / 23.7; >8.33 ms 9.8 / 10.6 %; >16.7 ms 0.63 / 0.67 %; jitter 1.10 / 1.09 | parity: −1.8 %, standard error of the difference 6.4 fps |

- Louisville took six runs a side. After two a side the merged tree read −7 %, so I added four more a side, interleaved.
- Zombies loaded per Louisville run: 2,094–2,847. That accounts for part of the spread.
- ERROR lines are the same set in both trees.
- One keys-off difference exists: draws' `RingStats` / `ShaderCensus` run whenever `instrument=true` (every harness run; never in the player build). It has no visible cost.

## 3. Dual checks with every set-E key on together

Each cell reads checked / differences.

| Check (key) | Louisville | Spin | Town (+farLod) | Storm |
|---|---|---|---|---|
| `devItemWeightCheck` (`allocItemWeight`) | 25,390 / 0 | 48,871 / 0 | 63,837 / 0 | 39,375 / 0 |
| `devActionEvalCheck` (`actionEvalChange=2`) | 3,194,725 / 0 | 73,619 / 0 | 92,234 / 0 | 54,249 / 0 |
| `devUnseenNoDrawCheck` (`unseenNoDraw`) | 11,989,933 / 0 | 262,875 / 0 | 131,808 / 0 | 212,084 / 0 |
| `devProfilerOffCheck` (`profilerOffSkip`) | 162.1 M / 0 | 67.1 M / 0 | 83.9 M / 0 | 67.4 M / 0 |
| `devCheckLightsCheck` (`checkLightsSet`) | 1,671,635 / 0 | 3,252,692 / 0 | 3,953,485 / 0 | 2,548,962 / 0 |
| `devGenCheck` (gen keys, first-visit chunks) | 792 / 0 | 187 / 0 | 437 / 0 | 186 / 0 |
| cull census `mdiscLost` (frames, textures) | 40, 15,106 / 0 | 30, 10,788 / 0 | 41, 14,452 / 0 | 30, 10,761 / 0 |
| `devVisCheck` (`visSplashBatch`) | no splashes (clear weather) | no splashes | no splashes | 5,964,640 / 0 |

- The storm run was added because `visSplashBatch` only acts in rain.
- The town check ran with farLod on, which also shows cull's masks are right on farLod's reduced textures (they read the size from the texture).
- No pair of keys interferes. ERROR lines equal the keys-off runs.

## 4. Candidate sets, measured together

- **Set E:** ringSharedIndex, ferriteKeyframeShare, ferriteSlotKeys, allocOwn, allocItemWeight, allocStreams, allocBoxing, allocScratch, allocStrings, boneMathFast, actionEvalChange=2, unseenNoDraw, profilerOffSkip, checkLightsSet, visSplashBatch, genSkipLater, genNoiseMemo, genRegexCache, animalPreload, plus `compositeCull=mdisc` (the composite answer, section 5).
- **Arms:** keys off = the mc-integ parity runs plus one more run. Spin and town have three runs per arm. Louisville has six keys-off runs and three for each other arm.
- Louisville's keys-off runs were taken about an hour before its set-E runs. The set-E, set E + farLod and compact-headers runs were interleaved with each other.

Columns: fps (sd); p50 / p99 / p99.9 in ms; the share of frames over 4.17 / 8.33 / 16.7 ms; jitter in ms; overlay CPU / GPU / game-thread / render-thread load %; VRAM in MiB; composite GPU section in µs (+ cull's mask pass); G1 pauses a minute.

| Scene / arm | fps | p50 / p99 / p99.9 | >4.17 / >8.33 / >16.7 % | jitter | CPU / GPU / GT / RT % | VRAM | composite µs | G1 / min |
|---|---|---|---|---|---|---|---|---|
| Spin, keys off | 410.1 (4.5) | 2.14 / 6.77 / 13.08 | 6.32 / 0.45 / 0.03 | 0.57 | 33/95/87/68 | 9,868 | 753 | 190 |
| Spin, set E | 433.8 (4.5) | 2.00 / 6.36 / 12.82 | 5.35 / 0.39 / 0.03 | 0.61 | 31/94/87/63 | 9,817 | 661 + 24 | 238 |
| Spin, set E + farLod | 459.4 (10.1) | 1.84 / 6.56 / 12.13 | 5.64 / 0.38 / 0.02 | 0.56 | 32/92/91/64 | 7,594 | 494 + 12 | 196 |
| Town, keys off | 528.5 (1.8) | 1.40 / 7.86 / 13.68 | 5.07 / 0.78 / 0.04 | 0.37 | 29/95/79/61 | 10,565 | 624 | 263 |
| Town, set E | 569.2 (5.7) | 1.28 / 7.27 / 12.24 | 4.25 / 0.61 / 0.02 | 0.37 | 26/95/79/57 | 10,639 | 530 + 17 | 343 |
| Town, set E + farLod | 613.7 (20.3), median 602.3 | 1.17 / 7.03 / 11.55 | 4.03 / 0.51 / 0.02 | 0.35 | 26/94/84/59 | 7,866 | 413 + 8 | 321 |
| Louisville, keys off (6 runs) | 186.6 (12.2) | 4.54 / 15.19 / 23.68 | 60.4 / 10.55 / 0.67 | 1.09 | 42/62/97/43 | 10,320 | 757 | 83 |
| Louisville, set E | 198.5 (7.2) | 4.30 / 13.92 / 24.31 | 53.8 / 8.19 / 0.52 | 1.04 | 37/54/97/38 | 10,417 | 601 + 27 | 86 |
| Louisville, set E + farLod | 210.4 (4.3) | 3.97 / 14.21 / 23.58 | 44.7 / 6.93 / 0.51 | 1.02 | 38/56/97/40 | 8,007 | 509 + 13 | 86 |

- Spin runs: off 411.3 / 413.9 / 405.1; E 438.0 / 434.4 / 429.1; E + farLod 464.2 / 466.1 / 447.8.
- Town runs: off 530.2 / 526.7 / 528.7; E 573.5 / 562.8 / 571.3; E + farLod 601.7 / 602.3 / 637.1. The 637.1 run is high but valid, so the median is given as well.
- Louisville runs: off 175.9 / 174.8 / 177.7 / 194.4 / 204.3 / 192.5; E 193.4 / 206.7 / 195.5; E + farLod 213.6 / 205.5 / 212.1.
- Louisville differences:
  - set E against keys off: +11.9 fps, 1.8 standard errors, so not resolved;
  - set E + farLod against set E: +11.9 fps;
  - set E + farLod against keys off: +23.8 fps, about 4 standard errors.

**Live heap after a full GC at route end** (Louisville, one census run a side, `devHeapCensus=routeend`):

| Arm | Heap used after GC | VmRSS after GC |
|---|---|---|
| Keys off | 1,770.8 MB | 5,477 MB |
| Set E | 1,630.4 MB (−140) | 5,206 MB |
| Set E + farLod | 1,637.9 MB | 5,708 MB |

These are one run each, and RSS includes the driver's mappings.

**Is the hardware saturated?**
- **Louisville (186–212 fps, below 240):** no. The game thread is 97–98 % busy and is the wall. The GPU is 48–62 % busy, total CPU 37–43 %, the render thread about 40 %. "fps < 240 and hardware not saturated" holds: the game thread is the limit.
- **Spin and town (410–614 fps):** the averages are above 240, but the p99 of 6.2–7.9 ms means 4–6 % of frames are over 4.17 ms. The GPU is saturated at 92–96 % busy.

## 5. The composite question (whole runs, at least 2 runs a cell)

Each cell gives fps / composite GPU µs (composite + mask pass).

| Path | Spin | Spin + farLod | Town | Town + farLod |
|---|---|---|---|---|
| Stock composite | 417.6 / 746 | 438.9 / 615 | 542.4 / 628 | 566.9 / 531 |
| `compositeCull=mdisc` | 433.8 / 686 | **459.4 / 506** | **569.2 / 547** | **613.7 (median 602.3) / 421** |
| `compositeMdi` | **440.7 / 627** | 454.5 / 532 | 547.8 / 568 | 592.6 / 471 |
| Combined path `devMdiMask` (dev, section 6) | 459.4 / 546 | 465.7 / 417 | 574.1 / 491 | 603.3 / 384 |

- **Set E gets `compositeCull=mdisc`.**
  - Town: +4.9 % over the stock composite, where MDI only gains +1.0 %.
  - Spin: +3.9 %. MDI is 1.6 % ahead there (inside the spread) and 59 µs cheaper on the GPU.
  - Louisville: mdisc takes the composite from 757 to 628 µs.
- **With farLod, mdisc as well.** On the spin it leads MDI by 4.9 fps with 26 µs less GPU. On the town drive, even on the median, it leads by 9.7 fps with 50 µs less GPU.
- The two paths cannot both be on: cull steps aside when `compositeMdi` is on.

## 6. Combined path (optional, built: dev token `devMdiMask`, off by default)

What the code does:
- `compositeMdi`'s k16 textureGrad program gets a variant, `mdimask`. It fetches `pzopt.Cull`'s 32x32 mask cell after the derivatives and discards the empty cells before the colour and depth fetches.
- Each record carries the mask origin in `misc.yz`. It is filled on the render thread from `Cull.maskOk`; −1 means no mask, so the fragment is drawn.
- The mask atlas sits on texture unit 2k.
- `FBORenderCell.pzoptCompositeMdi` now passes `rc.index` to `GlModern.add`.
- It needs `compositeCull=mdisc` set so that the masks are made.

Files: `src/pzopt/pzopt/{Config,GlModern,Cull}.java`, plus the one-line `FBORenderCell` edit carrying its `// pzopt:` marker. The build has 0 audit mismatches.

Measured:
- **GPU:** the cheapest composite in every cell, 55–140 µs under the best shipped path (table above).
- **fps on the spin:** +5.9 % over mdisc without farLod. With farLod it ties mdisc.
- **fps on the town drive:** ties mdisc, both with and without farLod.
- **Picture:** on the still scene at max zoom, `mdimask` against `mdisc` reads a mean difference of 0.22 levels out of 255 and 0.00 % of pixels over 8 levels. That equals the frame-to-frame floor inside a run.
- **Not yet done:** it has no census dual check and was not run in Louisville.
- **Thrown out:** one run (`mci-spin-Emdimaskf-1`, 342 fps) ran beside about 3 cores of outside CPU load (sysmon CPU 53 % against 31–35 % in every other spin run). It was replaced by `-3`. No other run of the session shows outside load.

## 7. farLod picture on 42.23

Two still-scene runs: max zoom, zombies off, clear weather, in-game `devCapture`, 4 frames each.
- `mci-pic-off`: keys off.
- `mci-pic-far`: `farLod=true farLodConvert=true`.

Differences:

| Comparison | Mean difference (of 255) | Pixels over 8 levels | Over 24 | Over 48 |
|---|---|---|---|---|
| farLod against keys off | 2.65 | 8.49 % | 0.42 % | 0.03 % |
| Same run, frame to frame (floor) | 0.22 | 0.00 % | – | – |
| Two keys-equivalent runs (off vs mdisc) | 0.22 | 0.00 % | – | – |

- The difference is even across the screen: centre 2.81, ring 2.82, edge 2.35.
- The off-vs-mdisc pair shows that two runs differ only by the floor, so the 2.65 is farLod's own change.
- **What it looks like:** the difference image is chunk-shaped. Chunks that were not converted are identical; converted chunks show fine texel noise. On farLod the ground textures (grass, asphalt) look slightly grainier, as if less smoothed. Shapes, objects and outlines do not change.
- Crops are kept at 1:1 in `mc-integ/harness/runs/mci-pic-far-20261205-234919/piccmp/`: centre, upper-left and lower-right as A, B and |A−B|×4, plus a 3× grass zoom.
- The task suggested an in-run `devFarLodAlternate` drive. I used two converted still runs instead, because that key forces no re-bakes at a switch. Neither shimmer in motion nor MDI + farLod was captured.

## 8. Compact object headers (Louisville, set E, 3 runs interleaved with set E)

The flag is in effect: Zulu 25.0.5.1 reports `UseCompactObjectHeaders = true {command line}`.

| Arm | fps (sd) | p99.9 | >16.7 ms | jitter | G1 / min |
|---|---|---|---|---|---|
| Set E | 198.5 (7.2) | 24.3 | 0.52 % | 1.04 | 86 |
| Set E + compact headers | 211.8 (3.2): 208.6 / 214.9 / 211.9 | 21.4 | 0.35 % | 0.95 | 76 |

That is +6.7 %, about 3 standard errors. No heap census was taken with the flag.

## Recommendations

**Propose as defaults:** set E with `compositeCull=mdisc`. It is exact: every dual check reads 0 with all keys together, `mdiscLost` 0 over 51k masked textures, and the picture equals the floor.

| Scene | Gain over keys off |
|---|---|
| Spin | +5.8 % (410.1 → 433.8), p99 6.77 → 6.36 ms |
| Town drive | +7.7 % (528.5 → 569.2), p99 7.86 → 7.27 ms |
| Louisville | +6.4 % (186.6 → 198.5), not resolved (1.8 standard errors); frames over 8.33 ms 10.6 → 8.2 % |

Live heap is −140 MB. In Louisville the composite drops 757 → 628 µs and the cell section 3,069 → 2,485 µs.

**Do not propose:** `compositeMdi` beside mdisc. It loses the town drive by 3.8 % and the two exclude each other.

**For the maintainer:**
- **farLod** (picture change: 8.5 % of pixels move by more than 8 levels, grainier ground at max zoom). On top of set E it gains +5.9 % on the spin, +5.8 % on the town drive (median) and +6.0 % in Louisville, and saves 2.2–2.8 GB of VRAM.
- **`-XX:+UseCompactObjectHeaders`** (a launcher JVM flag, not a Config key): Louisville +6.7 % over set E, p99.9 24.3 → 21.4 ms.
- **`devMdiMask`:** a follow-up candidate only. It is the cheapest composite (−55 to −140 µs), but it has no dual check and was not run in Louisville.

## Not measured, and why

- **Laptops (flip, dell, mac):** not part of the task.
- **The rest of set P** (`lodImpostors` + `lodBeyond`, `zombieUnseenMin`): section 4 only asks for keys off / set E / set E + farLod.
- **Louisville with the stock composite or MDI:** the composite question names the spin and the town drive only.
- **Louisville's keys-off arm** was taken about an hour before the set-E arms. It is the six section-2 runs, not interleaved with them.
- **Pictures:** farLod in motion (shimmer), MDI + farLod, and an in-run `devFarLodAlternate` capture.
- **Heap:** no heap census with compact headers; the heap census is from Louisville only.
- **`devMdiMask`:** no census dual check and no Louisville runs.
- **Louisville settle-frame check:** impossible with `--wrap` (no `--record`). Every Louisville run passed the other checks: 5120x2160, route complete, `see_all=false`, strongMarks 5.66–6.08k, strongPastBudget 0. None was thrown out.

## How to resume

- **Scripts** are in `/tmp/claude-1000/s/754591902182/scratchpad/`:
  - `q.sh` launches a run in the standard configuration with the tuned G1;
  - `cell.sh <scene> <cell> <n>` runs one cell (cells: off, E, Emdisc, Emdi, Emdimask, Ef, Emdiscf, Emdif, Emdimaskf, Emdisccoh);
  - `summ.py <runs>` gives one row per run, `cellmean.py <table>` gives the cell means, and `piccmp.py <A> <B> <out>` compares captures.
- **Run directories:** `mc-integ/harness/runs/mci-*`.
- **Dual check for `devMdiMask`:** add a census-like entry, or capture a drive with `devCapture` against `compositeCull=mdisc`, then run Louisville ×3.
- **Heap with compact headers:** one Louisville run with `--prop devHeapCensus=routeend --vmarg -XX:+UseCompactObjectHeaders`.

## Added by the coordinator after the report (2026-12-06 00:20)

- The cull package's second round (fog occlusion, opacity classes, covered-sprite census; all three bounded under the bar
  and not built) finished after the 21:07 snapshot this tree was merged from. Its dev-only census code is now in this tree
  too: `devCullBakeCensus` (Config), `Cull.bakeSprite` / `Cull.afterFog`, the `SpriteRenderer.buildDrawBuffer` and
  `FogPass.render` hooks, `harness/cull/opacity-classes.py`, the edit-log lines, and the full
  `docs/findings-mc-cull-2026-12-05.md` with its "Second round" section. Both hooks do nothing unless a census key is on.
- Build `mc-integ-b3` after that: green, audit 10,011 compared / 1,047 skipped / 0 mismatches, 1,760 classes. No game run
  was made on this build; every measurement above is from `mc-integ-b1` / `-b2`.
- The run scripts named under "How to resume" are copied to `~/pzopt-wt/mc-shared/tools-integ/`.
