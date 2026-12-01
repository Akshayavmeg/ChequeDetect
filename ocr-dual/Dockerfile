# EXPERIMENTAL Dual-OCR service (PP-OCRv5 baseline + PP-OCRv6 Small candidate recogniser on the SAME PP-OCRv5 detections). Separate image and container
# from the production ai-service, which is not rebuilt or touched. Build context is the repo root (docker/docker-compose.dual-ocr.yml).
# Weights are NOT baked in: they are mounted read-only at /models/v5 and /models/v6 and verified against the hashes pinned from DUALOCR-2 at start-up.
FROM python:3.11-slim
RUN apt-get update && apt-get install -y --no-install-recommends libgl1 libglib2.0-0 libgomp1 \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /app

COPY ocr-dual/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt \
    --extra-index-url https://www.paddlepaddle.org.cn/packages/stable/cpu/

# EXPERIMENTAL enhancement: Tesseract (offline, English data, printed-field fallback only). Late layer so the Paddle layers above stay cached.
RUN apt-get update && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng  && rm -rf /var/lib/apt/lists/*

# Production extraction code, copied UNCHANGED from ai-service (same rules, same thresholds, same nine-key field shapes).
COPY ai-service/app/__init__.py ai-service/app/config.py /app/app/
COPY ai-service/app/api/__init__.py ai-service/app/api/deps.py /app/app/api/
COPY ai-service/app/ocr/ /app/app/ocr/
# The detection/crop code the DUALOCR-2 evaluation used, copied verbatim.
COPY ocr-poc/scripts/hybrid_ocr.py /app/hybrid_ocr.py
COPY ocr-dual/dual_ocr /app/dual_ocr

RUN useradd -r -u 10001 app && mkdir -p /variants && chown app /variants  # derived-image folder (a named volume inherits this ownership)
USER app

ENV DUAL_OCR_PRELOAD=true \
    DUAL_OCR_V5_DIR=/models/v5 \
    DUAL_OCR_V6_DIR=/models/v6 \
    PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True \
    PADDLE_PDX_CACHE_HOME=/tmp/paddlex \
    HF_HUB_OFFLINE=1 \
    HOME=/tmp \
    OMP_NUM_THREADS=2 \
    PYTHONUNBUFFERED=1

EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=5s --start-period=120s --retries=5 \
  CMD python -c "import urllib.request,json,sys; sys.exit(0 if json.load(urllib.request.urlopen('http://localhost:8000/ai/v1/health'))['engineLoaded'] else 1)" || exit 1

CMD ["uvicorn", "dual_ocr.main:app", "--host", "0.0.0.0", "--port", "8000"]
