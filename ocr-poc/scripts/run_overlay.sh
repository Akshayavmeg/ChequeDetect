#!/bin/sh
# offline; dataset + results READ-ONLY; only the overlays folder (outside OneDrive) is writable
W=$(cygpath -w "$PWD"); mkdir -p /c/Users/aksha/datasets/idrbt-overlays
MSYS_NO_PATHCONV=1 docker run --rm --network none --memory 3g -v 'C:\Users\aksha\datasets\idrbt:/data:ro' -v "$W\\results\\idrbt:/res:ro" \
  -v 'C:\Users\aksha\datasets\idrbt-overlays:/overlays' -v "$W\\scripts:/poc/scripts:ro" -w /poc/scripts massmutual-ocr-poc python idrbt_overlay.py
