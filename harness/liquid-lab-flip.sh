#!/usr/bin/env bash
# The offline lab on the flip's GPU (AMD, Mesa): liquid-lab-flip.sh key=value... ; prints the lab's numbers, picture in /tmp/lab-flip.png.
# Several variants in one call: separate their arguments with --. LAB_NAME=<own name> when several sessions use the laptop: every path on both
# machines carries it (picture then in /tmp/<name>-flip.png).
cd "$(dirname "$0")/.." || exit 1
harness/liquid-lab.sh compile-only >/dev/null 2>&1
N="${LAB_NAME:-lab}" K="${FLIP_SSH_OPTS:-}" H="${FLIP_HOST:?user@host of the laptop}"
rsync -a --delete -e "ssh $K" build/lab/ $H:liquid-$N/
printf '%s\n' "$*" | sed 's/ -- /\n/g' > /tmp/$N-flip.args
rsync -a -e "ssh $K" /tmp/$N-flip.args $H:liquid-$N.args
ssh ${K} "$H" "N=$N bash -s" <<'R'
export $(tr '\0' '\n' < /proc/$(pgrep -o kded6)/environ | grep -E '^(DISPLAY|WAYLAND_DISPLAY|XAUTHORITY|DBUS_SESSION_BUS_ADDRESS|XDG_RUNTIME_DIR|XDG_SESSION_TYPE)=')
G=$HOME/.local/share/Steam/steamapps/common/ProjectZomboid/projectzomboid
rm -f /tmp/$N-flip.png; while read -r a; do echo "-- $a"; $G/jre64/bin/java $(cat $HOME/liquid-lab.java 2>/dev/null) --enable-native-access=ALL-UNNAMED -Dpasses=true -Dpzopt.dev=true -Dpzopt.liquidCars=true -Dpzopt.userOptionsFile=/nonexistent -Dpz="$G" -Dmedia="$G/media" -Djava.library.path="$G/natives:$G/linux64" -cp "$HOME/liquid-$N:$G/projectzomboid.jar" pzopt.LiquidLab /tmp/$N-flip $a 2>&1 < /dev/null | grep -E 'GPU|by pass|us a frame|resid|t=water|t=0|t=2|t=3|t=8|t=1[0-9]|ground t|rror|xception|at pzopt|WARN|Usage'; done < $HOME/liquid-$N.args
R
scp -q $K $H:/tmp/$N-flip.png /tmp/$N-flip.png
