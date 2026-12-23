#!/usr/bin/env bash
# look.sh out.png <px> key... : card_sheet.py in two columns, two views (VIEWS, LOD as there)
T=$HOME/pzopt-wt/real-hair-tool; H=$(cd "$(dirname "$0")" && pwd); O=$1; S=$2; shift 2
export VIEWS=${VIEWS:--40:28,150:28}
systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 taskset -c 6,7,14,15 "$T/venv/bin/python" "$H/card_sheet.py" "$O" "$T/run/strands.png" "$S" "$@" 2>&1 | tail -2
"$T/venv/bin/python" - "$O" "$S" <<'P'
import sys
from PIL import Image
i=Image.open(sys.argv[1]); w,h=i.size; z=int(sys.argv[2]); z = z if z>=200 else z*(300//z); r=h//(h//z) if h>=z else h; n=round(h/r); a=(n+1)//2; o=Image.new("RGB",(w*2,a*r)); o.paste(i.crop((0,0,w,a*r)),(0,0)); o.paste(i.crop((0,a*r,w,h)),(w,0)); o.save(sys.argv[1]); print(o.size)
P
