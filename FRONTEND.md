# Aphrodite web client

Spring MVC renders JSP and JSTL views. Plain JavaScript updates the page through
`fetch` and server-sent events (SSE). The client ships in the same WAR as the
backend and has no separate build step.

Follow the [setup guide](README.md), open `/chat` and sign in. Use HTTPS or
localhost for calls, voice notes, queued texts, secret chat and the service
worker. For a two-person test, use separate browser profiles so each has its
own session.

## Navigation and appearance

On desktop the sidebar sits beside the inbox and conversation. At 760 px or
less, navigation moves to the bottom. Open a conversation and use its back
arrow to return to the list.

- **New chat** opens contact requests. Accept or dismiss an invitation, or
  enter an exact username and select **Find a user**. **Add and open** sends
  a request. Depending on privacy settings, the other person may need to
  accept before you can exchange messages. The badge on the chat icon and
  the **Contact requests** shortcut show pending requests. Either opens the
  same list as `/chat#requests`.
- **Settings** controls who can see your last activity, message you or call
  you. Under **Appearance on this device**, choose light, dark or system
  theme and preview the chat wallpaper. These preferences live in
  `localStorage` and apply across tabs in the same browser profile.
- The **profile icon** opens your profile, blocked users, language and sign-out controls.
  Administrators also get links to moderation and asset management.

## Sign-in and account controls

On `/login`, use **Forgot password?** with your username and registered
recovery email, or choose SMS if available. Enter the seven-digit code and
a new password, then sign in again. Resetting the password ends existing
sessions. The sign-in page also offers QR login.

Open **Settings** to manage your account.

- **Two-step verification** requires your current password and a verification
  code to enable or disable. When enabled, password sign-in prompts for a code.
- **Active sessions** marks **This device**. Refresh the list to see other
  sessions and choose **Sign out** beside one to revoke it.
- **Your data → Export your data** asks for your password and downloads
  `aphrodite-account.json`. It includes your profile, regular direct chats,
  folders, your group messages, calls and social activity. The export lists
  attachment references and excludes file bytes, secret chats and unsent drafts.
- **Delete account** requires your current password and exact username.
  **Delete permanently** removes the account, direct conversations, sent messages
  and posts. Ownership of a group or channel passes to a remaining member
  when possible. Storage cleanup can finish later. Copies on other devices may remain.

The [account factors guide](ops/factors.md) explains passkey registration,
device sign-in and six-digit codes from an authenticator app.

## My space

The bell opens one notification center for contact requests, direct messages,
incoming calls and room mentions. Select an entry to open its destination.
**Mark all as read** applies to the displayed events. The server groups events
from the same person by kind and room and retains activity for 30 days.

**Saved** holds private notes and bookmarks. Use **Save for me** in a direct
message menu. The bookmark links to the current text, so deleting the message
or losing access also removes it from view. **Pin for both** fixes a message
above the conversation for both participants. Select it to jump back or use
the close button to unpin it. Temporary messages have neither action.

## Direct messages

The inbox search field filters contact names locally. **All**, **Unread** and
**Online** exclude archived chats. Open **Archived** and select **Unarchive**
from a conversation's menu to restore it. That menu also offers pinning,
muting and **Search messages** within the conversation.

The magnifier beside the inbox title opens **Search all chats**. It searches
regular conversations with contacts, groups and channels you belong to.
Select a match to open and highlight it. **Search earlier messages** continues
through older history, even if the current page had no matches.

Use the folder icon to open **Chat folders**, name a folder, select contacts
and save. Choose an existing folder in the same dialog to edit or delete it.
Folder tabs appear under the inbox filters. Select a tab again to return to
**All**. The account stores up to 20 folders, each with a name of up to 40
characters and up to 1,000 contacts.

### Sending and reading

- Use the message menu to quote a reply, react or forward. Forwarding opens
  a searchable contact picker. You can edit your own message in a dialog or
  delete it. Select the same reaction again to remove it.
- Enter sends text. The browser retains up to 100 direct and room text drafts
  across reloads. Secret drafts stay in memory while the page is open.
