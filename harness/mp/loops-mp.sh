#!/bin/bash
# Multiplayer reach of the loop pass's server and client items (2026-12-18, NOT RUN YET): an optimized dedicated server
# and two optimized clients on this PC, the loop items on and checked (devLoopCheck) in all three processes.
# Desktop only, through the queue, with the tree to test installed in the game dir:
#   harness/queue.sh submit cmd --install <tree> --label <label> ... -- harness/mp/loops-mp.sh <label> [loops=all] [start_in=240]
# Server: the installed game dir itself (the overrides shadow the jar there; pzopt's agent as the launcher JSON has it),
#   -Dpzopt.loops=<loops> -Dpzopt.devLoopCheck=true, its own world in /tmp/pzsrv-loops-home (the first start makes it and
#   the ini is tuned as server.sh setup does), unit pzsrv-loops, console commands through /tmp/pzsrv-loops-cmds.txt.
#   The stock server of server.sh (unit pzsrv, same port) must not run.
# Client 2 "player2": the same game dir, its own user dir /tmp/pzcli2-home (-Ddeployment.user.cachedir) with its harness
#   flag file there (drive E:750 from 8052,11204: 50 squares ahead of client 1 in the same lane, the same speed), joined
#   by harness/mp/pzopt_devjoin.lua (mp_user=player2), made admin on the server once in (the harness asks for its car
#   with /addvehicle). It says a line every 5 s (mp_chat=5).
# Client 1 "admin": harness/run.sh as harness/mp/run.sh (drive E:800 from 8002,11204), a say line every 3 s (mp_chat=3).
# Both routes start at the same epoch (route_start_epoch = now + start_in s), so each client has the other's car in view
# as a remote car the whole way. Results: client 1's run folder holds server-stdout.txt, server-console.txt (the server's
# "loop check" lines) and client2-console.txt.
set -u
cd "$(dirname "$0")/../.."
label="${1:?label}"; loops="${2:-all}"; start_in="${3:-240}"
PZ_DIR=/games/steamapps/common/ProjectZomboid/projectzomboid
H=/tmp/pzsrv-loops-home; CMDS=/tmp/pzsrv-loops-cmds.txt; C2=/tmp/pzcli2-home; UNIT=pzsrv-loops
props=("-Dpzopt.loops=$loops" -Dpzopt.devLoopCheck=true)
scripts/pzopt.sh status 2>/dev/null | grep -q '^installed: *yes' || { echo "pzopt is not installed in the game dir (submit with --install <tree>)"; exit 1; }
if systemctl --user is-active pzsrv.service 2>/dev/null | grep -q '^active'; then echo "the stock server (pzsrv.service) is running: stop it first (harness/mp/server.sh stop)"; exit 1; fi
agent=""; [[ -f "$PZ_DIR/pzopt/agent/pzopt-agent.jar" ]] && agent="-javaagent:pzopt/agent/pzopt-agent.jar"

srv_start() {
  : > "$CMDS"; mkdir -p "$H"; rm -f "$H/server-stdout.txt"
  systemctl --user stop "$UNIT.service" 2>/dev/null; systemctl --user reset-failed "$UNIT.service" 2>/dev/null
  systemd-run --user --unit="$UNIT" --collect -p WorkingDirectory="$PZ_DIR" -E LD_LIBRARY_PATH="$PZ_DIR/natives:$PZ_DIR/jre64/lib:$PZ_DIR" -E LD_PRELOAD=libjsig.so \
    bash -c "tail -f -n0 '$CMDS' | '$PZ_DIR/jre64/bin/java' $agent -cp './:./projectzomboid.jar' -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED -Xms1024m -Xmx3072m -XX:+UseZGC -Dzomboid.steam=0 -Dzomboid.znetlog=1 -Djava.library.path=./:./natives/ -XX:-OmitStackTraceInFastThrow ${props[*]} zombie/network/GameServer -cachedir='$H' -servername pzoptloops -adminusername admin -adminpassword pzoptadmin -nosteam > '$H/server-stdout.txt' 2>&1" >/dev/null
  for _ in $(seq 1 90); do
    sleep 2
    grep -q "SERVER STARTED" "$H/server-stdout.txt" 2>/dev/null && { echo "server started"; return 0; }
    grep -q "Server Terminated" "$H/server-stdout.txt" 2>/dev/null && { echo "server terminated"; return 1; }
  done
  echo "no SERVER STARTED after 180 s"; return 1
}
srv_stop() {
  echo quit >> "$CMDS"
  for _ in $(seq 1 30); do sleep 2; systemctl --user is-active "$UNIT.service" | grep -q inactive && return 0; done
  systemctl --user stop "$UNIT.service"
}

INI="$H/Server/pzoptloops.ini"
if [[ ! -f "$INI" ]]; then
  srv_start || exit 1; srv_stop
  sed -i -e 's/^UPnP=.*/UPnP=false/' -e 's/^SpawnPoint=.*/SpawnPoint=8002,11204,0/' -e 's/^Mods=.*/Mods=/' -e 's/^WorkshopItems=.*/WorkshopItems=/' \
    -e 's/^\(AntiCheat[A-Za-z]*\)=[0-9]*/\1=0/' -e 's/^AntiCheatChecksum=.*/AntiCheatChecksum=2/' -e 's/^PauseEmpty=.*/PauseEmpty=false/' -e 's/^SpeedLimit=.*/SpeedLimit=150/' "$INI"
