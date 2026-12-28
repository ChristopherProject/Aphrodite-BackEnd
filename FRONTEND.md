# Aphrodite — Frontend documentation

JSP-rendered server-side UI with vanilla JavaScript + AJAX (no framework). Telegram-style layout: dark sidebar, central panel, bubble messages, lazy-loaded feed, call overlay.

For the Spring Boot backend it talks to see [BACKEND.md](BACKEND.md).

---

## Stack

- **Server-rendered**: JSP + JSTL via Spring MVC (`spring.mvc.view.prefix=/WEB-INF/jsp/`, `suffix=.jsp`)
- **Client-side**: vanilla JS (ES2020), no build step, no framework
- **Styling**: hand-written CSS in `static/css/telegram.css` (no preprocessor)
- **Real-time**: native `EventSource` (single SSE stream from `call.js`, dispatches CustomEvents to other modules)
- **Localization**: server-side via `<spring:message>` + client-side bundle fetched at boot from `/web/i18n/{lang}.json`
- **3rd-party JS**: only `qrcode` (loaded from jsDelivr CDN by `qr-login.jsp`; scheduled to be vendored locally on 2026-05-14 by routine `trig_01Qa9pXqX45sCgYNxg7SdXE7`)

---

## Source layout

```
src/main/webapp/WEB-INF/jsp/
├── layout/
│   ├── head.jspf                       # <head>: charset, viewport, title, telegram.css
│   └── sidebar.jspf                    # nav, logout button, lang select, refresh.js
├── login.jsp                           # 2-step (password + optional 2FA)
├── register.jsp                        # 2-step OTP (email|sms channel)
├── qr-login.jsp                        # passwordless QR
├── chat.jsp                            # contacts pane + chat pane + composer
├── feed.jsp                            # lazy-loaded timeline + compose dialog
├── profile.jsp                         # own profile (bio + photo upload)
├── profile-other.jsp                   # someone else's profile (add friend / block)
├── enemies.jsp                         # blocked-users list
├── settings.jsp                        # privacy + 2FA
├── groups.jsp                          # 👥 groups list
├── channels.jsp                        # 📢 channels list
├── admin.jsp                           # admin panel (user table, ban/unban, ghost link)
├── admin-inspect.jsp                   # ghost-mode 360° + conversation reader
└── admin-assets.jsp                    # sticker upload + system icon overrides

src/main/resources/static/
├── css/telegram.css                    # full theme + components
├── images/default-avatar.svg
└── js/
    ├── i18n.js                         # bundle fetcher + window.t()
    ├── auth.js                         # legacy logout-button shim (sidebar)
    ├── refresh.js                      # 14-min refresh-token rotator
    ├── login.js                        # password + 2FA flow
    ├── register.js                     # OTP-gated 2-step signup
    ├── qr-login.js                     # QR passwordless polling
    ├── chat.js                         # composer, edits, forwards, voice, stickers and notifications
    ├── chat-history.js                 # direct chat paging and incremental updates
    ├── call.js                         # WebRTC client + SSE/HTTP signaling + new-message dispatcher
    ├── feed.js                         # IntersectionObserver lazy load, like, comment, repost
    ├── profile.js                      # bio + photo upload, friend / enemy buttons
    ├── settings.js                     # privacy + 2FA forms
    ├── groups.js                       # group/channel list + create dialog
    ├── admin.js                        # ban/unban
    ├── admin-inspect.js                # ghost mode load conversation, restrict form
    └── admin-assets.js                 # sticker + icon upload/delete
```

---

## Layout & theme

**Two-column app shell** (`body.app`): fixed-width dark `.sidebar` (`#17212b`) on the left, flex-1 `.layout-main` on the right. Inside `layout-main`:

- Chat → `chat-list` + `chat-pane` (3-column-feel)
- Feed → single `feed-pane` with centered `.feed`
- Profile / Settings / Admin → centered `.profile-card` inside `profile-pane`

**Bubbles** (`.bubble.me` / `.bubble.other`): rounded `border-radius: 14px`, mine right-aligned `#2b5278` white text, theirs left-aligned white background. Hover reveals action buttons (`.bubble:hover .actions { display: flex }`).

**Color tokens** in `:root`:
```
--sidebar-bg: #17212b;       --sidebar-fg: #e1e4e8;
--bubble-me: #2b5278;        --bubble-other: #ffffff;
--accent: #5288c1;           --danger: #e74c3c;
--muted: #708499;            --border: rgba(0,0,0,0.06);
```

---

## Authentication flow (browser side)

