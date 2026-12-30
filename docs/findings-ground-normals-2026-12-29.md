# Streets and sidewalks with depth (`groundNormals`), 2026-12-29

Worktree `~/pzopt-wt/ground-normals`, branch `ground-normals` from 2fe9dbd7. Class `pzopt.GroundNormals`, hooks in `ReliefAux`, `Ground`,
`GroundBake`, `GroundTiles`. Off by default, live, needs `relief`. No override class touched. `groundNormalsPct` = depth, `groundCracksPct`
(0-200, default 100) = how much of the ground has its cracks.

**Why.** Relief (`docs/findings-relief-2026-09-30.md`) takes its slopes from the art. Offline on the game's tiles, 4-5 % of the paved relief's
variance is wider than 8 texels: grain, no shape. A made map laid on the world gives 14 % (road) / 26 % (sidewalk).

**How.** `ReliefAux`'s encode pass has a second program for chunk textures that hold asphalt or concrete at level 0
(`GroundBake.anySurface`): the map's slope along world x / y is added to the art's (its grain at 30 %, painted cracks kept) before the
nine-level code, so sun, moon, torch, headlights and lamps read it unchanged. A second pass inside the bake multiplies
the art by the light each spot keeps; it runs alone zoomed out past `reliefMaxZoom` (1.75; without it the street went flat there) and without
`sunShadows`.

**Second version (2026-12-30, maintainer: the streets lack the depth and micro AO of real concrete).** The first map only darkened cracks and
joints. Now stones, pits, chips and worn patches are in the heights, and the kept light is the map's own occlusion: horizons in eight
directions, 1-18 texels out, heights x 1.6 (`openness`), times the stones' tones (0-1.5, normalised to a mean of 1: no darker street).

| Part | What |
|---|---|
| Map | 6 layers of 1024 x 1024 over 8 x 8 squares, made at the menu by three low-priority threads (desktop 1.1 s, Mac 1.6-2.0, flip at 15 W 2.3-3.3; made in the world by one thread it took the flip 8 s, and the streets changed on screen): asphalt (stones of two sizes in worn tar, clustered pits, dips), concrete (chips, patches worn to the stones), crazed asphalt, asphalt cracks, concrete cracks, pebbles. 32 MB with mips |
| Amount | `groundCracksPct`: a slow noise against a threshold taken from its own quantiles: 200 = cracks everywhere, 100 = on half of the ground, 0 = none. Stones, pits and dips stay. The maintainer found the first version (now 200) too cracked, 2026-12-30 |
| Repeat | a slow noise read at a 42.4-square repeat fades the cracks (20-100 %) and places the crazed patches; before, those stood every 8 squares along a road |
| Surface | `GroundTiles.ASPHALT` / `CONCRETE` / `PEBBLES` in the class map's tone bits of paved squares. The older road / sidewalk flags do not tell them apart. Gravel by its material: Rosewood's tan sidewalk is the gravel tile, pebbles suit both |
| No slabs | the first concrete had joints every 2 squares: on parking lots they read as grid lines over the painted bays (maintainer, 2026-12-30). Now one poured sheet, cracks across it |
| Left out | pavers and flagstones (painted joints), level != 0 by the texel's depth, coloured texels on top (grass, dirt: saturation 0.22-0.34, pebbles 0.34-0.5) |
| Snow | the map fades out between 0 and 40 % snow on the ground |

## Measured (desktop, RTX 4090, 5120x2160, uncapped)

| What | Off | On | Runs |
|---|---|---|---|
| 120 km/h through Rosewood, zoom 1, two runs each | 825.2, 831.2 fps; 1 %-low 220, 221 | 829.6, 828.9 fps; 1 %-low 228, 226 | `gn-dr-off1/2`, `gn-dr-on1/2` |
| Relief encode a bake, mean of 11,100 bakes (paved or not) | 17.1, 17.1 us | 23.4, 23.9 us | same |
| The same drive with the crack amount (default 100), 2026-12-30 | 829.1, 840.3 fps; 1 %-low 213, 240 | 832.2, 829.8 fps; 1 %-low 227, 220 | `gn-dr2-off1/2`, `gn-dr2-on1/2` |
| Relief encode a bake there | 16.8, 16.7 us | 26.4, 25.0 us | same |
| The same drive, second version | 839.3, 834.6 fps; 1 %-low 245, 234 | 828.0, 839.5 fps; 1 %-low 222, 235 | `gn-dr3-off1/2`, `gn-dr3-on1/2` |
| Relief encode + shade a bake there | 17.7, 16.8 us | 25.5, 26.9 us | same |
| Standing, on / off every 5 s | | -8 us a frame median (+7 +- 20 mean): noise | `gn-day1` |

Pictures (off left, on right): `docs/media/ground-normals-evening-torch-off-on.jpg` (19:00; torch at 01:00; zoom 2 at 17:00; `gn-m19`, `gn-mn`,
`gn-z2b`), without sun shadows `gn-nosun`. `docs/media/ground-normals-cracks-200-100-50.jpg` is the first version's crack amount. Tests: `GroundNormalsTest` (surfaces, a seamless map, 3 programs on NVIDIA and Mesa); whole suite 276 passed.

## AMD and Mac (2026-12-30)

`docs/media/ground-normals-desktop-amd-mac.jpg` (rows: desktop, flip = Radeon 890M / Mesa 26.3.3, Mac = M1 Pro / GL 4.1 core; 19:00, zoom 2): the same picture.
Mac without a texture barrier: no artefact seen. 120 km/h drive, frame mean, two runs each: Mac off 6.8, 6.8 ms, on 7.0, 6.9 (`mac-gn-mac-dr-*`, build before the slab grid went).
Flip (15 W, power-saver), final build, five on / off pairs (`flip-gn2-flip-dr-*`): mean of the runs off 4.44 ms, on 4.74 ms (off 4.2-4.6, on 4.6-4.9); fps off 225.7, on 211.1 (-6.5 %);
p99 off 17.9-20.1, on 19.1-21.6 ms. The encode + kept-light pass goes from 172 to 291 us a bake; the composite 91 -> 100 us a frame.

Headlights (desktop, 01:00, 20 km/h, `gnf-car2-{off,on}`): stones and cracks show in the beam; the console has the same 21 error lines with the key off.

## The clip

`docs/media/street-depth.avif`: evening walk, flashlight, headlights, each filmed twice (`gnf-{walk,torch,car2}-{off,on}`, `devCapture` crop 1:1) and wiped off / on by
`harness/ground/promo.py`, which pairs the pictures by route start and lines up the ground of the walk (about 1 px left over). Both sides have Relief, Sun shadows and
Per-pixel lighting on, so the captions say SETTING OFF / SETTING ON, not STOCK / ENHANCED.

## Open

- Not run on Windows.
- Without `pixelLight` the colour mask reads lit colours: a strongly coloured lamp fades the map round it (not looked at).
- The drive was measured at zoom 1, not zoomed out (the shade pass there is newer). Country gravel not looked at. Dirt has no layer yet; wet streets do not use the slopes.
