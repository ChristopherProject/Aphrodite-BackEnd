#!/bin/sh
# Final test on the disposable scaled CI stack. Only the Linux runner can
# reach this private Docker bridge. The relay publishes no ports.
set -eu
test "$GITHUB_ACTIONS" = true
test "$COMPOSE_PROJECT_NAME" = "aphrodite_ci_${GITHUB_RUN_ID}_${GITHUB_RUN_ATTEMPT}"
test "$COMPOSE_FILE" = "compose.yaml:compose.scale.yaml"

network="${COMPOSE_PROJECT_NAME}_rtc"
relay=""
cleanup() {
    if [ -n "$relay" ]; then docker rm -fv "$relay" >/dev/null; fi
    docker network rm "$network" >/dev/null
}
docker network create --internal "$network" >/dev/null
trap cleanup EXIT
APHRODITE_TURN_SECRET=$(openssl rand -hex 32)
export APHRODITE_TURN_SECRET
relay=$(docker run -d --network "$network" coturn/coturn:4.6.3 \
    -n --no-cli --no-tls --no-dtls --no-multicast-peers --log-file=stdout \
    --fingerprint --use-auth-secret --static-auth-secret="$APHRODITE_TURN_SECRET" \
    --realm=aphrodite.test --min-port=49160 --max-port=49199)
ip=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$relay")
test -n "$ip"
export APHRODITE_STUN_URLS=""
export APHRODITE_TURN_URLS="turn:$ip:3478?transport=udp"
export APHRODITE_ICE_TRANSPORT_POLICY=relay
docker compose up -d --no-deps --wait --wait-timeout 240 app app2
# The browser must use the temporary credentials returned by each JVM.
APHRODITE_TEST_EXPECT_RELAY=true node ops/browser-voice.mjs
