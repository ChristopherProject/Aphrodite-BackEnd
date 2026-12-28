# Aphrodite — Backend documentation

Spring Boot 3 application that powers the Telegram-style chat + Instagram/Twitter-style feed of Aphrodite. Java 17, WAR packaging (embedded Tomcat + Jasper for JSP), MongoDB, Cloudflare R2 for media, custom AES JWT, optional Twilio SMS.

For the JSP/JS/CSS UI see [FRONTEND.md](FRONTEND.md).

---

## Stack

| Layer | Tech |
|---|---|
| Runtime | Spring Boot 3.2.12, Java 17, WAR (embedded Tomcat + Jasper) |
| Web | Spring MVC, Server-Sent Events (SSE), optional Web Push |
| Cross-instance events | Optional Redis Pub/Sub relays for chat and WebRTC signaling |
| Persistence | MongoDB sync driver 4.11.2 (wrapped in `@Repository`) |
| Object storage | Cloudflare R2 via AWS SDK v2 (S3-compatible) |
| Mail | Spring Boot Starter Mail (`JavaMailSender`) |
| SMS | Twilio Java SDK 10.x (optional, with `noop` fallback) |
| Auth | Custom AES-CBC + Base64 JWT (preserved from v1) + rotating refresh token |
| i18n | `ResourceBundleMessageSource` + `CookieLocaleResolver` |
| Boilerplate | Lombok |

---

## Project layout

Selected classes and packages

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
│   ├── DirectStateRepository.java            # inbox, preferences and receipts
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
│   ├── ChatHistoryService.java               # pages, revisions and bounded search
│   ├── ChatService.java                      # messages, quotes, reactions and typing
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
│   ├── PasswordService.java                  # bcrypt and legacy SHA-256 verification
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
│   ├── UserService.java
│   └── WebPushService.java                   # browser subscriptions and delivery
├── signaling/
│   ├── RedisCallRelay.java                   # call routing and delivery acknowledgements
│   ├── RedisChatRelay.java                   # direct chat metadata
│   ├── SignalingRelayService.java            # WebRTC offer/answer/ICE relay
│   ├── RealtimeNotifier.java                 # chat and call event delivery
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
| `spring.servlet.multipart.max-file-size`, `max-request-size` | `50MB` each | The whole request includes multipart overhead. |
| `spring.mvc.async.request-timeout` | `30000` | ms |
| `aphrodite.jwt.secret` | Development fallback | Set `APHRODITE_JWT_SECRET` in production. |
| `aphrodite.jwt.previous-secret` | Empty | `APHRODITE_JWT_SECRET_PREVIOUS` enables reads during key rotation. |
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
| `aphrodite.cors-allowed-origin` | Empty | Same origin by default. Set `APHRODITE_CORS_ORIGINS` for additional origins. |
| `aphrodite.online-threshold-seconds` | `300` | online presence window |
| `aphrodite.story-ttl-seconds` | `86400` | 24h |
| SMTP (`spring.mail.*`) | `ssl0.ovh.net:587` | starttls + 5s/10s timeouts |

---

## MongoDB schema

The default database is `aphrodite`. Key collections are listed below.

### `userData`
```jsonc
{
  "_id": "5288764",                       // user_id
  "username": "Adrian",
  "number": "+393519508016",
  "hash_password": "<bcrypt>",
  "biography": "...",
  "profile_pic": "https://.../pic.jpg",
  "role": "user" | "admin",
  "banned": false,
  "restrictions": ["story", "post", ...],
  "friends": ["6741019"],
  "contact_requests": ["9123456"],        // incoming, one-way contact additions
  "enemies": ["1234567"],                 // ex `blocked`, migrated on boot
  "last_seen": 1698765432,                // unix epoch sec
  "recovery_email": "adrian@example.test",
  "verified_email": true,
  "verified_sms": false,
  "otp_code": "<bcrypt>",                 // reset only
  "otp_expires_at": "<BSON date>",
  "two_factor": { "enabled": true, "channel": "email" },
  "privacy": { "last_seen": "friends", "calls": "everyone", "messages": "friends" }
}
```

