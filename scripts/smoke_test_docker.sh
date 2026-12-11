#!/usr/bin/env bash
# Check a locally built release image without a network or GPU.
set -euo pipefail

image=${1:?image reference required}
platform=${2:?platform required}
variant=${3:?variant required}
version=${4:?version required}

cid=$(docker run --pull=never --detach --platform "$platform" --network none \
    -e AMICOSCRIPT_AUTH=off -e GITHUB_OWNER= "$image")
cleanup() {
    if [[ $? -ne 0 ]]; then
        docker logs "$cid" >&2 || true
    fi
    docker rm --force "$cid" >/dev/null
}
trap cleanup EXIT

docker exec "$cid" ffmpeg -version >/dev/null
docker exec "$cid" python -m pip check
docker exec -i "$cid" python - "$version" "$variant" <<'PY'
import ctypes
from importlib.util import find_spec
import json
import re
import sys
import time
from urllib.request import urlopen

version, variant = sys.argv[1:]


def get(path):
    with urlopen(f"http://127.0.0.1:8002{path}", timeout=5) as response:
        return response.read()


for attempt in range(90):
    try:
        shell = get("/").decode()
        break
    except OSError:
        if attempt == 89:
            raise
        time.sleep(1)

assert json.loads(get("/api/version")) == {"version": version}
entrypoint = re.search(r'<script[^>]+src="(/assets/[^"\s]+\.js)"', shell)
assert entrypoint, "The packaged UI has no JavaScript entry point"
assert get(entrypoint[1]), "The packaged JavaScript entry point is empty"
assert get("/scripts/meeting_watcher/setup.sh")

if variant == "slim":
    assert find_spec("torch") is None and find_spec("pyannote") is None
else:
    from shims import inject_torchcodec_shim

    inject_torchcodec_shim()
    import torch
    import torchaudio
    from pyannote.audio import Pipeline

    assert Pipeline and torchaudio
    if variant == "full":
        assert torch.version.cuda is None
    elif variant == "cuda":
        assert torch.version.cuda and torch.version.cuda.startswith("12.")
        # CTranslate2 needs these sonames even if Torch can import on its own.
        for lib in ("libcublas.so.12", "libcublasLt.so.12", "libcudnn.so.9"):
            ctypes.CDLL(lib)
    else:
        raise ValueError(f"Unknown image variant: {variant}")

print(f"{variant} {version}: packaged UI, version, and dependencies passed")
PY
