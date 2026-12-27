#!/usr/bin/env python3
"""The order of the run queue (harness/queue.sh): the only sorter of a machine's pending jobs.

  harness/queue/order.py rank --q <PZQ_DIR> --machine <m> [--why]
  harness/queue/order.py suggest --intent "<what the session wants to learn>" [--resource r1,r2] [--args "<run.sh args>"]
  harness/queue/order.py resources

rank: rules in code where something is clear (rules_rank: waited over 45 min, urgent, a session's last step), else Laya, a small
local model fine-tuned on the queue's own job texts (laya_rank; harness/queue/laya.sh). Never fails for Laya's sake: the rules alone
while a desktop job runs (Laya computes on the desktop), when it is down, or with "rules" in ~/.config/pzopt/queue-order ($PZQ_ORDER).
Facts per pending job: the session's name, the job's intent and the session's progress (both typed by the session at submit), how
long it has waited, its size estimate, its place among the session's own pending jobs, what is running now.
Output: one line per pending job, pick first: "<job dir>\t<Laya's probability>\t<eta seconds>"; exit 1 = nothing pending. The plan also goes
to <PZQ_DIR>/machines/<m>/plan (what `queue.sh next` prints, with who chose).

suggest: the standard bench run (benches.json; every entry names the resources it tests) whose scene words and resources fit the
intent. key=value lines; bench=none when no scene word of the catalog is in the intent.
"""
import argparse
import datetime as dt
import glob
import json
import math
import os
import re
import sys
import time
from pathlib import Path

CLAUDE_PROJECTS = Path.home() / ".claude" / "projects"

def read_kv(path):
    out = {}
    try:
        for line in Path(path).read_text(errors="replace").splitlines():
            if "=" in line:
                k, v = line.split("=", 1)
                out.setdefault(k, v)
    except OSError:
        pass
    return out


def read(path, default=""):
    try:
        return Path(path).read_text(errors="replace").strip()
    except OSError:
        return default


def epoch(stamp):
    try:
        return dt.datetime.strptime(stamp, "%Y-%m-%d %H:%M:%S").timestamp()
    except (TypeError, ValueError):
        return None


def session_start(q, sid):
    """First timestamp of the Claude Code transcript <sid>.jsonl, else the queue's first sight of the session."""
    for f in glob.glob(str(CLAUDE_PROJECTS / "*" / f"{sid}.jsonl")):
        try:
            with open(f, errors="replace") as fh:
                for _, line in zip(range(60), fh):
                    i = line.find('"timestamp":"')
                    if i >= 0:
                        s = line[i + 13:line.index('"', i + 13)]
                        return dt.datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp()
        except (OSError, ValueError):
            pass
    return epoch(read(Path(q) / "sessions" / sid / "first_seen")) or None


