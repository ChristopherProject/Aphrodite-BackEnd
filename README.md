# Aphrodite Backend

A self-hosted messenger with direct chats, groups, channels, an activity feed
and WebRTC calls. The web client and API ship together in a single Java application.

## Open Garden

Find a meeting starting soon, post a quick plan or propose another date to
people you met. Join a continuing interest group and work through a small
shared project. Keep seat alerts private or choose to share availability
with mutual contacts until midnight. Chat stays in existing encrypted groups.
Project boards are member-only, server-readable metadata.
[Native notifications and call setup](ops/native-push.md) are optional. See the [pilot and
upgrade guide](ops/open-garden.md), [Android and iOS clients](mobile/README.md)
and [release worksheet](ops/single/GARDEN-RELEASE.md).

## Public beta

Production starts with new registrations paused, including upgrades without
the beta settings. Existing users keep access. Follow the [admission and
release guide](ops/public-beta.md) to publish reviewed terms and privacy
information, configure the [support queue](ops/support.md), test [mobile
builds](mobile/RELEASE.md) and rehearse [monitoring and rollback](ops/single/operations.md).
The beta guide and deletion instructions are public at `/beta` and `/delete-account`.

## Single-server deployment

Use the [single VPS guide](ops/single/README.md) to prepare DNS, TLS, SMTP
and the private site configuration. Start the entire site from the project root.

```sh
sh ops/single/start.sh
```

Nginx serves HTTPS. One JVM hosts the client and API. Private MongoDB stores data
and files using GridFS. Coturn relays calls on the same host. Group video supports
six participants in this configuration. The server is a single point of failure.
Keep encrypted snapshots off the host and schedule a write pause for consistent backups.

The local development Compose project is separate. Redis, LiveKit, R2 and
[redundant infrastructure](ops/ha/README.md) remain available for other deployments.
The [storage migration](ops/single/README.md) needs the original keyring.
Back up existing data before switching profiles.

## Account controls

- [Default end-to-end encryption for direct messages and groups](ops/chat-encryption.md)

- [Privacy settings and exceptions](ops/privacy.md)
- [Session limits, sign-in notifications and recovery codes](ops/security-controls.md)
- [Secret chat, screen lock, shared computers and retention](ops/device-privacy.md)

## Stack

