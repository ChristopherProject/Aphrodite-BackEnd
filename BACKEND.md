# Aphrodite — Backend documentation

Spring Boot 3 application that powers the Telegram-style chat + Instagram/Twitter-style feed of Aphrodite. Java 17, WAR packaging (embedded Tomcat + Jasper for JSP), MongoDB, Cloudflare R2 for media, custom AES JWT, optional Twilio SMS.

For the JSP/JS/CSS UI see [FRONTEND.md](FRONTEND.md).

---

## Stack

| Layer | Tech |
|---|---|
| Runtime | Spring Boot 3.2.12, Java 17, WAR (embedded Tomcat + Jasper) |
| Web | Spring MVC with Server-Sent Events (SSE) |
| Persistence | MongoDB sync driver 4.11.2 (wrapped in `@Repository`) |
| Object storage | Cloudflare R2 via AWS SDK v2 (S3-compatible) |
| Mail | Spring Boot Starter Mail (`JavaMailSender`) |
| SMS | Twilio Java SDK 10.x (optional, with `noop` fallback) |
| Auth | Custom AES-CBC + Base64 JWT (preserved from v1) + rotating refresh token |
| i18n | `ResourceBundleMessageSource` + `CookieLocaleResolver` |
| Boilerplate | Lombok |

---

## Project layout

```
src/main/java/it/adrian/code/
├── AphroditeApplication.java                 # @SpringBootApplication entry
├── config/
│   ├── AphroditeProperties.java              # @ConfigurationProperties("aphrodite")
│   ├── EnemiesFieldMigration.java            # boot-time Mongo migrations
│   ├── I18nConfig.java                       # MessageSource + CookieLocaleResolver
│   ├── MongoConfig.java                      # MongoClient with timeouts
│   ├── R2Config.java                         # S3Client → Cloudflare R2
│   └── WebConfig.java                        # CORS + arg resolver
├── repository/                               # Mongo collection wrappers
│   ├── CollectionNames.java
│   ├── CallRepository.java
│   ├── GroupRepository.java
│   ├── MessageRepository.java
│   ├── PendingLoginRepository.java
│   ├── PendingRegistrationRepository.java
│   ├── PostRepository.java
│   ├── QrChallengeRepository.java
│   ├── RefreshTokenRepository.java
│   ├── StickerRepository.java
│   ├── StoryRepository.java
│   ├── SystemIconRepository.java
│   └── UserRepository.java
├── service/                                  # business logic
│   ├── AdminService.java                     # ban / restrict / ghost
│   ├── AuthService.java                      # password login + 2FA branch
│   ├── AuthTokens.java                       # record(authToken, refreshToken)
│   ├── CallService.java
│   ├── ChatService.java                      # send/edit/delete/reply/forward
│   ├── CryptoService.java                    # AES-CBC sign/verify (JWT)
│   ├── FeedService.java                      # cursor-paginated timeline
│   ├── GroupService.java                     # groups + channels (is_channel)
│   ├── IceService.java                       # WebRTC configuration and temporary TURN credentials
│   ├── JwtService.java                       # custom JWT issue + validate
│   ├── MailService.java
│   ├── MediaService.java                     # photo / video / audio uploads
│   ├── MessageCryptoService.java             # at-rest body encryption
│   ├── OtpChannel.java                       # enum EMAIL / SMS
│   ├── OtpService.java                       # password-reset OTP
│   ├── PasswordService.java                  # SHA-256
│   ├── PrivacyService.java                   # last_seen / calls / messages
│   ├── ProfileService.java
│   ├── QrLoginService.java                   # passwordless QR
│   ├── RefreshTokenService.java              # rotation + family reuse-detect
│   ├── RegistrationService.java              # OTP-gated 2-step signup
│   ├── RestrictionService.java               # admin gates (story/post/...)
│   ├── SmsService.java                       # Twilio (or noop)
│   ├── SocialService.java                    # friends + enemies
│   ├── StickerService.java
│   ├── StorageService.java                   # R2 upload
│   ├── StoryService.java
│   ├── SystemIconService.java                # admin overrides for UI icons
│   ├── TwoFactorService.java                 # 2FA opt-in
│   └── UserService.java
├── signaling/
│   ├── SignalingRelayService.java            # WebRTC offer/answer/ICE relay
│   ├── RealtimeNotifier.java                 # new-message and hangup events
│   └── SseSignalingHub.java                  # active event streams
├── util/
│   ├── IdGenerator.java
│   ├── PhoneFormatter.java
│   └── TimeUtil.java
└── web/
    ├── controller/api/                       # /api/* (Bearer JWT)
    ├── controller/web/                       # /web/* (cookie session, browser)
    ├── dto/                                  # Jakarta-validated request records
    ├── exception/                            # ApiException + GlobalExceptionHandler
    └── security/                             # JWT filter + @AuthUser resolver
```

