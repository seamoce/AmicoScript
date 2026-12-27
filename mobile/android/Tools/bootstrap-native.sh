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
mkdir -p "$scratch/onnxruntime" app/vendor/onnxruntime
# Headers only, for the ONNX Runtime 1.28.2 already inside the sherpa AAR.
while read -r hash name; do
  fetch "$scratch/onnxruntime/$name" "$hash" \
    "https://raw.githubusercontent.com/microsoft/onnxruntime/v1.28.2/include/onnxruntime/core/session/$name"
  cp "$scratch/onnxruntime/$name" app/vendor/onnxruntime/
done <<'HEADERS'
b69a133143c0da61782b2b02cc8a620d21ac139231fd211719776d10385135c1 onnxruntime_c_api.h
c6bf005e4063b7db911d0a6b030452bcb9d4fc5e87530a39d94c4a5fcd311b61 onnxruntime_cxx_api.h
97f960b1bc4a372918893ef4c77102dee725ccfce0d76607f4570b03e7e28325 onnxruntime_cxx_inline.h
db86df0f846b8d3bdbf429a5c76c5805293196575ca3c475878612591cd18e51 onnxruntime_ep_c_api.h
5ce3b054e798eced8d14f5b86e98692fd33470463f96194ce0700a2d53dd8721 onnxruntime_error_code.h
88b242845d25981633a0bbd1c148e273cf8bfb016ea3f57c4af41a06530f72b0 onnxruntime_float16.h
HEADERS
mkdir -p app/vendor/sherpa
cp "$scratch/sherpa-c-api.h" app/vendor/sherpa/c-api.h
cp "$scratch/sherpa.aar" app/libs/sherpa-onnx-2.0.4.aar
tar -xzf "$scratch/whisper.tar.gz" -C "$scratch"
mkdir -p app/vendor/whisper.cpp
cp -R "$scratch/whisper.cpp-$revision/." app/vendor/whisper.cpp/
