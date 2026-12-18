# Ragdolls: joints that fit, soft limits, muscle tone (2026-12-17)

Branch `ragdoll-tension` (worktree `~/pzopt-wt/ragdoll`), both settings off by default, PZ OPTIMIZATION > Atmosphere and detail > Ragdolls, live.
Started from the video "Improving ragdolls forever": joint limits that push back, tension towards a relaxed posture, limbs that get
a turn of their own from a hit. The bigger finding is a fault in the game's joint table.

## The fault in the game's joints

The joint table (`media/scripts/ragdolls/ragdoll_constraints.txt`) does not fit the bodies the physics library builds: the pivots of one joint are
0.03-0.20 m apart in the pose a zombie is shot in (mean over 24 real falls: shoulders 0.18 / 0.20, hips 0.11 / 0.16, neck 0.10), and the bend axes are
written for bodies whose x points right while the library builds them with x forward. The solver closes the gaps in the first steps. 24 identical shots
(`ragdoll_rig=4`, one before every physics step, flip):

| after the shot | fastest limb, rad/s | forearms above the chest, m | pelvis height, m |
|---|---|---|---|
| 0.05 s | 37.0 -> 7.1 | -0.08 -> -0.17 | 0.95 -> 0.92 |
| 0.1 s | 27.8 -> 7.2 | 0.06 -> -0.19 | 0.99 -> 0.91 |
| 0.2 s | 21.2 -> 6.4 | 0.19 -> -0.18 | 1.01 -> 0.81 |
| 0.4 s | 10.3 -> 8.9 | 0.13 -> -0.16 | 0.80 -> 0.41 |

