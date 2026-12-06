# Characters on screen but out of sight: the EntityCulling techniques (2026-12-05)

Package entcull of the Minecraft-mod techniques pass. Worktree ~/pzopt-wt/mc-entcull, branch mc-entcull from master 4a32f003,
Build 42.23.0-RC2 (a394c913e1). Every run wrapped in the headless 5120x2160 gamescope, the pass's standard configuration
(uncapped, Enhancements off, tiered zombie updates, G1). The settle-frame check of the Louisville rule was not possible
(wrapped runs cannot record); every run was checked by resolution=5120x2160, see_all, strongMarks ~5,800-6,000 and
strongPastBudget 0. No run was discarded.

## Result

None of the five techniques built or bounded here reaches the pass's bar (0.2 ms of game thread, 0.1 ms of GPU, 50 MB, or a
tail gain) on the desktop on its own. The largest is the unseen update tier (zombieUnseenMin): about 0.15 ms of game thread
and about 1.35 ms of worker CPU a frame in the Louisville horde, a behaviour change. Leaving no-op unseen zombies out of the
draw loop (unseenNoDraw) is exact (0 differences in 56 M checked zombies) and saves about 0.1 ms. Skipping the bone math of
unseen zombies that keep a model (unseenNoBones) touches only 15-17 zombies a frame (at most 0.18 ms of worker CPU, nothing
on the game thread). An off-thread visibility pass and culling of corpses, animals and vehicles out of sight are bounded
below the bar by measurement and were not built.

## The scene

The package assumed Louisville runs with see_all. It does not: `--preset louisville` has run with sight on since 2026-09-23
(run.sh header; every run here reports see_all=false). It is therefore the sight-on horde scene the package asked for, and it
is representative of real play (players never have see_all): the player walks into Louisville among buildings, and per frame
about 1,430 zombies are inside the screen rectangle but out of sight. A control with see_all=true was run too (below).

## What stock already does

IsoWorld.sceneCullZombies gives a zombie a 3D model only when it is inside the screen rectangle (±100 px) and its alpha is not
0, or its square or its head's square could be seen. A zombie without a model runs the non-visual animation update (track
tick, angles, deferred movement, no bone matrices), draws nothing at alpha 0 and casts no shadow. pzopt.CharDraw already
refuses draw preparation for alpha-and-target-0 zombies. What stays for an unseen zombie: the full update tier (42.23 keeps
a never-modelled zombie at full above 55 fps), its visit by the moving-objects draw loop, and, for the ones that keep a
model while alpha is 0 (a square that could be seen but is not lit for the player), the bone math.

## Census (devEntCullCensus, run mc-entcull-census1-20261205-172356, per cull pass, 12,408 passes)

| class | zombies | with model | scene-culled (1/16) | full tier | within 8 tiles |
|---|---|---|---|---|---|
| seen (model list, alpha > 0) | 200 | 117 | 83 | 117 | 10 |
| kept but alpha 0 (model list, could-see square) | 189 | 81 | 108 | 81 | 2 |
| unseen on screen (no model, inside the screen rectangle) | 1,427 | 0 | 412 | 1,009 | 1 |
| off screen | 713 | 0 | 304 | 406 | 0 |

- Draw loop list per pass: 1,834 zombies (1,634 at alpha and target 0), 9.8 vehicles (0.5 at alpha 0), 4.4 animals (3.9 at
  alpha 0). Corpse shadows 2.8 a pass (2.2 at alpha 0, which FBORenderShadows.addShadow drops already); the whole corpse
  shadow pass 11 us a pass (allkeys run). World-item squares in the per-frame pass: 0 (items are baked).
- Coming into sight: 6,557 first sights in the route; more than 6,400 come from the "kept but alpha 0" class (the cull pass
  hands out the model on could-see, before the zombie is lit), 1 straight from "unseen on screen", 136 from off screen. For
  94 % the zombie's last update was 0-1 frames earlier. Unseen stretches that end in sight mostly last 1-3 s.
