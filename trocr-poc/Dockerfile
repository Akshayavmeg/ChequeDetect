# Isolated feasibility experiment for handwriting recognisers. NOT part of docker-compose; not used by the app or the production AI service.
# Models live OUTSIDE OneDrive (mounted at /models). No cheque data, no training, no fine-tuning.
FROM python:3.11-slim
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 && rm -rf /var/lib/apt/lists/*
RUN pip install --no-cache-dir torch==2.5.1 --index-url https://download.pytorch.org/whl/cpu
COPY requirements.txt /tmp/requirements.txt
RUN pip install --no-cache-dir -r /tmp/requirements.txt
ENV PYTHONUNBUFFERED=1
WORKDIR /poc
