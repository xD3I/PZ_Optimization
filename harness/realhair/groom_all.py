"""groom_all.py <mesh-2-hair dir> <work dir> [name filter]: prep.py + groom.ts for every style (4 at a time)"""
import json, os, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
HERE = os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0, HERE)
import styles, prep


def one(s):
    k, f, g, kind, name = s
    out = os.path.join(sys.argv[2], k.replace("/", "_"))
    subprocess.run([sys.executable, os.path.join(HERE, "prep.py"), f, "f" if g == "f" else "m", kind, out + ".in.json"], check=True, stdout=subprocess.DEVNULL)
    r = subprocess.run(["bun", os.path.join(HERE, "groom.ts"), sys.argv[1], out + ".in.json", out, json.dumps(styles.config(name, g, kind))], capture_output=True, text=True)
    os.remove(out + ".in.json")
    return (r.stdout.strip() or "FAILED " + k + r.stderr[-300:]).replace(sys.argv[2] + "/", "")


todo = [s for s in styles.styles() if len(sys.argv) < 4 or any(q.lower() in (s[0] + " " + s[4]).lower() for q in sys.argv[3].split(","))]
os.makedirs(sys.argv[2], exist_ok=True)
with ThreadPoolExecutor(4) as ex:
    for line in ex.map(one, todo):
        print(line, flush=True)
