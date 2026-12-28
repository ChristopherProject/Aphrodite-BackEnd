# Physical phone checks

This opt-in page accompanies a private HTTPS staging deployment. The Italian
checklist runs on the phones. The offline result checker runs on the operator's
computer with Node 20 or newer. These files are outside the WAR and Compose
services. No device is contacted by a build or a test run.

## Enable the page on a private staging host

Copy only `ops/devices/public/` into a temporary static directory on the
existing HTTPS ingress. Serve it on the **same origin** as the staging app
so the links to Open Garden, Settings, Chat and Groups open the correct installation.
Use the staging team's existing access controls. Keep the directory out of
public production builds.

Example Nginx location inside the staging TLS server, using the existing
certificate and access policy. Preserve the trailing slash. If the ingress
uses other security headers, keep them when adding location-specific headers.

```nginx
location ^~ /__device-check/ {
    alias /srv/aphrodite-device-check/;
    index index.html;
    autoindex off;
    access_log off;
    types { text/html html; text/css css; text/javascript mjs; }
    add_header Cache-Control "no-store" always;
    add_header Permissions-Policy "camera=(self), microphone=(self)" always;
    add_header X-Frame-Options "DENY" always;
    add_header X-Content-Type-Options "nosniff" always;
}
```

Open `/__device-check/` on each phone. A valid certificate, a top-level
browser context, and JavaScript modules are required. The page has a
`connect-src 'none'` policy. It imports local modules and never fetches app
credentials, cookies, ICE configuration or a pairing server. Ordinary requests
to the staging app follow its own operational logging and retention settings.

## Pair and run

1. Use consenting testers with disposable staging accounts. Choose one
   Android phone and one iPhone for A and B. Use a third device C for
   the group scenario. Enable Web Push and configure a reachable TURN
   service on the staging environment. Sign in through the usual app UI.
   Make A and B mutual contacts. Invite all three into a test group by
   link. Keep C outside A's private contacts for the Garden refusal check.
   Arrange a separate staging moderator and a second personal browser
   profile for each A/B tester. Never use live accounts or real messages.
2. On A, generate the eight-letter session code. Tell B and C the code in
   person. Enter the same code and select a distinct role on each device.
   For release checks, paste the full 40-character Git revision of the
   tested build into the commit field on all three devices. An empty field
   is allowed for development runs. Pairing groups exported observations. It never authenticates an account
   or sends a message. Never enter an OTP or password into the checklist.
3. Run **Fotocamera e microfono**. With explicit permission, two local
   WebRTC peers exchange camera and microphone tracks on one phone. There
   are no external ICE servers. The check needs incoming audio packets,
   decoded video frames and released capture tracks. Media and WebRTC
   descriptions are never saved. A successful loopback measures local
   media handling only. The remaining steps require operator confirmation.
4. Test microphone permission denial and recovery, then opt in to push in
   the installed app. On iPhone, use the Home Screen installation for
   notification consent. Close all app windows **and the checklist**
   when testing notification delivery. Send a message from another account,
   verify the alert opens the expected chat and repeat with a ringing call.
   Reopen the checklist in the same browser profile to mark outcomes.
   Separately test signed [native builds](../../mobile/README.md) with
   [provider delivery](../native-push.md) configured for staging. Disable
   web notifications first. Grant native notifications only after opt-in,
   check the generic alert on a locked screen, tap it and verify opt-out.
   For an incoming call, leave the app in the background without forcing
   it to quit. Test the system answer action, unlock if needed and verify
   the existing offer and microphone permission. Listen both ways and try
   locking the screen during audio. Also test decline, caller cancellation
   and expiry. A system alert alone never passes the audio check. Record
   failure if audio stops or an old call can resume. Leave untested cases
   pending. Repeat for both platforms. Re-enable web push only if needed.
5. On A and B, verify direct bidirectional speech and video. During a call,
   switch one phone at a time from Wi-Fi to mobile data and back. The
   other tester times recovery. Record whole seconds or failure if a redial
   was necessary. Test group media with all three accounts. C only needs
   the loopback, group and two Garden checks.