### `messages`
```jsonc
{
  "_id": "67a1f3bd10317bc899f33407",           // opaque string, legacy decimal strings remain valid
  "revision": 2,                         // absent until first edit, threaded reply or reaction
  "from": "5288764",
  "to": "6741019",                        // peer user_id OR group_id
  "group_id": null,                       // null for direct messages, group ID for groups and channels
  "message": "e2e1:<json>",               // new direct and group content, enc: or plaintext on older rows
  "timestamp": "2026-04-30 12:34:56",
  "forwarded_from": { "user_id": "...", "username": "...", "message_id": "..." },
  "reply_to": { "_id": "...", "from": "...", "message": "enc:..." },
  "reactions": { "6741019": "👍" },
  "replies": [{ "reply_id": "...", "from": "...", "content": "enc:...", "timestamp": "..." }]
}
```

The optional direct `reply_to` references the original author and message.
New clients include the excerpt inside the encrypted body, with a display
limit of 180 Unicode code points. A quote creates a new message. The legacy REST reply
operation appends to the parent's `replies` array instead.

### `direct_chat_state`

`DirectStateRepository` stores one row per `_id: {owner, peer}`. The private flags
`pinned`, `archived` and `muted` default to false. The `delivered` and `read`
positions each contain `{timestamp, _id}` of an incoming message. MongoDB
`$max` advances each position independently so a late acknowledgement from
another device cannot move it backwards. Reading also confirms delivery.

The inbox aggregates the latest messages in both directions and counts incoming
messages after the owner's read position. This keeps previews and counts current
after edits or deletions without storing a second copy of the message body.

### `browser_push`

When enabled, `WebPushService` indexes subscriptions by owner and uses the
provider endpoint as `_id`. Each row includes `family_id`, `p256dh`, `auth`,
`lang` and `updated`. A TTL index expires subscriptions 90 days after their last registration.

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
`{ _id, from, to, mode: audio|video, status: pending|answered|rejected|ended, created_at, updated_at }`

Accepting a call sets `answered_at`. History queries use separate indexes on
`from` and `to`, each followed by descending `created_at` and `_id`.

New calls reserve both IDs in `active_participants` using a unique sparse
multikey index. Rejecting or ending a call releases both IDs. Status reads,
history reads and new call attempts release expired reservations on demand.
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

### Auth state

- `pending_registrations` — `{ _id (challenge), username, hash_password, number, email, otp_hash, expires_at }` — TTL on `expires_at`
- `pending_logins` holds single-use sign-in and configuration challenges with `purpose`, `user_id`, `otp_hash`, `channel`, `session_id`, `enabled` and `expires_at`.
- `refresh_tokens` stores a unique opaque token, `user_id`, `family_id`, `revoked`, `expires_at`, `device`, `issued_at` and `refreshed_at`. An index supports per-user session checks. The login and refresh collections use TTL indexes on `expires_at`.
- `qr_challenges` — `{ _id, nonce, status: pending|approved, approved_user_id, expires_at }` — TTL on `expires_at`
- `account_erasure` holds retryable deletion work. A completed row contains only the retired numeric account ID, retained indefinitely to prevent reuse.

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

### Session validation and deployment

`JwtService` uses the existing envelope with an additional `sid` field that
identifies the refresh family. Every protected request checks the live account,
password binding, time window and an unrevoked, unexpired family in MongoDB.
One successful login creates one family. Several tabs can share it.

**Upgrade all replicas together.** Drain older nodes before relying on
revocation. They lack the family check. Earlier access tokens have no `sid`
and require a refresh or a new sign-in. Existing clients can exchange an
unexpired active refresh token for a new pair. Restart in-progress sign-in
challenges after upgrading. Existing push subscriptions acquire a family
when the browser registers them again.

### Transports

- REST clients use `Authorization: Bearer <token>`. Protected operations
  normally require request signing. The `/api/auth/chain/` bootstrap, rotate and
  invalidate operations are exempt from signing.
- Browsers use the HTTP-only cookies `aphrodite_session` and
  `aphrodite_refresh`. The latter rotates via `POST /web/auth/refresh`.
  REST clients use `POST /api/auth/refresh`.
- Signaling uses the authenticated session for `GET /web/events` and
  `POST /web/signaling/send`. Open event streams recheck the family before
  delivering each event and close on a failed check.

### Refresh and revocation

