"""pack.py <groom dir> <strands.png> <out dir> : hair.bin (every style's card models, both levels of detail) and strands.bin (the
strand texture with its mip chain) for pzopt.RealHair. Little endian.
hair.bin (a style's place in it is also its lock map's number in strands.bin): 'PZHR' int version, int styles; a style: UTF-8 name (u16 length; the game's model name, lower case), u32 CRC-32 of the vanilla
model file it was made from, u32 offset, u32 packed size, u32 size, u8 free (0).
A packed style (zlib): u8 bones (u8 length + name), u8 levels, a level:
u32 vertices, u32 indices; vertices of 20 bytes: i16 xyz (1/20000), i8 normal xyz, u8 bone a, u16 u, u16 v, u8 whole (u << 4 | v), u8 bone b, u8 bone c,
u8 weight b, u8 weight c, u8 0; u16 indices."""
import os, struct, sys, zlib
from concurrent.futures import ProcessPoolExecutor
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from PIL import Image
import build_all, lockmap, styles

WORK = None


def one(a):
    s, work = a
    lods = [build_all.cached(s, work, l) for l in (0, 1)]
    bones = lods[0]["bones"]; used = sorted({b for r in lods for b in np.flatnonzero(r["w"].max(0) > 1e-3)}); mp = {b: i for i, b in enumerate(used)}
    raw = [struct.pack("<B", len(used))] + [struct.pack("<B", len(bones[b])) + bones[b].encode() for b in used] + [struct.pack("<B", len(lods))]
    for r in lods:
        n = len(r["p"]); assert n < 65536, (s, n)
        w = r["w"] / np.maximum(r["w"].sum(1, keepdims=True), 1e-9); o = np.argsort(-w, 1)[:, :3]
        if o.shape[1] < 3:
            o = np.concatenate([o, np.repeat(o[:, :1], 3 - o.shape[1], 1)], 1)
        ww = np.take_along_axis(w, o, 1); ww[:, w.shape[1]:] = 0; ww /= ww.sum(1, keepdims=True)
        b = np.array([[mp.get(x, 0) for x in q] for q in o], np.uint8)
        v = np.zeros(n, np.dtype([("p", "<i2", 3), ("n", "i1", 3), ("a", "u1"), ("uv", "<u2", 2), ("w", "u1"), ("b", "u1", 2), ("bw", "u1", 2), ("z", "u1")])); assert v.itemsize == 20 - 0, v.itemsize
        v["p"] = np.round(r["p"] * 20000); nn = r["n"] / np.maximum(np.linalg.norm(r["n"], axis=1, keepdims=True), 1e-9); v["n"] = np.round(nn * 127)
        v["a"] = b[:, 0]; whole = np.floor(r["uv"]); v["uv"] = np.round((r["uv"] - whole) * 65535); v["w"] = (whole[:, 0].astype(int) << 4) | whole[:, 1].astype(int)
        v["b"] = b[:, 1:]; v["bw"] = np.round(ww[:, 1:] * 255)
        t = r["t"].astype("<u2"); raw += [struct.pack("<II", n, t.size), v.tobytes(), t.tobytes()]
    raw = b"".join(raw); f = styles.S + s[1] + ".x"
    return ("skinned/" + s[1]).lower(), zlib.crc32(open(f, "rb").read()), zlib.compress(raw, 9), len(raw), [(len(r["p"]), len(r["t"])) for r in lods]


def strands(png, out, locks):
    lv = levels(png, locks)
    raw = struct.pack("<III", lv[0].shape[1], lv[0].shape[0], len(lv)) + b"".join((q * 255 + 0.5).astype(np.uint8).tobytes() for q in lv)
    open(out, "wb").write(zlib.compress(raw, 9))


def levels(png, locks):
    """the picture's levels, (h, w, grey + alpha): the strands above, the styles' lock maps below"""
    im = np.asarray(Image.open(png)).astype(np.float32) / 255
    g, a = im[..., 0], im[..., 3]; lv = []; col = [float((a[:, c * 128:(c + 1) * 128] > 0.34).mean()) for c in range(8)]
    pm = g * a; al = a
    while True:
        A = al.copy(); W = A.shape[1]
        if len(lv) and W >= 8:  # a column of strands covers as much of itself in every level as in the full picture
            for c in range(8):
                q = A[:, c * W // 8:(c + 1) * W // 8]; lo, hi = 0.2, 6.0
                for _ in range(20):
                    m = (lo + hi) / 2; lo, hi = (m, hi) if (np.clip(q * m, 0, 1) > 0.34).mean() < col[c] else (lo, m)
                q *= (lo + hi) / 2
        G = np.where(al > 0.004, pm / np.maximum(al, 0.004), 0); mean = pm.sum() / al.sum(); G = np.where(al > 0.004, G, mean)
        lv.append(np.stack([np.clip(G, 0, 1), np.clip(A, 0, 1)], -1))
        if W == 1:
            break
        f = lambda q: (q[::2, ::2] + q[1::2, ::2] + q[::2, 1::2] + q[1::2, 1::2]) / 4
        pm, al = f(pm), f(al)
    for i, q in enumerate(lv):
        lv[i] = np.concatenate([q, np.stack([locks, np.zeros_like(locks)], -1)])
        if len(locks) > 1:
            locks = (locks[::2, ::2] + locks[1::2, ::2] + locks[::2, 1::2] + locks[1::2, 1::2]) / 4
    return lv


def main():
    work, png, out = sys.argv[1:4]; os.makedirs(out, exist_ok=True)
    only = sys.argv[4:]; todo = [s for s in styles.styles() if not styles.SKIP(s[3], s[0]) and (not only or any(o in s[0] for o in only))]
    with ProcessPoolExecutor(4) as ex:
        res = list(ex.map(one, [(s, work) for s in todo])); locks = lockmap.atlas(todo, ex.map)
    head, body, off = [], [], 0
    for (name, crc, z, n, _), s in zip(res, todo):
        head.append(struct.pack("<H", len(name)) + name.encode() + struct.pack("<IIIIB", crc, off, len(z), n, 0)); body.append(z); off += len(z)
    head = b"PZHR" + struct.pack("<II", 2, len(res)) + b"".join(head)
    open(os.path.join(out, "hair.bin"), "wb").write(head + b"".join(body)); strands(png, os.path.join(out, "strands.bin"), locks)
    t = np.array([[q[1] for q in r[4]] for r in res]); print(len(res), "styles;", len(head) + off, "bytes; triangles", t.mean(0).round(), t.max(0), "strands", os.path.getsize(os.path.join(out, "strands.bin")))


if __name__ == "__main__":
    main()