def gather(q, machine):
    q = Path(q)
    now = time.time()
    jobs = []
    for d in sorted(glob.glob(str(q / "jobs" / "*"))):
        j = read_kv(Path(d) / "job")
        if not j:
            continue
        j["_dir"] = d
        j["_status"] = read(Path(d) / "status", "unknown")
        jobs.append(j)
    pending = [j for j in jobs if j["_status"] == "pending" and j.get("machine") == machine]
    running = [j for j in jobs if j["_status"] == "running" and j.get("machine") == machine]

    def is_prio(j):  # the maintainer's priority: sessions/<sid>/priority exists, or the job's intent starts with it
        return ((q / "sessions" / j.get("session", "?") / "priority").exists()
                or (j.get("intent") or "").startswith("MAINTAINER PRIORITY"))

    # whether the job started last on this machine (running or finished) was a priority one: the turns alternate
    last = max(((epoch(read(Path(j["_dir"]) / "started")) or 0, j) for j in jobs
                if j.get("machine") == machine and j["_status"] != "pending"), key=lambda t: t[0], default=None)
    last_prio = bool(last and is_prio(last[1]))

    sessions = {}

    def sess(sid):
        if sid not in sessions:
            sd = q / "sessions" / sid
            start = session_start(q, sid)
            mine = [j for j in jobs if j.get("session") == sid]
            waited = 0.0
            for j in mine:  # queue wait of every job of the session: submitted -> started (or now while pending)
                sub = epoch(j.get("submitted"))
                if sub is None:
                    continue
                st = epoch(read(Path(j["_dir"]) / "started"))
                if j["_status"] == "pending":
                    waited += now - sub
                elif st is not None and st >= sub:
                    waited += st - sub
            prog_at = epoch(read(sd / "progress_at"))
            sessions[sid] = {
                "name": read(sd / "name") or sid[:8],
                "intent": read(sd / "intent") or "(not given)",
                "progress": read(sd / "progress") or "(not given)",
                "progress_updated_min_ago": round((now - prog_at) / 60, 1) if prog_at else None,
                "session_age_min": round((now - start) / 60, 1) if start else None,
                "total_queue_wait_min": round(waited / 60, 1),
                "jobs_done_or_failed": sum(1 for j in mine if j["_status"] in ("done", "failed")),
                "jobs_pending_everywhere": sum(1 for j in mine if j["_status"] == "pending"),
            }
        return sessions[sid]

    cands = []
    for j in pending:
        sid = j.get("session", "?")
        s = sess(sid)
        sub = epoch(j.get("submitted"))
        own = [p for p in pending if p.get("session") == sid]
        cands.append({
            "id": j.get("id"),
            "label": j.get("label"),
            "kind": j.get("kind"),
            "session": s["name"],
            "intent": j.get("intent") or "(not given)",
            "session_progress": j.get("progress") or s["progress"],
            "waited_min": round((now - sub) / 60, 1) if sub else None,
            "estimate_s": int(j.get("size") or 0) or None,
            "estimate_from": j.get("size_from") or "?",
            "position_in_own_session_batch": 1 + own.index(j),
            "session_pending_on_this_machine": len(own),
            "blocked": read(Path(j["_dir"]) / "blocked") or None,
            "resources_tested": j.get("resource") or None,
            "bench": j.get("bench") or None,
            "args": (j.get("args") or "")[:200],
            "goal": j.get("goal") or None,
            "_dir": j["_dir"],
            "_prio": is_prio(j),
        })
    run_now = None
    if running:
        r = running[0]
        st = epoch(read(Path(r["_dir"]) / "started"))
        el = (now - st) if st else 0
        run_now = {"label": r.get("label"), "session": sess(r.get("session", "?"))["name"],
                   "estimate_s": int(r.get("size") or 0) or None, "elapsed_s": int(el),
                   "remaining_s_estimate": max(0, int(r.get("size") or 0) - int(el))}
    return cands, run_now, sessions, last_prio


def eta(order, run_now):
    t = run_now["remaining_s_estimate"] if run_now else 0
    out = []
    for c in order:
        out.append(t)
        t += c["estimate_s"] or 60
    return out


def write_plan(q, machine, order, probs, etas, run_now, how):
    p = Path(q) / "machines" / machine
    p.mkdir(parents=True, exist_ok=True)
    lines = [f"plan for {machine} at {time.strftime('%Y-%m-%d %H:%M:%S')} ({how})"]
    if run_now:
        lines.append(f" running: {run_now['label']} ({run_now['session']}), ~{run_now['remaining_s_estimate']} s left of ~{run_now['estimate_s']} s")
    for n, (c, pr, e) in enumerate(zip(order, probs, etas), 1):
        lines.append(f"{n:2d}. {c['id']} {c['label'][:30]:30s} {c['session'][:22]:22s} ~{c['estimate_s'] or '?'} s, "
                     f"waited {c['waited_min']} min, starts in ~{round(e / 60, 1)} min  p={pr:.2f}  intent: {c['intent'][:80]}")
    tmp = p / "plan.tmp"
    tmp.write_text("\n".join(lines) + "\n")
    os.replace(tmp, p / "plan")


STARVED_MIN = 45     # past this a job goes first, the longest wait first