- Use the paperclip for JPEG, PNG, MP4 video, MP3, M4A, WebM or Ogg audio
  up to 49 MiB. The microphone starts and stops a recorded voice note.
  Switching conversations cancels an unfinished recording. Stickers, photos,
  videos and audio play or display inline. PDF, ZIP, TXT and CSV files up
  to 8 MiB use a download link restricted to the two participants. Documents
  cannot be renamed or forwarded from the message menu.
- **Sent**, **Delivered** and **Read** appear on outgoing messages. A visible
  inbox acknowledges delivery in batches. The client marks a conversation
  read when its latest incoming message is loaded and the visible conversation
  is scrolled near the bottom. Unread counts, receipts and conversation
  preferences persist on the server. Typing indicators expire automatically.
- Muting suppresses message alerts in the chat page and direct-message push
  notifications. Incoming calls still ring.

### Queued, scheduled and disappearing texts

When you press **Send**, the browser first saves the regular text in an
account-specific IndexedDB queue. **Queued** appears above the composer until
the server acknowledges it. Reconnecting or reopening `/chat` retries the same
request ID. Use **Retry** to try sooner. A rejected message appears as
**Unsent**. Clear the composer before selecting **Restore text** to edit it,
or delete the failed entry. The browser stops automatic retries after 30 days.

The clock opens **Send options** for the next regular text in this chat.

1. For **Schedule delivery**, choose a local date and time within the next year.
   Leave it blank for immediate delivery.
2. Under **Delete after sending**, choose a lifetime from 10 seconds to 7 days,
   or keep the message. The timer starts at delivery processing, regardless of
   when the recipient reads it.
3. Choose **Apply**, then send the text. **Scheduled** confirms the server
   has accepted it. You can close the browser or cancel the pending entry
   above the composer. If the scheduled time passes while the text is still
   offline, restore the rejected text and choose a new time.

Disappearing messages show their expiry in the bubble. Open chats remove them
when the deadline passes. Their menu omits quoting, forwarding and editing.
Expiration cannot remove copies a recipient has already saved elsewhere.

### Open Garden

Visit [/garden](ops/open-garden.md) for Explore and your calendar. Select
interests during registration to open it immediately. When the operator
enables invitations, enter the code from your host and complete the usual
verification. Admins can issue and revoke codes in **Pilot results**.

### Default message encryption

New private and group messages are encrypted locally, including uploaded files.
A group send may ask for confirmation if some people have no active
device. Those people will miss that message. Open **Settings → History keys**
on a trusted personal device to move readable history to a new one.
Open the lock label to compare the device code. See [device setup, history and limits](ops/chat-encryption.md).

### Secret chats

Use the lock in a direct conversation for end-to-end encrypted texts and attachments.
On a personal device, open the safety bar to verify the other person's QR code
or compare the full code. A changed identity blocks sending until verified.
Only one browser per account is active for secret chat. Moving that identity
requires renewed verification. Pending encrypted messages stay on their original
device and are never forwarded automatically to a changed key.

For optional personal backups, open the safety bar. Keep the generated recovery
key separate from the server. Provide it to restore a snapshot on a new browser.
Read the [device guide](ops/device-privacy.md) before upgrading older backups.
This backup covers secret chats only. It excludes the separate keys for
ordinary conversations and groups. Channels and the feed remain server-readable.

Settings includes a local screen lock with PIN or a registered passkey, shared
computer mode and automatic deletion rules. See the [linked devices guide](ops/security-controls.md)
and [privacy controls](ops/privacy.md) for user-specific exceptions and sign-in history.

## Groups and channels

Create a group at `/groups` or a channel at `/channels`. Open **Participants**
to view roles. The owner can add a member by exact username, allow or revoke
posting, and remove members. New group members can post by default. New
channel members start as readers. Members other than the owner can select
**Leave group** or **Leave channel** under **Participants** and confirm.
They need the owner to add them again to rejoin.

To leave as the owner, open **Participants** and choose **Transfer ownership
and leave**. Select another current member as the new owner, then confirm.
No one is preselected. If you are the only member, add someone first. The
new owner gains management controls as the participants list updates.

