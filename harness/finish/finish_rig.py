#!/usr/bin/env python3
"""Offline cost + parity rig of the end of the frame (2026-12-26): the world image's trip to the screen (the game's own screen.frag),
lean replacements of it, and the interface buffer's full-screen blend, at 5120 x 2160 out of 8192 x 4096 buffers. GL timer queries,
the variants interleaved, median. No game; run it through the queue (a `cmd` job) so it never overlaps a run.

    ~/.cache/pzopt-gr-venv/bin/python harness/finish/finish_rig.py [--frames 400] [--image <png of a world frame>]"""
import argparse
import os
import re
import statistics

import moderngl
import numpy as np

S = os.environ.get("PZ_SHADERS", "/games/steamapps/common/ProjectZomboid/projectzomboid/media/shaders/")
W, H, HW, HH = 5120, 2160, 8192, 4096

VERT = """#version 330
layout (location = 0) in vec2 aPos;
layout (location = 1) in vec2 aUV;
out vec4 vColor; out vec2 vUV;
void main() { gl_Position = vec4(aPos, 0.0, 1.0); vColor = vec4(1.0); vUV = aUV; }
"""


def stock():
    code = open(S + "screen.frag").read()
    math = open(S + "util/math.glsl").read().replace("#version 110", "")
    code = code[:code.index("/* LASTMAIN")]
    return code.replace('#include "util/math"', math)


HEAD = """#version 330
uniform sampler2D DIFFUSE;
uniform vec2 TextureSize;
uniform mat4x3 pzTail; // the stock tail (desaturate, desaturate 0.1, contrast 1.2) as one matrix
out vec4 colour;
%s
vec3 world() {
  // the stock bicubic at 1:1: fraction 0 on both axes, so its four bilinear taps and their weights are constants
  vec2 inv = 1.0 / TextureSize;
  vec4 o = (gl_FragCoord.xxyy + vec4(-0.2, 1.0, -0.2, 1.0)) * inv.xxyy;
  vec3 a = texture(DIFFUSE, o.xz).rgb, b = texture(DIFFUSE, o.yz).rgb, c = texture(DIFFUSE, o.xw).rgb, d = texture(DIFFUSE, o.yw).rgb;
  return (a * 5.0 + b) * (5.0 / 36.0) + (c * 5.0 + d) * (1.0 / 36.0);
}
"""
LEAN = HEAD % "" + "void main() { colour = vec4(pzTail * vec4(world(), 1.0), 1.0); }\n"
GRAIN = HEAD % "uniform sampler2D pzGrain; uniform ivec2 pzOff;" + """void main() {
  vec3 p = world(); float i = 1.0 - dot(p, vec3(0.299, 0.587, 0.114));
  float n = texelFetch(pzGrain, (ivec2(gl_FragCoord.xy) + pzOff) & 511, 0).r * 20.0 - 10.0;
  colour = vec4(pzTail * vec4(p, 1.0) + n * 0.0015 * i * i, 1.0); }
"""
UI1 = HEAD % "uniform sampler2D pzUi;" + """void main() {
  vec4 u = texelFetch(pzUi, ivec2(gl_FragCoord.xy), 0);
  colour = vec4(clamp(pzTail * vec4(world(), 1.0), 0.0, 1.0) * (1.0 - u.a) + u.rgb, 1.0); }
"""
CONE1 = HEAD % "uniform usampler2D pzSums; uniform sampler2D pzDepth; uniform vec3 pzPlane;" + """void main() {
  vec3 p = world();
  uint s = texelFetch(pzSums, ivec2(gl_FragCoord.xy) >> 1, 0).r;
  if (s != 0u) {
    float d = texelFetch(pzDepth, ivec2(gl_FragCoord.xy), 0).r;
    if (d >= dot(pzPlane, vec3(gl_FragCoord.xy, 1.0))) p *= 1.0 - float(s & 127u) * 0.007;
  }
  colour = vec4(pzTail * vec4(p, 1.0), 1.0); }
"""
COPY = """#version 330
uniform sampler2D DIFFUSE; out vec4 colour;
void main() { colour = texelFetch(DIFFUSE, ivec2(gl_FragCoord.xy), 0); }
"""


