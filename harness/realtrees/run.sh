#!/usr/bin/env bash
# The whole asset pipeline: run.sh WORK UPSTREAM VENV_PYTHON [species ...]   (WORK/out/{trees,treeart}.bin -> src/media/ui/pzopt/trees)
set -e; H=$(cd "$(dirname "$0")" && pwd); W=$1; U=$2; P=$3; shift 3; cd "$W"
[ -f sprites/measure.json ] || "$P" "$H/sprites.py" sprites
node "$H/grow.mjs" "$U" sprites/measure.json grown "$@" | grep -v '^$'
"$P" "$H/pack.py" . out "$@"
