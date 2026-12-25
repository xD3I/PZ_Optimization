#!/usr/bin/env python3
"""The install guide's launcher clip (2026-12-25): the released launcher really installs the newest release, filmed.

    python3 harness/launcher-install-gif.py <PZ-Optimization-Launcher-Linux> <out folder> [--keep]
    python3 harness/launcher-install-gif.py --stills <out folder>      (only the drawn page, both versions: the layout check)

Writes launcher-install.gif and launcher-install-zombiebuddy.gif: one recording, and between INSTALL and PLAY a drawn page with the
Steam launch option (the second one with ZombieBuddy's part after it). The lines are those of docs/guide/install.md.

A virtual screen (kwin_wayland --virtual with a rootful Xwayland on it: nothing on the desktop, software GL), an empty home
folder and a stand-in game (a jar with only the two classes the launcher and install.sh read), so no file, save or path of
this PC is in the picture. The launcher finds the game itself, INSTALL downloads the release from GitHub, the pointer ends on
PLAY without pressing it. The download is shown faster when it takes over INSTALL_S seconds (the script prints by how much).
It uses the CPU: submit it as a queue `cmd` job, never beside a run.
"""
import ctypes, json, os, shutil, signal, subprocess, sys, tempfile, time, zipfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

W, H, FPS, INSTALL_S = 1280, 860, 20, 3.0
REVISION, MINOR = "bda9fe80f6", 23                    # the game version shown: Build 42.23
INSTALL, PLAY, REST = (865, 142), (1119, 790), (640, 560)

FONT = Path(__file__).resolve().parent.parent / "launcher/resources/fonts/MartianMono-sWdRg.ttf"
WHITE, GREY, DIM, LINE, RAISED = "#f0eff4", "#a9a8ae", "#7c7b81", "#4a494f", "#1b1b1e"
WIN = ('"C:\\Windows\\System32\\conhost.exe" --headless "C:\\Program Files (x86)\\Steam\\steamapps\\common\\ProjectZomboid\\pzopt-launch.cmd" %command%')
MAC = ("JAVA_TOOL_OPTIONS=\"-javaagent:'/Users/<you>/Library/Application Support/Steam/steamapps/common/ProjectZomboid/"
       "Project Zomboid.app/Contents/Java/pzopt/agent/pzopt-agent.jar'\" %command%")
WAY = ["STEAM", "right-click Project Zomboid", "Properties", "General", "Launch Options"]
# (title, seconds, [(system, hint, PZ Optimization's part, ZombieBuddy's part, appears at)], last line)
PAGES = {
    "launcher-install": ("Windows and Mac: one Steam launch option, once", 8.0, [
        ("WINDOWS", "INSTALL put this line on your clipboard: paste it", WIN, "", 1.8),
        ("MAC", "launcher: VERSIONS > COPY STEAM LAUNCH OPTION, then paste it", MAC, "", 4.4)],
        "Each is one line, with your own game folder in it. Linux: nothing to set."),
    "launcher-install-zombiebuddy": ("With ZombieBuddy too: its part comes last", 10.5, [
        ("WINDOWS", "PZ Optimization's line, then ZombieBuddy's part", WIN, "-agentlib:zbNative --", 1.8),
        ("MAC", "PZ Optimization's line, then ZombieBuddy's part", MAC, "-javaagent:ZombieBuddy.jar --", 4.5),
        ("LINUX", "only ZombieBuddy's part", "", "-javaagent:ZombieBuddy.jar --", 7.0)],
        "The order matters: with ZombieBuddy first, PZ Optimization stays off."),
}

def font(size, weight=400, cache={}):
    if (size, weight) not in cache:
        f = ImageFont.truetype(str(FONT), size)
        try: f.set_variation_by_axes([{b"Width": 87, b"Weight": weight}.get(a["name"], a["default"]) for a in f.get_variation_axes()])
        except OSError: pass
        cache[size, weight] = f
    return cache[size, weight]

