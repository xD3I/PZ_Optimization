#!/bin/bash
# submits the numbered batches given as arguments to the run queue
cd /home/diegov/pzopt-wt/loops
declare -A B=(
 [b1]='lb\.(Trav\.(arr|al)_|Cold|Huge|Grid|Flood)' [b2]='lb\.(Trav\.(stack|cow|linked|intrusive|deque|hm|lhm|ihm|hs|lhs|tm|chm|trove|prim)_|TravPoly)'
 [b3]='lb\.(FindLin|Vec)\.' [b4]='lb\.(FindConst|Body|Num)\.' [b5]='lb\.(Rem|RemOne|Look)\.' [b6]='lb\.(Sorts|Agg)\.' [b7]='lb\.(Spatial|Calls)\.' [b8]='lb\.(NumN|Str|Rec)\.')
i=0; for b in "$@"; do i=$((i+1)); n=(); [ $i = 1 ] && [ -z "$NONAME" ] && n=(--name "loop structure benchmarks")
harness/queue.sh submit cmd --machine desktop --size 540 "${n[@]}" --intent "JMH micro-benchmarks of Java loop and lookup structures on the game's JVM ($b of 8): decides which loop rewrites are worth doing" --progress "suite written and checked, measuring batch $b of b1..b8" --label "loopbench-$b" -- tools/loopbench/run.sh "$b" "${B[$b]}" 2>&1 | tail -3; done
