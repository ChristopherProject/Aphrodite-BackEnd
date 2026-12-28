# Chat contract v1

The specification version covers the existing formats. The identity prefix is
`box1:`, the secret message version is the number `2`, and the current backup
format is the number `2`. Each field has its own lifecycle. See the
[shared chat vectors](vectors/chat.json) for synthetic examples.

Throughout this document, JSON bytes mean the UTF-8 bytes of compact
`JSON.stringify` output. Base64 uses the standard alphabet with padding.
Account IDs are strings. Browser paths below are relative to `/web/secret-chat`
unless they begin with `/web/`.

## Ordinary message bodies

The client sends readable content to the application. For fields managed by
[MessageCryptoService](../../../src/main/java/it/adrian/code/service/MessageCryptoService.java),
the server stores `enc:` followed by the same encoded value that
[CryptoService](../../../src/main/java/it/adrian/code/service/CryptoService.java)
produces for a UTF-8 string. The service concatenates the 16-byte IV and
AES-CBC ciphertext, then Base64-encodes the combined bytes. Each ASCII byte
of that Base64 string becomes
two uppercase hex digits. The service joins these pairs with a comma and a
space, encloses the list in square brackets, then applies Base64 again.

Null and empty bodies pass through unchanged. Reads preserve unmarked legacy
text, decode marked rows, and surface `[unavailable]` on a decoding failure.
The server can read this content. Clients do not send the storage prefix.

## Secret chat identity and comparison

1. The browser keeps a TweetNaCl box key pair per account, with the private
   key in IndexedDB. It publishes `{publicKey}` via `POST /keys`. The string is
   `box1:` followed by Base64 of the 32-byte public key. The browser expects
   a nonzero key. `GET /keys/me` and `GET /keys/{peerId}` return `ok`, `user_id`,
   `public_key` and `updated_at` on success.
2. Clients MUST form two arrays `[accountId, prefixedPublicKey]` and sort them by account ID
   in ascending JavaScript string order. The safety code is uppercase hex of
   SHA-256 over the JSON bytes of `["Aphrodite box1",firstPair,secondPair]`.
   The QR text is `aphrodite:box1:` plus all 64 digits without display spaces.
3. The first observation stores the code locally and shows `compare`. Sends can proceed
   before independent comparison. Manual confirmation or a matching QR sets
   `verified` after a fresh directory check. A changed code pauses sends until
   confirmation. When the published local key belongs to another device the
   state is `inactive`. Activating a replacement publishes its key and leaves
   the original private key on its device.

See [identity](../../../src/main/resources/static/js/secret-identity.js)
and [QR handling](../../../src/main/resources/static/js/secret-ui.js).

## Secret message v2

The sender creates a UUID `id` and UTC timestamp via `toISOString()`. The box
input is the JSON bytes of `{id,timestamp,from,to,plaintext}`. All five values
are strings. The sender uses `nacl.box` with a fresh 24-byte nonce, the peer
public key and the local private key. The unsigned signaling object has this
shape before the signing layer adds `_auth`.

```json
{"type":"secret-message","to":"<peer>","payload":{"id":"<uuid>","v":2,"iv":"<base64 nonce>","ciphertext":"<base64 box output>"}}
```

The browser posts to `/web/signaling/send`. The relay checks eligibility and
the sender/message ID pair, sets `from` from the session and targets a live
chat stream via SSE, optionally through Redis. A relay acknowledgment does
not confirm that the peer read the message. The browser retains pending
envelopes locally and checks the saved safety code before retrying.

The receiver MUST require `v === 2`, check the current identities,
open the box and match the inner `id`, `from` and `to` to the outer ID,
sender and local account before storing the text and timestamp locally. Upgrade
both clients together and finish pending sends first. The reader does not
translate earlier message versions.

The relay sees routing, IDs, traffic sizes and timing. The browser holds
readable history. This design assumes a trusted client and device. The
static box identities do not provide forward secrecy. See the
[privacy boundary](../../../ops/device-privacy.md),
[message client](../../../src/main/resources/static/js/secret-chat.js)
and [relay](../../../src/main/java/it/adrian/code/signaling/SignalingRelayService.java).

## Attachments and personal snapshots

Both use [Web Crypto](../../../src/main/resources/static/js/secret-chat-crypto.js)
AES-256-GCM with a fresh 12-byte IV, no additional data and the default
16-byte tag appended to ciphertext. Each file and each new personal snapshot
gets a separately generated key. Key and IV strings encode raw bytes in Base64.

**Attachments.** Upload the raw encrypted bytes as multipart field `file` to
`POST /media?peerId=…`. The service limit is 50 MiB of encrypted bytes. Send
the compact JSON string `{"kind":"media","url":"…","fileIv":"…","fileKey":"…","mime":"…","name":"…"}`
inside `plaintext`, using the returned URL. The receiver treats a string
starting with `{` that parses to an object with `kind === "media"` as a file
reference. Other strings remain text. Retrieval requires the original object.

**Snapshots.** `GET /backup` returns `{ok:false}` for no copy or `ok:true`
with `iv,ciphertext,version,updated_at,format`. Use the observed version as
`expected` or zero for creation. The browser chooses
`version = max(expected + 1, Date.now())` within the positive safe integer
range. It encrypts the JSON bytes of `{owner,version,messages}`, then sends
`{iv,ciphertext,format:2,version,expected}` via `PUT /backup`. The ciphertext
is Base64, limited to 5 × 1024 × 1024 characters. The user keeps the recovery
key separately. Replacement and `DELETE /backup?version=…` require a matching
stored version. A conflict returns HTTP 409. Deletion leaves local history intact.

Restore checks the owner and version and merges records by ID. Each record
has the five message fields plus `mine`, `peerId` and `peer` (the two sorted
IDs joined by `:`). Sent records also carry `delivered`. Snapshots include
attachment references and omit file bytes, private identity keys, trust
decisions and the outbox. Only pre-upgrade rows without a stored format
are exposed as format 1 for explicit import using `POST /legacy-recovery`.
Replacement or deletion retires that legacy key.

See [snapshot client](../../../src/main/resources/static/js/secret-chat-backup.js),
[local storage](../../../src/main/resources/static/js/secret-chat-store.js)
and [service limits](../../../src/main/java/it/adrian/code/service/SecretChatService.java).

## Existing evidence

- [Mongo integration](../../../src/test/java/it/adrian/code/integration/MongoIntegrationTest.java) checks ordinary bodies and quoted replies in storage.
- [Redis integration](../../../src/test/java/it/adrian/code/integration/RedisChatIntegrationTest.java) checks forwarding of the envelope version.
- [Browser journey](../../../ops/browser-personal.mjs) exercises cross-replica delivery, comparison, identity changes and personal snapshots.
- [Privacy lifecycle](../../../src/test/java/it/adrian/code/integration/PrivacyLifecycleIntegrationTest.java) checks legacy import and versioned updates.
