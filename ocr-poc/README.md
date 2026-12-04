# ocr-poc: isolated PaddleOCR proof of concept (M3 Stage 2)

Not part of docker-compose; not used by the app. No cheque or customer data is used: the only test image is a generic sentence rendered at run time.

- Image: `docker build -t massmutual-ocr-poc .` (python:3.11-slim, paddlepaddle 3.3.1, paddleocr 3.7.0)
- Models (official, Apache-2.0 per their Hugging Face cards): `PP-OCRv5_mobile_det`, `PP-OCRv5_mobile_rec`. Cached in `models/` (gitignored); SHA-256 manifest in `models/MANIFEST.sha256`.
- Step 1, with network: `scripts/fetch_models.py`
- Step 2, offline (`docker run --network none`, models mounted read-only): `scripts/offline_check.py`
- Known issue: Paddle 3.3.1's oneDNN CPU path crashes (`ConvertPirAttribute2RuntimeAttribute not support`); `enable_mkldnn=False` works around it.

## Stage 3 (performance investigation)
Raw results: `results/results.jsonl` (one JSON line per configuration, one fresh offline container each). Scripts: `scripts/bench.py`, `run_bench.sh`, `matrix.sh`, `matrix2.sh`, `onednn_probe.py`, `inspect_pkg.py`.
Generic non-cheque images only (A: 900x220 two sentences; B: 1800x800, 8 generic lines). Latency numbers say nothing about cheque accuracy.
Findings: oneDNN crash is in the detection model only (12 `nearest_interp` ops in its FPN neck; the recogniser has none and works with oneDNN, ~2x faster). Default CPU thread count oversubscribes; 1-2 threads was fastest.
