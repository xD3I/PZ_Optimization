#!/usr/bin/env bash
# world.sh out.png <mm a pixel: 2.7 = zoom 0.25, 5.3 = 0.5, 10.7 = 1> <lod> key... : world.py on this machine's spare cores (SUB=NAME=value,... tries a constant of the shader)
T=$HOME/pzopt-wt/real-hair-tool; H=$(cd "$(dirname "$0")" && pwd); O=$1 M=$2 L=$3; shift 3
exec systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ${SUB:+--setenv=SUB="$SUB"} ${SUBJ:+--setenv=SUBJ="$SUBJ"} ${LIGHT:+--setenv=LIGHT="$LIGHT"} ${TINT:+--setenv=TINT="$TINT"} taskset -c 6,7,14,15 "$T/venv/bin/python" "$H/world.py" "$O" "$M" "$L" "$T/run/strands.png" "$@"
