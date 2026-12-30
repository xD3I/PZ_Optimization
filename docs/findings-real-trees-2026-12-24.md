# Real trees: every tree of the game as a 3D model (2026-12-24)

Setting `realTrees` (Enhancements, "Real trees"), off by default, applies at once. The maintainer asked for all trees of the game remade with
[ProcThreeTree](https://github.com/SamG-Coder/ProcThreeTree) (TreeGen Studio, MIT), brought into the game as 3D models and moved by the same physics as real grass, liquid blood, liquid rain and hair.

## What it is

- 88 models: eleven kinds in eight sizes, three levels of detail, six seasons (bare, snow, spring blossom, two summers, autumn). Nothing of the game's pictures is in the files; they were
  only measured (height, outline, fullness, mean colours). `src/media/ui/pzopt/trees/PROVENANCE.txt`.
- Eight kinds are ProcThreeTree's own species. Hawthorn, silverbell and yellowwood are grown from its nearest relatives. The boughs of the three conifers are laid out by our script: its own did not
  give the game's tiers.
- Drawn by `pzopt.RealTrees` (instanced, once per view and frame) with the depth of the place each pixel stands at, so characters, walls and other trees hide them and are hidden by them correctly.
- The game still owns the tree: chopping, growing, wood, saves, fading near the player and in front of houses, black where the player does not see. A tree of a mod keeps its picture.

## How they move

The wind is `pzopt.Air`'s: one clock, one gust field, one shelter rule for blood, rain, hair, grass and trees.

- Stem: an oscillator per tree on the CPU (frequency falls with the root of the height, damping grows with leaves, wet and snowed-on trees are slower), pushed by the square of the wind.
- Boughs and leaves: in the vertex shader from the same gust field; leaves flutter about their twig, slowly (0.7 to 1.3 times a second, at most 15 % of a spray; at 2.2 to 3.9 and 30 % the maintainer found it too violent).
- An axe blow pushes the stem away, a character pushing past or a car shakes it, rain and snow weigh boughs down.
- The step does not depend on the frame rate (`RealTreesTest`: 30 and 500 fps agree).

## Cost

Rig: `harness/realtrees/parts.sh` (one run, one part left out at a time), standing in the dense wood at 9300,12900, zoom 1, no zombies.

| Flip (AMD, GPU-bound), ms a frame | Before the outlines | After |
|---|---|---|
| Real trees on (start / end of the run) | 11.2 / 9.5 | 4.9 / 4.0 |
| No leaves | 2.8 | 3.1 |
| Unseen (black) trees left out | 3.6 | 3.5 |
| No see-through passes | 6.5 | 3.4 |
| Models in place of the outlines | - | 10.6 |
| The game's pictures | 3.0 | 2.9 |

Vertices cost nothing; it was all leaf pixels, and nearly all of them on trees the player cannot see. The camera never turns, so such a tree needs one outline: its model is drawn once into a
192 x 384 mask (`GL_R8` array, 224 kept) and a bending strip shows it. The same strip is the faint rest of a tree in the see-through round.

### Final build (after the merge of 2abf81d9)

`harness/realtrees/cost.sh <label> 1`: same wood, zoom 1, clear, wind 0.5, the setting switched every 8 s within one run, three on / off pairs each; the base is this mod with the game's pictures.

| Machine | Pictures, ms (fps) | Real trees, ms (fps) | Difference, three pairs | Noise (median / max) |
|---|---|---|---|---|
| Desktop, 5120x2160 | 0.96 (1047) | 1.41 (709) | +0.45, +0.45, +0.46 | 0.003 / 0.004 |
| Flip | 2.89 (347) | 3.86 (259) | +0.86, +1.11, +0.98 | 0.13 / 0.34 |
| Mac | 4.23 (236) | 3.30 (303) | -0.81, -0.97, -1.06 | 0.27 / 0.38 |

p99 rises by 0.02 to 0.12 ms on the desktop, 1.1 to 1.7 on the flip, 0.2 to 1.1 on the Mac. The Mac is faster with the models in every pair, and was in the parts run before; why was not looked into.
Not measured on the final build: other zooms, driving, a horde in the wood.

## Real bushes

Setting `realBushes` (same section, off by default, applies at once): the game's sixteen bushes in two sizes, 32 models, 17 MB of video memory. Same clock, gusts and shelter as the trees.

- A bush belongs to no tile layer of its own in the game: it is painted into the ground's chunk picture. With the setting on it is taken out of there (`calculateObjectRenderLayer`) and drawn with the trees'
  batch in the translucent round. The game keeps the object: searching, removing, slowing down, saves.
- Someone walking through holds it aside and it swings back (`RealTrees.aside`, `passed`); 1,072 times in a 20 s walk through two bushes (`rb-walk3`).
- The pictures' bushes stand 7 px in front of the middle of their square: the models do too (`BUSH_FOOT`).
- Leaves are laid over the measured outline like shingles, a fifth of them behind: grown where the tool puts them, the crowns came out ragged. A bush's leaves are painted flatter than a crown's, so the shader's light on them is too.
- In the summer wood (`rb-summer4`) the four bushes round the player are within 4 to 11 % of the pictures' mean colour, highlights within 1 to 7 %.
- **Nothing was drawn at first:** with `tileRecordParallel` the recording threads reach the bushes before the frame's batch was made. `RealTrees.prepare` makes it before `TileRecord.startFrame` now.
- Cost, same rig as the trees' (`KEY=realBushes harness/realtrees/cost.sh`), trees as the game's pictures, three on / off pairs within one run:

| Machine | Pictures, ms (fps) | Real bushes, ms (fps) | Difference, three pairs | Noise (median / max) |
|---|---|---|---|---|
| Desktop, zoom 1, 327 bushes a frame | 0.97 (1027) | 1.02 (984) | +0.040, +0.041, +0.049 | 0.003 / 0.007 |
| Desktop, zoom 2.5, 1,691 bushes | 1.08 (925) | 1.17 (856) | +0.086, +0.079, +0.089 | 0.022 / 0.033 |
| Flip, zoom 1, 59 bushes | 2.98 (336) | 3.27 (306) | +0.35, +0.25, +0.32 | 0.10 / 0.32 |
| Mac, zoom 1, 65 bushes | 4.68 (214) | 5.13 (195) | +0.48, +0.10, +0.54 | 0.10 / 0.69 |

  p99 up to +0.06 ms on the desktop, +0.6 to +1.2 on the flip, +0.2 at most on the Mac. The Mac's runs drifted by more than the difference: read it as "at most half a millisecond".
- Weakest likeness: the blackberry (taller and more upright than the game's low, round one).

## Real crop fields

Setting `realCrops` (same section, off by default, applies at once): the fields' wheat, dead corn and dead soybeans (`vegetation_farm_01` 0-5, 32-39, 40-47), 22 models, 1 MB. The map has 1.94 million corn plants,
1.39 million soybeans and 59,000 wheat; the big fields have one on **every** square: about 3,000 in view at zoom 1 on the desktop, 11,000 at 2.5. Hay and straw keep their pictures.

- The first version (2026-12-24) was made by `packcrop.py` alone, because ProcThreeTree's crops looked like three crossed pictures; that is only its default detail. Since 2026-12-29 they are its own Bread Wheat, Maize and
  Soybean, grown with `detail: 'closeup'`: see "The crops, regrown" below. The costs here are the first version's; the triangle counts are about the same.
- First test with bush models standing in (corn field 8064,14064): +1.27 ms desktop, +2.7 at zoom 2.5, about +6 on the flip. Part by part (`rf-parts-*`): on the flip 6.2 of 6.9 ms were pixels, mostly of the cut-out
  leaf pictures; a third to a half was plants out of the player's sight; at zoom 2.5 the game thread was the limit.
- So: no pictures and no `discard` (a program of its own, `CROP_FRAGMENT`), and a black plant whose nine squares behind it hold only black plants is left out (`RealTrees.hidden`): half to two thirds of a field.
- **A lock per plant.** `Batch.outside` and `add` were `synchronized`; nine recording threads queued for it: 31 % and 12 % of the game thread in a zoomed-out field (`harness/realtrees/hot.py`). `outside` keeps
  nothing now, `add` takes the next free slot. Zoomed out +1.49 -> +0.18 ms. Trees and bushes go the same way; their cost was not measured again.

| Corn field, three on / off pairs in one run | Pictures, ms (fps) | Models, ms (fps) | Difference | Noise (median / max) |
|---|---|---|---|---|
| Desktop, zoom 1, 1,424 drawn | 0.85 (1181) | 1.03 (974) | +0.18, +0.18, +0.18 | 0.001 / 0.002 |
| Desktop, zoom 2.5, 4,417 drawn | 0.87 (1144) | 1.05 (949) | +0.14, +0.24, +0.16 | 0.008 / 0.030 |
| Flip, zoom 1, 394 drawn | 1.75 (572) | 2.37 (422) | +0.70, +0.58, +0.60 | 0.10 / 0.14 |
| Flip, zoom 2.5, 1,596 drawn | 2.7 (370) | 3.4 (295) | +0.60, +0.72, +0.86 | 0.64 / 0.91 (drifted: read it as "about the same as at zoom 1") |
| Mac, zoom 1, 421 drawn | 2.73 (366) | 3.03 (330) | +0.34, +0.30, +0.26 | 0.12 / 0.13 |

Switching it on costs one long frame while the pack is read and the view is baked again: 33 to 120 ms, 288 on the Mac.
- `vegetation_farm_01`'s densest chunk in the survey was a hay yard: the first cost runs stood in it and drew nothing. Look at the plant count (`real_trees=`) before the milliseconds.

## Ferns and wild flowers

Setting `realPlants`: `d_generic_1`'s sixteen ferns, `d_plants_1`'s 24 flower plants with their blooms, spring's shoots and autumn's remains; 56 models by `packplants.py`, no pictures. Checked beside the game's
pictures in spring, summer, autumn and snow (`rp-*`).

| Densest flower spot (7600,8496), three on / off pairs | Difference |
|---|---|
| Desktop, zoom 2.5, 6,054 plants, 493,000 triangles | +0.15, +0.15, +0.19 ms (1038 -> 868..902 fps) |
| Desktop, zoom 1 | +0.12 ms |
| Flip, zoom 1 | about +0.3 ms |
| Mac, zoom 1 | about +0.25 ms |

- **Zoomed out it cost 0.65-0.78 ms at first, none of it on the graphics card.** 58 % of the game thread was `DrawRecorder.splice`: the recording threads sent the flowers back (`TileRecord.deferReason`). The first
  guess, "cold" pictures, was wrong and its fix changed nothing. The run's own counters had the answer (`defer reasons: lightOrder=88620175`): flowers count as floor decals, and a decal on a square whose light was not
  read yet is deferred. Read the counters before guessing.

## Garden plants

Setting `realGarden`: `vegetation_ornamental_01`'s hedges, clipped bushes and flowerbeds, 36 models by `packgarden.py`. Clipped hedges hardly give in the wind. Flamingos and gnomes keep their pictures. Cost at a garden with
hedges, zoom 2.5, 977 plants: +0.04, +0.03, -0.01 ms.

- The first beds had few large pale blooms; the pictures are a carpet of small ones.
- Snow: a hedge's top is white in the pictures and stayed green on the models. Ferns and hedges take a stronger snow value (2) in `CROP_FRAGMENT`.

## Wall vines

Setting `realVines`: `f_wallvines_1`, bare, summer and autumn, four stages, 48 models by `packvines.py`: branches along the bare picture's middle lines, leaves where the picture has them. A vine is an attached sprite of
the wall and baked with it, so the bake leaves it out on the sides that stand and the model hangs there; a side cut away near the player keeps the picture, a vine on a window too.

Checked at 589,9450 in summer and snow (`rv-sum3`, `rv-win3`), and from inside a house whose near walls are cut away (`rv-cut`). Cost at zoom 2.5, 185 vines in view: -0.05, -0.08, -0.18 ms, noise 0.11 / 0.16: nothing measurable.

- **A map's wall often carries two vines, bare branches and the leaves over them.** The first version hid both pictures and drew one model: whole patches were missing. Compare whole walls, not one vine.

## The crops of the player's plots

Under `realCrops`: all 55 kinds in every stage, 397 models, 4 MB, by `packfarm.py`. The first version (2026-12-24, replaced on 2026-12-29, next section) traced each from its picture:

- The mounds are ridges as wide as the picture's. What grows on them is taken apart into patches of one colour (leaf, fruit, flower head: a small folded leaf each) and thin lines (stalks, blades: strips). Stakes come from the
  empty bed's picture. The colours are the vertices' own (the unused texture coordinates, 7 bits each).
- **Unhealthy, dying and dead are the same plant.** Those pictures have the healthy one's outline (overlap 1.0 at the median) in other colours, so one model carries a tint per state and each part how much of it it takes (a tomato
  stays red) and the last state it is there in. Players read a plot's health off these colours: compare all four states after every change.
- Leaves or blades: both ways are tried per picture and the nearer one kept; tall plants without stakes always get blades (as patches corn was confetti).

| A garden of 340 plots (`garden.py 7998 11180 1`), three on / off pairs | Difference | Noise (median / max) |
|---|---|---|
| Desktop, zoom 1, 166,000 triangles | +0.03, +0.03, +0.03 ms (944 -> 919 fps) | 0.003 / 0.009 |
| Desktop, zoom 2.5 | -0.09, 0.00, 0.00 ms | 0.010 / 0.199 |
| Flip, zoom 1 | +0.46, +0.53, +0.52 ms | 0.25 / 0.34 (drifted: 409 -> 505 fps with it off) |
| Mac, zoom 1 | +0.30, +0.25, +0.45 ms | 0.09 / 0.12 |

Looked at beside the pictures in all four states of health, zoom 1 and 0.5 (`rq-look`, `rq-near`); close up they are plainer than the pictures.

## Blood and rain on the plants

`pzopt.LiquidPlants` (game thread), `LiquidPlantsGpu` (render thread), `LiquidPlantsGlsl` (shaders). No setting of its own: it runs where a kind of plant is a model and `liquidBlood` or `liquidRain` is on.

- **What stands where.** The liquid's map of squares has one more word a square of the ground floor: height, width of the crown, where it begins, trunk radius, density, form (`RealTrees.shape` reads them off each model). A crown
  wider than its square is found from the squares under it.
- **Blood lands.** A drop that meets the trunk stops there; one that goes through a crown is caught by it, the likelier the farther it flies in it. The rest comes out on the other side.
- **Blood stays on its leaf.** Each of up to 192 plants with blood on it has a small picture of itself (64 x 128 cells, front and back apart, 19 MB together). The plant's vertices look it up by where they are at rest, so
  nothing computes the wind a second time.
- **It runs, falls off, dries, is washed.** Thick blood runs down, drops fall off leaves and the foot and land on the ground, the film dries dark over `liquidDrySeconds`, rain thins it and washes it off.
- **Rain.** With `liquidRain` only plants in the open get wet; under a crown fewer drops reach the ground, they end in the leaves with small droplets; drops go on falling off the leaves for about a minute after the rain.
- **Reaction.** A jet of blood nudges plants lower than 2.6 m that stand in its way: hardly to be seen, one pixel for a moment on a bush 1.7 squares away at zoom 0.5 (`ppush13`), closer up not measured; heavy rain makes them tremble. Trees and vines do not react: their movement is as it was.

Seen in game with the final build: clipped garden bushes take blood like the others (`hedge14`; a long hedge was not hit in that run), and single drops go on falling from the plants 2 to 24 s after the rain (`drip14`, rig flag
`liquid_rain_stop=S`: `weather=rain` ends S seconds in). The trembling in heavy rain was not looked at.

Cost, dense wood, the plants in the liquid against out of it (`devRealTrees=100`) every 8 s of one run (`wetcost.sh`), three pairs each:

| | Desktop, zoom 1 (650 fps) | Flip, zoom 1 (180-230 fps) |
|---|---|---|
| Dry, no blood | 0.00, 0.00, 0.00 ms (noise 0.003) | +0.61, -0.42, +0.02 ms (noise 0.35, the clock was still climbing) |
| Rain | 0.00, 0.00, +0.01 ms (noise 0.007) | +0.44, -0.29, -0.04 ms (noise 0.27) |
| Three blows into the plants every 8 s | +0.01, +0.02, +0.02 ms (noise 0.001) | +0.57, +0.04, +0.16 ms (noise 0.09; the first pair is the clock again) |

These were measured before the last changes to how much a vine and a trunk take and how far a jet pushes. Desktop, rain at zoom 2.5: +0.06, -0.04, -0.05 ms, noise 0.09. Runs `pc-desktop-*`, `flip-pc-flip-*` (blood: `pc-flip-blood2`; the first flip blood run had noise 0.45 and +0.94, -0.10, +0.62 ms).

Limits:

- The ground floor only: vines on upper floors take none. A bush and a vine on one square: only the bush.
- Blood on a plant is forgotten when the plant is more than about 30 squares away, and it is not in the save.
- A trunk's map cells are 6 cm wide on the biggest trees; streaks finer than that are a pattern, not flow.
- The pictures of trees and vines take no blood, those of low plants and bushes do as before. Not on macOS (no liquid there).

Mistakes: `live_set` writes its last value into the run's options file. A shared one (`build/empty-options.ini`) then held `devRealTrees=100` and four later runs (`ptree6`, `ptree7`, `pvine8`, `pgrass9`) showed clean plants. The rig's `N maps, wet ...` line is printed before the first blow: 0 there says nothing. `blood.sh` uses a file per label. Blood on a wall under a vine passed for blood on the vine until the leaves were looked at up close: it lay on the map's
front half and the leaves read the back one. The first bark was
painted solid: a trunk is only about seven cells wide, so what holds back which column decides whether it reads as runs.

## Kept as pictures

- **Potted plants and large stumps** (`vegetation_indoor_01`, `e_stumps_*`): modelled as a trial (54 models), not shipped. They stand still, the camera never goes round them, and a picture has more detail than its model.
- Trampled plots, twigs, stones, logs, fallen leaves, hay, straw: flat or still.
- The grass in street cracks (`d_streetcracks_1`) moves in the wind and would belong to real grass; not done.

## Mistakes worth knowing

- **Boulders vanished behind a faint tree.** The see-through part was drawn with the solid trees and wrote depth; what the game draws later in that pass and stands behind was hidden. It is drawn after the last level now and writes none.
- **Snow never showed.** The game does not give a tree its snowy sprite: it keeps the sprite and swaps the picture as it draws (`IsoObject.isUseSnowSprite`). The model reads that now.
- A leaf's rank of 32768 does not fit the 16-bit vertex field and turned the leaf into wood (stray bark squares in crowns).
- The JUMBOXL / JUMBOXXL suffix was cut one letter short: the two largest sizes stayed pictures. `RealTreesTest` holds the names now.
- A mean bark colour taken over the whole stem is far too light for a conifer: most of its stem is in the crown's shade. Measured below the crown.
- A `--prop realTrees=true` pins the key and `live_set` cannot switch it: rigs that compare in one run use `live_set` alone.

## Known gaps

- The bark colours of the last pack (holly and hemlock, measured below the crown) were checked against the pictures offline, not in a game capture.
- Close up, the hemlock has less contrast between light and dark needles than the game's picture.
- A tree drawn as a model is not in the ground's chunk pictures, so the baked sun shadows and ambient occlusion do not see it.
- Not on a Mac with `macGlCore` off.

## Rigs

`harness/realtrees/`: `sprites.py`, `bushes.py` (measure the game's pictures), `grow.mjs` (ProcThreeTree offline), `pack.py`, `packbush.py`, `packcrop.py`, `packplants.py`, `packgarden.py`, `packvines.py`, `packfarm.py` (fit and pack), `garden.py` (a test garden), `glview.py` / `compare.py` (models beside pictures without the game, with the
Java shader's text), `look.sh`, `cost.sh` (`KEY=realBushes` for the bushes), `parts.sh`, `shots.py`. `blood.sh` (blood thrown at a plant), `wetcost.sh` (what the liquid on them costs). Dev key `devRealTrees` 1-6, 100.

## Folded boughs in winter (2026-12-28)

Discord, 24 to 28 December (sweetcitrone, amirmiked12, jiopaba): white boughs lying out over the ground and folding back, in winter and autumn. It was the river birch of 5.9 m (size 5), and the fault was in the shipped file, not in the drawing.

- **Cause.** `grow.mjs` widens the wood band by band until the bare tree is as wide as the game's picture. A bough that leans towards the camera is seen in another band than the one it is widened in, so the fit never arrived and ran to its stop: 5 times under the crown, next to bands at 0.3. The factor also started abruptly at 0.6 of the crown's lower edge, and the outline limited the wood only above that edge.
- **How bad.** Wood reached 0.62 of the birch's height from its stem (the picture: 0.20). The same in small on eight other trees: river birch 6, hawthorn 1 and 5, redbud 1, dogwood 2, silverbell 3 and 7, holly 4. Milder elbows and loops on nearly all broadleaved trees: 6.3 % of the wood's length turned by more than 60 degrees from one ring to the next, 0 % as grown.
- **Fix.** One factor, evened out over the height and held within 1.8, faded in under the crown; the outline limits the wood at every height, as a cone under the crown. Now 0.5 % (the rest is mostly one 1.3 m maple), the birch reaches 0.20. Same number of vertices and triangles.
- **Also.** In the 22 largest trees one leaf had rank 0 and passed the test "rank above the season's share" on a bare tree: a black spot, if a bare tree is drawn together with one in leaf. Ranks start at 16 now.
- **Tools.** `GROW_LOG=1` prints the factors and the share of bent wood of every tree. The pipeline gives the shipped file byte for byte, so a change in it can be compared directly.
- **Not changed.** Bushes (checked: none reaches out like this), hemlock, holly and pine boughs (laid out by `pack.py`). Small broadleaved trees still have fewer twigs than the pictures.

## The crops, regrown (2026-12-29)

The traced crops were loose, angled patches close up: a cabbage was confetti, a corn leaf a smear. All 397 plot models and the 22 field models are now plants grown by ProcThreeTree 2.33.0, the tool of the trees and bushes.
The two files keep their format, so the game's side has no change.

- **`detail: 'closeup'` gives real geometry.** By default its crops are three crossed pictures; close up every leaf, stalk, grain and petal is a grid of its own. `growcrop.mjs` writes them out (39 species and fruit, young and full grown, four seeds each).
- **Corn** (`cropkinds.ARCH`). Pressed to the picture's width like the others, its long leaves stood as slabs along the stalk. They are made smaller as they are instead, keep their arch, and the plant is turned so that the plane its
  leaves stand in faces the viewer, as in the picture. Its tassel: a spike with side twigs on a stalk down to the plant (it hung in the air).
- **Blood and rain** land on the new models as on the old ones: seen in the game on tomatoes, corn plots and the corn field (`harness/realtrees/blood.sh`), wet and dark in rain.
- **Few triangles.** `cropplants.py`: a leaf becomes 2-10 triangles along its own midrib, a stalk one strip facing the camera (plots never turn), small leaflets and grains are gathered into larger ones. Narrow blades are never gathered: several
  made one was a broad leaf, so zoomed out a corn plant keeps fewer blades instead.
- **`cropkinds.py` says which species each crop is.** Its own where that looks like the game's picture, else the nearest: the game's wheat, barley and rye plots are drawn like maize; lavender and sage have basil's leaves.
- **A plot is fitted to its picture** (`packfarm.py`): where the plants stand comes from the early stages' pictures (`croprows.py`; nine kinds needed a hand-given place), then height, width and leaf width by a coarse search for the least
  difference, then the colours: the picture's darkest pixels go to the model's darkest corners. Flowers and fruit stand where the picture has them, the fruit in the shape of ProcThreeTree's. Green fruit has the leaves'
  colour, so its places are given by hand (`GREEN`).
- Vine crops' leaves lie flat and were thin lines from the game's side: `FACE` turns them towards the viewer, as the pictures draw them.
- The peas' trellis was wrong before too (a rail swapped with a post where they cross); it is given by hand now.
- Health works as before: one model, a tint per state, leaves that go with each state. Stalks stay; flowers and fruit go where the state's picture has nothing of their colour left.

To make them again: `node growcrop.mjs UPSTREAM GROWN LIST.json` (the list: `python cropkinds.py`), `packfarm.py PNG OUT GROWN` (8 minutes), `packcrop.py PNG OUT GROWN`.
Weakest likeness: zucchini (small leaves), rosemary and thyme (leaves too broad for needles), young pumpkins and melons (upright stalks, the pictures' vines curl).

**In game** (`crops-road`, every kind's ripest stage in all four states). `place_tile` cannot show a dead plot by itself: the game's farming code takes a placed crop over, rolls its health and changes the picture
(`MOFarming.lua`), so a plot placed as dead turns up as dying. The state was set by row in a throwaway build for the check.

Triangles, mean of the three levels: a plot 731 / 301 / 146 (traced ones 655 / 243 / 121), a field plant 710 / 293 / 81 (722 / 357 / 62).

| `realCrops`, zoom 1, day, three on / off pairs (2026-12-30) | Difference | Noise (median / max) |
|---|---|---|
| Desktop, corn field, 1,424 drawn | +0.16, +0.16, +0.16 ms (1291 -> 1067 fps) | 0.001 / 0.002 |
| Desktop, corn field, zoom 2.5, 4,415 drawn | +0.13, +0.13, +0.14 ms | 0.004 / 0.041 |
| Desktop, 340 plots, 188,000 triangles | +0.04, +0.04, +0.04 ms (1090 -> 1041 fps) | 0.003 / 0.012 |
| Flip, corn field | +0.70, +0.63, +0.55 ms | 0.06 / 0.29 |
| Flip, 340 plots | +0.25, +0.53, +0.56 ms | 0.18 / 0.69 |
| Mac, corn field | +0.55, +0.59, +0.76 ms | 0.15 / 0.17 |
| Mac, corn field, the traced models on the same day | +0.57, +0.62, +0.55 ms | 0.09 / 0.15 |
| Mac, 340 plots | +0.42, +0.43, +0.38 ms | 0.14 / 0.32 |

So they cost what the traced ones did. The Mac's corn field was +0.3 ms on 2026-12-24 and is about +0.6 now with either set of models: not from the crops, not looked into.

### In the light of `plantLight` and `plantAo`

Checked together with the plant light work of `~/pzopt-wt/foliage-light` (not in git yet when this was written; build and 276 tests pass with both). It works on the regrown crops as they are: shading at the foot and
between the rows, sun shadows, a light and a dark side, a torch's light and shadows; seen at 16 h, 18 h and at night with a torch. What it needs from a model is the normals and the openness. The plots' openness is 1
everywhere, as before: their dark corners are in the colours taken from the pictures, openness on top would darken them twice.

| Corn field, desktop, zoom 1, day, three on / off pairs | Difference | Noise (median / max) |
|---|---|---|
| `plantAo` | +0.04, +0.09, +0.09 ms (845 -> 786 fps) | 0.010 / 0.088 |
| `plantLight` | +0.05, +0.10, +0.09 ms (847 -> 786 fps) | 0.011 / 0.091 |
| `plantLight`, night, torch with `pplShadows`, standing still | +0.02, -0.06, +0.04 ms | 0.043 / 0.206: nothing measurable |

Not measured: walking with the torch, where its shadow map is made again all the time; the laptops.