The session lives on **two HTTP-only cookies** set by the backend; the JS never sees the token directly:

| Cookie | Lifetime | Use |
|---|---|---|
| `aphrodite_session` | 15 min | Compact browser transport for the access token |
| `aphrodite_refresh` | 7 days | HTTP-only refresh cookie with path `/` |

The server encodes the existing envelope as a bounded `gz1.` cookie to keep
browser headers small. Older cookies remain readable. REST bearer tokens
and server-side validation are unchanged. During a rolling upgrade, route
browser requests to replicas that understand this format. Older releases
cannot read newly issued cookies.

### `refresh.js` (loaded by `sidebar.jspf`)
Runs `setInterval(rotate, 14*60*1000)`. Calls `POST /web/auth/refresh`; on `ok:false` redirects to `/login`. Backend rotates both cookies in the same response.

### Login (`login.js`)
Password-only:
1. `POST /web/login` → on `{ok:true, redirect}` → `window.location.href = redirect`

With 2FA on:
1. `POST /web/login` → `{ok:true, two_factor:true, challenge_id}`
2. UI swaps to OTP form
3. `POST /web/login/2fa` `{challenge_id, otp_code}` → tokens via cookies + redirect

### QR passwordless (`qr-login.js`)
1. `POST /web/auth/qr/start` → `{challenge_id, payload, ttl_seconds}`
2. Render `payload` as QR via `qrcode.min.js` (CDN today, vendored locally on 2026-05-14)
3. `setInterval(poll, 2000)` → `GET /web/auth/qr/status?challenge_id=`
4. On `status:"approved"` the backend installs cookies and returns `{redirect:"/chat"}`; the JS does `window.location.href` for a **full reload** so sidebar/icons/privacy reflect the freshly authenticated user

### Registration (`register.js`)
1. `POST /web/register/start` `{username, password, country_code, number, email?, channel}` → `{ok, challenge_id}`
2. UI swaps to OTP form (channel chosen by the user — email or SMS)
3. `POST /web/register/confirm` `{challenge_id, otp_code}` → tokens via cookies + redirect to `/chat`

---

## Chat (`chat.js`)

Each peer and chat mode has a separate in-memory draft. The composer clears
only after confirmed success and only when its text still matches the submitted draft.

### Direct chat history

Opening a chat loads the latest 50 messages via `GET /web/chat/{peerId}/history`.
The older messages button requests the preceding page using `before` and
`beforeId`, keeping the previous first bubble anchored. SSE notifications
trigger a single-message read. Unchanged bubbles keep their DOM nodes and
readers scrolled up stay in place. Switching conversations aborts old reads.

For an active, visible direct chat the client requests the newest revision page
every 10–12 seconds while SSE is available, or every 15 seconds while disconnected.
The timer starts after the previous check completes. It also checks one older
loaded page per cycle in rotation. Only a mismatch triggers a full page read.
Older edits can therefore take more than one cycle to appear. The check stops
in a hidden tab or when switching conversations. The client refreshes on
reconnection and on returning to the tab, reading at most the loaded page count
plus one. Older messages remain accessible through the existing button.

SSE reconnects start with a randomized 1–2 second delay. The maximum wait doubles
up to 20 seconds and resets on success. During WebRTC setup, locally gathered
ICE candidates wait for the local description to be relayed before being sent
in order. Secret chat history continues to come from IndexedDB.

### Message rendering (`renderBody(raw)`)
Routing logic for the message body:

1. **URL to media uploaded by us** (regex matches our R2 URLs by extension):
   - `.webm` / `.ogg` → `<audio class="inline-voice" controls>` (voice-note bubble)
   - `.mp3` / `.m4a` → **Telegram-style music card** (see below)
   - `.mp4` → `<video class="inline-video" controls>`
   - `.jpg` / `.jpeg` / `.png` / `.gif` → `<img class="inline-photo">`
2. **Plain text** → `escapeHtml` + replace `:shortcode:` with `<img class="inline-sticker" src="{R2 url}">` from the local sticker catalog

