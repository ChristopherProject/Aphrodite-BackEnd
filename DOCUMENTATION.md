# Aphrodite — Backend & Web App

Aphrodite è una **chat application stile Telegram** con feed social stile Instagram/Twitter. Il backend è una `war` Spring Boot 3 (Java 17), MongoDB come storage, Cloudflare R2 (S3-compatible) per i media, signaling WebRTC su WebSocket, frontend reso lato server con JSP + AJAX.

---

## Stack

| Layer | Tecnologia |
|---|---|
| Runtime | Spring Boot 3.2.5 + Java 17, packaging WAR |
| Web | Spring MVC + JSP/JSTL (Tomcat embedded con jasper) |
| WebSocket | Spring WebSocket (signaling WebRTC) |
| Persistenza | MongoDB driver sync 4.11.2 (wrappato in `@Repository` custom) |
| Object storage | Cloudflare R2 via AWS SDK v2 (S3-compatible) |
| Mail | `JavaMailSender` (SMTP) per OTP |
| Auth | JWT custom AES-CBC + Base64 (preservato verbatim dalla v1) |
| i18n | `ResourceBundleMessageSource` + `CookieLocaleResolver` |
| Boilerplate | Lombok |

---

## Struttura

```
src/main/
├── java/it/adrian/code/
│   ├── AphroditeApplication.java       # @SpringBootApplication entry point
│   ├── config/                         # Config beans + properties + DB migration
│   ├── repository/                     # Mongo collection wrappers
│   ├── service/                        # Business logic
│   ├── ws/                             # WebSocket signaling + push notifier
│   ├── util/                           # IdGenerator, TimeUtil, PhoneFormatter
│   └── web/
│       ├── controller/api/             # /api/* REST endpoints (Bearer JWT)
│       ├── controller/web/             # /web/* + view controllers (cookie JWT)
│       ├── dto/                        # request DTOs (Jakarta validation)
│       ├── exception/                  # ApiException + GlobalExceptionHandler
│       └── security/                   # JWT filter + @AuthUser resolver
├── resources/
│   ├── application.yml
│   ├── logback-spring.xml
│   ├── i18n/messages_{it,en,ru}.properties
│   └── static/                         # CSS + JS + images
└── webapp/WEB-INF/jsp/                 # JSP views
```

---

## Setup & build

**Prerequisiti:**
- JDK 17
- Maven 3.9+
- MongoDB raggiungibile (default `mongodb://localhost:27017`)
- Cloudflare R2 bucket + credenziali
- SMTP per email OTP

**Build:**
```bash
mvn -DskipTests clean package
```
Output: `target/aphrodite-backend-2.0.0.war`.

**Run:**
```bash
mvn spring-boot:run
# oppure
java -jar target/aphrodite-backend-2.0.0.war
```

**Configurazione (env var override su `application.yml`):**

| Variabile | Default | Note |
|---|---|---|
| `APHRODITE_PORT` | `80` | Porta HTTP del server |
| `APHRODITE_JWT_SECRET` | `B374A26A71490437` | ⚠️ **da sostituire in prod**; cambia → invalida sessioni esistenti |
| `MONGO_URI` | `mongodb://localhost:27017` | URI di connessione MongoDB |
| `MONGO_DATABASE` | `aphrodite` | Nome database |
| `R2_ACCOUNT_ID` | — | Cloudflare R2 account id |
| `R2_ACCESS_KEY_ID` | — | R2 access key |
| `R2_SECRET_ACCESS_KEY` | — | R2 secret |
| `R2_BUCKET_NAME` | `aphrodite-media` | Nome bucket |
| `R2_PUBLIC_DOMAIN` | — | Dominio pubblico per gli URL media (opzionale) |
| `SMTP_HOST` | `ssl0.ovh.net` | Server SMTP |
| `SMTP_PORT` | `587` | Porta SMTP |
| `SMTP_EMAIL` | `support@nobusware.it` | Mittente email |
| `SMTP_PASSWORD` | — | Password SMTP |

---

## Modello dati MongoDB

Database: `aphrodite`. Collezioni:

