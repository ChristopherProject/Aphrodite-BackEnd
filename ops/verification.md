# Verification guide

## Fast checks

Run `mvn -B test` with JDK 17 and `node --test src/test/js/*.test.js` with
Node.js 20+. The browser logic tests simulate the DOM and HTTP responses.
The Java integration and load suites require the explicit flags below.

## MongoDB and Redis

CI provides disposable MongoDB 7 and Redis 7 services. To run locally,
use a dedicated test machine with those services bound to the loopback
addresses below. The development Compose stack deliberately keeps both database
ports private. The integration suite runs separately from that stack.

```sh
APHRODITE_INTEGRATION=true mvn -B -ntp test -Dtest='*IntegrationTest'
```

- MongoDB runs on 127.0.0.1 port 27017. Tests create and drop only their
  own uniquely named databases. They exercise tied timestamps, edits, group
  history, reverse contact membership, comment paging and author batching.
- Redis runs on 127.0.0.1 port 6379. The chat test uses independent Spring
  contexts. The call test uses three clients, including two nodes with a
  stream for the same recipient. It covers offer, answer, ICE, hangup,
  offline delivery and a missing acknowledgement. The tests use random
  namespaces and expiring routing entries.
- The signaling test observes the server-side event handoff. A separate
  two-browser audio/video call is needed to validate devices, permissions
  and network traversal.

## SSE load test

```sh
ulimit -Sn 8192
APHRODITE_LOAD=true mvn -B -ntp test -Dtest=SseLoadTest
```

The test creates its own ephemeral Tomcat server on 127.0.0.1. It opens
2,000 HTTP/1.1 streams sequentially, keeps all connections open, sends three
rounds of one individually identified event per stream and verifies each
payload. The final assertion requires zero registered streams after shutdown.
The fixture is compiled only for tests. It uses the application SSE hub and
Spring MVC with a synthetic controller. It does not exercise login, database
access, Redis, TLS, a reverse proxy or a full client workload.

The CI job summary records the `SSE_LOAD` line. `open_ms` is the elapsed
time to establish all streams. `rounds_ms` includes all writes, reads and
payload checks. The batch percentiles measure elapsed time from each write
to its read on the same runner, including queuing while the rest of the batch
is sent and read. Runner scheduling and hardware affect these results. Use
repeated measurements on the same hardware for performance comparisons.

## Deployment checks

Run `docker compose config --format json | node ops/check-compose.mjs`
before starting the [local stack](README.md). Run `sh ops/smoke.sh` after
startup. CI starts a separate disposable stack and cleans up its own volumes.

| Control | Evidence |
| --- | --- |
| Local services and published ports | Normalized Compose configuration check, loopback bindings and mock providers |
| Application process | Runtime UID check in the Compose smoke suite |
| Management | Health and Prometheus only on the separate management server. The default listener is 127.0.0.1 port 9091. Compose makes it reachable inside its network only. |
| Dashboard | Prometheus target, histogram, SSE gauge and delivery counters, provisioned Grafana dashboard and panel expressions |
| API contract | Opt-in API docs, declared public and authenticated operations, comment paging, media body and disabled UI submission |
| Production profile | Existing application configuration rules run during bean initialization. The positive and negative startup cases use synthetic test settings. |
| CI permissions | Read-only repository contents and checkout without persisted credentials |

These checks cover the listed settings and behaviors. A separate independent
security assessment remains outstanding. For a release, record the reviewer,
reviewed commit, scope, evidence, exceptions and approval separately.