# The rules (maintainer, 2026-12-26).
# The words are phrases, not single words: "release 36d8518f at its defaults" names a build and is not urgent.
URGENT = re.compile(
    r"\brelease (of master|of the|candidate|zip|build|blocker|check)|\brelease\.sh|\bpublish(es|ing)? |\bhot-?fix|\bregression (check|test)|"
    r"\bunblocks?\b|\bblocks (the|two|three|other|others|all|every)|\bblocked on this|\bwaits? (for|on) (this|it|them|that)\b|"
    r"\b(runs|jobs|sessions)( of others?( sessions)?)? (depend on|need|wait for)\b|\b(is|are) waiting for\b|\bdepends? on (this|it)\b|\bothers? (need|depend|wait)|\bplayers? (wait|cannot|can't|report)|(?<!not )\burgent\b", re.I)
NOT_URGENT = re.compile(r"\bnot urgent\b|\bno hurry\b|\bmay go (behind|after|last)\b|\bcan go (behind|after|last)\b", re.I)
LAST_STEP = re.compile(r"\blast (step|check|run)\b|\bfinal (verification|check|run|encode)\b|\bbefore (the|a|my) (commit|merge|release)\b|"
                       r"\bthen commit\b|\bwrap(ping)?[- ]?up\b|\b([2-9]|\d\d)(/| of )\6\b", re.I)   # 7/7, 2 of 2


def rules_rank(machine, cands):
    """(order, probs, how): waited over 45 min, then urgent, then a session's last step, then its first job, then long wait / short job."""
    laptop, runs = machine != "desktop", any(c["kind"] == "run" for c in cands)

    def score(c):
        text, w = f"{c['intent']} | {c['session_progress']}", c.get("waited_min") or 0
        s = min(w, 45) / 45 * 12 - 2 * math.log2(max(c["estimate_s"] or 60, 30) / 60)
        s += 60 + w / 10 if w > STARVED_MIN else 0
        why = ["waited long"] if w > STARVED_MIN else []
        if URGENT.search(text) and not NOT_URGENT.search(text):
            s += 26; why.append("urgent")
        if LAST_STEP.search(text) or c["kind"] == "media":
            s += 14; why.append("last step")
        s -= 12 if c["position_in_own_session_batch"] > 1 else 0
        s -= 30 if c["kind"] == "build" and laptop and runs and w < 10 and "urgent" not in why else 0
        return s, why
    rated = {c["id"]: score(c) for c in cands}
    left, order = list(cands), []
    while left:  # a session's own jobs stay in the order it submitted them
        first = [c for c in left if not any(o["session"] == c["session"] and o["position_in_own_session_batch"] < c["position_in_own_session_batch"] for o in left)]
        c = max(first, key=lambda c: (rated[c["id"]][0], -int(c["id"])))
        order.append(c); left.remove(c)
    why = ", ".join(rated[order[0]["id"]][1]) or "long wait, short job"
    return order, [0.0] * len(order), f"rules in code; first because: {why}"


def desktop_busy(q):
    """A job runs on the desktop, where Laya computes too (~1 s on 4 threads): do not disturb a measurement."""
    return any(read(Path(d) / "status") == "running" and read_kv(Path(d) / "job").get("machine") == "desktop"
               for d in glob.glob(str(Path(q) / "jobs" / "*")))


# Laya, fine-tuned on the queue's own job texts (maintainer, 2026-12-26; harness/queue/laya.sh, ~/pzopt-wt/laya-queue). The question must
# keep the wording and the lengths of the training data (tune/common.py `compact`): a change here needs a new training.
LAYA_URL = os.environ.get("PZQ_LAYA_URL") or "http://127.0.0.1:8767"
LAYA_MAX_JOBS = 12   # trained on up to 8 jobs, tested on up to 12; the rest follows in the rules' order
LAYA_RULES = ("Pick the job the shared machine runs next. A job that waited over 45 minutes goes first. Then urgent work: a release, a build or check others wait for, "
              "a session on its last step. Then a session's first job before another session's second. Else the longer wait and the shorter job. "
              "On a laptop a game run goes before a build that waited under 10 minutes.")


