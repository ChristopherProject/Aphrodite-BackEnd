#!/usr/bin/env bash
# Commands are non-interactive. The repository must already exist.
set -euo pipefail
umask 077
export LC_ALL=C
here=$(cd -- "$(dirname -- "$0")" && pwd)
fail() { printf 'Backup operation stopped: %s\n' "$1" >&2; exit 1; }
: "${RESTIC_REPOSITORY:?set a dedicated restic repository}"
: "${RESTIC_PASSWORD_FILE:?set a protected restic password file}"
[[ -s $RESTIC_PASSWORD_FILE && $RESTIC_PASSWORD_FILE = /* ]] || fail 'missing password file'
[[ $RESTIC_REPOSITORY = /* || $RESTIC_REPOSITORY = *:* ]] || fail 'local repository must be absolute'
if [[ ${1:-} = check ]]; then
    exec restic check --read-data
fi

work=$(mktemp -d "${TMPDIR:-/tmp}/aphrodite-vault.XXXXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
[[ $work = /* ]] || fail 'TMPDIR must be absolute'
export BUNDLE=$work/bundle
mkdir "$BUNDLE"
# The MongoDB tools and mongosh read the same JSON (valid YAML) file.
mongo_step() {
    [[ $MONGO_CONFIG = /* && -s $MONGO_CONFIG ]] || fail 'missing Mongo configuration'
    MONGO_STEP=$1 mongosh --nodb --norc --quiet --file "$here/database.js"
}
check_names() {
    [[ $DATABASE =~ ^[a-zA-Z0-9_][a-zA-Z0-9_-]{0,62}$ ]] || fail 'invalid database'
    [[ $DATABASE != admin && $DATABASE != local && $DATABASE != config ]] || fail 'reserved database'
    [[ $MEDIA_BUCKET = @gridfs ]] && return 0
    [[ $MEDIA_BUCKET =~ ^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$ ]] || fail 'invalid media bucket'
}
media_copy() {
    # Never sync, delete or overwrite a different file.
    rclone copy "$1" "$2" --immutable --s3-no-check-bucket
    rclone check "$1" "$2" --download --s3-no-check-bucket
}
verify_keys() {
    for name in key totp; do
        [[ -s $1/$name && -f $1/$name && ! -L $1/$name ]] || fail 'required configuration missing'
    done
}
case ${1:-} in
    save)
        : "${DATABASE:?application database}" "${MEDIA_BUCKET:?source bucket}" "${KEY_DIRECTORY:?key directory}"
        : "${MONGO_CONFIG:?source database config}"
        export DATABASE MONGO_CONFIG
        check_names
        verify_keys "$KEY_DIRECTORY"
        mkdir "$BUNDLE/keys" "$BUNDLE/media"
        for name in key totp previous vapid-public vapid-private; do
            if [[ -f $KEY_DIRECTORY/$name && ! -L $KEY_DIRECTORY/$name ]]; then
                install -m 600 "$KEY_DIRECTORY/$name" "$BUNDLE/keys/$name"
            fi
        done
        verify_keys "$BUNDLE/keys"
        printf '%s\n' "$DATABASE" > "$BUNDLE/database"
        printf '%s\n' "$MEDIA_BUCKET" > "$BUNDLE/bucket"
        mongo_step inventory
        mongodump --config="$MONGO_CONFIG" --db="$DATABASE" --archive="$BUNDLE/mongo.archive" --quiet
        [[ -s $BUNDLE/mongo.archive ]] || fail 'empty MongoDB archive'
        if [[ $MEDIA_BUCKET != @gridfs ]]; then media_copy "media:$MEDIA_BUCKET" "$BUNDLE/media"; fi
        mongo_step confirm
        (
            cd "$BUNDLE"
            find . -type f -print0 | sort -z | xargs -0 sha256sum > "$work/manifest"
            mv "$work/manifest" SHA256SUMS
            restic backup --tag aphrodite-v1 .
        )
        restic check
        printf 'BACKUP_OK database media keyring\n'
        ;;
    restore)
        : "${RESTORE_DATABASE:?new database}" "${RESTORE_BUCKET:?fresh empty bucket or @gridfs}"
        : "${RESTORE_KEYS:?new absolute directory}" "${RESTORE_MONGO_CONFIG:?target database config}"
        [[ $RESTORE_DATABASE =~ ^aphrodite_restore_[a-z0-9_]{1,40}$ ]] || fail 'use a dedicated restore database'
        [[ $RESTORE_BUCKET = @gridfs || $RESTORE_BUCKET =~ ^aphrodite-restore-[a-z0-9-]{1,42}$ ]] || fail 'use a dedicated restore bucket'
        [[ $RESTORE_KEYS = /* && ! -e $RESTORE_KEYS && ! -L $RESTORE_KEYS ]] || fail 'key destination exists or is relative'
        [[ ${2:-} = latest || ${2:-} =~ ^[a-f0-9]{8,64}$ ]] || fail 'specify a snapshot ID or latest'
        filter=()
        if [[ $2 = latest ]]; then filter=(--tag aphrodite-v1); fi
        restic restore "$2" "${filter[@]}" --target "$BUNDLE" --verify
        [[ -z $(find "$BUNDLE" -type l -print -quit) ]] || fail 'unexpected symbolic link'
        (cd "$BUNDLE" && sha256sum --check --status SHA256SUMS)
        DATABASE=$(< "$BUNDLE/database")
        MEDIA_BUCKET=$(< "$BUNDLE/bucket")
        check_names
        verify_keys "$BUNDLE/keys"
        [[ $DATABASE != "$RESTORE_DATABASE" ]] || fail 'source is never a restore target'
        export MONGO_CONFIG=$RESTORE_MONGO_CONFIG RESTORE_DATABASE
        if [[ $MEDIA_BUCKET = @gridfs ]]; then
            [[ $RESTORE_BUCKET = @gridfs ]] || fail 'GridFS backup requires a GridFS restore'
        else
            [[ $RESTORE_BUCKET != @gridfs && $MEDIA_BUCKET != "$RESTORE_BUCKET" ]] || fail 'fresh object bucket required'
            rclone lsf "target:$RESTORE_BUCKET" --recursive --s3-no-check-bucket > "$work/list"
            [[ ! -s $work/list ]] || fail 'restore bucket already contains objects'
        fi
        mongo_step reserve
        mkdir -m 700 -- "$RESTORE_KEYS"
        mongorestore --config="$MONGO_CONFIG" --archive="$BUNDLE/mongo.archive" --stopOnError --quiet \
            --nsInclude="$DATABASE.*" --nsFrom="$DATABASE.*" --nsTo="$RESTORE_DATABASE.*"
        mongo_step verify
        if [[ $MEDIA_BUCKET != @gridfs ]]; then media_copy "$BUNDLE/media" "target:$RESTORE_BUCKET"; fi
        for file in "$BUNDLE"/keys/*; do
            install -m 600 "$file" "$RESTORE_KEYS/"
            cmp --silent "$file" "$RESTORE_KEYS/${file##*/}"
        done
        printf 'RESTORE_OK database media keyring\n'
        ;;
    *) fail 'usage: bash vault.sh save | check | restore SNAPSHOT' ;;
esac
