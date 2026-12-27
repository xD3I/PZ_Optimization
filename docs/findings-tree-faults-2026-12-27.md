Both tree faults are on master, both come from our own code, and both are fixed. Neither shows in the stock game. The pictures hold at a second place and other zooms, and the full suite passes (265 tests, 0 failed).

**The cost requirement is not fully met.** I have no three clean drives a side, because other sessions kept 1 to 7 cores busy. GPU time by pass is unchanged. Frame rate and p99 show no cost in the quieter drives, but I can't rule out a small one.

Released with the 1,000 fps build (`findings-final-2026-12-27.md`).

## The faults

| | A: tree half black | B: slits in swaying trees |
|---|---|---|
| Smallest setting | `pixelLight=true` | `foliageSway=true`, strong wind |
| Master | shows it (`ce-hold-all-tf-m1`, `ce-hold-defppl-tf-m2`) | shows it (`tf-sway-all`) |
| Stock (`enabled=false`) | right (`ce-hold-defstock-tf-a1`) | none (`ce-hold-defstock-tf-b4`) |

**Cause of A.** The game keeps a rim of empty squares round every upper floor.
- Out of sight, those squares are black even over ground in plain view, and the half of a crown above them took that light.
- The light dump (`ce-hold-defdump-tf-m4`, `devPplDumpAt=8`) shows it: level-1 squares 8097-8100,11590-93 have no objects, were never seen and have light 0, over ground with light 1.0. The columns from 8101 have no square and already borrowed the ground's light.
- `devPplView=2` shows the baked tree is fine, so only the light is wrong.
- The cutaway is not the cause. It only hides the tree first.

**Cause of B.** Some chunk textures touch on screen without overlapping.
- When a tree sways across that edge, the pixel belongs to one texture and its texel to the other, so neither draws it.
- The slits sit at texture edges only, every 512/zoom px. The `devSwayView=1` tint shows the new code filling exactly those strips.

## What was built

- **A, `PixelLight.java`:** an empty square above ground shows the light of the outdoor square below it, if the player sees that one better.
- **B, `Sway.java`:** the quad reaches past an edge that has a tree at it, by as much as that tree can lean at that moment, and draws the texels leaning out.
- **Keys:** both fixes are on for everybody with no player setting. Two dev keys bring back the old look for comparisons: `devPplAirEmptyOld`, `devSwaySeamOld`.
- **Also added or changed:** `AirLightTest`, `SwaySeamTest`, `harness/trees/seam-slits.py`, a section in `docs/override-edits.md`, and two lines in `pzopt_optimizations_classes.lua`. No game class override changed.
- **Build checks:** the bytecode audit has 0 mismatches. The patched stock composite shader links with the NVIDIA driver and with Mesa.

## Pictures

Stills are in `~/pzopt-wt/tree-faults/harness/runs/tf-stills/` (game art, git-ignored).

- **A:** right at 8100,11600 at zoom 1 and 1.5, and at a second tree (8100,11566) at zoom 0.5. That tree's crown is partly above the screen's top edge.
- **B, straight-edge pixels at the texture edges:** the 38 px a frame that every forest run on foot shows, taken to be the HUD, is subtracted in the first row only.

| Scene | Before | After |
|---|---|---|
| Zoom 1, player turning, px a frame | 104 | 0 (16 frames) |
| Zoom 0.5, 4 frames | 1,168 px | 132 px (other columns: 0 to 336) |
| Zoom 1.5, 4 frames | 369 px | 0 |
| Second place 9440,12770, zoom 1.5, 5 frames | 215 px | 0 |

- **Unchanged:** the town street looks the same before and after, and 9230,12950 shows no slit on either side.

## Cost: 120 km/h east drive

"Before" is the same build with both dev keys on, not a separate master build. All drives were `verdict=valid`.

**`def` (no Enhancements):** both settings are off there, so neither fix runs and any difference is noise. I dropped `def` round 4 because my own picture processing ran beside it.

| | Drives | fps | p99 ms | p99.9 ms | Worst ms | GPU % | Game thread % |
|---|---|---|---|---|---|---|---|
| Before | 5 | 708 | 3.4 | 6.8 | 21.0 | 94 | 62 |
| After | 4 | 713 | 3.6 | 7.9 | 65.3 | 93 | 64 |

**`all`, every drive:** nine a side, two of each with GPU sections on. The "after" drives happened to get more outside load.

