#!/usr/bin/env python3
"""How to use the launcher's native image: a captioned 60 fps AVIF of the released launcher really converting a game (2026-12-26).

    python3 harness/launcher-native-clip.py film <stage folder>                 (queue `cmd` job: it compiles the game, ~4 min)
    python3 harness/launcher-native-clip.py compose <stage folder> <out.avif>   (queue `media` job)
    python3 harness/launcher-native-clip.py stills <stage folder> <out folder>  (one picture per caption: the layout check)

The stage folder holds `PZ-Optimization-Launcher-Linux` and `home/`, an empty home folder with a private copy of the game under
home/.local/share/Steam/steamapps/common/ProjectZomboid/projectzomboid, so no path or save of this PC is in the picture. `film`
removes the worktrees and the launcher's own data in that home first: GraalVM is downloaded on film, as for a new player.
The screen is the virtual one of launcher-install-gif.py (kwin_wayland --virtual, Xwayland, software GL), at twice the size, so that
`compose` can zoom in. The wait for the compiler is shown faster; the caption says so.
"""
import ctypes, json, os, shutil, signal, subprocess, sys, tempfile, time
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw, ImageFont

S, W, H, FPS, BAR = 2, 1280, 860, 60, 100             # scale of the film, the launcher's size, frames a second, the caption's height
WORKTREES, FROM, CREATE, USE, ROW, CONVERT, PLAY, REST = (353, 73), (376, 801), (974, 756), (876, 356), (880, 740), (939, 660), (1119, 790), (640, 460)
STATUS = (560, 739)
WAIT_S = 6.0                                          # seconds on screen for the compiler
FONT = Path(__file__).resolve().parent.parent / "launcher/resources/fonts/MartianMono-sWdRg.ttf"
WHITE, GREY, LINE = (240, 240, 244), (190, 190, 196), (60, 60, 66)

