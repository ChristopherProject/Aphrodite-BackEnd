#!/bin/sh
# Package self-hosted JS libraries for standalone WAR builds.
set -eu
dest=$(CDPATH= cd -- "$(dirname "$0")/../src/main/resources/static/js" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
cd "$tmp"
npm install --ignore-scripts --no-audit --no-fund --no-save tweetnacl@1.0.3 qrcode-generator@1.4.4 jsqr@1.4.0 livekit-client@2.15.6
cp node_modules/tweetnacl/nacl-fast.min.js node_modules/qrcode-generator/qrcode.js \
  node_modules/jsqr/dist/jsQR.js node_modules/livekit-client/dist/livekit-client.umd.js "$dest/"
