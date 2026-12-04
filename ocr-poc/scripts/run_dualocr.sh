#!/bin/sh
# DUALOCR-2 wrapper (hardened inputs). The OCR RUNNER container mounts ONLY the staged input folder (exactly the 82 development images + the frozen crops, crops manifest, polygons and a staging
# manifest): the original dataset, the sealed 30 images, the split, the annotations, the labels and the M3.8 outputs are NOT mounted. The SCORER containers see manifests only (single-file mounts),
# never an image; the ground truth (the single dev40_ground_truth.csv file) is mounted only in preflight and score; the annotation CSV, the other ground-truth-folder files and every image or crop are never mounted in a scorer. Each run in its own offline container (3 GB cap, no swap, 2 threads).
# usage: sh run_dualocr.sh <selftest | runner-selftest | preflight | dry | dryload | mountaudit | RA s | RB s | F s | score>
export PATH="$PATH:/c/Users/aksha/AppData/Local/Programs/DockerDesktop/resources/bin"
P='C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System'
D='C:\Users\aksha\datasets'
OPTS="--network none --memory 3g --memory-swap 3g -e OMP_NUM_THREADS=2 -e PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True -e PADDLE_PDX_CACHE_HOME=/tmp/pdx"
R_MOUNTS="-v $D\idrbt-dualocr-input:/input:ro -v $D\idrbt-dualocr:/raw -v $P\ocr-poc\results\dual_ocr_runs:/out -v $P\ocr-poc\results\dual_ocr_v2:/v2:ro -v $P\ocr-poc\models\official_models:/w/prod:ro -v $D\trocr-poc-models:/w/en:ro -v $D\ppocrv6-models:/w/v6:ro -v $P\ocr-poc\scripts:/poc/scripts:ro -v $P\ai-service\app:/svc/app:ro"
S_MOUNTS="-v $P\ocr-poc\results\dual_ocr_v2:/v2:ro -v $D\idrbt-dualocr:/raw:ro -v $P\ocr-poc\results\dual_ocr_runs:/out -v $P\ocr-poc\results\idrbt\proposed_split.json:/split/proposed_split.json:ro -v $P\ocr-poc\results\idrbt\dataset_manifest.json:/split/dataset_manifest.json:ro -v $D\idrbt-m38\A_en_mobile.jsonl:/m38/A_en_mobile.jsonl:ro -v $D\idrbt-m38\A_v6_small.jsonl:/m38/A_v6_small.jsonl:ro -v $D\idrbt-m38\B_en_mobile.jsonl:/m38/B_en_mobile.jsonl:ro -v $D\idrbt-m38\B_v6_small.jsonl:/m38/B_v6_small.jsonl:ro -v $D\idrbt-dualocr-input\staging_manifest.json:/stage/staging_manifest.json:ro -v $P\ocr-poc\results\m3_8\crops_manifest.json:/m38res/crops_manifest.json:ro -v $P\ocr-poc\scripts:/poc/scripts:ro -v $P\ai-service\app:/svc/app:ro"
GT="-v $D\idrbt-groundtruth-dev40\dev40_ground_truth.csv:/gt/dev40_ground_truth.csv:ro"
IMG=massmutual-ocr-poc
mkdir -p "/c/Users/aksha/datasets/idrbt-dualocr" "/c/Users/aksha/OneDrive/Desktop/MassMutual-Cheque-System/ocr-poc/results/dual_ocr_runs"
case $1 in
  selftest)        MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-selftest $OPTS $S_MOUNTS $IMG python /poc/scripts/dualocr_score.py selftest ;;
  runner-selftest) MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-runner-selftest $OPTS $R_MOUNTS $IMG python /poc/scripts/dualocr_run.py selftest ;;
  preflight)       MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-preflight $OPTS $S_MOUNTS $GT $IMG python /poc/scripts/dualocr_score.py preflight ;;
  score)           MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-score $OPTS $S_MOUNTS $GT $IMG python /poc/scripts/dualocr_score.py score ;;
  dry)             MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-dry $OPTS $R_MOUNTS $IMG python /poc/scripts/dualocr_run.py dry ;;
  dryload)         MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-dryload $OPTS $R_MOUNTS $IMG python /poc/scripts/dualocr_run.py dry --load-models ;;
  mountaudit)      MSYS_NO_PATHCONV=1 docker create --name dualocr-audit $OPTS $R_MOUNTS $IMG python /poc/scripts/dualocr_run.py mounts >/dev/null
                   echo "--- runner container mounts (host source => container destination, read-write flag):"
                   docker inspect dualocr-audit --format '{{range .Mounts}}{{.Source}} => {{.Destination}} rw={{.RW}}{{"\n"}}{{end}}'
                   docker rm dualocr-audit >/dev/null
                   echo "--- inside the runner container:"
                   MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-mounts $OPTS $R_MOUNTS $IMG python /poc/scripts/dualocr_run.py mounts ;;
  RA|RB|F)         MSYS_NO_PATHCONV=1 docker run --rm --name dualocr-$1-$2 $OPTS $R_MOUNTS $IMG python /poc/scripts/dualocr_run.py $1 $2 ;;
  *) echo "usage: sh run_dualocr.sh <selftest|runner-selftest|preflight|dry|dryload|mountaudit|RA s|RB s|F s|score>"; exit 2 ;;
esac
echo "$@ exit=$?"