New messages and membership changes update the open conversation through SSE.
A dot marks new activity elsewhere in the list. Losing posting rights hides
the composer. Losing access clears the conversation on the next access check.
Each conversation has its own draft and paginated history. A link such as
`/groups?room=<id>&messageId=<id>` or its `/channels` equivalent opens a
window around the matching message. Use **Jump to latest messages** to resume
the live timeline.

See [room collaboration](ops/rooms.md) for uploads, voice notes, polls,
mentions, quoting, editing, pins, QR links and delegated permissions.

## Feed, stories and reporting

At `/feed`, publish text with an optional image or video, like posts, repost
and open comment threads. Scrolling loads the next page. Older comments
load on demand.

Select **Add story** above the feed to preview a JPEG, PNG or MP4 up to
49 MiB. Add an optional caption of up to 500 characters and choose **Publish**.
Stories are visible to mutual contacts for 24 hours by default. Open a
profile in the story row to see the time remaining, use the arrows to move
between stories, or delete your own story early. The author sees who opened
the story. Replying sends an end-to-end encrypted private message with a photo marker.
The message remains in the conversation after the slide expires.

Use **Report** on another person's profile, post, comment, story, regular
direct message or group/channel message. Select a reason and add up to 600
characters of optional detail. For encrypted messages the moderator sees
your report and metadata. You may explicitly attach the previewed text
of one eligible message. Leave the checkbox off to share no excerpt.
Moderators see it as a statement by the reporter. Closing a case removes
the excerpt, with a maximum visibility period of seven days.
In **Admin → Open reports**, **Inspect** displays available content.
**Dismiss** or **Mark as resolved** closes the case.

## Voice and video calls

### One-to-one calls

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

### Group video

Open a group and select **Video call** in its header. Allow the camera and
microphone. Other members join from the same button. The count shows how
many are connected. One device per person can join. Mesh rooms have six seats.
When [LiveKit](ops/calls.md) is configured the default limit is 24.
Channels do not offer group video.

Use **Microphone** and **Camera** to toggle your tracks independently.
**Play audio** retries playback if needed. **Leave** exits the call while
keeping your group membership. If the connection times out, rejoin from the
group. **Share** replaces your camera with a selected display or tab where
supported. Stop sharing to resume video. A connection to a different app
replica can restore signaling while your current media stream stays active.

## Install and receive notifications

Under **Settings → App and notifications**, use **Install Aphrodite** when
offered, or **Add to Home Screen** in a supporting browser. The installed app
opens `/chat`. The service worker caches the public reader, icon and script.
You can queue texts in an already open chat while offline. The bell's
**Offline** tab enables recent text history on this browser. Reopen the app
without a network to read those copies, or clear them on the offline page.
The browser stores up to 50 excerpts per conversation, up to 800 characters
each, across 20 recently opened conversations. They age out after seven
days on the next visit. Attachments, expiring texts and secret chats are
excluded. Changes on another device need a connection to sync.
Anyone using the browser profile can see local copies and regular drafts.
Use a personal device. Signing out clears drafts and history.

Enable push on each device where you want alerts. The browser asks for
permission only after you opt in. If the control is unavailable, check the
status shown in Settings, browser permissions and [server setup](README.md).
Disabling push or signing out attempts to remove the device subscription.

Notifications show a generic translated label. Selecting one focuses an
existing chat tab or opens `/chat?peer=<id>` for a message, `/chat#calls`
for a call or `/chat#requests` for contact requests. Push payloads include
the event type and language. Only message and call notifications carry a
peer ID. Message text stays out of push payloads.

## Source map

Views live in [the JSP directory](src/main/webapp/WEB-INF/jsp/). Scripts,
styles, the web manifest and `sw.js` live in
[static resources](src/main/resources/static/).

