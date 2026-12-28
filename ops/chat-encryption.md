# Default direct and group encryption

New direct and non-channel group messages use the browser's end-to-end
encryption layer. It runs on the existing site and MongoDB. It requires a
secure browser context, the bundled TweetNaCl library and Web Crypto.
The custom session, request signing, signaling, secret chat and secret
snapshot protocols keep their current formats. No extra service runs.

## What users should expect

- Open chat, groups or the feed on each signed-in device. That registers its public
  key on its current session. A signed-in, registered device can receive
  messages while offline. Each participant needs at least one such device.
  If a participant has none, the client stops and never sends readable text.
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
  The separate secret chat backup does not back up ordinary chat keys.
- Local search scans pages to which the user has access. Drafts, the offline
  send queue and optional local history can contain readable text on the
  device. The outbox resolves keys when transmitting. Server-side archives
  contain encrypted records for new messages.
- Use this feature with trusted devices and a trusted web client. The
  service distributes both the code and the public directory. The design
  uses static device keys and provides no forward secrecy. It has not
  received independent cryptographic review.

## Scope and upgrade

Upgrade every replica together. Reload open clients and have participants
visit chat once. Old clients cannot submit clear messages to protected
conversations. No database rewrite runs. Pre-upgrade history, existing
scheduled jobs and old attachments retain their previous protection.
Channels, calls, reactions, voting positions, group titles, member IDs,
mentions, timestamps, sizes, receipt state and routing remain outside the
encrypted message body. Moderators can act on reports and metadata but the
server cannot render new encrypted text for inspection.

## Client format

- Publish `{publicKey}` to `POST /web/chat-keys`. Read the current ordered
  array of `{user,key}` from `GET /web/chat-keys/{direct|group}/{target}`.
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