def film(stage):
    home = stage / "home"
    for d in ("PZWorktrees", ".local/share/pzopt-launcher"): shutil.rmtree(home / d, ignore_errors=True)
    tmp = Path(tempfile.mkdtemp(prefix="film-", dir=stage)); run_dir = tmp / "run"; run_dir.mkdir(mode=0o700)
    drop = ("DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY", "DBUS_SESSION_BUS_ADDRESS", "XDG_DATA_HOME", "XDG_CONFIG_HOME", "JAVA_HOME", "GRAALVM_HOME")
    base = {k: v for k, v in os.environ.items() if k not in drop}
    base.update(HOME=str(home), XDG_RUNTIME_DIR=str(run_dir), LIBGL_ALWAYS_SOFTWARE="1", __GLX_VENDOR_LIBRARY_NAME="mesa",
                XCURSOR_THEME="breeze_cursors", XCURSOR_SIZE=str(28 * S), XDG_SESSION_TYPE="x11")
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
    pos = REST
    def move(to, secs):
        nonlocal pos
        a, t0 = pos, time.time()
        while (t := (time.time() - t0) / secs) < 1:
            e = t * t * (3 - 2 * t)
            x("mousemove", round((a[0] + (to[0] - a[0]) * e) * S), round((a[1] + (to[1] - a[1]) * e) * S)); time.sleep(0.004)
        x("mousemove", to[0] * S, to[1] * S); pos = to
    marks = {}
    def click(name, at, secs=0.8, rest=0.35):
        marks[name + ".go"] = now(); move(at, secs); time.sleep(rest)
        marks[name] = now(); x("mousedown", 1); time.sleep(0.08); x("mouseup", 1)
    ok = False
    try:
        start(["kwin_wayland", "--virtual", "--width", str(W * S), "--height", str(H * S), "--socket", "clip-0", "--no-lockscreen", "--no-global-shortcuts"], "kwin")
        until("kwin", lambda: (run_dir / "clip-0").exists(), 20)
        start(["Xwayland", disp, "-geometry", f"{W * S}x{H * S}", "-shm", "-ac", "-noreset"], "xwayland", WAYLAND_DISPLAY="clip-0")
        until("Xwayland", lambda: x("getdisplaygeometry") == f"{W * S} {H * S}", 20)
        os.environ.update(XCURSOR_THEME=base["XCURSOR_THEME"], XCURSOR_SIZE=base["XCURSOR_SIZE"])
        l = ctypes.CDLL("libX11.so.6")                # the bare X server's pointer is a cross: the arrow a desktop has
        l.XOpenDisplay.restype = ctypes.c_void_p; l.XDefaultRootWindow.restype = l.XCreateFontCursor.restype = ctypes.c_ulong
        l.XDefaultRootWindow.argtypes = l.XCloseDisplay.argtypes = [ctypes.c_void_p]
        l.XCreateFontCursor.argtypes = [ctypes.c_void_p, ctypes.c_uint]; l.XDefineCursor.argtypes = [ctypes.c_void_p, ctypes.c_ulong, ctypes.c_ulong]
        d = l.XOpenDisplay(disp.encode()); l.XDefineCursor(d, l.XDefaultRootWindow(d), l.XCreateFontCursor(d, 68)); l.XCloseDisplay(d)
        x("mousemove", REST[0] * S, REST[1] * S)
        app = start([str(stage / "PZ-Optimization-Launcher-Linux"), "--no-games", "--size", f"{W * S}x{H * S}", "--scale", str(S)], "launcher", DISPLAY=disp, JAVA_TOOL_OPTIONS=f"-Duser.home={home}")
        until("the launcher's window", lambda: x("search", "--name", "PZ Optimization"), 40)
        win = x("search", "--name", "PZ Optimization").split()[0]
        x("windowmove", win, 0, 0); x("windowfocus", win); time.sleep(7)
        raw = tmp / "raw.mkv"
        ff = start(["ffmpeg", "-y", "-v", "error", "-f", "x11grab", "-draw_mouse", "1", "-framerate", str(FPS), "-video_size", f"{W * S}x{H * S}", "-i", disp,
                    "-c:v", "libx264rgb", "-preset", "ultrafast", "-qp", "0", "-g", "60", str(raw)], "ffmpeg")
        until("ffmpeg", lambda: raw.exists() and raw.stat().st_size > 0, 20)
        t0 = time.time()
        def now(): return time.time() - t0
        time.sleep(2.5)
        click("worktrees", WORKTREES); time.sleep(1.2)
        click("from", FROM); time.sleep(1.4)
        click("create", CREATE, 0.9)
        tree = home / "PZWorktrees/42.23"
        until("the worktree", lambda: (tree / "worktree.properties").exists() and (tree / "game/projectzomboid.jar").exists(), 60)
        time.sleep(1.8); marks["created"] = now()
        click("use", USE); time.sleep(1.0)
        click("row", ROW); time.sleep(3.6)
        click("convert", CONVERT); time.sleep(0.6); move(REST, 0.6)
        log = tree / "native-logs/build.log"
        def converted():                              # software GL at this size starves the compiler: the window draws a quarter of the time
            os.kill(app.pid, signal.SIGSTOP); time.sleep(0.9); os.kill(app.pid, signal.SIGCONT); time.sleep(0.25)
            return log.exists() and any(t in log.read_text(errors="replace") for t in ("\ndone in", "failed", "cancelled"))
        time.sleep(1.0); until("the image", converted, 900)
        time.sleep(0.4); marks["done"] = now()
        print(log.read_text(errors="replace").splitlines()[-1], (tree / "native").exists())
        time.sleep(1.2); marks["status.go"] = now(); move(STATUS, 0.8); time.sleep(2.4)
        marks["play.go"] = now(); move(PLAY, 0.9); time.sleep(3.0); marks["end"] = now()
        ff.stdin.write(b"q"); ff.stdin.flush(); ff.wait(60)
        (stage / "marks.json").write_text(json.dumps(marks, indent=1)); os.replace(raw, stage / "raw.mkv")
        print(json.dumps(marks)); ok = True
    finally:
        for p in procs:
            try: os.kill(p.pid, signal.SIGCONT)
            except ProcessLookupError: pass
        for p in reversed(procs):                     # only what this script started
            try: os.killpg(p.pid, signal.SIGTERM)
            except ProcessLookupError: pass
        time.sleep(0.5)
        if ok: shutil.rmtree(tmp, ignore_errors=True)
        else: print(f"kept {tmp}")

def plan(m):
    """(from, to, seconds shown) of the film; captions and camera (centre, zoom) by film time."""
    a, b = m["convert"] + 1.4, m["done"]
    cuts = [(0, a, a), (a, b, WAIT_S), (b, m["end"], m["end"] - b)]
    full, low, mid, right = (640, 430, 1.0), (534, 640, 1.45), (640, 430, 1.45), (840, 640, 1.4)
    lines = [(0, "Turn the game into a native image", "For slow PCs with few cores. A fast PC gains nothing.", full),
             (m["worktrees.go"], "1  Open WORKTREES", "The game must be converted as a copy: a worktree.", full),
             (m["from.go"], "2  NEW FROM THIS", "Makes a copy of your game. Your main game stays as it is.", low),
             (m["from"] + 0.25, "3  CREATE", "Mods and saves you tick here come along.", (640, 430, 1.1)),
             (m["create"] + 0.5, "4  USE", "PLAY now starts this copy.", (534, 330, 1.45)),
             (m["use"] + 0.6, "5  CONVERT…", "In the row Native image.", low),
             (m["row"] + 0.25, "6  CONVERT", "The launcher checks your PC first and says what is missing.", mid),
             (m["convert"] + 0.5, "Wait while it compiles", None, full),
             (b, "Done", "PLAY starts the native image. The switch goes back to Java.", low),
             (m["play.go"], "7  PLAY", "After an update of the game, press CONVERT again.", right)]
    return cuts, lines

