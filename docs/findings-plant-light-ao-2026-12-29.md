# 3D plants in the light: ambient occlusion, per-pixel light, sun and torch shadows, relief (2026-12-29)

Asked for: the 3D plants (`pzopt.RealTrees`: trees, bushes, crops, flowers, garden, vines) should take part in ambient occlusion, with a GTAO after
Unity's, and in every other visual setting. Before: a plant had the one light of its square, whatever else was on, and stood outside AO and shadows,
because the plants are drawn each frame after the chunk composite and the other features live in the chunk textures.

Two keys, on by default, without effect unless a 3D plant setting and the feature itself are on: `plantLight` (`pzopt.PlantLight`), `plantAo` (`pzopt.PlantAo`).

## Unity's GTAO (HDRP), and what is different here

Read from Unity's public Graphics repository: half size, few slices a pixel with a per-pixel pattern, 4x4 depth-aware denoise, depth-aware upsample,
a temporal pass, the multi-bounce polynomial per albedo channel (`GTAOMultiBounce`, in core `CommonLighting.hlsl`). Its thickness handling is one lerp marked TODO.

Kept: slices with a per-pixel pattern, the 4x4 blur, the depth-aware upsample, multi-bounce. Different:
- 32-sector visibility bitmasks with a thickness (Therrien et al. 2023) instead of two horizon angles: light passes behind a leaf. With horizons a crown turns black.
- Two masks: what the still world closes off is in the chunk textures already (`ChunkAo`), so the pass only darkens by what the plants add.
- No history: nothing to ghost when leaves move. Three steps a side.
- Black pixels (squares the player does not see) close others off but are not worked out themselves.
- `SELF` 0.2 (leaves on leaves), `THICK` 0.4 squares, `WIDE` 1.7 (the plants' reach against the still world's).

## plantLight

- Per-pixel light: `pplInfo` / the voxel field at each vertex, carried lights by the leaf's normal with some light through the leaf, the torch's shadow map read at the leaf.
- Sun: `SunShadow.march` from foot, middle and top (redone for at most 120 plants a frame when the sun moves on), cloud shadows, a key light that follows the sun.
- Sun shadows of bushes and low plants: the mesh laid on the ground along the sun into an R8 mask. Trees keep the shadows baked from their pictures.
- Relief: a bump from the picture's gradient.
- Torch shadows: the plants of the last frame drawn into `TorchShadowMap` (`oct` map with depth filters only; not `evsm` / `msm`, `dp`, `cube`). A kept map is
  built again when the set of plants changes (`RealTrees.torchKey`).

## The two bushes (same evening, the maintainer: "are these two plants properly shaded")

They were not. `devPlantLightView=1..11` (one part of the light alone) showed why:
- A bush's leaves were mixed 40 % towards one flat brightness (from when they had to match the painted bushes). Gone with plantLight on.
- Bushes had no shade of their own: they take the path of the low plants, which passed a crown density of 0. Now 1.4 / reach.
- Low plants asked for the sun once, all or nothing; from 0.6 squares of height on at foot, middle and top.
- Teal leaves: a flashlight switched on by day (the test character's is). `pixelLight` keeps the light without the torch and the torch apart; where the total is
  clamped, the rest is an estimate, and it was far too dark and blue. The torch came back only on leaves facing it. By day (`PlantLight.night()` 0) a
  plant now has at least the game's own light, a torch adds nothing and plants cast no torch shadow. Two earlier guesses (the next square's light, a street lamp) were wrong.

The dark ground under that flashlight was a fault of per-pixel light itself; fixed the same night, next part. The plants' own daytime exception went with it.

## The light under a torch (pixelLight, 2026-12-30)

