"""Text DirectX .x reader / writer for the game's skinned character meshes (hair, beards, bodies).

read(path) -> dict: positions (n,3), normals (n,3), uvs (n,2), tris (m,3), weights (n, bones), bones [names], offsets {bone: 4x4},
frames: the text of the frame tree without the mesh (kept verbatim so a written model has the game's own skeleton).
Vertices of the vanilla files are one per face corner group; normals can be indexed separately, so read() re-splits them.
"""
import re
import numpy as np

NUM = re.compile(r"-?\d+\.?\d*(?:[eE][-+]?\d+)?")


def block(text, start):
    """end index (exclusive) of the {...} block whose '{' is at or after start"""
    i = text.index("{", start)
    d = 0
    for j in range(i, len(text)):
        c = text[j]
        if c == "{":
            d += 1
        elif c == "}":
            d -= 1
            if d == 0:
                return i, j + 1
    raise ValueError("unbalanced")


def nums(s):
    return np.array([float(x) for x in NUM.findall(s)])


def read(path):
    t = open(path, encoding="latin1").read()
    body = t[t.index("Frame ", t.rindex("template ")):]
    best = None
    for m in re.finditer(r"(?m)^\s*Mesh\b[^\n{]*\{", body):
        i, j = block(body, m.start())
        s = body[i + 1:j - 1]
        n = int(NUM.search(s).group())
        if best is None or n > best[0]:
            best = (n, m.start(), i, j)
    n, ms, i, j = best
    s = body[i + 1:j - 1]
    sub = [(m.group(1), m.start()) for m in re.finditer(r"(?m)^\s*(MeshNormals|MeshMaterialList|MeshTextureCoords|XSkinMeshHeader|SkinWeights|VertexDuplicationIndices)\b", s)]
    head = s[:sub[0][1]]
    a = nums(head)
    p = a[1:1 + 3 * n].reshape(-1, 3)
    k = 1 + 3 * n
    nf = int(a[k]); k += 1
    faces = []
    for _ in range(nf):
        c = int(a[k]); faces.append([int(x) for x in a[k + 1:k + 1 + c]]); k += 1 + c
    out = {"name": re.search(r"Mesh\s*([\w-]*)", body[ms:i]).group(1)}
    nor, nfaces, uv, sw = None, None, np.zeros((n, 2)), []
    for kind, st in sub:
        bi, bj = block(s, st)
        bs = s[bi + 1:bj - 1]
        if kind == "MeshNormals":
            b = nums(bs); nn = int(b[0]); nor = b[1:1 + 3 * nn].reshape(-1, 3); k = 1 + 3 * nn
            c = int(b[k]); k += 1; nfaces = []
            for _ in range(c):
                q = int(b[k]); nfaces.append([int(x) for x in b[k + 1:k + 1 + q]]); k += 1 + q
        elif kind == "MeshTextureCoords":
            b = nums(bs); uv = b[1:1 + 2 * int(b[0])].reshape(-1, 2)
        elif kind == "SkinWeights":
            name = re.search(r'"([^"]*)"', bs).group(1)
            b = nums(bs[bs.index('"', bs.index('"') + 1) + 1:])
            c = int(b[0])
            sw.append((name, b[1:1 + c].astype(int), b[1 + c:1 + 2 * c], b[1 + 2 * c:1 + 2 * c + 16].reshape(4, 4)))
    # one vertex per (position, normal) pair
    remap, P, N, U, src, tris = {}, [], [], [], [], []
    for f, nfc in zip(faces, nfaces if nfaces else faces):
        ids = []
        for v, nv in zip(f, nfc):
            key = (v, nv)
            if key not in remap:
                remap[key] = len(P); P.append(p[v]); N.append(nor[nv] if nor is not None else (0, 1, 0)); U.append(uv[v]); src.append(v)
            ids.append(remap[key])
        for q in range(1, len(ids) - 1):
            tris.append((ids[0], ids[q], ids[q + 1]))
    src = np.array(src)
    bones = [b[0] for b in sw]
    W = np.zeros((n, len(bones)))
    for bi, (_, idx, w, _) in enumerate(sw):
        np.add.at(W[:, bi], idx, w)
    out.update(positions=np.array(P), normals=np.array(N), uvs=np.array(U), tris=np.array(tris, int), weights=W[src] if bones else np.zeros((len(P), 0)), bones=bones, offsets={b[0]: b[3] for b in sw},
               meshFrame=re.search(r"Frame\s+([\w-]+)\s*\{(?:(?!Frame\s).)*$", body[:ms], re.S), body=body, meshSpan=(ms, j))
    mf = body[:ms].rfind("FrameTransformMatrix")
    fi, fj = block(body, mf)
    out["frameMatrix"] = nums(body[fi:fj]).reshape(4, 4)
    return out


if __name__ == "__main__":
    import sys, glob
    for f in sys.argv[1:]:
        m = read(f)
        p = m["positions"]
        fm = m["frameMatrix"]
        print("%-44s v=%d t=%d min=%s max=%s bones=%s frame=%s uv=[%.2f..%.2f, %.2f..%.2f]" % (f.split("/")[-1], len(p), len(m["tris"]), np.round(p.min(0), 3), np.round(p.max(0), 3), m["bones"], "I" if np.allclose(fm, np.eye(4), atol=1e-4) else np.round(fm, 3).tolist(), m["uvs"][:, 0].min(), m["uvs"][:, 0].max(), m["uvs"][:, 1].min(), m["uvs"][:, 1].max()))