[Device policy](ops/security-controls.md) applies independent idle and absolute
deadlines of seven and thirty days by default. Access tokens default to 15
minutes and refresh tokens to seven days. Rotation
conditionally replaces the live token in the same family. Consumed values
remain marked revoked until their original expiry. Reusing one revokes its
family. Clients should serialize refresh requests across tabs.

Signing out or revoking a device invalidates its access and refresh tokens,
signing chains and push registrations. Other devices stay signed in. Both a
successful password reset and an authenticated password change clear all
sessions, pending login challenges and approved QR challenges for the account.
A request already running or audio already flowing between peers can outlive
the server session check.

### Two-step verification

In Settings, submit the current password and desired state, then confirm the
code. Enabling verifies the selected destination. Disabling uses the existing
channel. A configuration challenge belongs to the requesting user and
session. It cannot complete a login.

With verification enabled, password login returns a challenge ID. REST uses
`state: "2fa_required"` and the browser receives `two_factor: true`. Submit
`challenge_id` and `otp_code` to `POST /api/login/2fa` or `POST /web/login/2fa`.
The server checks expiry and consumes a successful challenge once. The default
lifetime is five minutes.

See [account factors](ops/factors.md) for passkey enrollment and sign-in,
authenticator codes, the WebAuthn relying party and the separate TOTP key.

### Password recovery

1. Send JSON to `POST /api/requestOTP` with `username`, `channel` and, for
   email, the recovery address. The response gives the same acknowledgement
   for an unknown account or a mismatched contact. Delivery uses the stored
   email or phone.
2. Submit `username`, `otp_code` and `new_password` to `POST /api/resetPassword`.
   The seven-digit code expires after `aphrodite.registration.otp-ttl-seconds`
   (600 by default). A conditional update consumes it and sets the new password.
   The user signs in again.

SMS verification needs a configured Twilio account and sender. SMS recovery
also requires `verified_sms`, recorded after SMS registration or successful
SMS verification setup. A stored phone number alone is insufficient, including
on legacy accounts. Use the registered recovery email when available. The
`noop` provider cannot deliver recovery or two-step sign-in codes.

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

### Auth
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
| POST | `/api/forwardMessage?message_id=&chat_id=` `{message}` |

Send, edit, reply and forward values must contain a [fresh encrypted
envelope](ops/chat-encryption.md) for the destination devices. For a
forward, decrypt the original on the client and encrypt it again for
the new peer. The web forward form takes `to` and encrypted `content`.

New direct, group and forwarded messages use 24-character hexadecimal ObjectId
strings. The MongoDB field remains a string. Existing decimal IDs are unchanged
and remain usable in paths, updates and pagination. Keep these values opaque in
external clients. Deploy readers that support both formats before new writers.

For a direct send the service reads the sender's restrictions, then projects
membership, blocks and the recipient's policy in one query across the two
user IDs. It inserts the message directly under the unique MongoDB primary key.
Contact additions and blocks use atomic updates on the owning user document.

At startup `MessageRepository` requests three indexes on `messages`. Each ends
with descending `timestamp` and `_id`. The leading fields are `(from, to, group_id)`
for direct messages, `group_id` for groups and `to` for older group messages.
For large deployments provision them ahead of rollout.

### Direct media

POST JSON `{message,data}` to `/api/sendPhoto?chat_id=`, `/api/sendVideo?chat_id=`
or `/api/sendAudio?chat_id=`. The envelope in `message` contains the encrypted
file metadata and key. The `data` field holds the Base64-encoded encrypted bytes.

### Stories
| Method | Path |
|---|---|
| POST | `/api/createStory?caption=` (raw body) |
| GET | `/api/getStories?user_id=` |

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

Group details and history require membership. New members can write in ordinary
groups. Channel members need an explicit grant. Inviting an existing member
again preserves their current permissions. The owner cannot remove or mute
themselves. Invitations require an existing user and no block in either direction.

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
| GET | `/api/groups/{id}` (member only) |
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
| GET | `/api/admin/security/rotation-status` |

---

## Web `/web/*` (browser, cookie session)

The [JSP client](FRONTEND.md) uses the session cookie. Web controllers return
JSON and accept query or form parameters unless a different body is specified.

### Session, settings and presence

