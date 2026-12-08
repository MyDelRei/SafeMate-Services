# SML — SafeMate ML API (OCR). Built by compose.yml (dev) and deploy/qa/compose.yml (QA). See Claude.md §10.
#
# - Two stages: dependencies are installed into a venv in the build stage; only the venv + app/ are copied
#   into the runtime image (no pip cache, no build leftovers).
# - CPU only: torch/torchvision come from the PyTorch CPU index (no CUDA libraries, ~1.5 GB smaller),
#   same versions as requirements.txt. Everything else from requirements.txt unchanged.
# - OCR is anaksor-ocr (PyTorch). Tesseract is not used by SML, so it is not installed.
# - OCR weights are NOT in the image: compose mounts them read-only at /models/ocr. Missing weights →
#   startup fails (OCR_ALLOW_DOWNLOAD=false) and the container exits with a clear log line.
# - Settings: the app reads the file in SML_CONFIG; compose mounts ~/.safemate/sml.config read-only at
#   /config/sml.config. Environment variables override it (SML_DB_HOST=postgres, ...).
# - Runs as UID:GID 1000:1000 (= the server user `deploy`), so the chmod 600 config/weights are readable.
# - 1 uvicorn worker: each worker loads its own model and OCR runs one at a time (engine lock).
# - DB migrations are not run here: the sml-migrate service (Flyway) applies SML/db/migration first.

FROM python:3.13-slim AS build

ENV PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

RUN python -m venv /opt/venv
ENV PATH=/opt/venv/bin:$PATH

COPY requirements.txt .
RUN TORCH="$(grep -E '^torch==' requirements.txt)" \
 && TORCHVISION="$(grep -E '^torchvision==' requirements.txt)" \
 && test -n "$TORCH" && test -n "$TORCHVISION" \
 && pip install "$TORCH" "$TORCHVISION" --index-url https://download.pytorch.org/whl/cpu \
 && pip install -r requirements.txt \
 && find /opt/venv -name '__pycache__' -type d -prune -exec rm -rf {} +


FROM python:3.13-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PATH=/opt/venv/bin:$PATH

RUN groupadd --gid 1000 app \
 && useradd --uid 1000 --gid 1000 --no-create-home --shell /usr/sbin/nologin app

COPY --from=build /opt/venv /opt/venv

WORKDIR /app
COPY app/ ./app/
# Service-account setup (deploy/qa/README.txt): docker compose run --rm sml python scripts/create_user.py
COPY scripts/create_user.py ./scripts/

USER 1000:1000

ENV SML_CONFIG=/config/sml.config \
    ANAKSOR_HOME=/models/ocr \
    OCR_DEVICE=cpu \
    OCR_ALLOW_DOWNLOAD=false \
    LOG_LEVEL=INFO

EXPOSE 8000

# 503 until the model is loaded (or when the DB is down); urlopen raises on non-2xx → unhealthy.
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/health', timeout=4)"]

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
