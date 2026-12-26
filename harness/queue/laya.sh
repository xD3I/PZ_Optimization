#!/bin/bash
# laya.sh up|down|status: the Laya model fine-tuned for the run queue (~/pzopt-wt/laya-queue), http://127.0.0.1:8767/order
# rootless container, no internet, everything read-only; 4 threads on CPUs 6,7,14,15, the graphics card is not touched.
O=~/pzopt-wt/laya-queue; N=pzopt-laya-queue; H=$(cd "$(dirname "$0")" && pwd)
IMG=docker.io/razorback16/openjev-d1@sha256:2f5c627f202b49371ebb350f0334db54aaf59f214c914b4553af37b3bfe8a409   # for its Python + torch
up() { curl -sf --max-time 2 http://127.0.0.1:8767/health >/dev/null; }
case ${1:-status} in
  up) up && { echo "already up"; exit 0; }
      podman network exists pzopt-laya || podman network create --internal pzopt-laya >/dev/null; podman rm -f $N >/dev/null 2>&1
      taskset -c 6,7,14,15 nice -n 10 podman run -d --name $N --cap-drop=all --security-opt no-new-privileges --network pzopt-laya -p 127.0.0.1:8767:8080 --memory 5g \
        -v $O/weights:/m:ro -v $O/laya-src:/laya:ro -v $H/laya_serve.py:/laya_serve.py:ro -e PYTHONPATH=/laya -e HF_HUB_OFFLINE=1 -e TRANSFORMERS_OFFLINE=1 -e OMP_NUM_THREADS=4 \
        --entrypoint /opt/venv/bin/python $IMG /laya_serve.py /m >/dev/null || exit 1
      for i in $(seq 90); do up && { echo "up after $i s"; exit 0; }; sleep 1; done; podman logs $N 2>&1 | tail -5; exit 1 ;;
  down) podman rm -f $N ;;
  status) up && echo ok; podman ps -a --filter name=$N --format '{{.Status}}'; podman stats --no-stream --format '{{.MemUsage}} {{.CPUPerc}}' $N 2>/dev/null ;;
esac
