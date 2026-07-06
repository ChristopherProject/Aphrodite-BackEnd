# Aphrodite — Handoff per Cloud Agent

Documento di contesto per continuare il lavoro su Aphrodite (backend Java + frontend Flutter).

**Ultimo aggiornamento:** 2026-07-06

---

## 1. Panoramica progetto

Aphrodite è un messenger stile Telegram/WhatsApp con feed social, secret chat E2E, chiamate WebRTC, admin panel.

| Componente | Repo GitHub | Stack | Stato |
|------------|-------------|-------|-------|
| **BackEnd** | `ChristopherProject/Aphrodite-BackEnd` (privato) | Spring Boot 3.2, Java 17, MongoDB, R2, JSP | **Attivo** — `master` @ `542ee6f` |
| **FrontEnd** | `ChristopherProject/Aphrodite-FrontEnd` (privato, esiste su account utente) | Flutter 3, Provider, HTTP | **v2.1** — commit locale `2341f15`, push GitHub **bloccato** (token agent senza accesso) |
| **UI Web** | Nel WAR backend | JSP + JS (`telegram.css`) | Funzionale, minimal |

**Homepage repo backend:** https://nobus.tech/

---

## 2. Workspace Cloud Agent

```
/workspace/                          → Backend Java (git: master, origin push OK)
/workspace/Aphrodite-FrontEnd/       → Flutter v2.1 (git: main, commit locale, push FAIL)
```

**Backend** è il repo git principale. **FrontEnd** è repo git **separato** (ignorato in backend `.gitignore`).

**Path Windows utente (locale, NON accessibile dal cloud):**
```
C:\Users\ccremascoli\Documents\frontend\Aphrodite-FrontEnd-master
```

---

## 3. Cosa è stato fatto (cronologia)

### Backend (`master`)
- TLS enforcement, trusted proxy CIDRs, host allowlist, probe filter
- JWT grace rotation (`APHRODITE_JWT_SECRET_PREVIOUS`)
- Chain ratchet su `/api/*`, SSE signaling (non WebSocket)
- Secret chat E2E relay, WebRTC calls, feed, stories, gruppi
- 36 test + CI (`.github/workflows/ci.yml`)
- Docs: `THREAT_MODEL.md`, `SECRET_ROTATION.md`
- `.gitignore` esclude `Aphrodite-FrontEnd/`

### Flutter (`Aphrodite-FrontEnd/` — branch `main`)
- **v2.0 refactor:** architettura a strati, chain ratchet Dart, refresh token, no password in storage
- **v2.1 chat:** lista amici, chat 1:1, invio testo, polling 3s, presenza online
- Commit: `3b96c8b` (v2.0), `2341f15` (v2.1)
- `flutter analyze` → 0 errori

---

## 4. Flutter — struttura e convenzioni

```
lib/
├── main.dart / app.dart              # Entry + DI (Provider)
├── core/
│   ├── config/app_config.dart        # APHRODITE_API_BASE via --dart-define
│   ├── network/api_client.dart       # HTTP + chain ratchet headers
│   ├── network/chain_ratchet.dart    # Port di request-auth.js
│   └── storage/session_storage.dart  # Token + chain state (SharedPreferences)
├── models/                           # user_profile, chat_message, login_result
├── services/                         # auth, user, chat, social
├── providers/                        # auth, theme, chat
├── pages/                            # auth, home, chat, settings
└── widgets/                          # message_bubble, chat_composer, etc.
```

**Avvio:**
```bash
cd /workspace/Aphrodite-FrontEnd
flutter pub get
flutter run --dart-define=APHRODITE_API_BASE=http://10.0.2.2   # emulatore → localhost host
flutter run --dart-define=APHRODITE_API_BASE=https://dominio.example
```

**Commenti:** in italiano, come richiesto dall'utente.

---

## 5. API backend rilevanti per Flutter

| Azione | Endpoint | Note |
|--------|----------|------|
| Login | `POST /api/login` | `{state:"ok", authToken, refreshToken, chainKeyId, chainKey}` |
| 2FA | `POST /api/login/2fa` | `{challenge_id, otp_code}` |
| Refresh | `POST /api/auth/refresh` | `{refreshToken}` |
| Profilo | `GET /api/getMe`, `getUserById`, `getUserByName` | Bearer + chain headers |
| Amici | `GET /api/getFriends` | Array JSON |
| Chat | `GET /api/getUpdate?chat_id=` | Array messaggi `{_id, from, to, message, timestamp}` |
| Invio | `POST /api/sendMessage?chat_id=` | Body `{message}` |
| Presenza | `GET /api/getUserStatus?user_id=` | `{is_online, last_seen}` |
| Bio | `POST /api/updateProfileBiography` | `{profile_biography}` |
| Foto | `POST /api/updateProfilePhoto` | Body binario |
| Password | `POST /api/changePassword` | `{current_password, new_password}` |

