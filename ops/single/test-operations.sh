#!/usr/bin/env bash
# No network or daemon. Substitute all system probes and a throwaway two-image stack.
set -euo pipefail
umask 077
here=$(cd -- "$(dirname -- "$0")" && pwd)
export VPS_HOME=$(mktemp -d)
trap 'rm -rf -- "$VPS_HOME"' EXIT
cd "$VPS_HOME"
mkdir bin keys
export PATH="$VPS_HOME/bin:$PATH"
echo 'SITE_NAME=chat.example.org' >site.env
echo 'APHRODITE_BETA_MODE=paused' >>site.env
echo 'test' >keys/runtime.env
echo 'fake' >backup-password
echo 'fake' >backup.env

cat >bin/docker <<'MOCK'
#!/usr/bin/env bash
set -eu
cd "$VPS_HOME"
case $1 in
    compose)
        case " $* " in
            *' config --quiet '* | *' build backup '* | *' stop app '*) ;;
            *' start app '*) echo started >>restarts ;;
            *' run --rm --no-deps backup '*) [[ ! -e fail-backup ]] ;;
            *' ps --status running '*) echo app ;;
            *' ps -aq '*)
                case ${!#} in
                    app) echo aaaaaaaaaaaa ;; mongo) echo bbbbbbbbbbbb ;;
                    web) echo cccccccccccc ;; turn) echo dddddddddddd ;;
                esac ;;
            *' up '*)
                [[ "$*" == *'/pinned.yaml up -d --wait --wait-timeout 180 --no-build --pull never --no-deps --force-recreate app' ]]
                [[ $VPS_APP_PIN = "$(cat app.pin)" ]]
                echo "sha256:$VPS_APP_PIN" >active
                cat active >>changes
                if [[ -e fail-candidate && $(cat active) = "$(cat candidate)" ]]; then exit 1; fi ;;
            *) exit 91 ;;
        esac ;;
    logs) cat status ;;
    inspect)
        case "$3" in
            '{{.Image}}') cat active ;;
            *Mounts*) echo /synthetic/data ;;
            *Health*)
                case $4 in
                    a*|b*) echo running:healthy ;;
                    *) echo running: ;;
                esac ;;
            *) exit 92 ;;
        esac ;;
    image)
        case "$2 $4" in
            *registration-policy*) cat policy ;;
            *image.revision*) cat revision ;;
            'tag '*) : ;;
            *) exit 93 ;;
        esac ;;
    *) exit 94 ;;
esac
MOCK
cat >bin/curl <<'MOCK'
#!/usr/bin/env bash
set -eu
while [[ $1 != --output ]]; do shift; done
case ${!#} in
    https://chat.example.org/login) echo '<form id="loginForm">' >"$2" ;;
    https://chat.example.org/web/beta)
        mode=paused
        if [[ -e "$VPS_HOME/bad-mode" && $(cat "$VPS_HOME/active") = "$(cat "$VPS_HOME/candidate")" ]]; then mode=public; fi
        printf '{"mode":"%s"}' "$mode" >"$2" ;;
    *) exit 96 ;;
