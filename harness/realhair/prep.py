"""A vanilla hair / beard .x + the vanilla head -> the chroma-keyed bust mesh-2-hair wants (JSON for groom.ts).

The hair is tessellated as curved PN triangles (round silhouette out of the ~130 vanilla triangles), its texture repainted
at 1024 px with line integral convolution along the vanilla texture's own streaks (real strand direction for the tracer),
the head is flat chroma green. Everything is turned so the face looks along +Z in a right-handed space."""
import base64, json, os, sys
import numpy as np
from PIL import Image
from scipy import ndimage as nd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import xfile
G = "/games/steamapps/common/ProjectZomboid/projectzomboid/media/"
S = G + "models_X/Skinned/"


def weld(p, tol=2e-4):
    k = np.round(p / tol).astype(np.int64)
    _, inv = np.unique(k, axis=0, return_inverse=True)
    return inv.ravel()


def smooth_normals(p, n, w, crease=60):
    """average the normals of vertices at one place, unless they fold more than `crease` degrees apart"""
    out = n.copy()
    order = np.argsort(w)
    ws = w[order]
    for grp in np.split(order, np.flatnonzero(np.diff(ws)) + 1):
        if len(grp) > 1:
            m = n[grp]
            for i, g in enumerate(grp):
                ok = m @ n[g] > np.cos(np.radians(crease))
                out[g] = m[ok].sum(0)
    return out / np.maximum(np.linalg.norm(out, axis=1, keepdims=True), 1e-9)


def pn_tess(p, n, attrs, tris, lv, curve=1.0):
    """curved PN triangles, lv segments an edge. attrs are interpolated linearly. Returns p, n, attrs, tris"""
    bc = [(i / lv, j / lv, (lv - i - j) / lv) for i in range(lv + 1) for j in range(lv + 1 - i)]
    idx = {}
    for q, (i, j) in enumerate([(i, j) for i in range(lv + 1) for j in range(lv + 1 - i)]):
        idx[(i, j)] = q
    lt = []
    for i in range(lv):
        for j in range(lv - i):
            lt.append((idx[(i, j)], idx[(i + 1, j)], idx[(i, j + 1)]))
            if i + j < lv - 1:
                lt.append((idx[(i + 1, j)], idx[(i + 1, j + 1)], idx[(i, j + 1)]))
    bc = np.array(bc); lt = np.array(lt)
    P1, P2, P3 = (p[tris[:, k]] for k in range(3))
    N1, N2, N3 = (n[tris[:, k]] for k in range(3))
    def e(Pa, Pb, Na):
        return (2 * Pa + Pb - ((Pb - Pa) * Na).sum(1, keepdims=True) * Na) / 3 * curve + (1 - curve) * (2 * Pa + Pb) / 3
    b210, b120 = e(P1, P2, N1), e(P2, P1, N2)
    b021, b012 = e(P2, P3, N2), e(P3, P2, N3)
    b102, b201 = e(P3, P1, N3), e(P1, P3, N1)
    E = (b210 + b120 + b021 + b012 + b102 + b201) / 6; V = (P1 + P2 + P3) / 3; b111 = E + (E - V) / 2
    out_p, out_n = [], []
    A = [a[tris] for a in attrs]
    out_a = [[] for _ in attrs]
    for u, v, w in bc:  # P1*u + P2*v + P3*w
        q = P1 * u ** 3 + P2 * v ** 3 + P3 * w ** 3 + 3 * (b210 * u * u * v + b120 * u * v * v + b201 * u * u * w + b102 * u * w * w + b021 * v * v * w + b012 * v * w * w) + 6 * b111 * u * v * w
        out_p.append(q); out_n.append(N1 * u + N2 * v + N3 * w)
        for o, a in zip(out_a, A):
            o.append(a[:, 0] * u + a[:, 1] * v + a[:, 2] * w)
    m = len(tris)
    stack = lambda L: np.stack(L, 1).reshape(m * len(bc), -1)
    nn = stack(out_n)
    T = (lt[None] + (np.arange(m) * len(bc))[:, None, None]).reshape(-1, 3)
    return stack(out_p), nn / np.maximum(np.linalg.norm(nn, axis=1, keepdims=True), 1e-9), [stack(o) for o in out_a], T


