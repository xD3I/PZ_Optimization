#!/usr/bin/env python3
"""Offline look into the game's FMOD banks: buses, their DSP chains, snapshots, and the events' parameters. No game needed."""
import ctypes as C, os, sys, collections
G = os.environ.get("PZ_DIR", "/games/steamapps/common/ProjectZomboid/projectzomboid")
core = C.CDLL(G + "/natives/libfmod.so", mode=C.RTLD_GLOBAL)
st = C.CDLL(G + "/natives/libfmodstudio.so", mode=C.RTLD_GLOBAL)
P = C.c_void_p
def ck(r, w=""):
    if r: raise RuntimeError(f"FMOD {r} {w}")
def create():
    s = P()
    for v in [int(sys.argv[i+1], 16) for i, a in enumerate(sys.argv) if a == "--fmod"] or range(0x00020300, 0x00020340):
        if st.FMOD_Studio_System_Create(C.byref(s), C.c_uint(v)) == 0:
            return s, v
    for v in range(0x00020200, 0x00020240):
        if st.FMOD_Studio_System_Create(C.byref(s), C.c_uint(v)) == 0:
            return s, v
    raise SystemExit("no header version fits")
def open_banks(output=2, names=("ZomboidSound.strings", "ZomboidSound"), arg=None, rate=32000, mode=6):
    s, v = create()
    c = P(); ck(st.FMOD_Studio_System_GetCoreSystem(s, C.byref(c)))
    ck(core.FMOD_System_SetOutput(c, output), "output")
    ck(core.FMOD_System_SetSoftwareFormat(c, rate, mode, 0), "format")
    ck(st.FMOD_Studio_System_Initialize(s, 512, 0, 0, arg), "init")
    banks = []
    for n in names:
        b = P(); ck(st.FMOD_Studio_System_LoadBankFile(s, f"{G}/media/sound/banks/{n}.bank".encode(), 0, C.byref(b)), n); banks.append(b)
    return s, c, v, banks
def path(fn, h):
    buf = C.create_string_buffer(512); n = C.c_int()
    return buf.value.decode() if fn(h, buf, 512, C.byref(n)) == 0 else "?"
def lst(cnt, get, b):
    n = C.c_int(); ck(cnt(b, C.byref(n))); a = (P * max(1, n.value))(); m = C.c_int(); ck(get(b, a, n.value, C.byref(m))); return [P(x) for x in a[:m.value]]
if __name__ == "__main__":
    s, c, v, banks = open_banks()
    print("fmod %08x" % v)
    b = banks[1]
    for bus in lst(st.FMOD_Studio_Bank_GetBusCount, st.FMOD_Studio_Bank_GetBusList, b):
        print("bus", path(st.FMOD_Studio_Bus_GetPath, bus), end=" ")
        st.FMOD_Studio_Bus_LockChannelGroup(bus); st.FMOD_Studio_System_FlushCommands(s)
        g = P(); r = st.FMOD_Studio_Bus_GetChannelGroup(bus, C.byref(g))
        if r == 0:
            n = C.c_int(); core.FMOD_ChannelGroup_GetNumDSPs(g, C.byref(n)); names = []
            for i in range(n.value):
                d = P(); core.FMOD_ChannelGroup_GetDSP(g, i, C.byref(d)); nm = C.create_string_buffer(32); x = C.c_int()
                core.FMOD_DSP_GetInfo(d, nm, C.byref(x), C.byref(x), C.byref(x), C.byref(x)); names.append(nm.value.decode())
            print(names)
        else: print("group", r)
    class ID(C.Structure): _fields_ = [("a", C.c_uint), ("b", C.c_uint)]
    class PD(C.Structure): _fields_ = [("name", C.c_char_p), ("id", ID), ("min", C.c_float), ("max", C.c_float), ("dflt", C.c_float), ("type", C.c_int), ("flags", C.c_uint), ("guid", C.c_ubyte * 16)]
    cnt = collections.Counter(); ev = lst(st.FMOD_Studio_Bank_GetEventCount, st.FMOD_Studio_Bank_GetEventList, b); snaps = []; by = {}
    for e in ev:
        p = path(st.FMOD_Studio_EventDescription_GetPath, e)
        if p.startswith("snapshot"): snaps.append(p)
        n = C.c_int(); st.FMOD_Studio_EventDescription_GetParameterDescriptionCount(e, C.byref(n)); ps = []
        for i in range(n.value):
            d = PD(); st.FMOD_Studio_EventDescription_GetParameterDescriptionByIndex(e, i, C.byref(d)); ps.append(d.name.decode())
        by[p] = ps; cnt.update(ps)
    print(len(ev), "events; snapshots", snaps); print(cnt.most_common(60))
    for k in sys.argv[1:]:
        for p in sorted(by):
            if k.lower() in p.lower(): print(p, by[p])
