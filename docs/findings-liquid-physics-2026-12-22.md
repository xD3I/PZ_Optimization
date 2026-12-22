# Liquid blood and rain (2026-12-22)

`liquidBlood`, `liquidRain`, `liquidGround` (`pzopt.Liquid`), all off by default, live, Windows / Linux with OpenGL 4.3 (off on macOS).
The edits of game classes are in `override-edits.md`, "Liquid blood and rain". The maintainer picked the FLIP solver; the other
choices below are the defaults that go with it.

## What was built

| Part | Variants (key) | Default |
|---|---|---|
| Blood in the air | `drops` (ballistic), `sph`, `pbf`, `mpm`, `flip` | `flip`: 120 Hz steps, 112 x 112 x 96 grid, only the 4³ bricks that hold liquid |
| Blood on surfaces | `stain`, `film` (thin film), `pipes`, `lbm` | `film`: 64 x 64 texels a square and face, pages in a 2048² atlas |
| How drops are drawn | `sprites`, `surface`, `metaballs`, `march`, `aniso` | `aniso`: ellipsoids stretched along the flow, smoothed in screen space |
| Rain | `drops`, `splash`, `full` | `full`: falling drops, crowns, drops off edges |
| Water on the ground | off / on | shallow water, 8 texels a square over 64 x 64 squares |

Blood lands on floors, walls, furniture, doors (open and shut keep their own), windows (seen through the glass), bushes, low plants
and cars. Trees and vines on walls are not included. Furniture, doors and plants take their shape from the game's depth maps.

## Cost (GPU us a frame, while blood is thrown)

| Scene | Before the speed-ups | After (build 11) |
|---|---|---|
| Desktop 5120x2160, FLIP blood, rainy scene | 453 | 265 |
| Desktop, blood + full rain + ground water | 1078 | 271 |
| Flip laptop, blood | 1634 | 2049 (build 13: about 1210) |
| Flip laptop, blood + full rain + ground water | 4861 | 2049 (build 13, another moment of the rain: about 1670) |

