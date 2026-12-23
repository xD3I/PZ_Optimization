#!/bin/bash
# dbg.sh out.png key[:yaw:pitch]... : one key a row at 150 and 600 px (whole, cap, cards)
T=~/pzopt-wt/real-hair-tool; here=$(dirname "$0"); out=$1; shift; i=0; fs=()
for k in "$@"; do IFS=: read -r key y p <<<"$k"; for s in 150 600; do i=$((i+1)); "$T/venv/bin/python" "$here/dbg.py" "$key" "$T/run/_$i.png" $s ${y:--55} ${p:-28} || exit 1; fs+=("$T/run/_$i.png"); done; done
"$T/venv/bin/python" - "$out" "${fs[@]}" <<'PY'
import sys
from PIL import Image
I=[Image.open(f).resize((1200,400)) for f in sys.argv[2:]]; c=Image.new('RGB',(1200,400*len(I)))
for i,a in enumerate(I): c.paste(a,(0,400*i))
c.save(sys.argv[1])
PY
