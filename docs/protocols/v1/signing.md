# HTTP and signaling signatures v1

The two sequences share a bootstrap and advance independently. This document
describes the enabled profile. The `WS` label is part of the existing bytes.
Aphrodite sends these frames over HTTP and receives events over SSE.

## Lifecycle

1. After [session issuance](session.md), read the signing bootstrap from the
   response or obtain a new one. REST uses `POST /api/auth/chain/bootstrap`
   or `POST /api/auth/chain/rotate`. The browser uses `POST /web/auth/chain`
   with its session and refresh cookies. Installing a fresh bootstrap replaces
   both sequences. Clients MUST discard previous counters and key material.
2. `chainKeyId` is an opaque string. `chainKey` is the padded standard Base64
   encoding of 32 bytes. `chainIndex` is an integer, initially zero.
3. Produce signatures in sequence order per lane. The browser persists both
   sequences in tab session storage after signing, before transport completes.
   Reload restores both. A reload is different from a fresh bootstrap.
4. After rotation install the new bootstrap. The browser's REST wrapper
   retries once after HTTP 401 with message `chain rotation required` if it
   can refresh. The signaling sender serializes delivery and may refresh the
   chain for a subsequent send. Signing alone never confirms delivery.

## Bytes and transitions

Define `H(k, text)` as the 32 raw bytes returned by HMAC-SHA-256 over
the UTF-8 bytes of `text`, keyed with the raw bytes `k`. All labels are
case-sensitive ASCII. Let `root` be the decoded bootstrap value.

| State | HTTP | Signaling |
| --- | --- | --- |
| Initial key | `root` | `H(root, "ws-bootstrap")` |
| Initial index | `chainIndex` | `0` |
| Message key from current key K | `H(K, "message")` | `H(K, "ws-message")` |
| Next key from the same K | `H(K, "chain")` | `H(K, "ws-chain")` |

For each step, the sender MUST emit the current index and lowercase hex of
`H(messageKey, transcript)`. It then installs the next key and increments
only the selected index. The two derived keys use the same pre-step K.
Use decimal Unix seconds, a fresh 16-byte nonce encoded as 32 lowercase hex
characters, and a 64-character lowercase hex signature. The values in
[signing.json](vectors/signing.json) are fixed inputs for offline tests only.

Join the following ordered lists with one LF byte between adjacent items.
There is no extra terminator. An empty HTTP body leaves the separator before
the empty final item in place.

| Transport | Ordered transcript fields |
| --- | --- |
| HTTP | uppercase method, path with query, timestamp, nonce, body |
| Signaling | literal `WS`, type, to, timestamp, nonce, unsigned compact JSON |

### HTTP

The web client resolves the URL against its origin and uses `pathname + search`.
Omit the scheme, authority and fragment. Preserve the query order, repeated
names and escaping. The servlet uses its servlet path plus the original
nonempty query. For interoperability the two representations MUST agree.
Use the exact UTF-8 body sent on the wire. The browser serializes object
bodies once with `JSON.stringify` and preserves strings verbatim.

| Header | Signaling field in `_auth` | Wire type |
| --- | --- | --- |
| `X-Chain-Key-Id` | `keyId` | string |
| `X-Chain-Index` | `index` | decimal string |
| `X-Chain-Timestamp` | `timestamp` | decimal string |
| `X-Chain-Nonce` | `nonce` | hex string |
| `X-Chain-Signature` | `signature` | hex string |

### Signaling

Send `POST /web/signaling/send` with the signed JSON object. Take `type`
and `to` from the unsigned object as strings. Sign the compact
`JSON.stringify` output before adding `_auth`. The receiver removes
`_auth` and serializes the remaining object with Jackson. Clients MUST
preserve object member order, escaping and number representations compatible
with both writers. The fixtures cover compact JSON, strings, nested fields,
integer values and escaped CRLF. They define no general JSON canonicalizer.

The relay authorizes the target and call or chat operation separately. A
successful response carries `ok` and `delivered`. See the existing
[relay contract](../../../BACKEND.md#webrtc-signaling-over-http-and-sse)
and [secret message format](chat.md#secret-message-v2).

## Receiver behavior and scope

With matching user and chain, the receiver checks the timestamp and signature
and advances the selected counter on a successful repository update. A bounded
gap may cache skipped message keys for later consumption. The two sequences
have distinct caches. The [default settings](../../../src/main/resources/application.yml)
allow 30 seconds of clock skew, a gap of 50 and up to 50 cached entries for
300 seconds. Rotation is due after 900 seconds or when the HTTP expected
counter reaches 500. Both lanes consult that rotation policy. Deployment
settings may differ.

The vectors check serialization, derivation and sequencing with a fixed clock.
They make no claim about clock synchronization, concurrent database writes,
end-to-end privacy, media encryption or exactly-once delivery. See the
[browser signer](../../../src/main/resources/static/js/request-auth.js),
[HTTP filter](../../../src/main/java/it/adrian/code/web/security/ChainKeySignatureFilter.java),
[relay parser](../../../src/main/java/it/adrian/code/service/SignalingSecurityService.java)
and [state transitions](../../../src/main/java/it/adrian/code/service/ChainKeyRatchetService.java).
