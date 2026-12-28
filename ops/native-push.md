# Native notifications on one VPS

The application sends optional notifications directly to Apple and Google.
Keep the existing JVM, MongoDB, TURN and HTTPS setup. No extra listener,
host, broker or Redis deployment is needed. Browser Web Push uses its
existing VAPID settings independently. Configure the [mobile clients](../mobile/README.md)
and server for the same project and environment.

## Server configuration

Leave all provider secrets empty to disable delivery. Configure each
provider independently in the private `site.env` outside the checkout
described in the [single VPS guide](single/README.md).

| Setting | Server-side value |
| --- | --- |
| `APHRODITE_FCM_ACCOUNT_B64` | Single-line base64 of the entire service account JSON for the Firebase project |
| `APHRODITE_APNS_TEAM` | Apple developer team ID |
| `APHRODITE_APNS_KEY_ID` | Signing key ID |
| `APHRODITE_APNS_KEY_B64` | Single-line base64 of the entire Apple .p8 file including the PEM markers |
| `APHRODITE_APNS_BUNDLE` | App bundle ID, defaults to `it.adrian.aphrodite` |
| `APHRODITE_APNS_SANDBOX` | Set true for development builds, false for production |

Base64 is only an encoding. Keep this file at mode 0600 under the private
0700 directory. Protect Docker access and configuration backups. Keep both
signing credentials out of the clients, CI logs, tickets and source control.

* For [FCM HTTP v1](https://firebase.google.com/docs/cloud-messaging/send/v1-api),
  enable the API and give the dedicated provider identity permission to send
  messages in the target project. The Android app uses that project's
  client configuration. The server uses a short-lived access token with
  the Firebase messaging scope. Allow outbound HTTPS to
  `oauth2.googleapis.com` and `fcm.googleapis.com`.
* For [APNs](https://developer.apple.com/documentation/usernotifications/establishing-a-token-based-connection-to-apns),
  select an authentication key authorized for the app and its VoIP topic.
  Use the base bundle ID in configuration. The app adds `.voip` only for
  [incoming call invitations](https://developer.apple.com/documentation/pushkit/responding-to-voip-notifications-from-pushkit).
  Allow outbound HTTP/2 over TLS on port 443 to `api.sandbox.push.apple.com`
  or `api.push.apple.com`, matching the installed build. Keep development
  and production device registrations separate.

Recreate the application with the updated environment during a maintenance
window. Keep the system clock synchronized. Invalid local credentials can
prevent startup. The authenticated `GET /web/push/native` reports configured
providers, without probing remote authorization or exposing any keys.

## Delivery and lifecycle

A personal device must explicitly enable alerts. The site uses the existing
authenticated web session and same-origin POST controls. Registration
at `/web/push/native/subscribe` takes `provider` (fcm, apns or voip),
`token` and optional `lang` (it, en, ru). Removing the same registration at
`/web/push/native/unsubscribe` takes `provider` and optionally a matching
token. The server obtains the owner and session family from the current
authentication context. Sign-out, session revocation and account deletion
remove the associated registrations. Registrations have a 30-day cleanup
timer from their last update. Queued deliveries require a live session.
A late provider rejection can only remove its own registration revision.

Push providers receive a device token and an activity category. Direct
messages and pending contact requests respect mute preferences. Login
notifications exclude the newly signed-in session. Garden availability,
reminders and cancellations open the current Garden view. Notifications
contain no chat body, account ID, peer name, location or event title.

For a pending incoming call the payload also contains the call reference,
mode and ringing deadline in epoch milliseconds, all strings. Delivery is
immediate with zero provider storage time for invitations. Apple receives
VoIP pushes only for new calls. Dismissal uses ordinary background APNs
or FCM and may be delayed. Answering, rejecting or ending a call uses
the existing server transitions. The caller repeats the signed offer while
ringing, so no SDP, ICE or media goes into a push or persistent queue.

When a user selects answer or decline after the short access cookie expired,
a personal client on the sign-in screen can attempt the existing cookie
refresh once. A revoked or expired session still requires sign-in.
Answering requires the matching offer and an unlocked, visible app.

Separate bounded worker queues isolate call traffic from ordinary alerts.
Provider failures and overload may drop notifications. Check the activity
center and call history after reconnecting. Disable alerts and revoke
the corresponding session if a device is lost.

## Verification

Run the following checks with a disposable local MongoDB on port 27017.
Provider tests generate temporary keys and mock HTTP responses.

```sh
APHRODITE_INTEGRATION=true mvn -B -ntp test -Dtest='NativePush*Test'
node --test mobile/test/*.test.mjs src/test/js/call.test.js
```

Record [real phone checks](devices/README.md) with a provisioned test app,
a non-production server and consenting accounts. Include provider rejection,
token renewal, another-device answers and cold launch after 15 minutes.
Never record device tokens, credentials or message contents. A successful
mock or simulator run leaves actual delivery and background audio unverified.