---

## Configuration (`application.yml` + env override)

| Key | Default | Note |
|---|---|---|
| `server.port` | `${APHRODITE_PORT:80}` | HTTP port |
| `server.tomcat.connection-timeout` | `20000` | ms — initial request line |
| `server.tomcat.keep-alive-timeout` | `30000` | ms — idle on kept-alive conn |
| `server.tomcat.max-connections` | `8192` | |
| `server.tomcat.threads.max` | `200` | |
| `server.shutdown` | `graceful` | with `spring.lifecycle.timeout-per-shutdown-phase: 30s` |
| `spring.servlet.multipart.max-file-size` | `50MB` | |
| `spring.mvc.async.request-timeout` | `30000` | ms |
| `aphrodite.jwt.secret` | `${APHRODITE_JWT_SECRET:B374A26A71490437}` | AES-CBC key |
| `aphrodite.jwt.expiration-seconds` | `900` | 15min — rotate via refresh |
| `aphrodite.jwt.refresh-expiration-seconds` | `604800` | 7d |
| `aphrodite.jwt.qr-challenge-ttl-seconds` | `60` | |
| `aphrodite.jwt.login-2fa-ttl-seconds` | `300` | |
| `aphrodite.mongo.uri` | `${MONGO_URI:mongodb://localhost:27017}` | |
| `aphrodite.mongo.database` | `${MONGO_DATABASE:aphrodite}` | |
| `aphrodite.mongo-timeouts.{connect,socket,server-selection}-ms` | `5000 / 15000 / 5000` | |
| `aphrodite.r2.{account-id,access-key-id,secret-access-key,bucket-name,public-domain}` | env vars | |
| `APHRODITE_MONGO_POOL_WAIT_MS` | `2000` | Maximum wait for a pooled connection. An explicit `waitQueueTimeoutMS` in the URI takes precedence. |
| `aphrodite.r2-timeouts.{connect,socket}-ms` | `5000 / 30000` | |
| `aphrodite.signaling.max-session-idle-timeout-ms` | `600000` | 10min |
| `aphrodite.registration.otp-ttl-seconds` | `600` | 10min |
| `aphrodite.sms.provider` | `${SMS_PROVIDER:noop}` | `noop` or `twilio` |
| `aphrodite.sms.{account-sid,auth-token,from-number}` | env (Twilio) | |
| `aphrodite.cors-allowed-origin` | `*` | |
| `aphrodite.online-threshold-seconds` | `300` | online presence window |
| `aphrodite.story-ttl-seconds` | `86400` | 24h |
| SMTP (`spring.mail.*`) | `ssl0.ovh.net:587` | starttls + 5s/10s timeouts |

---

## MongoDB schema

Database: `aphrodite`. All collections.