### `userData`
```jsonc
{
  "_id": "5288764",                    // user_id univoco
  "username": "Adrian",
  "number": "+393519508016",
  "hash_password": "<sha256>",
  "biography": "...",
  "profile_pic": "https://.../pic.jpg",
  "role": "user" | "admin",
  "banned": false,
  "restrictions": ["story", "post", ...],
  "friends": ["6741019"],
  "enemies": ["1234567"],              // ex "blocked", migrato al boot
  "last_seen": 1698765432,             // unix epoch sec
  "otp_code": "<sha256>",              // solo durante reset password
  "privacy": { "last_seen": "friends", "calls": "everyone", "messages": "friends" }
}
```

### `messages`
```jsonc
{
  "_id": "9824250",
  "from": "5288764",
  "to": "6741019",
  "message": "ciao",
  "timestamp": "2026-04-30 12:34:56",
  "forwarded_from": { "user_id": "...", "username": "...", "message_id": "..." },
  "replies": [{ "reply_id": "...", "from": "...", "content": "...", "timestamp": "..." }]
}
```

### `posts`
```jsonc
{
  "_id": "1234567",
  "author_id": "5288764",
  "content": "...",
  "media_url": "https://...",
  "media_type": "image/jpg",
  "likes": ["6741019"],
  "comments": [{ "comment_id": "...", "author_id": "...", "content": "...", "created_at": 1698... }],
  "reposted_from": { "post_id": "...", "author_id": "...", "author_username": "...", "content": "...", "media_url": "...", "media_type": "..." },
  "created_at": 1698765432
}
```

### `stories`
```jsonc
{ "_id": "...", "user_id": "...", "media_url": "...", "media_type": "image/png", "caption": "...", "created_at": 1698... }
```

### `calls`
```jsonc
{ "_id": "...", "from": "...", "to": "...", "status": "pending|answered|rejected|ended", "created_at": "...", "updated_at": "..." }
```

---

## Autenticazione & ruoli

### JWT custom (verbatim dalla v1)
- Envelope: `Base64({ "accessToken": Base64(AES(session)), "signature": AES(header) })`
- `session` contiene `username`, `hash_password`, `role`, `renewal`, `expiration` (epoch sec).
- Il segreto AES è in `aphrodite.jwt.secret` (default `B374A26A71490437`).

### Trasporto
- **REST `/api/*`** → `Authorization: Bearer <token>` (mobile / integrazioni esterne).
- **Web `/web/*`** + JSP → cookie HTTP-only `aphrodite_session` (impostato da `POST /web/login`).
- WebSocket signaling → autenticato in handshake leggendo lo stesso cookie.

### Ruoli
- `user` (default)
- `admin` (gestione utenti tramite pannello `/admin`; tutto ciò che richiede `AdminService.requireAdmin`)

Il vecchio `staff` viene migrato a `admin` al boot da `EnemiesFieldMigration`.

---

## REST API `/api/*`

### Auth (pubblici)
| Method | Path | Body | Risposta |
|---|---|---|---|
| POST | `/api/login` | `{username, password}` | `{authToken}` o 401 |
| POST | `/api/register` | `{username, password, country_code, number}` | `{state: success}` o `{state: failed, error}` |
| POST | `/api/requestOTP` | `{username, email}` | `{success}` |
| POST | `/api/resetPassword` | `{username, otp_code, new_password}` | `{success}` o `{error}` |

### User & profilo
| Method | Path | Risposta |
|---|---|---|
| GET | `/api/getMe` | `{user_id, phone_number}` |
| GET | `/api/getUserById?user_id=` | `{user_id, username, biography, profile_pic}` |
| GET | `/api/getUserByName?username=` | come sopra + `phone_number` |
| GET | `/api/getUserStatus?user_id=` | `{is_online, last_seen}` |
| POST | `/api/changePassword` `{current_password, new_password}` | `{success}` o `{error}` |
| POST | `/api/updateProfileBiography` `{profile_biography}` | `{success}` |
| POST | `/api/updateProfilePhoto` (raw image body, header Content-Type) | `{profile_pic: <url>}` |

