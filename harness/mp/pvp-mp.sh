#!/bin/bash
# One player shoots another in multiplayer (pzopt.PvpRig, liquidBlood + liquidBodies, 2026-12-23): a STOCK dedicated server and
# two optimized clients on this PC. Desktop only, through the queue, with the tree to test installed in the game dir:
#   harness/queue.sh submit mp|cmd --install opt --label <label> ... -- harness/mp/pvp-mp.sh <label> [start_in=90] [seconds=60]
# Server: a hardlinked copy of the game dir without any pzopt file (made anew each time, pzsrv-pvp beside the game), its world in
#   build/pvp/server, unit pzsrv-pvp, PVP on, the safety system off, no zombies. The other rigs' servers (same port) must not run.
# Client 1 "admin" (harness/run.sh) is the shooter, the server hands it a pistol; client 2 "player2" (a plain JVM, its user dir
# build/pvp/client2) stands PVP_DIST (3) squares east. PVP_KILL=true: it is shot until it is dead. PVP_LIQUID2=false: client 2 without the liquid.
# Results in client 1's run folder: console.txt, client2-console.txt, server-stdout.txt, shooter-NN-{a,b,c}.png, victim-NN-*.png.
set -u
cd "$(dirname "$0")/../.."
label="${1:?label}"; start_in="${2:-90}"; seconds="${3:-60}"
GAMES=/games/steamapps/common/ProjectZomboid; PZ_DIR=$GAMES/projectzomboid; DST=$GAMES/pzsrv-pvp
W="$PWD/build/pvp"; H="$W/server"; C2="$W/client2"; CMDS="$W/server-cmds.txt"; UNIT=pzsrv-pvp; NAME=pzoptpvp
X=8002; Y=11204; dist="${PVP_DIST:-3}"
liquid=(liquidBlood=true "liquidBodies=true"); liquid2=(liquidBlood="${PVP_LIQUID2:-true}" liquidBodies="${PVP_LIQUID2:-true}")
scripts/pzopt.sh status 2>/dev/null | grep -q '^installed: *yes' || { echo "pzopt is not installed in the game dir (submit with --install opt)"; exit 1; }
for u in pzsrv pzsrv-loops; do
  systemctl --user is-active "$u.service" 2>/dev/null | grep -q '^active' && { echo "the server $u.service is running (same port): stop it first"; exit 1; }
done
mkdir -p "$W"; : > "$W/no-options.ini"

# the stock server
rm -rf "$DST"; cp -al "$PZ_DIR" "$DST" || exit 1
( cd "$DST" || exit 1
  awk '!/^#/{print $1}' pzopt-installed.txt | while IFS= read -r f; do rm -f "./$f"; done
  rm -f pzopt-installed.txt pzopt.properties; rm -rf pzopt media/lua/shared/pzopt media/lua/client/pzopt; rm -f media/shaders/pzopt_*
  find zombie org se pzopt -type d -empty -delete 2>/dev/null
  echo "stock server copy: $(find . -name '*.class' | wc -l) loose class files, $(find media/lua -path '*pzopt*' | wc -l) pzopt lua" )