### `userData`
```jsonc
{
  "_id": "5288764",                       // user_id
  "username": "Adrian",
  "number": "+393519508016",
  "hash_password": "<sha256>",
  "biography": "...",
  "profile_pic": "https://.../pic.jpg",
  "role": "user" | "admin",
  "banned": false,
  "restrictions": ["story", "post", ...],
  "friends": ["6741019"],
  "enemies": ["1234567"],                 // ex `blocked`, migrated on boot
  "last_seen": 1698765432,                // unix epoch sec
  "otp_code": "<sha256>",                 // only during password reset
  "two_factor": { "enabled": true, "channel": "email" },
  "privacy": { "last_seen": "friends", "calls": "everyone", "messages": "friends" }
}
```

### `messages`
```jsonc
{
  "_id": "67a1f3bd10317bc899f33407",           // opaque string, legacy decimal strings remain valid
  "revision": 2,                         // absent until first edit or reply
  "from": "5288764",
  "to": "6741019",                        // peer user_id OR group_id
  "group_id": null,                       // null for direct messages, group ID for groups and channels
  "message": "enc:<base64-aes>",          // ciphertext (legacy plaintext also works)
  "timestamp": "2026-04-30 12:34:56",
  "forwarded_from": { "user_id": "...", "username": "...", "message_id": "..." },
  "replies": [{ "reply_id": "...", "from": "...", "content": "enc:...", "timestamp": "..." }]
}
```

### `posts`
```jsonc
{
  "_id": "1234567",
  "author_id": "5288764",
  "content": "...",
  "media_url": "https://.../...mp4",
  "media_type": "video/mp4",
  "likes": ["6741019"],
  "comments": [{ "comment_id": "...", "author_id": "...", "content": "...", "created_at": ... }],
  "reposted_from": { "post_id": "...", "author_id": "...", "author_username": "...", ... },
  "created_at": 1698765432
}
```

### `stories`
`{ _id, user_id, media_url, media_type, caption, created_at }` — TTL applied via `aphrodite.story-ttl-seconds` server-side filter.

### `calls`
`{ _id, from, to, status: pending|answered|rejected|ended, created_at, updated_at }`

New calls reserve both IDs in `active_participants` using a unique sparse
multikey index. Rejecting or ending a call releases both IDs. A status read
or a new call attempt releases expired reservations on demand.
Pending calls expire after `APHRODITE_CALLS_RING_SECONDS` (default 60).
Connected browsers send heartbeats every 20 seconds. Each side's last heartbeat
(`from_seen` or `to_seen`) expires after 90 seconds. A side that has never sent
a heartbeat gets a six-hour deadline from answer time for older clients.

### `groups`
```jsonc
{
  "_id": "...",
  "name": "...",
  "description": "...",
  "owner_id": "...",
  "is_channel": true | false,
  "members": ["..."],
  "writers": ["..."],                      // subset of members allowed to post
  "created_at": ...
}
```

### `stickers`
`{ _id, shortcode: ":rotfl:", image_url, mime, uploaded_by, created_at }`

### `system_icons`
`{ _id: "chat", image_url, updated_at }` — keyed by stable identifier.

### Auth state (TTL-cleaned)
- `pending_registrations` — `{ _id (challenge), username, hash_password, number, email, otp_hash, expires_at }` — TTL on `expires_at`
- `pending_logins` — `{ _id (challenge), user_id, otp_hash, expires_at }` — TTL on `expires_at`
- `refresh_tokens` — `{ token, user_id, family_id, revoked, expires_at, issued_at }` — TTL on `expires_at`, unique on `token`
- `qr_challenges` — `{ _id, nonce, status: pending|approved, approved_user_id, expires_at }` — TTL on `expires_at`

---

## OpenAPI

Enable the API documentation with `APHRODITE_OPENAPI_ENABLED=true` when
running locally. The default is off. Compose enables the JSON contract at
`/v3/api-docs` and the read-only UI at `/swagger-ui/index.html`. The contract
covers REST controllers under `/api/**`. JSP routes, WebRTC event streams
and internal metrics are documented separately. Protected operations include
`bearerAuth`. The extension `x-aphrodite-signed` indicates that the configured
client signing flow also applies. Generic map responses retain flexible schemas.

## Authentication

