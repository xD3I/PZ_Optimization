#!/usr/bin/env python3
"""Game-thread time by owner group, Amdahl split and largest pieces, from pzopt-stacks.out over the route window.

  harness/gtgroups.py <run> [<run> ...] [--merge] [--name N] [--paths N] [--pieces N]

The method of research_notes/.../current_game_thread_profile.md sections 3 and 4 (gtw pass, 2026-12-04), written
down as code so every agent classifies the same way. Each sampled stack (root -> leaf, game frames only) gets ONE
group; the first matching rule wins:

  1. outside GameWindow.frameStep: leaf MainThread.mainLoop = frame limiter, else "outside the frame";
  2. waiting for the render thread: SpriteRenderer.waitForReadySlotToOpen / RenderContextQueueItem.waitUntilFinished
     anywhere, or a leaf SpriteRenderer.notifyRenderStateQueue;
  3. waiting for worker batches: leaf is a join / park method of the worker machinery (JOIN_LEAVES);
  4. UI classes anywhere (UIManager, UIElement, pzopt.Ui*, renderFrameUI) = Lua-drawn UI;
  5. by phase: LightingThread.update = lighting; GameWindow.renderInternal = draw-list building, sub-group by the
     first matching render rule (RENDER_RULES, scanned over the whole stack in rule order); GameWindow.logic =
     update, group by the FIRST actor class on the stack from the root (ACTORS); anything else in the frame =
     frame bookkeeping.

ms per frame = share of samples x the route-window mean frame time of pzopt-overlay.out. --merge adds the runs'
samples together (frame time = mean of the runs' frame times weighted by samples). Safepoint-biased: phase and
group totals are robust, a leaf's self time is not. One sample is 1 / samples of the run; a 5 % share has a
standard error of about sqrt(0.05 x 0.95 / n).
"""
import argparse
import math
import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from flamegraph import read_stacks, route_window  # noqa: E402

JOIN_LEAVES = {
    "pzopt.ShortWait.pause", "pzopt.FrameBatch.join", "pzopt.FrameBatch.run", "pzopt.FrameBatch.helpOne",
    "pzopt.FrameBatch.joinBackground", "pzopt.FrameBatch.await", "pzopt.AnimParallel.waitEval",
    "pzopt.AnimParallel.waitDone", "pzopt.PlayerLosBatch.await", "pzopt.VisPolyAsync.join", "pzopt.AnimBatch.join",
    "pzopt.SeparateBatch.join", "pzopt.UpdateBatch.join", "pzopt.UpdateBatch.joinPending", "pzopt.CharDraw.join",
    "pzopt.CharDraw.await", "pzopt.LightingBatch.join", "pzopt.SchedulerClassify.join", "pzopt.DrawRecorder.join",
    "pzopt.TileRecord.join", "pzopt.FrameBatch.spin", "pzopt.FrameBatch.park",
}
WAIT_RENDER = {"SpriteRenderer.waitForReadySlotToOpen", "RenderContextQueueItem.waitUntilFinished"}
UI_PREFIX = ("UIManager.", "UIElement.", "ISUIElement", "pzopt.Ui", "IngameState.renderFrameUI",
             "IngameState.renderframeui", "UIFont", "TextManager.", "TextDrawObject.", "UITextBox2.", "MapUI",
             "UIWorldMap", "ActionProgressBar", "ISUIHandler", "pzopt.Overlay.")
FANOUT_PREFIX = ("pzopt.UpdateBatch", "pzopt.PostupdateBatch", "pzopt.ActionEval", "pzopt.AnimParallel",
                 "pzopt.AnimBatch", "pzopt.SeparateBatch", "pzopt.SchedulerClassify", "pzopt.LightingBatch",
                 "pzopt.PlayerLosBatch", "pzopt.FrameBatch", "pzopt.ZombieLate", "pzopt.CharDraw",
                 "pzopt.VisPolyAsync", "pzopt.DrawRecorder", "pzopt.TileRecord")
BATCH_WORK = "pzopt.FrameBatch$Batch.work"

