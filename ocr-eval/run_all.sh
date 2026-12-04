#!/usr/bin/env bash
# Full Stage 0 evaluation: one engine at a time (so timings are not distorted by contention).
# Usage: ./run_all.sh            (after: docker build -t massmutual-ocr-eval . && generate the dataset)
set -uo pipefail
cd "$(dirname "$0")"
mkdir -p results/raw results/logs
run() { # <env> <engine> <mode> [extra args]
  local env=$1 eng=$2 mode=$3; shift 3
  echo "[$(date +%T)] start $eng/$mode $*"
  ./run.sh "$env" run_engine.py --engine "$eng" --mode "$mode" --out "/w/results/raw/${eng}_${mode}.jsonl" "$@" > "results/logs/${eng}_${mode}.log" 2>&1 \
    && echo "[$(date +%T)] done  $eng/$mode" || echo "[$(date +%T)] FAILED $eng/$mode (see results/logs)"
}
run tess   tess        crops
run tess   tess_nowl   crops
run tess   tess_best   crops
run tess   tess        page
run tess   tess_best   page
run rapid  rapid       crops
run rapid  rapid       page
run paddle paddle_mobile crops
run paddle paddle_mobile page
echo "[$(date +%T)] ALL DONE"
