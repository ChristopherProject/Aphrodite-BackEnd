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