# update: first actor class from the root; (prefix tuple, group)
ACTORS = [
    (("IsoZombie.", "VirtualZombieManager.", "ZombiePopulationManager.", "ZombieGroupManager.", "ZombieGroup.",
      "pzopt.UpdateBatch", "pzopt.PostupdateBatch", "pzopt.ActionEval", "pzopt.AnimParallel", "pzopt.AnimBatch",
      "pzopt.SeparateBatch", "pzopt.ZombieLate", "pzopt.LuaZombie", "pzopt.SchedulerClassify",
      "MovingObjectUpdateScheduler.startFrame", "MovingObjectUpdateScheduler.pzoptStartFrame",
      "IsoCell.updateZombieVocals", "ZombieCountOptimiser.", "IsoWorld.FinishAnimation", "ZombieSpawnRecorder.",
      "pzopt.ZombAb", "pzopt.LuaZombieAb"), "zombies"),
    (("IsoPlayer.", "pzopt.PlayerLos", "IsoCamera.", "PlayerCamera.", "pzopt.DriveCamera"), "player"),
    (("IsoAnimal.", "AnimalManager", "AnimalPopulationManager.", "AnimalZones.", "AnimalController.",
      "pzopt.Animal", "AnimalSynchronizationManager.", "FishSchoolManager.", "AnimalTracks"), "animals"),
    (("BaseVehicle.", "VirtualVehicleManager.", "VirtualVehicle.", "WorldSimulation.", "Bullet.", "VehicleManager.",
      "VehicleParts.", "VehiclePart.", "PolygonalMap2.", "PathfindNative.", "pzopt.VehicleSmooth",
      "CollideWithObstacles", "VehicleCache."), "vehicles"),
    (("IsoChunkMap.", "IsoChunk.", "WorldStreamer.", "pzopt.LuaStream", "ChunkSaveWorker.", "IsoMetaGrid.",
      "ZoneGenerator.", "LoadGridsquarePerformanceWorkaround", "ChunkMapFilenames", "IsoWorld.pzoptHandOff",
      "pzopt.ChunkHandOff"), "chunks"),
    (("LuaEventManager.", "pzopt.LuaTick", "LuaHookManager.", "pzopt.LuaEventProfile", "Event.trigger",
      "LuaManager.call", "IngameState.onTick", "LuaTimedActionNew", "pzopt.ModLuaProfile", "KahluaThread."), "lua"),
    (("SoundManager.", "BaseSoundManager.", "FMOD", "javafmod", "WorldSoundManager.", "AmbientStreamManager.",
      "GameSounds.", "IngameState.TickMusicDirector", "FMODAmbientWalls", "pzopt.SoundTick", "ParameterZombieState",
      "ObjectAmbientEmitters.", "AmbientSoundManager.", "EmitterAmbient"), "audio"),
    (("GameEntityManager.", "zombie.entity.", "Engine.", "EntitySimulation", "UsingPlayerUpdateSystem.",
      "pzopt.EntityUpdate", "MetaEntity"), "entity"),
    (("IsoCell.ProcessItems", "IsoCell.ProcessIsoObject", "IsoCell.ProcessRemoveItems", "IsoCell.ProcessStaticUpdaters",
      "IsoObject.update", "IsoWorldInventoryObject.", "IsoDeadBody.", "IsoFire", "IsoGenerator.", "InventoryItem.",
      "IsoCell.ProcessSpottedRooms", "ItemContainer.", "IsoTrap.", "IsoBarricade.",
      "SafeHouse.", "IsoRegions.", "IsoCell.addToProcessIsoObject", "Food.", "IsoDoor.", "IsoWindow."), "objects"),
    (("LightingJNI", "LightingThread", "VisibilityPolygon", "pzopt.VisPoly"), "lighting_update"),
    (("pzopt.Stats", "pzopt.Harness", "pzopt.InputLag", "pzopt.PadLog", "pzopt.InputRecorder", "pzopt.InputLatch",
      "GameProfiler", "AbstractPerformanceProfileProbe", "pzopt.GtAb", "Core.updateKeyboard", "GameKeyboard.",
      "JoypadManager", "Mouse.", "Input.", "GameWindow.updateInput", "pzopt.UiProfile", "pzopt.FrameCap",
      "pzopt.GameThreadProfile"), "bookkeeping"),
]
OBJECT_GROUPS = ("animals", "objects", "audio", "entity", "other_world", "bookkeeping")

