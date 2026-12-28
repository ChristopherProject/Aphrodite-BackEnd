#!/bin/sh
# Use only the disposable, loopback-only CI stack. Incoming media ports
# remain on the host's Docker bridge and are not published to the network.
set -eu
test "$GITHUB_ACTIONS" = true
test "$COMPOSE_PROJECT_NAME" = "aphrodite_ci_${GITHUB_RUN_ID}_${GITHUB_RUN_ATTEMPT}"
test "$COMPOSE_FILE" = "compose.yaml:compose.scale.yaml"
export COMPOSE_FILE="$COMPOSE_FILE:ops/compose.sfu.yaml"
APHRODITE_SFU_KEY=$(openssl rand -hex 12)
APHRODITE_SFU_SECRET=$(openssl rand -hex 32)
export APHRODITE_SFU_KEY APHRODITE_SFU_SECRET
trap 'docker compose rm -sf livekit >/dev/null' EXIT
docker compose up -d --no-deps livekit
docker compose up -d --no-deps --wait --wait-timeout 240 app app2
curl -fsS --retry 5 --retry-connrefused --retry-delay 1 --max-time 5 http://127.0.0.1:7880/ >/dev/null
APHRODITE_TEST_SFU=true node ops/browser-community.mjs