### Chat
| Method | Path | Risposta |
|---|---|---|
| POST | `/api/sendMessage?chat_id=` `{message}` | `{success}` o `{error}` |
| POST | `/api/editMessage?message_id=` `{message_content}` | `{success}` o `{error}` |
| GET | `/api/deleteMessage?message_id=` | `{success}` |
| GET | `/api/getUpdate?chat_id=` | `[message...]` |
| GET | `/api/replyMessage?message_id=&content=` | `{state, reply_id, reply_content}` |
| POST | `/api/forwardMessage?message_id=&chat_id=` | `{success, message_id}` |

### Media (binary upload, header `Content-Type` obbligatorio)
| Method | Path | Content-Type ammessi |
|---|---|---|
| POST | `/api/sendPhoto?chat_id=` | `image/jpg` `image/jpeg` `image/png` |
| POST | `/api/sendVideo?chat_id=` | `video/mp4` |
| POST | `/api/sendAudio?chat_id=` | `audio/mpeg` `audio/mp4` |

### Storie
| Method | Path | Risposta |
|---|---|---|
| POST | `/api/createStory?caption=` (raw body) | `{story_id}` |
| GET | `/api/getStories?user_id=` | `[story...]` |
| DELETE | `/api/deleteStory?story_id=` | `{success}` o `{error}` |

### Chiamate
| Method | Path | Risposta |
|---|---|---|
| POST | `/api/initiateCall?callee_id=` | `{call_id}` |
| GET | `/api/answerCall?call_id=&accept=` | `{success}` |
| GET | `/api/endCall?call_id=` | `{success}` |
| GET | `/api/getCallStatus?call_id=` | snapshot |

### Social
| Method | Path |
|---|---|
| POST | `/api/addFriend?user_id=` |
| POST | `/api/removeFriend?user_id=` |
| GET | `/api/getFriends` |
| POST | `/api/blockUser?user_id=` |
| POST | `/api/unblockUser?user_id=` |
| GET | `/api/getBlockedUsers` |

> Nota: i path JSON usano `blocked` per retrocompatibilità, ma il campo MongoDB è `enemies`.

### Feed
| Method | Path | Risposta |
|---|---|---|
| POST | `/api/feed` (multipart `content`+`media`) | `{post_id}` |
| GET | `/api/feed?cursor=&limit=` | `{items, nextCursor}` |
| GET | `/api/feed/by/{authorId}?cursor=&limit=` | come sopra |
| POST | `/api/feed/{postId}/like` | `{success}` |
| DELETE | `/api/feed/{postId}/like` | `{success}` |
| POST | `/api/feed/{postId}/comment?text=` | `{comment_id}` |
| POST | `/api/feed/{postId}/repost` | `{post_id}` |
| DELETE | `/api/feed/{postId}` | `{success}` o `{error}` |

### Gruppi e canali broadcast
Gruppi e canali sono concettualmente distinti (vedi sidebar `/groups` e `/channels`) ma condividono la stessa collection MongoDB con flag `is_channel`. In un canale solo i `writers` (selezionati dal proprietario) possono postare; in un gruppo qualsiasi `member` può postare a meno che non sia esplicitamente escluso dai writers.

| Method | Path | Risposta |
|---|---|---|
| POST | `/api/groups` `?name=&description=&is_channel=` | `{group_id}` |
| GET | `/api/groups` | `[summary...]` (tutti i miei) |
| GET | `/api/groups/{id}` | summary |
| POST | `/api/groups/{id}/members/{userId}` | `{success}` (owner only) |
| DELETE | `/api/groups/{id}/members/{userId}` | `{success}` (owner only) |
| POST | `/api/groups/{id}/writers/{userId}` | `{success}` (owner only — grant) |
| DELETE | `/api/groups/{id}/writers/{userId}` | `{success}` (owner only — revoke) |
| POST | `/api/groups/{id}/messages?message=` | `{success, message_id}` (writer only) |
| GET | `/api/groups/{id}/messages` | `[message...]` (member only) |

