# Aphrodite — Threat Model

This document describes what Aphrodite protects against, what it explicitly does **not** protect against, and the trust boundaries between components. It reflects the architecture as implemented (SSE signaling, chain ratchet, secret chat E2E, custom JWT).

## System overview

```
[Browser / API client]
        │ HTTPS (required in prod)
        ▼
[Reverse proxy] ── optional TLS termination
        │
        ▼
[Aphrodite Spring Boot app]
   ├── JSP UI (cookie JWT)
   ├── /api/* (Bearer JWT + chain ratchet)
   ├── /web/* (cookie JWT + CSRF Origin check)
   ├── SSE /web/events + POST /web/signaling/send
   └── MongoDB + Cloudflare R2
```

## Assets

| Asset | Storage | Sensitivity |
|-------|---------|-------------|
| User passwords | MongoDB (BCrypt) | Critical |
| Session JWT / refresh tokens | HttpOnly cookies / MongoDB refresh families | Critical |
| Chain ratchet keys | MongoDB | Critical |
| Normal chat messages | MongoDB + AES at-rest (server key) | High |
| Secret chat plaintext | **Never on server** — IndexedDB client only | Critical (client) |
| Secret chat E2E public keys | MongoDB | Medium |
| Secret chat encrypted backup | MongoDB (server-managed backup key per user) | High |
| Secret chat encrypted media | R2 (opaque `.enc` blobs) | Medium (metadata only) |
| Media (normal chat) | R2 | Medium |

## Trust boundaries

1. **Client ↔ Server transport** — Must be TLS in production (`require-tls`, `cookie-secure`). Without TLS, cookies and tokens are exposed.
2. **Server ↔ MongoDB / R2** — Trusted if network credentials are protected. App does not encrypt MongoDB fields beyond existing server crypto for normal messages.
3. **Server operator** — Can read normal chat, metadata, encrypted secret backups (has backup key), and relay secret messages without reading plaintext. **Cannot** read secret chat plaintext if E2E is implemented correctly on the client.
4. **End users** — Mutual friends required for normal media; secret chat requires key exchange.

## Threats mitigated

| Threat | Mitigation |
|--------|------------|
| Session hijack (network) | TLS required in prod; Secure + SameSite cookies |
| CSRF on web UI | SameSite Strict + Origin/Referer filter on `/web/*` POST |
| XSS | CSP headers; `<c:out>` on biographies; client URL sanitization |
| Replay on `/api/*` | Chain ratchet (nonce, timestamp, HMAC, index) |
| Replay on signaling | Signed envelopes + secret-message dedup |
| Credential stuffing | Login rate limiting |
| Weak default secrets | Startup validation in prod profile |
| MIME confusion uploads | Magic-byte validation before R2 |
| Clickjacking | `X-Frame-Options: DENY`, CSP `frame-ancestors` |
| HTTP downgrade | `HttpsEnforcementFilter` when `require-tls` |
| X-Forwarded-Proto spoofing | `TrustedProxyUtil` — only trusted proxy CIDRs may set forwarded headers |
| Host header poisoning | `HostAllowlistFilter` when `APHRODITE_ALLOWED_HOSTS` is set |
| Scanner / CVE probes | `InfrastructureProbeFilter` drops common exploit paths early |
| Sensitive response caching | `Cache-Control: no-store` on auth/API/signaling paths |
| Error detail leakage | Prod profile disables stack traces and binding errors in HTTP responses |

## Out of scope / known limitations

| Scenario | Status |
|----------|--------|
| **Signal-level E2E** | Secret chat uses ECDH + AES-GCM per session, not Double Ratchet — no continuous forward secrecy across messages |
| **Zero-knowledge backup** | Server holds per-user backup key — operator can decrypt backups |
| **Server compromise** | Attacker with full DB + JWT secret can impersonate users, read normal chat, decrypt backups |
| **Client compromise** | Malware on device can read IndexedDB secret history and private keys |
| **Metadata privacy** | Server sees who talks to whom, call state, timing, IP (via proxy logs) |
| **Quantum resistance** | P-256 / AES-GCM — not post-quantum |
| **Supply chain** | Standard Maven dependencies — no reproducible builds documented |

## Attacker personas

### Network attacker (passive/active)
- **Blocked by:** TLS, HSTS via CSP upgrade-insecure-requests when cookie-secure
- **Not blocked if:** TLS disabled, user accepts invalid cert

### Web attacker (malicious site)
- **Blocked by:** SameSite cookies, CSRF Origin filter
- **Not blocked if:** XSS exists in app or user installs malicious browser extension

### Authenticated malicious user
- **Blocked by:** Friend gates, call-state gates, rate limits, admin RBAC
- **Can:** Spam friends within rate limits, upload media to allowed recipients

### Insider / operator
- **Can:** Read normal messages, inspect users (admin), access encrypted backups, revoke bans
- **Cannot:** Read secret chat plaintext without client keys (if client crypto is correct)

## Security controls map

```
Authentication     → BCrypt + custom JWT + refresh rotation
Authorization      → Role (user/admin) + friend/block gates + restrictions
Transport          → TLS (prod) + security headers
API integrity      → Chain ratchet HMAC
Realtime integrity → Signaling envelope signing + replay dedup
E2E confidentiality→ Client-side Web Crypto (secret mode only)
Availability       → Rate limits (partial DoS mitigation)
```

## Operational assumptions

Production deployments **must** set:

```bash
SPRING_PROFILES_ACTIVE=prod
APHRODITE_JWT_SECRET=<random ≥32 chars>
APHRODITE_COOKIE_SECURE=true
APHRODITE_REQUIRE_TLS=true
APHRODITE_ALLOWED_HOSTS=aphrodite.example,www.aphrodite.example
APHRODITE_TRUSTED_PROXY_CIDRS=10.0.0.0/8   # CIDR of your reverse proxy / load balancer
# Reverse proxy must send X-Forwarded-Proto: https
```

**Important:** If the app port is reachable directly from the internet, clients could otherwise spoof `X-Forwarded-Proto: https` and bypass TLS redirect. Restrict ingress to the proxy only, and list proxy IPs in `APHRODITE_TRUSTED_PROXY_CIDRS`.

See [SECRET_ROTATION.md](SECRET_ROTATION.md) for key rotation without mass logout.

## Review cadence

Revisit this document when adding: new transport (WebSocket return), new persistence for secret messages, federated/multi-tenant deployment, or mobile native clients.
