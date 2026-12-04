#!/bin/sh
# usage: run_idrbt.sh <script.py> [args]  -> offline container; dataset READ-ONLY from the permanent local location; only results/idrbt writable
W=$(cygpath -w "$PWD")
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g -v 'C:\Users\aksha\datasets\idrbt:/data:ro' \
  -v "$W\models:/models:ro" -v "$W\scripts:/poc/scripts:ro" -v "$W\results\idrbt:/out" -w /poc/scripts massmutual-ocr-poc python "$@"