### Admin (richiede `role: admin`)
| Method | Path |
|---|---|
| GET | `/api/admin/users` |
| POST | `/api/admin/ban/{userId}` |
| POST | `/api/admin/unban/{userId}` |
| POST | `/api/admin/restrict/{userId}?permissions=story,post,...` |
| GET | `/api/admin/inspect/{userId}` (👻 ghost — audit log) |
| GET | `/api/admin/inspect/{userId}/conversation/{peerId}` (👻 — audit log) |

---

## Web layer `/web/*` (browser, AJAX, cookie session)

Questi endpoint **NON** sono mai chiamati dal codice JSP server-side; sono i target delle fetch AJAX che `chat.js`, `feed.js`, `call.js`, ecc. eseguono.

| Method | Path | Scopo |
|---|---|---|
| POST | `/web/login` | Form login, set cookie, ritorna `{ok, redirect}` |
| POST | `/web/register` | Registrazione + auto-login |
| POST | `/web/logout` | Clear cookie |
| GET/POST | `/web/feed/...` | Mirror di `/api/feed/*` |
| GET/POST | `/web/chat/{peerId}/{messages,send}` | Mirror chat |
| POST/DELETE | `/web/chat/message/{id}/{edit,forward}` o DELETE | Mutazioni messaggio |
| GET | `/web/user/{id}/status` | Last-seen real-time |
| GET/POST | `/web/friends`, `/web/enemies`, `/web/friends/{add,remove}/{id}`, `/web/enemies/{add,remove}/{id}` | Social |
| GET | `/web/search?q=` | Ricerca utente |
| GET | `/web/i18n/{lang}.json` | Bundle traduzioni client-side |
| GET | `/web/profile/photo` `/web/profile/biography` | Mutazioni profilo |
| POST | `/web/settings/privacy` | Aggiorna privacy |
| POST | `/web/call/initiate/{calleeId}` | Crea call (REST persistente) |
| POST | `/web/call/{callId}/answer?accept=` | Risposta |
| POST | `/web/call/{callId}/end` | Termine |
| GET | `/web/call/{callId}/status` | Snapshot |
| POST | `/web/admin/{ban,unban,restrict}/{userId}` | Admin AJAX |
| GET | `/admin/inspect/{userId}` (view) | Ghost view |
| GET | `/web/admin/inspect/{userId}/conversation/{peerId}` | Ghost JSON |

### View JSP (rese da `@Controller` standard)

| Path | View | Ruolo richiesto |
|---|---|---|
| `/` | redirect a `/chat` o `/login` | — |
| `/login`, `/register` | `login.jsp`, `register.jsp` | pubblico |
| `/chat` | `chat.jsp` | autenticato |
| `/feed` | `feed.jsp` | autenticato |
| `/profile`, `/profile/{id}` | `profile.jsp`, `profile-other.jsp` | autenticato |
| `/enemies` | `enemies.jsp` | autenticato |
| `/settings` | `settings.jsp` | autenticato |
| `/admin` | `admin.jsp` | admin |
| `/admin/inspect/{userId}` | `admin-inspect.jsp` | admin |

---

## WebSocket signaling

**Endpoint:** `ws://<host>/ws/signaling`. Autenticazione: cookie `aphrodite_session` (validato in handshake da `SignalingHandshakeInterceptor`).

### Protocollo (envelope JSON)

Client → server:
```json
{ "type": "incoming-offer" | "answer" | "ice-candidate" | "hangup",
  "to":  "<peer userId>", "callId": "...", "sdp": {...} | "candidate": {...} }
```
Il `from` viene scritto **server-side** (no spoofing del peer id).

Server → client (push):
- `incoming-offer`, `answer`, `ice-candidate`, `hangup` (forwarding peer-to-peer)
- `peer-unreachable` (destinazione offline)
- `new-message` `{from, message_id, preview}` (push da `ChatService.send`)

Il client `call.js` istanzia `RTCPeerConnection` con STUN `stun.l.google.com:19302`, gestisce `getUserMedia` e renderizza local + remote in un overlay full-screen.

---

## Privacy

Ogni utente in `/settings` può configurare 3 campi (`everyone` / `friends` / `nobody`, default `friends`):
- `last_seen` — chi vede il proprio ultimo accesso
- `calls` — chi può chiamarlo
- `messages` — chi può scrivergli

