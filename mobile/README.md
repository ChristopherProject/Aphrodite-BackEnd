# Open Garden on Android and iOS

The two pilot clients use Android Views with Kotlin and SwiftUI on iOS. The
native screens are **Esplora** and **Agenda**. Both show activity, host, timing
in the phone's local zone, area (Online, Milano or Bergamo), seat availability,
task and microphone expectations. Esplora puts open check-ins first and
prioritizes interests within today's and later invitations. A member can
book, specify that they are coming alone, release a place, opt in to an
in-app reminder and enter the room during check-in.

After an event, Agenda offers the next available date in its series or
shows an existing reservation. Booking that date sends no contact request.
The participant button opens the site's event details, including voluntary
requests for people who checked in together. **Interessi**, **Organizza**
and the optional survey open their respective forms on the same site.
The **Web** tab gives access to all the site's other screens.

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
Reminders use Aphrodite's activity center. These builds do not register with
APNs or Firebase or add background call handling. Passkeys, screen sharing,
blob downloads and background media depend on the embedded engine and device
configuration. Include real phone checks before distributing builds.

## Configure one VPS

Deploy the matching web app first. Set the build-time host to its exact
lowercase DNS name, without scheme, path or port. Both apps use HTTPS on
port 443 with a valid certificate. Login and the Garden, Chat and Groups
routes must use the same origin. The default `aphrodite.invalid` is a
placeholder and displays a configuration message instead of signing in.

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
