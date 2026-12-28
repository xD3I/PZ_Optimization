#!/usr/bin/env bash
# harness/queue/native.sh [--check|--sum] - builds harness/queue/pzq.cpp into build/native-tools/pzq of this checkout (2 s, one core, low priority).
#
# queue.sh starts it in the background when its fast path finds no binary or an old one, and does the command itself meanwhile. No compiler, macOS
# or PZOPT_NO_NATIVE=1: the script does everything, as before. pzq.cpp repeats rules of order.py, list.py and the functions of queue.sh named
# below: when one of them changed and pzq.cpp's "mirrors:" sum did not, it is NOT built, so the changed script decides alone.
#   --sum     the sum of the mirrored code as it is now (goes into pzq.cpp once `tests/native/parity.py queue` agrees)
#   --check   says whether the binary is the current one, exit 0 = yes
set -uo pipefail
export LC_ALL=C
R="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT="$R/build/native-tools"; BIN="$OUT/pzq"; OFF="$OUT/pzq.off"
DEPS=(harness/queue/pzq.cpp harness/queue/order.py harness/queue/list.py harness/queue.sh harness/queue/native.sh)   # the order current() in pzq.cpp reads them
MIRRORED='jget|status_of|with_status|job_id|find_job|next_id|argv_of|job_sig|default_size|history_size|estimate_size|session_id|session_machine|session_name|session_set|oneline|machines|mcfg|is_machine|is_local|mstate|alive|worker_alive|monitor_alive|sanitize|submit|submit_tail|next_cmd|session_cmd|suggest_cmd|list|machines_cmd|status_cmd|events_cmd'

sum() {
  { cat "$R/harness/queue/order.py" "$R/harness/queue/list.py"
    awk -v names="^($MIRRORED)$" '/^[a-z_]+\(\)/ { n = $0; sub(/\(.*/, "", n); on = n ~ names } /^# ---|^case / { on = 0 } on; /^}/ { on = 0 }' "$R/harness/queue.sh"
    grep -E '^  (result|events|status|next|list\|ls)\)' "$R/harness/queue.sh"; } | sha256sum | cut -c1-16
}
seen() { local f; for f in "${DEPS[@]}"; do stat -c '%s %.9Y' "$R/$f"; done | tr '\n' ';'; }

case "${1:-}" in
  --sum) sum; exit ;;
  --check) [[ -x "$BIN" ]] && PZQ_NATIVE= "$BIN" "$R/harness/queue.sh" current && { echo "native client: current"; exit 0; }
    echo "native client: not in use$( [[ -f "$OFF" ]] && echo ": $(tail -1 "$OFF")")"; exit 1 ;;
esac
[[ "${PZOPT_NO_NATIVE:-}" != 1 && "$(uname -s)" == Linux ]] || exit 0
mkdir -p "$OUT"
exec 9>"$OUT/pzq.lock"; flock -n 9 || { [[ -t 1 ]] && echo "another build is running"; flock 9; }
s=$(seen)
[[ -x "$BIN" ]] && "$0" --check >/dev/null && exit 0
[[ -f "$OFF" && "$(head -1 "$OFF")" == "$s" ]] && { tail -1 "$OFF"; exit 1; }   # tried with these files already
off() { printf '%s\n%s\n' "$s" "$1" > "$OFF"; rm -f "$BIN"; echo "$1"; exit 1; }
want=$(sum); have=$(sed -n 's#^// mirrors: ##p' "$R/harness/queue/pzq.cpp" | head -1)
[[ "$want" == "$have" ]] || off "order.py, list.py or queue.sh changed and pzq.cpp did not follow (sum $want, pzq.cpp says $have): port the change, tests/native/parity.py queue, then harness/queue/native.sh --sum"
CXX=$(command -v g++ || command -v clang++) || off "no C++ compiler"
flags=(-O2 -Wall -Wextra -std=c++20 -ffp-contract=off -pthread "-DPZQ_DEPS=\"$s\"")
t="$BIN.new$$"; trap 'rm -f "$t"' EXIT
log=$("$CXX" "${flags[@]}" -static -o "$t" "$R/harness/queue/pzq.cpp" 2>&1) || log=$("$CXX" "${flags[@]}" -o "$t" "$R/harness/queue/pzq.cpp" 2>&1) || off "pzq.cpp does not compile: $(head -3 <<<"$log" | tr '\n' ' ')"
[[ -z "$log" ]] || echo "$log"
sync "$t"; mv -f "$t" "$BIN"; rm -f "$OFF"; echo "built $BIN"