- `POST /web/login`, `/web/login/2fa`, `/web/register/start`, `/web/register/confirm`, `/web/logout`
- `POST /web/auth/chain` uses the refresh cookie to bootstrap signaling signatures.
- `POST /web/auth/refresh` (cookie-driven), `POST /web/auth/qr/start`, `GET /web/auth/qr/status`
- `GET /web/user/{userId}/status` (real-time presence)
- `GET /web/user/statuses` returns the signed-in user's contacts keyed by user ID.
  Values contain `is_online` and `last_seen` (epoch seconds, `never` or `private`).
  One read gets the contact IDs, then one projection retrieves their policy,
  reciprocal contact status and last-seen data. Empty lists skip the second read.
- `POST /web/settings/privacy` saves visibility and contact policies.
- `GET /web/i18n/{lang}.json`

### Account management

These routes act on the authenticated account. POST bodies use form fields.

| Method and path | Request and result |
|---|---|
| `POST /web/settings/2fa` | `password`, `enabled`, and `channel` when enabling. Returns `challenge_id`. |
| `POST /web/settings/2fa/confirm` | `challenge_id`, `otp_code`. Returns the saved `enabled` state. |
| `GET /web/account/current` | Current `userId`, used to detect a changed session in another tab. |
| `GET /web/account/sessions` | Active devices with opaque family ID, coarse browser/platform label, sign-in, refresh and expiry times in epoch seconds, and a `current` flag. |
| `POST /web/account/sessions/revoke` | `id` from the device list. After five minutes provide the current password. Use `/web/logout` for the current session. |
| `POST /web/account/export` | `password`. Streams a private, non-cacheable JSON attachment. |
| `POST /web/account/delete` | `password` and `confirmation` matching the exact username. Ends all sessions and clears browser cookies. |

The export includes selected profile and contact fields, direct messages,
the user's own group messages, conversation preferences, folders, call
history, group memberships, posts, likes, comments and active stories.
It omits expired messages, attachment bytes, private chat backups, password
hashes, one-time codes, device credentials and signing material.

Deletion marks the account unavailable before removing records. It clears
direct conversations, sent messages, contact links, social content, calls,
queued sends, uploaded documents, account keys and secret backups. A remaining
member inherits an owned group or channel. Empty rooms are removed. A retired
account ID stays reserved even if the username is registered again.

Grant the storage worker bucket listing and object deletion permissions.
After the HTTP response, `AccountErasure` rechecks for late writes and purges
the user's `profile_pic`, `photo`, `video`, `audio`, `story` and `secret-media`
prefixes in batches. Failed attempts remain in `account_erasure` for retry
after the lease expires. A successful response does not imply immediate
object removal. Previously downloaded files, copies on other devices and
external backups follow their own retention policies.

### Direct messages

| Method and path | Request and result |
|---|---|
| `GET /web/chat/inbox` | Optional `peerId`. Returns the caller's contacts keyed by ID, excluding blocks in either direction. |
| `POST /web/chat/{peerId}/preferences` | Supply at least one boolean among `pinned`, `archived` and `muted`. Omitted flags stay unchanged. |
| `POST /web/chat/{peerId}/receipt` | `messageId` and optional `read` (default false). Confirms delivery through that incoming message. |
| `POST /web/chat/delivered` | Form field `batch` contains a JSON object such as `{"6741019":"67a1f3bd10317bc899f33407"}`. Up to 250 peer/message pairs per request. |
| `GET /web/chat/{peerId}/history` | Returns `{items, hasMore}` with up to 50 messages in chronological order. |
| `GET /web/chat/{peerId}/revisions` | Same page format, only `_id`, `timestamp` and optional `revision` (default zero). |
| `GET /web/chat/{peerId}/messages/{messageId}` | Returns one message or 404 when missing or outside this conversation. Omit the final ID for legacy full history. |
| `GET /web/chat/{peerId}/search` | Legacy content only. Nonblank `q` up to 200 characters. For encrypted content, filter history locally. |
| `POST /web/chat/{peerId}/send` | Encrypted `message` and optional `replyTo` from this conversation. Success returns `{ok, message_id}`. |
| `POST /web/chat/{peerId}/typing` | Boolean `typing` sends a transient event to the peer. |
| `POST /web/chat/{peerId}/messages/{messageId}/reaction` | Send a supported `emoji` to replace the caller's reaction, or an empty string to remove it. |
| `POST /web/chat/{peerId}/attachment` | Multipart encrypted `file` (file.bin, application/octet-stream) and sealed `message`. Returns `{ok, message_id}`. |
| `POST /web/chat/{peerId}/voice` | Alias of the encrypted attachment route, with the same fields. |