Enforcement nei service:
- `UserService.getStatus` → maschera last_seen come `"private"` se non consentito
- `CallService.initiate` → ritorna `Optional.empty()` se gate fallito
- `ChatService.send` → idem

Il **block bidirezionale** (sia A→B che B→A): se uno dei due ha bloccato l'altro, **nessuno** dei due può scrivere/chiamare/vedere storie del'altro (helper `SocialService.eitherBlocked`).

---

## Restrictions (admin)

L'admin può togliere a un utente specifici permessi (token in `userData.restrictions`):

| Token | Effetto |
|---|---|
| `story` | Non può creare storie |
| `post` | Non può creare post nel feed (incluso repost) |
| `media` | Non può inviare foto/video/audio in chat |
| `message` | Non può inviare messaggi di testo |
| `call` | Non può iniziare chiamate |

Gestiti da `RestrictionService.assertAllowed(userId, permission)` — i service relativi ne fanno il check come prima azione.

---

## Ghost mode (admin · T&S)

Per moderazione e prevenzione abusi, l'admin può:
- `GET /admin/inspect/{userId}` → vista 360° del profilo (incluse restrizioni, friends, enemies)
- Cliccare un amico → leggere le chat fra `userId` e quel peer

**Ogni accesso ghost emette una riga di audit** nei log:
```
AUDIT ghost-inspect admin=<adminUsername> target_user=<id>
AUDIT ghost-conversation admin=<adminUsername> userA=<id> userB=<id>
```

---

## Notifiche real-time (toast Telegram-style)

Quando `ChatService.send` salva un messaggio, `RealtimeNotifier.notifyNewMessage` pusha al destinatario via WebSocket un envelope `{type: "new-message", from, message_id, preview}`. Il `chat.js` lo riceve, mostra toast in alto a destra, suona un beep `AudioContext`, mostra badge non-letti sul contatto, e se `Notification.permission === "granted"` triggera anche una notifica di sistema.

---

## i18n

`MessageSource` legge `i18n/messages_{it,en,ru}.properties`. Locale risolta dal cookie `aphrodite_lang` (default `it`); switch via `?lang=it|en|ru` su qualsiasi URL grazie a `LocaleChangeInterceptor`. Endpoint `GET /web/i18n/{lang}.json` espone l'intero bundle al JS lato browser per stringhe dinamiche.

---

## Migrazioni runtime

`EnemiesFieldMigration` viene eseguita al boot (idempotente):
- `userData.blocked` → `userData.enemies`
- `userData.role: "staff"` → `role: "admin"`

---

## Note sicurezza

- ⚠️ Il segreto JWT default (`B374A26A71490437`) è committato per backward-compat. **In prod sostituire** via `APHRODITE_JWT_SECRET`.
- ⚠️ Le credenziali R2 dell'ambiente di sviluppo sono presenti nei commit storici (`config.yaml`, ora rimosso). Andrebbero **ruotate** sulla dashboard Cloudflare e **scrubbate dalla history** con `git filter-repo`.
- Le password sono SHA-256 (preservato dalla v1 per non invalidare account esistenti). In una v2.x è raccomandabile passare a bcrypt/argon2 con migrazione lazy a login.
- Cookie session è HTTP-only (no JS), `Secure=false` (default sviluppo). In prod attivare HTTPS e `setSecure(true)` su `WebAuthController.buildSessionCookie`.
- Il filter `JwtAuthenticationFilter` non invalida sessioni server-side: il logout cancella solo il cookie. La revoca server-side richiederebbe una blacklist di token o rotazione del secret.
- Tutti i pattern di restrizione/privacy/ban sono enforced **lato server**, non solo nascosti nella UI.

---

## Convenzioni di codice

- Domain Javadoc completo su tutti i metodi pubblici (stile della `Querys.java` originale: 1 riga di descrizione + `@param` + `@return`).
- Risposte JSON di compatibilità preservate: dove l'app v1 emetteva `{"state": "success"}` la v2 fa lo stesso.
- I `/api/*` JSON shape sono congelati per i client esistenti; le novità della v2 (privacy, ghost, restrictions, repost) escono come endpoint nuovi.
