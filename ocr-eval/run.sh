#!/usr/bin/env bash
# Usage: ./run.sh <python-env: gen|tess|rapid|paddle> <script args...>   (runs inside the isolated eval image)
# CPU/memory are capped so the Docker VM stays stable: 4 CPUs, 6 GB RAM. Models live in a named volume.
set -euo pipefail
export MSYS_NO_PATHCONV=1
HERE="$(cd "$(dirname "$0")" && pwd -W 2>/dev/null || pwd)"
ENVNAME="$1"; shift
docker run --rm --cpus=4 --memory=6g \
  -e EVAL_THREADS=4 -e OMP_NUM_THREADS=4 \
  -e OMP_THREAD_LIMIT=$([ "$ENVNAME" = tess ] && echo 1 || echo 4) \
  -v "$HERE:/w" -v ocr-eval-models:/models -w /w/src massmutual-ocr-eval "/opt/$ENVNAME/bin/python" "$@"