Each inbox entry contains `unread`, the three flags and `last` (with `_id`,
`from`, `to` and `timestamp`). Encrypted messages have no readable server preview.
`incoming` points
to the newest received message. `myDelivered` and `myRead` describe the caller's
progress. `delivered` and `read` describe the peer's progress. Missing previews
and positions are null. The server resolves positions from incoming IDs.
Duplicates, deleted messages and IDs from other conversations have no effect.

For older history or revision pages pass the first item's `timestamp` and
`_id` together as `before` and `beforeId`. Ties use lexical ID order. Edits
preserve the timestamp and set `edited_at`. An edit, threaded reply or reaction
increments `revision`. A missing ID in the checked range signals removal.

Legacy server search reads a bounded window in memory. A page scans up to 200 messages
and returns up to 25 matches. While `hasMore` is true, use the response's
`before` and `beforeId` for the next request, even when `items` is empty.

Attachments require mutual contacts, message permission and both the message
and media restriction checks. The server handles opaque bytes. Clients
must treat decrypted files as untrusted input.

### Direct delivery and search

The composer persists regular text in IndexedDB before POSTing it. Each send
uses an account-scoped `clientId`, `owner`, `message`, optional `replyTo`,
`sendAt` (epoch milliseconds, up to 365 days ahead) and `ttlSeconds`
(0 or 10–604800). The legacy immediate-send form remains supported.
A worker claims due records from `direct_outbox` across replicas, checks current
permissions, and inserts using a stable message ID. A lost response can be
retried with the same client ID. Completed delivery records drop the body and
expire after 90 days. Expiring messages are filtered at read time and removed
by a background worker. Copies already seen or saved by recipients cannot be recalled.

| Method and path | Behavior |
|---|---|
| `GET /web/chat/{peerId}/scheduled` | List the caller's pending, in-flight and failed scheduled jobs. |
| `DELETE /web/chat/{peerId}/scheduled/{clientId}` | Cancel a pending or failed job. |
| `GET /web/chat/folders` and `PUT /web/chat/folders` | Revisioned list of up to 20 private folders, each with a name and contact IDs. |
| `GET /web/chat/window` | Page through accessible direct chats, groups and channels with `before` and `beforeId`. Decrypt and search locally. The query stays on the client. |
| `GET /web/chat/search` | Legacy server search with `q` and the same page cursor. Only server-readable content can match. |
| `GET /web/chat/document/{messageId}` | Participant-only download, forced attachment. Upload a PDF, ZIP, TXT or CSV of up to 8 MiB through the direct attachment endpoint. |

### Personal space

All routes below are under `/web/personal`. `activity` events contain
only the event type and invalidate the signed-in user's notification list and pin.

| Route | Behavior |
|---|---|
| `GET /activity` | Read the latest 100 grouped notifications. Mention links require current room membership. |
| `POST /seen` | Mark up to 100 event IDs as read for this account. |
| `GET /saved` | Fetch up to 40 saved items. Pass the next cursor as `before`. |
| `POST /notes` | Save private `text`, up to 4,096 characters. |
| `POST /saved/{id}` | Save a direct message reference with `enabled=true`, or remove a bookmark or note with `false`. |
| `GET /pin/{peer}` | Read the shared pin in a direct conversation. |
| `POST /pin/{id}` | Set or remove that pin with `enabled`. Expiring messages are ineligible. |

Private notes use the same storage encryption as direct messages. Bookmarks
and pins resolve live references and require current access. An activity row
holds routing metadata and a timestamp. MongoDB expires it after 30 days.

### Contacts and groups

- `GET /web/search?q=...` matches an exact username, excluding the caller and blocked pairs.
- `POST /web/friends/add/{userId}` adds the caller's contact and returns `{ok, mutual}`.
  The other person can add the caller back using the same route.
- `GET /web/friends/requests` lists up to 50 incoming requests with `user_id`,
  `username` and `profile_pic`. `POST /web/friends/requests/{userId}/dismiss`
  clears a request without adding the contact.
