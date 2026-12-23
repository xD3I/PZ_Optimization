#!/usr/bin/env bash
# every style's cards and the strand picture into src/media/ui/pzopt/hair (2-3 min; the card models are kept in the tool folder by the code's hash)
T=$HOME/pzopt-wt/real-hair-tool; H=$(cd "$(dirname "$0")" && pwd)
cd "$HOME" && systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 taskset -c 6,7,14,15 "$T/venv/bin/python" "$H/pack.py" "$T/groom" "$T/run/strands.png" "$H/../../src/media/ui/pzopt/hair" | tail -1
