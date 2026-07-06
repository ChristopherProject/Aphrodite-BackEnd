# Secret rotation — operational runbook

This guide covers rotating secrets **without changing application logic**. Existing refresh/chain rotation behaviour is reused.

## JWT signing key (`APHRODITE_JWT_SECRET`)

Tokens are signed with AES-CBC via `CryptoService`. New tokens always use the **current** secret; validation accepts the **previous** secret during grace rotation.

### Zero-downtime rotation

```bash
# Step 1 — note current secret
echo "$APHRODITE_JWT_SECRET"

# Step 2 — deploy with both keys
export APHRODITE_JWT_SECRET_PREVIOUS="$APHRODITE_JWT_SECRET"
export APHRODITE_JWT_SECRET="$(openssl rand -base64 48)"

# Step 3 — redeploy, verify login + API still work

# Step 4 — wait max refresh TTL (default 7 days) for old tokens to expire

# Step 5 — remove previous secret and redeploy
unset APHRODITE_JWT_SECRET_PREVIOUS
```

### Verify posture (admin API)

```http
GET /api/admin/security/rotation-status
Authorization: Bearer <admin-access-token>
```

Returns checklist, `jwt_grace_rotation_active`, and production violations — **no secret values**.

## Chain ratchet keys

Chain keys rotate automatically:

- On JWT refresh (`/web/auth/refresh`, `/api/auth/refresh`)
- After `rotate-after-seconds` (default 15m)
- After `rotate-after-requests` (default 500 signed `/api/*` calls)

No manual operator action required. Clients re-bootstrap via existing login/refresh responses.

## Refresh tokens

Refresh tokens rotate on each use (family-based). To force global logout after JWT secret compromise:

1. Rotate JWT secret (above)
2. Optionally purge `refresh_tokens` collection in MongoDB (all users must re-login)

## R2 / Mongo credentials

Standard cloud credential rotation:

1. Create new R2 access key / Mongo user
2. Update env vars
3. Redeploy
4. Revoke old credentials

No app code change required.

## TLS certificates

Terminate TLS at reverse proxy (recommended). Renew certs on proxy; app sees `X-Forwarded-Proto: https`.

If using embedded Tomcat TLS, renew keystore and restart — `require-tls` still redirects HTTP.

## Production checklist

| Variable | Purpose |
|----------|---------|
| `SPRING_PROFILES_ACTIVE=prod` | Enables prod defaults |
| `APHRODITE_JWT_SECRET` | Current signing key |
| `APHRODITE_JWT_SECRET_PREVIOUS` | Grace rotation only |
| `APHRODITE_COOKIE_SECURE=true` | Secure cookies |
| `APHRODITE_REQUIRE_TLS=true` | HTTP→HTTPS redirect |
| `APHRODITE_TRUST_FORWARDED_HEADERS=true` | Behind reverse proxy |
| `APHRODITE_TRUSTED_PROXY_CIDRS` | IPs/CIDRs allowed to set `X-Forwarded-*` |
| `APHRODITE_ALLOWED_HOSTS` | Public hostnames this instance serves |

Startup fails in prod if any required control is missing (`ProductionSecurityRules`).

### Trusted proxy CIDRs

When rotating infrastructure (new load balancer, new VPC subnet):

1. Add the **new** proxy CIDR to `APHRODITE_TRUSTED_PROXY_CIDRS` (comma-separated)
2. Deploy and verify TLS redirect + login still work
3. Remove the old CIDR once traffic has migrated

Never leave the app port exposed to the public internet without restricting which remote addresses may set forwarded headers.