Rule for the check: a light switched on must make nothing darker. `harness/lightadds.py RUN` counts the pixels that do, from a still run with `torch_toggle=S` or
`headlights_toggle=S` (`car_rig=N`: every rig car's lights). The torch must be on from the start (`torch_toggle=12`): after an off phase the fault was gone.

The native's light of a square, measured from its light lists (`devAmbientTrace`): max(ambient, lamp colour x (1 - distance / reach)) + the brightest torch or
vehicle light, cut off at 1. pixelLight takes the torch out and puts it back per pixel. What was wrong with that:

| Fault | Fix |
|---|---|
| Under full light the rest was "light without a torch, last seen": 0 from before the world was lit, another hour's, or (square object reused) another place's. By day black torch shadows on sunlit grass | worked out from the ambient and the lamps (`UnderTorch`); the memory keeps only the square's share of that, learned in plain sight; cleared on `reset()` |
| Squares held at full light by a torch were not packed again while the day faded | `slotClip`: packed again when the ambient moves |
| A torch listed behind a wall was taken out of a lamp-lit square though it was never added | `UnderTorch.added` |
| Never seen squares near any torch were cut down to the ambient, lamp light included, wherever the torch pointed | only in its beam, and not below the lamps |
| An upper storey over headlit ground went black (the floor corners' light in the wall's gradient) | `wallFloor` |
| A torch or headlights took places in the shader's 16 lights from the farthest lamps | lamps 16 places, torches and vehicles 8 more |
| The native lists at most 5 lights a square, behind walls and hedges too: a few cars' headlights pushed the street lamp off, and a never seen square in the torch's beam was cut down to the ambient (native 248 / 765 all along, ours 382 -> 195) | with a full list the lamps come from the game's own lamp list (`lampsNow`) |
| Those 8 places went in list order: with several cars their headlights took them all and the player's flashlight, already taken out of the squares, was not drawn | carried lights first |

Pixels darker with the light on (15 h: 2.8 % before, up to 190 / 255): 0.000 % for torch 15 h / 20 h / 23 h, lantern 15 h, torch indoors 15 h / 23 h, headlights 15 h / 23 h
with and without torch, voxel lighting. A window may go dark by headlight: the player sees through it into the room, as in the stock game.
Eight parked cars' headlights beside lit lamps, 23 h, darker pixels per run: before the last two rows 0.368, 0.156, 0.042, 0.031, 0.007, 0.001, 0, 0 %; after them 0.054, 0.047, 0.001, 0, 0, 0 %.
What is left there: the window above, and a strip of some 300-500 pixels of bush beside the house wall in two runs of six, cause not found. The rig's cars differ from run to run (the game
swaps the model), so compare the light on and off within one run, never two runs. Log: `devAmbientTrace` "drop trace" (a square packed darker than before, the native's light beside ours).
Packing costs the same (19.0 against 18.6 us a frame, walking by a torch among lamps). Not tested: Mac, Windows, split screen, storms, moving cars.

## Cost

Again after the shading fixes (2026-12-30, desktop, zoom 1, a wood, three pairs): plantLight +0.05 / +0.10 / +0.09 ms, plantAo +0.02 / +0.05 / +0.04 ms, plantLight at night walking with a torch
and torch shadows +0.05 / +0.10 / +0.10 ms. A corn field of the regrown crops (their session; 1,423 plants): plantAo +0.04 / +0.09 / +0.09, plantLight +0.05 / +0.10 / +0.09 ms. Not measured again on the flip.


One launch each, the key on and off in turns, wood at 9300,12900. Desktop RTX 4090 at 5120x2160 with the GPU timers off; three on / off pairs:

| | plantAo | plantLight |
|---|---|---|
| zoom 1, day | +0.013 / +0.034 / +0.036 ms (581 -> 577 to 590 -> 577 fps) | +0.070 / +0.175 / +0.132 ms (600 -> 576 to 628 -> 566 fps) |
| zoom 2.5, day | within the noise (0.07 ms) | within the noise (0.10 ms) |
| zoom 1, night, torch, walking | not measured | +0.05 / +0.18 / +0.20 ms (timers on) |

Flip (integrated graphics, 15 W, timers on): plantLight +0.8 ms (189 -> 164 fps), plantAo 0.6 ms in its GPU sections; its frame-time difference is inside the noise
(the first pairs fall in the warm-up). Not measured: Mac, Dell, Windows, split screen.

The torch map, GPU time of one build (it is kept while the player stands still), worst 4 s of the night walk:

| | desktop | flip |
|---|---|---|
| without plants | 0.09 ms | 0.6-1.0 ms |
| first version | 1.27 ms | not measured |
| no triangles torn over the octahedron's folds (a plant is drawn in its quarter, twice when it straddles a fold), coarser models | 0.40 ms | 8.0 ms |
| nearest first | 0.24 ms | 6.8 ms |
| clipped to the beam | 0.22 ms | 5.7 ms |
| half of the leaves of trees and bushes | not measured | 3.4 ms |

## Limits

- Per-frame objects drawn after the plants (rocks, garden furniture, doors, windows) neither take nor give the plants' AO and sun shadows.
- See-through plants and the see-through round are not in the AO; they do cast torch shadows.
- While the player stands still the plants' torch shadows do not sway: the map is kept.
- Grass is not part of this: painted and rendered grass are baked into the chunk textures and get AO, sun shadows and per-pixel light there. Swaying
  grass that keeps them right is the separate, uncommitted work in `~/pzopt-wt/gl-m2`.
- Night pictures of the test wood show a black band across the clearing in some launches and not in others, with plantLight on and off alike. Not explained;
  probably what the character sees.

Checks: `RealTreesTest` links every program on the NVIDIA driver and Mesa. Dev: `devPlantAoView=1|2`, `devPlantAoAlternate`. Rigs: `harness/realtrees/look.sh`, `cost.sh`
(`KEY=plantAo|plantLight`, `--prop gpuSections=false` for frame times).
