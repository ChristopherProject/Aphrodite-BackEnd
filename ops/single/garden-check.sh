#!/bin/sh
# Exercise a fixed, disposable local development stack. Never consume a deployed site's files.
set -eu
umask 077
cd "$(dirname "$0")/../.."
test "$#" -eq 0 || { echo 'No arguments or remote targets allowed.' >&2; exit 2; }
test -S /var/run/docker.sock || { echo 'Local Linux Docker socket required.' >&2; exit 2; }
project="aphrodite_garden_$(openssl rand -hex 12)"
empty=$(mktemp)
trap 'rm -f -- "$empty"' EXIT
local_docker() {
    env -i PATH="$PATH" HOME="$HOME" DOCKER_HOST=unix:///var/run/docker.sock docker "$@"
}
stack() {
    local_docker compose -p "$project" --env-file "$empty" -f compose.yaml -f ops/single/garden-check.yaml "$@"
}
stack config --quiet
test -z "$(stack ps -aq)" || exit 2
cleanup() {
    status=$?
    stack down --volumes --timeout 5 || status=1
    rm -f -- "$empty"
    exit "$status"
}
trap cleanup EXIT
stack up -d --wait --wait-timeout 240 --pull never --no-build app
test "$(local_docker port "$(stack ps -q app)" 8080/tcp | sort | tr '\n' ' ')" = "127.0.0.1:8080 127.0.0.1:8081 "
test "$(stack port mailpit 8025)" = "127.0.0.1:8025"
test "$(stack ps --services --status running | sort | tr '\n' ' ')" = "app mailpit mongo "
# The existing test expects these two loopback origins. Both lead to the same JVM here.
env -i PATH="$PATH" HOME="$HOME" node ops/browser-beta.mjs
# Measure a single functional journey, including browser startup and synthetic signups.
start=$(date +%s%3N)
env -i PATH="$PATH" HOME="$HOME" node ops/browser-garden.mjs
echo "GARDEN_SINGLE_OK users=3 jvms=1 journey_ms=$(($(date +%s%3N) - start))"
env -i PATH="$PATH" HOME="$HOME" node ops/workload.mjs --single-jvm
