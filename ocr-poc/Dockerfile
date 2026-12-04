# Isolated PaddleOCR proof of concept. NOT part of docker-compose; does not touch the app services.
FROM python:3.11-slim
# libgl1/libglib2.0-0: PaddleOCR pulls non-headless OpenCV. libgomp1: OpenMP for Paddle/MKL.
RUN apt-get update && apt-get install -y --no-install-recommends libgl1 libglib2.0-0 libgomp1 \
 && rm -rf /var/lib/apt/lists/*
COPY requirements.txt /tmp/requirements.txt
RUN pip install --no-cache-dir -r /tmp/requirements.txt \
    --extra-index-url https://www.paddlepaddle.org.cn/packages/stable/cpu/
ENV PADDLE_PDX_CACHE_HOME=/models \
    PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True \
    PYTHONUNBUFFERED=1
WORKDIR /poc