def lic(img, size=1024, length=24, seed=1, sharp=0.55):
    """strands along the texture's own streaks: noise smeared along the structure tensor's minor axis, times the colour"""
    g = np.asarray(img.convert("L").resize((size, size), Image.BICUBIC)).astype(float) / 255
    gs = nd.gaussian_filter(g, size / 256, mode="wrap")
    gx, gy = nd.sobel(gs, 1, mode="wrap"), nd.sobel(gs, 0, mode="wrap")
    s = size / 60
    jxx, jyy, jxy = (nd.gaussian_filter(a, s, mode="wrap") for a in (gx * gx, gy * gy, gx * gy))
    th = 0.5 * np.arctan2(2 * jxy, jxx - jyy) + np.pi / 2  # along the streaks
    vx, vy = np.cos(th), np.sin(th)
    rng = np.random.default_rng(seed)
    noise = nd.gaussian_filter(rng.random((size, size)), 0.9, mode="wrap")
    noise = (noise - noise.mean()) / noise.std()
    acc = noise.copy()
    yy, xx = np.mgrid[0:size, 0:size].astype(float)
    for sgn in (1, -1):
        px, py = xx.copy(), yy.copy(); lx, ly = sgn * vx, sgn * vy
        for _ in range(length):
            px += lx; py += ly
            ix, iy = px.astype(int) % size, py.astype(int) % size
            nx, ny = vx[iy, ix], vy[iy, ix]
            f = np.where(nx * lx + ny * ly < 0, -1, 1); lx, ly = nx * f, ny * f
            acc += nd.map_coordinates(noise, [py, px], order=1, mode="wrap")
    acc = (acc - acc.mean()) / acc.std()
    return np.clip(gs * (1 + sharp * 0.4 * acc), 0, 1), (vx, vy)


def b64(a, t):
    return base64.b64encode(np.asarray(a, t).tobytes()).decode()


TEX = {"braid": "F_Hair_Braids.png", "curlylong": "F_HairCurly_Long.png", "curlyshort": "F_HairCurly_Short.png", "white": "F_Hair_White.png"}


def bust(gender, body=None):
    """the vanilla head, neck and shoulders of the gender (raw file space)"""
    b = body or xfile.read(S + ("FemaleBody.x" if gender == "f" else "MaleBody.x"))
    w = b["weights"]; names = b["bones"]
    top = sum(w[:, names.index(k)] for k in ("Bip01_Head", "Bip01_Neck", "Bip01_Spine1", "Bip01_L_Clavicle", "Bip01_R_Clavicle") if k in names)
    keep = (top[b["tris"]].min(1) > 0.4) & (b["positions"][b["tris"]][:, :, 1].min(1) > 0.62)
    return b, b["tris"][keep]


def flip(p):
    return p * np.array([-1.0, 1.0, -1.0])


def orient(p, n, t):
    f = np.cross(p[t[:, 1]] - p[t[:, 0]], p[t[:, 2]] - p[t[:, 0]])
    bad = (f * n[t].sum(1)).sum(1) < 0
    t = t.copy(); t[bad] = t[bad][:, ::-1]
    return t


def build(model, gender, texture, lv=5, headlv=3, cut=0.74):
    m = xfile.read(model)
    w = weld(m["positions"])
    n = smooth_normals(m["positions"], m["normals"], w)
    p, nn, (uv, wt), t = pn_tess(m["positions"], n, [m["uvs"], m["weights"]], m["tris"], lv)
    tex, _ = lic(Image.open(G + "textures/" + TEX[texture]))
    rgb = np.stack([tex * 0.62, tex * 0.42, tex * 0.27], -1) * 0.9 + 0.03  # chestnut: far from the key's green
    b, bt = bust(gender)
    low = min(cut, p[:, 1].min() + 0.01)
    bt = bt[b["positions"][bt][:, :, 1].min(1) > low]
    bn = smooth_normals(b["positions"], b["normals"], weld(b["positions"]))
    hp, hn, _, ht = pn_tess(b["positions"], bn, [b["uvs"]], bt, headlv)
    return dict(hair=dict(p=flip(p), n=flip(nn), uv=uv, t=orient(flip(p), flip(nn), t), w=wt, bones=m["bones"], tex=np.clip(rgb * 255, 0, 255).astype("u1")),
                head=dict(p=flip(hp), n=flip(hn), t=orient(flip(hp), flip(hn), ht)), model=m)


def dump(d, path):
    h, hd = d["hair"], d["head"]
    im = h["tex"]
    rgba = np.dstack([im, np.full(im.shape[:2], 255, "u1")])
    json.dump(dict(meshes=[
        dict(name="hair", p=b64(h["p"], "f4"), n=b64(h["n"], "f4"), uv=b64(h["uv"] % 1.0 if False else h["uv"], "f4"), t=b64(h["t"], "u4"), tex=dict(w=im.shape[1], h=im.shape[0], data=b64(rgba, "u1"))),
        dict(name="skin", p=b64(hd["p"], "f4"), n=b64(hd["n"], "f4"), uv=b64(np.zeros((len(hd["p"]), 2)), "f4"), t=b64(hd["t"], "u4"), color=[0.0, 1.0, 0.0])]), open(path, "w"))


if __name__ == "__main__":
    model, gender, texture, out = sys.argv[1:5]
    d = build(S + model + ".x", gender, texture)
    dump(d, out)
    Image.fromarray(d["hair"]["tex"]).save(out.replace(".json", "-tex.png"))
    print("hair", len(d["hair"]["p"]), len(d["hair"]["t"]), "head", len(d["head"]["t"]))