6. On the isolated staging deployment, use
   `APHRODITE_ICE_TRANSPORT_POLICY=relay` across **all** application
   replicas. Verify that setting with the staging operator before placing
   a fresh direct call across distinct networks. Confirm two-way media
   and mark TURN only after both checks. This is manual confirmation of
   relay-only behavior. The page never reads a remote candidate or the
   application's TURN credentials. Restore the original staging policy
   afterward. SFU media is a separate check covered in [calls.md](../calls.md).
7. All three testers use **Open Garden**. Before publishing, use a topic
   with no matching events and allow an hour before local midnight. B
   chooses **Ci sono stasera** for gaming in Bergamo. A schedules two weekly dates
   with three seats including one held for a solo guest, starting 20 minutes
   from now. Choose Bergamo. Verify a single availability alert for B with
   no booking or visible status. B reserves an ordinary seat, then C books the
   last seat as a solo guest. Verify seat counts, city, local calendar time
   and reminder. Open the Android and iPhone calendar editors and verify
   the proposed entry before saving or cancelling it.
   Use a separate two-person date for the waiting list. C takes the last
   place and B joins and leaves the list via the full event details. B
   rejoins and checks the calendar. When C leaves, confirm that B receives
   the alert and must still book the seat explicitly.
   Check in when the 15-minute window opens. C uses text without a mic,
   refuses A's contact request and books again independently. Verify
   the private contact was not established and repeat participation works.
   A and B try the icebreaker while the room is live and confirm no draft
   is sent automatically. After the meeting, check the people met list,
   open the date again and verify previous contact choices still apply.
   Check the recommendation on a future matching date. For a host with
   at least three eligible meetings in 90 days, compare the reliability
   indicator to known attendance. Avoid inventing attendance data.
8. A and B each report two disposable encrypted messages in chat and in a
   group. Leave the first unchecked. For the second, check the consent box
   and verify the preview. Ask the moderator to confirm which text is visible.
   Keep separate results for direct and group reports. Confirm closure
   with the [staging moderator](../single/GARDEN-RELEASE.md#review-and-sign-off).
   Do not include any content or screenshots in the device checklist.
9. A and B each use **Settings → History keys** to move earlier text and
   photo access to another personal browser, following the [transfer
   instructions](../chat-encryption.md#move-history-to-a-new-personal-browser).
   Verify the original session can be revoked while new messages arrive
   on the new profile. Keep the checklist in the original browser. Never
   share recovery files, codes, keys or copies of the test messages. Delete
   local test artifacts and discard the test accounts after verification.
10. Export each result with **Esporta risultati JSON**, then use
   **Cancella prova locale**. Local state expires on read 24 hours after
   the last change. Keep the three files together only for the test review.
   Remove the temporary static route and files after testing.

## Compare the three exports offline

```sh
node ops/devices/compare.mjs aphrodite-A.json aphrodite-B.json aphrodite-C.json
```

The checker outputs a count and any missing, failed or pending checks.
Exit status 0 requires a single shared code, distinct roles, Android and
iOS across A and B, all A/B checks and C's four required checks. Status 1
identifies gaps. Status 2 indicates invalid or mismatched inputs. The JSON
contains a random session label, optional build revision, role, platform, fixed outcomes,
tested media counters, optional recovery seconds and fixed confirmation flags.
Older reports leave newly added checks pending. For a release, run the
whole checklist on a single build. Use the [release worksheet](../single/GARDEN-RELEASE.md).
It contains no account names, addresses, identifiers from devices, exact
timestamps, free text or raw browser diagnostics. Reports are self-attested
and do not constitute independent telemetry.

## Local verification without a phone

```sh
node --check ops/devices/public/check.mjs
node --test ops/devices/devices.test.mjs
```

Tests exercise the report allowlist, expiry, incomplete runs, offline CLI,
manual native alert, Garden, consent and transfer confirmations, release evidence,
counter extraction, local peer cleanup, late permission cancellation and
network-free assets. They simulate WebRTC and never perform a real call,
send a push, or access a deployment.
