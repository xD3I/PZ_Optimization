"""Levels of a `--flag sound_fix=true --record --record-audio game` run (pzopt.SoundFixRig) round its console lines.
usage: python3 -I fixrun.py <run dir>..."""
import os, re, subprocess, sys
import numpy as np
F = 48000
def db(x): return 20 * np.log10(max(float(x), 1e-6))
for R in sys.argv[1:]:
    v = R + '/recording.mp4'
    dur = float(subprocess.run(['ffprobe', '-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', v], capture_output=True, text=True).stdout)
    t0 = os.stat(v).st_mtime - dur
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-i', v, '-vn', '-ac', '2', '-ar', str(F), '-f', 'f32le', '-'], capture_output=True).stdout
    a = np.frombuffer(raw, np.float32).reshape(-1, 2)
    L = [(m[1], int(m[2]) / 1000 - t0) for m in re.finditer(r'sound fix: (.*?) epoch_ms=(\d+)', open(R + '/console.txt', errors='replace').read())]
    def rms(t, s): w = a[max(0, int(t * F)):int((t + s) * F)]; return np.sqrt((w ** 2).mean(0)) if len(w) else np.zeros(2)
    print('==', os.path.basename(R), f'{dur:.1f} s, {len(L)} lines')
    for n, t in L:
        if n.startswith('radio d'):
            if re.search(r'distance \d+\.\d\d', n) and int(t * 4) % 4 == 0: r = rms(t, 1); print(f'  {t:6.2f} {n:44} L {db(r[0]):6.1f} R {db(r[1]):6.1f}')
        elif n.startswith('door') and ' at ' not in n:
            b = rms(t - .4, .3); pk = max((rms(t + k * .05, .1) for k in range(28)), key=lambda r: r.sum())
            print(f'  {t:6.2f} {n:44} L {db(pk[0]):6.1f} R {db(pk[1]):6.1f}  before L {db(b[0]):6.1f} R {db(b[1]):6.1f}')
        else: print(f'  {t:6.2f} {n}')
        if n == 'panic':
            w = a[int((t + 2) * F):int((t + 10) * F)].sum(1); k = F // 100
            e = np.sqrt(np.convolve(w ** 2, np.ones(k) / k, 'same')[::k])
            lo = np.convolve(e, np.ones(5) / 5, 'same'); th = lo.mean() + lo.std() * .7
            print(f'         panic 2-10 s: rms {db(np.sqrt((w ** 2).mean())):.1f} dB, beats (upward crossings) {int(((lo[1:] > th) & (lo[:-1] <= th)).sum())}')
