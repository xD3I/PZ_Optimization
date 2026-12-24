"""The real trees drawn offline by the game's own shader text (pzopt.RealTreesGlsl), at the pixel scale of the game's pictures."""
import os, re
import moderngl
import numpy as np
JAVA = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../src/pzopt/pzopt/RealTreesGlsl.java")).read()
def text(name): return re.sub(r'""" \+ [\w.]+ \+ """\n', "", re.search(name + r' = (?:BLOOD \+ )?"""\n(.*?)""";', JAVA, re.S).group(1))  # (what is under #ifdef BLOOD is left out)
VS = "#version 330\n" + text("WIND") + text("VERTEX")
FS = "#version 330\n" + text("FRAGMENT")
CROP = ("#version 330\n#define CROP\n" + text("WIND") + text("VERTEX"), "#version 330\n" + text("CROP_FRAGMENT"))
TONE = dict(key=(-0.45, 0.25, 0.86), strength=0.6, tone=(0.5, 0.85, 0.5, 0.45))  # RealTrees.TONE holds the same numbers

class View:
    def __init__(self, ss=2, crop=False):
        self.ctx = moderngl.create_context(standalone=True, backend="egl", require=330); self.ss = ss
        self.prog = self.ctx.program(vertex_shader=CROP[0] if crop else VS, fragment_shader=CROP[1] if crop else FS); self.fbo = {}
        f = np.zeros((32, 32), np.uint8)
        for i in range(1024):
            v = np.sin((i & 31) * 127.1 + (i >> 5) * 311.7) * 43758.5453; f[i >> 5, i & 31] = round((v - np.floor(v)) * 255)
        self.gusts = self.ctx.texture((32, 32), 1, f.tobytes()); self.gusts.repeat_x = self.gusts.repeat_y = True
        self.art = None
    def set(self, n, v):
        if n in self.prog: self.prog[n].value = v
    def load_art(self, mips):  # list of (layers, h, w, 4) uint8
        n, h, w, _ = mips[0].shape; t = self.ctx.texture_array((w, h, n), 4, mips[0].tobytes()); t.build_mipmaps(0, len(mips) - 1)
        for i, m in enumerate(mips[1:], 1): self._level(t, i, m)
        t.filter = (moderngl.LINEAR_MIPMAP_LINEAR, moderngl.LINEAR); t.repeat_x = t.repeat_y = True; self.art = t
    def _level(self, t, i, m):
        import ctypes
        gl = ctypes.CDLL("libGL.so.1") if not hasattr(self, "gl") else self.gl; self.gl = gl
        t.use(0); gl.glTexSubImage3D(0x8C1A, i, 0, 0, 0, m.shape[2], m.shape[1], m.shape[0], 0x1908, 0x1401, m.ctypes.data_as(ctypes.c_void_p))
    def mesh(self, vb, ib):
        inst = self.ctx.buffer(reserve=20 * 4 * 4096)
        V = np.frombuffer(vb, dtype=[("p", "<i2", 4), ("n", "i1", 4), ("u", "<i2", 2), ("a", "u1", 4)])
        F = np.concatenate([V["p"] / 32767., V["n"] / 127., V["u"].astype(float), V["a"] / 255. ], 1).astype("f4")
        b = self.ctx.buffer(F.tobytes())
        vao = self.ctx.vertex_array(self.prog, [(b, "4f 4f 2f 4f", "aPos", "aNor", "aUv", "aAux") if "aUv" in self.prog else (b, "4f 4f 8x 4f", "aPos", "aNor", "aAux"), (inst, "4f 4f 4f 4f 4f/i", "iPlace", "iLight", "iBend", "iLeaf", "iState")], self.ctx.buffer(ib))
        return vao, inst
    def target(self, w, h):
        k = (w, h)
        if k not in self.fbo: self.fbo[k] = self.ctx.framebuffer([self.ctx.texture((w, h), 4)], self.ctx.depth_renderbuffer((w, h)))
        return self.fbo[k]
    def draw(self, items, w, h, foot, zoom=1.0, wind=(0, 0, 0, 0), bg=(0, 0, 0, 0), bark=(.4, .3, .25), ss=None):
        """items: (vao, inst, count, first, model dict, [instances of 20 floats], layers, leafsize); foot: the px of the picture where (0, 0, 0) is"""
        ss = ss or self.ss; W, H = w * ss, h * ss; f = self.target(W, H); f.use(); f.clear(*bg, depth=1.0)
        self.ctx.enable(moderngl.DEPTH_TEST); self.ctx.disable(moderngl.CULL_FACE)
        sx, sy = 128.0 * ss / zoom / W, 128.0 * ss / zoom / H
        self.set("uView", (sx, -sy, foot[0] / w * 2 - 1, 1 - foot[1] / h * 2)); self.set("uDepth", (0.5, -0.001443, -0.0011785, 0))
        self.set("uAnchor", (0, 0)); self.set("uGust", (0, 0, 0, 0)); self.set("uWind", wind)
        self.set("uKey", (*(np.array(TONE["key"]) / np.linalg.norm(TONE["key"])), TONE["strength"])); self.set("uTone", TONE["tone"]); self.set("uFlat", (0, 0, 0))
        self.gusts.use(1); self.set("gusts", 1); self.art and self.art.use(0); self.set("uArt", 0)
        for vao, inst, count, first, m, rows, layers, size, bk in items:
            a = np.array(rows, "f4"); inst.write(a.tobytes())
            self.set("uTree", (m["size"], m["H"], m["reach"], float(m.get("bush", 0)))); self.set("uLayers", tuple(layers)); self.set("uBark", tuple(bk))
            vao.render(moderngl.TRIANGLES, vertices=count, first=first, instances=len(rows))
        a = np.frombuffer(f.read(components=4), np.uint8).reshape(H, W, 4)[::-1].astype(float)
        al = a[..., 3:] / 255.; c = (a[..., :3] * al).reshape(h, ss, w, ss, 3).mean((1, 3)); A = al.reshape(h, ss, w, ss, 1).mean((1, 3))
        return np.concatenate([np.where(A > 0, c / np.maximum(A, 1e-3), 0), A * 255], 2)

def inst(x=0, y=0, z=0, yaw=0, light=(1, 1, 1, 1), bend=(0, 0), shelter=1, stem=0, leaf=(1, 1, 1, 1), wet=0, snow=0, high=0, shake=0):
    return [x, y, z, yaw, *light, *bend, shelter, stem, *leaf, wet, snow, high, shake]
