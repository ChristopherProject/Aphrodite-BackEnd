#!/bin/sh
# Read-only smoke checks for the local Compose project. Run with sh ops/smoke.sh.
set -eu
cd "$(dirname "$0")/.."
web=http://127.0.0.1:8080
prometheus=http://127.0.0.1:9090
grafana=http://127.0.0.1:3000

check() {
    label=$1
    shift
    attempt=1
    until "$@"; do
        if [ "$attempt" -ge 20 ]; then
            echo "FAILED $label" >&2
            exit 1
        fi
        attempt=$((attempt + 1))
        sleep 2
    done
    echo "OK $label"
}

login() {
    curl -fsS --max-time 10 "$web/login" | grep -q 'action="/web/login"'
}

specification() {
    curl -fsS --max-time 15 "$web/v3/api-docs" |
        jq -e '(.openapi | startswith("3.")) and
               (.paths | keys | all(startswith("/api/"))) and
               (.paths["/api/feed"].get.security[0] | has("bearerAuth")) and
               (.paths["/api/login"].post.security == null) and
               (.paths["/api/feed/{postId}/comments"].get.parameters | map(.name) | sort == ["before","limit","postId"]) and
               (.paths["/api/sendPhoto"].post.requestBody.content | has("image/jpeg"))' >/dev/null
}

documentation_ui() {
    # Springdoc 2.5 serializes this list as a string. Require an explicit
    # empty list in either representation and reject an absent setting.
    curl -fsS --max-time 5 "$web/swagger-ui/index.html" -o /dev/null &&
        curl -fsS --max-time 5 "$web/v3/api-docs/swagger-config" |
            jq -e '.supportedSubmitMethods | . == [] or . == "[]"' >/dev/null
}

dashboard() {
    curl -fsS --max-time 5 "$grafana/api/dashboards/uid/aphrodite-overview" |
        jq -e '.dashboard.panels | length == 8' >/dev/null
}

metrics() {
    curl -fsSG --max-time 5 --data-urlencode "query=$1" "$prometheus/api/v1/query" |
        jq -e '.status == "success" and (.data.result | length > 0)' >/dev/null
}

check 'Rendered login page' login
test "$(docker compose exec -T app id -u)" = 10001
echo 'OK non-root app'
check 'OpenAPI document' specification
check 'Read-only Swagger UI' documentation_ui
check 'Local media bucket' docker compose exec -T app curl -fsS --max-time 5 -I -o /dev/null http://s3:9090/aphrodite-media/
check 'Mailpit' curl -fsS --max-time 5 -o /dev/null http://127.0.0.1:8025/
check 'Grafana dashboard' dashboard
check 'Prometheus scrape' metrics 'up{job="aphrodite"} == 1'
check 'SSE gauge' metrics 'aphrodite_sse_connections{job="aphrodite"}'
check 'SSE counters' metrics 'aphrodite_sse_deliveries_total{job="aphrodite"}'
check 'HTTP histogram' metrics 'http_server_requests_seconds_bucket{job="aphrodite"}'

# Validate the actual panel expressions, including panels with no traffic yet.
jq -r '.panels[].targets[].expr' ops/grafana/dashboards/overview.json |
    sed 's/\$__rate_interval/1m/g' |
    while IFS= read -r expr; do
        curl -fsSG --max-time 5 --data-urlencode "query=$expr" "$prometheus/api/v1/query" |
            jq -e '.status == "success"' >/dev/null
    done
echo 'OK dashboard queries'
