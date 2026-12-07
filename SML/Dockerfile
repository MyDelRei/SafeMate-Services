# SML — SafeMate ML API (OCR). See Claude.md §10.
#
# Build:  docker build -t safemate-sml:local .
# Run:    docker run --rm -p 8000:8000 -v "$PWD/models/ocr:/app/models/ocr:ro" safemate-sml:local
#
# - OCR weights are NOT in the image: mount models/ocr read-only. Missing weights → startup fails
#   (OCR_ALLOW_DOWNLOAD=false), the container exits with a clear log line.
# - CPU only (Docker on Mac has no MPS/GPU). torch/torchvision come from the PyTorch CPU index,
#   same versions as requirements.txt; everything else from requirements.txt unchanged.
# - 1 uvicorn worker: each worker loads its own model and OCR runs one at a time (engine lock).
#   Scale with more containers, not workers.
# - Settings come from the environment: compose loads ~/.safemate/sml.config with env_file
#   (docker run: --env-file ~/.safemate/sml.config). No config file is ever copied in.

FROM python:3.13-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /app

# Dependencies first, so code changes don't reinstall torch.
COPY requirements.txt .
RUN TORCH="$(grep -E '^torch==' requirements.txt)" \
 && TORCHVISION="$(grep -E '^torchvision==' requirements.txt)" \
 && test -n "$TORCH" && test -n "$TORCHVISION" \
 && pip install "$TORCH" "$TORCHVISION" --index-url https://download.pytorch.org/whl/cpu \
 && pip install -r requirements.txt

COPY app/ ./app/

# Non-root user; it only needs to read /app and the mounted weights.
RUN useradd --system --uid 10001 --no-create-home sml
USER sml

ENV ANAKSOR_HOME=/app/models/ocr \
    OCR_DEVICE=cpu \
    OCR_ALLOW_DOWNLOAD=false \
    LOG_LEVEL=INFO

EXPOSE 8000

# 503 until the model is loaded; urlopen raises on non-2xx → unhealthy.
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/health', timeout=4)"]

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
