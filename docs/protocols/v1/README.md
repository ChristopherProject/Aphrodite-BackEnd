# Aphrodite protocol contracts v1

This edition records the behavior of [the existing implementation](https://github.com/ChristopherProject/Aphrodite-BackEnd/commit/b12896e1e764dbede9685fb491ebcc2dc138cbec).
The revision belongs to the documentation and test data. It adds no field,
endpoint, client dependency or protocol negotiation to Aphrodite.

| Contract | Observable behavior | Boundary |
| --- | --- | --- |
| [Session and cookies](session.md) | The same opaque access envelope survives compact or legacy transport. Family state is checked during session validation. | Decoding bytes alone does not authenticate a user. Revocation takes effect on a subsequent check. |
| [HTTP signing](signing.md#http) | Given the same starting state and inputs, clients emit the same five header values and advance the HTTP index. | The signing input depends on exact path, query and body representation. |
| [Signaling](signing.md#signaling) | Frames use a separate counter. Both peers must agree on the unsigned compact JSON bytes. | Signing, permission to relay, delivery and reading are separate events. |
| [Ordinary messages](chat.md#ordinary-message-bodies) | Marked records and existing plain records produce the original text. | The service can read ordinary messages. |
| [Secret messages](chat.md#secret-message-v2) | Two clients can compare the same identity code and exchange format 2 messages. | Identity verification requires comparison. The service sees routing metadata. Clients and devices must be trusted. |
| [Files and snapshots](chat.md#attachments-and-personal-snapshots) | Original bytes and a format 2 history can be restored with the corresponding local keys. | Snapshots contain attachment references. Restoring a reference requires the file to remain available. |

**Scope.** These are functional contracts under the conditions in each chapter.
Conformance results establish compatibility for the examples tested. They do
not establish cryptographic strength or certify a deployment. MUST identifies
a requirement for matching this implementation. SHOULD identifies recommended
client behavior.

## Run the checks

From the repository root, use Java 17 with Maven, Node 22 and Go 1.18 or
later. The [Go reference client](../../../ops/protocol-client) uses only
the Go standard library. It has no network transport or account store.
It implements signing, identity comparison for ASCII IDs, and opening
attachment and snapshot samples. It takes exact compact JSON and encoded
request targets as input. The browser library handles NaCl boxes.

```sh
node --test src/test/js/protocol-v1.test.js
mvn -B -ntp -Dtest=ProtocolV1Test,SessionCookieCodecTest test
(cd ops/protocol-client && go test -v *.go)
```

For the box check, install the same pinned browser assets used in the WAR
with the existing build script, then run the test offline.

```sh
sh ops/browser-libs.sh
node --test ops/protocol-client/box.test.cjs
```

The [CI test job](../../../.github/workflows/ci.yml) runs the Java and Node
suites on pull requests and pushes to master. It runs the Go client and
the packaged box check alongside the build. The existing browser tests
exercise deployed replicas separately.

## Shared examples

All data is synthetic and public, including every byte used as a key.
Never reuse the examples as application configuration. Tests compare against
checked-in outputs without generating expectations from the code under test.

| File | Inputs and expected outputs | Independent source |
| --- | --- | --- |
| [signing.json](vectors/signing.json) | Two ordered sessions with six HTTP and five signaling steps. Each `auth` object supplies the clock and nonce and records the expected ID, index and signature. `reload` instructs the browser test to reconstruct state before that step. | Node crypto HMAC, separate from the browser, Java and Go signers |
| [cookie.json](vectors/cookie.json) | `legacy` and `compact` are equivalent encodings of one dummy envelope with no usable account. Compare the restored bytes. | Node zlib |
| [chat.json](vectors/chat.json) | `ordinary` carries a test label, plain text and stored row. `box` contains two synthetic identities, the comparison code, the message and its v2 payload. `attachment` and `backup` pair encoded inputs with the original bytes or JSON. | Node crypto for the storage row, comparison digest and GCM data. Libsodium for the box sample |

The [Java tests](../../../src/test/java/it/adrian/code/web/security/ProtocolV1Test.java)
check the existing helpers, servlet path handling and Jackson relay parser.
The [browser tests](../../../src/test/js/protocol-v1.test.js) run the shipped
scripts with in-memory storage and transport. The static timestamps are for
serialization checks only. The [box check](../../../ops/protocol-client/box.test.cjs)
compares both directions of the identity calculation, the sender's bytes
and the receiver's restored message.

## Maintaining this edition

Keep existing examples stable. When adding a compatible example, describe
its provenance, verify the expected bytes independently and update the
readers and coverage counts together. A change to wire semantics needs a
new edition with an explicit compatibility and migration note. Preserve
prior fixtures for supported readers. The contract edition, `gz1.` cookie
prefix, `box1:` identity prefix, message `v` and snapshot `format` have
separate meanings.
