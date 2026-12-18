#!/usr/bin/env bash
# The melee falls (pzopt.RagdollMeleeRig): six rounds of four zombies, knocked down (hammer, bat, sledgehammer, shove) and killed (knife, bat, sledgehammer, axe from above) from the
# front, the side and behind at fixed times, recorded up close.
#   harness/ragdoll-melee.sh <label> [more run.sh args, e.g. --prop ragdollMelee=true]        env: MACHINE (flip), ROUNDS (6), SECONDS_RUN (95)
#   TOUCH=16 harness/ragdoll-melee.sh <label> ...     no scene: 16 zombies one after another, how long each cannot be hit, lies, and until it is a corpse
#   WALK=singles|groups harness/ragdoll-melee.sh <label> ...     the player walks to standing zombies and swings for real, one at a time or at two to four in one swing (pzopt.RagdollMeleeWalk)
#   FIGHT=12 harness/ragdoll-melee.sh <label> ...     a melee fight: the player swings for real at 12 zombies that walk up and are replaced (pzopt.MeleeRig); WEAPONS, 15 s each
# Queues one run from this checkout's build; the same arguments for every variant, only the ragdoll keys differ. Then harness/ragdoll-sbs.sh.
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; label="$1"; shift
rig=(--flag ragdoll_melee="${ROUNDS:-6}" --route-seconds "${SECONDS_RUN:-95}"); [[ -z "${TOUCH:-}" ]] || rig=(--flag ragdoll_touch="$TOUCH" --flag ragdoll_touch_blow=true --flag ragdoll_touch_s=8.5 --route-seconds $((TOUCH * 10 + 5)))
[[ -z "${WALK:-}" ]] || rig=(--flag ragdoll_melee_walk="$WALK" --flag hide_ui=true --flag zoom="${ZOOM:-0.5}" --route-seconds "${SECONDS_RUN:-110}")
[[ -z "${FIGHT:-}" ]] || rig=(--flag melee="$FIGHT" --flag melee_fight=true --flag melee_weapon="${WEAPONS:-Base.BaseballBat,Base.Sledgehammer,Base.Hammer}" --flag melee_change_s=15 --flag melee_skill=6 --route-seconds "${SECONDS_RUN:-55}")
exec "$R/harness/queue.sh" submit run --machine "${MACHINE:-flip}" --rebind --install opt --resource visual-parity --size 150 \
  --intent "${INTENT:-zombies knocked down and killed by melee blows, by the stock animation or as ragdolls, for the side-by-side video}" \
  --progress "${PROGRESS:-recording the variants, then the video and the report}" -- \
  --label "$label" --mode bench --launcher direct --no-dashboard --no-mangohud --record \
  --flag start=8030,11204 --flag time_of_day=12 --flag weather=clear --flag zoom=0.75 "${rig[@]}" \
  --flag route=S:1 --flag speed=0.01 --prop enabled=true --prop uncappedFps=true --prop vrr=off --option vsync=false "$@"
