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
  [Optional Redis Pub/Sub](BACKEND.md#direct-chat-across-instances) distributes direct chat updates across instances.
- **Auth**: custom JWT + rotating refresh tokens with reuse detection,
  opt-in 2FA (email/SMS), QR passwordless login, BCrypt password storage
  (legacy SHA-256 verified and lazily migrated)
- **Mail/SMS**: JavaMailSender + Twilio (with a `noop` fallback)

## Documentation

- [BACKEND.md](BACKEND.md) — services, Mongo schema, REST and SSE
  surface, auth model, privacy and moderation primitives.
- [FRONTEND.md](FRONTEND.md) — JSP/JS/CSS UI that ships in the same WAR.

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
