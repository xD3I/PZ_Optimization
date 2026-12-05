import sys
run = sys.argv[1]; skip = float(sys.argv[2]) if len(sys.argv) > 2 else 0
names = sys.argv[3].split(',') if len(sys.argv) > 3 else ["q0", "q1", "q2", "q3"]
rows = []
for line in open(run + '/pzopt-ladder.out'):
    if line.startswith('#') or not line.strip(): continue
    try: rows.append([float(x) for x in line.split()])
    except ValueError: pass
t0 = rows[0][0]; rows = [r for r in rows if r[0] - t0 >= skip * 1000]
n = len(rows[0])
def col(a, b): return [sum(r[n + a + i] for r in rows) for i in range(b - a)]
o = 10 if n >= 1084 else 0
GRP = col(-10, 0) if o else [0] * 10
SEP = col(-10 - o, -o if o else 0) if o else col(-10, 0); STS_T = [x / 1e6 for x in col(-170 - o, -10 - o)]; STS_D = [x / 1000 for x in col(-330 - o, -170 - o)]
CUT = col(-350 - o, -330 - o); ST_T = [x / 1e6 for x in col(-510 - o, -350 - o)]; ST_D = [x / 1000 for x in col(-670 - o, -510 - o)]
SN = ["idle", "walk", "path", "lunge", "attack", "turn", "thump", "other"]; TI = ["1/16", "1/8", "1/4", "1/2", "full"]
for label, D, T in (("ALL windows", ST_D, ST_T), ("STEADY windows", STS_D, STS_T)):
    print("==", label)
    for q in range(4):
        tot_all = sum(T[q * 40 + i] for i in range(40))
        if tot_all < 1: continue
        print(" %s [%.0f zombie-s]" % (names[q], tot_all))
        for v in range(5):
            tot = sum(T[q * 40 + j * 5 + v] for j in range(8))
            if tot < 10: continue
            dd = sum(D[q * 40 + j * 5 + v] for j in range(8))
            cells = []
            for j in range(8):
                tt = T[q * 40 + j * 5 + v]
                if tt > 0.5: cells.append("%s %.3f/%2.0f%%" % (SN[j], D[q * 40 + j * 5 + v] / tt, 100 * tt / tot))
            print("   %-5s %6.0f zs  all %.3f | %s" % (TI[v], tot, dd / tot, "  ".join(cells)))
print("== separation pushes by tier of the pushing zombie (whole window): pushes, push tiles")
for v in range(5):
    if SEP[v]: print("  %s: %d pushes, %.1f tiles, %.4f tiles/push" % (TI[v], SEP[v], SEP[5 + v] / 1000, SEP[5 + v] / 1000 / SEP[v]))
for v in range(5):
    if GRP[v]: print("  group gate %s: %d passes, %d of them catch-ups" % (TI[v], GRP[v], GRP[5 + v]))
for v in range(5):
    if CUT[10 + v]: print("  path %s: %d/%d steps cut, lost %.2f %% of %.1f tiles" % (TI[v], CUT[v], CUT[10 + v], 100 * CUT[5 + v] / max(1, CUT[15 + v]), CUT[15 + v] / 1000))
