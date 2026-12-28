#!/bin/sh
set -eu
root=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
export VPS_HOME=${VPS_HOME:-/etc/aphrodite}
# Ignore accidental inherited overrides of generated secrets and the validated hostname.
unset SITE_NAME TURN_IPV4 DB_ADMIN_PASSWORD APP_DB_PASSWORD VPS_TURN VPS_JWT VPS_TOTP
exec docker compose --env-file "$VPS_HOME/site.env" --env-file "$VPS_HOME/keys/runtime.env" \
    -p aphrodite_vps -f "$root/compose.single.yaml" "$@"