def page(name, t):
    """The drawn page at second [t]."""
    title, _, rows, last = PAGES[name]
    im = Image.new("RGB", (W, H), "black"); d = ImageDraw.Draw(im)
    x0, x1 = 64, W - 64
    d.text((x0, 62), title, font=font(31, 500), fill=WHITE, anchor="ls")
    d.line((x0, 86, x1, 86), fill=LINE, width=2)
    x = x0; now = min(len(WAY) - 1, int(t / 0.35))
    for i, w in enumerate(WAY):
        if i > now: break
        f = font(17); tw = f.getlength(w)
        d.text((x, 124), w, font=f, fill=WHITE if i == now else GREY, anchor="ls"); x += tw + 14
        if i < now: d.text((x, 124), ">", font=f, fill=DIM, anchor="ls"); x += f.getlength(">") + 14
    f = font(20); cw = f.getlength("M"); lh = 32; per = int((x1 - x0 - 40) / cw)
    y = 176
    for system, hint, ours, buddy, at in rows:
        text = (ours + (" " if ours and buddy else "")); full = text + buddy
        # one line in Steam; wrapped here, at spaces and after slashes where one is near
        cuts, a = [], 0
        while a < len(full):
            b = min(len(full), a + per)
            if b < len(full):
                near = max(full.rfind(c, a + per - 26, b) for c in " /\\")
                if near > a: b = near + 1
            cuts.append((a, b)); a = b
        h = lh * len(cuts) + 30
        if t >= at - 0.5:
            f2 = font(17, 600)
            d.text((x0, y), system, font=f2, fill=WHITE, anchor="ls")
            d.text((x0 + 124, y), hint, font=font(16), fill=DIM, anchor="ls")
        top = y + 14
        if t >= at - 0.5:
            live = t < at + 1.2
            d.rectangle((x0, top, x1, top + h), fill=RAISED, outline=WHITE if live else LINE, width=2 if live else 1)
        if t >= at:                                    # PZ Optimization's part is pasted; ZombieBuddy's is typed after it
            typed = len(text) + (int(max(0, t - at - (0.6 if text else 0)) / 0.8 * len(buddy)) if buddy else 0)
            for k, (a, b) in enumerate(cuts):
                for part, lo, hi, colour in ((full, a, min(b, len(text)), GREY if buddy else WHITE), (full, max(a, len(text)), min(b, typed), WHITE)):
                    if hi > lo:
                        px = x0 + 20 + (lo - a) * cw; py = top + 15 + k * lh + 22
                        if buddy and lo >= len(text): d.rectangle((px - 4, py - 21, px + (hi - lo) * cw + 4, py + 7), fill="#3a3a40")
                        d.text((px, py), part[lo:hi], font=f, fill=colour, anchor="ls", features=["-liga", "-calt"])   # "--" stays two dashes
        y = top + h + 52
    if t >= rows[-1][4] + 1.0: d.text((x0, H - 40), last, font=font(19, 500), fill=WHITE, anchor="ls")
    return im

if sys.argv[1] == "--stills":
    for n in PAGES: page(n, 99).save(Path(sys.argv[2]) / f"{n}.png")
    sys.exit()

exe, out = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
tmp = Path(tempfile.mkdtemp(prefix="launcher-gif-", dir=Path.home() / "pzopt-wt"))
home = tmp / "home"
game = home / ".local/share/Steam/steamapps/common/ProjectZomboid/projectzomboid"
game.mkdir(parents=True)
with zipfile.ZipFile(game / "projectzomboid.jar", "w") as z:
    z.writestr("zombie/GitVersion.class", f" {REVISION} ")
    z.writestr("zombie/core/Core.class", bytes([0xBB, 0, 1, 0x59, 0x10, 42, 0x10, MINOR]))
(game / "ProjectZomboid64").write_text("stand-in")
launcher_json = game / "ProjectZomboid64.json"
launcher_json.write_text(json.dumps({"mainClass": "zombie/gameStates/MainScreenState", "classpath": [".", "projectzomboid.jar"], "vmArgs": ["-Xmx3072m"]}, indent="\t"))

run_dir = tmp / "run"; run_dir.mkdir(mode=0o700)
base = {k: v for k, v in os.environ.items() if k not in ("DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY", "DBUS_SESSION_BUS_ADDRESS", "XDG_DATA_HOME", "XDG_CONFIG_HOME")}
base.update(HOME=str(home), XDG_RUNTIME_DIR=str(run_dir), LIBGL_ALWAYS_SOFTWARE="1", __GLX_VENDOR_LIBRARY_NAME="mesa",
            XCURSOR_THEME="breeze_cursors", XCURSOR_SIZE="28", XDG_SESSION_TYPE="x11")
disp = next(f":{n}" for n in range(71, 99) if not os.path.exists(f"/tmp/.X11-unix/X{n}"))
procs = []

def start(cmd, name, **env):
    p = subprocess.Popen(cmd, env={**base, **env}, stdin=subprocess.PIPE, stdout=open(tmp / f"{name}.log", "w"), stderr=subprocess.STDOUT, start_new_session=True)
    procs.append(p); return p

def until(what, test, limit):
    end = time.time() + limit
    while not test():
        if time.time() > end: raise SystemExit(f"timed out: {what} (logs in {tmp})")
        time.sleep(0.05)

def x(*a): return subprocess.run(["xdotool", *map(str, a)], env={**base, "DISPLAY": disp}, capture_output=True, text=True).stdout.strip()

def arrow():
    """The bare X server's pointer is a cross: give its root window the arrow a desktop has."""
    os.environ.update(XCURSOR_THEME=base["XCURSOR_THEME"], XCURSOR_SIZE=base["XCURSOR_SIZE"])
    l = ctypes.CDLL("libX11.so.6")
    l.XOpenDisplay.restype = ctypes.c_void_p; l.XDefaultRootWindow.restype = l.XCreateFontCursor.restype = ctypes.c_ulong
    l.XDefaultRootWindow.argtypes = l.XCloseDisplay.argtypes = [ctypes.c_void_p]
    l.XCreateFontCursor.argtypes = [ctypes.c_void_p, ctypes.c_uint]; l.XDefineCursor.argtypes = [ctypes.c_void_p, ctypes.c_ulong, ctypes.c_ulong]
    d = l.XOpenDisplay(disp.encode())
    l.XDefineCursor(d, l.XDefaultRootWindow(d), l.XCreateFontCursor(d, 68))      # XC_left_ptr
    l.XCloseDisplay(d)

