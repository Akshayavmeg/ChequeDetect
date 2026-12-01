# Python 3.11 per docs/technical-decisions.md. Build context is the repo root (see docker/docker-compose.yml).
FROM python:3.11-slim
# libgl1/libglib2.0-0: PaddleOCR pulls non-headless OpenCV. libgomp1: OpenMP for Paddle.
RUN apt-get update && apt-get install -y --no-install-recommends libgl1 libglib2.0-0 libgomp1 \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /app

COPY ai-service/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt \
    --extra-index-url https://www.paddlepaddle.org.cn/packages/stable/cpu/

# Official PP-OCRv5 mobile det+rec weights, downloaded and checksummed in M3 (ocr-poc/models/MANIFEST.sha256).
# Baked in so the service never downloads anything at runtime; the .cache dirs are download bookkeeping and are skipped.
COPY ocr-poc/models/official_models/PP-OCRv5_mobile_det/inference.* ocr-poc/models/official_models/PP-OCRv5_mobile_det/config.json /models/official_models/PP-OCRv5_mobile_det/
COPY ocr-poc/models/official_models/PP-OCRv5_mobile_rec/inference.* ocr-poc/models/official_models/PP-OCRv5_mobile_rec/config.json /models/official_models/PP-OCRv5_mobile_rec/

RUN useradd -r -u 10001 app
COPY ai-service/app ./app
USER app

ENV OCR_PRELOAD=true \
    OCR_MODELS_DIR=/models/official_models \
    PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True \
    PADDLE_PDX_CACHE_HOME=/tmp/paddlex \
    HF_HUB_OFFLINE=1 \
    HOME=/tmp \
    PYTHONUNBUFFERED=1

EXPOSE 8000
# Models load at start-up (~10-20 s), hence the long start period.
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8000/ai/v1/health').read()" || exit 1

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
