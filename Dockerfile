# syntax=docker/dockerfile:1

FROM node:22-slim AS frontend-build
WORKDIR /web
COPY web/package.json web/package-lock.json web/.npmrc ./
RUN --mount=type=cache,id=amicoscript-npm,target=/root/.npm npm ci
COPY web/ ./
RUN npm run build

FROM python:3.11-slim AS runtime

WORKDIR /app

# Keep FFmpeg for audio conversion and imports, and libsndfile for pyannote.
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg libsndfile1 \
    && rm -rf /var/lib/apt/lists/*

# Skip bytecode at build time and keep it out of the container's writable layer.
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONPATH=/app/backend

# Temporary staging area for uploaded files before they move to STORAGE_ROOT.
RUN mkdir -p backend/uploads
EXPOSE 8002
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8002"]

FROM runtime AS slim-deps
COPY backend/requirements.txt /tmp/requirements.txt
RUN --mount=type=cache,id=amicoscript-pip-cpu,target=/root/.cache/pip \
    pip install --no-compile -r /tmp/requirements.txt

FROM slim-deps AS full-deps

# Keep speaker diarization in the default image. Use the CPU index for Torch
# and TorchAudio so pip does not pull in the CUDA runtime from PyPI.
COPY backend/requirements-diarization.txt /tmp/requirements-diarization.txt
RUN --mount=type=cache,id=amicoscript-pip-cpu,target=/root/.cache/pip \
    pip install --no-compile torch torchaudio --index-url https://download.pytorch.org/whl/cpu \
    && pip install --no-compile -r /tmp/requirements-diarization.txt

# Keep application files separate so source edits do not reinstall dependencies.
FROM scratch AS app-files
COPY --link backend/ /app/backend/
COPY --link --from=frontend-build /frontend/ /app/frontend/
COPY --link scripts/meeting_watcher/ /app/scripts/meeting_watcher/
COPY --link scripts/colab_bridge.ipynb /app/scripts/
COPY --link VERSION /app/VERSION

FROM slim-deps AS slim
COPY --link --from=app-files /app/ /app/

FROM full-deps AS full
COPY --link --from=app-files /app/ /app/