### Custom JWT (preserved verbatim from v1)
- Envelope: `Base64({ "accessToken": Base64(AES(session)), "signature": AES(header) })`
- `session` carries `username`, `hash_password`, `role`, `renewal`, `expiration` (epoch sec)
- AES key in `aphrodite.jwt.secret`
- `JwtService.issue` / `validate` are 1:1 ports of the original v1 logic

### Transports
- **REST `/api/*`** → `Authorization: Bearer <token>` (mobile / integrations)
- **Web `/web/*`** + JSP → HTTP-only cookie `aphrodite_session`
- **Signaling** uses the browser session on `GET /web/events` and `POST /web/signaling/send`.

### Refresh tokens
- Short JWT (15min) + opaque refresh token (7d) in cookie `aphrodite_refresh`
- `RefreshTokenService.rotate()` rotates within the same `family_id`; **reuse of a revoked refresh nukes the entire family** (OWASP token-theft pattern)
- Endpoint `POST /api/auth/refresh` and `POST /web/auth/refresh`

### 2FA opt-in
- `/settings` → `two_factor: { enabled, channel: email|sms }`
- When enabled, password login returns `{state:"2fa_required", challenge_id}`
- Step 2: `POST /api/login/2fa` (or `/web/login/2fa`) with `{challenge_id, otp_code}` → tokens
- OTP in `pending_logins` with 5-min TTL

### QR passwordless
- `POST /api/auth/qr/start` → `{challenge_id, nonce, payload, ttl_seconds}` (60s TTL)
- Originator polls `GET /api/auth/qr/status?challenge_id=`
- Authenticated peer scans QR → `POST /api/auth/qr/approve` with `{challenge_id, nonce}`
- Atomic `pending → approved` transition guarded by nonce match
- On status=approved the polling client receives `{authToken, refreshToken}` once and the challenge is **deleted** (single redeem)

### OTP-gated registration
- `POST /api/register` `{username, password, country_code, number, email, channel: email|sms}` → `{state:"pending", challenge_id}`
- `POST /api/register/confirm` `{challenge_id, otp_code}` → tokens
- TTL 10 min on `pending_registrations`

---

## REST API `/api/*`

### Auth (public)
| Method | Path | Body |
|---|---|---|
| POST | `/api/login` | `{username, password}` → `{state:"ok", authToken, refreshToken}` or `{state:"2fa_required", challenge_id}` |
| POST | `/api/login/2fa` | `{challenge_id, otp_code}` → tokens |
| POST | `/api/register` | `{username, password, country_code, number, email?, channel?}` → `{state:"pending", challenge_id}` |
| POST | `/api/register/confirm` | `{challenge_id, otp_code}` → `{state:"success", authToken, refreshToken}` |
| POST | `/api/auth/refresh` | `{refreshToken}` → rotated tokens |
| POST | `/api/auth/qr/start` | → `{challenge_id, nonce, payload, ttl_seconds}` |
| POST | `/api/auth/qr/approve` | `{challenge_id, nonce}` (auth required) |
| GET | `/api/auth/qr/status?challenge_id=` | `{status, [authToken, refreshToken]}` |
| POST | `/api/requestOTP` | `{username, email?, channel?}` |
| POST | `/api/resetPassword` | `{username, otp_code, new_password}` |

### User & profile
| Method | Path |
|---|---|
| GET | `/api/getMe` |
| GET | `/api/getUserById?user_id=` |
| GET | `/api/getUserByName?username=` |
| GET | `/api/getUserStatus?user_id=` (privacy-gated) |
| POST | `/api/changePassword` `{current_password, new_password}` |
| POST | `/api/updateProfileBiography` `{profile_biography}` |
| POST | `/api/updateProfilePhoto` (raw image body, header Content-Type) |

### Chat
| Method | Path |
|---|---|
| POST | `/api/sendMessage?chat_id=` `{message}` |
| POST | `/api/editMessage?message_id=` `{message_content}` |
| GET | `/api/deleteMessage?message_id=` |
| GET | `/api/getUpdate?chat_id=` |
| GET | `/api/replyMessage?message_id=&content=` |
| POST | `/api/forwardMessage?message_id=&chat_id=` |