# render: (prefix tuple or exact set, sub-group), first rule whose frame appears anywhere on the stack
RENDER_RULES = [
    (("pzopt.ChunkAo", "pzopt.PixelLight", "pzopt.Ssr", "pzopt.Mirrors", "pzopt.CarGlass", "pzopt.SunShadow",
      "pzopt.CapsuleShadow", "pzopt.GodRays", "pzopt.Hdr", "pzopt.VoxelLight", "pzopt.CloudShadow", "pzopt.Grade",
      "pzopt.CarOccupant", "pzopt.Relief", "pzopt.Ripples", "pzopt.Wakes"), "enhancement"),
    (("LuaEventManager.", "pzopt.LuaTick", "LuaHookManager.", "Event.trigger"), "lua"),
    (("FBORenderCell.renderMovingObjects", "pzopt.CharDraw", "IsoWorld.sceneCull", "IsoZombie.render",
      "IsoGameCharacter.render", "IsoPlayer.render", "FBORenderCell.pzoptRenderOnScreenObject", "BaseVehicle.render",
      "IsoAnimal.render", "ModelSlotRenderData", "ModelManager.Add", "IsoGameCharacter.renderlast",
      "IsoMovingObject.render", "DeadBodyAtlas", "IsoZombie.pzoptRenderFlat", "FBORenderShadows",
      "FBORenderCell.renderAnimals", "AnimalTracks"), "characters"),
    ({"FBORenderCell.renderOneChunk", "FBORenderCell.renderOneLevel", "FBORenderCell.pzoptBakeFloors",
      "FBORenderCell.pzoptBakeObjects", "FBORenderCell.pzoptBakeTrees", "FBORenderCell.pzoptBakeInfo",
      "FBORenderChunkManager.beginRenderChunkLevel", "FBORenderChunkManager.endRenderChunkLevel",
      "FBORenderCell.pzoptBakeFlush"}, "bakes"),
    (("pzopt.BakeScheduler", "pzopt.TreeBake", "pzopt.TreeAppend", "pzopt.BakePrep"), "bakes"),
    (("FBORenderCell.renderTranslucent", "FBORenderCell.renderOneChunk_Translucent",
      "FBORenderCell.renderOneLevel_Translucent", "FBORenderCell.pzoptRenderTranslucent",
      "FBORenderCell.renderItemsInWorld", "FBORenderCell.renderWorldInventoryObject", "FBORenderCell.renderCorpse",
      "FBORenderCell.renderMinusFloor", "FBORenderCell.pzoptRenderMinusFloor", "pzopt.TileRecord",
      "pzopt.DrawRecorder", "FBORenderCell.renderOneChunk_TranslucentFloor", "FBORenderCell.renderTranslucentFloor",
      "pzopt.TranslucentOrder", "FBORenderCell.renderFloor", "FBORenderCell.pzoptRenderFloor",
      "FBORenderCell.renderTrees", "FBORenderTrees", "FBORenderItems", "FBORenderCorpses",
      "FBORenderCell.renderOneLevel_TranslucentFloor"), "tilewalk"),
    (("IsoWorld.renderWeatherFX", "WeatherFxMask", "IsoWeatherFX", "ParticleRectangle", "WeatherParticleDrawer",
      "ImprovedFog", "pzopt.FogPass", "IsoWater", "FBORenderCell.renderWater", "IsoPuddles", "FBORenderCell.renderPuddles",
      "FBORenderCell.renderRainSplashes", "pzopt.RainTiles", "FBORenderCell.renderFog", "IsoWorld.renderRain",
      "ClimateManager", "WeatherShader", "PuddlesShader", "pzopt.PuddleCache", "FBORenderCell.renderSnow",
      "IsoWaterGeometry", "WaterShader", "FBORenderWater"), "weather"),
    (("FBORenderCell.runChecks", "FBORenderCutaways", "FBORenderCell.calculateOccludingSquares",
      "FBORenderCell.checkNewlyOnScreenChunks", "FBORenderCell.prepareChunk", "IsoChunk.getCutawayData",
      "FBORenderCell.pzoptHasDirtyChunkTexturesForOcclusion", "FBORenderOcclusion", "FBORenderCell.checkChunksWithTrees",
      "FBORenderCell.checkTreeTranslucency", "FBORenderCell.recalculateGridStacks", "FBORenderLevels.calculateInStencilRect",
      "IsoCell.GetBuildingsInFrontOfCharacter", "FBORenderCell.isBlackedOutBuildingSquare", "FBORenderCell.pzoptSchedulePlan",
      "FBORenderCell.checkPuddlesQualityOption", "IsoCell.CalculateBuildingsToCollapse", "FBORenderCell.calculateObjectsObscuringPlayer",
      "FBORenderCell.checkSeenRooms", "pzopt.Cutaway", "pzopt.Occlusion", "IsoGridStack", "IsoCell.cullFlickeringLights"),
     "checks"),
    (("LightingJNI", "LightingThread", "IsoLightSource", "pzopt.Darkness"), "lighting_render"),
    (("VisibilityPolygon", "pzopt.VisPoly"), "vispoly"),
]

