# Session and cookie contract v1

This revision describes the existing Aphrodite session. The version of this
document adds no field to a request. One sign-in creates one server-side
session family. Multiple tabs can share a family. A new sign-in on another
device creates another family.

## Client contract

| Operation | REST client (JSON) | Browser (form fields and cookies) |
| --- | --- | --- |
| Password sign-in | `POST /api/login` | `POST /web/login` |
| Pending second factor | `state = "2fa_required"` | `ok = true` and `two_factor = true` |
| Complete second factor | `POST /api/login/2fa` | `POST /web/login/2fa` |
| Session issued | `authToken` and `refreshToken` strings | `aphrodite_session` and `aphrodite_refresh` cookies |
| Present access token | `Authorization: Bearer <authToken>` | Browser supplies `aphrodite_session` |
| Rotate | `POST /api/auth/refresh` with `refreshToken` | `POST /web/auth/refresh` with `aphrodite_refresh` |

Sign-in takes `username` and `password`. A pending challenge carries
`challenge_id` and `channel`. Clients MUST complete it with `challenge_id`
and `otp_code` before treating the login as complete. The default challenge
lifetime is 300 seconds. A successful response may also contain signing
chain bootstrap fields. Refresh clients MUST install the replacement pair
together and SHOULD serialize refreshes across tabs sharing a family.
Browser clients MUST check the JSON `ok` flag even on HTTP 200.

## Access envelope and transport

Clients MUST treat both values as opaque. Aphrodite calls its server-owned
access envelope a JWT. Standard JWT compact serialization does not apply.
The REST value is standard padded Base64 of the UTF-8 JSON envelope.
Its `accessToken` and `signature` strings carry the server's session and
delivery header respectively. The session binds an account `serial` to a
family `sid`. Clients MUST preserve the issued string exactly. The refresh
value is separate and never goes through the access cookie codec.

For a nonempty access value, let `E` be the bytes obtained by standard
Base64 decoding. The browser transport is
`"gz1." + unpadded_base64url(gzip(E))`. The encoder limits `E` to 16,384
bytes and the entire cookie value to 3,800 characters. The receiver reverses
the transform and restores standard padded Base64 before validation. A legacy
value without the prefix passes through unchanged. Conformance compares
restored bytes across encoders because gzip headers and compression can vary.
The encoder returns an empty value for deletion. A Bearer header takes
precedence when both access transports are present.

Both cookies use `HttpOnly` and path `/`. The `Secure` and `SameSite` flags
follow `aphrodite.security.cookie-secure` and
`aphrodite.security.cookie-same-site`. Each
persistent cookie uses its own token lifetime as Max-Age. With
`aphrodite_shared=1`, the browser receives session cookies instead.
Deletion sets Max-Age to zero in either mode.

## Server state and observable guarantees

| Event | Result |
| --- | --- |
| Issue | A new family receives a fresh access and refresh pair. |
| Access expires while family remains live | The client can rotate its current refresh value. |
| Successful rotation | The family ID stays fixed. The refresh expiry advances. Neither the idle nor the absolute deadline advances. |
| Recognized reuse of a consumed refresh value | The server revokes the family. It retains the consumed record for TTL cleanup at its original expiry. |
| Browser logout | `POST /web/logout` clears both cookies and revokes the family identified by the refresh cookie when available. |
| Family revoked or expired | Subsequent family checks fail, including checks for still-unexpired access tokens. A new sign-in is required. |

Access uses Unix seconds with `renewal <= now <= expiration`. The defaults
for `aphrodite.jwt.expiration-seconds` and `aphrodite.jwt.refresh-expiration-seconds`
are 900 and 604,800. Acceptance also requires a matching live account, username,
password binding and active family. A family must be unrevoked and strictly
before all three deadlines — refresh expiry, idle expiry (default seven days)
and absolute expiry (default thirty days from sign-in). User activity can
renew the idle deadline. See [device policy](../../../ops/security-controls.md).

These guarantees depend on replicas sharing session state and running
compatible checks. Revocation applies at the next check. Work already in
progress and established peer media may continue. Successful cookie decoding
alone establishes no identity.

## Evidence

The [synthetic cookie vector](vectors/cookie.json) covers transport only.
[SessionCookieCodecTest](../../../src/test/java/it/adrian/code/web/security/SessionCookieCodecTest.java)
round-trips an issued envelope with simulated account and session storage.
[SessionControlsIntegrationTest](../../../src/test/java/it/adrian/code/integration/SessionControlsIntegrationTest.java)
and [AccountIntegrationTest](../../../src/test/java/it/adrian/code/integration/AccountIntegrationTest.java)
exercise deadlines, rotation and revocation against the database.
See [JwtService](../../../src/main/java/it/adrian/code/service/JwtService.java)
and [RefreshTokenRepository](../../../src/main/java/it/adrian/code/repository/RefreshTokenRepository.java)
for the server-side transitions.