def laya_question(machine, cands):
    def short(s, n):
        s = " ".join(s.split())
        return s if len(s) <= n else s[:n].rsplit(" ", 1)[0]
    name = "ABCDEFGHIJKLMNOP"
    state = f"machine: {machine} ({'desktop' if machine == 'desktop' else 'laptop'})\n" + "\n".join(
        f"{name[i]}: session {c['session']} | intent: {short(c['intent'], 220)} | progress: {short(c['session_progress'], 110)}" for i, c in enumerate(cands))
    crit = {name[i]: f"waited {round(c.get('waited_min') or 0)} min, ~{int(c['estimate_s'] or 60)} s, {c['kind']}, job {c['position_in_own_session_batch']} of session "
                     f"{short(c['session'], 18)}: {short(c['intent'], 60)}" for i, c in enumerate(cands)}
    return state, {"next": {"type": "choice", "instructions": LAYA_RULES, "criteria": crit}}


def laya_rank(args, cands):
    """The rules where a phrase, a last step or a 45-minute wait is clear, else Laya. Never fails: the rules when it is down or must not compute."""
    order, probs, how = rules_rank(args.machine, cands)
    if "long wait, short job" not in how:
        return order, probs, how
    if desktop_busy(args.q):
        return order, probs, how + " (a desktop job runs, Laya is not asked)"
    use = order[:LAYA_MAX_JOBS]
    use.sort(key=lambda c: int(c["id"]))
    try:
        import urllib.request
        state, qs = laya_question(args.machine, use)
        req = urllib.request.Request(LAYA_URL + "/order", data=json.dumps({"state": state, "questions": qs}).encode(), headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=20) as r:
            pr = json.loads(r.read())["probabilities"]
        p = {c["id"]: float(pr["ABCDEFGHIJKLMNOP"[i]]) for i, c in enumerate(use)}
    except Exception as e:  # noqa: BLE001
        print(f"order: Laya unavailable, rules alone: {e}", file=sys.stderr)
        return order, probs, how + " (Laya unavailable)"
    left, out = list(use), []
    while left:  # a session's own jobs stay in the order it submitted them
        first = [c for c in left if not any(o["session"] == c["session"] and o["position_in_own_session_batch"] < c["position_in_own_session_batch"] for o in left)]
        c = max(first, key=lambda c: (p[c["id"]], -int(c["id"])))
        out.append(c)
        left.remove(c)
    out += [c for c in order if c not in out]
    return out, [p.get(c["id"], 0.0) for c in out], f"Laya, {p[out[0]['id']]:.0%} sure; the rules found nothing urgent"


def rank(args):
    cands, run_now, sessions, last_prio = gather(args.q, args.machine)
    if not cands:
        return 1
    # jobs the maintainer gave priority take turns with the others (one each, starting with whoever did not run
    # last), in submission order; the others in the order of the rules / Laya
    prio = sorted((c for c in cands if c["_prio"]), key=lambda c: c["id"])
    cands = [c for c in cands if not c["_prio"]]
    alone = (os.environ.get("PZQ_ORDER") or read(Path.home() / ".config" / "pzopt" / "queue-order")) == "rules"
    if len(cands) <= 1:
        order, probs, how = cands, [1.0] * len(cands), "single candidate"
    else:
        order, probs, how = rules_rank(args.machine, cands) if alone else laya_rank(args, cands)
    if prio:
        mine, theirs, merged, ps = list(prio), list(zip(order, probs)), [], []
        turn_mine = not last_prio
        while mine or theirs:
            if (turn_mine and mine) or not theirs:
                merged.append(mine.pop(0)); ps.append(1.0)
            else:
                c, pr_ = theirs.pop(0); merged.append(c); ps.append(pr_)
            turn_mine = not turn_mine
        order, probs = merged, ps
        how = f"{len(prio)} maintainer-priority job(s) take turns with the others; " + how
    etas = eta(order, run_now)
    write_plan(args.q, args.machine, order, probs, etas, run_now, how)
    for c, p, e in zip(order, probs, etas):
        print(f"{c['_dir']}\t{p:.3f}\t{e}")
    if args.why:
        print(how, file=sys.stderr)
    return 0


CATALOG = Path(__file__).parent / "benches.json"


def load_catalog():
    return json.loads(CATALOG.read_text())