GROUPS = [
    ("zombies", "Zombie simulation (update, spawning, separation, action states, animation)"),
    ("player", "Player"),
    ("world", "World and object updates (sum of the next six rows)"),
    ("animals", "- animals"), ("objects", "- objects / cell"), ("audio", "- audio"), ("entity", "- entity systems"),
    ("other_world", "- other world update"), ("bookkeeping", "- frame bookkeeping, input"),
    ("vehicles", "Vehicles, physics and pathfinding"),
    ("chunks", "Chunk streaming and hand-off (game-thread side)"),
    ("lightvis", "Lighting and visibility (sum of the next four rows)"),
    ("lighting_phase", "- `LightingThread.update` phase"), ("lighting_update", "- lighting calls inside the update"),
    ("lighting_render", "- render-side lighting passes"), ("vispoly", "- visibility polygon"),
    ("draw", "Draw-list building (sum of the next seven rows)"),
    ("tilewalk", "- per-frame tile walk (translucent objects, floors, items)"), ("bakes", "- chunk-texture bakes"),
    ("characters", "- characters (and vehicles, corpses' shadows)"), ("checks", "- chunk checks, cutaways, occlusion"),
    ("render_other", "- frame start / end, composite, other"), ("weather", "- weather, fog, water"),
    ("enhancement", "- enhancement passes"),
    ("luaui", "Lua event dispatch + Lua-drawn UI (sum of the next two rows)"),
    ("lua", "- Lua events (OnTick and others)"), ("ui", "- UI update and draw"),
    ("wait_workers", "Waiting for worker batches"), ("wait_render", "Waiting for the render thread"),
    ("outside", "Outside the frame, not the limiter"), ("limiter", "Frame limiter (`MainThread.mainLoop` outside a frame)"),
]
SUMS = {
    "world": OBJECT_GROUPS, "lightvis": ("lighting_phase", "lighting_update", "lighting_render", "vispoly"),
    "draw": ("tilewalk", "bakes", "characters", "checks", "render_other", "weather", "enhancement"),
    "luaui": ("lua", "ui"),
}


def match(frame, rule):
    if isinstance(rule, set):
        return frame in rule
    return frame.startswith(rule)


def phase_of(path):
    for f in path:
        if f == "GameWindow.logic":
            return "update"
        if f == "GameWindow.renderInternal":
            return "render"
        if f == "LightingThread.update":
            return "lighting"
    return "frame other" if "GameWindow.frameStep" in path else "outside"


def classify(path):
    leaf = path[-1]
    ph = phase_of(path)
    if ph == "outside":
        return ("limiter" if leaf == "MainThread.mainLoop" else "outside"), ph
    if any(f in WAIT_RENDER for f in path) or leaf == "SpriteRenderer.notifyRenderStateQueue":
        return "wait_render", ph
    if leaf in JOIN_LEAVES:
        return "wait_workers", ph
    if any(f.startswith(UI_PREFIX) for f in path):
        return "ui", ph
    if ph == "lighting":
        return "lighting_phase", ph
    if ph == "render":
        for rule, g in RENDER_RULES:
            if any(match(f, rule) for f in path):
                return g, ph
        return "render_other", ph
    if ph == "update":
        for f in path:
            for rule, g in ACTORS:
                if f.startswith(rule):
                    return g, ph
        if any(f.startswith("MovingObjectUpdateScheduler") for f in path):
            return "zombies", ph  # a character's update / postupdate without a more specific frame (mostly zombies)
        if any(f.startswith("IsoCell.") for f in path):
            return "objects", ph  # the cell's own update outside every actor
        return "other_world", ph
    return "bookkeeping", ph


def frame_ms(run, window):
    p = Path(run) / "pzopt-overlay.out"
    ft = []
    if p.exists() and window:
        lines = p.read_text().splitlines()
        hdr = lines[0].split(",")
        i_ft, i_ep = hdr.index("frametime"), hdr.index("epoch_ms")
        for l in lines[1:]:
            c = l.split(",")
            try:
                ep = int(c[i_ep])
            except (ValueError, IndexError):
                continue
            if window[0] <= ep <= window[1]:
                ft.append(float(c[i_ft]))
    return (sum(ft) / len(ft), len(ft)) if ft else (float("nan"), 0)


