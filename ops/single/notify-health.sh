#!/usr/bin/env bash
# systemd invokes this once after each sample, including failures and timeouts.
set -euo pipefail
umask 077
export LC_ALL=C
home=${VPS_HOME:-/etc/aphrodite}
recipient="$home/monitor.recipient"
[[ -e $recipient ]] || exit 0
fail() { echo 'VPS_NOTIFICATION_FAILED' >&2; exit 1; }
[[ -n ${SERVICE_RESULT:-} && $home = /* && ! -L $home && $(stat -c %a "$home") = 700 &&
   -f $recipient && ! -L $recipient && $(stat -c %a "$recipient") = 600 ]] || fail
mapfile -t lines < "$recipient"
[[ ${#lines[@]} = 1 && ${lines[0]} =~ ^[a-zA-Z0-9][a-zA-Z0-9._+-]*@([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}$ ]] || fail
exec 9>"$home/monitor.lock"
flock -w 2 9 || fail
sent="$home/monitor.alerted"
if [[ $SERVICE_RESULT = success ]]; then
    [[ -e $sent ]] || exit 0
    subject='Aphrodite checks recovered'
    message='The latest host sample passed. Verify service recovery.'
else
    [[ ! -e $sent ]] || exit 0
    subject='Aphrodite checks failed'
    message='Check the local monitor journal and service status.'
fi
# No logs, request details, configuration or failure diagnostics enter the mail.
if ! printf 'To: %s\nSubject: %s\n\n%s\n' "${lines[0]}" "$subject" "$message" |
    env -i PATH="$PATH" timeout --kill-after=2s 10s sendmail -i -t 9>&- >/dev/null 2>&1; then
    fail
fi
if [[ $SERVICE_RESULT = success ]]; then rm -f -- "$sent"; else : > "$sent"; fi
