#!/bin/sh
# Each measurement runs in its OWN fresh container: offline (--network none), capped at the production AI container's 3 GB (no swap), 2 CPU threads like production.
# Models are mounted read-only from OUTSIDE OneDrive. Results (numbers + generic example strings) go to trocr-poc/results/.
M='C:\Users\aksha\datasets\trocr-poc-models'
S='C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\trocr-poc\scripts'
F='C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-eval\fonts'
B='C:\Users\aksha\OneDrive\Desktop\MassMutual-Cheque-System\ocr-poc\models\official_models'
ONLY="$*"
R=/c/Users/aksha/OneDrive/Desktop/MassMutual-Cheque-System/trocr-poc/results
run() { # name image args...   (optional: pass names as arguments to run only those)
  n=$1; img=$2; shift 2
  case " $ONLY " in *" $n "*|"  ") ;; *) return;; esac
  MSYS_NO_PATHCONV=1 docker run --rm --name "bench-$n" --network none --memory 3g --memory-swap 3g -e OMP_NUM_THREADS=2 -e PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True -e PADDLE_PDX_CACHE_HOME=/tmp/pdx \
    -v "$M:/models:ro" -v "$S:/poc/scripts:ro" -v "$F:/fonts:ro" -v "$B:/base:ro" "$img" "$@" > "$R/$n.json" 2> "$R/$n.err"
  echo "$n exit=$?"
}
run trocr_fp32_t2      massmutual-trocr-poc python /poc/scripts/bench_trocr.py 2 fp32
run trocr_int8_t2      massmutual-trocr-poc python /poc/scripts/bench_trocr.py 2 int8
run trocr_fp32_t4      massmutual-trocr-poc python /poc/scripts/bench_trocr.py 4 fp32
run paddle_mobile_base massmutual-ocr-poc  python /poc/scripts/bench_paddle_rec.py PP-OCRv5_mobile_rec /base/PP-OCRv5_mobile_rec 2
run paddle_en_mobile   massmutual-ocr-poc  python /poc/scripts/bench_paddle_rec.py en_PP-OCRv5_mobile_rec /models/en_PP-OCRv5_mobile_rec 2
run paddle_server      massmutual-ocr-poc  python /poc/scripts/bench_paddle_rec.py PP-OCRv5_server_rec /models/PP-OCRv5_server_rec 2
echo ALL_DONE
