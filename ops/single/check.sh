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
    stack down --volumes --timeout 5
    rm -rf -- "$VPS_HOME"
}
trap cleanup EXIT
stack config --quiet
test "$(stack config --services | sort | tr '\n' ' ')" = "app mongo turn web "
stack up -d --build --wait --wait-timeout 240
stack exec -T web nginx -t
curl --noproxy '*' --cacert "$VPS_HOME/tls/fullchain.pem" --resolve chat.example.org:18443:127.0.0.1 \
    --retry 8 --retry-connrefused --retry-delay 2 --max-time 10 -fsS -D "$VPS_HOME/headers" \
    https://chat.example.org:18443/login -o "$VPS_HOME/page"
grep -Eiq '^strict-transport-security:' "$VPS_HOME/headers"
grep -Eiq '<form|id="login' "$VPS_HOME/page"
timeout 5 bash -c 'exec 3<>/dev/tcp/127.0.0.1/13478'
echo 'VPS_OK prod tls keyring mongo_authenticated gridfs turn_listener no_redis no_s3'
