#!/bin/sh
# A short write pause makes standalone MongoDB snapshots consistent.
set -eu
umask 077
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
home=${VPS_HOME:-/etc/aphrodite}
test -s "$home/backup-password" && test -s "$home/backup.env" || {
    echo 'Configure the external restic repository before scheduling backups.' >&2; exit 1;
}
exec 9>"$home/backup.lock"
flock -n 9 || exit 1
stack() { sh "$here/compose.sh" -f "$here/backup.yaml" "$@"; }
case ${1:-save} in
    save) rm -f -- "$home/backup.saved" ;;
    check) rm -f -- "$home/backup.checked" ;;
esac
stack build backup
case ${1:-save} in
    init) exec sh "$here/compose.sh" -f "$here/backup.yaml" run --rm --no-deps --entrypoint restic backup init ;;
    check)
        stack run --rm --no-deps backup check
        touch "$home/backup.checked"
        ;;
    save)
        stack ps --status running --services | grep -qx app
        trap 'stack start app' EXIT
        stack stop app
        stack run --rm --no-deps backup save
        stack start app
        trap - EXIT
        touch "$home/backup.saved"
        ;;
    *) echo 'Usage: sh ops/single/backup.sh init | save | check' >&2; exit 1 ;;
esac
