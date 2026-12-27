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
and cars. Trees and vines on walls take it where they are drawn as models (`docs/findings-real-trees-2026-12-24.md`), their pictures do not. Furniture, doors and plants take their shape from the game's depth maps.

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

Not covered: a weapon on the back or on the ground shows only the rain or nothing; far zombies drawn from the atlas stay dry. (Saved
since 2026-12-23: below.)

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

## Three faults seen in the promo footage (after release 31f2f4c0)

- **A ring of black and white pixels round a fire hydrant.** Furniture took blood wherever its depth map is, and a map can be
  wider than the picture (the hydrant's foot and its painted shadow). `Liquid.layer(n, cut)` now cuts the map by the picture
  as the plants' skins are cut: any alpha from 0.05 counts, except dark see-through pixels (a shadow). Doors and windows are
  not cut, a pane is see-through and still takes blood.
- **No blood under a wall vent.** A small thing on a wall can carry the whole wall's depth map; the game lays its own splats
  on that wall square by that map, up to 0.17 before the wall's face, and hid ours. World bit 30 (`PLATED`) marks such
  squares; there the wall's film is drawn 0.37 instead of 0.25 forward.
- **Fine lines in deep pools.** The levelling step was limited to 0.2 of the pressure difference, which is stable only
  without surface tension: with it a checkerboard (rows on the screen) is pushed 1 + 8 ten = 2 times as hard, a factor of 3.2
  a step where 2 is the limit. The limit is now 0.2 / (1 + 8 ten). Striped share of the red picture after 29.5 s: 20 % before,
  2.4 % after. Pools level a little slower, volumes are the same (lab: 334 ml against 335 after 26 s).

Runs lqp-o3 (release), lqp-h1 .. h4, the scene of `harness/liquid-promo`.

## Fences, walls and small drops (2026-12-22 night, released 2026-12-23)

- **Fences counted as walls a storey high** (the maintainer's screenshot: blood standing in the air over a wire fence). The map took
  `collideN` / `collideW` for a wall. Now each sprite is measured once from its mask (`Liquid.shape`): under 80 % filled it is
  see-through (`OPENN` / `OPENW` without the wall's bit: drops, pools, wind and water pass), else closed up to its height (word 2, bits
  28-31, fifteenths of a level), at full height a wall as before. The blood goes on the picture itself, through the doors' skins; a drop is
  caught by as much of a texel as is drawn. Gates and player-built fences too. A tall fence the cutaway takes away takes its blood with it.
- **Log walls showed almost no blood** (old): their face stands 0.34-0.40 before the edge, the film was drawn at 0.25. `TileDepthFix.stand`
  measures each map when it loads; bit 31 (`PROUD`) draws the wall's film at 0.33, with `PLATED` at 0.52.
- **A pale line along the foot of walls** (old): the tiles paint the foot 3 (west) to 4.5 px (north) below the edge. The wall's quad goes down there.
- **A dashed black line on a wall in Rosewood**: not the liquid, `translucentTilesInChunkTexture` (on by default). The electricity meter
  is a Translucent tile; baked in its square's turn it wrote depth for its faint first pixel column, and the next square's wall failed the
  depth test there. The bake now draws a level's Translucent tiles last, as stock does (`FBORenderCell.pzoptLate`).
- **The game's own splats on walls** under the liquid: only the floor's were held back. `IsoGridSquare.DoSplat` asks `Liquid.holdWall` now.
  Blood from before stays (479 of 479 splats through the switch and four blows), saved ones are back after a reload. All come back when
  the film ends (they stayed hidden up to a minute longer).
- **Small flying drops nearly black**: a lone particle is drawn wider and longer than its liquid, and all of that depth counted as blood.
  Now as deep as its volume; near a stream as before. Median (56,0,0) -> (153,6,4) by day. Clumps are 10 % (day) to 20 % (night)
  brighter, mostly at the outline: `30.0, 90.0` in `SURF_F`.
- **A clean rim beside a hydrant's foot**: the painted shadow writes depth before the floor's blood (4,344 of 11,302 sprites have such
  pixels). The skins know those pixels, the floor's film is drawn there once more at the shadow's depth, in a pass that ran anyway.

A skin's alpha holds three states of its four px (drawn, shadow, empty; base 3) and 128 where any is drawn: `LiquidGlsl.TEXEL`.

Cost on the flip, all liquid passes: fences without blood nothing, one bloody solid fence +18 us, one wire fence +80 us (blood on both sides),
14 bloody fence squares about +200 us. The merged tree: audit and the whole test suite pass; runs liqm-fence / liqm-hyd on the flip
and on the 4090 with HDR and pixelLight; the cost of the merged tree was not measured. Pictures: `clips/fixes/`.

Rigs: `liquid_where=fence` with `liquid_fences=` (`door:`, `thump:`), `liquid_side=W`, `liquid_cut=S`; `liquid_walls`, `liquid_keep`, `liquid_shift=dx,dy`.

## The blood stays, and is saved (2026-12-23, `liquidPersist`)

Before, the film ended about seven minutes after the last wound, the game's splats came back in its place, and nothing of it was in a save.
Now (single player, on by default) dried blood stays until rain or cleaning takes it, and is there again after loading or coming back.

- **On disk**: `<save>/pzopt/liquid/`, one file a region of 64 x 64 squares, one deflated record a page (a square's floor, a wall, a half of a
  piece of furniture, a door or window shut or open), `state.bin` for bodies and the ground's wet. 50-80 pages of a heavily bloody room: 130-150 kB.
  Checksums; written to a temporary file and renamed; a torn file is left out. The game's own files are as they were: without the mod
  its splats show.
- **While playing** (`LiquidKeep`): twice a second the page table comes back over a fence, pages that came to rest are copied to the store,
  those over 28 squares away leave the GPU, those within 24 come back. Splats are held only where the liquid is there.
- **On loading**, pages are aged by the game hours that passed: wet blood dries into its stain, rain since then has washed it.
- **Saving**: leaving the game waits for the GPU's last changes (5-14 ms). The running save every half minute writes what the store has, up
  to a few seconds old. Drops in the air are not saved.
- **Bodies**: the player by name, items by id, zombies and corpses by place and outfit.

Two bugs that showed only when the player left and came back:

- The map of squares on the GPU is 60 x 60 and wraps at 64: film outside it was stepped against other squares' walls and floors and lost its
  blood. `LIST` leaves pages outside the map, or on a square not known yet, as they are.
- `FILM_V` drew nothing over 40 squares from the anchor, and a drip from the bloody player far off had moved the anchor there. It goes by the map
  now, and the anchor follows the player.

Blood that ran down an upper wall onto a floor that is not there (no floor on that square) is not brought back.

Rigs: `harness/liquid-lab.sh <out> scene=wall reload=6 t=0.6,3,6,8` (store, wipe, load, clean, without the game); in the game `liquid_keep=true` with
the steps `stay`, `away`, `clean`, `--keep-save` and then `--resume-from <run>`.

In rain every wet page changes all the time and was read back again and again (570 a second); a page that keeps changing is read at most every
8 s now, and one that held only clean water is not asked for again before that (run `lqk-rsave4`: 779 reads instead of 16,457).
Checked in rain too (`lqk-rsave4` / `lqk-rload4`): the same blood after loading, a little more washed off, puddles going on where they were.

### What a room full of blood costs, walking and zooming (2026-12-23, flip, run `lqk-prof4`)

A room of 82 squares, 157 wounds all over it (floor, walls, chairs, altar; 199-248 pages), the player walking round in it, the wheel going from
0.5 to 2.5 and back every 20 s. Uncapped, GPU 98-99 % busy in every step, so a frame is what the GPU needs. Mean of two steps each, taken
in turn in one run, the first 2 s of a step left out:

| | game's blood | liquid | |
|---|---|---|---|
| fps | 356 | 307 | -14 % |
| frame, mean | 2.81 ms | 3.25 ms | +0.44 |
| p99 / p99.9 | 5.03 / 8.29 ms | 5.02 / 8.78 ms | |
| worst frame | 20.8, 30.4 ms | 12.9, 20.9 ms | |
| liquid on the GPU | - | 600 us | film 469, simulation 84, doors 39 |
| liquid on the game thread | - | 64 us | |

While the blood is still running (the first 20 s after): 897 us on the GPU, 290 fps. By zoom, all liquid steps, the film alone: 1,167 us at 0.5, 839 at 0.75,
593 at 1.0, 361 at 1.5, 255 at 2.0, 226 at 2.5: it goes by the bloody pixels on screen. No zoom step stands out in the frame times.

Tried and taken out: testing whether a furniture pixel is seen before its nine film reads (`lqk-prof5`, other random blood): film 477 us against 469,
303 fps against 307. The cost is the blood that is seen, not what is hidden; less needs a cheaper surface or lighting, which changes the look.

Rig: `liquid_keep=true`, steps `flood`, `walk`, `walkstock`; read with `harness/liquid-prof.py <run>`.

## How much blood: `liquidBloodPct` (2026-12-23)

The maintainer's choice: the default is half of what it was, 100 % now; the amount of the first releases is 200 %. `liquidBloodPct` takes the place of
`liquidAmountPct`, whose 50 / 100 / 150 / 200 are 100 / 200 / 300 / 400 now; a saved or imported choice is carried over (`UserOptions.renamed`).
Below 200 % a wound has fewer and shorter jets with exactly that share of the blood (`LiquidAmountTest`: 25 % gives 0.136 of 200 %, 100 % gives 0.505);
the old formula never went below two jets. The bleeding onto the floor, which had no amount before, and the spots on bodies follow it as well.
Same 22 wounds on the flip (`lqa-25`, `-100`, `-200`): 3,178, 11,304 and 24,792 particles. The costs above are all from the old default, today's 200 %.

## Flaws: what is known (2026-12-22)

In the first release (31f2f4c0), fixed in the release of 2026-12-23: the two sections above.

Still open:

- **A ragged half-built wooden wall and toilet partitions** take blood in their gaps / over their top edge: they count as full walls.
- In multiplayer, or with `liquidPersist` off: a held splat comes back 480 s after it was laid, the film may still be there.
- A fence on the same square as a door or window shares its skin: its blood goes while that stands open or broken.
- About one pale pixel can stay at a hydrant's foot; a painted shadow that reaches onto the next square still hides the blood.
- Not tried: real kills at a fence, split screen, fences on upper floors.

Limits, by design or not done:

- The pictures of trees and wall vines take no blood; as models (`realTrees`, `realVines`) they do, on the ground floor.
- macOS keeps the game's blood and rain (no OpenGL 4.3); split screen keeps the game's rain and puddles, its blood is liquid
  round the first player only.
- Zombies far enough to be drawn as flat pictures stay dry.
- The new blood on a weapon does not show on the back or on the ground.
- Not tested on Windows. The cost of 60 bloody zombies on the flip is not told from its drift.

## Players shot by players in multiplayer (2026-12-23)

- The game throws gore (`CombatManager.splash`, what `Liquid.giblet` hangs on) for zombies only: both call sites, the shooter's
  `attackCollisionCheck` and every client's `Hit.process`, leave out an `IsoPlayer`. A player who is hit only gets three
  `splatBloodFloorBig` on each client (`IsoPlayer.hitConsequences`), so the liquid leaked a little at the feet: no jet, nothing on
  the body. `Liquid.hit` makes the wound there, once a hit on every client in range (they all run it from the same packet).
- The hit that kills (run `lmp-pvp4`, shooter's client): its own wound like any hit, then the game's death splatter 1.7 s later while
  the victim falls (8 pieces, one burst). Should a splatter arrive just before the hit (`GameClient.receiveBloodSplatter`), `hit`
  leaves that one alone; the run did not take that branch. A victim in a car gets the stock blood only.
- Rig: `harness/mp/pvp-mp.sh` (stock server, two clients, `pzopt.PvpRig`), harness/CLAUDE.md.

# Next step (2026-12-23): washing, street streams, rivers and pools

Three agents, one worktree each, merged in `liquid-next`. The edits of game classes and the rigs' flags are in `override-edits.md` and
`harness/CLAUDE.md`. Runs named here are in the worktrees `liquid-wash`, `liquid-rivers`, `liquid-waters`.
Last check of the merged tree, on the hair release be12b170: `lqn-final` in `liquid-next` (pond, clear and storm, water on / off / stock: the ground around it is the same).

## Washing (`pzopt.LiquidWash`, part of `liquidBodies`)

- It watches the game's own blood values of the player's body, garments, bags and held things ten times a second. When one falls, the patches
  there fall by the same share. So Lua actions, washing machines, mods and server packets all count, and no Lua is touched.
- A patch belongs to the outermost garment it fell on, or to the skin, and comes off and on with it. Saved so (`LiquidBodySave` version -2).
- Where a patch lies and the game counts no blood, 1/255 is written there so that the game offers to wash it (single player only).
- A washed part pushes its neighbours' patches off itself, or a washed face stays red from the jacket. Price: the jacket's upper chest gets lighter.
- Cost: 0.5-0.6 us a frame on the game thread (desktop), 2.5-3.2 us (flip).
- Cars: the liquid keeps no blood there, it writes the game's `setBloodIntensity`, which `ISWashVehicle` lowers (read, not run).
- Not run: multiplayer, split screen, the washing machine. Runs lqwash3, lqwash4 (reload), lqwash5 (hood), lqwashf3 (AMD).

## Street streams (`liquidStreams`, on, acts with `liquidGround`; `pzopt.LiquidRivers`, `LiquidStreets`)

- The map is flat, so the fall is made up from a square's place and its tiles: a crowned road falls to its kerbs and south (world +y, the
  maintainer: "for simplicity, the rivers should all flow south"; `SOUTH_X`, `SOUTH_Y`). An east-west street falls to its south kerb.
- Drains are the grates and manholes of `street_decoration_01`. Past one, the stream starts again from the rain.
- 0.21 squares a second at 8 mm, 0.32 at 18 mm; a thin line 90 s after the rain, almost nothing at 150 s. Blood on a dry road creeps the same way.
- Lab: 0.2 % of the water lost a minute in a closed box. Off the street the dry picture is identical to the release.
- Cost (5120x2160, on / off within a run): ground water draw 82 us against 63, game thread +1-2 us (`rvcost2`).
- The water goes on over a square with a slanting kerb up to the kerb itself (2026-12-27; it ended along the squares, a saw in every bend). The field ends 32 squares from the player, faded out over its last four.
- Not run: cars and feet in a stream, wind, snow, multiplayer, split screen, save.

## Rivers, lakes, ponds, pools (`liquidWaters`, off by default, live; `pzopt.LiquidWaters*`)

- Squares with the game's `water` flag (tiles `blends_natural_02_0, 5, 6, 7`) are deep cells of the puddles' field. The game's water pass still
  draws them, with the field's waves and blood in its shader. Swimming pools use the same tiles.
- Rivers run south at 0.5 squares a second (`LiquidWatersGlsl.CURRENT_X/Y`), the blood leaves at the south bank. Pools, ponds and lakes stand
  still, blood fades 1 % a second as in puddles and is saved. `LiquidWaters.taint(x, y, z, litres)`; washing at the water tints it, at most 0.35 l.
- Cost at a river (`wt-cost2`, 5120x2160, GPU us, stock / new): zoom 1 388 / 157, zoom 2.5 416 / 176, zoom 0.5 396 / 144, storm 426 / 255. The
  field's step is about 37 us, 60 times a second. Game thread 8-14 us (desktop), 50-120 (flip).
- Not done: fountains, wells, pumps, tanks, sewer tiles, baths, sinks, barrels, troughs.
- Limits: one player on the screen, one level at a time, no puddles on piers over water, blood does not come out on the other side of a bridge,
  a river's blood is not saved, macOS keeps the game's water. Not run: multiplayer, HDR, animals / zombies / cars in the water.
- Traps: a current multiplies blood where the bed deepens unless the blood's share is carried, not its amount; at high frame rates small
  amounts were lost to rounding; a river beside a bridge must be told from a pond by its whole surface, not by the piece in view.
- Reading pictures: a "stock" step with `puddles=0.8` shows the game's puddles as a grey film over all grass; that is not the water.
- A square of straight waves round a pier (maintainer's clips, Riverside, 2026-12-23): the simulated window moves with the player, and for a
  moment the rows of river it reached counted as water that is not simulated, which takes what comes: the river beside them ran out into it
  and sent a straight wave through the picture for about 3 s, at every step. Deep water never drains there now (`LiquidGroundGlsl.STEP`).
  Runs `pier-before2`, `pier-after` (lines) against `pier-fix2` (none), flip, `build/pier.sh`. The wind was suspected first and is not it: the field is empty at 0.8.
- The picture's current also runs at one pace from bank to bank now; before, it slowed to nothing over the last two squares beside a pier.

# Vehicles (2026-12-23, `liquidCars`, off by default, live; `pzopt.LiquidCars*`)

Blood lands on vehicles, runs down them, is blown back while they drive, drips off their edges onto the ground; rain beads and streaks on the
body and washes the blood off. With `liquidBlood` and / or `liquidRain`; not on macOS. How it is built: `docs/override-edits.md`, "Vehicles in the liquid".

- The film is a millimetre height on five height maps of the car's own mesh (top, sides, front, rear), 64 texels a metre, for the eight nearest cars.
- A saloon in the lab with about 1 l on it: in rain it is nearly clean after 50 s; dry, the runs stop and stay as stains.
- Checked offline on a saloon, a pickup (blood lies in its bed) and a covered pickup: `harness/liquid-lab.sh <out> scene=car [car=<fbx> skin=<png>] [speed=m/s] [soak=1 rain=0.15 drops=6000]`.
- In game: `harness/liquid-car-run.sh`.
- Cost in game (`lcars6r`, storm, six cars parked round the player, 5120x2160, RTX 4090, switched within the run, four stretches of 8 s): off 557 / 547 fps, on 550 / 544.
  Game thread 4.9 us a frame, render thread 1.5 us a car. In game: `lcars3` (blood), `lcars4r` (storm, blood thins and runs), `lcars7` (120 zombies in a car's way at 50 km/h).
- Open: whoever is run over leaves a long smear on the road and some blood on the roof and the windscreen, but next to none on the front (`lcars7`): the
  wound opens where the body is when the game reports the hit, and by then the car is over it (not proven).
- Limits: a car that loses its film (more than eight near) shows the game's own blood again; the film is not saved, the game's blood values are.
- Traps: a mesh still loading draws nothing without an error, so its map stayed empty for good (the bake waits for `mesh.isReady()` now, and is
  done again when the mesh changes). The film's flow was limited in two parts, pressure and pull, each on its own: the sum could turn against
  the side it was taken from and made liquid from nothing (65 m deep in 3 s); one limit for both now. A roof's smoothed normals can lean like a
  side's: the rain's pattern goes by the face.
