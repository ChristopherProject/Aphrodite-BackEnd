# Aphrodite web client

Spring MVC renders JSP and JSTL views. Plain JavaScript updates the page through
`fetch` and server-sent events (SSE). The client ships in the same WAR as the
backend and has no separate build step.

Follow the [setup guide](README.md), open `/chat` and sign in. Use HTTPS or
localhost for calls, voice notes, secret chat and the service worker. For a
two-person test, use separate browser profiles so each has its own session.

## Navigation and appearance

On desktop the sidebar sits beside the inbox and conversation. At 760 px or
less, navigation moves to the bottom. Open a conversation and use its back
arrow to return to the list.

- **New chat** opens contact requests. Accept or dismiss an invitation, or
  enter an exact username and select **Find a user**. **Add and open** sends
  a request. Depending on privacy settings, the other person may need to
  accept before you can exchange messages.
- **Settings** controls who can see your last activity, message you or call
  you. Under **Appearance on this device**, choose light, dark or system
  theme and preview the chat wallpaper. These preferences live in
  `localStorage` and apply across tabs in the same browser profile.
- **Account** opens your profile, blocked users, language and sign-out controls.
  Administrators also get links to moderation and asset management.

## Direct messages

Search the inbox locally by contact name. **All**, **Unread** and **Online**
exclude archived chats. Open **Archived** to restore one. The conversation
menu lets you pin, mute or archive a chat and search its messages. Selecting a
search result loads any missing earlier pages and highlights the message.

- Use the message menu to quote a reply, react or forward. Forwarding opens
  a searchable contact picker. You can edit your own message in a dialog or
  delete it. Select the same reaction again to remove it.
- Enter sends text. The composer keeps drafts in memory for each contact and
  chat mode while the page stays open. A successful send clears only the
  submitted draft.
- Use the paperclip for JPEG, PNG, MP4 video, MP3, M4A, WebM or Ogg audio
  up to 49 MiB. The microphone starts and stops a recorded voice note.
  Switching conversations cancels an unfinished recording. Stickers, photos,
  videos and audio play or display inline.
- **Sent**, **Delivered** and **Read** appear on outgoing messages. A visible
  inbox acknowledges delivery in batches. The client marks a conversation
  read when its latest incoming message is loaded and the visible conversation
  is scrolled near the bottom. Unread counts, receipts and conversation
  preferences persist on the server. Typing indicators expire automatically.
- Muting suppresses message alerts in the chat page and direct-message push
  notifications. Incoming calls still ring.

The lock button switches to **Secret chat**. The browser encrypts messages
and attachments before sending. History and the pending outbox use IndexedDB.
Reopening secret mode retries pending messages. Search scans the secret
messages displayed on this device. The client keeps secret unread IDs locally
and skips direct-message read receipts and typing updates in this mode.

## Groups, channels and feed

Create a group at `/groups` or a channel at `/channels`. Open **Participants**
to view roles. The owner can add a member by exact username, allow or revoke
posting, and remove members. New group members can post by default. New
channel members start as readers.

The active conversation supports text, per-room drafts and paginated history.
While visible, it checks the newest page for revisions and posting rights
roughly every 6–8 seconds. Losing posting rights hides the composer. Losing
access clears the conversation on the next access check.

At `/feed`, publish text with an optional image or video, like posts, repost
and open comment threads. Scrolling loads the next page. Older comments
load on demand.

## Voice and video calls

Start a call from a contact, the chat header or **Calls**. Incoming calls
appear on any signed-in page. The caller repeats the offer while ringing so a
browser opened by a notification can still answer. Tabs in the same browser
profile use `BroadcastChannel` where available to dismiss duplicate rings
once you answer. Declining requires no device access.

- A voice call requests the microphone only. A video call also requests the
  camera. **Mute** stops sending your voice. **Play audio** retries playback
  if the browser blocks it.
- Use **Devices** to switch microphones or, in video calls, cameras. Audio
  output selection requires `setSinkId`. Otherwise the system output is used.
