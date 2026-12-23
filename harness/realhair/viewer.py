"""Offscreen GL renderer (moderngl, EGL) for the hair work: heads and hair in the game's model units, the game's basicEffect
lighting (ambient + directional lights, clamped at 1, times texture and tint) or the hair shader of pzopt.RealHair."""
import numpy as np
import moderngl
from PIL import Image

VS = """#version 330
in vec3 in_pos; in vec3 in_nor; in vec2 in_uv; in vec4 in_aux;
uniform mat4 MVP; out vec3 N; out vec2 uv; out vec3 P; out vec4 aux;
void main(){ gl_Position = MVP * vec4(in_pos,1); N=in_nor; uv=in_uv; P=in_pos; aux=in_aux; }"""
FS = """#version 330
in vec3 N; in vec2 uv; in vec3 P; in vec4 aux; out vec4 o;
uniform sampler2D tex; uniform vec3 tint; uniform float cut; uniform vec3 view;
uniform vec3 L0; uniform vec3 C0; uniform vec3 L1; uniform vec3 C1; uniform vec3 amb; uniform float pass_;
void main(){ vec4 t=texture(tex,uv); if(t.a<0.01) discard; vec3 n=normalize(N);
 vec3 l=C0*max(dot(n,normalize(L0)),0)+C1*max(dot(n,normalize(L1)),0)+amb; l=min(l,vec3(1));
 o=vec4(t.rgb*tint*l,t.a); }"""


import os
LIGHT = tuple(float(x) for x in os.environ.get("LIGHT", "").split(",") if x)


def ortho_view(yaw, pitch, center, half, aspect=1.0):
    """camera looking at center; yaw 0 = the face (-z side), 90 = its left; world y up. Returns MVP (column major bytes) and view dir"""
    y, p = np.radians(yaw), np.radians(pitch)
    d = np.array([np.sin(y) * np.cos(p), np.sin(p), -np.cos(y) * np.cos(p)])  # from centre to camera
    up = np.array([0, 1.0, 0])
    r = np.cross(up, d); r /= np.linalg.norm(r)
    u = np.cross(d, r)
    R = np.array([r, u, d])
    M = np.eye(4)
    M[:3, :3] = np.diag([1 / (half * aspect), 1 / half, -1 / 3.0]) @ R
    M[:3, 3] = -M[:3, :3] @ np.asarray(center)
    return M, d


class Viewer:
    def __init__(self, w=512, h=512, ss=2):
        self.ctx = moderngl.create_context(standalone=True, backend="egl", require=330)
        self.w, self.h, self.ss = w, h, ss
        self.fbo = self.ctx.framebuffer([self.ctx.texture((w * ss, h * ss), 4)], self.ctx.depth_renderbuffer((w * ss, h * ss)))
        self.progs = {}
        self.texs = {}

    def prog(self, vs=VS, fs=FS):
        k = hash((vs, fs))
        if k not in self.progs:
            self.progs[k] = self.ctx.program(vertex_shader=vs, fragment_shader=fs)
        return self.progs[k]

    def tex(self, img, repeat=True, mips=None):
        k = id(img)
        if k in self.texs:
            return self.texs[k][0]
        if hasattr(img, "levels"):
            L = img.levels; t = self.ctx.texture((L[0].shape[1], L[0].shape[0]), 4, L[0].tobytes()); t.build_mipmaps()
            for lv, m in enumerate(L):
                t.write(m.tobytes(), level=lv)
            t.filter = (moderngl.LINEAR_MIPMAP_LINEAR, moderngl.LINEAR); t.anisotropy = 4.0; self.texs[k] = (t, img)
            return t
        a = np.asarray(img.convert("RGBA") if isinstance(img, Image.Image) else img)
        t = self.ctx.texture((a.shape[1], a.shape[0]), 4, a.tobytes())
        t.build_mipmaps()
        if mips:
            for lv, m in enumerate(mips):
                t.write(np.asarray(m).tobytes(), level=lv)
        t.filter = (moderngl.LINEAR_MIPMAP_LINEAR, moderngl.LINEAR)
        t.anisotropy = 8.0
        self.texs[k] = (t, img)
        return t

    def begin(self, bg=(0.35, 0.36, 0.38)):
        self.fbo.use(); self.ctx.enable(moderngl.DEPTH_TEST); self.ctx.clear(*bg, 1.0)

    def draw(self, MVP, pos, nor, uv, tris, tex, tint=(1, 1, 1), aux=None, vs=VS, fs=FS, cull=False, uniforms=None, blend=False, depth_write=True):
        p = self.prog(vs, fs)
        n = len(pos)
        aux = np.zeros((n, 4)) if aux is None else aux
        data = np.hstack([pos, nor, uv, aux]).astype("f4")
        vbo = self.ctx.buffer(data.tobytes()); ibo = self.ctx.buffer(np.asarray(tris, "i4").tobytes())
        names = [("in_pos", "3f"), ("in_nor", "3f"), ("in_uv", "2f"), ("in_aux", "4f")]
        fmt, at = [], []
        for nm, f in names:
            if nm in p:
                fmt.append(f); at.append(nm)
            else:
                fmt.append("%dx" % (4 * int(f[0])))
        vao = self.ctx.vertex_array(p, [(vbo, " ".join(fmt), *at)], ibo)
        u = dict(MVP=tuple(MVP.T.astype("f4").ravel()), tint=tuple(tint), L0=(0.4, 0.8, -0.6), C0=(0.55, 0.53, 0.5), L1=(-0.7, 0.35, 0.2), C1=(0.2, 0.22, 0.25), amb=(0.42, 0.42, 0.45), cut=0.4)
        if LIGHT:  # the light of the game's test spot is harder than the viewer's own
            u.update(L0=LIGHT[0:3], C0=LIGHT[3:6], L1=LIGHT[6:9], C1=LIGHT[9:12], amb=LIGHT[12:15])
        u.update(uniforms or {})
        for k, v in u.items():
            if k in p:
                p[k].value = v
        self.tex(tex).use(0)
        if cull:
            self.ctx.enable(moderngl.CULL_FACE)
        else:
            self.ctx.disable(moderngl.CULL_FACE)
        if blend:
            self.ctx.enable(moderngl.BLEND); self.ctx.blend_func = moderngl.SRC_ALPHA, moderngl.ONE_MINUS_SRC_ALPHA
        else:
            self.ctx.disable(moderngl.BLEND)
        self.fbo.depth_mask = depth_write
        vao.render()
        self.fbo.depth_mask = True
        vao.release(); vbo.release(); ibo.release()

    def image(self):
        a = np.frombuffer(self.fbo.read(components=4), "u1").reshape(self.h * self.ss, self.w * self.ss, 4)[::-1]
        a = a.reshape(self.h, self.ss, self.w, self.ss, 4).astype(float).mean((1, 3))
        return Image.fromarray(a.astype("u1")).convert("RGB")


def sheet(rows, path, labels=None):
    from PIL import ImageDraw
    w, h = rows[0][0].size
    out = Image.new("RGB", (w * max(len(r) for r in rows), h * len(rows)))
    for y, r in enumerate(rows):
        for x, im in enumerate(r):
            out.paste(im, (x * w, y * h))
        if labels:
            ImageDraw.Draw(out).text((6, y * h + 4), labels[y], fill=(255, 255, 0))
    out.save(path)
