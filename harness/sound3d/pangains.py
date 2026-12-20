#!/usr/bin/env python3
"""Offline: which gains FMOD's own panner gives the twelve 7.1.4 speakers for a direction. Writes gains.npz for ears.py. No game needed.
The chain is the engine's: Pan (surround, 7.1.4 out) -> second Pan that only moves the ground layer to the top layer by height.
pangains.py <out.npz> [sound size] [least extent]"""
import ctypes as C, math, os, sys
import numpy as np
G = os.environ.get("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid")
F = C.CDLL(G + "/natives/libfmod.so"); P = C.c_void_p
class V(C.Structure): _fields_ = [("x", C.c_float), ("y", C.c_float), ("z", C.c_float)]
class A(C.Structure): _fields_ = [("p", V), ("v", V), ("f", V), ("u", V)]
class M(C.Structure): _fields_ = [("n", C.c_int), ("rel", A * 8), ("w", C.c_float * 8), ("abs", A)]
class Ex(C.Structure): _fields_ = [("cbsize", C.c_int), ("length", C.c_uint), ("fileoffset", C.c_uint), ("numchannels", C.c_int), ("defaultfrequency", C.c_int), ("format", C.c_int), ("pad", C.c_byte * 400)]
def ck(n, *a):
    r = getattr(F, n)(*a)
    if r: raise SystemExit(f"{n}: {r}")
def gains(dirs, size=1.0, least=0.0, dist=10.0, two=True):
    s = P(); ck("FMOD_System_Create", C.byref(s), 0x20309); ck("FMOD_System_SetOutput", s, 4); ck("FMOD_System_SetSoftwareFormat", s, 32000, 6, 0); ck("FMOD_System_Init", s, 64, 0, None)
    x = np.full(32000, .5, np.float32).tobytes(); ex = Ex(); ex.length = len(x); ex.numchannels = 1; ex.defaultfrequency = 32000; ex.format = 5
    for cb in range(160, 260, 4):
        ex.cbsize = cb; snd = P()
        if F.FMOD_System_CreateSound(s, x, 0x800 | 0x1000 | 2, C.byref(ex), C.byref(snd)) == 0: break
    g = P(); ck("FMOD_System_CreateChannelGroup", s, b"e", C.byref(g))
    def dsp(t): d = P(); ck("FMOD_System_CreateDSPByType", s, t, C.byref(d)); ck("FMOD_DSP_SetActive", d, 1); ck("FMOD_ChannelGroup_AddDSP", g, -1, d); return d
    pan = dsp(24)
    for i, v in ((0, 2), (11, 0), (14, 1), (20, 8)): ck("FMOD_DSP_SetParameterInt", pan, i, v)
    for i, v in ((12, 1.), (13, 40.), (15, size), (16, least), (17, 1.)): ck("FMOD_DSP_SetParameterFloat", pan, i, C.c_float(v))
    up = dsp(24)
    ck("FMOD_DSP_SetParameterInt", up, 0, 2); ck("FMOD_DSP_SetParameterInt", up, 20, 8); ck("FMOD_DSP_SetParameterFloat", up, 17, C.c_float(0))
    tap = dsp(25); ck("FMOD_DSP_SetMeteringEnabled", tap, 1, 1)
    ch = P(); ck("FMOD_System_PlaySound", s, snd, g, 0, C.byref(ch))
    out = []
    for az, el in dirs:
        a, e = math.radians(az), math.radians(el); m = M(); m.n = 1; r = m.rel[0]
        r.p = V(dist * math.sin(a) * math.cos(e), dist * math.sin(e), dist * math.cos(a) * math.cos(e)); r.f = V(0, 0, 1); r.u = V(0, 1, 0); m.w[0] = 1; m.abs = r
        ck("FMOD_DSP_SetParameterData", pan, 10, C.byref(m), C.sizeof(m)); ck("FMOD_DSP_SetParameterFloat", up, 21, C.c_float(max(0., min(1., el / 45.))))
        for _ in range(4): F.FMOD_System_Update(s)
        b = C.create_string_buffer(272); F.FMOD_DSP_GetMeteringInfo(tap, b, None); n = int.from_bytes(b.raw[260:262], "little")
        out.append(np.frombuffer(b.raw[4 + 128:4 + 128 + 4 * n], np.float32).copy() * 10 / .5)  # linear rolloff? normalised below by power
    ck("FMOD_System_Release", s)
    return np.array(out)
if __name__ == "__main__":
    size = float(sys.argv[2]) if len(sys.argv) > 2 else 1.0; least = float(sys.argv[3]) if len(sys.argv) > 3 else 0.0
    dirs = [(az, el) for el in (0, 15, 30, 45) for az in range(0, 360, 15)]
    g = gains(dirs, size, least); np.savez(sys.argv[1], dirs=np.array(dirs), gains=g)
    for d, v in zip(dirs, g):
        if d[1] in (0, 45) and d[0] % 15 == 0: print(d, np.round(v, 2), "power %.2f" % (v ** 2).sum())
