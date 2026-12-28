#!/usr/bin/env python3
"""queue.sh list: one line per job, from the job folders under <queue dir>/jobs (one process: the shell loop took 30 s for 3,800 of them)."""
import os
import re
import sys

Q = sys.argv[1]
JOBS = os.path.join(Q, "jobs")


def read(*p):
    try:
        with open(os.path.join(*p), errors="replace") as f:
            return f.read()
    except OSError:
        return None


def first(*p, default=""):
    t = read(*p)
    return default if t is None else t.rstrip("\n")


def main():
    fmt = "%-5s %-9s %-8s %-9s %-7s %-30s %-12s %s"
    out = [fmt % ("id", "status", "machine", "kind", "est", "label", "submitted", "note")]
    for name in sorted(os.listdir(JOBS)):
        d = os.path.join(JOBS, name)
        text = read(d, "job")
        if text is None:
            continue
        f = {}
        for line in text.splitlines():
            k, eq, v = line.partition("=")
            if eq:
                f.setdefault(k, v)
        st, note = first(d, "status", default="unknown"), ""
        blocked = first(d, "blocked", default=None) if st in ("running", "pending") else None
        if st == "running":
            over = first(d, "overran", default=None)
            note = f"since {first(d, 'started')[11:16]}, pid {first(d, 'pid', default='-')}" + (f", OVERRUN {over} s" if over is not None else "")
        elif st == "pending":
            sid = f.get("session", "")
            note = f"{first(Q, 'sessions', sid, 'name', default=sid[:8])}: {f.get('intent', '')[:60]}"
        elif st in ("done", "failed"):
            v = re.search(r"^verdict=([a-z_]*)", read(d, "result.txt") or "", re.M)
            note = f"exit {first(d, 'exit', default='?')}, {first(d, 'took', default='?')} s" + (f", {v[1]}" if v else "")
        if blocked is not None:
            note = f"blocked: {blocked}"
        out.append("%-5s %-9s %-8s %-9s %-6s %-30s %-12s %s" % (name.split("-")[0], st, f.get("machine", ""), f.get("kind", ""),
                   f"~{f.get('size') or '?'}s", f.get("label", "")[:30], f.get("submitted", "")[5:16], note))
    print("\n".join(out))


if __name__ == "__main__":
    try:
        main()
    except BrokenPipeError:
        os._exit(0)
