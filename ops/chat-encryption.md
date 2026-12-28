# Default direct and group encryption

New direct and non-channel group messages use the browser's end-to-end
encryption layer. It runs on the existing site and MongoDB. It requires a
secure browser context, the bundled TweetNaCl library and Web Crypto.
The custom session, request signing, signaling, secret chat and secret
snapshot protocols keep their current formats. No extra service runs.

## What users should expect

- Open chat, groups or the feed on each signed-in device. That registers its public
  key on its current session. A signed-in, registered device can receive
  messages while offline. Direct sends require a registered device for
  both participants. Group sends require the sender and every available
  device of all current members. If a member has no active device, the
  browser shows a count, asks before continuing, and warns that these
  members cannot read this message. The confirmation applies to the current
  recipient list in this tab. The server never accepts omitted active devices.
  If devices change during a group text send, the server can reject it with
  HTTP 409. Confirm one retry to refresh recipients and seal the draft again.
  Declining leaves the draft in place. A lost response does not trigger a retry.
- The lock label opens the device comparison code. Compare the entire code
  in person or over an independent channel. The initial directory is trusted
  on first use. Check new devices before accepting changes. The device set
  also changes on group joins and departures.
- Each message goes to the devices on the roster when submitted, including
  the author's devices. New members and new device identities do not gain
  earlier keys. A removed member retains any messages already received.
  Signing out or revoking a session excludes it from future directory reads.
  Scheduling fixes the recipients at submission. An accepted message cannot be
  re-encrypted by a background worker.
- A personal browser retains its device identity locally. Shared mode uses
  tab session storage. Losing that identity can make history unreadable.
  The server has no decryption or key recovery facility for this format.
  Use the local history key transfer below before replacing a personal device.
  The separate secret chat backup does not back up ordinary chat keys.
- Local search scans pages to which the user has access. Drafts, the offline
  send queue and optional local history can contain readable text on the
  device. The outbox resolves keys when transmitting. Server-side archives
  contain encrypted records for new messages.
- Use this feature with trusted devices and a trusted web client. The
  service distributes both the code and the public directory. The design
  uses static device keys and provides no forward secrecy. It has not
  received independent cryptographic review.

## Replace a personal chat key

On a personal browser supporting Web Locks, export the latest history before
using **Settings → History keys → Replace chat key**. Finish pending transfers
and wait for scheduled or disappearing messages you still need. Use only
updated clients and close older tabs. Confirm the new safety code with peers.

The browser generates a new device identity with the existing TweetNaCl API.
It publishes only the new public key for the current session through the
unchanged registration route. It saves readable content keys for eligible
past records in the same encrypted local archive used by import. The former
private key is retained locally during migration. After a successful scan
and local commit it removes that key from IndexedDB. A failed operation can
temporarily leave earlier history unreadable. Retry in the same browser and
account to finish the pending change. The archive size limits still apply.
Forgetting a device clears both the archive and any unfinished replacement.

This limits how long the same device identity is reused. It does not provide
per-message forward secrecy. An accessible local archive can still unlock
history. Previously exported copies and other participants' devices remain
independent. Unavailable, scheduled, disappearing and in-flight messages
may become unreadable. No automatic rotation or secret-chat key change occurs.
TLS key agreement on the VPS protects a separate transport layer.

## Move history to a new personal browser

1. On the old browser, choose **Settings → History keys → Export keys**.
   The lock dialog in a chat also links to this panel. Wait for the download
   and save the generated recovery code before closing the panel. If the
   browser blocks the automatic download, use **Download the same file again**
   while this code is visible. Starting a new export changes the code. Keep the
   file and code in separate safe locations. Anyone with both and the matching
   encrypted messages can open those messages. Repeat the export for new messages.
2. Sign in to the same account on the new personal browser. Open **History keys**,
   select the JSON file, enter its code and choose **Import keys**. Reopen
   chat or groups. Browsers with cross-tab messaging refresh the active chat
   or group page after import. Reopen older group pages if needed.
   Verify access before retiring the old device. Imports merge
   locally, so you can also import archives from other personal browsers.
3. Check the device comparison code with contacts. Revoke the old session
   and remove its local data when ready. Forgetting the device deletes imported
   keys in that browser. Downloaded archives must be managed separately.

Only the content keys of accessible messages are exported, indexed by the
existing binding digest. This includes file messages and excludes channels,
secret chats, legacy content, scheduled jobs and disappearing messages.
Export uses the same paginated history as local search. It skips records that
the current browser cannot decrypt and reports their count. A transfer has
a limit of 50,000 keys and an 8 MiB file limit. Deleted content cannot be
recreated, and current access to the conversation and files is still required.

Web Crypto seals the file with a new AES-256-GCM key. Its authenticated payload
includes the account ID and format. The code, archive and historical keys are
never uploaded during this workflow. The new browser registers its own device
identity. A transferred key only opens its original record. The local archive
in IndexedDB is wrapped with a separate non-exportable AES-GCM key. As with
all local storage, the user must trust the origin, browser and device. Shared
mode disables export, import and lookup. There is no recovery for lost codes.

## Scope and upgrade

Upgrade every replica together. Reload open clients and have participants
visit chat once. Old clients cannot submit clear messages to protected
conversations. No database rewrite runs. Pre-upgrade history, existing
scheduled jobs and old attachments retain their previous protection.
Channels, calls, reactions, voting positions, group titles, member IDs,
mentions, timestamps, sizes, receipt state and routing remain outside the
encrypted message body. The server cannot render the original encrypted
message. A reporter may separately share the visible text of one eligible
message by confirming its preview. This creates a server-readable report
excerpt, marked as an unverified statement by the reporter. The server
encrypts it at rest and stops showing it on closure or after seven days.
The report and its optional description have their own retention policy.

## Client format

- Publish `{publicKey}` to `POST /web/chat-keys`. Read the current ordered
  array of `{user,key}` from `GET /web/chat-keys/{direct|group}/{target}`.
  `X-Aphrodite-Unavailable-Members` is the group member count without
  active devices. Surface this before sending to a partial audience.
  REST clients have corresponding `/api/chat-keys` routes under the normal
  signing rules. Keys are standard Base64 of 32 public bytes. The directory
  deduplicates identical devices per user and allows up to 768 entries.
- `e2e1:` precedes compact JSON with `kind,from,to,sender,iv,ciphertext,slots`.
  Each slot has `user,key,nonce,box`. The client encrypts a UTF-8 JSON
  payload with a new AES-256-GCM key and 12-byte IV. It uses a fresh
  TweetNaCl box nonce per slot to wrap the content key and the SHA-256 digest
  of the routing, ordered recipients and encrypted body. See the exact
  [binding and decoder](../src/main/resources/static/js/chat-e2ee.js).
  The server checks routing and the full roster before accepting the record.
  It cannot verify the plaintext inside a box.
- Edits, forwards and private replies to stories require freshly encrypted
  content. The story itself keeps its existing visibility rules. Quotes, poll
  questions and choices travel inside encrypted text. Vote indices and
  mention recipient IDs remain available for counting and notifications.
  File names, types and file keys are encrypted inside messages. The web
  upload carries `message` plus a generic `file.bin` with encrypted bytes.
  REST media routes accept JSON `{message,data}` with Base64 ciphertext.
  Browser downloads use authenticated routes and local blob URLs.
- Check the browser flows in [direct](browser-direct.mjs),
  [groups](browser-rooms.mjs) and [offline delivery](browser-extras.mjs).
  For an isolated round trip, run `sh ops/browser-libs.sh` and
  `node --test ops/protocol-client/ordinary.test.cjs` from the root.
