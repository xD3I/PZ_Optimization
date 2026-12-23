#!/bin/bash
# Multiplayer between game worktrees, with the real game (Linux and macOS): launcher/test/mp/mp.sh <out dir> [step ...]
#   server   a worktree with the server's mods, its game run as a dedicated server (no Steam, port 16461)
#   refused  a worktree without those mods joins: the game has to refuse, the launcher has to name the mod
#   join     the same worktree after ADD MODS: has to get into the world with the server's mods
#   host     a worktree presses Host in the main menu
#   two      a second worktree, made from the first, joins beside it
# Everything goes through the launcher's own code (test/Rig.kt); the clients start as PLAY > Direct starts them, on Linux in the
# sandbox. Lives in $LT_ROOT (default: PZWorktrees-test beside the game's library); `clean` deletes it.
set -u
here=$(cd "$(dirname "$0")" && pwd)
out=${1:?out dir}; shift; mkdir -p "$out"; out=$(cd "$out" && pwd)
steps=${*:-server refused join two stop}
PORT=16461; USERPW=pzoptadmin
MODS=${LT_MODS:-EPRExpansion,MinimalInventoryUI}
if [[ $(uname) == Darwin ]]; then
  G=${LT_GAME:-"$HOME/Library/Application Support/Steam/steamapps/common/ProjectZomboid/Project Zomboid.app/Contents/Java"}
  ROOT=${LT_ROOT:-"$HOME/PZWorktrees-test"}; IN="game/Project Zomboid.app/Contents/Java"
  JRE="../PlugIns/jre-$([[ $(uname -m) == arm64 ]] && echo aarch64 || echo x86_64)/Contents/Home/bin/java"
else
  G=${LT_GAME:-/games/steamapps/common/ProjectZomboid/projectzomboid}; ROOT=${LT_ROOT:-/games/PZWorktrees-test}; IN=game; JRE=jre64/bin/java
fi
B=${LT_BUILD:-"$here/../../../build/launcher"}
rig() { "$G/$JRE" -cp "$B/test:$B/pzopt-launcher.jar" pzopt.launcher.RigKt --state "$ROOT/state.properties" --game "$G" --root "$ROOT" "$@"; }
say() { echo "$(date +%H:%M:%S) $*" | tee -a "$out/log.txt"; }
fail=0; check() { if eval "$2"; then say "ok    $1"; else say "FAIL  $1"; fail=1; fi; }
mkdir -p "$ROOT"; rm -rf "$ROOT/bin"; cp -R "$B" "$ROOT/bin"; B="$ROOT/bin"; [[ -f $B/test/pzopt/launcher/RigKt.class ]] || { echo "no test classes: run launcher/test.sh first"; exit 1; }   # a rebuild meanwhile must not pull the classes away

# a client of the server: joins by itself, one account per worktree
prepare() { # worktree user
  [[ -f $ROOT/$1/worktree.properties ]] || { say "FAIL no worktree $1"; exit 1; }
  local g="$ROOT/$1/$IN" z="$ROOT/$1/Zomboid"
  mkdir -p "$g/media/lua/client/pzopt" "$z/Lua"
  { echo "LT_USER = '$2' LT_ITEM = '${LT_ITEM:-Base.Axe}' LT_STAY = ${LT_STAY:-22} LT_HOST = ${LT_HOST:-false}"; sed 's/return user or "admin"/return LT_USER/' "$here/../../../harness/mp/pzopt_devjoin.lua"; cat "$here/join_tail.lua"; } > "$g/media/lua/client/pzopt/pzopt_devjoin.n"
  mv -f "$g/media/lua/client/pzopt/pzopt_devjoin.n" "$g/media/lua/client/pzopt/pzopt_devjoin.lua"
  printf 'mode=verify\nmp_user=%s\n' "$2" > "$z/Lua/pzopt-harness.txt"
  python3 - "$g" "$([[ ${LT_HOST:-false} == true ]] || echo "$PORT")" <<'P'
import json,sys,os,plistlib
g,port=sys.argv[1:]
arg="-Dargs.server.connect=127.0.0.1:"+port
j=os.path.join(g,"ProjectZomboid64.json")
if os.path.isfile(j):
    d=json.load(open(j)); d["vmArgs"]=[a for a in d["vmArgs"] if not a.startswith("-Dargs.server")]+[arg]*bool(port)
    t=j+".n"; json.dump(d,open(t,"w"),indent=1); os.replace(t,j)
p=os.path.join(g,"..","Info.plist")
if os.path.isfile(p):
    d=plistlib.load(open(p,"rb")); d["JVMOptions"]=[a for a in d["JVMOptions"] if not a.startswith("-Dargs.server")]+[arg]*bool(port)
    t=p+".n"; plistlib.dump(d,open(t,"wb")); os.replace(t,p)
P
}
running() { rig status | grep -q "^$1	running=true"; }
play() { # worktree
  rm -f "$ROOT/$1/Zomboid/console.txt"
  rig play "$1" direct | tail -2 | tee -a "$out/log.txt"
}
ended() { # worktree seconds
  local i; for i in $(seq 1 $(($2 / 3))); do sleep 3; running "$1" || return 0; done
  say "$1 still runs after $2 s: ending it"; pkill -f "[P]ZWorktrees-test/$1/game"; sleep 3; return 1
}
console() { grep -h "$2" "$ROOT/$1/Zomboid/console.txt" 2>/dev/null | cut -c1-300; }
keep() { cp "$ROOT/$1/Zomboid/console.txt" "$out/$1-$2-console.txt" 2>/dev/null; cp "$ROOT/$1/launch.log" "$out/$1-$2-launch.txt" 2>/dev/null; cp "$ROOT/$1/Zomboid/Screenshots/lt.png" "$out/$1-$2.png" 2>/dev/null; rm -f "$ROOT/$1/Zomboid/Screenshots/lt.png"; }