The ground water costs by how much of it is on the screen: 26 us in the first minute of a shower (almost no puddles), 137 us with the
puddles pinned at 80 % (`puddles=0.8`). Switched on in the middle of a game, the first splash waits for the shaders once (up to 0.8 s
the first time after an update, then from the driver's cache); on when the world loads, that happens behind the loading screen.

The four variants of the film differ by less than 20 us; the solvers with `aniso` cost 0.45 (flip), 0.48 (mpm), 0.51 (pbf) and
0.56 ms (sph) before the speed-ups. The first splash was a 70 ms frame (programs, buffers); a hidden splash while the world loads
(`LiquidGpu.rehearse`) brings the slowest simulation frame to 1.5 ms.

What made it faster:

- smoothing and drawing only the screen tiles that hold drops; the ellipsoids kept while no step ran (particles 254 -> 51 us);
- pressure solved in shared memory, 6 rounds of 2 sweeps for 24 half sweeps, equal residual (lab, flip: 69 -> 19 us);
- a hash table sized by the particles; film steps no faster than the solver;
- ground water: the bed and the raindrops' rings in textures instead of noise a pixel; squares without water not drawn. The lab picture
  with and without that skip is the same at three water levels (0 to 3 pixels' worth of difference);
- blood on surfaces: a page keeps a bit for each of its 8 x 8 blocks; the step and the picture leave out the empty ones (lab, flip:
  step 117 -> 100 us, draw 274 -> 98 us).

## Traps

- AMD: a shader that samples the attached scene depth makes the driver decompress it. Furniture blood is drawn there in a second pass
  with `gl_FragDepth`; the depth is sampled only near a door or window (`LiquidGpu.ownDepth`).
- A section of `gpuSections` for each pass: `--prop devLiquidPasses=true` (`liquid><the pass before it>.<variant>`).
- A rain run at the start of a shower has almost no puddles: `--flag puddles=0.8` for a picture of the ground water.
- `rehearse` wipes the blood: only when `Liquid.idle()`.

## Rigs

- `harness/liquid-lab.sh <out> solver=flip film=film surface=aniso scene=pour|head|table [ground=mm] [time=1]`: offline, no game;
  `harness/liquid-lab-flip.sh` runs it on the laptop.
- `harness/liquid-run.sh <label> <seconds> <variants> ...`: the game through the queue; `liquid_where=out|car|...`;
  `harness/liquid-cost.py <run>` for the cost, `harness/liquid-clips.py` + `liquid-encode.sh` for the clips.
- `tests/pzopt/LiquidLinkTest.java`: every program links on NVIDIA and Mesa.

## Wind (2026-12-22 afternoon, `liquidWindPct`, default 100, live)

One wind for all of it (`Liquid.wind`): the climate's speed × 0.4 at head height (at most 14 squares a second), towards the side the
grass leans to (the sign of the game's wind angle), with foliage sway's own gust field (`Sway.gusts`, the same 32 x 32 noise and
drift; it runs here when the sway is off). `LiquidGlsl.WIND` / `GUST`:

| What | How |
|---|---|
| Drops in the air | quadratic drag against the moving air, small drops drift further; inside a body of liquid (FLIP `rel`, MPM density) none |
| Where | outdoor squares only; 0.15 / 0.4 / 0.65 of it one, two, three squares behind a wall; 0.35 at the ground to 1.1 overhead |
| Rain, splashes | slant with the gusts (at most ~40 degrees), the splash droplets are carried along |
| Blood on a surface | the wind's shear as a slope on the film (thin films move, deep pools hardly), dries up to twice as fast; not on furniture or plants |
| Ground water | leans downwind, ripples run downwind, a gust draws a darker patch over it |

Lab, flip GPU, calm against 11 squares a second: simulation 431 -> 443 us, film draw 55 -> 57, particles 69 -> 70.
Rig: lab `wind=<squares a second, negative: the other way>`; in game `--flag wind= --flag wind_angle=`, the sixth part of a
`liquid_variants` entry is `liquidWindPct`, `liquid_where=here` stays where the run starts.

## Lawns (2026-12-22)

A square whose floor has the game's `grassFloor` property (cell bit 27): blood does not cover the blades, it tints them (the picture
under it times a red, so every blade and its shading stays), thicker blood reaches further up (`blades()` in `LiquidDrawGlsl`, upright
streaks at the place), only a pool deeper than ~1 cm closes over them; the ground water shows between the blades. Checked on the real
grass (`grassReal`, the peer session's tree merged into a throwaway worktree, runs lg-dry4 / lg-rain4). 5K desktop, while capturing:
blood 149 us without the wind, 166 with it; with full rain and ground water 316 / 337 us. The game's own painted grass: untested.

## Snow (2026-12-22)

A square the game draws under snow (`FBORenderSnow.gridSquareIsSnow`, cell bit 28; whole snow tiles only, a patch's edge counts as
bare): blood soaks in within half a second, creeps on between the grains for ~6 s past 0.35 mm (`fresh` in the film's fourth channel),
does not run, pool or drain; drawn as light through red snow (pink where thin), grainy, with a shaded hollow. Falling snow covers a
stain (`liquidWashPct`; heavy snow: about a minute). No ground water while snow lies. Run lq-snow15 (`--flag season=winter --flag snow=100`).

## Reflections in puddles and in the ground water (a fault of the released feature)

With `reflections` on, neither the game's puddles nor the ground water mirrored any building; only the character was mirrored
(the moving-object pass). Runs lq-r1 (only `reflections=true`, no liquid) and lq-r2 (+ `pixelLight`) showed the same, so it was
neither the liquid nor another enhancement. The trace (`devSsrTrace`, now with the count of the keys a composite wrote and a
picture of them, `Zomboid/pzopt-ssrkeys.png`) showed why: `Ssr.frameStart` sized the hash from `Core.getOffscreenWidth(0)`, which
is the screen times the zoom. Zoomed in to 0.5 that is 2560x1080 while the composite's viewport is the whole 5120x2160 screen, so
only the bottom left quarter kept its keys. The hash only grows, so the first zoom out to 1 or more repaired it for the rest of
the session: only a session that starts zoomed in shows the fault. Fixed: at least the screen's size. Also fixed: with more than
64 chunks changing their puddle squares in one frame, those beyond the 64th were marked done without reaching the square map.
After the fix (lq-r5, in-run on / off) the wet pavement mirrors the wall, doors, hedge and lamp post: 13.5 % of the picture
differs with reflections on, 3.3 % before (rain rings and the character).

## Flip in game, 15 W cap, balanced profile (the numbers to use)

All flip numbers before 16:20 on 2026-12-22 were taken in the power-saver profile. lq-amd5 (mean 15.0 W, max 15.5): blood alone
1.05 ms a frame, blood + full rain + ground water 1.13 ms. By pass (lq-amd6, the sections add some cost of their own): the
stretch of the drops (`aniso`) 170-250 us on frames that run it, p95 0.54-0.68 ms, max 1.8.

`aniso` made faster (flip lab, old and new by turns, 3 rounds; pictures and volumes the same): a cell is sampled evenly at 8 of
its particles, a particle counts in the cell it lies in instead of a list of cells seen (pour 152 -> 104 us, a blow 30 -> 22), and
the threads go through the particles in the table's order (about 5 % more, against the other passes).

## Wet bodies, clothes, animals and weapons (`liquidBodies`, `pzopt.LiquidBody`)

Rain: a soak value per character (0 to 1 in ~25 s of full rain, dry again in ~150 s under a roof), drawn from the top down in
streaks: darker, a little more colour, a sheen from the lights. Blood: a blow's drops are followed on the CPU (18 a wound) against
capsules round the bones of everybody within 2.6 squares; where one lands it leaves a patch kept in the **rest pose** (inverse of the
bone's skinning matrix), so the same numbers hold for skin, clothes and hair and for any pose, ragdolls included. A patch runs down
along gravity turned into the rest pose, dries (`liquidDrySeconds`), is rinsed by rain. What is held has patches in its mesh space; the
render thread leaves the matrix it drew the item with. The game's own rise of a weapon's blood level puts blood on the end far from the
grip. Drops fall as particles of the solver from hands, chin, knees, and from the lower end of a weapon. A corpse is drawn once into
the game's atlas with its patches, and again when enough has dried or washed off (at most one corpse every 0.25 s).

Traps:
- A wound's place is in the middle of the body: a patch must be moved out to the surface, and its distance measured along the surface
  (the way out is kept per patch), as the capsule is not the mesh.
- 12 patches were too few: a blow brings about eight, three blows wiped the ones in view. 24, merged where they overlap, the faintest
  goes first.
- Below ~5 cm a patch is 2 to 3 pixels at zoom 0.5 and cannot be seen.
- `util/math.h` of the game declares `max(float, float)`: that hides every other `max` in the shader (NVIDIA: C7623).
- The horde batch has its own program: the rain goes into the free `misc.w` of its record, only bodies with blood are drawn singly.
- Animals (and zombies) behind the player's back are not drawn: a rig must turn the player towards them.
- A class the tests load must not hand an `IsoPlayer` to a method that takes an `IsoGameCharacter` (the verifier then loads the signed
  jar's classes): such lines sit in the nested class `Near`.

Rigs: `--flag liquid_body=player|animal`, `liquid_weapon=Base.Axe`, `liquid_face=SE`; `harness/ragdoll-rig.sh` for ragdolls. Tests:
`LiquidBodyTest` (rest pose there and back, 18 links with NVIDIA and Mesa).

Not covered: a weapon on the back or on the ground shows only the rain or nothing; far zombies drawn from the atlas stay dry; nothing
of it is saved.

Cost of `liquidBodies` (on / off four times within a run, 5120x2160, uncapped): 150 zombies in the rain, none bloody: 0 +- 0.02 ms; 60
zombies round the player in the rain, every one with blood on it (each drawn on its own): +0.05 ms, 3 % (desktop). The flip at 15 W: the
same scene -1 to +12 %, not told from the run's own drift.

## Two faults the last checks found (2026-12-22 evening, fixed)

- Rain in front of indoor rooms: the drops end on the roof, which is not drawn while the player is inside. A room whose upper floor or
  roof is hidden carries a bit in the map's words (`OPENED`, renewed at once when `FBORenderCutaways` opens or closes a building); a drop
  is left out when the look past it goes down through such a room (3 squares back a level). Roof runoff of an open building stops.
- Split screen: `cur` was the first player's only, the second saw no liquid while the game's own splats were held back. The liquid is
  stepped once and drawn in every view (`Frame(Frame)`, `Params.viewed`). The map stays round the first player: a wound outside it is
  left to the game. Rig: `--flag liquid_split=true`.
