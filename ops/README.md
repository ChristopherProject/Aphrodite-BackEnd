# Local Aphrodite stack

Run these commands from the repository root with Docker Engine and the Docker Compose v2 plugin. The optional smoke checks use a POSIX shell, curl and jq.

```sh
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 180
sh ops/smoke.sh
```

The first run downloads the images and builds the Java 17 WAR. Use the exact loopback address below so browser media links share the application origin.

| Page | Purpose |
| --- | --- |
| [Aphrodite](http://127.0.0.1:8080/login) | Register with a test address, choose email delivery and sign in |
| [Mailpit](http://127.0.0.1:8025/) | Read local test mail and verification codes |
| [OpenAPI](http://127.0.0.1:8080/v3/api-docs) | Inspect the REST contract |
| [Grafana](http://127.0.0.1:3000/d/aphrodite-overview) | View live application metrics without signing in |
| [Prometheus targets](http://127.0.0.1:9090/targets) | Confirm the application target is up |

Open a conversation and exchange messages to generate SSE traffic. Prometheus scrapes every ten seconds. Rate and latency panels need at least two samples and some traffic.

The local stack uses one app instance, MongoDB, Redis, Mailpit and S3Mock. Both Redis relays are enabled. Nginx forwards SSE immediately and serves media reads under `/media/`. Uploads go from the app to the local bucket. The mock storage values are placeholders. No Cloudflare, SMTP or SMS account is needed. The dashboard, test inbox and media are intended for local development with synthetic data. Leave the loopback bindings in place.

MongoDB, media and the randomly generated application key use named volumes. Keep them together across restarts. Stop the stack with `docker compose down`. This preserves the named volumes. Redis, monitoring history and the test inbox are disposable.

To inspect a startup failure, run `docker compose ps -a` and `docker compose logs --tail=100 app mongo redis s3 web prometheus grafana`. To inspect the management endpoint from inside the container, run `docker compose exec app curl -fsS http://127.0.0.1:9091/internal/health`.

## Two application replicas

Start from the repository root with the single-node stack stopped. On a POSIX
shell the following commands select both files for every command in that shell.

```sh
export COMPOSE_FILE=compose.yaml:compose.scale.yaml
docker compose config --format json | node ops/check-compose.mjs
docker compose up -d --wait --wait-timeout 240 --build
sh ops/smoke.sh
```

Open [the load balancer](http://127.0.0.1:8082/login) for normal use.
Nginx assigns requests to the least busy replica, accounting for long-lived SSE
connections. The test listeners on ports 8080 and 8081 reach the first and second
replicas directly. Use separate browser profiles for different users because
cookies on the same host are shared across ports. Only the local scaling
override returns the selected upstream address for verification. Both replicas
share MongoDB, Redis, media and the local configuration volume. Nginx refreshes
container addresses via Docker DNS. The default profile still runs one JVM.

Stop both replicas and return the shell to its original configuration.

```sh
docker compose down
unset COMPOSE_FILE
```

## Operating a deployment

| Signal | How to use it |
| --- | --- |
| `/internal/health/liveness` on port 9091 | Process check. A database outage should not trigger restart loops. |
| `/internal/health/readiness` on port 9091 | Admit traffic after Spring startup and a successful MongoDB ping. Remove the replica from rotation before stopping it. |
| `aphrodite_sse_connections` by instance | Track open streams. Reserve client and upstream file descriptors and capacity for reconnects on the remaining nodes. |
| `aphrodite_chat_notifications_total` by result | A successful Redis publish records acceptance by Redis. Failed or dropped notifications can delay cross-node updates. Inspect Redis latency, queue pressure and subscription retries. |
| `aphrodite_chat_subscription_retries_total` | Check Redis availability and whether clients on distinct nodes can still exchange a new message. |

[Prometheus alert rules](alerts.yml) cover failed scrapes, missing chat
notifications and sustained HTTP 5xx responses. Inspect [active alerts](http://127.0.0.1:9090/alerts).
No alert receiver is configured. Tune thresholds using representative traffic
and connect your own Alertmanager before relying on notifications.

For a rolling release, deploy readers that accept opaque string message IDs
first. Keep environment settings and clocks consistent across nodes. All writers
must increment message revisions for recovery of missed edits and replies.
Remove one node at a time from the ingress, allow at least the 30-second Spring
shutdown phase and wait for its replacement to be ready before proceeding.
Check SSE reconnects, write latency, HTTP errors and both relay counters.
If these regress, drain the new node and run the previous image with the same
data and configuration. Keep existing message IDs unchanged. During mixed
versions the older client behavior may require a manual chat reload.

The sample Compose stack has one MongoDB server, one Redis server and one
ingress. It demonstrates application scaling only. For a live deployment
provision redundant storage and routing, test restoring backups, and budget
MongoDB connections across all replicas. Keep management traffic private.
Configure a production media service and test TURN on actual client networks.
Direct calls can rebind their signaling route on reconnect. A failed media
connection or expired call can still require redial. See [calls](calls.md).

### Optional pilot services

The [Kubernetes overlay](ha/README.md) supplies redundant application and
ingress deployments, database client topology, monitoring and a webhook
receiver. It requires separately provisioned database services, an ingress
certificate, a receiver endpoint and the secrets listed in that guide.
Use [scheduled backups](backup/README.md) to protect the MongoDB database
including GridFS, the object store and the key directory. Test a restore
on clean targets before relying on a schedule. Follow [device verification](devices/README.md)
to record behavior on physical phones.
