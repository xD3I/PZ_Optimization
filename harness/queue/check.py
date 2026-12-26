#!/usr/bin/env python3
"""check.py <run dir> [--against <run|baseline.json>]... [--cap 240] [--goal "..."]: is a finished run of the queue a valid measurement,
and what moved against the comparison runs? All in code: judge.py's card, its deltas and noise floors, drive_check.py's limits.

Last line: verdict=valid|invalid|none tail_regressed=yes|no|- headroom_finding=yes|no reason=...
  invalid  no completed route (bench, drive), a crash, missing logs, or a path drive outside drive_check.py's limits
  none     a mode without a measured route (verify, play)
  tail_regressed    a frame-tail metric (p99, p99.9, max, 1%-low, frames >33 ms, stdev, jitter) is worse than a comparison run beyond noise
  headroom_finding  below the cap while neither the CPU nor the GPU is saturated (the project's objective)
Whether the goal was reached is the reader's decision. Writes <run>/judge.json (the card the dashboards import).
"""
import argparse
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import drive_check  # noqa: E402
import judge  # noqa: E402
from analyze import FPS_TARGET, summarize  # noqa: E402

TAIL = re.compile(r"p99|max|>33|stdev|jitter|1%-low")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("run")
    ap.add_argument("--against", action="append", default=[])
    ap.add_argument("--cap", type=float, default=FPS_TARGET)
    ap.add_argument("--goal", default="")
    a = ap.parse_args()
    run = Path(a.run)
    opts = dict(l.split("=", 1) for l in (run / "run.opts").read_text(errors="replace").splitlines() if "=" in l) if (run / "run.opts").exists() else {}
    log = run / "console.txt"
    routes = len(re.findall(r"route (?:complete|done)", log.read_text(errors="replace"))) if log.exists() else 0
    s = summarize(str(run))
    c = judge.card(s, a.cap)
    why = []
    if opts.get("crashed", "0") not in ("0", ""):
        why.append("the game crashed")
    if not routes:
        why.append("the route did not complete")
    if c["facts"]["missing"]:
        why.append("missing: " + ", ".join(c["facts"]["missing"]))
    drive = drive_check.judge(str(run), use_jev=False, quiet=True, out_json=str(run / "drive-check.json"))
    if drive is not None:
        d = drive["card"]
        c["drive"] = {k: d[k] for k in ("completed", "failed_checks", "seconds", "top_kmh", "cruise_share", "xte_max_tiles", "impacts",
                                        "unplanned_dips", "stop_for_obstacle_s", "chunk_ahead_s", "streaming_note")}
        c["drive"]["verdict"] = "failed" if d["failed_checks"] else "valid"
        print(drive_check.line(drive))
        if d["failed_checks"]:
            why.append("drive: " + ", ".join(d["failed_checks"]))
    state, tail = {"goal": a.goal, "run": c, "against": []}, []
    for spec in a.against:
        try:
            other, name = judge.load_against(spec)
            fd, dl = judge.frame_deltas(s, other), judge.deltas(s, other)
        except (SystemExit, KeyError, TypeError, OSError, ValueError) as e:
            print(f"vs {spec}: not comparable ({e})")
            continue
        state["against"].append({"name": name, "card": judge.card(other, a.cap), "presented_frame_deltas": fd,
                                 "sampler_and_streamer_deltas": dl["performance"], "utilization_and_gc_deltas": dl["utilization_and_gc"]})
        rows = (fd or {}).get("rows") or dl["performance"]
        real = [r for r in rows if r["verdict"] != "within noise"]
        tail += [r for r in real if r["verdict"] == "worse" and TAIL.search(r["metric"])]
        print(f"vs {name}: " + ("; ".join(f"{r['metric']} {r['run']} vs {r['against']} {r['unit']} ({r['verdict']})" for r in real) or "everything within noise"))
    mode = opts.get("mode", "")
    v = "none" if mode in ("verify", "play") and "the game crashed" not in why else "invalid" if why else "valid"
    head = c["facts"]["below_cap_and_hardware_idle"]
    (run / "judge.json").write_text(json.dumps({"goal": a.goal, "state": state, "answers": {"verdict": {"choice": v}}}, indent=1))
    if a.goal:
        print(f"goal: {a.goal}")
    print(f"verdict={v} tail_regressed={('yes' if tail else 'no') if state['against'] else '-'} headroom_finding={'yes' if head else 'no'}"
          f" reason={'; '.join(why) if v == 'invalid' else '-'}")


if __name__ == "__main__":
    main()
