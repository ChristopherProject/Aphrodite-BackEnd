#!/usr/bin/env bash
# One bounded sample. Output is suitable for the local journal, without request data.
set -euo pipefail
umask 077
export LC_ALL=C
[[ $# = 0 ]] || exit 2
source "$(dirname -- "$0")/local.sh"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
gaps=()
for service in mongo app turn web; do
    health=''
    case $service in mongo|app) health=healthy ;; esac
    if ! id=$(container_id "$service") || ! ready "$id" "$health"; then gaps+=("$service"); fi
done
login || gaps+=(login)
policy || gaps+=(registration)
timeout 4 bash -c 'exec 3<>/dev/tcp/127.0.0.1/3478' 2>/dev/null || gaps+=(turn_listener)
openssl x509 -in "$VPS_HOME/tls/fullchain.pem" -checkend 1209600 -noout &>/dev/null || gaps+=(certificate)
fresh saved 93600 || gaps+=(backup_save)
fresh checked 691200 || gaps+=(backup_check)
if ! mongo=$(container_id mongo) ||
    ! location=$(engine inspect --format '{{range .Mounts}}{{if eq .Destination "/data/db"}}{{.Source}}{{end}}{{end}}' "$mongo" 2>/dev/null) ||
    [[ $location != /* ]] ||
    ! df -B1 --output=avail,pcent -- "$location" 2>/dev/null |
        awk 'NR==2 {ok=($1 >= 1073741824 && $2+0 < 90)} END {exit !ok}'; then
    gaps+=(database_disk)
fi
awk '/^MemTotal:/ {total=$2} /^MemAvailable:/ {free=$2}
     END {exit !(total>0 && free>=131072 && free>=0.1*total)}' /proc/meminfo || gaps+=(memory)
# Only print aggregates. Do not pipe container logs to a terminal or journal.
if ! web=$(container_id web) ||
    ! engine logs --since 5m --tail 50000 "$web" 2>/dev/null | awk -f "$here/http-counts.awk"; then
    gaps+=(http)
fi
if ((${#gaps[@]})); then
    printf 'VPS_ALERT %s\n' "${gaps[*]}"
    exit 1
fi
echo VPS_HEALTHY
