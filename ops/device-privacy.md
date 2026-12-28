# Device privacy and upgrades

## On a public or borrowed computer

Select **Shared device** at login, including before starting a QR or passkey
login. This browser preference persists until disabled. New session and
refresh cookies have no persistent expiry. The server still enforces the
[account deadlines](security-controls.md). Sign out explicitly before
leaving. Some browsers restore session cookies when reopening tabs.

Shared mode disables push enrollment, secret chat, drafts on disk and the
offline reader. The regular text queue runs in memory. A reload or closing
the page loses any pending messages. Enabling this mode in Settings asks
before removing local data for the current account and signing out. Back
up secret history and send pending messages first. A shared login does not
erase other accounts' existing IndexedDB data. Use a separate browser profile
on public machines. Files saved to disk are outside the app's control.

## Personal devices

In Settings, open **On this device → Auto-lock**. Choose 1, 5, 15 or 30
minutes and enter a PIN twice. The screen locks immediately after setup.
Unlock with the PIN or an enrolled passkey. The authenticator decides
whether to require a fingerprint, face recognition or a device code.
Passkey challenges are session-bound, short-lived, verified on the server
and separate from primary login. They never issue a login session.
Forgot the PIN? Sign out and sign in with the same account on a fresh
browser profile. Back up your secret history before removing site data.

The PIN is a visual guard against casual access. The browser stores a
salted PBKDF2 verifier. It does not encrypt IndexedDB, terminate an active
call or replace operating system protection. New tabs start locked.
The offline reader stays hidden while the lock is configured. A user with
control of the browser profile can access local records. The private
identity, local secret messages and queued messages are stored on the device.
Signing out of a personal browser preserves local secret history.

## Conversation identity

Use the lock in an individual conversation on a trusted device. Both people
must have opened an updated chat client. Open the safety bar and compare the
entire code in person or via a trusted independent channel. The file picker
reads a picture of the other person's QR locally. It never uploads the image.
A mismatch suspends sends pending verification. One secret identity is active
per account. Moving secret chat to a different browser replaces the published
public key and requires a new comparison with contacts. Old private keys stay
on their original device. Update all clients together. The old wire format
is incompatible, including pending encrypted sends. Finish sending before
upgrading. A live recipient is needed for immediate delivery.

The client uses TweetNaCl.js authenticated boxes for secret messages.
Private identity keys stay on the device. Encrypted messages include their
routing context and message ID. The safety code binds both accounts and
public keys. Initial trust is on first use until users compare codes.
Static box keys do not provide forward secrecy. The service supplies the web
client and key directory. Users must trust the served client, device and
software updates. The server still sees routing, times and traffic sizes.
Regular direct chats, groups and calls have separate data paths. Do not
advertise the whole service as end-to-end encrypted.

## Personal snapshots

Open the safety bar and choose **Generate recovery key**. Store the key
outside Aphrodite before saving. One manual snapshot covers the secret
texts and attachment references on this browser. Attachments are separately
encrypted and require the original stored bytes. Snapshots exclude private
identity keys, verification state and pending outbox entries. A new copy
replaces the previous snapshot only after confirmation and version checking.
The server stores opaque AES-GCM ciphertext with a 5 MiB base64 limit.
Each new snapshot has a new random key generated in the browser. Losing
that key makes server recovery impossible. Restore merges into local history.
Deleting the server copy preserves local messages.

For old automatic snapshots, use **Import old snapshot using the server key**
before creating a new personal snapshot. Only existing pre-upgrade records
can use that recovery flow. The application never creates another managed key.
Replacing or deleting the old snapshot retires its key. Previously exported
data, database backups and cached copies have their own retention deadlines.

## Deletion settings

Choose automatic expiry for newly sent direct texts in Settings. The timer
runs from delivery and applies to both participants. A shorter one-off timer
wins. The previous default of no automatic expiry remains until changed.
Existing messages, groups, documents, secret history, media files, downloaded
copies and independent backups are outside this setting. The separate
notification and sign-in history preference is 1, 7 or 30 days. Short retention
is applied hourly. The maximum uses MongoDB TTL cleanup. Copies exported by
a user cannot be deleted remotely.

## Verification

Docker packages the browser libraries locally. Standalone builds need
`sh ops/browser-libs.sh` before `mvn package`. The two-replica CI runs
`browser-personal.mjs`, `browser-account.mjs`, `browser-privacy.mjs` and
`browser-factors.mjs` with isolated users, a virtual authenticator and
synthetic messages. Check real devices as described in [phone checks](devices/README.md).
Arrange independent review before making a production confidentiality claim.