# run.sh puts this file among the game's own Lua for the time of a run; the server must list it too, or its Lua checksum refuses
# client 2 ("File doesn't exist on the server"; client 1, the admin, is let in all the same)
cp harness/game-lua/pzopt_harness_continue.lua "$DST/media/lua/client/pzopt_harness_continue.lua" || exit 1
srv_start() {
  : > "$CMDS"; mkdir -p "$H"; rm -f "$H/server-stdout.txt"
  systemctl --user reset-failed "$UNIT.service" 2>/dev/null
  systemd-run --user --unit="$UNIT" --collect -p WorkingDirectory="$DST" -E LD_LIBRARY_PATH="$DST/natives:$DST/jre64/lib:$DST" -E LD_PRELOAD=libjsig.so \
    bash -c "tail -f -n0 '$CMDS' | '$DST/jre64/bin/java' -cp './:./projectzomboid.jar' -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED -Xms512m -Xmx2048m -Dzomboid.steam=0 -Dzomboid.znetlog=1 -Djava.library.path=./:./natives/ -XX:-OmitStackTraceInFastThrow zombie/network/GameServer -cachedir='$H' -servername $NAME -adminusername admin -adminpassword pzoptadmin -nosteam > '$H/server-stdout.txt' 2>&1" >/dev/null
  for _ in $(seq 1 90); do
    sleep 2
    grep -q "SERVER STARTED" "$H/server-stdout.txt" 2>/dev/null && { echo "server started"; return 0; }
    grep -q "Server Terminated" "$H/server-stdout.txt" 2>/dev/null && { echo "server terminated"; return 1; }
  done
  echo "no SERVER STARTED after 180 s"; return 1
}
srv_stop() {
  echo quit >> "$CMDS"
  for _ in $(seq 1 30); do sleep 2; systemctl --user is-active "$UNIT.service" | grep -q '^active' || return 0; done
  systemctl --user stop "$UNIT.service"
}
c2pid=""; helper=""
cleanup() {
  [[ -n "$helper" ]] && kill "$helper" 2>/dev/null
  [[ -n "$c2pid" ]] && kill -- "-$c2pid" 2>/dev/null
  rm -f "$PZ_DIR/media/lua/client/pzopt/pzopt_devjoin.lua"
  srv_stop
  rm -rf "$DST"
}
trap cleanup EXIT
INI="$H/Server/$NAME.ini"
if [[ ! -f "$INI" ]]; then
  srv_start || exit 1; srv_stop
  # AntiCheat*: 1..4, 4 = off (0 falls back to the default, and the server then refuses every shot: its copy of the pistol has no rounds)
  sed -i -e 's/^UPnP=.*/UPnP=false/' -e "s/^SpawnPoint=.*/SpawnPoint=$X,$Y,0/" -e 's/^Mods=.*/Mods=/' -e 's/^WorkshopItems=.*/WorkshopItems=/' \
    -e 's/^\(AntiCheat[A-Za-z]*\)=[0-9]*/\1=4/' -e 's/^AntiCheatChecksum=.*/AntiCheatChecksum=2/' -e 's/^PauseEmpty=.*/PauseEmpty=false/' \
    -e 's/^PVP=.*/PVP=true/' -e 's/^SafetySystem=.*/SafetySystem=false/' -e 's/^Public=.*/Public=false/' "$INI"
  sed -i -e 's/^\( *\)Zombies = [0-9]*/\1Zombies = 6/' "$H/Server/${NAME}_SandboxVars.lua"
fi
srv_start || exit 1
grep "^PVP=\|^SafetySystem=\|^SpawnPoint=" "$INI" | tr '\n' ' '; grep -m1 "Zombies = " "$H/Server/${NAME}_SandboxVars.lua"
cp harness/mp/pzopt_devjoin.lua "$PZ_DIR/media/lua/client/pzopt/pzopt_devjoin.lua"

route_start=$(( $(date +%s) + start_in ))
rm -rf "$C2"; mkdir -p "$C2/Zomboid/Lua"; rm -f "$HOME/Zomboid/Screenshots/"pzopt-pvp-*.png
# a copy of the player's own game options (without termsOfServiceVersion the first screen is the licence), in a window
[[ -f "$HOME/Zomboid/options.ini" ]] && { cat "$HOME/Zomboid/options.ini"; echo; } > "$C2/Zomboid/options.ini"
grep -q '^termsOfServiceVersion=' "$C2/Zomboid/options.ini" 2>/dev/null || echo 'termsOfServiceVersion=1' >> "$C2/Zomboid/options.ini"
for kv in fullScreen=false borderless=false width=1600 height=900 focusloss=false; do
  sed -i "/^${kv%%=*}=/d" "$C2/Zomboid/options.ini"; echo "$kv" >> "$C2/Zomboid/options.ini"