New direct, group and forwarded messages use 24-character hexadecimal ObjectId
strings. The MongoDB field remains a string. Existing decimal IDs are unchanged
and remain usable in paths, updates and pagination. Keep these values opaque in
external clients. Deploy readers that support both formats before new writers.

For a direct send the service reads the sender's restrictions, then projects
membership, blocks and the recipient's policy in one query across the two
user IDs. It inserts the message directly under the unique MongoDB primary key.
Contact additions and blocks use atomic updates on the owning user document.

The web client uses three additional direct chat reads. Existing full-history
routes remain available for older clients.

- `GET /web/chat/{peerId}/history` returns `{items, hasMore}` with the latest
  50 messages in chronological order. For an older page pass the first
  item's `timestamp` and `_id` as `before` and `beforeId` together.
  IDs are strings, so ties within one second use lexical ID order.
  Edits preserve the timestamp and set `edited_at`.
- `GET /web/chat/{peerId}/revisions` accepts the same cursor as history.
  It returns up to 50 entries with `_id`, `timestamp` and an optional `revision`.
  Treat a missing revision as zero. Edits and replies increment the revision
  in the same update. A missing ID in the checked range signals removal.
- `GET /web/chat/{peerId}/messages/{messageId}` returns a single direct
  message or 404 when absent or outside this conversation.

At startup the repository requests the index
`{from: 1, to: 1, group_id: 1, timestamp: -1, _id: -1}` on `messages`.
For large deployments provision it ahead of rollout.

### Media (raw binary body)
| Method | Path | Content-Type |
|---|---|---|
| POST | `/api/sendPhoto?chat_id=` | `image/jpg` `image/jpeg` `image/png` |
| POST | `/api/sendVideo?chat_id=` | `video/mp4` |
| POST | `/api/sendAudio?chat_id=` | `audio/mpeg` `audio/mp4` `audio/webm` `audio/ogg` |

### Stories
| Method | Path |
|---|---|
| POST | `/api/createStory?caption=` (raw body) |
| GET | `/api/getStories?user_id=` |
| DELETE | `/api/deleteStory?story_id=` |

### Calls
| Method | Path |
|---|---|
| POST | `/api/initiateCall?callee_id=` |
| GET | `/api/answerCall?call_id=&accept=` |
| GET | `/api/endCall?call_id=` |
| GET | `/api/getCallStatus?call_id=` |

### Social
| Method | Path |
|---|---|
| POST | `/api/addFriend?user_id=` |
| POST | `/api/removeFriend?user_id=` |
| GET | `/api/getFriends` |
| POST | `/api/blockUser?user_id=` |
| POST | `/api/unblockUser?user_id=` |
| GET | `/api/getBlockedUsers` |

> JSON keys preserve `blocked`/`getBlockedUsers` for compatibility; storage is `enemies`.

### Feed
| Method | Path |
|---|---|
| POST | `/api/feed` (multipart `content`+`media`) |
| GET | `/api/feed?cursor=&cursorId=&limit=` → `{items, nextCursor, nextCursorId}` |
| GET | `/api/feed/by/{authorId}?cursor=&cursorId=&limit=` |
| POST | `/api/feed/{postId}/like` / DELETE same |
| POST | `/api/feed/{postId}/comment?text=` |
| GET | `/api/feed/{postId}/comments?before=&limit=` |
| POST | `/api/feed/{postId}/repost` |
| DELETE | `/api/feed/{postId}` |

Omit both cursor parameters on the first page. For each subsequent page, pass
`nextCursor` as `cursor` (epoch seconds) and `nextCursorId` as `cursorId` (post
ID string). Posts are ordered by descending creation time, then descending ID.
Both fields are null on the last page. Legacy requests with only `cursor`
continue to return posts strictly older than that second and can skip ties.
The same contract applies to `/web/feed/page`.

