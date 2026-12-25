#!/usr/bin/env bash
# where the GPU's time goes: parts.sh <label> [zoom]: one run, 6 s each: all of it, then without one part after the other (devRealTrees 1-4), with models in place of the outlines (6), then without the trees; parts.py <run> reads it; MACHINE=flip|mac
SEC=58 PROGRESS="${PROGRESS:-3/3: cost, part by part}" exec "$(dirname "$0")/cost.sh" "$1" "${2:-1}" --flag "live_set=realTrees=true@4,devRealTrees=1@10,devRealTrees=2@16,devRealTrees=3@22,devRealTrees=4@28,devRealTrees=6@34,devRealTrees=0@40,realTrees=false@46"
