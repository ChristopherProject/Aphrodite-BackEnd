# Shared by monitor and rollout. Only the operator's local Linux daemon is supported.
# Keep both commands independent of accidental shell overrides to Compose settings.
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
export VPS_HOME=${VPS_HOME:-/etc/aphrodite}
fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ $VPS_HOME = /* && ! -L $VPS_HOME && -d $VPS_HOME && $(stat -c %a "$VPS_HOME") = 700 ]] ||
    fail 'Private VPS_HOME unavailable'
site=$(sed -n 's/^SITE_NAME=//p' "$VPS_HOME/site.env")
[[ $site =~ ^([a-z0-9][a-z0-9-]*\.)+[a-z]{2,63}$ ]] || fail 'Invalid site name'

local_command() {
    env -i PATH="$PATH" HOME="$HOME" DOCKER_HOST=unix:///var/run/docker.sock VPS_HOME="$VPS_HOME" "$@"
}
engine() { local_command docker "$@"; }
stack() { local_command sh "$here/compose.sh" "$@"; }
container_id() {
    local id
    id=$(stack ps -aq "$1" 2>/dev/null) && [[ $id =~ ^[0-9a-f]{12,64}$ ]] && printf '%s\n' "$id"
}
ready() {
    local state
    state=$(engine inspect --format '{{.State.Status}}:{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$1" 2>/dev/null) &&
        [[ $state = running:healthy || ( -z $2 && $state = running: ) ]]
}
login() {
    # Never follow a redirect or make a request to an external server.
    local code
    code=$(curl -q --noproxy '*' --proto '=https' --max-time 8 --max-filesize 524288 \
        --resolve "$site:443:127.0.0.1" --silent --output "$work/login" --write-out '%{http_code}' \
        "https://$site/login") && [[ $code = 200 ]] && grep -q 'id="loginForm"' "$work/login"
}
fresh() {
    local marker="$VPS_HOME/backup.$1" age
    [[ -f $marker && ! -L $marker && -s $VPS_HOME/backup.env && -s $VPS_HOME/backup-password &&
        ! $VPS_HOME/backup.env -nt $marker && ! $VPS_HOME/backup-password -nt $marker ]] || return 1
    age=$(( $(date +%s) - $(stat -c %Y "$marker") ))
    (( age >= 0 && age <= $2 ))
}
policy() {
    local mode code
    mode=$(sed -n 's/^APHRODITE_BETA_MODE=//p' "$VPS_HOME/site.env") || return 1
    mode=${mode:-paused}
    [[ $mode =~ ^(paused|pilot|public)$ ]] &&
        code=$(curl -q --noproxy '*' --proto '=https' --max-time 8 --max-filesize 65536 \
            --resolve "$site:443:127.0.0.1" --silent --output "$work/beta" --write-out '%{http_code}' \
            "https://$site/web/beta") && [[ $code = 200 ]] &&
        grep -Eq '"mode"[[:space:]]*:[[:space:]]*"'"$mode"'"' "$work/beta"
}
