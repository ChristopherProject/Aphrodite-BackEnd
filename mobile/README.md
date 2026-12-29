# Open Garden on Android and iOS

The two pilot clients use Android Views with Kotlin and SwiftUI on iOS. The
native screens are **Esplora** and **Agenda**. Both show activity, host, timing
in the phone's local zone, area (Online, Milano or Bergamo), seat availability,
task and microphone expectations. Esplora puts open check-ins first and
prioritizes recent groups, topics and interests within today's and later
invitations. This uses the last 30 days of checked-in dates and respects the
suggestions setting in **Interessi**. Cards show the host's confirmed dates
in 90 days when the sample is large enough. A member can book, specify that
they are coming alone, release a place, opt in to an in-app reminder and
enter the room during check-in.

After an event, Agenda offers the next available date in its series or
shows an existing reservation. Booking that date sends no contact request.
The participant button opens the site's event details, including voluntary
requests for people who checked in together. **Interessi**, **Organizza**
and the optional survey open their respective forms on the same site.
**Persone incontrate** opens the site's shared check-ins. **Web** opens
the full Garden including filters and icebreakers.

**Gruppi e progetti**, **Il mio profilo**, **Proposta veloce** and **Chi c’è
stasera?** open the corresponding embedded web screens. The latter lets
people explicitly offer availability to eligible mutual contacts until
midnight. A checked-in participant can open **Rifacciamolo!** from the
date details. Repeat proposals and familiar organizers respect the
suggestions setting and keep the participant list in the browser.

When no date suits, use **Avviso privato per un posto** for a private alert until local
midnight. Native quick activation covers all areas and interests. Filter on
the full site for a narrower watch. Full dates appear after available ones.
Join or leave a waitlist on the card, including a choice of solo eligibility.
A date with only solo seats still accepts a watch for a regular place.
Active waitlists are also in **Agenda**. Alerts never reserve a seat.

**Aggiungi al calendario** opens the phone's calendar editor for a future
reservation. The editor receives the event title, broad area and times.
Choose a calendar and save or dismiss the editor. The clients do not read
calendar data. The saved copy does not sync cancellations or booking changes.

Authentication, chat, encrypted history and calls run inside one Android
WebView or WKWebView bound to the configured site for navigation. Each app
uses its own browser profile. Visiting the app on another phone creates a
different device identity. Existing web session handling and custom messaging
protocols remain in the page. The bundled adapter uses same-origin requests
to the existing VPS, passes a small meeting model to the views, and does not
read cookies, messaging keys or chat history. There is no native JavaScript
interface for pages to invoke. The adapter returns control to the site for
sign-in or a browser lock. Native lists are dropped on backgrounding.

The pilot controls use Italian. The embedded site keeps its language selector.
Reminders and availability alerts remain in Aphrodite's activity center.
On provisioned builds, **Avvisi** also offers optional native notifications.
Passkeys, screen sharing, blob downloads and background media depend on the
embedded engine and device configuration. Include real phone checks before
distributing builds.

## Configure one VPS

Deploy the matching web app first. Set the build-time host to its exact
lowercase DNS name, without scheme, path or port. Both apps use HTTPS on
port 443 with a valid certificate. Login and the Garden, Chat and Groups
routes must use the same origin. The default `aphrodite.invalid` is a
placeholder and displays a configuration message instead of signing in.

## Native notifications and calls

Alerts are off by default. On an unlocked personal account, choose **Avvisi**
then **Attiva** and allow notifications. Choose **Disattiva** to revoke.
The page registers a device token per provider against the active web
session. A refresh on a different account requires new consent. The client
uses the current session on a later foreground visit to bind rotated tokens.
If an offline revocation cannot reach the server, sign out or revoke that
session from another device. Shared-device mode cannot opt in.

The same VPS sends [generic activity alerts](../ops/native-push.md)
via Apple or Google. These
services receive device tokens and activity categories. A call adds an
opaque identifier, media type and expiry. The push contains no caller name,
chat excerpt, SDP, ICE candidates, session cookie or media. **Avvisi** is
independent of individual Garden watches. A Garden notification opens the
site where the latest availability and reservation rules apply.

Android uses data-only FCM and a timed notification with answer and
decline actions. On Android 12+ this uses CallStyle. An ongoing microphone
foreground service accompanies a connected WebRTC call. It starts only
after permission and a visible call, and cannot start capture itself.
iOS uses APNs for activity and call dismissal, and PushKit with CallKit
for incoming calls. The registered bundle identifier and APNs environment
must match the server.

