#!/bin/sh
# Synthetic certificate and throwaway data. Only loopback TLS and TURN are published.
set -eu
umask 077
root=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
bash "$root/ops/single/test-operations.sh"
VPS_HOME=$(mktemp -d)
export VPS_HOME
project=aphrodite_check_$(openssl rand -hex 8)
trap 'rm -rf -- "$VPS_HOME"' EXIT
mkdir "$VPS_HOME/tls"
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj '/CN=chat.example.org' \
    -addext 'subjectAltName=DNS:chat.example.org' -keyout "$VPS_HOME/tls/privkey.pem" \
    -out "$VPS_HOME/tls/fullchain.pem" 2>/dev/null
sed 's/^SMTP_PASSWORD=$/SMTP_PASSWORD=local-only/' "$root/ops/single/site.env.example" > "$VPS_HOME/site.env"
sh "$root/ops/single/setup.sh"
cp "$VPS_HOME/keys/runtime.env" "$VPS_HOME/check"
sh "$root/ops/single/setup.sh"
cmp "$VPS_HOME/check" "$VPS_HOME/keys/runtime.env"
mv "$VPS_HOME/keys" "$VPS_HOME/import-keys"
sh "$root/ops/single/setup.sh"
cmp "$VPS_HOME/import-keys/key" "$VPS_HOME/keys/key"
cmp "$VPS_HOME/import-keys/totp" "$VPS_HOME/keys/totp"
if [ "${1:-}" = prepare ]; then echo VPS_KEYRING_OK; exit; fi
test "$#" -eq 0 && test -S /var/run/docker.sock || { echo 'Local Linux Docker socket required. No remote targets.' >&2; exit 2; }
# The drill uses a new account restricted to a second namespace on this same test server.
printf 'REHEARSAL_PASSWORD=%s\n' "$(openssl rand -hex 32)" > "$VPS_HOME/rehearsal.env"
cat "$VPS_HOME/rehearsal.env" >> "$VPS_HOME/keys/runtime.env"
cat > "$VPS_HOME/restore-init.js" <<'EOF'
db.getSiblingDB('aphrodite_restore_rehearsal').createUser({
    user:'recovery', pwd:process.env.REHEARSAL_PASSWORD,
    roles:[{role:'readWrite', db:'aphrodite_restore_rehearsal'}]
});
EOF
# The official image initializes as its unprivileged user. No credentials in this file.
chmod 0444 "$VPS_HOME/restore-init.js"
cat > "$VPS_HOME/restored.yaml" <<'EOF'
services:
  app:
    environment:
      MONGO_URI: mongodb://recovery:${REHEARSAL_PASSWORD}@mongo:27017/aphrodite_restore_rehearsal?authSource=aphrodite_restore_rehearsal
      MONGO_DATABASE: aphrodite_restore_rehearsal
EOF
cat > "$VPS_HOME/ci.yaml" <<'EOF'
services:
  mongo:
    environment:
      REHEARSAL_PASSWORD: ${REHEARSAL_PASSWORD}
    volumes:
      - ${VPS_HOME}/restore-init.js:/docker-entrypoint-initdb.d/20-recovery.js:ro
  web:
    ports: !override ["127.0.0.1:18443:443"]
  turn:
    ports: !override ["127.0.0.1:13478:3478/tcp"]
