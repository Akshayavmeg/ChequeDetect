#!/bin/sh
# same as run_idrbt.sh (dataset read-only, offline); results/idrbt writable to save new audit files
W=$(cygpath -w "$PWD")
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g -v 'C:\Users\aksha\datasets\idrbt:/data:ro' \
  -v "$W\models:/models:ro" -v "$W\scripts:/poc/scripts:ro" -v "$W\results\idrbt:/out" -w /poc/scripts massmutual-ocr-poc python "$@"
