# Authenticator apps and passkeys

## Local use

Use the Compose stack and open [the local app](http://localhost:8080).
The default passkey site is exactly `http://localhost:8080`. Access via
`127.0.0.1`, another port or a different hostname uses a different origin.

- In **Settings → Passkeys**, choose a label, enter the current password and
  follow the device prompt. At sign-in select **Sign in with a passkey**.
  The device must support discoverable credentials, user verification and the
  browser's native WebAuthn JSON methods. A passkey replaces the password for
  browser login. A configured second step still applies.
- The list shows creation and last-use times. Removing a passkey requires the
  current password. Existing sessions can be revoked separately from the active
  devices list. Remove the corresponding entry in the local password manager
  if desired. Password changes alone do not remove registered passkeys.
- In **Settings → Two-step verification**, select the authenticator app option,
  confirm your password and scan the QR code or enter the setup key manually.
  Keep a secure backup of that key before confirming. Enter a fresh six-digit
  code. Disabling the factor also requires a fresh code and password.
  The existing email and SMS options continue to use seven digits.
- If a second factor is already active, disable it using the current method
  before selecting another. Password recovery leaves the second factor enabled.
  Without the device or a backup of the setup key the account can be locked out.

## Deployment

| Environment variable | Purpose |
| --- | --- |
| `APHRODITE_PASSKEY_ORIGIN` | Exact public HTTPS origin, with a non-default port if used, without a trailing slash. Local default `http://localhost:8080`. |
| `APHRODITE_PASSKEY_RP_ID` | DNS name for the relying party. Prefer the public host itself. Never include a path, scheme or port. Local default `localhost`. |
| `APHRODITE_TOTP_KEY` | Separate high-entropy secret, at least 32 characters. The local Compose stack generates a 32-byte random key encoded in hex once in its shared configuration volume. Supply a separate managed secret in production. |

Use consistent settings, synchronized clocks and shared MongoDB across replicas.
Keep the authenticator encryption key in protected, restorable storage separate from
the database. Check access to this key before restoring the database. Missing or
short keys hide enrollment and prevent code verification. Changing the key without
migrating encrypted seeds prevents existing authenticator logins. Changing the RP ID
requires registering passkeys for the new site.

The Yubico WebAuthn server verifies responses. Enrollment options are tied to the
signed-in account and session. A short-lived HTTP-only cookie identifies a pending
browser login. The request documents in `passkey_challenges` expire after two minutes
and can be consumed once. Public credentials and opaque handles are in `passkeys`
and `passkey_handles`. Private keys stay with the authenticator.

Java TOTP generates QR data and codes. Spring Security Crypto encrypts TOTP seeds
for storage under `two_factor` and during setup. The accepted clock window is one
30-second step either side of the current time. A conditional MongoDB update
enforces one use per accepted step across replicas. A reused code can be retried
with the next code. The built-in rate limiter is process-local. Configure ingress
limits for sign-in and factor requests on multi-node deployments.

## Verification

Run the integration suite with MongoDB and `APHRODITE_INTEGRATION=true`.
The two-replica CI task runs `ops/browser-factors.mjs` with Playwright's virtual
authenticator, a disposable Mailpit account and a test OTP app. Check enrollment,
sign-in, the second factor and removal separately on the actual HTTPS site using
a physical device before enabling a public rollout.
