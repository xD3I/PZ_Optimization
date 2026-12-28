#!/usr/bin/env python3
"""Make a copy of the bench save whose character has N times the health, for runs through a horde in which the zombies must behave as in a real game.
  harness/tough-save.py [--times 10] [--from Sandbox/pzopt-bench-template] [--to Sandbox/pzopt-bench-tough] [--check]
then run.sh ... --source-save Sandbox/pzopt-bench-tough
Two things change, both in the copy only: the health of the 17 body parts (players.db) and the sandbox setting ZombieLore.ZombiesDragDown = false (map_sand.bin): three zombies
attacking at once kill a character outright, whatever the health. Zombie speed, sight, hearing, targeting and attacks are the save's own. The game caps a part at 100 on the first damage;
the BodyPart override keeps the saved value as the cap instead (a character saved at 100 or less behaves as stock)."""
import argparse, os, shutil, sqlite3, struct, sys
ap = argparse.ArgumentParser(); ap.add_argument("--times", type=float, default=10); ap.add_argument("--from", dest="src", default="Sandbox/pzopt-bench-template")
ap.add_argument("--to", default="Sandbox/pzopt-bench-tough"); ap.add_argument("--check", action="store_true"); a = ap.parse_args()
S = os.path.expanduser(os.environ.get("ZOMBOID", "~/Zomboid")) + "/Saves/"
WEIGHT = [.1, .1, .2, .2, .3, .3, .35, .4, .6, .7, .4, .3, .3, .2, .2, .2, .2]      # BodyPartType's damageModifier, Hand_L .. Foot_R: total health = 100 - sum((100 - part) * weight)

def parts(b, i):
    """offsets of the 17 health floats when a BodyDamage record starts at i, or None (BodyDamage.load, world version 227 and later)"""
    out = []
    def flag():
        nonlocal i
        if b[i] > 1: raise ValueError
        i += 1; return b[i - 1]
    def f(lo=-1e6, hi=1e6):
        nonlocal i
        v = struct.unpack_from(">f", b, i)[0]
        if not lo <= v <= hi: raise ValueError                     # also NaN
        i += 4
    def s():
        nonlocal i
        n = struct.unpack_from(">H", b, i)[0]
        if n > 64: raise ValueError
        i += 2 + n
    try:
        for _ in range(17):
            fl = [flag() for _ in range(8)]; out.append(i); f(0, 1e5)
            if fl[3]: f()
            if flag(): f()
            for _ in range(7): f()
            flag(); flag(); flag(); f(); flag(); flag(); f()
            if flag(): f()
            flag(); f(); flag(); f(); s(); s()
            for _ in range(6): f()
        return out
    except (ValueError, IndexError, struct.error): return None

def total(h): return 100 - sum((100 - x) * w for x, w in zip(h, WEIGHT))
def find(b):
    hits = [p for p in (parts(b, i) for i in range(len(b) - 17 * 80)) if p and all(struct.unpack_from(">f", b, q)[0] >= 1 for q in p)]
    if len(hits) != 1: sys.exit(f"found {len(hits)} body records in the character, expected 1: not touched")
    return hits[0]
def character(db):
    r = db.execute("select id, name, data, isDead from localPlayers").fetchall()
    if len(r) != 1 or r[0][3]: sys.exit("expected one living character in the save")
    return r[0]
def sandbox(path, new=None):
    b = open(path, "rb").read(); k = b"\x00\x1aZombieLore.ZombiesDragDown"; i = b.index(k) + len(k); n = struct.unpack_from(">H", b, i)[0]; v = b[i + 2:i + 2 + n].decode()
    if new and v != new: open(path, "wb").write(b[:i] + struct.pack(">H", len(new)) + new.encode() + b[i + 2 + n:])
    return v

dst = S + a.to
if not a.check:
    if os.path.exists(dst): sys.exit(f"{dst} exists: remove it first, or --check it")
    if "pzopt-" not in a.src or "pzopt-" not in a.to: sys.exit("only copies of the harness' own saves (pzopt-*)")
    shutil.copytree(S + a.src, dst); db = sqlite3.connect(dst + "/players.db"); pid, name, data, _ = character(db); b = bytearray(data); p = find(b)
    h = 100 + (a.times - 1) * 100 / sum(WEIGHT)                    # the same for every part, so that the total is times * 100
    for q in p: struct.pack_into(">f", b, q, h)
    db.execute("update localPlayers set data = ? where id = ?", (bytes(b), pid)); db.commit(); db.close(); sandbox(dst + "/map_sand.bin", "false")
db = sqlite3.connect(f"file:{dst}/players.db?mode=ro", uri=True); _, name, data, _ = character(db); h = [struct.unpack_from(">f", data, q)[0] for q in find(data)]
print(f"{a.to}: {name}, total health {total(h):.0f} (parts {min(h):.0f}..{max(h):.0f}), ZombiesDragDown={sandbox(dst + '/map_sand.bin')}")