- **Share screen** uses the browser's capture picker during either call type.
  It shares the picture while keeping the microphone as the audio source.
  Stop sharing to restore the camera or return to voice only. The control
  requires `getDisplayMedia` and track replacement support.
- **Hang up** releases capture devices and closes the WebRTC connection.
  Leaving or reloading the page ends the call. Browsers may show a warning
  before navigation.
- Open **Calls** or `/chat#calls` to filter for missed calls, load older
  entries or redial by voice or video. Older records with no answer tracking
  may appear only under **All calls**.

WebRTC carries live media. The client fetches its ICE settings from
`/web/call/ice`. For calls across restrictive networks, see
[WebRTC media and TURN](BACKEND.md#webrtc-media-and-turn).

## Install and receive notifications

Under **Settings → App and notifications**, use **Install Aphrodite** when
offered, or **Add to Home Screen** in a supporting browser. The installed app
opens `/chat`. The service worker caches only the offline notice and brand
icon. If navigation fails offline, reconnect and retry.

Enable push on each device where you want alerts. The browser asks for
permission only after you opt in. If the control is unavailable, check the
status shown in Settings, browser permissions and [server setup](README.md).
Disabling push or signing out attempts to remove the device subscription.

Push payloads contain the event type, peer ID and language. Notifications
show a generic translated label. Selecting one focuses an existing chat tab
or opens `/chat?peer=<id>` for a message or `/chat#calls` for a call.

## Source map

Views live in [the JSP directory](src/main/webapp/WEB-INF/jsp/). Scripts,
styles, the web manifest and `sw.js` live in
[static resources](src/main/resources/static/).

| Area | Entry points |
| --- | --- |
| Shared layout | `layout/head.jspf` applies `appearance.js` before first paint. `layout/sidebar.jspf` includes the SVG sprite, session helpers, translations, push and calls. |
| Styles | `telegram.css` defines tokens and shared controls. `shell.css` and `pages.css` handle navigation and pages. `chat.css` and `direct.css` load on chat. `social.css`, `calls.css` and `appearance.css` complete the cascade. |
| Authentication | `register.js`, `login.js` and `qr-login.js` handle registration, password and optional second factor, and QR sign-in. `refresh.js` renews the cookie session. `auth.js` handles account actions. |
| Messaging | `people.js` provides account lookup and recipient selection. `inbox.js` renders contacts, `direct.js` handles receipts and preferences, `chat-history.js` reconciles pages and `chat.js` manages the composer and bubbles. |
| Social | `layout/room.jspf` and `groups.js` serve both groups and channels. `feed.js` owns the timeline. |
| Calls and push | Load `call-devices.js` and `call-history.js` before `call.js`. `pwa.js` registers `/sw.js` and handles install and subscription controls. |

### Browser recovery

`call.js` opens one EventSource per signed-in page. Chat uses `/web/events`
and dispatches document events including `aphrodite-new-message`,
`aphrodite-chat-state` and `aphrodite-chat-typing`. Other pages use
`/web/events?callsOnly=true`. Outbound signaling uses signed requests to
`/web/signaling/send`.

The inbox refreshes from `/web/chat/inbox` after events, reconnects and tab
activation. Replaying a notification therefore does not increment a counter
twice. Direct history uses `before` and `beforeId` cursors. The visible chat
checks revisions of the newest page and rotates through older loaded pages to
recover missed edits or deletions. Switching conversations aborts previous
reads.

### Localization and checks

Use `<spring:message>` in JSP and `window.t(key, ...args)` in JavaScript.
The browser fetches `/web/i18n/{lang}.json` and dispatches `i18n-ready` on
`document`. Update the [Italian, English and Russian bundles](src/main/resources/i18n/)
together. The service worker has its own short notification labels.

Run browser logic tests from the repository root with Node.js 20 or newer.

```sh
node --test src/test/js/*.test.js
```

The [CI workflow](.github/workflows/ci.yml) sets up Chromium and the test
stack. `ops/browser-direct.mjs` covers direct chat, appearance and offline
navigation. `ops/browser-social.mjs` covers contacts and room permissions.
`ops/browser-call.mjs` and `ops/browser-voice.mjs` exercise live media.
