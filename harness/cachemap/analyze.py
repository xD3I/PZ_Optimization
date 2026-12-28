#!/usr/bin/env python3
"""Cache-miss map of a run sampled with cachemap.cpp: which thread waits for memory, and which Java field it was reading.
  analyze.py <dir with samples.bin> --cp <classpath, first wins> [--from <epoch s> --to <epoch s>] [--top N] [--threads regex] [--json out]
"Stall" is a counter (cycles in which nothing retired because the oldest op is an unfinished load). How it divides over cache levels and fields is an
ESTIMATE: by the summed latency of the sampled loads, which counts loads that overlap in the out-of-order window twice."""
import argparse, bisect, collections, json, os, re, struct, subprocess, sys
import numpy as np

ap = argparse.ArgumentParser()
ap.add_argument("dir"); ap.add_argument("--cp", default=""); ap.add_argument("--javap", default="/games/steamapps/common/ProjectZomboid/projectzomboid/jre64/bin/javap")
ap.add_argument("--from", dest="t0", type=float); ap.add_argument("--to", dest="t1", type=float)
ap.add_argument("--top", type=int, default=30); ap.add_argument("--threads", default="."); ap.add_argument("--json")
a = ap.parse_args()
D = a.dir

log = open(f"{D}/agent.log").read()
off = int(re.search(r"realtime_minus_monotonic_ns=(\d+)", log)[1]); perAll = int(re.search(r" period=(\d+)", log)[1]) & ~15
lo = int(a.t0 * 1e9) - off if a.t0 else 0; hi = int(a.t1 * 1e9) - off if a.t1 else 2**62
print(log.strip().splitlines()[-1])