Both clients hand off to the signed offer on the existing page. For an
answer, bring the app forward and unlock before the invitation expires.
On iPhone, follow the prompt to open Aphrodite if the phone UI remains
in front. Camera and microphone permission remain explicit. Background
delivery and WebView audio are best effort. Suspension, network loss,
battery restrictions, system permissions or a force-quit can prevent a
call, including a decline from a suspended page. The builds keep media in
WebRTC and do not implement a separate native media stack.

## Android

Use JDK 17, Android SDK 35, Gradle 8.11.1 and a current Android System WebView
on Android 8 or later. From `mobile/android` run

```sh
gradle -PaphroditeHost=garden.example.org :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Android Studio can open this directory with a local Gradle installation.
The same property can be set in the developer's Gradle user properties.
The app requests microphone or camera access only for requested captures.
It uses the system picker for file uploads.

For FCM, register the Android app with package `it.adrian.aphrodite` in the
same Firebase project as the VPS. Put its **client** `google-services.json`
in `mobile/android/app/` locally and rebuild. This file is ignored. Never put
a service-account key in the app. A build without the file retains the web
and in-app controls and shows a configuration notice for native alerts.

## iOS

Use Xcode 16 or newer on a Mac with XcodeGen. From `mobile/ios` run

```sh
xcodegen generate
xcodebuild -project Aphrodite.xcodeproj -scheme Aphrodite \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath DerivedData APHRODITE_HOST=garden.example.org \
  CODE_SIGNING_ALLOWED=NO build
```

For a physical iPhone or iPad on iOS 17 or later, open the generated project
in Xcode. Set the user-defined project build setting `APHRODITE_HOST`, select
the signing team and a unique bundle identifier, then run on the chosen device.
The build setting also provides the WebKit app-bound domain. No signing keys
or distribution profiles are included. Regeneration resets local project
changes.

For device delivery, enable Push Notifications for the selected App ID
and use a matching provisioning profile. The project includes background
audio, VoIP and remote notifications. For development keep
`APHRODITE_APS=development` and set `APHRODITE_APNS_SANDBOX=true` on the VPS.
For distribution use `APHRODITE_APS=production` and disable sandbox on the
matching backend. Keep the APNs signing key on the server.

## Distribution preparation

See the [local release guide](RELEASE.md) for offline preflight, Android
bundles, iOS archives and the public support and deletion links.

## Verification

Run `node --test mobile/test/*.test.mjs` from the repository root. Tests use
synthetic data for discovery, solo and repeat booking, attendance, time
boundaries, calendar data, reminders, private survey fields and lock
transitions. The mobile workflow builds an Android
debug package and unsigned iOS simulator app and checks that each bundles
the tested JavaScript unchanged. It does not publish binaries or contact the VPS.

On staging, use two consenting test accounts on different phones.

1. Sign in and choose interests. In **Organizza**, create two weekly dates
   starting in ten minutes with a place reserved for someone coming alone.
   Verify the second account can see the area and available place in **Esplora**.
2. Reserve the last solo place and check the host's roster after refresh.
   Release and rebook it. From **Agenda**, open the phone's calendar editor
   and check local times. Dismiss it, enable the reminder and verify its
   arrival in the web activity center. Check in on both phones and exchange
   a message.
3. Return to the event details. Send one voluntary contact request. Decline
   from the other account and confirm that the group is still available.
   After the first meeting ends, refresh **Agenda** and book its next date
   from the finished meeting. Verify that no new contact request appears.
4. Configure a short local screen lock and leave the native agenda idle.
   Confirm that the lock takes over and a tap on **Esplora** cannot reveal
   the previous list. Sign out and check the same flow again.
5. Exercise the [phone checklist](../ops/devices/README.md) in the system
   browsers too. Record native shell limitations separately, including uploads,
   backgrounding and permissions. Do not retain participant content.
6. On provisioned devices test consent denial and opt-in, a generic Garden
   alert and both audio and video calls. Test the app open, in the background,
   and after an ordinary cold launch. Confirm the lock blocks media access.
   Decline, cancel remotely, let a ring expire and answer on another device.
   Check the active phone retains audio and the other phone stops ringing.
7. With both apps signed in, switch between Wi-Fi and cellular on a real
   call. Verify the microphone indicator, mute state and control behavior
   after a lock, an interruption and hangup. Confirm the Android ongoing
   notification disappears. Disable alerts and sign in with a different
   account to check that registration does not transfer.
