#!/usr/bin/env bash
# Downloads the two BirdNET model files into the app's assets. They are not stored in this
# repository (about 66 MB); CI runs this script before every build.
#
# Source: BirdNET-Go (https://github.com/tphakala/birdnet-go), pinned to one commit so the files
# can't change underneath the build. The sha256 check fails the build loudly if they ever do.
set -euo pipefail
cd "$(dirname "$0")/.."

DEST=app/src/main/assets/models
COMMIT=71f2c37a372a79b4fc2a6bfb27c710124c58a441
BASE="https://raw.githubusercontent.com/tphakala/birdnet-go/${COMMIT}/internal/classifier/data"

mkdir -p "$DEST"

fetch() {
  local name=$1 sha=$2
  if [ -f "$DEST/$name" ] && echo "$sha  $DEST/$name" | sha256sum -c --status; then
    echo "ok          $name"
    return
  fi
  echo "downloading $name"
  curl -fL --retry 3 --retry-delay 3 -o "$DEST/$name" "$BASE/$name"
  echo "$sha  $DEST/$name" | sha256sum -c -
}

# BirdNET v2.4 classifier: 3 s of 48 kHz audio -> 6522 species logits
fetch BirdNET_GLOBAL_6K_V2.4_Model_FP32.tflite 55f3e4055b1a13bfa9a2452731d0d34f6a02d6b775a334362665892794165e4c
# Location + week "range filter" model: (lat, lon, week) -> 6522 species scores
fetch BirdNET_GLOBAL_6K_V2.4_MData_Model_V2_FP16.tflite 1226f23fc20362617deb09178f366111b70cf085c2c82893f2814e5acedce6c2