Feed pages load author names and pictures in one batch. MongoDB 4.4+ is
required for computed projections that return counts and comment slices.
The web and API comment routes (`/web/feed/{postId}/comments` and
`/api/feed/{postId}/comments`) return `{items, total, nextBefore}`, newest
first. Omit `before` initially, then use `nextBefore` until null. The cursor
is an exclusive array position so new appends do not shift older pages.
The default limit is 20, clamped to 1–50. Missing posts return 404.

### Groups & broadcast channels (one schema, two URLs)

New members can write in ordinary groups. Channel members need an explicit
grant. Inviting an existing member again preserves their current permissions.

History uses the internal `group_id` field to distinguish group messages from
direct messages, even when a group and a user share an ID. Older documents
without that field remain readable when the recipient ID is unambiguous.
If both a group and a user have the same ID, the server leaves those legacy
documents untouched and omits them from both histories until classified.
The history response keeps its original fields.

| Method | Path |
|---|---|
| POST | `/api/groups?name=&description=&is_channel=` |
| GET | `/api/groups` (mine) |
| GET | `/api/groups/{id}` |
| POST | `/api/groups/{id}/members/{userId}` (owner only) / DELETE same |
| POST | `/api/groups/{id}/writers/{userId}` (owner only) / DELETE same |
| POST | `/api/groups/{id}/messages?message=` (writer only) |
| GET | `/api/groups/{id}/messages` (member only) |

### Stickers + system icons
| Method | Path |
|---|---|
| GET | `/api/stickers` |
| POST | `/api/admin/stickers` (multipart shortcode + file) |
| DELETE | `/api/admin/stickers/{stickerId}` |
| GET | `/api/system-icons` |
| POST | `/api/admin/system-icons/{key}` (multipart file) |
| DELETE | `/api/admin/system-icons/{key}` |

### Admin (role gate)
| Method | Path |
|---|---|
| GET | `/api/admin/users` |
| POST | `/api/admin/ban/{userId}` / `/api/admin/unban/{userId}` |
| POST | `/api/admin/restrict/{userId}?permissions=story,post,...` |
| GET | `/api/admin/inspect/{userId}` (👻 ghost — audit log) |
| GET | `/api/admin/inspect/{userId}/conversation/{peerId}` (👻 audit log) |

---

## Web `/web/*` (browser, cookie session)

Mirrors the REST surface for the JSP UI; identical handlers go through the same services. Same paths conceptually but cookie-authenticated and JSON-fragment-shaped for AJAX consumption (see [FRONTEND.md](FRONTEND.md)).

Key web-only endpoints:
- `POST /web/login`, `/web/login/2fa`, `/web/register/start`, `/web/register/confirm`, `/web/logout`
- `POST /web/auth/refresh` (cookie-driven), `POST /web/auth/qr/start`, `GET /web/auth/qr/status`
- `GET /web/user/{userId}/status` (real-time presence)
- `GET /web/user/statuses` returns the signed-in user's contacts keyed by user ID.
  Values contain `is_online` and `last_seen` (epoch seconds, `never` or `private`).
  One read gets the contact IDs, then one projection retrieves their policy,
  reciprocal contact status and last-seen data. Empty lists skip the second read.
- `POST /web/chat/{peerId}/voice` (multipart `audio`)
- `POST /web/call/initiate/{calleeId}` returns `ok`, `call_id` and `ring_seconds` on success.
- `POST /web/call/{callId}/answer?accept=true|false`, `POST /web/call/{callId}/heartbeat`,
  `POST /web/call/{callId}/end` and `GET /web/call/{callId}/status` manage the call.
- `POST /web/settings/privacy`, `/web/settings/2fa`
- `GET /web/i18n/{lang}.json`

---

## WebRTC signaling over HTTP and SSE

Subscribe to `GET /web/events` with the session cookie. Each SSE event named
`signal` contains a JSON payload. Send client events to `POST /web/signaling/send`
as JSON. The response includes `ok` and, on success, `delivered`. If the peer is
offline the response includes a `peer-unreachable` event.

