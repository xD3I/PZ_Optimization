# Saw-toothed dark edges on wet ground (2026-12-27)

**The saw-toothed dark edges are fixed. They were two separate faults, and both come from options that are off by default.** Nothing is committed. The work is in `~/pzopt-wt/puddle-edges` (branch `puddle-edges`, uncommitted), and `build/classes` there is the final build.

## Cause
None of the brief's guesses was right: not the puddle buffers or cache, `memoryTint`, reflections or ripples.

**1. Teeth along the roadside in bends: `liquidGround` with `liquidStreams`.**
- In run `flip-pe-toggle1-20261227-161919`, only switching `liquidGround` off removes them. Switching off `darknessFloorPct`, `memoryTint`, `liquidRain`, reflections, ripples, `colorGrading` or `ambientOcclusion` does not.
- In a bend the kerb runs diagonally through a square that counts as "not road", so the gutter water stopped at the square's border. New gutters were also filled square by square.

**2. Grey teeth along the edge of explored ground: `pixelLight`.**
- They show in `flip-pe-w-full` and `flip-pe-w-nofloor`, and not in `flip-pe-w-noppl`.
- The game already lights some squares the player has never seen; one dump had 642 of them. We baked that light into the ground texture and then multiplied by it again. In a storm (0.5-0.75) such a square stood dark among its neighbours.

## Fix (no new setting)
- **Water:** it now runs up to the diagonal kerb itself (88 kerb pictures measured). New gutters fill smoothly, and the water fades out over the last 4 squares of its area.
- **Light:** a never-seen square is baked white or black per corner, and the light is applied once, in the composite. Such a square bakes again only when a different set of its corners is lit.
- **Also fixed:** a south-side drain was at risk of being read as a diagonal kerb with the new tile bits, so those bits moved.

## Pictures
Folder: `~/pzopt-wt/puddle-edges/harness/runs/puddle-edges-stills/`

| File | Shows | Build |
|---|---|---|
| `kerb-before-after-stock-max-zoom.png` | bend by day: before, after, normal game | final |
| `night-before-after.png` | 22:00, lamps and torch, zoom 1.5 | final |
| `unexplored-edge-stock-before-after-5120.png` | desktop 5120x2160: normal game, before, after (brightened) | final |
| `kerb-before-after-stock-zoom2.5-and-1.png` | max zoom and zoom 1 | water code final, light code one step older |
| `kerb-after-three-zooms-v3.png` | max zoom, 1 and 0.5 | water code final, light code older |
| `bend-before-after-stock-default.png` | adds our build with default settings (bottom right) | water code final, light code older |

In these the kerb teeth are gone, and the explored edge is the same soft wave as in the normal game.

## Players with default settings
They have neither fault, because `liquidGround` and `pixelLight` are both off by default. A still at the bend with an empty settings file shows no teeth. Players who switched either one on do have its fault.

## Tests and cost
- **Tests:** full suite on the final code, 265 tests, 0 failed. Bytecode audit: 0 mismatches. New: `PixelLightUnseenTest` and `LiquidStreetsTest.bends`.
- **Cost:** flip, storm walk at max zoom with your full settings, three valid runs a side in mixed order. No difference I can measure:

| GPU time per frame | Before | After |
|---|---|---|
| Water on the ground, drawing | 231 µs | 230 µs |
| Water on the ground, simulation | 1187 µs | 1174 µs |
| Normal puddles pass | 19.7 µs | 20.7 µs |
| Chunk composite | 8.03 ms | 8.03 ms |

- Chunk bakes were 5313-5354 before and 5320-5369 after. Mean frame time was 20.3-21.4 ms before and 19.9-22.0 ms after.

## Not checked
- Driving, pavement or gravel bends up close, snow, split screen, multiplayer, macOS and Windows.
- Zoom 1 and 0.5 with the last version of the light code.
- Cost on the desktop.
- Tree crowns that reach over never-seen squares: nothing odd in the stills, but I did not test them on purpose.

