#!/bin/bash
# web.sh up|down|status|url|newkey|log: the run queue and the Claude sessions as a web page for a phone in the same network
# (harness/queue/web/, read-only). User unit pzq-web, port 8788 (PZQ_WEB_PORT), on CPUs 6,7,14,15 at low priority so it never
# disturbs a run; it reads nothing while no page is open. The key (~/.config/pzopt/queue-web-key) is part of the address that
# `url` prints as a QR code; newkey makes a new one, which signs every phone out.
set -euo pipefail
H=$(cd "$(dirname "$(readlink -f "$0")")" && pwd); K=~/.config/pzopt/queue-web-key; U=pzq-web; PORT=${PZQ_WEB_PORT:-8788}
F=~/.config/systemd/user/$U.service
key() { mkdir -p "$(dirname "$K")"; (umask 077; head -c 24 /dev/urandom | base64 | tr '+/' '-_' > "$K"); }
addr() { ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p' | head -1; }
url() { echo "http://$(addr):$PORT/?k=$(cat "$K")"; }
case ${1:-status} in
  up) [[ -s $K ]] || key
      mkdir -p "$(dirname "$F")"; cat > "$F" <<EOF
[Unit]
Description=PZ run queue and Claude sessions as a web page (harness/queue/web.sh)
[Service]
Environment=PZQ_WEB_PORT=$PORT
ExecStart=$(command -v bun) $H/web/server.js
CPUAffinity=6 7 14 15
Nice=10
MemoryMax=600M
Restart=always
RestartSec=3
[Install]
WantedBy=default.target
EOF
      systemctl --user daemon-reload; systemctl --user enable -q "$U"; systemctl --user restart "$U"; sleep 1; systemctl --user is-active "$U"; "$0" url ;;
  down) systemctl --user disable --now "$U" ;;
  url) url; command -v qrencode >/dev/null && qrencode -t ANSIUTF8 -m 1 "$(url)" ;;
  newkey) key; systemctl --user restart "$U"; "$0" url ;;
  log) journalctl --user -u "$U" -n 40 --no-pager ;;
  status) systemctl --user is-active "$U" || true; systemctl --user show "$U" -p MemoryCurrent -p CPUUsageNSec ;;
  *) sed -n 2,5p "$0"; exit 2 ;;
esac
