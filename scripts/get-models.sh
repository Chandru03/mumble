#!/usr/bin/env bash
# Downloads Mumble's models, checks them, and copies them to a connected phone.
#
#   scripts/get-models.sh                  everything: clean-up, English and Lithuanian (4.1 GB)
#   scripts/get-models.sh gemma english    only what you name: gemma, english, lithuanian
#   scripts/get-models.sh --no-push ...    download only
#
# Install Mumble first. With several devices connected, set ANDROID_SERIAL. Downloads are kept in
# models/ and picked up where they stopped if you run this again.
set -euo pipefail

PACKAGE=com.mumble.app
CACHE="$(cd "$(dirname "$0")/.." && pwd)/models"
HF=https://huggingface.co

push=true
wanted=()
for arg in "$@"; do
  case "$arg" in
    --no-push) push=false ;;
    gemma | english | lithuanian) wanted+=("$arg") ;;
    *) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 1 ;;
  esac
done
[ ${#wanted[@]} -gt 0 ] || wanted=(gemma english lithuanian)

# matches <file> <sha256>
matches() {
  [ -f "$1" ] || return 1
  local sum
  if command -v sha256sum >/dev/null; then sum=$(sha256sum "$1"); else sum=$(shasum -a 256 "$1"); fi
  [ "${sum%% *}" = "$2" ]
}

# fetch <file> <sha256> <url>
fetch() {
  local file="$CACHE/$1"
  if matches "$file" "$2"; then
    echo "  $1 is already here"
    return
  fi
  mkdir -p "$(dirname "$file")"
  echo "  $1"
  # Skipped if an earlier run got the whole file but stopped before checking it.
  matches "$file.part" "$2" ||
    curl --fail --location --progress-bar --continue-at - --output "$file.part" "$3"
  if ! matches "$file.part" "$2"; then
    echo "$1 doesn't have the expected checksum. Delete $file.part and run this again." >&2
    exit 1
  fi
  mv "$file.part" "$file"
}

gemma() {
  fetch gemma-4-E2B-it.litertlm 3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415 \
    "$HF/litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm"
}

english() {
  local name=sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8
  if matches "$CACHE/speech-en/encoder.int8.onnx" 11c856ea0e80397aeff33bdb14ff80e7adf67d331da1797626a9c57b16aa1250 &&
    matches "$CACHE/speech-en/tokens.txt" d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d; then
    echo "  speech-en is already here"
    return
  fi
  fetch "$name.tar.bz2" 146a05bee1b4469581783aa27b6d24e0c6fe3da95c7771bb869d84f3328a743d \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$name.tar.bz2"
  echo "  unpacking"
  mkdir -p "$CACHE/speech-en"
  tar -xjf "$CACHE/$name.tar.bz2" -C "$CACHE/speech-en" --strip-components 1 \
    "$name/encoder.int8.onnx" "$name/decoder.int8.onnx" "$name/joiner.int8.onnx" "$name/tokens.txt"
}

lithuanian() {
  local base="$HF/RobertasTa/kmynas-parakeet-lt-v4-onnx/resolve/3ea20ed7b12bdeeda97bfb4603e758635f154026"
  fetch speech-lt/encoder.int8.onnx 8f4dafb7d62ae117dc5f1133d44457b6ae8d4f91e6d899588581a519f14319dc "$base/encoder.int8.onnx"
  fetch speech-lt/decoder.int8.onnx 78246a6d979ddecf47b3c66b2c332a32cb60abef75b019692b78f2bcb3d9aad2 "$base/decoder.int8.onnx"
  fetch speech-lt/joiner.int8.onnx 0c965ab9c66720bb101ca6457c3c54dfd6d7780b668e8d0b641abef459b49cf5 "$base/joiner.int8.onnx"
  fetch speech-lt/tokens.txt fab30a2363a8eccd053cf0def763db0b2f9e37a4b321070698f36da013e448e4 "$base/vocab.txt"
}

if $push; then
  command -v adb >/dev/null || { echo "adb isn't on your PATH. It's part of the Android SDK platform tools." >&2; exit 1; }
  adb get-state >/dev/null
  if [ -z "$(adb shell pm path "$PACKAGE" || true)" ]; then
    echo "Install Mumble on the phone first: ./gradlew :app:installRelease" >&2
    exit 1
  fi
fi

for model in "${wanted[@]}"; do
  echo "Getting $model"
  "$model"
done

if ! $push; then
  echo "Done. The files are in $CACHE"
  exit 0
fi

target="/sdcard/Android/data/$PACKAGE/files/models"
adb shell mkdir -p "$target"
for model in "${wanted[@]}"; do
  case "$model" in
    gemma) files=gemma-4-E2B-it.litertlm ;;
    english) files=speech-en ;;
    lithuanian) files=speech-lt ;;
  esac
  echo "Copying $files to the phone"
  adb push "$CACHE/$files" "$target/"
done
echo "Done. Open Mumble: it loads the models by itself."