**Tutte le `/api/*` autenticate** richiedono header chain ratchet (`X-Chain-*`) se `aphrodite.chain-ratchet.enabled=true` (default).

Riferimento JS chain ratchet backend: `src/main/resources/static/js/request-auth.js`

---

## 6. Roadmap Flutter (concordata)

| Versione | Feature | Stato |
|----------|---------|-------|
| v2.0 | Auth, profilo, chain ratchet, tema | ✅ |
| v2.1 | Chat 1:1 testo + polling | ✅ |
| v2.2 | Media in chat (foto, voce) | ⬜ |
| v2.3 | Chiamate WebRTC + SSE signaling | ⬜ |
| v2.4 | Secret chat E2E (ECDH P-256 + AES-GCM) | ⬜ |
| — | Feed, stories, gruppi, registrazione OTP, QR login | ⬜ |

Mockup generati (non nel repo): Login/Home/Settings, Chat/Secret/Call.

---

## 7. Vincoli utente (IMPORTANTE)

1. **NON alterare le logiche di business** del backend (auth, ratchet, E2E, signaling, friend gates, admin RBAC)
2. Solo additive: filtri, config, docs, test, client Flutter
3. Branch naming se lavori sul backend: `cursor/<descriptive-name>-e476`
4. Commentare tutto il codice Flutter in **italiano**
5. Utente parla italiano

---

## 8. Deploy produzione backend

```bash
SPRING_PROFILES_ACTIVE=prod
APHRODITE_JWT_SECRET=<≥32 char>
APHRODITE_COOKIE_SECURE=true
APHRODITE_REQUIRE_TLS=true
APHRODITE_ALLOWED_HOSTS=dominio.example
APHRODITE_TRUSTED_PROXY_CIDRS=127.0.0.1/32   # se nginx stesso host
```

**Regola infra:** internet parla solo col reverse proxy, non direttamente con la porta app (8080 chiusa al firewall).

---

## 9. Blockers noti

| Problema | Dettaglio |
|----------|-----------|
| Push `Aphrodite-FrontEnd` | Token Cloud Agent vede `Aphrodite-BackEnd` ma non `Aphrodite-FrontEnd` (404). Utente deve dare permessi app Cursor al repo o push manuale. |
| Path Windows | `C:\Users\ccremascoli\Documents\frontend\Aphrodite-FrontEnd-master` — non montato nel cloud; utente clona/copia manualmente |
| README backend | Menziona ancora WebSocket; signaling è **SSE** |
| Docs drift | `DELETE /api/deleteStory` non esposto |

---

## 10. Prossimi task suggeriti

1. **Flutter v2.2** — upload foto/voce (`/api/sendPhoto`, `/api/sendAudio`)
2. **Flutter v2.3** — `flutter_webrtc` + SSE client + `signSignalingEnvelope` (chain WS ratchet in `chain_ratchet.dart` — da estendere)
3. **Flutter v2.4** — port `secret-chat-crypto.js` → Dart
4. **Push FrontEnd** — dopo permessi GitHub
5. **DEPLOY.md** — guida nginx + firewall + Flutter `--dart-define`
6. **Allineare README/BACKEND.md** — SSE invece di WebSocket

---

## 11. Comandi utili

```bash
# Backend
cd /workspace && mvn test

# Flutter
export PATH="$HOME/flutter/bin:$PATH"   # SDK installato in ~/flutter nel cloud
cd /workspace/Aphrodite-FrontEnd && flutter pub get && flutter analyze

# Git backend
git checkout master && git pull origin master

# Git flutter (repo separato)
cd /workspace/Aphrodite-FrontEnd && git log -3 --oneline
git push -u origin main   # fallisce finché repo non autorizzato
```

---

## 12. File chiave backend

```
src/main/java/it/adrian/code/web/controller/api/   # REST API
src/main/java/it/adrian/code/service/ChatService.java
src/main/java/it/adrian/code/web/security/         # Filtri sicurezza
src/main/resources/static/js/request-auth.js       # Chain ratchet client web
src/main/resources/static/js/secret-chat-crypto.js # E2E client web
THREAT_MODEL.md
SECRET_ROTATION.md
```

## 13. File chiave Flutter

```
lib/core/network/api_client.dart
lib/core/network/chain_ratchet.dart
lib/services/chat_service.dart
lib/pages/chat/chat_page.dart
lib/pages/home/home_page.dart
README.md
```

---

*Fine handoff — copia questo file o linkalo al nuovo agent.*
