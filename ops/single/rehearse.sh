#!/usr/bin/env bash
# Run only on an isolated staging VPS. stdout contains aggregate measurements.
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."
[[ $# = 0 && -S /var/run/docker.sock ]] || { echo 'Local Linux Docker socket required. No arguments.' >&2; exit 2; }
revision=$(git rev-parse --verify HEAD)
verify_source() {
    [[ $revision =~ ^[0-9a-f]{40}$ && $(git rev-parse --verify HEAD) = "$revision" ]]
    changes=$(git status --porcelain --untracked-files=normal -- . ':(exclude)ops/node_modules/')
    [[ -z $changes ]] || { echo 'Use a clean checkout.' >&2; exit 2; }
    label=$(env -i PATH="$PATH" HOME="$HOME" DOCKER_HOST=unix:///var/run/docker.sock \
        docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' aphrodite-garden-check:local)
    [[ $label = "$revision" ]] || { echo 'Rebuild the staging image for this revision.' >&2; exit 2; }
}
verify_source
printf 'STAGING_REVISION %s\n' "$revision"
sh ops/single/check.sh | grep -E '^(VPS_RECOVERY_OK|VPS_OK) '
sh ops/single/garden-check.sh | grep -E '^(GARDEN_SINGLE_OK|STACK_LOAD|GARDEN_BOOKINGS) '
verify_source
echo STAGING_COMPLETE
