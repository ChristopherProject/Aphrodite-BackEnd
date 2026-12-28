#!/bin/sh
# Synthetic certificate and throwaway data. Only loopback TLS and TURN are published.
set -eu
umask 077
root=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
export VPS_HOME=$(mktemp -d)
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
cat > "$VPS_HOME/ci.yaml" <<'EOF'
services:
  web:
    ports: !override ["127.0.0.1:18443:443"]
  turn:
    ports: !override ["127.0.0.1:13478:3478/tcp"]
EOF
stack() {
    docker compose -p "$project" --env-file "$VPS_HOME/site.env" --env-file "$VPS_HOME/keys/runtime.env" \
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
trap cleanup EXIT
stack config --quiet
sh "$root/ops/single/compose.sh" config --quiet
cp "$root/ops/single/backup.env.example" "$VPS_HOME/backup.env"
openssl rand -hex 32 > "$VPS_HOME/backup-password"
sh "$root/ops/single/compose.sh" -f "$root/ops/single/backup.yaml" config --quiet
test "$(stack config --services | sort | tr '\n' ' ')" = "app mongo turn web "
stack up -d --build --wait --wait-timeout 240
stack exec -T web nginx -t
curl --noproxy '*' --cacert "$VPS_HOME/tls/fullchain.pem" --resolve chat.example.org:18443:127.0.0.1 \
    --retry 8 --retry-connrefused --retry-delay 2 --max-time 10 -fsS -D "$VPS_HOME/headers" \
    https://chat.example.org:18443/login -o "$VPS_HOME/page"
grep -Eiq '^strict-transport-security:' "$VPS_HOME/headers"
grep -Eiq '<form|id="login' "$VPS_HOME/page"
timeout 5 bash -c 'exec 3<>/dev/tcp/127.0.0.1/13478'
# Exercise the packaged offline command against only this empty, disposable database.
stack stop app
mkdir -m 755 "$VPS_HOME/export"
stack run --rm --no-deps -v "$VPS_HOME/export:/import:ro" -e OFFLINE_IMPORT=yes \
    -e LEGACY_MEDIA_BASE=https://media.example.org/ app --import-local-media > "$VPS_HOME/result"
grep -q 'MEDIA_IMPORT_OK references=0' "$VPS_HOME/result"
# Run the production backup adapter with the real restricted application database user.
# No remote bucket or repository is contacted. Both repository and scratch data are discarded.
stack -f "$root/ops/single/backup.yaml" build backup
stack -f "$root/ops/single/backup.yaml" run --rm --no-deps -e RESTIC_REPOSITORY=/tmp/rehearsal \
    --entrypoint bash backup -ec 'restic init; bash vault.sh save; bash vault.sh check'
echo 'VPS_OK prod tls keyring mongo_authenticated gridfs turn_listener no_redis no_s3 offline_import backup'