| Area | Entry points |
| --- | --- |
| Shared layout | `layout/head.jspf` applies `appearance.js` before first paint. `layout/sidebar.jspf` includes the SVG sprite, session helpers, translations, push and calls. |
| Styles | `telegram.css` defines shared controls. `shell.css` and `pages.css` handle layout. `chat.css` and `direct.css` load on chat, `room-video.css` on groups. Shared styles include `social.css`, `calls.css`, `community.css`, `account.css` and `appearance.css`. |
| Authentication | `register.js`, `login.js` and `qr-login.js` handle sign-up, login and recovery. `refresh.js` renews the session. `auth.js` checks session continuity and handles sign-out. `settings.js` manages verification, sessions, export and deletion. |
| Contacts | `people.js` provides account lookup and recipient selection. `contact-requests.js` updates the badge and opens the request list. |
| Direct messages | `inbox.js` renders contacts, `direct.js` handles receipts and preferences, and `chat-history.js` reconciles pages. Load `direct-outbox.js` before `chat-tools.js` and `chat.js` for retries, scheduling, folders, global search and the composer. |
| Secret chats | `secret-chat.js` uses `secret-chat-store.js`, `secret-chat-crypto.js` and `secret-chat-backup.js` for authenticated encryption, local history and explicit snapshots. |
| Social | `layout/room.jspf`, `layout/room-row.jspf` and `groups.js` serve groups and channels. `feed.js` manages the timeline and `stories.js` the story viewer. `reports.js` handles submissions and moderation. |
| Calls and push | Load `call-devices.js` and `call-history.js` before `call.js`. `room-video.js` handles group calls. `pwa.js` registers `/sw.js` and manages installation and push subscriptions. |

### Browser recovery

`call.js` opens the main EventSource on each signed-in page. Chat uses `/web/events`
and dispatches document events including `aphrodite-new-message`,
`aphrodite-chat-state` and `aphrodite-chat-typing`. Other pages use
`/web/events?callsOnly=true`. Both modes receive calls, `aphrodite-room-changed`
and `aphrodite-contact-requests`. One-to-one signaling uses signed requests
to `/web/signaling/send`. A group call opens its own event stream under
`/web/room-video/{roomId}/events` and sends a membership pulse every four seconds.

The inbox refreshes from `/web/chat/inbox` after events, reconnects and tab
activation. Replaying a notification therefore does not increment a counter
twice. Direct history uses `before` and `beforeId` cursors. The visible chat
checks revisions of the newest page and rotates through older loaded pages to
recover missed edits or deletions. Switching conversations aborts previous
reads. The visible group or channel also checks for revisions and posting
rights about every 25–27 seconds with SSE or 6–8 seconds while disconnected.
The contacts badge and room directory refresh on reconnect and tab activation.

`direct-outbox.js` writes regular outgoing texts to the `texts` store in
`aphrodite-direct-outbox`, indexed by account ID. It retries transient failures
with increasing delays of up to a minute and keeps the original `clientId`
across attempts. The server deduplicates sends by account and request ID.
Clearing local site data removes pending texts that have yet to reach the server.

### Localization and checks

Use `<spring:message>` in JSP and `window.t(key, ...args)` in JavaScript.
The browser fetches `/web/i18n/{lang}.json` and dispatches `i18n-ready` on
`document`. Update the [Italian, English and Russian bundles](src/main/resources/i18n/)
together. The service worker has its own short notification labels.

Run browser logic tests from the repository root with Node.js 20 or newer.

```sh
node --test src/test/js/*.test.js
```

The [CI workflow](.github/workflows/ci.yml) sets up Chromium and the disposable
test stack. The browser scripts run against the application and local Mailpit.

| Scripts under `ops/` | Coverage |
| --- | --- |
| `browser-direct.mjs` | Receipts, reactions, search, attachments, appearance and offline navigation |
| `browser-extras.mjs` | Folders, offline delivery, lost-response retries, global search, document downloads, scheduling and expiry |
| `browser-social.mjs` | Live contact requests, forwarding, room activity, deep links, permissions and leaving |
| `browser-account.mjs` | Password recovery, two-step verification, session revocation, export and account deletion |
| `browser-community.mjs` | Protected stories, viewers, replies, reports, three-way video and display sharing with mesh and SFU |
| `browser-factors.mjs` | Passkeys with a virtual authenticator and time-based codes |
| `browser-rooms.mjs` | QR join, permissions, mentions, attachments, polls, replies, reactions and edits |
| `browser-personal.mjs` | Activity, private notes, saved and pinned messages, offline history, draft recovery and secret chat across replicas |
| `browser-call.mjs`, `browser-voice.mjs` | Live one-to-one media and call controls |
