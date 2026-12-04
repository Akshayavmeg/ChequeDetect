#!/bin/sh
# M3.7-2 runner. Offline. Dataset + raw OCR READ-ONLY. results/idrbt is read-only (original M3.7 results cannot be overwritten); only results/idrbt/m3_7_2 is writable.
W=$(cygpath -w "$PWD")
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g -e PYTHONPATH=/poc/scripts -v 'C:\Users\aksha\datasets\idrbt:/data:ro' -v 'C:\Users\aksha\datasets\idrbt-ocr-raw:/raw:ro' \
  -v "$W\results\idrbt:/out:ro" -v "$W\results\idrbt\m3_7_2:/m372" -v "$W\scripts:/poc/scripts:ro" -v "$W\m3_7_2:/poc/m372:ro" -w /poc/m372 massmutual-ocr-poc python "$@"
