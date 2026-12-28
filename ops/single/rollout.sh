#!/usr/bin/env bash
# Switch a single app image after a compatibility review. Never migrate or restore data.
set -euo pipefail
umask 077
export LC_ALL=C
source "$(dirname -- "$0")/local.sh"
usage='Use deploy SHA256_IMAGE_ID GIT_REVISION --compatible or rollback --compatible'
case ${1:-} in
    deploy) [[ $# = 4 && $4 = --compatible && $2 =~ ^sha256:[a-f0-9]{64}$ && $3 =~ ^[a-f0-9]{40}$ ]] || fail "$usage" ;;
    rollback) [[ $# = 2 && $2 = --compatible ]] || fail "$usage" ;;
    *) fail "$usage" ;;
esac
exec 9>"$VPS_HOME/backup.lock"
flock -n 9 || fail 'Backup or rollout in progress'
work=$(mktemp -d "$VPS_HOME/.rollout.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
state="$VPS_HOME/rollback.state"
pin="$VPS_HOME/app.pin"
config_id() {
    sha256sum "$VPS_HOME/site.env" "$VPS_HOME/keys/runtime.env" "$here/../../compose.single.yaml" \
        "$here/pinned.yaml" | sha256sum | cut -d' ' -f1
}
config=$(config_id)
image_of() { engine inspect --format '{{.Image}}' "$1"; }
compatible() {
    [[ $1 =~ ^sha256:[a-f0-9]{64}$ ]] &&
        [[ $(engine image inspect --format '{{index .Config.Labels "it.adrian.aphrodite.registration-policy"}}' "$1") = beta-v1 ]]
}
switch_image() {
    local target=$1 tag="aphrodite-local:${1#sha256:}" id
    [[ $(config_id) = "$config" ]] || return 1
    engine image tag "$target" "$tag" || return 1
    printf '%s\n' "${target#sha256:}" > "$work/app.pin" && mv -T "$work/app.pin" "$pin" || return 1
    stack up -d --wait --wait-timeout 180 --no-build --pull never --no-deps --force-recreate app || return 1
    id=$(container_id app) && [[ $(image_of "$id") = "$target" ]] && ready "$id" healthy || return 1
    # The Nginx resolver caches the preceding app address for up to five seconds.
    for attempt in 1 2 3 4; do
        if login && policy; then return 0; fi
        sleep 2
    done
    return 1
}
stack config --quiet
if [[ $1 = deploy ]]; then
    candidate=$2
    [[ $(git -C "$here" rev-parse --verify HEAD) = "$3" ]] || fail 'Checkout revision mismatch'
    [[ $(engine image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$candidate") = "$3" ]] ||
        fail 'Candidate revision mismatch'
    fresh saved 93600 && fresh checked 93600 && [[ ! $VPS_HOME/backup.saved -nt $VPS_HOME/backup.checked ]] ||
        fail 'Save and check a current backup first'
    id=$(container_id app) && ready "$id" healthy && previous=$(image_of "$id") ||
        fail 'Expected one healthy current application'
    [[ $candidate != "$previous" ]] || fail 'Already running that image'
    compatible "$previous" && compatible "$candidate" || fail 'Incompatible registration policy'
    [[ ! -e $pin || $(cat "$pin") = "${previous#sha256:}" ]] || fail 'Active pin mismatch'
    bash "$here/monitor.sh" || fail 'Baseline monitoring failed'
    engine image tag "$previous" "aphrodite-local:${previous#sha256:}"
    printf '%s %s %s\n' "$previous" "$candidate" "$config" > "$work/rollback.state"
    mv -T "$work/rollback.state" "$state"
    if switch_image "$candidate"; then echo VPS_DEPLOY_OK; exit 0; fi
    echo 'Release check failed. Restoring previous app image.' >&2
else
    [[ -s $state && ! -L $state ]] || fail 'No rollback checkpoint'
    read -r previous candidate saved < "$state"
    [[ $saved = "$config" && $candidate =~ ^sha256:[a-f0-9]{64}$ ]] || fail 'Configuration changed'
    compatible "$previous" || fail 'Missing or incompatible previous image'
    # Allow retry after an interrupted switch, including the gap between containers.
    id=$(stack ps -aq app)
    if [[ -n $id ]]; then
        [[ $id =~ ^[a-f0-9]{12,64}$ ]] || fail 'Ambiguous current application'
        current=$(image_of "$id")
        [[ $current = "$candidate" || $current = "$previous" ]] || fail 'Unexpected current image'
    fi
fi
switch_image "$previous" || fail 'ROLLBACK_FAILED. Keep maintenance active and inspect the local stack.'
rm -f -- "$state"
echo VPS_ROLLBACK_OK
[[ $1 = rollback ]] || exit 1