| | Before | After |
|---|---|---|
| Mean fps | 324 | 308 |
| p99 ms | 8.9 | 10.6 |
| p99.9 ms | 19.0 | 20.1 |
| Game thread | 70 % | 75 % |
| Worst frame, five plain drives a side | 117 ms | 142 ms |
| GPU load, same five drives | 96 % | 94 % |

- **At equal outside load** (a regression I chose after seeing the noise): fps -3.7 +- 9.7, p99 +0.70 +- 0.73 ms, game thread +1.7 +- 1.3 points.
- **Drives with under 2.5 other cores busy:**
  - Before, three drives: 337, 340 and 343 fps, p99 7.6 to 7.8 ms.
  - After, two drives: 344 and 345 fps, p99 7.5 ms.
  - Their CPU load was still 22 to 34 %, above the 19 % you ask for.
- **GPU time of the composite pass, before / after:** 1,394 / 1,394 and 1,377 / 1,370 us on the drive, 1,227 / 1,212 us in the windy forest.
- **Known small cost:** filling the light tables is about 3 % dearer (+0.17 +- 0.11 us a block, roughly 3 us a frame).

## What falls back, what was not checked

- With `pixelLight` or `foliageSway` off, that fix does nothing. A texture with no tree at its edge keeps its size.
- Not run in the game on AMD, the Mac or Windows. The `pixelLight` version of the sway shader has only run on NVIDIA.
- Not checked: split screen, night, snow, HDR.
- **Seen, not fixed, on both old and new:** crowns of tall trees cut flat at the top, and horizontal cuts at floor-level edges of partly seen trees.

## Mistakes

- My first two versions of fix B were wrong: one left a streak, the other did nothing with `pixelLight` on. A later one-pixel line at the edge is gone in the 16 frames checked.
- I once pulled stills from a recording after the game had closed. They showed the desktop, and I deleted that sheet.

## Disk space

I deleted 1.9 GB of my own frame dumps and recordings. Logs, measurements and stills remain. The slit counts are saved in `tf-stills/seam-counts.txt`, but `seam-slits.py` needs new captures to run again.

## Next

1. Repeat three `all` pairs when the desktop is quiet: `harness/finish/effects.sh`, with `+devSwaySeamOld=true+devPplAirEmptyOld=true` for "before".
2. Take one look on AMD or the Mac before release.

## Findings document text

> # Two picture faults of trees (2026-12-27)
>
> **Half a crown black beside a building (`pixelLight`).** The game keeps a rim of empty squares round every upper floor. Out of sight they are black, whatever the ground below looks like. pixelLight lights a crown from the squares it reaches over, so the half above the rim was black, with a straight edge where the squares end. `pplAirFill` lent the ground's light only where no square existed. Evidence: `devPplDumpAt` at 8100,11600 (level-1 squares 8097-8100,11590-93: no objects, never seen, light 0, ground light 1.0). `devPplView=2` shows the bake is right, and stock is right. Fix: `PixelLight.airLender`, an empty square shows the light of the outdoor square below it when that one is seen better. Old look: `devPplAirEmptyOld=true`.
>
> **Vertical slits in swaying trees (`foliageSway`).** Some chunk textures touch on screen without overlapping. A tree swaying across such an edge has its pixel in one quad and its texel in the other texture, so nobody draws it. Slits sit every 512/zoom px. Fix: the quad reaches past an edge a tree stands at by that tree's largest lean at that moment (`Sway.pad`, `pzSwPad`) and draws the texels leaning out. Where the tree has swung away, the neighbour draws what is behind it, slightly further back. Old look: `devSwaySeamOld=true`; tint: `devSwayView=1`; rig: `harness/trees/seam-slits.py`. When the player turns, the seam columns move, so set `--phase` to match.
>
> **Traps.** Filling the gap from the texture's own unswayed texel hides the slit but leaves a streak and a step. pixelLight's vertex shader writes `texCoord = vUV`, so a patch that looks for `texCoord.x` misses it. The edge test must be `>= 1.0`: a pixel centre exactly on the edge left a one-pixel line.
>
> **Cost.** Composite pass GPU time unchanged (east drive 1,394 / 1,394 and 1,377 / 1,370 us before / after, windy forest 1,227 / 1,212). Light tables about 3 % dearer, roughly 3 us a frame. Quieter drives with every Enhancement: 337-343 fps before, 344-345 after. Three clean drives a side are still missing, the desktop was shared.
>
> **Open.** Tall crowns cut flat at the top; cuts at floor-level edges of partly seen trees. AMD, Mac and Windows not run.
