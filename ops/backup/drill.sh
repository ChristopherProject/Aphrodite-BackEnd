#!/usr/bin/env bash
# A private Compose project. Never reuse the name, volumes or network of the running stack.
set -euo pipefail
cd "$(dirname "$0")"
project="aphrodite_drill_$(tr -d '-' < /proc/sys/kernel/random/uuid)"
compose=(docker compose --env-file /dev/null -p "$project" -f drill.compose.yaml)
trap '"${compose[@]}" down --volumes --timeout 5' EXIT
"${compose[@]}" up --build --abort-on-container-exit --exit-code-from exercise