together() { cat "$S"/Zomboid/Logs/*user.txt | awk '/fully connected/ {on[$4]=1; if (on["\"anna\""] && on["\"bert\""]) r="yes"} /disconnected player/ {on[$4]=0} END {print r}'; }

S="$ROOT/server"; SL="$out/server.txt"; CMD="$ROOT/server-cmds"
server_run() {
  : > "$CMD"; : > "$SL"
  local lib="$S/$IN"
  ( cd "$S/$IN" || exit 1
    export LD_LIBRARY_PATH="$lib/natives:$lib/jre64/lib:$lib"
    [[ $(uname) == Linux ]] && export LD_PRELOAD=libjsig.so
    tail -f -n0 "$CMD" | "./$JRE" -cp ./:./projectzomboid.jar -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED \
      --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED -Xmx3072m -XX:+UseZGC -Dzomboid.steam=0 -Dzomboid.znetlog=1 \
      -Djava.library.path=./:./natives/ zombie.network.GameServer -cachedir="$S/Zomboid" -servername lt -adminusername admin \
      -adminpassword $USERPW -nosteam > "$SL" 2>&1 ) &
  local i; for i in $(seq 1 100); do sleep 2; grep -q "SERVER STARTED" "$SL" && return 0; grep -q "Server Terminated\|Could not\b.*start" "$SL" && return 1; done; return 1
}
server_stop() { [[ -f $CMD ]] || return 0; echo quit >> "$CMD"; local i; for i in $(seq 1 25); do sleep 2; pgrep -f "[s]ervername lt " >/dev/null || break; done
  pkill -f "[s]ervername lt "; pkill -f "[t]ail -f -n0 $CMD"; rm -f "$CMD"; }
trap 'server_stop' EXIT

for step in $steps; do case $step in
  server)
    if [[ ! -f $S/worktree.properties ]]; then
      rig make server none | tail -2; rig add server "$MODS" | tail -3
      python3 - "$S/$IN" <<'P'
import os,shutil,sys   # a stock server: the clients have PZ Optimization, a real server does not
g=sys.argv[1]; m=os.path.join(g,"pzopt-installed.txt")
for l in open(m) if os.path.isfile(m) else []:
    f=os.path.join(g,l.rsplit(" ",1)[0])
    if not l.startswith("#") and os.path.isfile(f): os.remove(f)
for d in ("pzopt","media/lua/shared/pzopt","media/lua/client/pzopt"): shutil.rmtree(os.path.join(g,d),ignore_errors=True)
for f in ("pzopt-installed.txt","pzopt.properties"):
    if os.path.isfile(os.path.join(g,f)): os.remove(os.path.join(g,f))
P
    fi
    rig mods server | grep '^on\|^off' | tee "$out/server-mods.txt"
    if [[ ! -f $S/Zomboid/Server/lt.ini ]]; then server_run || { say "FAIL the server does not start"; tail -20 "$SL"; exit 1; }; server_stop; fi
    list=$(awk '{print $2}' "$out/server-mods.txt" | paste -sd';' -)
    python3 - "$S/Zomboid/Server/lt.ini" "$PORT" "$list" <<'P'
import re,sys
p,port,mods=sys.argv[1:]; s=open(p).read()
for k,v in dict(UPnP="false",Public="false",Mods="\\"+mods.replace(";",";\\"),WorkshopItems="",DefaultPort=port,UDPPort=str(int(port)+1),PauseEmpty="false",SpawnPoint="0,0,0").items():
    s,n=re.subn(r"(?m)^%s=.*$"%k,lambda m:k+"="+v,s)
    if not n: s+="\n%s=%s\n"%(k,v)
open(p,"w").write(s)
P
    server_run || { say "FAIL the server does not start with its mods"; tail -20 "$SL"; exit 1; }
    say "server up, Mods=$(grep '^Mods=' "$S/Zomboid/Server/lt.ini")" ;;
  refused)
    [[ -f $ROOT/client/worktree.properties ]] || rig make client none | tail -1
    prepare client anna; play client; ended client 150; keep client refused
    console client '\[lt\]\|required mod' | tee -a "$out/log.txt"
    check "a server whose mods are not here refuses" 'console client "\[lt\] refused" | grep -q . && ! console client "\[lt\] in the world" | grep -q .'
    check "the launcher names the mod it lacks" 'rig status | grep "^client" | tee -a "$out/log.txt" | grep -q "missed=\[[A-Za-z]"' ;;
  join)
    rig add client "$MODS" off | tail -2 | tee -a "$out/log.txt"
    prepare client anna; play client; ended client 240; keep client join
    console client '\[lt\]\|connect popup' | tee -a "$out/log.txt"
    check "with them, switched off, it gets into the world" 'console client "\[lt\] in the world, client=true" | grep -q .'
    check "with the mods of the server" '[[ $(console client "\[lt\] in the world") == *${MODS%%,*}* ]]' ;;
  two)
    if [[ ! -f $ROOT/second/worktree.properties ]]; then rig make second none | tail -1; rig add second "$MODS" | tail -1; fi
    LT_STAY=150 prepare client anna; LT_STAY=60 prepare second bert
    play client; for i in $(seq 1 60); do sleep 3; console client '\[lt\] in the world' | grep -q . && break; done
    play second; ended second 240; keep second two
    echo players >> "$CMD"; sleep 2; grep -a -A4 'Players connected' "$SL" | tail -4 | tee -a "$out/log.txt"
    ended client 200; keep client two
    console second '\[lt\]' | tee -a "$out/log.txt"; console client '\[lt\]' | tee -a "$out/log.txt"
    # the server's own log: a client only knows the players near it, and two new characters can start far apart
    check "two worktrees on one server at a time" '[[ $(together) == yes ]]' ;;
  host)
    [[ -f $ROOT/host/worktree.properties ]] || { rig make host none | tail -1; rig add host "$MODS" | tail -1; }
    if [[ -f $S/Zomboid/Server/lt.ini ]]; then   # the server's own mod list, as its settings screen in the game writes it
      [[ -f $ROOT/host/worktree.properties ]] && mkdir -p "$ROOT/host/Zomboid/Server"; for f in "$S/Zomboid/Server"/lt*; do b=$(basename "$f"); cp "$f" "$ROOT/host/Zomboid/Server/servertest${b#lt}"; done
    fi
    LT_HOST=true prepare host anna; play host; ended host 300; keep host host
    console host '\[lt\]' | tee -a "$out/log.txt"
    cp "$ROOT/host/Zomboid/coop-console.txt" "$out/host-server.txt" 2>/dev/null
    check "Host: the game starts its own server and gets into it" 'console host "\[lt\] in the world, client=true" | grep -q .'
    check "with the mods of its server settings" '[[ $(console host "\[lt\] in the world") == *${MODS%%,*}* ]]'
    sleep 12; check "no server is left behind" '! running host' ;;
  stop) server_stop ;;
  clean) for w in client second server host; do rig delete "$w" | tail -1; done; rm -rf "$ROOT" ;;
esac; done
say "$([[ $fail == 0 ]] && echo 'all passed' || echo 'something FAILED')"
exit $fail
