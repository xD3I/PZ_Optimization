#!/usr/bin/env python3
"""Two recordings of one path drive side by side, aligned on the route start: the whole pictures at half size on top, the middle of
each at 1:1 below. AV1 10-bit PQ / BT.2020 like the captures.
Usage: storm-sbs.py <run dir old> <run dir new> <out.mp4> [seconds]"""
import importlib.util, re, subprocess, sys
import numpy as np
A, B, OUT = sys.argv[1:4]; DUR = float(sys.argv[4]) if len(sys.argv) > 4 else 40
sys.path.insert(0, 'harness')
sp = importlib.util.spec_from_file_location('st', 'harness/showcase-times.py'); st = importlib.util.module_from_spec(sp); sp.loader.exec_module(st)

def start(d, fps=60):
    """Route start in the recording: the first sustained pan near route_start_epoch - launch_epoch."""
    o, s = st.kv(d + '/run.opts'), st.kv(d + '/pzopt-schedule.out')
    e = int(s['route_start_epoch_ms']) / 1000 - int(o['launch_epoch'])
    t0 = max(0.0, e - 3)
    f = st.frames(d + '/recording.mp4', t0, 8.0, fps, 96, 40)
    m = np.abs(np.diff(f.astype(np.float32), axis=0)).mean(axis=(1, 2))
    k = np.convolve(np.minimum(m, 3), np.ones(fps // 4) / (fps // 4), 'same')
    for i in range(len(k) - fps):
        if t0 + i / fps > e - 2 and (k[i:i + fps] > 0.5).all():
            print(d, 'epoch estimate %.2f s, picture moves at %.2f s' % (e, t0 + i / fps)); return t0 + i / fps
    print(d, 'no sustained motion found, using the epoch estimate %.2f s' % e); return e

def fps(d):
    t = subprocess.run(['python3', 'harness/analyze.py', d], capture_output=True, text=True).stdout
    t = t[t.index('overlay:'):]
    return '%s fps mean   p99 %s ms' % (re.search(r'([\d.]+) fps mean', t).group(1), re.search(r'p99 ([\d.]+)ms', t).group(1))

a, b = start(A) - 1, start(B) - 1
font = subprocess.run(['fc-match', '-f', '%{file}', 'DejaVu Sans:bold'], capture_output=True, text=True).stdout
def pane(i, name, d):
    t = lambda s, y, n: f"drawtext=fontfile={font}:fontsize={n}:fontcolor=0xb4b4b8:x=24:y={y}:text='{s}'"
    return (f"[{i}:v]format=yuv420p10le,split[f{i}][c{i}];[f{i}]scale=2560:1080:flags=lanczos,pad=2560:1160:0:80:black,"
            f"{t(name + '     ' + fps(d), 22, 38)}[t{i}];[c{i}]crop=2560:1080:1280:540,pad=2560:1130:0:50:black,"
            f"{t('the middle of the same picture at full resolution', 10, 28)}[d{i}];[t{i}][d{i}]vstack[p{i}]")
g = ';'.join([pane(0, 'OLD  (both settings off)', A), pane(1, 'NEW  (cloudFlatten + screenLean)', B),
    '[p0][p1]hstack,drawbox=x=2558:y=0:w=4:h=ih:color=black:t=fill,setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc:range=tv'])
subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-ss', f'{a:.3f}', '-t', str(DUR), '-i', A + '/recording.mp4', '-ss', f'{b:.3f}', '-t', str(DUR),
    '-i', B + '/recording.mp4', '-filter_complex', g, '-c:v', 'av1_nvenc', '-preset', 'p7', '-tune', 'hq', '-rc', 'vbr', '-cq', '20', '-b:v', '0', '-maxrate', '160M',
    '-bufsize', '320M', '-pix_fmt', 'p010le', '-color_primaries', 'bt2020', '-color_trc', 'smpte2084', '-colorspace', 'bt2020nc', '-color_range', 'tv',
    '-movflags', '+faststart+write_colr', '-r', '60', '-an', OUT], check=True)
