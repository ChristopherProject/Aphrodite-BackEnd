#!/bin/sh
# A short write pause makes standalone MongoDB snapshots consistent.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
home=${VPS_HOME:-/etc/aphrodite}
test -s "$home/backup-password" && test -s "$home/backup.env" || {
    echo 'Configure the external restic repository before scheduling backups.' >&2; exit 1;
}
exec 9>"$home/backup.lock"
flock -n 9 || exit 1
stack() { sh "$here/compose.sh" -f "$here/backup.yaml" "$@"; }
stack build backup
case ${1:-save} in
    init) exec sh "$here/compose.sh" -f "$here/backup.yaml" run --rm --no-deps --entrypoint restic backup init ;;
    check) exec sh "$here/compose.sh" -f "$here/backup.yaml" run --rm --no-deps backup check ;;
    save)
        stack ps --status running --services | grep -qx app
        trap 'stack start app' EXIT
        stack stop app
        stack run --rm --no-deps backup save
        ;;
    *) echo 'Usage: sh ops/single/backup.sh init | save | check' >&2; exit 1 ;;
esac
