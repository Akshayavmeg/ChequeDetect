#!/bin/sh
# M3.8-1 runner wrapper. Each run in its OWN offline container (3 GB cap, no swap, 2 threads). Ground truth is mounted ONLY in the scorer container.
# usage: sh run_m38.sh <crops | A m | B0 | B m | C m | dry | verify | selftest | score>   (m = en_mobile | v6_small | v6_medium)
export PATH="$PATH:/c/Users/aksha/AppData/Local/Programs/DockerDesktop/resources/bin"
P='C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System'
COMMON="--network none --memory 3g --memory-swap 3g -e OMP_NUM_THREADS=2 -e PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True -e PADDLE_PDX_CACHE_HOME=/tmp/pdx -v C:\Users\aksha\datasets\idrbt:/data:ro -v C:\Users\aksha\datasets\idrbt-m38:/raw -v $P\ocr-poc\models\official_models:/base:ro -v C:\Users\aksha\datasets\trocr-poc-models:/models:ro -v C:\Users\aksha\datasets\ppocrv6-models:/v6:ro -v $P\ocr-poc\scripts:/poc/scripts:ro -v $P\ai-service\app:/svc/app:ro -v $P\ocr-poc\results\idrbt:/split:ro -v $P\ocr-poc\results\m3_8:/out"
GT="-v C:\Users\aksha\datasets\idrbt-groundtruth-dev40:/gt:ro"
case $1 in
  selftest) MSYS_NO_PATHCONV=1 docker run --rm --name m38-selftest $COMMON $GT massmutual-ocr-poc python /poc/scripts/m38_score.py --selftest ;;
  score)    MSYS_NO_PATHCONV=1 docker run --rm --name m38-score $COMMON $GT massmutual-ocr-poc python /poc/scripts/m38_score.py ;;
  *)        MSYS_NO_PATHCONV=1 docker run --rm --name m38-$1-$2 $COMMON massmutual-ocr-poc python /poc/scripts/m38_run.py $@ ;;
esac
echo "$@ exit=$?"