# ---- samples
dt = np.dtype([("ip", "<u8"), ("time", "<u8"), ("addr", "<u8"), ("d1", "<u8"), ("d2", "<u8"), ("d3", "<u8"), ("tid", "<u4"), ("cpu", "<u2"), ("l3", "<u2")])
raw = open(f"{D}/samples.bin", "rb").read(); s = np.frombuffer(raw[:len(raw) // 56 * 56], dt); s = s[(s["time"] >= lo) & (s["time"] < hi)]
load = (s["d3"] & 1) == 1; miss = load & ((s["d3"] >> np.uint64(7)) & np.uint64(1) == 1)
lat = ((s["d3"] >> np.uint64(32)) & np.uint64(0xffff)).astype(np.int64)
src = ((s["d2"] & np.uint64(7)) | ((s["d2"] >> np.uint64(6)) & np.uint64(3)) << np.uint64(3)).astype(int)
tlb2 = load & ((s["d3"] >> np.uint64(3)) & np.uint64(1) == 1)
LEVEL = {0: "L2", 1: "L3", 2: "L3", 5: "L3", 3: "DRAM", 8: "DRAM"}
lev = np.array([LEVEL.get(x, "other") for x in range(32)])[src]

# ---- threads: counters
name = {}; ctr = collections.defaultdict(lambda: np.zeros(6)); secs = set()
for l in open(f"{D}/counters.tsv"):
    p = l.rstrip("\n").split("\t")
    if len(p) != 9: continue
    name[int(p[1])] = p[2]
    if lo <= int(p[0]) < hi: ctr[int(p[1])] += np.array(p[3:], float); secs.add(int(p[0]) // 10**9)
span = max(1, len(secs))
def group(tid): return re.sub(r"[-# ]*\d+$", "", name.get(tid, "?")) or "?"

# ---- compiled code
buf = open(f"{D}/jit.bin", "rb").read(); i = 0; meth = {}; code = []; stubs = []
def u4():
    global i; v = struct.unpack_from("<I", buf, i)[0]; i += 4; return v
def u8():
    global i; v = struct.unpack_from("<Q", buf, i)[0]; i += 8; return v
def st():
    global i; n = u4(); v = buf[i:i + n].decode("utf8", "replace"); i += n; return v
try:
    while i < len(buf):
        k = buf[i:i + 1]; i += 1
        if k == b"M": m = u8(); meth[m] = (st()[1:-1].replace("/", "."), st(), st())
        elif k == b"S": x = u8(); n = u4(); stubs.append((x, x + n, st()))
        elif k == b"C":
            t = u8(); x = u8(); n = u4(); m = u8(); np_ = u4(); pcs = []
            for _ in range(np_):
                o = u4(); f = u4(); pcs.append((o, i)); i += 12 * f; pcs[-1] += (f,)
            code.append((x, x + n, t, m, pcs))
        else: raise ValueError(f"bad record {k} at {i}")
except struct.error: print("jit.bin ends in a cut record (the game was killed)")
PAGE = 1 << 14; index = collections.defaultdict(list)
for n, c in enumerate(code):
    for p in range(c[0] // PAGE, c[1] // PAGE + 1): index[p].append(n)
stubs.sort()
maps = []
for l in open(f"{D}/maps.txt"):
    p = l.split(None, 5)
    if len(p) == 6 and "x" in p[1] and p[5].startswith("/"): b, e = (int(v, 16) for v in p[0].split("-")); maps.append((b, e, int(p[2], 16), p[5].strip()))
symcache = {}
def native(ip):
    for b, e, o, f in maps:
        if b <= ip < e:
            if f not in symcache:
                syms = []
                for opt in (["-C"], ["-CD"]):
                    try: r = subprocess.run(["nm", "--defined-only", *opt, f], capture_output=True, text=True).stdout
                    except OSError: r = ""
                    syms += [(int(q[0], 16), q[2]) for q in (z.split(None, 2) for z in r.splitlines()) if len(q) == 3 and q[1] in "tTwWi"]
                seg = []
                r = subprocess.run(["readelf", "-lW", f], capture_output=True, text=True).stdout
                for z in re.findall(r"LOAD\s+0x(\w+)\s+0x(\w+)\s+0x\w+\s+0x(\w+)", r): seg.append(tuple(int(v, 16) for v in z))
                symcache[f] = (sorted(syms), seg)
            syms, seg = symcache[f]; fo = ip - b + o; va = next((fo - so + sv for so, sv, sz in seg if so <= fo < so + sz), fo)
            j = bisect.bisect_right(syms, (va, "\x7f")) - 1
            return os.path.basename(f), (syms[j][1][:80] if j >= 0 else "?")
    return None

def resolve(ip, t):
    """-> [(class, method, sig, bci) innermost first] or (lib, symbol)"""
    best = None
    for n in index.get(ip // PAGE, ()):
        c = code[n]
        if c[0] <= ip < c[1] and (best is None or (c[2] <= t + 2e9 and c[2] > best[2]) or best[2] > t + 2e9): best = c
    if best:
        o = ip - best[0]; j = bisect.bisect_left(best[4], (o,))       # a PcDesc covers the instructions that start in (previous, its own offset]
        if j == len(best[4]): return [(*meth[best[3]], -1)]
        _, p, f = best[4][j]
        fr = [struct.unpack_from("<Qi", buf, p + 12 * q) for q in range(f)]
        return [(*meth.get(m, ("?", "?", "?")), b) for m, b in fr] or [(*meth[best[3]], -1)]
    j = bisect.bisect_right(stubs, (ip, 2**63)) - 1
    if j >= 0 and stubs[j][0] <= ip < stubs[j][1]: return ("jvm stub", stubs[j][2])
    return native(ip) or ("?", "?")

# ---- bytecode: what was being read at (method, bci)
OPS = {}; WANT = {}                 # (class, name, sig) -> {bci: label}
def simulate(cls, sig, static, ins):
    """a linear sweep over the bytecode with a symbolic stack: good enough to name the object a load goes through"""
    args = re.findall(r"\[*(?:L[^;]+;|[BCDFIJSZ])", sig[1:sig.index(")")]); loc = {}; n = 0
    short = lambda t: re.sub(r".*[/.$]", "", t.rstrip(";")) if "L" in t else t
    if not static: loc[0] = ("this " + cls.split(".")[-1], 1); n = 1
    for q, t in enumerate(args): w = 2 if t in "JD" else 1; loc[n] = (f"arg{q} {short(t)}" + "[]" * t.count("["), w); n += w
    st_ = []; out = {}; bad = False
    pop = lambda: st_.pop() if st_ else ("?", 1)
    push = lambda d, w=1: st_.append((d, w))
    def fused(b, *xs):    # x86 folds a load into the instruction that uses it, which then carries the user's bytecode index: name the operand
        for d, _ in xs:
            if d.endswith("[i]"): out[b] = ("elements", d[:-3], None); return
            if "." in d and not d.endswith("()"): out[b] = ("field", d, None); return
    for b, op, rest in ins:
        cm = rest.split("//", 1)[1].strip() if "//" in rest else ""
        try:
            if op.startswith("getfield") or op.startswith("getstatic"):
                f = cm.split(None, 1)[1]; nm, ty = f.rsplit(":", 1); nm = nm.replace("/", "."); nm = nm if "." in nm else cls + "." + nm
                nm = ".".join(nm.split(".")[-2:]); o = pop()[0] if op == "getfield" else None
                out[b] = ("field", nm, o); push(nm + ("[]" if False else ""), 2 if ty in ("J", "D") else 1)
            elif op in ("putfield", "putstatic"): pop(); op == "putfield" and pop(); out[b] = ("store", cm.split(None, 1)[1].replace("/", "."), None)
            elif op in ("aaload", "iaload", "baload", "caload", "saload", "faload", "laload", "daload"):
                pop(); x = pop()[0]; out[b] = ("elements", x, None); push(x + "[i]", 2 if op[0] in "ld" else 1)
            elif op.endswith("astore") and op != "astore" and len(op) == 7: pop(); pop(); x = pop()[0]; out[b] = ("array store", x, None)
            elif op == "arraylength": x = pop()[0]; out[b] = ("length", x, None); push("int")
            elif op.startswith("invoke"):
                f = cm.split(None, 1)[1]; nm, ty = f.rsplit(":", 1); nm = nm.replace("/", ".").replace('"', ""); nm = nm if "." in nm else cls + "." + nm
                nm = ".".join(nm.split(".")[-2:])
                for _ in re.findall(r"\[*(?:L[^;]+;|[BCDFIJSZ])", ty[1:ty.index(")")]): pop()
                if op in ("invokevirtual", "invokeinterface", "invokespecial"): out[b] = ("class word of", pop()[0], nm + "()")
                r = ty[ty.index(")") + 1:]
                if r != "V": push(nm + "()", 2 if r in "JD" else 1)
            elif op in ("checkcast", "instanceof"): x = pop(); out[b] = ("class word of", x[0], op); push(x[0] if op == "checkcast" else "int")
            elif op in ("monitorenter", "monitorexit"): out[b] = ("lock word of", pop()[0], None)
            elif re.fullmatch(r"[ailfd]load(_\d)?", op):
                k = int(op[-1]) if "_" in op else int(rest.split()[0]); push(*loc.get(k, (f"local{k}", 2 if op[0] in "ld" else 1)))
            elif re.fullmatch(r"[ailfd]store(_\d)?", op): k = int(op[-1]) if "_" in op else int(rest.split()[0]); loc[k] = pop(); fused(b, loc[k])
            elif op == "dup": x = pop(); st_ += [x, x]
            elif op == "dup_x1": x = pop(); y = pop(); st_ += [x, y, x]
            elif op == "dup_x2": x = pop(); y = pop(); st_ += [x, y, x] if y[1] == 2 else (lambda z: [x, z, y, x])(pop())
            elif op == "dup2": x = pop(); st_ += [x, x] if x[1] == 2 else (lambda y: [y, x, y, x])(pop())
            elif op == "pop": pop()
            elif op == "pop2": pop()[1] == 2 or pop()
            elif op == "swap": x = pop(); y = pop(); st_ += [x, y]
            elif op == "new": push("new " + cm.split("/")[-1])
            elif op.endswith("newarray"): pop(); push("new array")
            elif re.match(r"(aconst|iconst|bipush|sipush|fconst|ldc$|ldc_w)", op): push("const", 2 if re.match(r"(long|double) ", cm) else 1)
            elif re.match(r"(lconst|dconst|ldc2_w)", op): push("const", 2)
            elif re.fullmatch(r"[ilfd](add|sub|mul|div|rem|and|or|xor|shl|shr|ushr)", op): x = pop(); y = pop(); fused(b, x, y); push("value", 2 if op[0] in "ld" else 1)
            elif re.fullmatch(r"[ilfd]2[ilfdbcs]", op): x = pop(); fused(b, x); push(x[0], 2 if op[2] in "ld" else 1)
            elif op in ("lcmp", "fcmpl", "fcmpg", "dcmpl", "dcmpg"): x = pop(); y = pop(); fused(b, x, y); push("int")
            elif op.startswith("if_"): x = pop(); y = pop(); fused(b, x, y)
            elif op.startswith("if") or op.endswith("switch"): fused(b, pop())
            elif op.endswith("return") or op == "athrow": st_.clear()
            elif op in ("goto", "goto_w"): out[b] = ("loop / safepoint", "", None); st_ and st_.clear()
        except (IndexError, ValueError): st_.clear()
    return out

def learn(classes):
    classes = sorted(c for c in classes if re.fullmatch(r"[\w.$]+", c) and "$$Lambda" not in c);
    for q in range(0, len(classes), 80):
        r = subprocess.run([a.javap, "-c", "-p", "-s", "-cp", a.cp or ".", *classes[q:q + 80]], capture_output=True, text=True)
        if r.stderr: print("javap:", r.stderr.strip()[:200].replace("\n", " | "), file=sys.stderr)
        r = r.stdout
        cls = mname = sig = None; static = False; ins = []
        def flush():
            if cls and mname and sig and ins: OPS[(cls, mname, sig)] = {b: o for b, o, _ in ins}; WANT[(cls, mname, sig)] = simulate(cls, sig, static, ins)
        for l in r.splitlines():
            m = re.match(r"^(?:[\w ]*?)(?:class|interface|enum|record) ([\w.$]+).*\{$", l)
            if m and not l.startswith(" "): flush(); cls = m[1]; mname = None; ins = []; continue
            if l.startswith("  ") and not l.startswith("   ") and l.rstrip().endswith((";", "}")):
                flush(); ins = []; sig = None; static = " static " in l or l.startswith("  static")
                mname = "<clinit>" if "{}" in l else (l.split("(")[0].split()[-1] if "(" in l else None)
                if mname == cls: mname = "<init>"
                continue
            m = re.match(r"^    descriptor: (\S+)", l)
            if m: sig = m[1]; continue
            m = re.match(r"^\s+(\d+): (\w+)\s*(.*)$", l)
            if m and l.startswith("     "): ins.append((int(m[1]), m[2], m[3]))
        flush()

# ---- join
sel = np.array([re.search(a.threads, name.get(t, "?")) is not None for t in s["tid"]]) if a.threads != "." else np.ones(len(s), bool)
far = miss & (src != 0)                                       # served from beyond the core's own L2
ips = {}
want = sel & (far | ((s["l3"] == 0) & sel))
for ip, t in zip(s["ip"][want].tolist(), s["time"][want].tolist()): ips.setdefault(ip, t)
res = {ip: resolve(ip, t) for ip, t in ips.items()}
farips = set(s["ip"][sel & far].tolist())
learn({r[0][0] for ip in farips for r in [res[ip]] if isinstance(r, list)})
def label(r):
    if not isinstance(r, list): return f"[native] {r[0]}: {r[1]}"
    c, m, sg, b = r[0]; x = WANT.get((c, m, sg), {}).get(b)
    if x is None and os.environ.get("CACHEMAP_DEBUG"): return f"(other op {OPS.get((c, m, sg), {}).get(b)}) in {c.split('.')[-1]}.{m}@{b}"
    if x is None: return f"({'no bytecode' if (c, m, sg) not in WANT else 'other op'}) in {c.split('.')[-1]}.{m}"
    kind, what, via = x
    return f"{what}" if kind == "field" else f"{kind} {what}" + (f" ({via})" if via else "")
def where(r): return " < ".join(f"{c.split('.')[-1]}.{m}" for c, m, _, _ in r[:3]) if isinstance(r, list) else r[1]

all_ = s["l3"] == 0
print(f"\nwindow {span} s, {len(s)} samples ({int(all_.sum())} unbiased, {int((~all_).sum())} L3-miss-only)")
print("\nthread group            cores  IPC  load-stall%  | latency share of L1 misses: L2  L3  DRAM | beyond-L2 stall, % of cycles (low..high est.)  L2-miss/1k ins  DRAM/1k ins  n")
groups = collections.defaultdict(list)
for t in ctr: groups[group(t)].append(t)
rows = []; summary = {}
for g, ts in groups.items():
    c = sum(ctr[t] for t in ts); cores = c[0] / span
    q = np.isin(s["tid"], ts) & all_ & miss; tot = lat[q].sum() or 1; sh = [lat[q & (lev == L)].sum() / tot for L in ("L2", "L3", "DRAM")]
    hits = 4 * int((np.isin(s["tid"], ts) & all_ & load & ~miss).sum()); low = lat[q & far].sum() / (tot + hits)   # L1 hits charged 4 cycles each: the pessimistic divisor
    rows.append((c[0], g, cores, c[1] / max(1, c[0]), c[2] / max(1, c[0]), sh, c, int(q.sum()), low))
total = sum(r[0] for r in rows) or 1
for cyc, g, cores, ipc, stall, sh, c, n, low in sorted(rows, reverse=True)[:18]:
    print(f"{g[:22]:22} {cores / 5e9:6.2f} {ipc:5.2f} {100 * stall:9.1f}     | {100 * sh[0]:24.0f} {100 * sh[1]:4.0f} {100 * sh[2]:4.0f}  | {100 * stall * low:14.0f} .. {100 * stall * (sh[1] + sh[2]):.0f}  {1000 * c[4] / max(1, c[1]) + 1000 * c[5] / max(1, c[1]):8.2f} {1000 * c[5] / max(1, c[1]):12.2f} {n:7d}")
    summary[g] = dict(cycles=cyc, ipc=ipc, load_stall=stall, beyond_l2=[stall * low, stall * (sh[1] + sh[2])], cores=cores / 5e9, dram_per_1k=1000 * c[5] / max(1, c[1]), latency_share=dict(L2=sh[0], L3=sh[1], DRAM=sh[2]), samples=n)

def table(title, mask, key, n):
    q = np.nonzero(mask)[0]; W = collections.Counter(); N = collections.Counter(); DR = collections.Counter(); ex = {}
    for k in q.tolist():
        r = res.get(int(s["ip"][k])); lb = key(r, k); W[lb] += int(lat[k]); N[lb] += 1; DR[lb] += lev[k] == "DRAM"; ex.setdefault(lb, collections.Counter())[where(r)] += 1
    tot = sum(W.values()) or 1; print(f"\n{title}: {len(q)} samples"); acc = 0
    for lb, w in W.most_common(n): acc += w; print(f" {100 * w / tot:5.1f}% {100 * acc / tot:4.0f}%  n={N[lb]:<6d} DRAM {100 * DR[lb] / N[lb]:3.0f}%  mean {w // N[lb]:4d} cyc  {lb[:88]:88}  {ex[lb].most_common(1)[0][0][:110]}")
    return [(lb, w / tot, N[lb], DR[lb] / N[lb]) for lb, w in W.most_common(200)]
KIND = [("draw list / sprites", r"TextureDraw|SpriteRender|DrawRecorder|TileRecord|VBORender|IndieGL|RingBuffer|ModelSlotRenderData|ShaderParameter|RenderScratch|TranslucentOrder|AnimatedModel|CharDraw|ShadowPrep"),
        ("animation / bones", r"Animation(Player|Track|MultiTrack|Clip)|AnimatorsBone|BoneTransform|Keyframe|AnimLayer|LiveAnimNode|AnimNode|AdvancedAnimator|AnimState|SkinningData|AnimBatch|AnimParallel|Matrix4f|Quaternion|Transition"),
        ("zombies / characters", r"IsoZombie|IsoGameCharacter|IsoPlayer|IsoMovingObject|IsoLivingCharacter|ECS|ActionContext|ActionState|ActionTransition|ActionEval|CharacterVariable|AnimationVariable|AnimEvent|ZombieGroup|StateMachine|\w+State$|Separate|UpdateBatch|PostupdateBatch|MovingObject|PlayerLos|Zombie|HumanVisual|Outfit|BodyModel|ModelManager|ItemVisual|EdgeFast|SnapshotMap|Ragdoll|Animal"),
        ("squares / chunks / objects", r"IsoGridSquare|IsoChunk|IsoObject|IsoSprite|PropertyContainer|TileProperty|FBORender|Cutaway|Lighting|IsoCell|IsoWorld|IsoRoom|IsoBuilding|Occlusion|VisibilityPolygon|IsoTree|IsoDoor|IsoWindow|SquareCache|ObjectRenderInfo|IsoGrid|WorldSound"),
        ("sound", r"Emitter|FMOD|fmod|Sound"), ("Lua / UI", r"kahlua|Kahlua|Lua|UIElement|UIManager")]
def kind(r, k):
    if not isinstance(r, list): return f"native {r[0]}"
    for c, *_ in r:
        n = c.split(".")[-1]
        for t, rx in KIND:
            if re.search(rx, n): return t
    return "other Java"
fields = {}
order = [g for *_, in [(r[1],) for r in sorted(rows, reverse=True)] for g in _]
for g in order[:5]:
    if not re.search(a.threads, g): continue
    q = np.isin(s["tid"], groups[g])
    fields[g + " kinds"] = table(f"== {g}: beyond-L2 loads by kind of data (unbiased mode)", q & all_ & far, kind, 12)
    fields[g + " kinds L3-miss"] = table(f"== {g}: L3 misses by kind of data (L3-miss-only mode)", q & ~all_ & far, kind, 12)
    fields[g] = table(f"== {g}: loads served from beyond L2, by what they read (latency-weighted, unbiased mode)", q & all_ & far, lambda r, k: label(r), a.top)
    fields[g + " L3-miss"] = table(f"== {g}: loads that missed the 96 MB L3 too (L3-miss-only mode)", q & ~all_ & far, lambda r, k: label(r), a.top // 2)
    fields[g + " by method"] = table(f"== {g}: the same beyond-L2 loads by compiled method", q & all_ & far, lambda r, k: (f"{r[-1][0].split('.')[-1]}.{r[-1][1]}" if isinstance(r, list) else label(r)), a.top // 2)
if a.json: json.dump(dict(span=span, threads=summary, fields=fields), open(a.json, "w"), indent=1)
