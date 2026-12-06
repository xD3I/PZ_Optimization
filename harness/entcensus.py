#!/usr/bin/env python3
"""Entity census of an async-profiler run (mc-entity, 2026-12-05).

Reads <run>/asprof.jfr of a `run.sh --asprof event=cpu,interval=1ms,threads` run over the route window (jfrconv
collapsed, per thread, cached next to the run like zombieshare.py does) and prints, per thread group (game thread,
frame workers, character-draw pool, render thread, the rest), the INCLUSIVE time of the code each technique of the
Lithium entity package attacks, in ms per frame, plus the hottest leaves under the entity frames.

  entcensus.py <run> [--leaves N] [--match RE]... [--callers NAME] [--under RE]

--match RE     an extra inclusive bucket (regex over a frame name)
--callers NAME who calls frames containing NAME (nearest non-matching caller), all threads
--under RE     hottest leaves only under stacks with a frame matching RE (default: the entity frames)
"""
import argparse
import os
import re
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

JFRCONV = os.path.expanduser("~/.local/share/async-profiler/async-profiler-4.1-linux-x64/bin/jfrconv")

BUCKETS = [
    ("action eval (ActionStateContainer.evaluate*)", r"ActionStateContainer\.evaluate"),
    ("action eval snapshot (pzoptSnapshot*)", r"ActionContext\.pzoptSnapshot|CharacterVariableCondition\.pzoptSnapshotValue"),
    ("action eval apply (AnimParallel.apply)", r"AnimParallel\.apply"),
    ("ActionContext.update (all)", r"ActionContext\.update"),
    ("separation compute", r"pzoptSeparateCompute|IsoMovingObject\.separate"),
    ("separation apply", r"pzoptSeparateApply"),
    ("LosUtil.lineClear*", r"LosUtil\.lineClear"),
    ("testVisionAdjacent", r"IsoGridSquare\.testVisionAdjacent"),
    ("IsoCell.getGridSquare (inclusive)", r"IsoCell\.getGridSquare|IsoChunkMap\.getGridSquare|IsoChunk\.getGridSquare"),
    ("spotted / sight (IsoZombie.spotted*)", r"IsoZombie\.spotted"),
    ("hearing (WorldSoundManager.getBiggestSoundZomb / RespondToSound)", r"getBiggestSoundZomb|RespondToSound|getSoundZomb"),
    ("path following (PathFindBehavior2.update / moveToPoint)", r"PathFindBehavior2\."),
    ("collision (DoCollide / resolveCollision / checkCollision)", r"DoCollide|resolveCollision|slideAwayFromWalls|slideHeadAwayFromWalls|testCollide"),
    ("trig (sin/cos/atan2/acos, StrictMath, IsoDirections.fromAngle)", r"Math\.(sin|cos|tan|atan2|acos|asin)|StubRoutines::(dsin|dcos|dtan|datan2|libm)|__ieee754|IsoDirections\.(fromAngle|cardinalFromAngle)|Vector2\.(getDirection|setLengthAndDirection|rotate)|SharedRuntime::d(sin|cos|tan|atan2)|\b(sin|cos|atan2|atan|sincos)f?\b"),
    ("sqrt-bearing vector helpers (Vector2.getLength/normalize, IsoUtils.Distance*)", r"Vector2\.(getLength|normalize|distanceTo)|IsoUtils\.Distance|DistTo\b|DistToProper"),
    ("bone math: AnimationPlayer update (all)", r"AnimationPlayer\.(Update|updateInternal|pzoptRunDeferred)"),
    ("  bone blend (updateBoneAnimationTransform*)", r"updateBoneAnimationTransform"),
    ("  track sampling (AnimationTrack.get / Keyframe)", r"AnimationTrack\.(get|getPose|pzopt)|Keyframe\."),
    ("  model transforms / skin (getSkinTransforms, pzoptPrecomputeSkinTransforms, pzoptStorePalette)", r"getSkinTransforms|pzoptPrecomputeSkinTransforms|pzoptStorePalette|updateModelTransforms|getBoneModelTransform"),
    ("  Matrix4f.mul / load / store / invert", r"Matrix4f\.(mul|load|store|invert|setIdentity)"),
    ("  quaternion (slerp, Quaternion.*, HelperFunctions)", r"PZMath\.slerp|Quaternion\.|HelperFunctions\."),
    ("animator (AdvancedAnimator.update, AnimLayer)", r"AdvancedAnimator\.update|AnimLayer\."),
    ("per-frame character polls: IsoGameCharacter.update (inclusive)", r"IsoGameCharacter\.update\b|IsoGameCharacter\.update$"),
    ("  updateEmitter / vocals", r"updateEmitter|updateZombieVocals|updateVocalProperties"),
    ("  model texture / equipment polls", r"checkUpdateModelTextures|ModelInstanceTextureCreator|updateEquippedTextures|onWornItemsChanged|getWornItems|resetEquippedHandsModels"),
    ("  moodles / stats / body damage", r"Moodles\.|Stats\.|BodyDamage\.|Nutrition\.|Thermoregulator"),
    ("  seen visibility / alpha (updateSeenVisibility, updateAlpha)", r"updateSeenVisibility|updateAlpha|updateLightInfo|doLighting"),
    ("network-only state (NetworkZombieAI, NetworkCharacterAI, getNetworkCharacterAI, mindSync)", r"NetworkZombieAI|NetworkCharacterAI|getNetworkCharacterAI|NetworkZombieComponent|MindSync|NetworkTeleport|HitReactionNetworkAI"),
    ("ECS component lookups", r"ECSEntity\.|ECSComponent\."),
    ("zombie update (IsoZombie.update, inclusive)", r"IsoZombie\.update\b|IsoZombie\.update$"),
    ("zombie postupdate (IsoZombie.postupdate, inclusive)", r"IsoZombie\.postupdate"),
    ("player update (IsoPlayer.update, inclusive)", r"IsoPlayer\.update\b|IsoPlayer\.update$"),
    ("animal update (IsoAnimal.update*, inclusive)", r"IsoAnimal\.update"),
    ("getNearVehicle / isVehicleBetween / VehicleNear", r"getNearVehicle|isVehicleBetween|VehicleNear\."),
    ("zombie groups", r"ZombieGroup"),
]
ENTITY_RE = r"IsoZombie\.|IsoGameCharacter\.|IsoPlayer\.|IsoAnimal\.|IsoMovingObject\.|AnimationPlayer\.|ActionContext\.|ActionEval\.|SeparateBatch|UpdateBatch|PostupdateBatch|AnimBatch|AdvancedAnimator|ZombieGroup"