(game's joints -> both settings.) In words: the zombie is jerked upright with its arms thrown up, then falls; with the fit it falls at once.
Fitted joints alone give the same first 0.2 s (7.0 rad/s at 0.05 s); the muscles act on how the limbs move and settle after that.

## The two settings

- `ragdollJoints` (`pzopt.RagdollJoints`): pivots at the skeleton's own joints, hinges along the limbs' real bend axes, human ranges. Uploaded only when the
  loaded table is the game's 42.23 one (a mod's or an update's own table is left alone) and while no ragdoll is live.
- `ragdollMuscles` (`pzopt.RagdollMuscles`, `pzopt.RagdollTension`): before every physics step, angular impulses on the bodies (as pairs of opposite
  impulses, so no net push): a spring to a relaxed posture, 60 /s² after a hit falling to 14 with a 0.45 s time constant; a push that grows near the end
  of a joint's everyday range (progressive where flesh stops it, late where bone does); a turn for the limbs a shot did not hit. A joint can be forced
  past the everyday range (a stretch under load) up to a hard stop further out. The muscles let go 1.2-2.4 s after the last hit, so the body can sleep.

Offline, 192 falls a variant (`tools/ragdollrig/rig.sh Tune`):

| | game | game + muscles | fitted | fitted + muscles |
|---|---|---|---|---|
| fastest limb spin in the first 0.2 s, rad/s | 27.9 | 28.6 | 12.2 | 11.3 |
| hard stops a fall | 6.6 | 5.7 | 5.9 | 1.3 |
| joint-steps past the everyday range | 16.1 % | 4.7 % | 12.2 % | 18.0 % |
| furthest past it | 3.2 x | 2.5 x | 1.8 x | 2.0 x |
| on the floor after, s | 0.73 | 0.68 | 0.64 | 0.75 |
| asleep after 6 s | 192 | 190 | 190 | 189 |

## The horde fight (`harness/horde-fight.sh`, flip, one fight a side)

150 of 150 killed, 0 hits, both sides; RagdollWatch counts no fly / slide / spin / under / above episode on either. Median per ragdoll, game -> new: travel
1.28 -> 0.98 m, pelvis speed 1.73 -> 1.41 m/s, part separation 0.12 -> 0.10 m, yaw rate 1,188 -> 1,845 deg/s. Two different fights, one run a side:
no frame-rate claim.

The higher yaw rate is the fights (and RagdollWatch's heading, which jumps when a body turns over), not the change: on the identical 24 shots the median
is 1,265 -> 863 deg/s, the pelvis' fastest 3D turn 11.9 -> 11.8 rad/s, and the whole fall turns the pelvis 317 -> 211 degrees (`TraceSpin`).

## Rigs

- `tools/ragdollrig/` (`rig.sh <main>`): the game's own `libPZBullet64.so` without the game: `Tune` (192 falls a variant), `Sheet` (stick-figure contact sheet),
  `Fit` (prints both joint tables), `Cost`, and for a game trace `TraceCheck`, `TraceJoints`, `TraceReplay`.
- `--prop devRagdollTrace=N`: hierarchy, T-pose, start pose and the bodies before every step of the first N ragdolls -> `pzopt-ragdoll-trace.out`.
- `harness/ragdoll-rig.sh <label> [args]`: 24 zombies in four rows, shot on fixed parts at fixed times (flag `ragdoll_rig=4`).
- `harness/ragdoll-sbs.sh`, `harness/ragdoll-horde-sbs.sh`: the comparison videos.

Pitfalls: the rig first had the thighs under the pelvis and the collarbones under the upper spine (as `Bob_TPose.x` nests them); the game has them under the
spine and the neck, and the first fit was 0.19 m off at the shoulders. `TraceReplay` puts a game trace's poses into the rig: bodies now agree to 4 mm.
After the first upload the library takes a new joint table only with `liveUpdate=true`. A zombie outside the player's view cone is not drawn: the filming
player has to face the row.

## Videos and cost

`~/Videos/pz-ragdolls/close-up-game-vs-new.mp4` (runs `flip-rag-game5` / `flip-rag-full5`, 18 shots lined up, then at 0.4x) and `horde-fight-game-vs-new.mp4`
(`flip-rag-horde-game4` / `full2`). Muscles on the flip (balanced profile): 38 us per active ragdoll and physics step, 222 ms over 24 falls; about 5 us in the
offline rig on the desktop, most of it the library's body read. Fitted joints cost nothing per step.

## Open

- Cost on slow clocks: one body read per ragdoll and step is the bulk offline; the split on the flip is not measured.
- Settling: the median fall is as long as before (4.9 -> 5.2 s), but the longest took 10.9 s instead of 6.5 (fitted joints alone 6.8); a live ragdoll costs physics time.
- Single player only (stock runs no ragdolls otherwise), gunshots and explosions; walking and attacking stay authored clips.

## Limbs stuck in walls and cars (`ragdollSolid`, 2026-12-17)

Collision between ragdolls and walls / vehicles is on (libPZBullet groups: ragdoll 8, mask 7), every fence tile gets a wall shape (the loader adds
`collideN/W` for `Hoppable*` / `Wall*Trans`), and no tile in 42.23 uses `CarSlowFactor`, the one property that skips the walls. Two causes:

1. A part already past the wall when the fall starts is held there by it. Offline (`tools/ragdollrig` Clipping, 240 falls at 0.15-1.5 m from a wall):
   21 start split, 24 rest split.
2. The game puts the whole hit on one body part: a pipe bomb (700) throws a forearm at 274 m/s, 2.7 m in one physics step, through any wall
   (0.1 m thick, no continuous collision). 136 of 240 falls rest split beside a wall; 10 of 144 rest with a limb in a car.

`ragdollSolid` starts the body clear of the wall and shares what one part cannot take with the whole body (the whole at most 5 m/s; table measured before that limit). Rest split, game joints:
24 -> 6 of 240 without a hit, 136 -> 23 at 700; fitted joints 19 -> 0 and 118 -> 15; in a car at 700: 10 -> 0 (game), 3 -> 0 (fitted).
Not yet checked in the game. Seen on the way: a low fence's wall is as tall as a house wall (2.45 m), so a body cannot fall over one.

## A shot zombie cannot be looted or hit for seconds (`ragdollSettle`, 2026-12-17)

Looting: `ZombieOnGroundState.execute` returns while the ragdoll simulates, so `die()` (the corpse) waits for the library to put the body to sleep and for
the controller's 1.5 s timer, which any movement over 1 cm a frame starts again. Horde fights: median 5.0 s (p90 6.6, longest 11.4) with the game's
ragdolls, 5.1 s (6.5, 12.5) with joints + muscles; net movement after the first 1.5 s about 1 cm. `ragdollSettle` ends a dead body's simulation once all eleven
parts stayed within 15 mm for 0.5 s: on 96 recorded falls after 2.5 s (median), at most 14 cm of movement cut off, over 10 cm in 2 of 96.

Melee: a dead zombie is no target (`removeTargetObjects`, `calcValidTarget`), so swings pass through it until it is a corpse. Why a living one would be refused is
being measured (`pzopt.RagdollTouch`, `harness/ragdoll-touch.sh`); suspect: the character's z follows the pelvis down (`doDeferredMovementFromRagdoll`) and the targeting
code takes `fastfloor(z)`, a whole floor for any value below 0.

## Explosions threw bodies less far with the muscles (fixed 2026-12-17)

Desktop recordings `rag-explosion-game1` / `-full1`: the game's ragdolls scatter across the road, the ones with muscles drop nearly where they stood. The library's
read call (`simulateRagdoll*`) also cuts every part to a speed limit (`Ragdoll::clampVelocity`). The game reads once a frame and applies a hit after it; the
muscles read again before the step, so a pipe bomb's 10 m/s became 0.9 (rifle hits are below the limit: the shooting videos are unaffected). Now no read between a hit and
its step, and while a part is faster than 4 m/s only where the game has just read: 2.6 m against the game's 2.7 m offline (before: 0.65 m). The same limit makes the
game's own explosions depend on the frame rate: 4 m read at every step, 5 m at every second, 10 m with hardly any read (`tools/ragdollrig` Throw, Loss).

## Falling motion and uneven blasts (2026-12-17, from "Ragdolls improved by YOUR suggestions", version 4)

While the pelvis is fast and well above the lowest place it has been, or dropping, the posture the muscles pull to becomes a moving one: arms circle, legs kick, the
head goes back; faster on the way up than down, `airPull` 320 1/s2 (a blast's flight lasts ~0.4 s). Part of `ragdollMuscles`; nothing changes for a body on
the ground. `ragdollSolid` gives every part a different share of a blast (`uneven` 0.75), else the body glides like a statue. Offline with the corrected impulse scale
(0.0143 m/s per impulse and kg), limits 12 m/s a part, 5 m/s the body: rest split beside a wall at 700: game joints 136 -> 9 of 240, fitted 118 -> 0; cars 0; thrown
2.9 m against the game's 2.7-3.0. Drawing: `tools/ragdollrig` Air.

## Force of the shot, pellets and multi-hits: `ragdollForce` (2026-12-17)

How the game does it (CombatManager, BallisticsTarget, RagdollController.simulateHitReaction):

- One slot per character for "the hit the ragdoll still has to take". CombatManager runs its hit code once per shotgun pellet that lands (copies in the hit list), each
  overwrites the slot, and the ragdoll gets one push with the force of a whole shell: 1 pellet = 9 pellets.
- Forces come from `physics_hit_reactions.txt` by ammunition and body part. `.357`, `.30-30` and cap gun caps are missing: they get the default 80 / 40, a shell's force.
  A shell in an arm is 10, a 9 mm's.
- Several zombies in one shot (shotgun up to 9, M16 2): each gets the full push; a bullet that has gone through one does less damage to the next but pushes as hard.
- Melee never makes a ragdoll (`setUsePhysicHitReaction` needs a ranged weapon).

`ragdollForce` (off by default, live, `ragdollForcePct` 25-400): `pzopt.RagdollForce` adds up every bullet and pellet at the part it hit, by momentum (9 mm 2.7 N s,
.45 3.9, .357 4.5, .308 8.0, shell 12.6 = nine pellets of 1.4), unknown ammunition by its damage; a bullet that has gone through somebody pushes the next half as hard;
what one part cannot take is shared with the body. Explosions stay the game's. Offline (`tools/ragdollrig` Guns, 24 facings, speed after the hit / distance, fitted joints + muscles):

| | chest, game | chest, new | arm, game | arm, new |
|---|---|---|---|---|
| 9 mm | 0.29 m/s, 0.40 m | 0.69, 0.56 | 0.14, 0.34 | 0.67, 0.64 |
| .357 | 1.15, 0.93 | 1.15, 0.68 | 1.11, 0.82 | 1.13, 0.89 |
| 5.56 | 0.72, 0.87 | 0.94, 0.63 | 0.54, 0.65 | 0.93, 0.77 |
| .308 | 0.86, 0.90 | 2.05, 0.95 | 0.82, 0.76 | 2.04, 1.34 |
| shell, 1 pellet | 1.15, 0.98 | 0.36, 0.40 | 0.13, 0.35 | 0.35, 0.38 |
| shell, 4 pellets | 1.15, 0.97 | 1.43, 0.76 | 0.13, 0.34 | 1.41, 1.01 |
| shell, 9 pellets | 1.15, 0.94 | 3.23, 2.21 | 0.13, 0.31 | 3.23, 2.10 |

Run `rag-shotgun-horde1` (flip): the pellets of a shell do add up in a fight, but every count was even, up to 18 of 9: for a zombie CombatManager runs `processHit` twice per pellet, once
in the damage calculation and once from `IsoZombie.hitConsequences`. `Hits.echo` drops the second call (same frame, same part); that fight and `rag-guns-new1` ran at twice the intended
force, which still looked modest, so the scale went from 12 to 18 with the fix (24 threw a full shell's target 3.6 m). Pellets per zombie there: 1 x 7, 2 x 2, 5 x 1, 7 x 3, 9 x 2.

## Which ragdolls can be hit with a melee weapon (run `flip-touch-game1-20261217-144719`)

Ten zombies shot within reach of a crowbar, the game's own targeting asked every frame. The five survivors could be hit nearly the whole time (refused 0.15 s on average, all of it out
of reach). The five dead ones could not until they became a body: 4.2-5.8 s, one over 9 s. So the swing that passes through is the dead zombie waiting for its corpse, the same wait as for
looting (`ragdollSettle`). The guess that the floor height (`z`) of the ragdoll was the cause is wrong: it stayed 0.00.

## Lootable sooner: what kept dead bodies "moving" (2026-12-17)

Flip, ten zombies shot at arm's length: the game 4.2-5.8 s and one over 9 s until the body could be looted, `ragdollSettle` 2.1-3.65 s (`flip-touch-new1-*`). Offline (`tools/ragdollrig`
Still, 48 falls): the torso is at rest long before; a raised shin or forearm held by the muscles until 2.4 s then topples in slow motion (the library's damping), after
that limbs on the ground creep a few cm/s (four fifths of the late movement is sideways). So once hips and chest have been slower than 0.8 m/s for 0.1 s the muscles let go ten times
faster and the limbs get 50 m/s2 more weight (at most 2.5 s), and "still" means 0.3 s within 15 mm for a raised part, 50 mm for one on the ground. Ends after a median 3.2 -> 1.7 s,
p90 4.4 -> 2.4, longest 6.0 -> 2.9; the pose freezes at most 3 cm above its rest in nine of ten. Just loosening the old rule left limbs up to 20 cm in the air; ground friction did nothing.
Speeds are taken over 0.08 s: positions only resolve 8 mm at the map's coordinates, 0.8 m/s in one step.

In game (`flip-touch-new2-20261217-160208`, the same ten zombies): the five dead ones became a body after 1.33-2.12 s, mean 1.76 (before the fix 3.05, the game 5.70); the five
survivors could be hit the whole time. Ten shots, ten counted hits (`Hits.echo`).

## On the hood: ragdolls that twitch on a moving car (2026-12-17)

Three causes found in the code (`pzopt.RagdollRide`, each with its own bit of `devRagdollRide`):

1. `vehicleSmooth` draws the car and the camera between two 100 Hz physics steps, the ragdoll was drawn at the last step. Released builds have this too.
2. The muscles took the car's speed for a flight through the air and added the falling motion to a body that lies on the hood.
3. Reading a ragdoll cuts every part to 10 m/s (`tools/ragdollrig/Clamp.java`): on a faster car the hood runs away under the body at every read.

In the game (`harness/ragdoll-car.sh`, flip, 50 km/h, one run each, 24-29 bodies hit; shake = jump of the whole body against the car
between frames, second difference, cm):

| ragdolls | `devRagdollRide` | shake mean / median / p95 | on the hood, mean |
|---|---|---|---|
| game | 0 (as released) | 3.74 / 2.84 / 9.95 | 3.7 s |
| game | 1 | 1.47 / 1.12 / 3.95 | 3.1 s |
| new | 0 | 3.56 / 2.48 / 9.54 | 2.9 s |
| new | 1 | 1.40 / 1.08 / 3.79 | 3.6 s |
| new | 7 | 1.70 / 1.12 / 5.26 | 3.5 s |
| new | 7 + `physicsOriginNear` | 1.31 / 0.73 / 4.46 | 3.2 s |

On the desktop (~400 fps, `rag-car-new3a` / `new3b`) that first version still jumped: median 0.59 cm but p95 16.9 cm, a whole physics
step of the car. It moved a body only once it was judged to ride on the car, not while it was pushed or half on it. Since then every
ragdoll is drawn between its own last two physics steps at the same moment as the cars (`RagdollRide.Track`), whatever it lies on.

That was worse still (`rag-car-new4`: mean 2.95, p95 16.1 cm; the game's ragdolls without any fix `rag-car-game4`: 1.32, 6.4). A run that wrote
every frame's positions (`rag-car-data5`, `devRagdollRide` bit 8) shows why: with `simRateHz=60` the simulation steps 60 times a second, `SimInterp`
lets the character glide between two steps, but the pose (which holds the rest of the body's way, as the character trails the body) changes at once
with the step: 4-8 cm back and forth, one or two physics steps to a simulation step. The body's own places at the steps go with the car's.
So under the cap the body is drawn between its places at the last two *simulation* steps, with the fraction the cars get; without the cap between
the last two physics steps. On the recorded frames: mean 1.17 -> 0.29, median 0.28 -> 0.14, p95 6.3 -> 1.1 cm, frames over 2 cm 16 -> 1 %.

The maintainer still saw stutter in a run without the fix and pointed at what it left out: arms, legs and the turns of the body also changed only with
the step. `RagdollRide.Pose` now blends every bone between the same two steps for the drawing (the game's own pose is put back after the frame).
In the game, desktop at about 500 fps, against the car, cm (second difference of the drawn places):

| Run | whole body mean / median / p95 | a limb against the body, mean / p95 |
|---|---|---|
| game's ragdolls (`rag-car-game4`) | 1.32 / 0.29 / 6.44 | 0.52 / 3.38 |
| new, not drawn between steps (`rag-car-data5`) | 1.16 / 0.29 / 5.97 | 0.41 / 2.64 |
| new, place and pose between steps (`rag-car-new6`) | 0.21 / 0.10 / 0.90 | 0.14 / 0.44 |

The maintainer watched `rag-car-new6` and called it perfect.

**Without `simRateHz` (the default) that first version did nothing** (`rag-car-nocap6`: mean 1.23, p95 6.07). Between two physics steps the game still
moves the character every frame, with the hip moving back against it; `Pose.blend` put the hip where it was at the step's first frame and so undid the glide.
Now the hip stays where this frame has it and the other bones are blended around it, each pose turned to the character's facing of this frame.
Frames recorded in `rag-car-data8` (the game measured 1.34): replayed with the bug 1.37, corrected 0.29. In the game, desktop, same build:

| Run | `simRateHz` | whole body mean / median / p95 | a limb against the body, mean / p95 | on the hood, mean |
|---|---|---|---|---|
| before the correction (`rag-car-nocap6`) | 0 | 1.23 / 0.31 / 6.07 | 0.51 / 1.43 | 2.0 s |
| corrected (`rag-car-nocap9`) | 0 | 0.27 / 0.16 / 0.87 | 0.15 / 0.37 | 1.8 s |
| corrected (`rag-car-cap9`) | 60 | 0.19 / 0.10 / 0.76 | 0.15 / 0.43 | 5.9 s |

**Why bodies stay on the hood longer with `simRateHz=60`: the car keeps its speed.** Eight desktop runs, the same route and groups (telemetry from 5 s on):

| | mean speed | samples under 10 km/h | on the hood, mean |
|---|---|---|---|
| `simRateHz=60` (game4, data5, new6, cap9) | 23.6-28.8 km/h | 0-12 % | 4.3-6.1 s |
| 0 (game-nocap, nocap6, data8, nocap9) | 18.5-20.9 km/h | 18-31 % | 1.8-2.2 s |

The game's own ragdolls do the same (`rag-car-game4` 5.0 s, `rag-car-game-nocap` 1.75 s). Speed at the moment of a hit is alike in both (28-33 km/h). Cause, read in the
code: `IsoGameCharacter.testCollideWithVehicles` runs once per game update and, for as long as a character touches the car, every call ends in
`BaseVehicle.applyImpulseFromHitPedestrian`, which adds one braking impulse of a fixed size (0.8 x the character's mass x the car's speed). The next physics step applies the
sum (`applyAccumulatedImpulsesFromHitObjectsToPhysics`, with a constant named `fpsScale` = 30). Nothing scales it with the time since the last update, so the braking grows with
the number of updates a second: a fault of the game, worse the higher the frame rate, and `simRateHz` hides it.

`hitBrakingFix` (`pzopt.HitBraking`, off by default, live): each impulse stays the game's, but one character brakes one car at most 60 times a second. Same build,
desktop at ~600 fps, `simRateHz=0`, one run each:

| | mean speed | samples under 10 km/h | speed at hits | on the hood, mean | braking impulses |
|---|---|---|---|---|---|
| off (`rag-brake-off`) | 19.6 km/h | 30 % | 27.1 km/h | 1.8 s | every update |
| on (`rag-brake-on`) | 25.6 km/h | 6 % | 32.0 km/h | 3.0 s | 624 of 4,681 asked |

That is the speed of the runs with `simRateHz=60`, so the cause is proven. Bodies stay longer than without the fix but not as long as under the cap (4.3-6.1 s): either the spread
of single runs or a second cause; not looked into.

Hedges, bushes and the smallest trees brake the car once per update in the same way (`BaseVehicle.checkCollisionWithPlant` -> `applyImpulseFromHitPlant`, 10 % of the
car's momentum per plant ahead, 2.5 % beside it). Scene `harness/hedge-car.sh` (low hedges across the road, one row, then ten; 50 km/h), read with `harness/hedgespeed.py`, desktop, one run each:

| | one row: slowest | one row: time | ten rows: speed inside | ten rows: time |
|---|---|---|---|---|
| 60 updates a second, `simRateHz=60` (`hedge-60`) | 36.8 km/h | 0.7 s | 7.7 km/h | 5.0 s |
| ~600 (`hedge-600`) | 5.5 km/h | 2.7 s | 1.0 km/h | still inside after 33 s |
| ~540, `hitBrakingFix` (`hedge-600-fix`) | 41.3 km/h | 0.6 s | 9.6 km/h | 4.3 s |

The fix lets the plants' impulses through in 60 updates a second (714 of 7,501). The rest are taken out of the car's private list before the physics step, recognised as exactly
against the car's velocity at 2.5 or 10 % of its momentum, so `BaseVehicle` needs no override.

Cause 1 is the one that counts; 2 and 3 show no gain here (3, pushes that gave the speed back, is removed). Limbs against the body stayed at ~1 cm mean in every run. Bodies stay on the
hood about as long with the game's ragdolls, so the pile-up is not the new joints' or muscles' doing.

## Why ragdolls twitch, most of all in a pile: the physics origin (`physicsOriginNear`, 2026-12-17)

A fault of the game. `WorldSimulation.create` puts the physics library's zero point at the lowest map cell, -250 x 256 = -64,000 squares.
A body at square 8,027 is at 72,027 in the library, where two neighbouring floats are **7.8 mm** apart (0.5 mm without the offset, under
0.01 mm with the zero point beside the player). Every part sits on a 7.8 mm grid in x and z, the solver corrects an error it cannot
remove, and the body is drawn jumping by a pixel. Bodies in a pile twitch for the same reason as a lone one:
the library does not let ragdolls collide with each other (offline test, `docs/findings-physics-library-features-2026-12-17.md` no. 17; an earlier version of
this text said they keep each other awake).

- Game recording (explosion, game's ragdolls): some pixels of the pile flip back and forth in 107 of 240 frames, over whole bodies.
- Traces of the stairs runs: second differences of 2-5 mm in x and z, 0.1-0.8 mm in height.
- Offline (`tools/ragdollrig/Pile.java`, 16 falls each, `-Drig.origin=`), share of frames with a part jumping more than 5 mm,
  2-3 s after the last hit:

| bodies, ragdolls | game's origin | origin 0 | beside the player |
|---|---|---|---|
| 1, game | 41 % | 1 % | 1 % |
| 1, new joints + muscles | 54 % | 1 % | 3 % |
| 2, game | 43 % | 1 % | 0 % |
| 2, new | 48 % | 1 % | 2 % |
| 3, game | 30 % | 1 % | 0 % |
| 3, new | 42 % | 0 % | 1 % |

An origin 1,024 squares past the bodies (negative coordinates) gives the same calm result. Earlier offline rigs ran at square 324 and so
never showed the twitch. Cars use the same coordinates. Two ragdolls do collide, but weakly: a body dropped on another rests with some
parts inside it. The fix moves the zero point to the player's cell when a world loads; not on servers.

In the game (`harness/ragdoll-explosion.sh`, desktop, first blast; pixels that change and change back within two frames, per frame):

| ragdolls | game's origin, 1-3 s after the blast | `physicsOriginNear` |
|---|---|---|
| game (`rag-explosion-game1`, `rag-origin-game`) | 1,100-1,900 | 20-60 |
| new (`rag-explosion-full2`, `rag-origin-new`) | 970-1,350 | 5-40 |

Walls: `tools/ragdollrig/Clipping.java wall` gives the same result with either origin (within one fall in 24).

## Bodies that stack: `ragdollPile` (2026-12-17)

**Why they do not in the game.** `tools/ragdollrig/PileProbe`: a body dropped on a lying one ends at exactly the heights it has on the bare floor. The library puts
every ragdoll into collision group 8 with mask 7, so ragdolls never meet each other, and no native changes the mask; a settled corpse (`IsoDeadBody`) is
not in the physics world at all.

**What is built.** `pzopt.RagdollPile` (maths, no game class): eleven capsules a body, boxes round bodies, then round parts, up to two contacts a pair of parts, sequential
impulses with friction, at most 0.6 m/s of push for an overlap. `pzopt.RagdollHeap` (game side): reads a body every step only while another is within 0.4 m, pushes
through `Bullet.applyImpulse`, ends a body's simulation once it lies still on others, keeps the corpses round moving bodies as fixed
capsules out of their saved pose, and gives a dead body's character the height it lies at (at most 0.55 of a level; nothing is held up above 1.3 m).
Raised corpses are looked at again when something near them has gone; from the floor up, those that are no longer held sink.

**Offline** (`tools/ragdollrig/rig.sh PileRest`, physics origin near, thrown on one spot):

| | the game | `ragdollPile` |
|---|---|---|
| 2 bodies: deepest overlap, mean | 11.0 cm | 5.1 cm |
| 5 bodies | 12.0 cm | 9.6 cm |
| 20 bodies: deepest overlap, mean / worst run | 15.3 / 20.9 cm | 12.5 / 18.2 cm (limbs across limbs) |
| 20 bodies: trunks in trunks | 9-10 pairs | 0-1 |
| 20 bodies: mean / highest trunk | 0.17 / 0.44 m | 0.26 / 0.56 m |
| last 3 s: shake / creep | 0.02-0.14 mm / at most 1.5 cm | 0.00-0.08 mm / at most 0.4 cm |
| stairs, 2 / 5 bodies | 15.7 / 16.3 cm | 3.3 / 8.7 cm |
| car, 20 bodies: mean / highest trunk | 0.33 / 1.45 m | 0.64 / 1.67 m |

It does not need `physicsOriginNear`: at the game's own origin the speeds are smoothed more (`trust` 0.3), and 20 bodies come to rest as they do at the near one.

**In the game** (flip, all ragdoll keys on, `physicsOriginNear` on):

- Pile scene (`harness/ragdoll-pile.sh`, 12 zombies shot dead on one spot): `flip-pile-new3` highest corpse 0.24 of a level (0.59 m), `flip-pile-new4` 0.15;
  the game's own run (`flip-pile-game1`) leaves a flat tangle, every corpse at z 0. Corpse poses within 7 cm of the ragdoll they came from. After the
  lowest corpses are taken away the ones on them sink to the floor. A save and load keeps a raised corpse's height (0.146 before and after, 35 bones);
  it can be grabbed, it stays in its square's list and the mouse finds it. A save loads without the mod: the height is the game's own corpse field.
- Car (`flip-pile-car1`): bodies on the hood and on each other, 7 raised (highest 0.15 m), none below the floor.
- Explosion (50 zombies a round, `maxActiveRagdolls=60`, `flip-pile-expl2`, `flip-pile-expl4`): up to 28 bodies at once near each other, 22 raised
  (highest 0.24 m), no corpse below the floor.
- Corpses cut off by a straight edge and lying beside their shadow after a blast: not the pile, the same in the runs without it (`flip-limbs-expl1`).
  The game moves a ragdoll's character by what the pelvis moves after its first look, not before, so a thrown body ends up to a metre from its
  character; `DeadBodyAtlas` sizes the corpse's picture round the pelvis and draws it round the character. With `ragdollPile` on, a slow dead body's
  character is brought under its pelvis (`RagdollHeap.under`, 116 bodies in `flip-pile-expl4`); a few corpses ended before they were slow keep the fault.

**Desktop and cost.** Pile scene `pile-dnew1` against the game's `pile-dgame1`: the game leaves a wide flat tangle, `ragdollPile` a compact heap, highest corpse 0.144
of a level (0.35 m); after six of twelve are taken away the rest sink to 0.047. Video `~/Videos/pz-ragdolls/pile-game-vs-new.mp4` (game left, normal speed
then 0.4x). Cost, the game side of the pile (contacts, impulses, corpse capsules) per physics step at 100 Hz:

| run | bodies near each other at once | mean | worst step | frame rate | per frame, mean |
|---|---|---|---|---|---|
| desktop pile scene `pile-dnew1` | 2 | 25 us | 120 us | 600+ fps | under 5 us |
| desktop explosion `pile-dexpl1` (50 a round) | 50 | 18 us | 447 us | 379 fps | ~5 us |
| flip explosion `flip-pile-expl6` | 35 | 43 us | 877 us | ~120 fps | ~36 us |
| flip horde fight `flip-pile-horde2` (150 fast zombies, pier) | 16 | 91 us | 933 us | 118 fps | ~77 us |

The horde fight: 99 corpses, 39 of them lifted onto others (highest 0.34 m), none below the floor, every corpse pose within 8 cm of its ragdoll, no
exception of ours; the corpses heap up by the pier where most die.

Without `physicsOriginNear` (`flip-pile-far1`, the library's origin far from the scene) the pile works as well: 12 corpses, 10 lifted, highest 0.196 of a
level (0.48 m), none below the floor, poses within 7.4 cm; the solver then trusts the library's positions less (0.3 instead of 1) and costs more per step
(94 us against 25 on the desktop scene). The pile does not need the key.

Against the budget of 0.3 ms a frame for 30 falling bodies on the desktop: met on average, exceeded in the one step after a blast throws 50 on one spot
(0.45 ms). Bodies at rest cost nothing (their simulation has ended; corpses are only looked at again when something near them changes).

**The explosion scene and the dead player (2026-12-17).** `flip-pile-expl3` never ended: the player bled to death after the last blast. The harness'
`GOD_MODE` and `INVISIBLE` do nothing in single player since 42.23 unless the game runs with `Core.debug` (`PlayerCheats.isCheatAllowed`), so walkers came
to the player, pushed him out of his square, and the 7-square pipe bomb, set 7.07 squares away, reached him. The scene now holds the player on his spot
(set again in the tick of the blast; the bomb stays 7.07 squares away) and survivors stand still after a blast. Tried and dropped: the bomb 8.5 squares
away (`flip-pile-expl4`: walkers gathered round the player outside the blast, 17-18 of 50 killed instead of 30-37) and walkers `useless` (`flip-pile-expl5`:
they did not walk at all, 0 killed). A run whose player
dies now ends with `route_status=player died` (`Harness.watchPlayer`).
