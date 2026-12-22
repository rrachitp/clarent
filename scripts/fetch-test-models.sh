#!/usr/bin/env bash
# Downloads the models that tests need into .models/ (git-ignored) and checks each SHA-256 (M05, ADR 0009).
# CI runs this (cached by actions/cache); locally: bash scripts/fetch-test-models.sh, then
#   ./gradlew :ml:detect:testDebugUnitTest -Pmtl.detectorModel=.models/detector-v4-s_int8.onnx
# The URL and SHA-256 must match ml/runtime/src/main/assets/models/manifest.json (ModelManifestTest checks this file).
# `bash scripts/fetch-test-models.sh llm` gets the on-device language model instead (2.5 GB, M08): only the CI job for it does.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .models

fetch() {
  local name="$1" url="$2" sha="$3"
  local out=".models/$name"
  if [ -f "$out" ] && [ "$(sha256sum "$out" | cut -d' ' -f1)" = "$sha" ]; then
    echo "$name: cached, SHA-256 ok"
    return 0
  fi
  for attempt in 1 2 3; do
    if curl -fsSL --retry 2 -o "$out.tmp" "$url" && [ "$(sha256sum "$out.tmp" | cut -d' ' -f1)" = "$sha" ]; then
      mv "$out.tmp" "$out"
      echo "$name: downloaded, SHA-256 ok"
      return 0
    fi
    echo "$name: attempt $attempt failed" >&2
    sleep $((attempt * 5))
  done
  rm -f "$out.tmp"
  echo "::error::could not download $name with the expected SHA-256" >&2
  return 1
}

# LLM (keep in step with the manifest entry gemma-4-e2b)
if [ "${1:-}" = "llm" ]; then
  fetch gemma-4-E2B-it.litertlm \
    https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm \
    3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415
  exit 0
fi

# DETECTOR (keep in step with the manifest entry comic-detector-v4s)
fetch detector-v4-s_int8.onnx \
  https://huggingface.co/ogkalu/comic-text-and-bubble-detector/resolve/16e8a622f91fabc6b5b65c96d32d1183f8843546/detector-v4-s_int8.onnx \
  5fe9e4f576e49d4e7e8b0e029d6d3cdc252abd4694113e1cae120e62c931ea79

# OCR (keep in step with the manifest entry ppocr-v6s-manga)
fetch ppocr-rec-v6-small-manga.onnx \
  https://huggingface.co/fumetodev/PP-OCRv6_small_rec_manga_ONNX/resolve/1ef01f78c59f6f66389c9722fd2d0ab761680ea9/ppocr-rec-v6-small-manga.onnx \
  c5cc5038a98c3df3e2d37de5716f603e2b0bcd3536c74078fdd91876a48a25ef

# INPAINTING (keep in step with the manifest entry lama-manga)
fetch lama-manga_int8.onnx \
  https://huggingface.co/Liiesl/lama-manga-onnx-quant/resolve/51d07e18caf9b1258585d3706fec8986ccbb8cfb/lama-manga_int8.onnx \
  502ce98fbd8d030501040d4505daea0616003266f4eb82b1d27fd4fca5b55f4a
