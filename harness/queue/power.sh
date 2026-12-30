# harness/queue/power.sh - sourced by harness/queue.sh: the APU power cap of a laptop, over ssh (2026-12-30).
#
#   harness/queue.sh submit run --machine flip --power <cap> ...   the cap of one job: set right before its run, the one before it put back after
#   harness/queue.sh power <machine> [<cap>]                       show it, or change it now (stays; refused while a job runs there)
#
# <cap>: a preset of the Quick Settings widget (8, 10, 12, 15, 20), its three sliders as sustained/slow/fast W (15/15/20), or stock.
# The same root helper as the widget (machines.conf powercap=), so the widget shows what is set here. It is started with pkexec: the laptop's
# polkit rule has to allow `powercap set` / `powercap stock` to ssh sessions too, else the job fails before its run (never a run at another cap).

power_value() { # <machine> <cap>: "S/L/F" or "stock"; dies on anything the helper would refuse
  local m="$1" v="$2" p max s l f ms ml mf names
  [[ -n "$(mcfg "$m" powercap)" ]] || die "--power: $m has no power cap helper (powercap= in $MACHINES_CONF)"
  [[ "$v" != stock ]] || { echo stock; return; }
  names=$(mcfg "$m" power_presets)
  for p in $names; do [[ "${p%%=*}" != "$v" ]] || v="${p#*=}"; done
  [[ "$v" =~ ^([1-9][0-9]?)/([1-9][0-9]?)/([1-9][0-9]?)$ ]] || die "power cap '$v' on $m: a preset ($(sed -E 's/=[^ ]*//g; s/ /, /g' <<<"$names")), sustained/slow/fast in W (15/15/20) or stock"
  s=${BASH_REMATCH[1]} l=${BASH_REMATCH[2]} f=${BASH_REMATCH[3]}
  max=$(mcfg "$m" power_max 28/45/55); IFS=/ read -r ms ml mf <<<"$max"
  (( s >= 4 && s <= l && l <= f )) || die "power cap $v: at least 4 W, and sustained <= slow <= fast"
  (( s <= ms && l <= ml && f <= mf )) || die "power cap $v: over the stock limits of $m ($max W)"
  echo "$v"
}

power_ready() { # <machine>: its worker knows power= (one from an older checkout would run the job at whatever cap is set)
  worker_alive "$1" || return 0
  [[ "$(cat "$Q/worker-$1.power" 2>/dev/null)" == "$(cat "$Q/worker-$1.pid" 2>/dev/null)" ]]
}

power_script() { # <machine>: bash for the laptop. Values there are the helper's "sustained fast slow" in mW, or stock
  printf 'pw_helper=%q\n' "$(mcfg "$1" powercap)"
  cat <<'R'
pw_now() { cat /run/powercap/limits 2>/dev/null || echo stock; }
pw_text() { if [ "$1" = stock ]; then echo stock; else set -- $1; echo "$(($1 / 1000))/$(($3 / 1000))/$(($2 / 1000)) W"; fi; }
pw_set() { # <value>; checked by reading it back
  local out
  if [ "$1" = stock ]; then out=$(pkexec "$pw_helper" stock 2>&1 </dev/null)
  else set -- "$1" $1; out=$(pkexec "$pw_helper" set $(($2 / 1000)) $(($3 / 1000)) $(($4 / 1000)) 2>&1 </dev/null); fi
  [ $? = 0 ] && [ "$(pw_now)" = "$1" ] && return 0
  echo "queue: power cap $(pw_text "$1") not set, it is $(pw_text "$(pw_now)"): $out" >&2
  case "$out" in *[Aa]uthoriz*) echo "queue: polkit refuses powercap to ssh sessions here: update /etc/polkit-1/rules.d/50-powercap.rules" >&2 ;; esac
  return 1
}
pw_restore() { # after the run; also when the ssh connection is gone, so no write may end it
  trap '' PIPE
  if [ "$(pw_now)" != "$pw_want" ]; then echo "queue: power cap was changed during the run to $(pw_text "$(pw_now)"); left like that, the run is not at $(pw_text "$pw_want")"
  elif [ "$pw_before" != "$pw_want" ]; then pw_set "$pw_before" && echo "queue: power cap back to $(pw_text "$pw_before")"; fi
}
pw_job() { # <value>: for the rest of this script
  pw_before=$(pw_now); pw_want=$1
  trap pw_restore EXIT; trap 'exit 143' HUP INT TERM
  pw_set "$pw_want" || { trap - EXIT; exit 1; }
  echo "queue: power cap $(pw_text "$pw_want") for this run (before: $(pw_text "$pw_before"))"
}
R
}
power_raw() { # S/L/F or stock -> the helper's value
  local s l f; [[ "$1" != stock ]] || { echo stock; return; }
  IFS=/ read -r s l f <<<"$1"; echo "${s}000 ${f}000 ${l}000"
}

power_cmd() { # <machine> [<cap>]
  local m="${1:-}" v d
  [[ -n "$m" ]] && is_machine "$m" || die "power <machine> [<preset>|<sustained>/<slow>/<fast>|stock]"
  [[ -n "$(mcfg "$m" powercap)" ]] || die "$m has no power cap helper (powercap= in $MACHINES_CONF)"
  if [[ -n "${2:-}" ]]; then
    v=$(power_value "$m" "$2") || exit 2
    for d in $(with_status running); do
      [[ "$(jget "$d" machine)" != "$m" ]] || die "job $(job_id "$d") runs on $m; a change now would spoil it (submit run --power sets the cap of one job)"
    done
  fi
  { power_script "$m"
    [[ -z "${2:-}" ]] || printf 'pw_set %q || exit 1\n' "$(power_raw "$v")"
    echo 'echo "power cap: $(pw_text "$(pw_now)")"'
  } | mssh "$m" bash -s
  local rc=$?
  [[ -n "${2:-}" ]] || echo "presets (sustained/slow/fast W): $(mcfg "$m" power_presets), stock $(mcfg "$m" power_max)"
  return $rc
}