def threads(run):
    p = Path(run) / "pzopt-threads.out"
    out = {}
    if not p.exists():
        return out
    for l in p.read_text().splitlines():
        if l.startswith("#"):
            if "process_share=" in l:
                out["process_cores"] = float(l.split("process_share=")[1])
            continue
        c = l.split("\t")
        if len(c) >= 3 and c[0] != "thread":
            try:
                out[c[0]] = float(c[2])
            except ValueError:
                pass
    return out


class Result:
    def __init__(self, name):
        self.name = name
        self.groups = Counter()
        self.phases = Counter()
        self.phase_wait = Counter()
        self.samples = 0
        self.batch = Counter()  # own batch share by phase
        self.residue = 0
        self.ms_weighted = 0.0
        self.paths = Counter()
        self.workers_cores = 0.0
        self.chardraw_cores = 0.0
        self.process_cores = 0.0
        self.nruns = 0

    @property
    def frame(self):
        return self.ms_weighted / self.samples if self.samples else float("nan")

    def add(self, run, window):
        frames, stacks, samples, seconds, hz = read_stacks(run, window)
        fms, _ = frame_ms(run, window)
        self.samples += samples
        self.ms_weighted += fms * samples
        th = threads(run)
        self.workers_cores += sum(v for k, v in th.items() if k.startswith("pzopt-frame-"))  # share_of_wall: cores
        self.chardraw_cores += sum(v for k, v in th.items() if k.startswith("pzopt-chardraw"))
        self.process_cores += th.get("process_cores", 0.0)
        self.nruns += 1
        for path, c in stacks.items():
            g, ph = classify(path)
            self.groups[g] += c
            self.phases[ph] += c
            if g in ("wait_render", "wait_workers"):
                self.phase_wait[ph] += c
            if BATCH_WORK in path:
                self.batch[ph] += c
            elif g not in ("wait_workers", "wait_render") and any(f.startswith(FANOUT_PREFIX) for f in path):
                self.residue += c
            self.paths[path] += c

    def share(self, g):
        if g in SUMS:
            return sum(self.groups[x] for x in SUMS[g]) / max(1, self.samples)
        return self.groups[g] / max(1, self.samples)


def pct(x):
    return f"{100 * x:.1f}"


def tree_lines(res, n_paths, min_pct=3.0):
    root = {}
    for path, c in res.paths.items():
        node = root
        for f in path:
            e = node.setdefault(f, [0, {}])
            e[0] += c
            node = e[1]
    total = max(1, res.samples)
    out = []

    def walk(node, depth, prefix_name=None):
        for name, (cnt, kids) in sorted(node.items(), key=lambda kv: -kv[1][0]):
            p = 100.0 * cnt / total
            if p < min_pct or len(out) >= n_paths:
                continue
            label, k, cur = name, kids, cnt
            while k:  # collapse a chain while one callee holds >= 92 % of its caller
                nm, (cc, kk) = max(k.items(), key=lambda kv: kv[1][0])
                if cc < 0.92 * cur:
                    break
                if label.split(" ... ")[0] != nm:
                    label = label.split(" ... ")[0] + " ... " + nm
                k, cur = kk, cc
            out.append(f"{' ' * depth}{p:5.1f}% {cnt * res.frame / total:5.2f}ms  {label}")
            walk(k, depth + 1)

    walk(root, 0)
    return out