### Envelope
Client payload before signing (see `request-auth.js` for the `_auth` envelope)
```json
{ "type": "incoming-offer", "to": "<peer userId>", "callId": "...",
  "sdp": { "type": "offer", "sdp": "..." } }
```
The server stamps `from` server-side from the authenticated session — peers cannot spoof identity.

Server → client (push):
- `incoming-offer` / `answer` / `ice-candidate` — peer-to-peer relay
- `hangup` — the server notifies the other participant after rejection or termination
- `new-message` carries `from`, `to`, `message_id` and an optional local text preview for the recipient.
- `message-changed` carries the same IDs for sender sync, edits, replies and deletions. Read the indicated message again and remove it on 404.

Direct chat updates reach all registered tabs on an instance. Call signaling
and secret chat still target one stream, preferring the most recent connection.

### Direct chat across instances

The default configuration needs no Redis server. To relay persisted direct
chat notifications, set `APHRODITE_CHAT_REDIS_ENABLED=true` on all nodes and
configure the same Redis service using Spring Boot's `SPRING_DATA_REDIS_*`
settings. `APHRODITE_CHAT_REDIS_CHANNEL` defaults to
`aphrodite:<Mongo database>:direct-chat`. Use a separate channel per deployment.

Pub/Sub forwards IDs and event types only. Message bodies, previews, calls
and secret chat frames stay off this channel. Delivery is best effort. A Redis
outage or a full queue may drop remote events. The client reconciles its
loaded window against MongoDB on reconnection and when the tab regains visibility.
It also checks the active direct conversation while SSE is still connected.
See [browser recovery](FRONTEND.md) and [operating two replicas](ops/README.md#two-application-replicas).

### WebRTC across instances

Enable `APHRODITE_CALLS_REDIS_ENABLED=true` on every participating instance.
Use one shared Redis service and a consistent `APHRODITE_CALLS_REDIS_CHANNEL`
namespace (default `aphrodite:<Mongo database>:calls`). Keep this namespace
separate from chat notifications. The relay is off by default. Secret chat
continues to require an active local recipient stream.

The relay locates a recipient, then selects one node per call and recipient
using an expiring six-hour Redis key. Only the chosen inbox receives SDP,
ICE and hangup frames. The sender waits for an acknowledgement of the SSE
write. That acknowledgement does not confirm media playback or browser receipt.
The time budget is 2 seconds by default (`aphrodite.calls.redis.timeout-ms`,
100–5000 ms). A missing acknowledgement returns an undelivered result without
replaying the frame. The relay accepts up to 128 outstanding requests per node.
After loss of the selected node, start a new call. Keep node clocks synchronized.
The media itself travels over WebRTC. Use a private, authenticated Redis service
with TLS when crossing hosts, since signaling data passes through Redis.

### WebRTC media and TURN

Browsers exchange live audio and optional video directly when possible.
STUN helps discover reachable addresses. A TURN server relays media when
direct paths fail. The authenticated `GET /web/call/ice` endpoint returns
`{iceServers, iceTransportPolicy}` with `Cache-Control: no-store`. Each browser
fetches fresh settings during call setup.

| Environment variable | Default | Purpose |
|---|---|---|
| `APHRODITE_STUN_URLS` | `stun:stun.l.google.com:19302` | Comma-separated STUN URLs. Set to empty to disable STUN. |
| `APHRODITE_TURN_URLS` | Empty | Comma-separated TURN URLs, e.g. `turn:rtc.example.org:3478?transport=udp,turns:rtc.example.org:5349?transport=tcp`. |
| `APHRODITE_TURN_SECRET` | Empty | Shared REST secret. Configure together with the TURN URLs. |
| `APHRODITE_TURN_TTL_SECONDS` | `3600` | Temporary credential lifetime in seconds (60–86400). |
| `APHRODITE_ICE_TRANSPORT_POLICY` | `all` | Use `relay` to require TURN and omit STUN. |

Run coturn separately with `use-auth-secret`, a realm and a `static-auth-secret`
matching the secret supplied to each application node. Use a hostname reachable
by both browsers. Configure the public relay address, open the configured
listener and relay ports and install a matching certificate for `turns:`.
Keep clocks synchronized. Browsers receive a temporary username and credential.
Keep the shared secret on the servers.

---

## Privacy

`PrivacyService` enforces 3 fields (`everyone`/`friends`/`nobody`, default `friends`):
- `last_seen` — `UserService.getStatus` masks to `"private"` when not allowed
- `calls` — `CallService.initiate` returns empty Optional
- `messages` — `ChatService.send` returns empty Optional

**Bidirectional block** (`SocialService.eitherBlocked`): if A blocked B or B blocked A, neither can DM, call, send media, or see the other's stories.

---

## Restrictions (admin)

Token list on `userData.restrictions`. `RestrictionService.assertAllowed(userId, token)` is the gate. Tokens:

| Token | Effect |
|---|---|
| `story` | Cannot create stories |
| `post` | Cannot create feed posts (incl. repost) |
| `media` | Cannot send photo/video/audio in chat |
| `message` | Cannot send chat messages |
| `call` | Cannot initiate calls |

---

## Ghost mode (admin · T&S)

- `GET /admin/inspect/{userId}` — 360° user view (profile, friends, enemies, restrictions)
- `GET /web/admin/inspect/{userId}/conversation/{peerId}` — chat history of any pair

Every access logs `AUDIT ghost-{inspect,conversation} admin=<who> ...` on WARN level for traceability.

---

## Encryption-at-rest (NOT E2EE)

`MessageCryptoService` wraps `CryptoService` (AES-CBC + Base64). Marker `enc:` prefixes ciphertext; rows without it are returned as-is for backward compatibility.

`MessageRepository` encrypts on `insertMessage`/`insertForwarded`/`updateContent`/`appendReply` and decrypts in `findById`/`conversation`/`getReplies`.

> ⚠ The server holds the key — admin ghost mode and full DB access read plaintext. This is **encryption-at-rest with admin override**, not real end-to-end encryption. By design, for moderation.

---

## Boot-time migrations

`EnemiesFieldMigration` runs idempotently on each startup:
- `userData.blocked` → `userData.enemies`
- `userData.role: "staff"` → `role: "admin"`

TTL indexes on `pending_*`, `refresh_tokens`, `qr_challenges` are created from the repositories' constructors (idempotent — ignored if already exists with different definition).

---

## Build & deploy

Prerequisites:
- JDK 17, Maven 3.9+
- MongoDB reachable at `MONGO_URI`
- Cloudflare R2 bucket + credentials
- SMTP (and optionally Twilio) for OTP delivery

```bash
mvn -DskipTests clean package
# → target/aphrodite-backend-2.0.0.war
mvn spring-boot:run
# or:  java -jar target/aphrodite-backend-2.0.0.war
```

---

## Security notes

- ⚠ Default JWT secret (`B374A26A71490437`) is committed for v1 backward-compat and is also the default at-rest message-encryption key. In prod **override** with `APHRODITE_JWT_SECRET`. Rotating it invalidates outstanding sessions and renders existing encrypted messages unreadable — plan a migration window.
- ⚠ R2 dev credentials live in the `legacy` branch's history (`config.yaml` at commit `f9e19e9`). Rotate them on the Cloudflare dashboard before sharing the repo publicly.
- Passwords are SHA-256 (preserved from v1). bcrypt/argon2 with lazy migration on next login is recommended for v2.x.
- Cookies are HTTP-only, `Secure=false` in dev. **Set `Secure=true`** behind HTTPS in prod (`WebAuthController.buildCookie`).
- Logout clears cookies and revokes the refresh token server-side; access JWTs are not blacklist-tracked individually (their 15-min TTL is the bound).
- Admin actions (ban / restrict / ghost) are **audit-logged** at WARN level for compliance.
