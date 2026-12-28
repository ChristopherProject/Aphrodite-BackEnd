#!/usr/bin/env bash
# Runs only in the transient backup container of the disposable VPS rehearsal.
set -euo pipefail
umask 077
export RESTIC_REPOSITORY=/tmp/rehearsal
export RESTORE_KEYS=/tmp/recovered-keys RESTORE_BUCKET=@gridfs
export RESTORE_DATABASE=aphrodite_restore_rehearsal RESTORE_MONGO_CONFIG=/tmp/target.json
IFS= read -r setting < /rehearsal.env
REHEARSAL_PASSWORD=${setting#REHEARSAL_PASSWORD=}
[[ $REHEARSAL_PASSWORD =~ ^[0-9a-f]{64}$ ]]
printf '{"uri":"mongodb://recovery:%s@mongo:27017/?authSource=%s"}\n' \
    "$REHEARSAL_PASSWORD" "$RESTORE_DATABASE" > "$RESTORE_MONGO_CONFIG"
fixture() {
    FIXTURE_STEP=$1 mongosh --nodb --norc --quiet --file /check-restore.js
}
fixture seed
restic init
bash vault.sh save
bash vault.sh check
bash vault.sh restore latest
cmp "$KEY_DIRECTORY/key" "$RESTORE_KEYS/key"
cmp "$KEY_DIRECTORY/totp" "$RESTORE_KEYS/totp"
fixture restored
