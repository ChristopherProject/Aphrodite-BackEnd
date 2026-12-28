#!/usr/bin/env bash
# Runs inside the throwaway, network-isolated toolbox with a tmpfs at /exercise.
set -euo pipefail
umask 077
cd /opt/backup
export TMPDIR=/exercise HOME=/exercise
export RESTIC_REPOSITORY=/exercise/repo RESTIC_PASSWORD_FILE=/exercise/password
export DATABASE=aphrodite_fixture RESTORE_DATABASE=aphrodite_restore_drill
export MONGO_CONFIG=/exercise/source.json RESTORE_MONGO_CONFIG=/exercise/destination.json
export MEDIA_BUCKET=aphrodite-fixture RESTORE_BUCKET=aphrodite-restore-drill
export KEY_DIRECTORY=/exercise/keys RESTORE_KEYS=/exercise/recovered
export RCLONE_CONFIG=/exercise/rclone.conf
printf '%s\n' '{"uri":"mongodb://source:27017"}' > "$MONGO_CONFIG"
printf '%s\n' '{"uri":"mongodb://destination:27017"}' > "$RESTORE_MONGO_CONFIG"
mkdir "$KEY_DIRECTORY"
for file in "$RESTIC_PASSWORD_FILE" "$KEY_DIRECTORY/key" "$KEY_DIRECTORY/totp" "$KEY_DIRECTORY/vapid-private"; do
    od -An -N32 -tx1 /dev/urandom | tr -d '[:space:]' > "$file"
done
for remote in media target; do
    cat >> "$RCLONE_CONFIG" <<EOF
[$remote]
type = s3
provider = Other
endpoint = http://objects:9090
region = us-east-1
force_path_style = true
access_key_id = local-fixture
secret_access_key = local-fixture
EOF
done
for i in {1..60}; do
    if rclone lsd media: --retries 1 --low-level-retries 1 >/dev/null 2>&1; then break; fi
    sleep 1
done
rclone mkdir "media:$MEDIA_BUCKET"
rclone mkdir "target:$RESTORE_BUCKET"
printf 'sample photo bytes\n' > /exercise/photo.png
rclone copyto /exercise/photo.png "media:$MEDIA_BUCKET/photo/42/image.png"
FIXTURE_STEP=seed mongosh --nodb --norc --quiet --file fixtures.js
restic init
bash vault.sh save
bash vault.sh check
bash vault.sh restore latest
FIXTURE_STEP=restored mongosh --nodb --norc --quiet --file fixtures.js
FIXTURE_STEP=source mongosh --nodb --norc --quiet --file fixtures.js
cmp "$KEY_DIRECTORY/key" "$RESTORE_KEYS/key"
cmp "$KEY_DIRECTORY/totp" "$RESTORE_KEYS/totp"
cmp "$KEY_DIRECTORY/vapid-private" "$RESTORE_KEYS/vapid-private"
rclone cat "target:$RESTORE_BUCKET/photo/42/image.png" | cmp /exercise/photo.png -
rclone cat "media:$MEDIA_BUCKET/photo/42/image.png" | cmp /exercise/photo.png -
# Reusing an occupied bucket, database or key path must fail before data is written.
if RESTORE_KEYS=/exercise/another bash vault.sh restore latest >/exercise/refusal 2>&1; then exit 1; fi
grep -q 'restore bucket already contains objects' /exercise/refusal
if RESTORE_KEYS=/exercise/another MONGO_CONFIG="$RESTORE_MONGO_CONFIG" BUNDLE=/exercise MONGO_STEP=reserve \
    mongosh --nodb --norc --quiet --file database.js >/exercise/refusal 2>&1; then exit 1; fi
grep -q 'Restore database is occupied' /exercise/refusal
if bash vault.sh restore latest >/exercise/refusal 2>&1; then exit 1; fi
grep -q 'key destination exists' /exercise/refusal
echo 'RESTORE_DRILL_OK restic mongo private_story room_media object_bytes config_keys non_destructive'
# The compact profile keeps all binaries in GridFS. It never needs a remote media client.
unset RCLONE_CONFIG
export MEDIA_BUCKET=@gridfs RESTORE_BUCKET=@gridfs
export RESTORE_KEYS=/exercise/recovered_single RESTORE_DATABASE=aphrodite_restore_single
export RESTIC_REPOSITORY=/exercise/repo_single
restic init
bash vault.sh save
bash vault.sh restore latest
FIXTURE_STEP=restored mongosh --nodb --norc --quiet --file fixtures.js
cmp "$KEY_DIRECTORY/key" "$RESTORE_KEYS/key"
echo 'GRIDFS_RESTORE_OK private_story room_media local_assets keys'
