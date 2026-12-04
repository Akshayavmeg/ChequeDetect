#!/bin/sh
# usage: run_bench.sh <label> [bench.py args...]  -> runs one config in a fresh offline container, appends to results.jsonl
label="$1"; shift
W=$(cygpath -w "$PWD")
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g ${DOCKER_EXTRA} -v "$W\models:/models:ro" -v "$W\scripts:/poc/scripts:ro" -w /poc/scripts massmutual-ocr-poc \
  python bench.py --name "$label" "$@" 2>&1 | grep '^RESULT' | sed 's/^RESULT //' | tee -a results/results.jsonl >/dev/null
tail -1 results/results.jsonl
