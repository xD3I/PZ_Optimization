# The end of the frame: clouds and the screen pass (2026-12-26)

Question: 1,000 fps on the desktop (RTX 4090, 5120x2160, no upscaling) on the uncapped 120 km/h east drive. This is the first of the three steps: the
full-screen passes between the finished world and the picture on the screen. Settings `cloudFlatten` and `screenLean`, both on by default, next launch.

## Result

Whole drives, interleaved, same build, only the two settings differ, god mode off (`fin-nd-on1..3`, `fin-nd-off1..3`, all valid, no zombies on the route):

| | off | on |
|---|---|---|
| fps mean | 743 / 706 / 730 | 846 / 828 / 812 |
| frame p99, ms | 3.4 / 3.5 / 3.4 | 3.3 / 3.3 / 3.3 |
| frame p99.9, ms | 5.9 / 5.8 / 6.3 | 5.7 / 5.7 / 5.5 |
| worst frame, ms | 18.1 / 16.3 / 17.5 | 16.7 / 19.5 / 16.6 |
| energy a frame, J | 0.545 / 0.561 / 0.550 | 0.450 / 0.458 / 0.465 |

Mean 726 -> 829 fps, +14 % (1.38 -> 1.21 ms a frame). The slowest frames did not change: they are not made by these passes.

A first series (`fin-on1..3`, `fin-off1..3`) ran with `-Ddebug=true`: 701 -> 797 fps, +14 % too. That flag switches off `luaJit`, `bodyModelCache`, `tileDefPreload` and more,
so its absolute numbers are not what a player gets. The GPU sections, the pictures and the storm pair below were made with the flag, on both sides.

GPU sections, both paths in one drive, 8 frames each in turn (`fin-ab5`, mean us a frame): clouds 80.7 -> 7.9, screen pass 105.0 -> 62.3; together 186 -> 70.

## What it was

- Clouds: 16 particles of 512x256, drawn 8 times larger, each repeated over the whole 8192x4096 world buffer, in clear weather too. One full-screen blend into that buffer
  costs 60-72 us whatever is in it (memory bandwidth), so one flattened layer blended alone gained almost nothing. The gain comes from the screen pass reading the flattened
  layer (1024x512, redrawn at most 120 times a second) while it copies the world.
- Screen pass: the 3D noise of the film grain (amplitude 0.0015, under half a colour step), blending switched on for an opaque quad, four reads where one bilinear read
  gives the same mix ("nearest" screen filter, the game's default).

## Picture

Frames of the two paths in turn, camera still, median of 6 against 6, debug log window left out:

| scene | new vs old: within 1 step | within 2 | old vs old: within 1 | within 2 |
|---|---|---|---|---|
| town, zoom 2.5 | 96.6 % | 99.93 % | 99.3 % | 99.98 % |
| town, zoom 1 | 96.3 % | 99.89 % | 98.8 % | 99.93 % |
| night, zoom 0.75 | 99.9 % | 100 % | 100 % | 100 % |
| bathroom, zoom 1 | 89.0 % | 99.27 % | 92.2 % | 98.74 % |

So not bit-exact: about 3 % of the pixels are one step further off than two old frames are, and the picture is 0.1 of a step darker on average. In a storm the rain moves too much
for this comparison (old vs old differs as much as new vs old); there the clouds keep a blend of their own. Not looked at: an outlined object, split screen, other GPUs, macOS, Windows.

Storm by eye: one recorded pair of the same drive in a thunderstorm (`fin-storm-off`, `fin-storm-on`, side by side with `harness/finish/storm-sbs.py`), judged good by the
maintainer. 527 -> 605 fps, p99 6.6 -> 5.2 ms, worst frame 25.0 -> 18.5 ms (one run a side).

## Tried and dropped

- Interface blended only in the 32 px tiles that hold something: 10 instead of 15 us in most frames, about 300 us in one of twenty; mean worse.
- A quad of our own for the screen pass: the four taps sit on texel edges and rounded to the other neighbour. The game's own quad is used.
- Merging the vision cone into this pass: translucent things are drawn after it, so the picture would change.

## Rigs

`devFinishAlternate=N` (new and old path every N frames, GPU sections `.old`), `devCloudBlend`, `harness/finish/` (`sections.py`, `capdiff.py`, `median.py`, `finish_rig.py`).
