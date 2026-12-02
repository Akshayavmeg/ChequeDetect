# Isolated Stage 0 OCR evaluation image. NOT part of docker-compose and not used by the app.
# Four separate virtualenvs so candidate engines cannot conflict on numpy/opencv versions.
FROM python:3.11-slim

RUN apt-get update \
 && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng libgomp1 libglib2.0-0 \
 && rm -rf /var/lib/apt/lists/*

COPY requirements-gen.txt requirements-paddle.txt requirements-rapid.txt requirements-tess.txt /tmp/req/
RUN python -m venv /opt/gen    && /opt/gen/bin/pip    install --no-cache-dir -r /tmp/req/requirements-gen.txt
RUN python -m venv /opt/tess   && /opt/tess/bin/pip   install --no-cache-dir -r /tmp/req/requirements-tess.txt
RUN python -m venv /opt/rapid  && /opt/rapid/bin/pip  install --no-cache-dir -r /tmp/req/requirements-rapid.txt
RUN python -m venv /opt/paddle && /opt/paddle/bin/pip install --no-cache-dir -r /tmp/req/requirements-paddle.txt

# PaddleOCR/PaddleX installs a NON-headless OpenCV build, which needs libGL at import time (finding recorded in the Stage 0 report).
RUN apt-get update && apt-get install -y --no-install-recommends libgl1 && rm -rf /var/lib/apt/lists/*

# Tesseract via its C API (model stays loaded in-process, like a real service). pytesseract's CLI mode pays ~1-2 s process start-up per call.
COPY requirements-tess-api.txt /tmp/req/
RUN /opt/tess/bin/pip install --no-cache-dir -r /tmp/req/requirements-tess-api.txt

# Models are downloaded at first run into a mounted cache so their size can be measured and reused.
ENV PADDLE_PDX_CACHE_HOME=/models/paddlex \
    MODELSCOPE_CACHE=/models/modelscope \
    HF_HOME=/models/hf \
    PYTHONUNBUFFERED=1 \
    PYTHONHASHSEED=0
WORKDIR /w