def tail(des=0.0):
    lum = np.array([0.2126, 0.7152, 0.0722])

    def desat(a):
        return np.eye(3) * (1 - a) + np.outer(np.ones(3), lum) * a
    m = 1.2 * desat(0.1) @ desat(des)
    b = np.full(3, 0.4 - 0.4 * 1.2)
    return np.concatenate([m, b[:, None]], axis=1)  # rows x (rgb, 1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--frames", type=int, default=400)
    ap.add_argument("--image")
    ap.add_argument("--ui-share", type=float, default=0.04)
    a = ap.parse_args()
    ctx = moderngl.create_standalone_context(backend="egl", require=460)
    print(ctx.info["GL_RENDERER"], ctx.info["GL_VERSION"])
    rng = np.random.default_rng(5)
    img = np.zeros((HH, HW, 4), np.uint8)
    if a.image:
        from PIL import Image
        im = np.asarray(Image.open(a.image).convert("RGBA"))[::-1]
        ry, rx = -(-H // im.shape[0]), -(-W // im.shape[1])
        img[:H, :W] = np.tile(im, (ry, rx, 1))[:H, :W]
    else:  # tiles of flat colour with noise, every value of the range
        blk = rng.integers(0, 256, (H // 8, W // 8, 3))
        base = np.repeat(np.repeat(blk, 8, 0), 8, 1)
        img[:H, :W, :3] = np.clip(base + rng.integers(-12, 13, (H, W, 3)), 0, 255)
    img[..., 3] = 255
    tex = ctx.texture((HW, HH), 4, img.tobytes())
    tex.filter = (moderngl.LINEAR, moderngl.LINEAR)
    ui = np.zeros((HH, HW, 4), np.uint8)
    n = int(a.ui_share * W * H / (320 * 90))
    for _ in range(n):  # premultiplied panels
        x, y = rng.integers(0, W - 320), rng.integers(0, H - 90)
        ui[y:y + 90, x:x + 320] = (60, 60, 60, 160)
    uit = ctx.texture((HW, HH), 4, ui.tobytes())
    uit.filter = (moderngl.NEAREST, moderngl.NEAREST)
    # 32 px tiles of the interface that hold anything
    t = ui[:H, :W].any(axis=2)
    th = -(-H // 32)
    pad = np.zeros((th * 32, W), bool)
    pad[:H] = t
    occ = pad.reshape(th, 32, W // 32, 32).any(axis=(1, 3))
    print("interface: %.1f %% of the pixels, %.1f %% of the 32 px tiles" % (100 * t.mean(), 100 * occ.mean()))
    grain = ctx.texture((512, 512), 1, np.clip(rng.normal(0.5, 0.075, (512, 512)) * 255, 0, 255).astype(np.uint8).tobytes())
    sums = np.zeros((HH // 2, HW // 2), np.uint8)
    sums[:H // 2, :W // 4] = 228
    sumt = ctx.texture((HW // 2, HH // 2), 1, sums.tobytes(), dtype="u1")
    sumt.filter = (moderngl.NEAREST, moderngl.NEAREST)
    dep = ctx.depth_texture((HW, HH))
    dep.compare_func = ""
    df = ctx.framebuffer(depth_attachment=dep)
    df.clear(depth=0.6)
    out = ctx.texture((W, H), 4)
    fbo = ctx.framebuffer([out])

    def quad(rects):
        v = []
        for x0, y0, x1, y1 in rects:
            c = [(x0, y0), (x1, y0), (x1, y1), (x0, y0), (x1, y1), (x0, y1)]
            for x, y in c:
                v += [2 * x / W - 1, 2 * y / H - 1, x / HW, y / HH]
        return ctx.buffer(np.array(v, "f4").tobytes())
    full = quad([(0, 0, W, H)])
    tiles = quad([(x * 32, y * 32, x * 32 + 32, min(H, y * 32 + 32)) for y, x in zip(*np.nonzero(occ))])
    T = tail().T.astype("f4").tobytes()

    def prog(frag, vb=full, **u):
        p = ctx.program(vertex_shader=VERT, fragment_shader=frag)
        for k, val in dict(DIFFUSE=0, pzUi=1, pzGrain=2, pzSums=3, pzDepth=4, TextureSize=(HW, HH), bgl_RenderedTextureWidth=W, bgl_RenderedTextureHeight=H,
                           timer=77.0, timerWrap=1.0, SearchMode=(0, 0, 0, 0), ScreenInfo=(W, H, 0, 0), ParamInfo=(2.5, 64, 0, 0), VarInfo=(0, 0, 0, 0),
                           pzPlane=(0, 0, 0.5), pzOff=(3, 9), **u).items():
            if k in p:
                p[k].value = val
        if "pzTail" in p:
            p["pzTail"].write(T)
        attrs = ["aPos", "aUV"] if "aUV" in p else ["aPos"]
        fmt = "2f 2f" if "aUV" in p else "2f 2x4"
        return ctx.vertex_array(p, [(vb, fmt, *attrs)])
    ST = stock()
    NONOISE = ST.replace("vec3 noise = vec3(pnoise3D(vec3(rotCoordsR*vec2(width/grainsize,height/grainsize),0.0)));", "vec3 noise = vec3(0.0);", 1)
    assert NONOISE != ST
    blend = COPY.replace("DIFFUSE", "pzUi")
    V = [("stock screen.frag", prog(ST), 0), ("stock without its noise", prog(NONOISE), 0), ("lean (4 taps + matrix)", prog(LEAN), 0),
         ("lean + grain texture", prog(GRAIN), 0), ("lean + interface in it", prog(UI1), 0), ("lean + cone in it", prog(CONE1), 0),
         ("plain copy (floor)", prog(COPY), 0), ("interface quad, blended", prog(blend), 1), ("interface tiles, blended", prog(blend, tiles), 1)]
    for i, x in enumerate([tex, uit, grain, sumt, dep]):
        x.use(i)
    pics = {}
    for name, vao, bl in V:
        fbo.use()
        fbo.clear(0.5, 0.5, 0.5, 1)
        ctx.enable_only(moderngl.BLEND if bl else moderngl.NOTHING)
        ctx.blend_func = (moderngl.ONE, moderngl.ONE_MINUS_SRC_ALPHA)
        vao.render()
        pics[name] = np.frombuffer(fbo.read(components=3), np.uint8).astype(int)

    def diff(x, y):
        d = np.abs(pics[x] - pics[y])
        print("%-28s vs %-26s max %d mean %.4f  off by >0: %.2f %%  >1: %.4f %%" % (x, y, d.max(), d.mean(), 100 * (d > 0).mean(), 100 * (d > 1).mean()))
    diff("stock without its noise", "stock screen.frag")
    diff("lean (4 taps + matrix)", "stock without its noise")
    diff("lean (4 taps + matrix)", "stock screen.frag")
    diff("interface tiles, blended", "interface quad, blended")
    qs = {n: [] for n, _, _ in V}
    q = ctx.query(time=True)
    for k in range(a.frames):
        for j in range(len(V)):
            name, vao, bl = V[(j + k) % len(V)]
            ctx.enable_only(moderngl.BLEND if bl else moderngl.NOTHING)
            with q:
                vao.render()
            if k > 20:
                qs[name].append(q.elapsed / 1000.0)
    for name, _, _ in V:
        s = sorted(qs[name])
        print("%-28s %7.1f us  (p10 %.1f, p90 %.1f)" % (name, statistics.median(s), s[len(s) // 10], s[len(s) * 9 // 10]))


main()
