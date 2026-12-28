# Aphrodite Backend

Spring Boot 3 backend for a Telegram/WhatsApp-style messenger with an
Instagram/Twitter-style feed bolted on. Built as a personal exercise —
fewer freebies, more handwritten code (custom AES-CBC + Base64 JWT
envelope, HTTP and Server-Sent Events for WebRTC signaling).

## Status

**Active development.** Work resumed after a brief pause; the v2 rewrite
on this branch is current and getting iterated on.

## Stack

- **Runtime**: Spring Boot 3.2.12, Java 17, WAR (embedded Tomcat + Jasper)
- **Persistence**: MongoDB 4.4+ (computed projections for feed and comment pages)
- **Media**: Cloudflare R2 (S3-compatible)
- **Realtime**: SSE updates for direct chats, HTTP POST and SSE for WebRTC signaling.
  [Optional Redis relays](BACKEND.md#direct-chat-across-instances) distribute persisted chat notifications and WebRTC signaling across instances.
- **Auth**: custom JWT + rotating refresh tokens with reuse detection,
  opt-in 2FA (email/SMS), QR passwordless login, BCrypt password storage
  (legacy SHA-256 verified and lazily migrated)
- **Mail/SMS**: JavaMailSender + Twilio (with a `noop` fallback)

## Documentation

- [BACKEND.md](BACKEND.md) — services, Mongo schema, REST and SSE
  surface, auth model, privacy and moderation primitives.
- [FRONTEND.md](FRONTEND.md) — JSP/JS/CSS UI that ships in the same WAR.
- [Local services, dashboards and smoke checks](ops/README.md)
- [Test setup, measurements and release checks](ops/verification.md)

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

## Voice and video calls

Open `/chat` as two mutual contacts in separate browser profiles on localhost
or over HTTPS. Keep one chat tab open per account, since call signaling selects
a single active stream. Click the **phone** next to a contact
for two-way live audio, allow microphone access and choose **Answer** on the
other side. Only the **camera** button requests video. Use **Mute** to silence
your microphone or **Play audio** if the browser blocks playback.

For calls across networks that block direct connections, configure a
[TURN relay](BACKEND.md#webrtc-media-and-turn) reachable by both browsers.

## Build & run

```bash
mvn clean verify
java -jar target/aphrodite-backend-2.0.0.war
```

Run the browser logic tests with Node.js 20+ using `node --test src/test/js/*.test.js`.
They use simulated HTTP responses and DOM elements and need no npm packages.

Prereqs: JDK 17, Maven 3.9+, a reachable MongoDB 4.4+, Cloudflare R2 credentials,
SMTP for OTP delivery (and optionally Twilio for SMS). Full env-var list in
[BACKEND.md → Configuration](BACKEND.md#configuration-applicationyml--env-override).

## Use it

Free to fork, copy, ship — commercial use included. The only thing I ask
is a credit somewhere if you build on top of this.

Thanks for stopping by ^^