def tokens_cover(catalog_args, submitted):
    """The submitted run.sh arguments contain every option (with its value) of the catalog entry."""
    sub = submitted.split()
    pairs = set(zip(sub, sub[1:] + [""]))
    toks = catalog_args.split()
    i = 0
    while i < len(toks):
        t = toks[i]
        nxt = toks[i + 1] if i + 1 < len(toks) and not toks[i + 1].startswith("--") else None
        if nxt is not None:
            if (t, nxt) not in pairs:
                return False
            i += 2
        else:
            if t not in sub:
                return False
            i += 1
    return True


# scene words of an intent -> the catalog entries they mean (an entry's own name counts too)
SCENES = {
    r"storm|thunder|rain|puddles?|lightning": ["storm"], r"fog|mist": ["fog"], r"louisville|horde|zombies?|crowd|population": ["louisville"],
    r"helicopter|chopper": ["helicopter"], r"house alarm|car alarm|world sound|addsound": ["alarm-storm"], r"sounds?|audio|fmod": ["sound-storm-horde"],
    r"zoom(ing|ed)?": ["zoom-cycle"], r"torch|night|flashlight": ["night-torch"], r"flicker\w*|blink\w*": ["flicker"], r"screenshot|black tiles?": ["shot"],
    r"boot|load(ing)?( times?| a save| the save)|start-?up": ["load"], r"ragdolls?|shoot\w*|gunfire|corpses?": ["horde-shoot"],
    r"reflections?|mirrors?": ["reflections-walk"], r"chunk (latency|streaming|arrival)|streaming|dri(ve|ving)|120 km/h": ["drive-120", "drive-120-south"],
    r"60 km/h": ["drive-60"], r"uncapped|headroom": ["spin-uncapped"], r"spin(ning)?|cutaways?": ["spin"], r"gc|garbage|hot ?saves?": ["walk-hitch"], r"church": ["church-square"]}


def suggest(args):
    """The catalog entry with the most scene words of the intent, then the best cover of the resources. key=value lines on stdout."""
    cat = load_catalog()
    res = {r.strip() for r in (args.resource or "").split(",") if r.strip()}
    bad = sorted(res - set(cat["resources"]))
    if bad:
        print(f"error=unknown resource {', '.join(bad)} (one of: {', '.join(cat['resources'])})")
        return 2
    words = {b["name"]: len(re.findall(rf"\b{re.escape(b['name'])}\b", args.intent, re.I)) * 3 for b in cat["benches"]}
    for rx, names in SCENES.items():
        n = len({m.group(0).lower() for m in re.finditer(rf"\b({rx})\b", args.intent, re.I)})
        for name in names:
            words[name] = words.get(name, 0) + n
    if words.get("storm") and words.get("fog"):
        words["storm-fog"] = words["storm"] + words["fog"] + 1
    rated = sorted((b for b in cat["benches"] if words[b["name"]]),   # sorted() keeps the catalog's order on a tie
                   key=lambda b: (-words[b["name"]], -len(res & set(b["resources"])), len(b["resources"])))
    if not rated:
        print("bench=none\nalternatives=" + ", ".join(b["name"] for b in cat["benches"] if res and res <= set(b["resources"])))
        return 0
    b = rated[0]
    print(f"bench={b['name']}\nargs={b['args']}\ntests={','.join(b['resources'])}\nwhat={b['what']}")
    print("alternatives=" + ", ".join(x["name"] for x in rated[1:4]))
    if args.args:
        print(f"matches_suggestion={'yes' if tokens_cover(b['args'], args.args) else 'no'}")
    return 0


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("rank")
    r.add_argument("--q", required=True)
    r.add_argument("--machine", required=True)
    r.add_argument("--why", action="store_true")
    s = sub.add_parser("suggest")
    s.add_argument("--intent", required=True)
    s.add_argument("--resource", default="", help="comma-separated, from benches.json `resources`")
    s.add_argument("--args", default="", help="the session's own run.sh arguments: do they contain the entry's?")
    sub.add_parser("resources")
    a = ap.parse_args()
    if a.cmd == "resources":
        for k, v in load_catalog()["resources"].items():
            print(f"{k:14s} {v}")
        sys.exit(0)
    sys.exit(rank(a) if a.cmd == "rank" else suggest(a))


if __name__ == "__main__":
    main()