- `GET /web/groups/{groupId}/members` returns `{userId, username, owner, writer}` per member.
- `GET /web/groups/{groupId}/history` uses the direct history cursor and page
  size. It returns `{items, hasMore, canWrite, memberCount, authors}` for members.
  With `revisions=true`, items contain only `_id` and optional `revision`, and
  `authors` is empty. `POST /web/groups/{groupId}/send` accepts `message` and
  returns `{ok, message_id}` on success.

- `GET /web/friends/requests/count` refreshes the badge after a `contact-requests` event.
- `GET /web/groups?channel=true|false` refreshes the directory after roster changes.
  `DELETE /web/groups/{groupId}/membership` removes the caller. An owner must specify
  `?successor=<memberId>` to transfer ownership to another member. The database checks
  both roles, grants posting rights to the successor and removes the outgoing owner
  in one update. A sole owner must add another member before leaving.
- A `room-changed` event carries the group ID and a roster flag. Each replica resolves current
  members and pushes an invalidation to its open streams. Clients re-read authorized history.
  Reconnect and periodic checks recover missed events. The optional Redis relay carries metadata.

See [room collaboration](ops/rooms.md) for granular grants, invitations,
polls, mentions, attachments and message actions served by `WebRoomActionsController`.

### Stories and reports

`GET /web/stories` returns the server time and up to 200 recent slides from
the viewer and mutually visible contacts. Upload `media` (JPEG, PNG or MP4)
and an optional 500-character caption by POST to that path. Owners can remove
a slide with `DELETE /web/stories/{id}`. Reads exclude removed or expired slides
immediately. Default lifetime is 86,400 seconds. A scheduled sweep claims
objects in batches and retries failed object deletions. New uploads use the
`private_story` GridFS bucket. `GET /web/stories/{id}/media` checks current
visibility, expiry and blocks on every request and returns a non-cacheable
resource. API clients use `/api/stories/{id}/media`. An administrator reviewing
an open report can fetch the reported slide only while it is still visible
to the reporter. Older objects already published externally can remain
accessible until storage cleanup and CDN expiry. Invalidate those copies at rollout.

The client records a view with `POST /web/stories/{id}/seen`. Only the author
can read `GET /web/stories/{id}/viewers`. `POST /web/stories/{id}/reply` checks
story access and accepts `clientId` and an encrypted direct `message` for the
story author using the same deduplication rules as chat.

`POST /web/reports` accepts a `kind` (user, post, comment, story, garden, direct or room),
`target`, optional `context` (parent post, peer or group), `reason` and `detail`.
Cases in `moderation_reports` store references and the user's description.
`GET /web/admin/reports` lists the oldest 40 open cases. On-demand inspection
at `GET /web/admin/reports/{id}` checks the reported content again. A POST there
records `decision=resolved` or `dismissed`. Closing a case does not ban an account.

An optional excerpt of one eligible direct or group message requires
`consent=true` and `excerpt`. The client shows a preview. The server
stores this user-supplied statement encrypted at rest and marks it as
unverified. It expires after seven days or on case closure.

### Open Garden

See [Open Garden](ops/open-garden.md) for routes, optional invitation-only
registration, event membership, follow-up windows and deployment.

### Group video

On `/web/room-video/{group}`, GET shows occupancy. POST to `/join` to reserve a seat,
subscribe to `/events` by SSE, then POST to `/pulse` every four seconds to renew
the 25-second lease in `room_video`. Use `/signal` to exchange descriptions
between two active seats and `/leave` to release one. Direct and group calls
share the ICE configuration and call relay. Descriptions and media are not
stored in MongoDB. Only non-channel group members can join. A group has up to
six simultaneous seats in mesh mode. The [SFU integration](ops/calls.md) uses
LiveKit for larger groups. The server issues a short-lived participant grant
after membership checks and rechecks access during the call.

### Call lifecycle and history

- `POST /web/call/initiate/{calleeId}` accepts `mode=audio` (default) or
  `mode=video`. Success returns `{ok, call_id, ring_seconds}`.
- `POST /web/call/{callId}/answer` accepts the callee's boolean `accept`.
  Each side uses `POST /web/call/{callId}/heartbeat` while connected.
- `POST /web/call/{callId}/end` accepts `pendingOnly=true` to cancel ringing
  without terminating a call already accepted in another tab.