fi
srv_start || exit 1
c2pid=""
cleanup() {
  [[ -n "$c2pid" ]] && kill -- "-$c2pid" 2>/dev/null
  rm -f "$PZ_DIR/media/lua/client/pzopt/pzopt_devjoin.lua"
  srv_stop
}
trap cleanup EXIT
cp harness/mp/pzopt_devjoin.lua "$PZ_DIR/media/lua/client/pzopt/pzopt_devjoin.lua"

t0=$(date +%s); route_start=$((t0 + start_in))
rm -rf "$C2"; mkdir -p "$C2/Zomboid/Lua"
cat > "$C2/Zomboid/Lua/pzopt-harness.txt" <<EOF
mode=drive
dashboard=disabled
settle=5
route=E:750
kmh=60
zoom=max
start=8052,11204
heading=E
route_start_epoch=$route_start
max_seconds=120
mp_user=player2
mp_chat=5
EOF
# client 1 first: run.sh refuses to start beside a running ProjectZomboid64 and takes the first one it finds as its game
harness/run.sh --label "$label" --mode drive --flag route=E:800 --flag kmh=60 --flag zoom=max --flag start=8002,11204 --flag heading=E \
  --flag route_start_epoch="$route_start" --flag max_seconds=120 --flag mp_chat=3 --route-seconds 60 --launcher direct --no-dashboard --no-mangohud \
  --option textureCompression=false --prop instrument=true --prop uncappedFps=true --prop "loops=$loops" --prop devLoopCheck=true \
  --vmarg -Dzomboid.steam=0 --vmarg -Dargs.server.connect=127.0.0.1:16261 > "$C2/run1-stdout.txt" 2>&1 &
run1=$!
for _ in $(seq 1 150); do grep -q "game running (pid" "$C2/run1-stdout.txt" 2>/dev/null && break; kill -0 "$run1" 2>/dev/null || break; sleep 1; done
grep -q "game running (pid" "$C2/run1-stdout.txt" 2>/dev/null || { echo "client 1 did not start:"; tail -5 "$C2/run1-stdout.txt"; exit 1; }
# client 2: the JVM started directly (argv[0] java, so run.sh's game pattern never sees it), the launcher JSON's vmArgs without
# the gc log file, a window of 1600x900; its own process group (setsid), killed by that group, never by a name pattern
mapfile -t vm < <(cd "$PZ_DIR" && python3 -c 'import json; print("\n".join(a for a in json.load(open("ProjectZomboid64.json"))["vmArgs"] if not a.startswith("-Xlog:gc")))')
printf 'fullScreen=false\nborderless=false\nwidth=1600\nheight=900\n' > "$C2/Zomboid/options.ini"
( cd "$PZ_DIR" && export LC_NUMERIC=C XMODIFIERS= LD_LIBRARY_PATH="$PZ_DIR/natives:$PZ_DIR:$PZ_DIR/jre64/lib" LD_PRELOAD="libjsig.so:libPZXInitThreads64.so" \
  && exec setsid "$PZ_DIR/jre64/bin/java" "${vm[@]}" "-Ddeployment.user.cachedir=$C2" -Dzomboid.steam=0 -Dargs.server.connect=127.0.0.1:16261 "${props[@]}" \
     -cp .:projectzomboid.jar zombie.gameStates.MainScreenState </dev/null >"$C2/launcher-stdout.txt" 2>&1 ) &
c2pid=$!
echo "client 1 (admin) and client 2 (player2, pid $c2pid) launched; routes start at epoch $route_start"
# player2 needs admin for /addvehicle: asked every 10 s while the clients load (idempotent; fails harmlessly before the account exists)
( for _ in $(seq 1 $(( (start_in - 20) / 10 ))); do sleep 10; echo 'setaccesslevel "player2" admin' >> "$CMDS"; done ) &
grant=$!
wait "$run1"
kill "$grant" 2>/dev/null
d=$(ls -td harness/runs/"$label"-* 2>/dev/null | head -1)
for _ in $(seq 1 30); do kill -0 "$c2pid" 2>/dev/null || break; sleep 2; done
kill -- "-$c2pid" 2>/dev/null; c2pid=""
echo 'players' >> "$CMDS"; sleep 2
if [[ -n "$d" ]]; then
  cp "$H/server-stdout.txt" "$d/server-stdout.txt" 2>/dev/null
  for f in "$H/server-console.txt" "$H/Zomboid/server-console.txt"; do [[ -f "$f" ]] && cp "$f" "$d/server-console.txt"; done
  cp "$C2/Zomboid/console.txt" "$d/client2-console.txt" 2>/dev/null
  echo "run dir: $d"
  for f in console.txt client2-console.txt server-stdout.txt; do
    echo "== $f"; grep -h "harness: multiplayer\|harness: mp_chat\|loop check\|rejected\|route start\|route done\|route timeout" "$d/$f" 2>/dev/null | tail -12 | cut -c1-240
  done
else
  echo "no run folder for $label"
fi