EOF
isolated() {
    env -i PATH="$PATH" HOME="$HOME" DOCKER_HOST=unix:///var/run/docker.sock VPS_HOME="$VPS_HOME" "$@"
}
stack() {
    isolated docker compose -p "$project" --env-file "$VPS_HOME/site.env" --env-file "$VPS_HOME/keys/runtime.env" \
        -f "$root/compose.single.yaml" -f "$VPS_HOME/ci.yaml" "$@"
}
cleanup() {
    status=$?
    if [ "$status" -ne 0 ]; then
        stack ps || :
        stack logs --tail 100 app web | grep -E 'Error|Exception|failed|Caused by' | sed -E 's#mongodb://[^ ]+#mongodb://[redacted]#g' || :
    fi
    stack -f "$root/ops/single/backup.yaml" down --volumes --timeout 5 || stack down --volumes --timeout 5
    rm -rf -- "$VPS_HOME"
}
stack config --quiet
existing=$(stack ps -aq)
test -z "$existing" || exit 2
trap cleanup EXIT
isolated sh "$root/ops/single/compose.sh" config --quiet
cp "$root/ops/single/backup.env.example" "$VPS_HOME/backup.env"
openssl rand -hex 32 > "$VPS_HOME/backup-password"
isolated sh "$root/ops/single/compose.sh" -f "$root/ops/single/backup.yaml" config --quiet
test "$(stack config --services | sort | tr '\n' ' ')" = "app mongo turn web "
stack up -d --build --wait --wait-timeout 240
test "$(isolated docker inspect --format '{{index .Config.Labels "it.adrian.aphrodite.registration-policy"}}' "$(stack ps -q app)")" = beta-v1
isolated docker inspect --format '{{.Image}}' "$(stack ps -q app)" | sed 's/^sha256://' > "$VPS_HOME/app.pin"
isolated sh "$root/ops/single/compose.sh" config --quiet
rm "$VPS_HOME/app.pin"
stack exec -T web nginx -T > "$VPS_HOME/nginx"
grep -Fq 'APHRODITE_HTTP $status' "$VPS_HOME/nginx"
grep -Eq '^ +ssl_protocols TLSv1[.]2 TLSv1[.]3;$' "$VPS_HOME/nginx"
grep -Eq '^ +ssl_session_tickets off;$' "$VPS_HOME/nginx"
grep -Eq '^ +ssl_ciphers ECDHE-(RSA|ECDSA)-(AES128-GCM-SHA256|AES256-GCM-SHA384|CHACHA20-POLY1305)(:ECDHE-(RSA|ECDSA)-(AES128-GCM-SHA256|AES256-GCM-SHA384|CHACHA20-POLY1305))*;$' "$VPS_HOME/nginx"
login() {
    curl "$@" --noproxy '*' --cacert "$VPS_HOME/tls/fullchain.pem" --resolve chat.example.org:18443:127.0.0.1 \
        --retry 8 --retry-connrefused --retry-delay 2 --max-time 10 -fsS -D "$VPS_HOME/headers" \
        https://chat.example.org:18443/login -o "$VPS_HOME/page"
    grep -Eiq '^strict-transport-security:' "$VPS_HOME/headers"
    grep -Eiq '<form|id="login' "$VPS_HOME/page"
}
login --tlsv1.2 --tls-max 1.2 --ciphers ECDHE-RSA-AES128-GCM-SHA256
login --tlsv1.3
local_page() {
    curl --noproxy '*' --cacert "$VPS_HOME/tls/fullchain.pem" --resolve chat.example.org:18443:127.0.0.1 \
        -sS --max-time 10 -o "$VPS_HOME/page" -w '%{http_code}' "https://chat.example.org:18443/$1"
}
test "$(local_page web/beta)" = 200
grep -Eq '"mode"[[:space:]]*:[[:space:]]*"paused"' "$VPS_HOME/page"
test "$(local_page beta)" = 200
grep -Eq '<main|<h1' "$VPS_HOME/page"
echo 'VPS_BETA_OK paused public_information'
timeout 5 bash -c 'exec 3<>/dev/tcp/127.0.0.1/13478'
# Exercise the packaged offline command against only this empty, disposable database.
stack stop app
case $(local_page login) in 5??) ;; *) exit 1 ;; esac
# Nginx counts the outage even while the JVM cannot record metrics.
web=$(stack ps -q web)
for attempt in 1 2 3 4 5; do
    counts=$(isolated docker logs --tail 200 "$web" 2>/dev/null | awk -f "$root/ops/single/http-counts.awk") || :
    if printf '%s\n' "$counts" | awk -F '[ =]' '$2 >= 5 && $4 >= 1 {ok=1} END {exit !ok}'; then break; fi
    sleep 1
done
printf '%s\n' "$counts" | awk -F '[ =]' '$2 >= 5 && $4 >= 1 {ok=1} END {exit !ok}'
echo 'VPS_MONITOR_OK nginx_status_only'
mkdir -m 755 "$VPS_HOME/export"
stack run --rm --no-deps -v "$VPS_HOME/export:/import:ro" -e OFFLINE_IMPORT=yes \
    -e LEGACY_MEDIA_BASE=https://media.example.org/ app --import-local-media > "$VPS_HOME/result"
grep -q 'MEDIA_IMPORT_OK references=0' "$VPS_HOME/result"
# Run the production backup adapter with the real restricted application database user.
# No remote bucket or repository is contacted. Both repository and scratch data are discarded.
stack -f "$root/ops/single/backup.yaml" build backup
start=$(date +%s%3N)
stack -f "$root/ops/single/backup.yaml" run --rm --no-deps \
    -v "$root/ops/single/check-restore.js:/check-restore.js:ro" \
    -v "$root/ops/single/check-restore.sh:/check-restore.sh:ro" \
    -v "$VPS_HOME/rehearsal.env:/rehearsal.env:ro" --entrypoint bash backup /check-restore.sh
# Replace only the test JVM. The new connection uses the isolated target user.
restored() { stack -f "$VPS_HOME/restored.yaml" "$@"; }
restored up -d --wait --wait-timeout 180 --no-build --no-deps --force-recreate app
restored up -d --wait --wait-timeout 30 --no-deps --force-recreate web
login
echo "VPS_RECOVERY_OK garden gridfs keyring login elapsed_ms=$(($(date +%s%3N) - start))"
echo 'VPS_OK prod tls keyring mongo_authenticated gridfs turn_listener no_redis no_s3 offline_import backup restore'