esac
echo 200
MOCK
cat >bin/awk <<'MOCK'
#!/usr/bin/env bash
if [[ ${!#} = /proc/meminfo ]]; then exit 0; fi
exec /usr/bin/awk "$@"
MOCK
printf '#!/bin/sh\necho size used\necho 2147483648 50%%\n' >bin/df
printf '#!/bin/sh\ncat "$VPS_HOME/revision"\n' >bin/git
for fake in timeout sleep openssl; do printf '#!/bin/sh\nexit 0\n' >"bin/$fake"; done
chmod +x bin/*
hash() { printf '%s' "$1" | sha256sum | cut -c1-64; }
previous=sha256:$(hash old)
candidate=sha256:$(hash new)
revision=$(hash revision)
revision=${revision:0:40}
echo "$previous" >active
echo "$candidate" >candidate
echo "$revision" >revision
echo beta-v1 >policy
echo 'APHRODITE_HTTP 200' >status
touch changes
reject() {
    if "$@" >out 2>&1; then echo 'Expected a failed check' >&2; exit 1; fi
}
monitor() { bash "$here/monitor.sh"; }
backup() { sh "$here/backup.sh" "$@"; }
roll() { bash "$here/rollout.sh" "$@"; }
deploy() { roll deploy "$candidate" "$revision" --compatible; }
reject monitor
grep -q 'backup_save backup_check' out
reject deploy
touch fail-backup
reject backup save
[[ ! -e backup.saved && $(cat restarts) = started ]]
rm fail-backup
backup save
reject deploy
backup check
monitor >out
grep -q '^VPS_HEALTHY$' out
touch -d '2 days ago' backup.saved
reject monitor
grep -q backup_save out
reject deploy
backup save
backup check
printf 'unexpected-private-field\nAPHRODITE_HTTP 500\nAPHRODITE_HTTP 502\nAPHRODITE_HTTP 503\n' >>status
reject monitor
grep -q '^responses=4 errors_5xx=3$' out
if grep -q 'unexpected-private-field' out; then exit 1; fi
reject deploy
for ((i=0; i<146; i++)); do echo 'APHRODITE_HTTP 200'; done >>status
monitor >out
grep -q '^responses=150 errors_5xx=3$' out
: >status
reject monitor
grep -q 'VPS_ALERT http' out
echo 'APHRODITE_HTTP 200' >status
reject roll deploy "$candidate" "$revision"
reject roll deploy "$candidate" "0000000000000000000000000000000000000000" --compatible
echo prior >policy
reject deploy
echo beta-v1 >policy
exec 8>backup.lock
flock -n 8
reject deploy
flock -u 8
[[ ! -s changes ]]
deploy >out
grep -q VPS_DEPLOY_OK out
[[ $(cat active) = "$candidate" ]]
reject sh "$here/start.sh"
echo "sha256:$(hash unrelated)" >active
reject roll rollback --compatible
echo "$candidate" >active
cp site.env baseline
echo 'APHRODITE_BETA_MODE=public' >>site.env
reject roll rollback --compatible
[[ $(cat active) = "$candidate" ]]
mv baseline site.env
roll rollback --compatible >out
grep -q VPS_ROLLBACK_OK out
[[ $(cat active) = "$previous" ]]
reject roll rollback --compatible
for fault in fail-candidate bad-mode; do
    touch "$fault"
    reject deploy
    grep -q VPS_ROLLBACK_OK out
    [[ $(cat active) = "$previous" && ! -e rollback.state ]]
    rm "$fault"
done
[[ $(wc -l <changes) = 6 ]]
echo 'VPS_OPERATIONS_OK status privacy backup stale interrupted policy rollback'

# Isolate delivery completely, even when the host happens to have a mailer.
mkdir mailbin
for tool in env timeout stat flock rm; do ln -s "/usr/bin/$tool" "mailbin/$tool"; done
cat >mailbin/sendmail <<'MOCK'
#!/bin/bash
[[ $* = '-i -t' && -z ${PRIVATE_FIELD:-} ]] || exit 2
if [[ -e fail-mail ]]; then echo 'private-mailer-diagnostic' >&2; exit 1; fi
while IFS= read -r line; do printf '%s\n' "$line"; done >>outbox
MOCK
chmod +x mailbin/sendmail
notify() {
    SERVICE_RESULT=$1 PRIVATE_FIELD=private-canary PATH="$VPS_HOME/mailbin" /bin/bash "$here/notify-health.sh"
}
notify exit-code
[[ ! -e outbox ]]
printf 'staff@example.test\nBcc: extra@example.test\n' >monitor.recipient
reject notify exit-code
[[ ! -e outbox ]]
echo 'staff@example.test' >monitor.recipient
notify success
[[ ! -e outbox ]]
touch fail-mail
reject notify exit-code
[[ ! -e monitor.alerted && ! -e outbox && $(cat out) = VPS_NOTIFICATION_FAILED ]]
rm fail-mail
notify timeout
notify exit-code
[[ -e monitor.alerted && $(grep -c '^Subject:' outbox) = 1 ]]
touch fail-mail
reject notify success
[[ -e monitor.alerted ]]
rm fail-mail
notify success
notify success
[[ ! -e monitor.alerted && $(grep -c '^Subject:' outbox) = 2 ]]
grep -q '^Subject: Aphrodite checks failed$' outbox
grep -q '^Subject: Aphrodite checks recovered$' outbox
if grep -q 'private\|VPS_ALERT\|HTTP' outbox; then exit 1; fi
echo 'VPS_NOTIFICATION_OK opt_in deduplicated retry recovery'