- Per-frame translucent squares: 696 a pass, 613 of them without the seen / can-see / could-see bits (the cached vis
  bits). Those squares are drawn by stock with their light; per the mc-visible census only 78-87 of the ~1,000 objects of
  that pass a frame are at alpha 0 (that package's subject). Culling squares by sight there would change the picture, so
  it is not EntityCulling's exact culling and was not pursued.
- Cull pass timing (devEntCullTiming, nobones run, nothing else in the loop): per-zombie loop 106 us a pass, the whole
  zombie pass 198 us. Deferred bone math (allkeys run): 11.85 us per character on the frame workers, 1.43 ms a frame.

## Built (all off by default)

| key | what |
|---|---|
| unseenNoDraw | pzopt.CharDraw's walk leaves a zombie whose draw is a no-op (alpha and target alpha 0, not fake dead, no corpse texture to drop) out of the on-screen list; off while the camera is not on the player, with a debug draw mode, reflections, sun shadows or devExtractCheck |
| devUnseenNoDrawCheck | dev: after the loop the stock per-object path runs for every left-out zombie; a sprite entry, a shadow or an alpha change is counted |
| unseenNoBones | a zombie with a model that no player sees takes the non-visual update (track tick with its events, angles, deferred movement) instead of the bone math; the first bone reader afterwards (draw preparation, shadow, or a gameplay reader) runs AnimationPlayer.pzoptEcRefresh (the bone part only, under the player's lock), and the model update runs it before a full update so the bones' previous transforms are the previous frame's pose (a ragdoll start reads them); single player |
| zombieUnseenMin, zombieUnseenTier (2 = 1/4) | behaviour change, single player: an on-screen zombie the cull pass left without a model, farther than zombieLadderNear, updates at zombieUnseenTier through ZombieLadder's exact latch: the on-screen part of gtw-ladder's zombieOffscreenMin as its own key |
| devOffscreenNotUnseen | dev: zombieOffscreenMin leaves the on-screen unseen zombies alone (split measurement) |
| devEntCullCensus, devEntCullTiming | dev: the census (pzopt-entcull.out, ent_cull= in pzopt-bench.out) and the cull-loop / bone-math timers |

Classes pzopt.EntCull, pzopt.EntCullAb (names entCullNoop / unseenNoDraw / unseenNoBones / zombieUnseenMin on GtAb bit 47),
test tests/pzopt/EntCullTest. Overrides touched: IsoWorld (sceneCullZombies: four guarded calls), IsoZombie (mark and census
fields, pzoptDrawsNothing), IsoGameCharacter (the two model-update sites, pzoptEcModelUpdate), AnimationPlayer (flag,
refresh, twelve reader hooks, reset, bone timer), FBORenderCell (check loop, census hooks, corpse pass timer),
FBORenderShadows (count accessor); docs/override-edits.md "Characters on screen but out of sight".

## Measurements

Each key was alternated every 230 ms in group 1 with the placebo entCullNoop every 370 ms in group 2, in the same run
(Louisville + hold=20, 45 s). Paired = each on-period against its two off neighbours (harness/gtabwin.py), ± standard error.

| key (run) | window | section | paired | placebo same window |
|---|---|---|---|---|
| zombieUnseenMin (mc-entcull-unseenmin-20261205-175935) | route 0-25 s | schedUpdate | -0.157 ± 0.028 ms | -0.014 ± 0.026 |
| | hold 25-47 s | schedUpdate | -0.117 ± 0.023 ms | -0.015 ± 0.018 |
| | route / hold | game thread | -0.201 ± 0.184 / -0.142 ± 0.161 | -0.068 ± 0.250 / -0.197 ± 0.192 |
| | whole window | zombie updates, process CPU | 1,291 -> 827 a frame; -1.58 ms (placebo -0.23) | |
| unseenNoDraw (mc-entcull-nodraw-20261205-181723) | route | renderMovingObjects | -0.100 ± 0.013 ms (0.179 -> 0.088) | -0.003 ± 0.020 |
| | hold | renderMovingObjects | -0.123 ± 0.013 ms (0.451 -> 0.328) | -0.003 ± 0.019 |
| | hold | cellRender / game thread | -0.165 ± 0.044 / -0.213 ± 0.097 | -0.002 ± 0.067 / +0.051 ± 0.170 |
| unseenNoBones (mc-entcull-nobones-20261205-185038) | hold | finishAnimation (bone batch join) | -0.034 ± 0.019 ms | 0.000 ± 0.021 |
| | route / hold | game thread | -0.027 ± 0.165 / +0.043 ± 0.128 | -0.211 ± 0.306 / -1.28 ± 1.50 |
| | whole window | process CPU | -0.28 ms (placebo +0.74: inside the noise) | |

zombieUnseenMin: the zombie update itself runs on the frame workers on master, so an update now costs the game thread about
0.3 us and the workers about 3 us (gtw-ladder measured about 1 us of game thread per update before the December merges);
the unseen tier therefore saves mostly worker CPU, which matters where the CPU is saturated (flip, Mac: not measured).

## Exactness and behaviour evidence

- unseenNoDraw: devUnseenNoDrawCheck read 0 differences (sprite entries, shadows, alpha) over 20.27 M (census1), 22.98 M
  (allkeys) and 12.67 M (see_all control) left-out zombies.
- unseenNoBones as first drafted was not exact: the target alpha rises after the model update, so on the frame a zombie
  came into sight the draw used the pose of the frame it went unseen (53 k stale reads in census1, all at alpha 0.01 /
  target 1), and a gameplay reader existed: IsoGameCharacter.updateEmitter -> CombatManager.getBoneWorldPos (the vocal
  emitter's head position) on an unseen zombie. With the refresh, every reader gets the pose of the tracks as they stand,
  which is what the skipped update would have written (same track state; the deferred movement and angles come from the same
  code in both paths). Refreshing reads: 1,093 (nobones run: 539 draw preparation, 554 game thread, of which 11 of 12 logged
  were the draw loop's shadow and 1 the emitter) and 1,724 (allkeys). What is not identical: a refreshed frame's
  previous-transform history (read only by a ragdoll start, which the model update's own refresh before a full update keeps
  right). No dual check of the poses was built, and no frames were captured at the moment zombies come into sight
  (wrapped runs cannot record).
- zombieUnseenMin: no behaviour rig was run for this key. It is the on-screen part of gtw-ladder's zombieOffscreenMin (same
  tier, same exact latch), whose chase test passed (off-screen chasers arrived no later, a 10 % delay excluded). Sight
  opening is covered by the census: with the key on, 6 of 5,399 first sights came straight from the unseen tier (the rest
  first get a model, and the full tier, from the could-see rule). A door opening onto a crowd is the open case.
- Control with see_all=true (mc-entcull-seeall-20261205-192452): the cull pass gives almost every on-screen zombie a model
  (1,519 a pass in the "kept but alpha 0" class), so zombieUnseenMin has nothing to take (0.5 a pass); unseenNoDraw still
  leaves the alpha-0 zombies out (0 differences) and unseenNoBones skips more (69 a frame).

## Not built, with their bounds

- Off-thread visibility (EntityCulling's async ray casts): the game's sight is computed by the native lighting engine
  outside the game thread, every key here decides from its result, and no decision came late (0 draw differences; 98 % of
  first sights arrive with a model already). The most a worker pass could take off the game thread is the whole per-zombie
  cull loop, 106 us a frame: under the bar.
- Objects, corpses and vehicles out of sight: alpha-0 animals 3.8-3.9 and vehicles 0-0.5 a frame in the draw list
  (vehicles set their own target alpha inside render, so they cannot be skipped), at about 0.08-0.3 us per no-op visit
  <= 2 us a frame; the whole corpse shadow pass 11 us a frame; world items are baked. Under the bar by two orders.
- Taking the model from "kept but alpha 0" zombies (81 a pass) was not built: the model is what lets them come into sight
  drawn, so it is not exact.

## Recommendation

| key | recommendation |
|---|---|
| unseenNoDraw | keep as an option; exact and free, ~0.1 ms; a candidate only if small exact keys are folded into the defaults |
| unseenNoBones | no gain on the desktop (15-17 zombies a frame); keep off |
| zombieUnseenMin | keep as an option (behaviour change); measure on the flip / Mac where worker CPU is the limit |
| devUnseenNoDrawCheck, devOffscreenNotUnseen, devEntCullCensus, devEntCullTiming | keep as dev keys |

## Open

1. zombieUnseenMin on the CPU-saturated laptops (worker CPU -1.35 ms a frame on the desktop) and a sight-opening
   behaviour test (a door onto a crowd).
2. Frames captured as zombies come into sight with unseenNoBones on (needs an unwrapped run or devCapture).