def norm(f):
    f = f.rsplit("_[", 1)[0]
    if "/" in f and "." in f:
        f = f.rsplit("/", 1)[1]
    if f.startswith("pzopt."):
        f = f[6:]
    return f


def group(thread):
    t = thread
    if t.startswith("[MainThread"):
        return "game"
    if "pzopt-frame" in t:
        return "frame workers"
    if "chardraw" in t.lower() or "CharDraw" in t:
        return "char draw pool"
    if t.startswith("[main"):
        return "render"
    return "other"


def route_window(run):
    sys.path.insert(0, str(Path(__file__).parent))
    import zombieshare
    return zombieshare.route_window(run)


def frames_in_window(run, win):
    n = 0
    p = Path(run) / "pzopt-overlay.out"
    if not p.exists():
        return 0
    for line in p.open():
        if line.startswith("#"):
            continue
        parts = line.split(",") if "," in line else line.split()
        try:
            ms = int(float(parts[-1]))
        except ValueError:
            continue
        if win[0] <= ms <= win[1]:
            n += 1
    return n


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--leaves", type=int, default=40)
    ap.add_argument("--match", action="append", default=[])
    ap.add_argument("--callers")
    ap.add_argument("--under", default=ENTITY_RE)
    ap.add_argument("--interval-ms", type=float, default=1.0)
    ap.add_argument("--threads", action="store_true", help="list the thread names with their sample counts")
    a = ap.parse_args()
    run = a.run.rstrip("/")
    win = route_window(run)
    cache = Path(run) / f".asprof-collapsed-{win[0]}-{win[1]}.txt"
    if not cache.exists():
        subprocess.run([JFRCONV, "--cpu", "-t", "--from", str(win[0]), "--to", str(win[1]), "-o", "collapsed",
                        str(Path(run) / "asprof.jfr"), str(cache)], check=True)
    frames = frames_in_window(run, win)
    secs = (win[1] - win[0]) / 1000.0
    print(f"== {Path(run).name}: route window {secs:.1f} s, {frames} frames ({frames / secs:.1f} fps), sample interval {a.interval_ms} ms")
    buckets = [(n, re.compile(r)) for n, r in BUCKETS] + [(m, re.compile(m)) for m in a.match]
    under = re.compile(a.under)
    incl = defaultdict(Counter)
    total = Counter()
    leaves = defaultdict(Counter)
    callers = Counter()
    names = Counter()
    for line in cache.open():
        line = line.rstrip("\n")
        i = line.rfind(" ")
        try:
            n = int(line[i + 1:])
        except ValueError:
            continue
        st = line[:i].split(";")
        g = group(st[0])
        names[st[0].split(" tid=")[0]] += n
        total[g] += n
        body = [norm(f) for f in st[1:]]
        for bi, (_, rx) in enumerate(buckets):
            for f in body:
                if rx.search(f):
                    incl[g][bi] += n
                    break
        if body and any(under.search(f) for f in body):
            leaves[g][body[-1]] += n
        if a.callers:
            for k in range(len(body) - 1, -1, -1):
                if a.callers in body[k]:
                    j = k
                    while j >= 0 and a.callers in body[j]:
                        j -= 1
                    callers[(g, body[j] if j >= 0 else "(root)")] += n
                    break
    scale = a.interval_ms / max(1, frames)  # samples -> ms per frame
    groups = ["game", "frame workers", "char draw pool", "render", "other"]
    print("   CPU per frame, ms: " + ", ".join(f"{g} {total[g] * scale:.3f}" for g in groups))
    if a.threads:
        for nme, c in names.most_common(40):
            print(f"      {c * scale:8.3f} ms/f  {nme}  -> {group(nme)}")
    print(f"   {'inclusive ms per frame':70s} {'game':>8s} {'workers':>8s} {'chardraw':>8s} {'all':>8s}")
    for bi, (nme, _) in enumerate(buckets):
        g0, g1, g2 = incl["game"][bi] * scale, incl["frame workers"][bi] * scale, incl["char draw pool"][bi] * scale
        al = sum(incl[g][bi] for g in groups) * scale
        print(f"   {nme[:70]:70s} {g0:8.3f} {g1:8.3f} {g2:8.3f} {al:8.3f}")
    for g in ("game", "frame workers"):
        print(f"   hottest leaves under the entity frames, {g} (ms per frame):")
        for f, c in leaves[g].most_common(a.leaves):
            print(f"      {c * scale:7.4f}  {f[:150]}")
    if a.callers:
        print(f"   callers of *{a.callers}* (ms per frame):")
        for (g, f), c in callers.most_common(40):
            print(f"      {c * scale:7.4f}  [{g}] {f[:150]}")


if __name__ == "__main__":
    main()
