#!/bin/sh
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
home=${VPS_HOME:-/etc/aphrodite}
if [ -e "$home/app.pin" ]; then
    echo 'Release image pinned. Use compose.sh up --no-build or rollout.sh.' >&2
    exit 1
fi
if [ ! -e "$home/keys" ] && docker volume inspect aphrodite_vps_database >/dev/null 2>&1; then
    echo 'Existing database but no keyring. Recover the original keyring first.' >&2
    exit 1
fi
sh "$here/setup.sh"
sh "$here/compose.sh" config --quiet
exec sh "$here/compose.sh" up -d --wait --wait-timeout 240 --build
