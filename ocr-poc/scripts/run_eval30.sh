#!/bin/sh
# One-time sealed-test run. Each system in its OWN offline container (3 GB cap, no swap, 2 threads). Ground truth is never mounted in run containers.
export PATH="$PATH:/c/Users/aksha/AppData/Local/Programs/DockerDesktop/resources/bin"
P='C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System'
COMMON="--network none --memory 3g --memory-swap 3g -e OMP_NUM_THREADS=2 -e PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True -e PADDLE_PDX_CACHE_HOME=/tmp/pdx -v C:\Users\aksha\datasets\idrbt:/data:ro -v C:\Users\aksha\datasets\idrbt-eval30:/raw -v $P\ocr-poc\models\official_models:/base:ro -v C:\Users\aksha\datasets\trocr-poc-models:/models:ro -v $P\ocr-poc\scripts:/poc/scripts:ro -v $P\ai-service\app:/svc/app:ro -v $P\ocr-poc\results\idrbt:/split:ro -v $P\ocr-poc\results\eval30:/out"
for s in $@; do
  case $s in
    dry_*) MSYS_NO_PATHCONV=1 docker run --rm --name eval30-dry $COMMON massmutual-ocr-poc python /poc/scripts/eval30_run.py ${s#dry_} --dry-run ;;
    trocr) MSYS_NO_PATHCONV=1 docker run --rm --name eval30-trocr $COMMON massmutual-trocr-poc python /poc/scripts/eval30_trocr.py ;;
    *) MSYS_NO_PATHCONV=1 docker run --rm --name eval30-$s $COMMON massmutual-ocr-poc python /poc/scripts/eval30_run.py $s ;;
  esac
  echo "$s exit=$?"
done