### Sticker picker
Bootstrap fetches `GET /web/stickers` once and caches the catalog. Composer has a 😀 button that toggles `.sticker-picker.open` (4-column grid). Clicking a sticker appends `:shortcode:` to the input (the receiver's renderer turns it back into an inline image).

### Voice notes (`MediaRecorder`)
🎤 button toggles recording:
1. `getUserMedia({audio:true})`
2. `new MediaRecorder(stream, { mimeType: 'audio/webm;codecs=opus' })` (fallback `audio/mp4`)
3. On stop → blob assembled, posted to `POST /web/chat/{peerId}/voice` as multipart `audio`
4. The sender and recipient receive an update for the voice bubble via SSE.

### Music cards (Telegram-style)
For uploaded `.mp3` / `.m4a` files (e.g. via `/api/sendAudio`) `renderMusicCard(url)` produces:
```html
<div class="music-card" data-music-src="...">
  <button class="music-play" type="button">▶</button>
  <div class="music-meta">
    <div class="music-title">{filename}</div>
    <div class="music-duration">--:--</div>
  </div>
  <audio preload="metadata" src="..."></audio>
</div>
```
Delegated handlers on `#messages` wire:
- Click on `.music-play` → toggles `audio.play()`/`pause()`, pauses other cards' audio first (single-track-at-a-time)
- `loadedmetadata` → fills `.music-duration` with `m:ss`
- `ended` → resets the play button glyph

### Telegram-style new-message toast
`call.js` opens `/web/events` and dispatches `aphrodite-new-message` CustomEvents. `chat.js` subscribes:
- For the active peer, fetch only the indicated message and update its bubble.
- Otherwise → bumps unread badge on the contact, slides in a `.toast` (top-right, 5s), beeps via `AudioContext`, and triggers a native `Notification` if the user granted permission

### Other actions
- **Edit** (own messages) → `prompt()` → `POST /web/chat/message/{id}/edit`
- **Delete** (own messages) → `DELETE /web/chat/message/{id}`
- **Forward** (any message) → `prompt()` for target user_id → `POST /web/chat/message/{id}/forward`

### Last-seen / online indicators
`startPresence()` makes one `GET /web/user/statuses` request for the entire
sidebar. The active chat header reads from the same snapshot. The next
refresh starts 30 seconds after completion. Hiding the tab aborts the current
request and pauses the timer. Returning to the tab triggers a fresh snapshot.
The translated labels distinguish a private last-seen time from an unknown one.

---

## WebRTC calls (`call.js`)

Both users keep `/chat` open on HTTPS or localhost. Each contact has a phone
button (`data-call-mode="audio"`) and a camera button (`data-call-mode="video"`).
The phone requests the microphone with `video: false`. Live audio travels
as a WebRTC track, separate from the voice-note upload flow.

1. The caller grants device access. The client fetches the
   [ICE configuration](BACKEND.md#webrtc-media-and-turn), then posts to
   `/web/call/initiate/{calleeId}` for a call ID and ringing timeout.
2. The caller adds local tracks to an `RTCPeerConnection`, sets the local
   description and sends the signed offer via `POST /web/signaling/send`.
3. The recipient sees the media type from the offer. **Decline** needs no
   device access. **Answer** requests access, fetches ICE settings and
   accepts via `POST /web/call/{callId}/answer?accept=true`. The client
   sets the remote offer and sends an SDP answer. Each side queues incoming
   ICE candidates until it has applied the remote description.
4. The overlay plays remote audio through `#remoteAudio` for voice calls or
   `#remoteVideo` for video calls. **Play audio** retries blocked playback.
   **Mute** disables the outbound audio track while leaving the other side audible.
5. **Hang up** stops local tracks, closes the peer connection and requests
   termination. A remote `hangup` closes the overlay only for the matching
   peer and call ID.

---

## Feed (`feed.js`)

Cursor-based infinite scroll:

1. `IntersectionObserver` on `#feedSentinel` (the loading marker at the bottom)
2. Fetch `GET /web/feed/page` and use `?cursor=<nextCursor>&cursorId=<nextCursorId>` for subsequent pages
3. Items are appended via `renderCard(post)`. `nextCursor === null` ends the feed (sentinel text → `ui.feed.end`)

### Card rendering
- Header: avatar + author username + `created_at` formatted via `Date.toLocaleString()`
- Body: text, then media (inline `<img>` or `<video controls>`)
- Repost banner (when `post.reposted_from`): `🔁 <author> ${ui.label.reposted}` + the original embedded
- Like counters change on confirmation. The comment button opens an inline thread with an older-comments button and a reply form. Failed submissions retain the draft.

### Compose
`<dialog id="composeDialog">` with textarea + file picker (image/video). Submit → `POST /web/feed/post` (multipart) → on success the feed is **wiped and reloaded from the top**.

---

## Custom system icons (`SystemIconsAdvice`)

Backend exposes `${icons}` to every JSP via `@ControllerAdvice`. Sidebar uses `<c:choose>`:
```jsp
<c:when test="${not empty icons['chat']}"><img src="${icons['chat']}" class="nav-icon"></c:when>
<c:otherwise>💬</c:otherwise>
```
Default-emoji fallback when no admin override is in place. Same pattern for `feed`, `groups`, `channels`, `profile`, `blocked`, `settings`, `admin`, etc.

Admin uploads via `/admin/assets` (`admin-assets.jsp` + `admin-assets.js`) — table of known keys with per-row file-input + `↑` button.

---

## i18n (`i18n.js`)

On boot reads cookie `aphrodite_lang` (default `it`) and fetches `/web/i18n/{lang}.json` (full bundle). Exposes:

```js
window.t(key, ...args)              // 'ui.action.send' → "Invia"; placeholders {0}/{1}/...
window.formatLastSeen(status)       // {is_online, last_seen} → "Online ora" / "Ultimo accesso 5 min fa"
```

After load, dispatches `i18n-ready` on `document` for late subscribers.

Server-side: every JSP uses `<spring:message code="..."/>`. Switch language via `?lang=en|it|ru` (handled by `LocaleChangeInterceptor`, sets cookie).

Bundles in `src/main/resources/i18n/messages_{it,en,ru}.properties` cover: menu, actions, labels, time formatting, privacy values, restriction tokens, admin labels, channel labels, 2FA / QR / register copy, voice & toast notifications.

---

## AJAX conventions

- Every browser → backend call goes through `fetch()`, never form-action navigation (login / register / logout included)
- POST bodies: `URLSearchParams` for forms, `FormData` for multipart (file uploads)
- Most web actions return JSON `{ok: true|false, error?, redirect?, ...}`.
  `GET /web/call/ice` returns the browser's RTC configuration directly.
- The frontend **never** calls `/api/*` directly — those exist for mobile/programmatic clients

---

## Stylesheet anatomy (`telegram.css`)

Rough sections, top-to-bottom:
1. CSS variables (color tokens)
2. Reset + body
3. Sidebar + nav-link + lang select
4. Layout main + chat-list + contact rows + avatars
5. Chat pane + bubbles + composer
6. Buttons (`.primary`, `.danger`, `.link`)
7. Feed + post-card + sentinel
8. Profile pane + auth pages + dialogs
9. Admin table + chips
10. Call overlay + video grid
11. Toast stack + unread badge + repost banner
12. Sidebar custom icons + sticker picker + sticker tile
13. Music card + voice/photo/video inline + recording animation

---

## Browser compatibility

Designed for evergreen browsers (Chrome 100+, Firefox 100+, Safari 15.4+, Edge). Hard requirements:
- `fetch`, `Promise`, async/await
- `IntersectionObserver` (feed lazy load)
- `MediaRecorder` (voice notes — Safari 14.1+ for `audio/mp4`, all others `audio/webm`)
- `RTCPeerConnection` + `getUserMedia` (calls)
- `EventSource` and `fetch` (signaling + push)
- `<dialog>` element (compose modals — Safari 15.4+)
- `Notification` API (toast push, optional — graceful skip if denied)
- `AudioContext` (toast beep, optional)

No polyfills are shipped. IE / very old mobile = unsupported by design.

---

## Adding a new browser-facing feature (recipe)

1. **Backend service** + repository if persistence is needed (see [BACKEND.md](BACKEND.md))
2. **Web controller** under `web/controller/web/` returning JSON `{ok, ...}` from a `@PostMapping("/web/<area>/<action>")` (mark with `@ResponseBody`)
3. **Reuse the JWT cookie filter** — the controller can take `@AuthUser AuthenticatedUser caller` directly
4. **JSP** if the feature needs its own page; otherwise add to an existing one
5. **JS module** in `static/js/<feature>.js`, hooked up via `<script src="/js/<feature>.js">` at the bottom of the JSP
6. **i18n keys** in all three properties files (`messages_{it,en,ru}.properties`)
7. **CSS** at the bottom of `telegram.css` in a new commented section
8. **Never bypass the AJAX convention** — no `<form action method="post">` that navigates; always `fetch` + JSON

---

## Known follow-ups

- `auth.js` is mostly legacy after the auth-v2 migration (only the sidebar's `data-logout` button still uses it). Scheduled cleanup in routine `trig_01Qa9pXqX45sCgYNxg7SdXE7` on **2026-05-14** — will inline the logout fetch into `refresh.js` and delete `auth.js`
- `qrcode.min.js` from jsDelivr → vendor locally to `static/js/vendor/qrcode.min.js` in the same routine (security: no third-party CDN at runtime, deterministic builds)
- Read receipts and typing indicators could use the existing SSE stream
