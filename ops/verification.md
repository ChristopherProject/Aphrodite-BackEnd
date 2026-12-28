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
  history, mixed legacy and new message IDs, revisions, projected membership,
  concurrent contact updates, comment paging, author batching, competing call
  attempts, ringing timeouts and independent caller and recipient heartbeats.
- Redis runs on 127.0.0.1 port 6379. The chat test uses independent Spring
  contexts. The call test uses three clients, including two nodes with a
  stream for the same recipient. It covers offer, answer, ICE, hangup,
  offline delivery and a missing acknowledgement. The tests use random
  namespaces and expiring routing entries.
- The Redis integration test observes server-side signaling. The scaled job
  below also verifies audio and video in isolated browser contexts.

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

## Application workload and recovery

The CI matrix starts a single-node stack and a separate, disposable
[two-node stack](README.md#two-application-replicas). Both run the smoke
checks. The scaled job installs Playwright and its Chromium build on Ubuntu
24.04. Each scenario registers synthetic users with the regular browser forms,
receives local test mail via Mailpit and creates mutual contacts. The tests
use only fixed local application addresses.

| Job output | What it verifies |
| --- | --- |
| `DIRECT_OK` | Cross-replica unread counts after refresh, delivery and read receipts, typing, replies, reactions, search, a file upload, persistent chat preferences, appearance, service worker and offline fallback. |
| `ACCOUNT_OK` | Two-step enrollment, login, revocation on the other replica, turning off verification, JSON export, reset using local test email and deletion of a disposable account. |
| `STORIES_OK` | Author-only viewers, private replies, 24-hour visibility, no media access for strangers or after removal, and reports. |
| `SECRET_OK`, `PERSONAL_OK` | Secret chat across replicas, persistent drafts, private bookmarks and notes, shared pins, activity, and clearing a local history snapshot. |
| `ROOMS_OK` | QR join, permissions, mentions, poll votes, attachments, recorded audio and message actions. |
| `PASSKEY_OK`, `FACTORS_OK` | Chromium virtual authenticator, enrollment, removal, TOTP verification and a second app instance. |
| `CALL_FAILOVER_OK` | A simulated call survives the loss of the server handling the event stream and receives a remote hangup. |
| `GROUP_VIDEO_OK` | Three Chromium profiles join one group on two replicas. All six peer directions receive live media. Tests mute audio, pause a camera, share a synthetic display and leave in mesh and SFU modes. |
| `EXTRAS_OK` | Folders, durable offline text, loss of a response after persistence, deduplication, cross-chat search, PDF download, cancellation, delivery after closing the page and expiration. |
| `SOCIAL_OK` | Two accounts start with no contacts, find each other, accept a request, forward a message, post in a group and exercise channel membership and publishing permissions. |
| `WEBRTC_OK` | Two isolated Chromium contexts use different JVMs. The recipient answers in Settings. A synthetic shared screen exercises video track replacement and restoration. The second call exercises reopening the app while it rings, missed-call filtering and redial. Both receive audio packets and decode video frames. Hanging up closes both peer connections. Video and audio use simulated devices with local ICE only. |
| `VOICE_OK` | Two Chromium contexts send distinct synthetic microphone tones (613 Hz and 1039 Hz). Each receiver checks the other tone in the decoded audio stream and verifies playback. The test checks consent before capture, no camera requests, one-way mute, unmute and track release on hangup. |
| `STACK_LOAD` and `STACK_OP` | Nginx distributes 720 measured requests across both JVMs. Twelve users each run two sequential request loops concurrently. Each loop sends 30 requests across messaging, history, contacts, presence, feed and revisions. The test compares all 120 acknowledged message IDs against history on both sides. |
| `RECOVERY_OK` | With Redis stopped and SSE still open, an active recipient on a different node sees an insert, edit and deletion. Each must appear within 30 seconds. Redis restarts in a cleanup block. |
| `FAILOVER_OK` | The job identifies and stops the replica serving a live stream. The browser reconnects through Nginx to the other node and displays one copy of both the existing and new message. A separate test checks ten page loads on a single surviving JVM. |

The scaled job runs `node ops/browser-voice.mjs` with direct ICE, then
`sh ops/test-turn.sh` repeats the test with an isolated coturn server.
The second run forces relay-only ICE and checks the selected candidate on
both peers (`relay: true` in each `VOICE_OK` participant).

For Web Push, Java tests prepare encrypted requests with temporary keys and
verify device renewal and unsubscribe across two instances sharing MongoDB.
JavaScript tests simulate consent, registration, notification clicks and unsubscribe. No real notification provider is contacted. On a staging
device, [configure push](../README.md#installation-and-optional-web-push),
close the app, send a direct message from a second test account, and check
that tapping the generic alert opens the right conversation. Repeat with
an incoming call while ringing, then disable notifications and verify that
the device stops receiving alerts.

Load timings include browser-side HTTP request and JSON processing.
Registration, startup and final reconciliation are outside the measured
interval. Each result depends on the runner. This bounded mix exercises
application behavior and has no capacity guarantee. The separate 2,000-stream
test measures the SSE path only. The interruption scripts are restricted to
the disposable GitHub Actions Compose project.

Before broader rollout, test a sustained workload with representative data,
traffic spikes and large histories. Try live calls on real devices across
different networks using the deployment's TURN server. Validate dashboards and
restore a backup to a separate environment. Start with an opt-in pilot, measure
HTTP latency, reconnects and notification drops, and keep a rollback available.

## Recovery and devices

The separate recovery job runs [a backup drill](backup/README.md) using
disposable databases, synthetic keys and local S3-compatible test storage.
It verifies the restored data and refusal to overwrite existing targets.
The [HA drills](ha/README.md) validate the rendered overlay, send a synthetic
Prometheus rule through Alertmanager to a local receiver, and stop primaries
in temporary MongoDB and Redis topologies. All three are opt-in outside CI.

Use the [physical phone checklist](devices/README.md) in HTTPS staging.
The automated tests for its report format cannot confirm hardware behavior,
production push providers, cellular handoff or the public TURN endpoint.

## Deployment checks

Run `docker compose config --format json | node ops/check-compose.mjs`
before starting the [local stack](README.md). Run `sh ops/smoke.sh` after
startup. CI starts a separate disposable stack and cleans up its own volumes.

| Control | Evidence |
| --- | --- |
| Local services and published ports | Normalized Compose configuration check, loopback bindings and mock providers |
| Application process | Runtime UID check in the Compose smoke suite |
| Management | Health and Prometheus only on the separate management server. The default listener is 127.0.0.1 port 9091. Compose makes it reachable inside its network only. |
| Dashboard | Per-replica scrapes, histogram, SSE gauge, delivery and relay counters, evaluated alert rules, provisioned Grafana dashboard and panel expressions |
| API contract | Opt-in API docs, declared public and authenticated operations, comment paging, media body and disabled UI submission |
| Production profile | Existing application configuration rules run during bean initialization. The positive and negative startup cases use synthetic test settings. |
| CI permissions | Read-only repository contents and checkout without persisted credentials |

These checks cover the listed settings and behaviors. A separate independent
security assessment remains outstanding. For a release, record the reviewer,
reviewed commit, scope, evidence, exceptions and approval separately.
