"""zoommotion.py <run dir> <out.png> [cx,cy of the screen's centre in the capture] : a hair_rig_zoom run, frame by frame. Each frame is laid over the one before it (scaled about the
screen's centre by the zoom), and what still differs round the head is measured: the frame where the hair changes from strips to the game's mesh shows as a step beside the
frames of plain zooming. Per move: the largest step and where it falls, the steps of the other frames, the hair's light before and after, and a strip of the frames round the largest step."""
import os, re, sys
import numpy as np
from PIL import Image, ImageDraw
run, out = sys.argv[1], sys.argv[2]
cx, cy = (float(v) for v in sys.argv[3].split(",")) if len(sys.argv) > 3 else (770.0, 600.0)
d = os.path.join(run, "capture"); L = open(d + "/index.txt").read().split("\n"); head = dict(kv.split("=") for kv in L[0].split()); w, h = int(head["w"]), int(head["h"])
raw = np.memmap(d + "/frames.rgba", np.uint8, "r"); n = raw.size // (w * h * 4); raw = raw[:n * w * h * 4].reshape(n, h, w, 4); ms = np.array([int(l.split()[0]) for l in L[1:n + 1]])
text = open(os.path.join(run, "console.txt"), errors="replace").read()
PX = 2.0  # the common scale the frames are brought to: pixels a pixel of zoom 1


def view(i, z):
    """the head's surroundings of frame i at zoom z, brought to one scale (80 x 80 pixels of zoom 1 above the screen's centre)"""
    s = 1 / z; x0, y0, x1, y1 = cx - 40 * s, cy - 78 * s, cx + 40 * s, cy + 2 * s
    im = Image.fromarray(np.asarray(raw[i, ::-1, :, :3]))
    return np.asarray(im.transform((int(80 * PX), int(80 * PX)), Image.EXTENT, (x0, y0, x1, y1), Image.BILINEAR)).astype(np.float32)


rows = []
for look, face, to, body in re.findall(r"harness: hair: zoom look=(\S+) face=(\S+) to=(\S+) (.*)", text):
    t = np.array([(int(a), float(b)) for a, b in (q.split("=") for q in body.split())]); ids = np.flatnonzero((ms >= t[0, 0]) & (ms <= t[-1, 0] + 20))
    if len(ids) < 5:
        print(look, to, "no frames"); continue
    z = np.interp(ms[ids], t[:, 0], t[:, 1]); V = []; Z = []
    # the picture is a frame or two behind the game thread's zoom: the zoom that lays a frame best over the last one, background included
    for k, i in enumerate(ids):
        if k == 0:
            V.append(view(i, t[0, 1])); Z.append(t[0, 1]); continue
        lo = np.unique(np.r_[Z[-1], t[(t[:, 0] >= ms[i] - 45) & (t[:, 0] <= ms[i] + 5), 1]]); c = [view(i, q) for q in lo]; e = [np.abs(v - V[-1]).mean() for v in c]; b = int(np.argmin(e)); V.append(c[b]); Z.append(lo[b])
    Z = np.array(Z); D = np.array([0] + [np.abs(V[k] - V[k - 1]).mean() for k in range(1, len(V))]); mv = np.flatnonzero(np.abs(np.diff(Z, prepend=Z[0])) > 1e-4)
    # the head alone: how far each frame is from the one before (mean of 255, and the share of the head that changes by more than 40), its light, and one-frame blinks (away and back)
    H = [v[34:98, 50:112] @ [0.299, 0.587, 0.114] for v in V]; sh = np.array([0] + [np.abs(H[k] - H[k - 1]).mean() for k in range(1, len(H))]); bg = np.array([0] + [100 * (np.abs(H[k] - H[k - 1]) > 40).mean() for k in range(1, len(H))])
    bl = [100 * ((np.abs(H[k] - H[k - 1]) > 40) & (np.abs(H[k] - H[k + 1]) > 40) & (np.abs(H[k + 1] - H[k - 1]) < 20)).mean() for k in range(1, len(H) - 1)]; li = np.array([x.mean() for x in H])
    c4, c6 = (int(np.argmax((Z > q) if to == "0.75" else (Z <= q))) for q in (0.4, 0.6)); near = lambda c: slice(max(1, c - 1), c + 3); rest = np.array([j for j in mv if not c4 - 1 <= j < c4 + 3 and not c6 - 1 <= j < c6 + 3 and j > 0])
    k = int(np.argmax(D)); o = np.delete(D[mv], np.flatnonzero(mv == k)) if len(mv) else np.array([0.0]); lum = [v @ [0.299, 0.587, 0.114] for v in V]
    cross = {q: int(np.argmax((Z > q / 100) if to == "0.75" else (Z <= q / 100))) for q in (40, 60)}
    print("%-20s %s to %s: %d frames, %d moving; largest step %.2f at frame %d (zoom %.3f), other moving frames median %.2f p95 %.2f max %.2f; at the crossing of 0.4: %.2f, of 0.6: %.2f"
          % (look, face, to, len(ids), len(mv), D[k], k, Z[k], np.median(o), np.percentile(o, 95), o.max(), D[cross[40]:cross[40] + 3].max(), D[cross[60]:cross[60] + 3].max()))
    print("   head: change a frame, plain zooming median %.1f max %.1f; at 0.4: %.1f, at 0.6: %.1f; share of the head that changes %% max %.1f; at 0.4: %.1f, at 0.6: %.1f; light at 0.4 %+.1f %%, at 0.6 %+.1f %%, largest elsewhere %.1f %%; blinks %% of the head, worst frame %.2f"
          % (np.median(sh[rest]), sh[rest].max(), sh[near(c4)].max(), sh[near(c6)].max(), bg[rest].max(), bg[near(c4)].max(), bg[near(c6)].max(), *(100 * (li[c + 2] / li[max(0, c - 2)] - 1) for c in (c4, c6)), 100 * max(abs(li[j] / li[j - 1] - 1) for j in rest), max(bl)))
    q = cross[60] if any(b in look for b in ("Bob", "Bun", "Metal", "Full", "f:Long:", ":Long")) and "Long2" not in look else cross[40]
    rows.append(("%s %s to %s" % (look, face, to), [(V[j], Z[j], j) for j in range(max(0, q - 3), min(len(V), q + 5))]))
W = int(80 * PX); s = Image.new("RGB", (W * 8, (W + 14) * len(rows))); g = ImageDraw.Draw(s)
for r, (name, f) in enumerate(rows):
    for c, (v, z, j) in enumerate(f):
        s.paste(Image.fromarray(v.clip(0, 255).astype(np.uint8)), (c * W, r * (W + 14) + 14)); g.text((c * W + 3, r * (W + 14) + 1), "%s%d: %.3f" % (name + "  " if c == 0 else "", j, z), fill=(255, 255, 0))
s.save(out); print(out, s.size)
