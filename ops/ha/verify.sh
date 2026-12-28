#!/bin/sh
# Render locally, check native configurations, then exercise delivery inside a
# disposable network. No kubeconfig, production secret, or real webhook is read.
set -eu
cd "$(dirname "$0")"
node check.mjs
dir=$(pwd)
tmp=$(mktemp -d)
net="aphrodite_ha_$(openssl rand -hex 8)"
containers=""
cleanup() {
    for id in $containers; do docker rm -fv "$id" >/dev/null 2>&1 || :; done
    docker network rm "$net" >/dev/null 2>&1 || :
    rm -rf "$tmp"
}
trap cleanup EXIT
KUBECONFIG=/dev/null kubectl kustomize . > "$tmp/rendered"
test "$(grep -c '^kind: Deployment$' "$tmp/rendered")" = 3
test "$(grep -c '^kind: PodDisruptionBudget$' "$tmp/rendered")" = 4
grep -q 'name: deployment-settings-' "$tmp/rendered"
for image in nginx:1.28.0-alpine prom/prometheus:v2.55.1 prom/alertmanager:v0.28.1; do
    grep -q "image: $image" "$tmp/rendered"
done
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj '/CN=localhost' \
    -keyout "$tmp/tls.key" -out "$tmp/tls.crt" >/dev/null 2>&1
docker run --rm --network none --add-host aphrodite:127.0.0.1 \
    -v "$dir/nginx.conf:/etc/nginx/nginx.conf:ro" -v "$tmp:/etc/tls:ro" \
    --entrypoint nginx nginx:1.28.0-alpine -t
mkdir "$tmp/monitor"
cp prometheus.yml alerts.yml "$tmp/monitor/"
printf '%s\n' 'http://sink:9000/ci' > "$tmp/url"
# Keep the real rule and receiver configs, add one synthetic, immediately firing rule.
cat >> "$tmp/monitor/alerts.yml" <<'EOF'
  - name: delivery-smoke
    interval: 1s
    rules:
      - alert: AphroditeDeliveryProbe
        expr: vector(1)
EOF
chmod 755 "$tmp/monitor"
chmod 644 "$tmp/monitor/"* "$tmp/url"
docker run --rm --network none --entrypoint /bin/promtool \
    -v "$tmp/monitor:/etc/prometheus:ro" prom/prometheus:v2.55.1 check config /etc/prometheus/prometheus.yml
docker run --rm --network none --entrypoint /bin/amtool \
    -v "$dir/alertmanager.yml:/etc/alertmanager/alertmanager.yml:ro" \
    -v "$tmp/url:/etc/receiver/webhook-url:ro" prom/alertmanager:v0.28.1 check-config /etc/alertmanager/alertmanager.yml
docker network create --internal "$net" >/dev/null
sink=$(docker run -d --network "$net" --network-alias sink -v "$dir/sink.mjs:/sink.mjs:ro" node:22-alpine node /sink.mjs)
containers="$sink"
alerts=$(docker run -d --network "$net" --network-alias alerts.aphrodite.svc.cluster.local \
    -v "$dir/alertmanager.yml:/etc/alertmanager/alertmanager.yml:ro" \
    -v "$tmp/url:/etc/receiver/webhook-url:ro" prom/alertmanager:v0.28.1 \
    --config.file=/etc/alertmanager/alertmanager.yml --cluster.listen-address=)
containers="$containers $alerts"
monitor=$(docker run -d --network "$net" -v "$tmp/monitor:/etc/prometheus:ro" prom/prometheus:v2.55.1 \
    --config.file=/etc/prometheus/prometheus.yml --storage.tsdb.path=/prometheus)
containers="$containers $monitor"
for i in $(seq 1 75); do
    if docker logs "$sink" 2>&1 | grep -q '^HA_RECEIVER_OK'; then
        echo 'HA_RECEIVER_OK Prometheus to Alertmanager to isolated HTTP receiver'
        exit 0
    fi
    sleep 1
done
docker logs --tail 10 "$alerts"
docker logs --tail 10 "$monitor"
echo 'No synthetic alert received' >&2
exit 1