done
speed=$(awk "BEGIN{print 1/($seconds+1)}")
cat > "$C2/Zomboid/Lua/pzopt-harness.txt" <<EOF
mode=bench
dashboard=disabled
settle=5
route=S:1
speed=$speed
zoom=0.5
start=$((X + dist)),$Y
route_start_epoch=$route_start
max_seconds=$((seconds + 20))
hide_ui=true
weather=clear
mp_user=player2
pvp_rig=victim
EOF
props=(); for k in "${liquid[@]}"; do props+=(--prop "$k"); done
harness/run.sh --label "$label" --mode bench --flag route=S:1 --flag "speed=$speed" --flag zoom=0.5 --flag "start=$X,$Y" --flag "route_start_epoch=$route_start" \
  --flag "max_seconds=$((seconds + 20))" --flag hide_ui=true --flag weather=clear --flag pvp_rig=shoot --flag "pvp_kill=${PVP_KILL:-false}" --flag "pvp_shots=${PVP_SHOTS:-4}" \
  --route-seconds "$seconds" --launcher direct --no-dashboard --no-mangohud --retries 0 --option focusloss=false --option vsync=false \
  --prop enabled=true --prop instrument=true --prop uncappedFps=true --prop vrr=off "${props[@]}" --vmarg "-Dpzopt.userOptionsFile=$W/no-options.ini" \
  --vmarg -Dzomboid.steam=0 --vmarg -Dargs.server.connect=127.0.0.1:16261 > "$W/run1-stdout.txt" 2>&1 &
run1=$!
for _ in $(seq 1 150); do grep -q "game running (pid" "$W/run1-stdout.txt" 2>/dev/null && break; kill -0 "$run1" 2>/dev/null || break; sleep 1; done
grep -q "game running (pid" "$W/run1-stdout.txt" 2>/dev/null || { echo "client 1 did not start:"; tail -5 "$W/run1-stdout.txt"; exit 1; }
# client 2: see loops-mp.sh; its own process group, killed by that group, never by a name pattern
mapfile -t vm < <(cd "$PZ_DIR" && python3 -c 'import json; print("\n".join(a for a in json.load(open("ProjectZomboid64.json"))["vmArgs"] if not a.startswith("-Xlog:gc")))')
props2=(-Dpzopt.enabled=true -Dpzopt.uncappedFps=false -Dpzopt.vrr=off "-Dpzopt.userOptionsFile=$W/no-options.ini"); for k in "${liquid2[@]}"; do props2+=("-Dpzopt.$k"); done
( cd "$PZ_DIR" && export LC_NUMERIC=C XMODIFIERS= LD_LIBRARY_PATH="$PZ_DIR/natives:$PZ_DIR:$PZ_DIR/jre64/lib" LD_PRELOAD="libjsig.so:libPZXInitThreads64.so" \
  && exec setsid "$PZ_DIR/jre64/bin/java" "${vm[@]}" "-Ddeployment.user.cachedir=$C2" -Dzomboid.steam=0 -Dargs.server.connect=127.0.0.1:16261 "${props2[@]}" \
     -cp .:projectzomboid.jar zombie.gameStates.MainScreenState </dev/null >"$C2/launcher-stdout.txt" 2>&1 ) &
c2pid=$!
echo "client 1 (admin) and client 2 (player2, pid $c2pid) launched; both start at epoch $route_start"
# the pistol: asked until the shooter says it took one
( con="$HOME/Zomboid/console.txt"
  for _ in $(seq 1 60); do
    sleep 5
    grep -q "harness: pvp: no firearm yet" "$con" 2>/dev/null || continue
    grep -q "harness: pvp: took" "$con" 2>/dev/null && break
    echo 'additem "admin" "Base.Pistol"' >> "$CMDS"
  done ) &
helper=$!
wait "$run1"
d=$(ls -td harness/runs/"$label"-* 2>/dev/null | head -1)
for _ in $(seq 1 15); do kill -0 "$c2pid" 2>/dev/null || break; sleep 2; done
[[ -n "$d" ]] || { echo "no run folder for $label"; tail -5 "$W/run1-stdout.txt"; exit 1; }
cp "$H/server-stdout.txt" "$d/server-stdout.txt" 2>/dev/null
cp "$C2/Zomboid/console.txt" "$d/client2-console.txt" 2>/dev/null
for f in "$HOME/Zomboid/Screenshots/"pzopt-pvp-*.png; do [[ -f "$f" ]] && mv "$f" "$d/shooter-${f##*pzopt-pvp-}"; done
for f in "$C2/Zomboid/Screenshots/"pzopt-pvp-*.png; do [[ -f "$f" ]] && cp "$f" "$d/victim-${f##*pzopt-pvp-}"; done
echo "run dir: $d"
for f in console.txt client2-console.txt; do echo "== $f"; grep -h "harness: pvp\|rejected\|route start\|route done\|route timeout" "$d/$f" 2>/dev/null | cut -c1-260 | tail -60; done