pos = REST
def move(to, secs):
    global pos
    a, n = pos, max(2, int(secs * 60))
    for i in range(1, n + 1):
        t = i / n; e = t * t * (3 - 2 * t)
        x("mousemove", round(a[0] + (to[0] - a[0]) * e), round(a[1] + (to[1] - a[1]) * e)); time.sleep(secs / n / 2)
    pos = to

ok = False
try:
    start(["kwin_wayland", "--virtual", "--width", str(W), "--height", str(H), "--socket", "gif-0", "--no-lockscreen", "--no-global-shortcuts"], "kwin")
    until("kwin", lambda: (run_dir / "gif-0").exists(), 20)
    start(["Xwayland", disp, "-geometry", f"{W}x{H}", "-shm", "-ac", "-noreset"], "xwayland", WAYLAND_DISPLAY="gif-0")
    until("Xwayland", lambda: x("getdisplaygeometry") == f"{W} {H}", 20)
    arrow(); x("mousemove", *REST)
    start([str(exe), "--no-games", "--size", f"{W}x{H}", "--scale", "1"], "launcher", DISPLAY=disp, JAVA_TOOL_OPTIONS=f"-Duser.home={home}")
    until("the launcher's window", lambda: x("search", "--name", "PZ Optimization"), 40)
    win = x("search", "--name", "PZ Optimization").split()[0]
    x("windowmove", win, 0, 0); x("windowfocus", win)
    time.sleep(6)                                     # it reads the releases from GitHub
    raw = tmp / "raw.mkv"
    ff = start(["ffmpeg", "-y", "-v", "error", "-f", "x11grab", "-draw_mouse", "1", "-framerate", str(FPS), "-video_size", f"{W}x{H}", "-i", disp,
                "-c:v", "ffv1", str(raw)], "ffmpeg")
    until("ffmpeg", lambda: raw.exists() and raw.stat().st_size > 0, 20)
    t0 = time.time(); now = lambda: time.time() - t0
    time.sleep(0.9)
    move(INSTALL, 0.9); time.sleep(0.4)
    x("mousedown", 1); time.sleep(0.08); x("mouseup", 1)
    clicked = now()
    time.sleep(0.5); move((INSTALL[0] - 120, INSTALL[1] + 130), 0.5)
    until("the install", lambda: "pzopt-agent.jar" in launcher_json.read_text(), 180)
    time.sleep(1.6); done = now()
    time.sleep(0.5); move(PLAY, 0.9); time.sleep(2.0)
    ff.stdin.write(b"q"); ff.stdin.flush(); ff.wait(20)
    files = sum(1 for l in open(game / "pzopt-installed.txt") if not l.startswith("#"))
    k = max(1.0, (done - clicked) / INSTALL_S)
    print(f"installed {files} files in {done - clicked:.1f} s, shown {k:.2f}x faster")
    enc = ["-c:v", "ffv1", "-pix_fmt", "bgr0"]
    pts = f"if(lt(T,{clicked}),PTS,({clicked}+(T-{clicked})/{k})/TB)"
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(raw), "-vf", f"trim=end={done},setpts='{pts}',fps={FPS}", *enc, str(tmp / "a.mkv")], check=True)
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(raw), "-vf", f"trim=start={done},setpts=PTS-STARTPTS,fps={FPS}", *enc, str(tmp / "c.mkv")], check=True)
    for name, (_, secs, _, _) in PAGES.items():
        frames = tmp / name; frames.mkdir()
        for n in range(int(secs * FPS)): page(name, n / FPS).save(frames / f"{n:04d}.png", compress_level=1)
        subprocess.run(["ffmpeg", "-y", "-v", "error", "-framerate", str(FPS), "-i", str(frames / "%04d.png"), *enc, str(tmp / f"{name}.mkv")], check=True)
        gif = out / f"{name}.gif"
        subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(tmp / "a.mkv"), "-i", str(tmp / f"{name}.mkv"), "-i", str(tmp / "c.mkv"), "-filter_complex",
                        f"[0][1][2]concat=n=3,fps={FPS},split[a][b];[a]palettegen=max_colors=64:stats_mode=full[p];[b][p]paletteuse=dither=none:diff_mode=rectangle",
                        "-loop", "0", str(gif)], check=True)
        print(f"wrote {gif} ({gif.stat().st_size / 1e6:.2f} MB)")
    ok = True
finally:
    for p in reversed(procs):                         # only what this script started
        try: os.killpg(p.pid, signal.SIGTERM)
        except ProcessLookupError: pass
    time.sleep(0.5)
    if ok and "--keep" not in sys.argv: shutil.rmtree(tmp, ignore_errors=True)
    else: print(f"kept {tmp}")
