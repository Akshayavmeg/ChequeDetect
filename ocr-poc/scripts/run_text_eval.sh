#!/bin/sh
# usage: run_text_eval.sh <script.py> [args]. Offline. Dataset READ-ONLY. /raw = local folder OUTSIDE OneDrive for raw OCR text. /out = results/idrbt.
W=$(cygpath -w "$PWD"); mkdir -p /c/Users/aksha/datasets/idrbt-ocr-raw
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g -v 'C:\Users\aksha\datasets\idrbt:/data:ro' -v 'C:\Users\aksha\datasets\idrbt-ocr-raw:/raw' \
  -v "$W\models:/models:ro" -v "$W\scripts:/poc/scripts:ro" -v "$W\results\idrbt:/out" -w /poc/scripts massmutual-ocr-poc python "$@"