- `GET /web/call/{callId}/status` returns a participant's snapshot including
  the peer's username and avatar when available.
- `GET /web/call/history` returns `{items, hasMore}`, up to 40 calls newest
  first. Entries include `id`, `peerId`, `username`, `avatar`, `mode`, `createdAt`,
  `status`, `incoming` and `missed`. For older calls pass the last item's
  `createdAt` and `id` as `before` and `beforeId`.
  With `missed=true` only unanswered incoming calls that ended are included.
  Rejected calls and legacy rows without a mode are excluded from this filter.

### Optional Web Push

Leave all three settings empty to disable delivery. To enable it, configure
`APHRODITE_PUSH_SUBJECT` (a `mailto:` or HTTPS URI), `APHRODITE_PUSH_PUBLIC_KEY`
(Base64 X.509) and `APHRODITE_PUSH_PRIVATE_KEY` (Base64 PKCS#8) with the same
VAPID key pair across instances. Partial configuration fails startup.

- `GET /web/push/key` returns the browser application server key in `key`, or an empty string when disabled.
- `POST /web/push/subscribe?lang=it` accepts the browser's JSON `PushSubscription`.
  Supported locales are `it` (default), `en` and `ru`. The limit is eight devices per account.
- `POST /web/push/unsubscribe` removes the caller's subscription by `endpoint`.

New direct messages, contact requests and web call invitations enqueue
best-effort notifications. Contact requests omit sender identity. Muting suppresses message push. Calls still ring.
Provider TTL is 3,600 seconds for messages and 25 seconds for calls. HTTP 404
or 410 from the provider removes the expired subscription.

---

## WebRTC signaling over HTTP and SSE

Subscribe to `GET /web/events` with the session cookie. Each SSE event named
`signal` contains a JSON payload, beginning with `type: connected`. Views outside
chat use `GET /web/events?callsOnly=true` to receive calls while excluding direct
chat events and secret messages. Send signaling frames as JSON to
`POST /web/signaling/send`. The response includes `ok` and, on success,
`delivered`. A failed delivery includes a `peer-unreachable` event.

### Envelope

The browser signs the following payload with `request-auth.js` when request
signing is enabled. The relay derives `from` from the authenticated session.

```json
{ "type": "incoming-offer", "to": "<peer userId>", "callId": "...", "mode": "audio",
  "sdp": { "type": "offer", "sdp": "..." } }
```

Call frames (`incoming-offer`, `answer`, `ice-candidate`, `hangup`) target one
eligible stream, preferring the most recent connection. So does `secret-message`,
which requires a full chat stream on the same instance. A voice call can
reserve a video track for screen sharing. The relay preserves `mode: audio`
so the browser can distinguish it from a camera call.

### Direct chat events

These events include `from` and `to` and reach all full chat streams for the
intended users.

- `new-message` gives the recipient a `message_id` and optional local `preview`.
- `message-changed` supplies `message_id` for sender sync, edits, reactions,
  threaded replies and deletions. Fetch the message again and remove it on 404.
- `chat-state` signals an inbox refresh. Receipt changes reach both participants.
  Preference changes reach the owner only. A multi-peer batch sends one owner
  refresh with `from` and `to` both set to the owner.
- `chat-typing` carries a boolean `typing` for the recipient only.

### Direct chat across instances

The default configuration needs no Redis server. To relay direct chat
events, set `APHRODITE_CHAT_REDIS_ENABLED=true` on all nodes and
configure the same Redis service using Spring Boot's `SPRING_DATA_REDIS_*`
settings. `APHRODITE_CHAT_REDIS_CHANNEL` defaults to
`aphrodite:<Mongo database>:direct-chat`. Use a separate channel per deployment.

Pub/Sub forwards IDs, event types and the typing flag. Message bodies, previews, calls
and secret chat frames stay off this channel. Delivery is best effort. A Redis
outage or a full queue may drop remote events. The client reconciles its
loaded window against MongoDB on reconnection and when the tab regains visibility.
It also checks the active direct conversation while SSE is still connected.
See [browser recovery](FRONTEND.md) and [operating two replicas](ops/README.md#two-application-replicas).

### WebRTC across instances

Enable `APHRODITE_CALLS_REDIS_ENABLED=true` on every participating instance.
Use one shared Redis service and a consistent `APHRODITE_CALLS_REDIS_CHANNEL`
namespace (default `aphrodite:<Mongo database>:calls`). Keep this namespace
separate from chat notifications. The relay is off by default.

When the separate chat relay is enabled, secret messages first try a local
chat stream. If none accepts delivery, a metadata probe on the chat namespace
with suffix `:secret` locates another replica with a matching chat stream.
Only one selected node receives the encrypted envelope. A positive acknowledgement
means an SSE write succeeded. Offline recipients still rely on the sending
browser's outbox. No conversation body is stored in Redis.

The relay locates a recipient, then selects one node per call and recipient
using an expiring six-hour Redis key. Only the chosen inbox receives SDP,
ICE and hangup frames. The sender waits for an acknowledgement of the SSE
write. That acknowledgement does not confirm media playback or browser receipt.
The time budget is 2 seconds by default (`aphrodite.calls.redis.timeout-ms`,
100–5000 ms). A missing acknowledgement returns an undelivered result without
replaying the frame. The relay accepts up to 128 outstanding requests per node.
After loss of the selected node the client reconnects with its active call ID.
The new node validates participation and state before rebinding the route.
A failed media path can still require redial. Keep node clocks synchronized.
The media itself travels over WebRTC. Use a private, authenticated Redis service
with TLS when crossing hosts, since signaling data passes through Redis.

### WebRTC media and TURN

Browsers exchange live audio and optional video directly when possible.
The response's `Permissions-Policy` allows same-origin microphone, camera,
screen capture and speaker selection, subject to browser support and consent.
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

[Privacy settings](ops/privacy.md) define nine audience controls with per-contact
exceptions. The browser reads and saves them through `/web/settings/privacy`.
`GET` and `POST /web/account/retention` control expiry of new direct text messages
and the lifetime of personal activity and sign-in events.

**Bidirectional block** (`SocialService.eitherBlocked`): if A blocked B or B blocked A, neither can DM, call, send media, or see the other's stories.

---

## Restrictions (admin)

Token list on `userData.restrictions`. `RestrictionService.assertAllowed(userId, token)` is the gate. Tokens:

| Token | Effect |
|---|---|
| `story` | Cannot create stories |
| `post` | Cannot create feed posts (incl. repost) |
| `media` | Cannot send photo/video/audio in chat |
| `message` | Cannot send messages, attachments, typing indicators or reactions |
| `call` | Cannot initiate calls |

---

## Optional admin inspection

Account and conversation inspection is disabled by default, including the REST
endpoints. Moderators can still review individual reports. See [policy and
deployment settings](ops/privacy.md). Only if explicitly enabled, these pages
are available to administrators.

- `GET /admin/inspect/{userId}` — 360° user view (profile, friends, enemies, restrictions)
- `GET /web/admin/inspect/{userId}/conversation/{peerId}` — chat history of any pair

Every access logs `AUDIT ghost-{inspect,conversation} admin=<who> ...` on WARN level for traceability.

---

## Message storage and encryption

New direct and non-channel group writes require [client-encrypted envelopes](ops/chat-encryption.md).
The session and signing formats are unchanged. Existing clients must upgrade
before sending. The server stores and returns opaque content. Local search runs
in the browser. Files use authenticated downloads. Broadcast channels and
pre-upgrade content retain server-readable storage.
Secret chat uses a [separate client-side flow](ops/device-privacy.md).
Single-host deployments keep binary objects in private GridFS with live access checks.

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

- The `prod` profile and `APHRODITE_ENFORCE_PRODUCTION_SECURITY=true` each
  activate startup checks in `ProductionSecurityRules`. Set a random
  `APHRODITE_JWT_SECRET` of at least 32 characters. This key also protects
  older chat bodies and channel content. Keep the previous key configured during rotation until
  old tokens expire and stored messages have been migrated.
- Passwords use bcrypt (cost 12). Successful password login upgrades legacy SHA-256 hashes.
- Session and refresh cookies are HTTP-only, with `SameSite=Strict` by default.
  Production checks require `APHRODITE_COOKIE_SECURE=true` and `APHRODITE_REQUIRE_TLS=true`.
- [Session revocation](#refresh-and-revocation) invalidates access before the JWT expires.
- Optional broad admin inspection records audit events at WARN level.