## Also found, not changed
- **Drains do nothing in the game:** `LiquidRivers.tilesOf` cuts their bits off (`t & 0xFF`), since 5ebe6f47.
- **At night, before and after alike:** a violet tint in the yard, and small steps at the edge of the light pool.

## `/tmp`
My stills had filled it. The safety check refused my delete command, so I deleted nothing and moved the whole folder to `~/pzopt-wt/puddle-edges/harness/runs/pe-work/pe` (7.7 GB). `/tmp/pe` is now a link to it, and `/tmp` went from 80 % to 22 %. One picture export was cut off by the full disk and I made it again. Both folders can go once you have the stills you want.

## Text for `docs/findings-puddle-edges-2026-12-27.md`

```
# Saw-toothed dark edges on wet ground (2026-12-27)

Dark edges in one-tile steps on wet ground in a storm, not in the normal game. Two faults, both only with options that are
off by default.

## 1. Roadside teeth in bends: liquidGround + liquidStreams
- Found by switching settings one at a time standing still (run flip-pe-toggle1): only liquidGround=false removes them.
- In a bend the kerb runs diagonally through a square that is not road. The gutter water ended at that square's border, and
  a new gutter started with a flat 5 mm per square.
- Fix: LiquidStreets knows the line of the kerb in 88 street_curbs_01_blend pictures (direction, distance, road side; in the
  upper bits of the ground word). LiquidGroundGlsl draws the neighbouring road square's water up to that line, fills new
  gutters smoothly and fades the field out over its last 4 squares. A gutter only where the slanting kerb runs along that side.
- LiquidRivers: the EDGE / OVER flags moved to bits 12 / 13, away from the grate bits.

## 2. Grey teeth at the edge of explored ground: pixelLight
- The native lights squares before, or without, counting them as seen (642 with four lit corners in one dump, own light
  127-143). They baked with their corner light and the composite multiplied by the light again: 0.75 x 0.6 in a storm.
- Fix: a never seen square bakes white at the corners the native lights and black at the others; the composite brings the light
  once (litMean of its corners). It bakes again when the set of lit corners changes, never for brightness alone.
- pplUnseenW must use the same rule as the bake: a square counts as lit when any corner of it is lit. With "seen or lit itself"
  the ambient came in at faintly lit corners and drew a bright point at every tile corner.
- Tried and dropped: a weight that is full after a quarter of the fade (left specks at the corners); lending dark squares their
  neighbours' light (no better to look at).

## Checks
- Default settings: neither fault (both options off).
- Stills: day at max zoom, 1 and 0.5, night with lamps and torch, a walk at 5120x2160, the normal game beside them. Zoom 1 and
  0.5 were filmed before the last change to the light code.
- 265 tests, 0 failed; bytecode audit 0 mismatches. New: PixelLightUnseenTest, LiquidStreetsTest.bends.
- Cost (flip, storm walk, 3 runs a side, mixed order): ground water 231 / 230 us, its simulation 1187 / 1174 us, puddles
  19.7 / 20.7 us, chunk composite 8.03 / 8.03 ms, bakes 5313-5354 / 5320-5369. Inside the run spread.
- Pitfall: frame worker time varies 8.7-11.9 s per 25 s route between launches of the same build. Three pairs that always ran
  "before" first looked like a regression.

## Open
- Not checked: driving, pavement and gravel bends up close, snow, split screen, multiplayer, macOS, Windows, desktop cost,
  crowns over never seen squares.
- Drains do nothing in the game: LiquidRivers.tilesOf cuts their bits off (t & 0xFF), since 5ebe6f47.
- At night, unchanged by this: a violet tint in the yard at the bend, small steps at the edge of the light pool.
```

`docs/override-edits.md` has its entry, and I corrected the "Known: the water's edge follows the squares in bends" line in `docs/findings-liquid-physics-2026-12-22.md`.
