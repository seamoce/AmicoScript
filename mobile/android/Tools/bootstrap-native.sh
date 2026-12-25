#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
scratch="${AMICO_SCRATCH:-$HOME/dev/agents/scratch/amico-android}/native"
mkdir -p "$scratch" app/libs app/vendor
fetch() {
  local dest="$1" hash="$2" url="$3"
  if ! printf '%s  %s\n' "$hash" "$dest" | shasum -a 256 -c --status; then
    curl --fail --location --retry 3 "$url" -o "$dest.part"
    printf '%s  %s\n' "$hash" "$dest.part" | shasum -a 256 -c
    mv "$dest.part" "$dest"
  fi
}
fetch "$scratch/sherpa.aar" 1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar
revision=96ec4d9823e9d0211944172da35f9f29134af990
fetch "$scratch/whisper.tar.gz" 4d46e659151f31535b3947e322a58b0c604d3cbe93dfb284294e989a19d25ad7 \
  "https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/$revision"
fetch "$scratch/sherpa-c-api.h" 584fab7e0a2e5efc2655fcf181f5949bf2fb506fbec0994c042cdf57b3ed277b \
  https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v2.0.4/sherpa-onnx/c-api/c-api.h
mkdir -p app/vendor/sherpa
cp "$scratch/sherpa-c-api.h" app/vendor/sherpa/c-api.h
cp "$scratch/sherpa.aar" app/libs/sherpa-onnx-2.0.4.aar
tar -xzf "$scratch/whisper.tar.gz" -C "$scratch"
mkdir -p app/vendor/whisper.cpp
cp -R "$scratch/whisper.cpp-$revision/." app/vendor/whisper.cpp/