def pieces(res, n, floor_pct=1.0):
    """Leaf-most frames: inclusive share >= floor and no single callee holding >= floor."""
    inc, kid_max = Counter(), Counter()
    total = max(1, res.samples)
    node_cnt = Counter()
    for path, c in res.paths.items():
        for i in range(len(path)):
            node_cnt[path[:i + 1]] += c
    for key, c in node_cnt.items():
        if len(key) > 1:
            parent = key[:-1]
            kid_max[parent] = max(kid_max[parent], c)
    out = []
    for key, c in node_cnt.items():
        if 100.0 * c / total >= floor_pct and 100.0 * kid_max[key] / total < floor_pct:
            out.append((c, key))
    out.sort(reverse=True)
    lines = []
    for c, key in out[:n]:
        g, _ = classify(key)
        lines.append(f"{100.0 * c / total:5.1f}% {c * res.frame / total:5.2f}ms  [{g}] {' > '.join(key[-3:])}")
    return lines


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("runs", nargs="+")
    ap.add_argument("--merge", action="store_true", help="add the runs' samples into one column")
    ap.add_argument("--name", default=None, help="column name for --merge")
    ap.add_argument("--paths", type=int, default=0, help="print the top N collapsed inclusive paths")
    ap.add_argument("--pieces", type=int, default=0, help="print the N largest indivisible pieces")
    a = ap.parse_args()
    results = []
    if a.merge:
        r = Result(a.name or Path(a.runs[0]).name)
        for run in a.runs:
            r.add(run, route_window(run))
        results.append(r)
    else:
        for run in a.runs:
            r = Result(Path(run).name)
            r.add(run, route_window(run))
            results.append(r)
    cols = [r.name for r in results]
    print("| Group | " + " | ".join(cols) + " |")
    print("|---|" + "---|" * len(cols))
    for g, label in GROUPS:
        cells = []
        for r in results:
            s = r.share(g)
            cells.append(f"{pct(s)} ({s * r.frame:.2f})" if not label.startswith("- ") else pct(s))
        print(f"| {label} | " + " | ".join(cells) + " |")
    print()
    print("| Amdahl split | " + " | ".join(cols) + " |")
    print("|---|" + "---|" * len(cols))

    def row(label, f):
        print(f"| {label} | " + " | ".join(f(r) for r in results) + " |")

    row("samples (runs)", lambda r: f"{r.samples} ({r.nruns})")
    row("frame time, ms", lambda r: f"{r.frame:.2f}")
    for ph in ("update", "render", "lighting", "frame other", "outside"):
        row(f"phase {ph}, % (waiting %) / ms", lambda r, ph=ph: f"{pct(r.phases[ph] / r.samples)} ({pct(r.phase_wait[ph] / r.samples)}) / {r.phases[ph] / r.samples * r.frame:.2f}")
    waits = lambda r: r.groups["wait_render"] + r.groups["wait_workers"] + r.groups["limiter"]
    work = lambda r: r.samples - waits(r)
    own = lambda r: sum(r.batch.values())
    row("WORK, % / ms", lambda r: f"{pct(work(r) / r.samples)} / {work(r) / r.samples * r.frame:.2f}")
    row("own batch share, % (update / render / other)", lambda r: f"{pct(own(r) / r.samples)} ({pct(r.batch['update'] / r.samples)} / {pct(r.batch['render'] / r.samples)} / {pct((own(r) - r.batch['update'] - r.batch['render']) / r.samples)})")
    row("own batch share, ms", lambda r: f"{own(r) / r.samples * r.frame:.2f}")
    row("waiting for workers, % / ms", lambda r: f"{pct(r.groups['wait_workers'] / r.samples)} / {r.groups['wait_workers'] / r.samples * r.frame:.2f}")
    row("waiting for the render thread, ms", lambda r: f"{r.groups['wait_render'] / r.samples * r.frame:.2f}")
    row("serial residue of the fan-out subsystems, %", lambda r: pct(r.residue / r.samples))
    row("own batch share, % of WORK", lambda r: f"{100 * own(r) / max(1, work(r)):.2f}")
    row("strictly serial, % of WORK", lambda r: f"{100 * (work(r) - own(r)) / max(1, work(r)):.2f}")
    row("strictly serial, ms", lambda r: f"{(work(r) - own(r)) / r.samples * r.frame:.2f}")
    row("frame workers, cores (sum over runs / runs)", lambda r: f"{r.workers_cores / r.nruns:.2f}")
    row("frame-worker CPU per frame, ms", lambda r: f"{r.workers_cores / r.nruns * r.frame:.2f}")
    row("char-draw pool CPU per frame, ms", lambda r: f"{r.chardraw_cores / r.nruns * r.frame:.2f}")
    row("process, cores", lambda r: f"{r.process_cores / r.nruns:.2f}")
    row("ceiling with unlimited workers (1000 / serial ms), fps", lambda r: f"{1000 / max(1e-9, (work(r) - own(r)) / r.samples * r.frame):.0f}")
    for r in results:
        se = lambda s: 100 * math.sqrt(max(s, 1e-9) * (1 - s) / r.samples)
        print(f"\n{r.name}: standard error of a 5 % share {se(0.05):.1f} pt, of a 30 % share {se(0.30):.1f} pt")
        if a.paths:
            print(f"\ntop inclusive paths ({r.name}, frame {r.frame:.2f} ms):")
            print("\n".join(tree_lines(r, a.paths)))
        if a.pieces:
            print(f"\nlargest indivisible pieces ({r.name}): inclusive >= 1 %, no callee >= 1 %")
            print("\n".join(pieces(r, a.pieces)))


if __name__ == "__main__":
    main()