- **Runtime**: Spring Boot 3.2.12, Java 17, WAR (embedded Tomcat + Jasper)
- **Persistence**: MongoDB 4.4+ (computed projections for feed and comment pages)
- **Media**: GridFS on a single VPS or S3-compatible storage for legacy deployments
- **Realtime**: SSE updates for direct chats, HTTP POST and SSE for WebRTC signaling.
  [Optional Redis relays](BACKEND.md#direct-chat-across-instances) distribute persisted chat notifications and WebRTC signaling across instances.
- **Auth**: custom JWT + rotating refresh tokens with reuse detection,
  passkeys, opt-in 2FA (authenticator/email/SMS), QR login, BCrypt password storage
  (legacy SHA-256 verified and lazily migrated)
- **Mail/SMS**: JavaMailSender + Twilio (with a `noop` fallback)

## Documentation

- [Versioned protocol contracts, shared test vectors and offline reference client](docs/protocols/v1/README.md)
- [BACKEND.md](BACKEND.md) — services, Mongo schema, REST and SSE
  surface, auth model, privacy and moderation primitives.
- [FRONTEND.md](FRONTEND.md) — JSP/JS/CSS UI that ships in the same WAR.
- [Local services, dashboards and smoke checks](ops/README.md)
- [Test setup, measurements and release checks](ops/verification.md)

## Pilot deployment

- [Account factors](ops/factors.md) covers passkey origins, authenticator enrollment and key retention.
- [Room collaboration](ops/rooms.md) covers permission grants, expiring QR invitations, uploads, replies, reactions, mentions, polls and pins.
- [Group media](ops/calls.md) covers screen sharing, signaling recovery and optional LiveKit.
- [Redundant deployment](ops/ha/README.md) provides the Kubernetes overlay for a MongoDB replica set, Redis Sentinel, redundant HTTP routing and Alertmanager delivery.
- [Backups and restore](ops/backup/README.md) includes a scheduled snapshot service and a disposable recovery exercise.
- [Device verification](ops/devices/README.md) records opt-in checks on physical phones. Browser automation uses simulated devices.

## Local demo

Run the app with local mail and storage, MongoDB, Redis, Prometheus and Grafana.

```sh
docker compose up -d --wait --wait-timeout 180 --build
```

For two replicas behind Nginx, use the [scaling guide](ops/README.md#two-application-replicas).
[Verification](ops/verification.md) explains what the browser, interruption and load tests cover.

Open [Aphrodite](http://127.0.0.1:8080/login), [Mailpit](http://127.0.0.1:8025/),
[Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) or the
[Grafana dashboard](http://127.0.0.1:3000/d/aphrodite-overview).
Use synthetic accounts. The default Compose stack is intended for local development.
Run `docker compose down` to stop it and retain the data volumes.

## Messaging and calls

In **Chat**, use the new conversation button to find someone by username.
The other person can accept the request from the same panel. Direct chats
support unread counts, delivery and read receipts, typing indicators,
attachments, replies, reactions, search and forwarding to contacts.
Select the bell for notifications, saved messages and offline reading. Save private
notes or bookmark a direct message. Either participant can pin a message for
both people. Choose **Offline** on a trusted device to keep recent text locally.

Use the chat menu to pin, mute or archive a conversation. Create private
folders, search all available conversations and download shared documents
(PDF, ZIP, TXT and CSV up to 8 MiB). Regular text goes through a persistent
browser outbox. The clock button supports scheduling and expiration.
Group and channel owners manage members and posting rights. Participants
can leave. Owners choose a replacement from the current members before leaving.
Room changes and contact requests arrive over SSE.

Share a 24-hour photo or video story with mutual contacts in **Feed**.
Report accounts, messages, comments, posts and stories for review under
**Admin**. Settings include themes, wallpapers, two-step verification,
active devices, session revocation, JSON export and confirmed account deletion.
Use the recovery link on the sign-in page if you forgot your password.

**Upgrade note.** Sessions issued before device tracking may require a new
sign-in. Configure mail or verified SMS for account codes. Object storage
needs listing and deletion permissions for account and older story cleanup.
New stories and room uploads use private GridFS storage. Include it in database backups.
Review [account management](BACKEND.md) before enabling these flows.

Start a call with the **phone** or **camera** next to a contact. Signed-in
users can answer on other pages, including Settings. Audio starts after
microphone permission. Use **Play audio** if playback is blocked. During a
video call you can switch cameras or share a screen where supported.
Microphone and speaker selection depend on browser support. Leaving the
page ends an active call. Call history includes a missed-call filter.

Open a group and select the video button to start or join a room call.
Up to six group members can opt in, mute themselves, pause the camera
and leave independently. In this WebRTC mesh each device uploads one
stream per other participant. Use a smaller group on constrained networks.
With LiveKit enabled, room calls use the SFU from the first join. Its default
seat limit is 24. Screen sharing works with either transport where supported.

Use localhost or HTTPS. For calls across networks that block direct
connections, configure a [TURN relay](BACKEND.md#webrtc-media-and-turn)
reachable by both browsers.

## Installation and optional Web Push

Install from Settings or the browser's install menu. The offline screen
offers a retry action. The service worker caches only the public offline reader, page
and icon. The local text history is opt-in. Push can alert a user to direct messages, contact requests and incoming calls
with the app closed. Opening an alert while the caller is still ringing
allows the recipient to answer. A closed page cannot keep a media stream alive.

For a new deployment, generate one VAPID pair with Java 17+ in a private
directory. Replace the sample address with a contact for your service.
From the repository root, for a local stack with no existing `.env.local`:

```sh
java ops/GeneratePushKeys.java mailto:admin@example.org
docker compose --env-file .env.local up -d --wait --build
```

The helper creates a new, git-ignored `.env.local` and refuses to overwrite
an existing file. Keep this file private. If you have other Compose settings,
retain those env files too. For a hosted service, supply the same three values
to every replica via your deployment's secret manager.

| Variable | Value |
| --- | --- |
| `APHRODITE_PUSH_SUBJECT` | A contact URI beginning with `mailto:` or `https://` |
| `APHRODITE_PUSH_PUBLIC_KEY` | Base64 of the P-256 X.509 public key (DER) |
| `APHRODITE_PUSH_PRIVATE_KEY` | Base64 of the corresponding PKCS#8 private key (DER) |

Leaving all three unset disables push. Partial configuration fails at startup.
Use a stable pair across restarts. On each supported device, sign in, enable
notifications in Settings and accept the browser permission prompt. Alerts
use generic text. Muting a direct chat silences its message pushes.
The browser and operating system control delivery. Verify with a second
account on the deployment's HTTPS origin before relying on alerts.

## Build & run

```bash
mvn clean verify
java -jar target/aphrodite-backend-2.0.0.war
```

Run the browser logic tests with Node.js 20+ using `node --test src/test/js/*.test.js`.
They use simulated HTTP responses and DOM elements and need no npm packages.

For a standalone WAR, run `sh ops/browser-libs.sh` before packaging to include browser dependencies.
This deployment example uses JDK 17, Maven 3.9+, a reachable MongoDB 4.4+, Cloudflare R2 credentials,
SMTP for OTP delivery (and optionally Twilio for SMS). Full env-var list in
[BACKEND.md → Configuration](BACKEND.md#configuration-applicationyml--env-override).

## Use it

Free to fork, copy, ship — commercial use included. The only thing I ask
is a credit somewhere if you build on top of this.

Thanks for stopping by ^^
