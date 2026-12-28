#!/bin/sh
set -eu
root=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
export VPS_HOME=${VPS_HOME:-/etc/aphrodite}
# Ignore accidental inherited overrides of generated secrets and the validated hostname.
unset SITE_NAME TURN_IPV4 DB_ADMIN_PASSWORD APP_DB_PASSWORD VPS_TURN VPS_JWT VPS_TOTP
unset APHRODITE_BETA_MODE APHRODITE_BETA_VERSION APHRODITE_BETA_OPERATOR APHRODITE_BETA_CONTACT
unset APHRODITE_BETA_BASIS APHRODITE_BETA_RECIPIENTS APHRODITE_BETA_RETENTION GARDEN_PILOT_SEATS
if [ -e "$VPS_HOME/app.pin" ]; then
    VPS_APP_PIN=$(cat "$VPS_HOME/app.pin")
    case "$VPS_APP_PIN" in *[!0-9a-f]*) exit 1 ;; esac
    test "${#VPS_APP_PIN}" = 64 || exit 1
    export VPS_APP_PIN
    set -- -f "$root/ops/single/pinned.yaml" "$@"
fi
exec docker compose --env-file "$VPS_HOME/site.env" --env-file "$VPS_HOME/keys/runtime.env" \
    -p aphrodite_vps -f "$root/compose.single.yaml" "$@"
