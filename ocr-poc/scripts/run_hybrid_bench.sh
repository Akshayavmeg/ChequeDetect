#!/bin/sh
# usage: run_hybrid_bench.sh --impl X --img Y [...]; one offline container per run; appends to results/hybrid/runs.jsonl
mkdir -p results/hybrid; W=$(cygpath -w "$PWD")
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g -v "$W\models:/models:ro" -v "$W\scripts:/poc/scripts:ro" -w /poc/scripts massmutual-ocr-poc \
  python hybrid_bench.py "$@" 2>&1 | grep '^RESULT' | sed 's/^RESULT //' >> results/hybrid/runs.jsonl
tail -1 results/hybrid/runs.jsonl | python -c "import sys,json;r=json.loads(sys.stdin.read());r.pop('output',None);print(r)"
