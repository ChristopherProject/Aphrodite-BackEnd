# Linked devices and account recovery

Open **Settings → Active sessions** to see the coarse platform, browser, sign-in,
recent activity and current expiration for each device. A custom device name is
private to your account. Clear it to revert to the automatic label. A separate
form signs out every other session while retaining the current browser.

## Session limits

- Each new login defaults to 7 days idle and 30 days absolute. Set this
  session's idle timeout to 15 minutes, 1 hour, 1 day or 7 days. Choose an
  absolute limit of 1, 7 or 30 days. It starts at the original sign-in. A
  shorter timeout cannot be applied retroactively to a session that would
  already be expired. Sign in again to apply that limit.
- Visible keyboard, pointer and wheel activity renew idle time, coalesced
  across 30 seconds in the browser. Navigations and authenticated API calls
  also count. Incoming events, Web background reads and rotating credentials
  do not keep an idle browser session alive. The earliest of idle expiry,
  absolute expiry and refresh token expiry wins. The current expiration shown
  in Settings accounts for all three.
- MongoDB checks the deadlines on access, rotation, event delivery and queued
  push. A previously open WebRTC media path or downloaded content may outlive
  server authorization. Sign out of untrusted devices before leaving them.
- Use matching versions on all replicas. Existing sessions use their original
  sign-in and latest recorded refresh as fallback timestamps. Users with older
  sessions may need to authenticate again.

## Alerts and recent proof

A successful login creates a short history entry with the account, opaque
session identifier, coarse browser/platform label and time. No IP, precise
location, full user agent, message, token or custom device name is recorded
in this history. A generic **login-change** SSE notification refreshes the
other sessions. Browsers that opted into Web Push also get a generic notice
without device details. The app checks recent sign-ins at the next open or
reconnect. Dismissing an alert affects only the current session. Settings
shows up to 30 entries. They expire after 30 days with asynchronous MongoDB
TTL cleanup. Selecting shorter event retention reduces this window on the
next hourly cleanup. Clear the history at any time using your current password.
Account erasure removes all records. Backup retention is separate.

Bulk sign-out, session lifetime changes and clearing history require the
current password. Other sensitive actions including export, deletion,
passkey management and second factor changes retain their own fresh proof.
Individual revocation and QR approval require the password after five
minutes. On HTTP 403, older clients should request the current password and
include **password** in the form for POST /web/account/sessions/revoke or
in the JSON body for POST /api/auth/qr/approve. QR approvals are single-use
and bound to their approving session. In-progress QR requests may need to
be restarted after rollout.

## One-time recovery codes

Enable two-step verification and open **Recovery codes**. Enter the current
password and a fresh code from the configured factor. Save the eight codes
offline before closing the panel. They disappear after two minutes or when
leaving the page. Store them separately from the password and authenticator.
Only owner-bound SHA-256 digests of independent 128-bit random values are
stored under the account's factor configuration.

At the second step of sign-in, choose **Use a recovery code** and enter one
unused code. You still need the password or a passkey. The same option is
available when disabling a lost factor after confirming the password.
Keep at least two codes to sign in and replace a lost factor. One code
cannot be used twice. If email or SMS delivery is unavailable and codes
remain, the second step can default to recovery. Normal attempt limits
apply. Generating another set invalidates the previous one. Disabling the
factor removes its codes. Lost factors without backup codes or a saved
authenticator setup key may leave the account inaccessible.

## Verification

Run the Java integration suite against disposable MongoDB and the regular
JavaScript suite. The scaled browser scenario in `ops/browser-account.mjs`
covers cross-replica alerts, naming, policy updates, recovery login, bulk
revocation, history deletion, export, password reset and account erasure
with synthetic identities and a local test mail server.
