#!/usr/bin/env bash
set -euo pipefail
mkdir -p app/src/main/assets
url="https://raw.githubusercontent.com/chabandou/poise-android/2014cd0d06b2effa24b1ab1c95013f785f38dc80/app/src/main/assets/df3.weights"
out="app/src/main/assets/df3.weights"
curl --fail --location --silent --show-error "$url" --output "$out"
actual="$(git hash-object "$out")"
expected="aedd58e2c18895b0eb5a22df8b5052b40ad85770"
if [[ "$actual" != "$expected" ]]; then
  echo "Unexpected DeepFilterNet3 model weights: $actual" >&2
  exit 1
fi
echo "DeepFilterNet3 weights verified: $actual"
