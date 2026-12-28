# Privacy controls

The standard admin console reviews individual reports. Unrestricted account
inspection, admin conversation browsing and last-seen timestamps in the admin
directory are disabled by default, including their REST and browser endpoints.
Deployments intentionally retaining the older audited inspection tools must
explicitly set `APHRODITE_ADMIN_INSPECTION=true`. The single-VPS profile leaves
this option off. The operator controls the web client and public key directory.
For [new private and group messages](chat-encryption.md), private keys stay on
the devices. Older conversations and channel content remain server-readable.

Open **Settings → Privacy**. Each row has an audience and a list of exceptions.
Choose **Everyone**, **Mutual contacts**, or **Nobody**. An exclusion overrides
the audience. An explicit grant requires both people to remain contacts. A
block on either side takes priority. Removing an account also removes its ID
from other accounts' exception lists.

| Setting | Initial choice | Effect |
| --- | --- | --- |
| Last seen | Mutual contacts | Controls visibility of the timestamp. |
| Online status | Inherits last seen until set separately | Controls the current status. An excluded viewer cannot receive a timestamp within the current online window. |
| Profile photo | Mutual contacts | Limits avatars on profiles, contact lists and requests, search, feed posts and comments, stories and call history. |
| Calls | Mutual contacts | Controls incoming direct calls. |
| Messages | Mutual contacts | Controls direct text and media. Forwards, media and secret chats retain their additional mutual-contact checks. |
| Read receipts | Mutual contacts | Keeps the private read position for unread counts. Hidden reads do not advance the receipt visible to the sender. Delivery confirmations remain separate. |
| Typing | Mutual contacts | Suppresses direct typing notifications to excluded recipients. |
| Group and channel invitations | Everyone | Controls direct additions by owners and delegated administrators. Opening and accepting a QR invitation is a voluntary join. |
| Discovery | Everyone | Controls lookup by exact username and the public API search endpoints. Shared rooms and previous conversations still show names. |

**Everyone** here means authenticated users. Existing explicit policies are
preserved. Existing accounts can continue to find each other and use the same
invitation workflow. Discovery never returns an account phone number. The
controls govern other users. They do not restrict access by the operator to
data already held on the server.

In [single-host mode](single/README.md), GridFS profile images are checked
again at download. For deployments that used publicly readable media, move
the original images into private storage and invalidate old object and CDN
URLs separately. Revocation cannot recall copies already downloaded.

## Relay-only calling

Set TURN URLs and a shared coturn secret on the host. A user can then enable
**Protect my IP address during calls**. The browser requests relay candidates
only. A direct call uses TURN on both updated clients if either participant
requires it. A site-wide relay policy takes precedence. If the relay stops
working, the call fails rather than falling back to a direct connection.
Apply changes before starting a new call. Relay traffic can increase bandwidth
costs and latency.

The relay operator still receives network connection information. The setting
does not hide addresses from the application host. Mesh group calls apply
the local participant's ICE setting. LiveKit uses its own network configuration.
Deploy matching frontend and backend versions and refresh open tabs.

## API and verification

- `GET /web/settings/privacy` returns the signed-in user's preferences, mutual
  contacts and TURN availability. Responses use `Cache-Control: no-store`.
- `PUT /web/settings/privacy` accepts the complete `preferences` object from
  that response. Each field has one audience and two disjoint contact ID lists
  (`allow` and `deny`) with at most 100 exceptions combined. Saving a new ID
  requires mutual contact. The server validates the complete set before one
  MongoDB update. The older form POST updates only its three supplied fields.
- Account export includes the saved audiences, exceptions and relay choice.
- Run `node --test src/test/js/call.test.js` to check call setup and relay
  failure. With a disposable MongoDB on the integration test host, run
  `APHRODITE_INTEGRATION=true mvn -B -Dtest=PrivacyControlsIntegrationTest test`.
  Run `node ops/browser-privacy.mjs` against the isolated two-replica test setup
  to exercise the mobile settings UI and search on the second replica.