def font(size, weight, cache={}):
    if (size, weight) not in cache:
        f = ImageFont.truetype(str(FONT), size)
        try: f.set_variation_by_axes([{b"Width": 87, b"Weight": weight}.get(a["name"], a["default"]) for a in f.get_variation_axes()])
        except OSError: pass
        cache[size, weight] = f
    return cache[size, weight]

def frame(im, t, m, lines, speed):
    """The picture at film time [t] from the film's picture [im]."""
    k = max(i for i, l in enumerate(lines) if l[0] <= t)
    at, title, sub, cam = lines[k]
    e = min(1.0, (t - at) / 0.7); e = e * e * (3 - 2 * e)
    old = lines[k - 1][3] if k else cam
    cx, cy, z = (o + (n - o) * e for o, n in zip(old, cam))
    w, h = W / z, H / z
    x0, y0 = min(max(cx - w / 2, 0), W - w), min(max(cy - h / 2, 0), H - h)
    out = Image.new("RGB", (W, H + BAR), "black")
    out.paste(im.resize((W, H), Image.LANCZOS, box=(x0 * S, y0 * S, (x0 + w) * S, (y0 + h) * S)), (0, 0))
    d = ImageDraw.Draw(out)
    d.line((0, H, W, H), fill=LINE, width=2)
    if sub is None: sub = f"{speed * WAIT_S / 60:.0f} minutes on this fast PC, about 18 on a laptop with 4 cores. Shown {speed:.0f}x faster."
    c = lambda col: tuple(int(v * min(1.0, 0.25 + 0.75 * e)) for v in col)
    d.text((32, H + 45), title, font=font(29, 500), fill=c(WHITE), anchor="ls")
    d.text((32, H + 79), sub, font=font(19, 400), fill=c(GREY), anchor="ls")
    return out

def grab(raw, start, secs, n):
    """[n] pictures spread evenly over [secs] seconds of the film from [start]."""
    p = subprocess.Popen(["ffmpeg", "-v", "error", "-ss", f"{start:.4f}", "-t", f"{secs:.4f}", "-i", str(raw), "-vf", f"fps={n / secs:.6f}", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], stdout=subprocess.PIPE)
    size = W * S * H * S * 3; im = None
    for _ in range(n):
        b = p.stdout.read(size)
        if len(b) == size: im = Image.frombuffer("RGB", (W * S, H * S), b, "raw", "RGB", 0, 1)
        yield im                                      # the last one again when the film ends a frame early
    p.stdout.close(); p.wait()

def lag(raw, m):
    """ffmpeg starts to record before the marks' clock does: the seconds from the first click to the page it opens, less its redraw."""
    w, h = 160, 108
    p = subprocess.run(["ffmpeg", "-v", "error", "-ss", str(m["worktrees"]), "-t", "4", "-i", str(raw), "-vf", f"scale={w}:{h}:flags=area,format=gray", "-f", "rawvideo", "-"], stdout=subprocess.PIPE, check=True).stdout
    f = [Image.frombytes("L", (w, h), p[i:i + w * h]) for i in range(0, len(p) - w * h + 1, w * h)]
    return next(i for i in range(1, len(f)) if sum(ImageChops.difference(f[i], f[i - 1]).getdata()) / (w * h) > 2) / FPS - 0.05

def main():
    what, stage = sys.argv[1], Path(sys.argv[2]).resolve()
    if what == "film": return film(stage)
    m = json.loads((stage / "marks.json").read_text()); raw = stage / "raw.mkv"
    d = lag(raw, m); m = {k: v + d for k, v in m.items()}
    length = float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(raw)]))
    m["end"] = min(m["end"], length - 0.05); cuts, lines = plan(m)
    start = m["worktrees.go"] - 2.2; cuts[0] = (start, cuts[0][1], cuts[0][1] - start)
    wait = cuts[1]; speed = (wait[1] - wait[0]) / wait[2]; out = Path(sys.argv[3])
    if what == "stills":
        for i, l in enumerate(lines):
            t = min((lines[i + 1][0] if i + 1 < len(lines) else m["end"]) - 0.1, m["end"] - 0.2)
            frame(next(grab(raw, t, 1 / FPS, 1)), t, m, lines, speed).save(out / f"{i}.png")
        return
    enc = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H + BAR}", "-r", str(FPS), "-i", "-",
        "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p10le", "-c:v", "libsvtav1", "-preset", "4", "-crf", "30",
        "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709", "-loop", "0", "-f", "avif", str(out)], stdin=subprocess.PIPE)
    total = 0
    for a, b, secs in cuts:
        n = round(secs * FPS); total += n
        for i, im in enumerate(grab(raw, a, b - a, n)): enc.stdin.write(frame(im, a + (b - a) * i / n, m, lines, speed).tobytes())
    enc.stdin.close(); assert enc.wait() == 0
    print(f"wrote {out}: {total / FPS:.1f} s, {out.stat().st_size / 1e6:.2f} MB, lag {d:.2f} s, wait shown {speed:.0f}x faster")

main()
