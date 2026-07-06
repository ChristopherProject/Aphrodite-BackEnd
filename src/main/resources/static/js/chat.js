// chat.js — Telegram-style chat with polling, send, edit, delete, forward.
(function () {
    const chatList = document.getElementById('chatList');
    const chatHeader = document.getElementById('chatHeader');
    const messages = document.getElementById('messages');
    const composer = document.getElementById('composer');
    const messageInput = document.getElementById('messageInput');
    const sendBtn = document.getElementById('sendBtn');

    let activePeerId = null;
    let activePeerName = null;
    let pollTimer = null;
    let secretMode = false;
    let secretPrivateKey = null;

    SecretChat.init(window.APHRODITE.meId).then(({ privateKey }) => { secretPrivateKey = privateKey; }).catch(console.error);

    const secretFileInput = document.createElement('input');
    secretFileInput.type = 'file';
    secretFileInput.hidden = true;
    secretFileInput.accept = 'image/*,audio/*,video/mp4';
    document.body.appendChild(secretFileInput);
    secretFileInput.addEventListener('change', async () => {
        const file = secretFileInput.files && secretFileInput.files[0];
        secretFileInput.value = '';
        if (!file || !secretMode || !activePeerId || !secretPrivateKey) return;
        try {
            await SecretChat.sendSecretMedia(window.APHRODITE.meId, activePeerId, file, secretPrivateKey);
            loadMessages();
        } catch (e) {
            console.error('Secret media failed', e);
        }
    });

    chatList.addEventListener('click', e => {
        const li = e.target.closest('.contact');
        if (!li) return;
        document.querySelectorAll('.contact.active').forEach(n => n.classList.remove('active'));
        li.classList.add('active');
        activePeerId = li.dataset.userId;
        activePeerName = li.dataset.username;
        secretMode = false;
        updateChatHeader();
        composer.hidden = false;
        loadMessages();
        refreshActiveStatus();
        if (pollTimer) clearInterval(pollTimer);
        pollTimer = setInterval(loadMessages, secretMode ? 5000 : 3000);
    });

    function updateChatHeader() {
        if (!activePeerId) return;
        const lock = secretMode ? ' 🔒' : '';
        chatHeader.innerHTML = `
            <span>${escapeHtml(activePeerName)}${lock}</span>
            <span class="contact-status" id="activeStatus"></span>
            <button type="button" id="secretToggle" class="link">${secretMode ? '🔒 Segreta' : '🔓 Normale'}</button>`;
        document.getElementById('secretToggle').addEventListener('click', toggleSecretMode);
        updateComposerForSecretMode();
    }

    function updateComposerForSecretMode() {
        let attach = document.getElementById('secretAttachBtn');
        if (secretMode) {
            if (!attach) {
                attach = document.createElement('button');
                attach.id = 'secretAttachBtn';
                attach.type = 'button';
                attach.className = 'link';
                attach.textContent = '📎';
                attach.title = 'Allegato';
                composer.insertBefore(attach, messageInput);
                attach.addEventListener('click', () => secretFileInput.click());
            }
            attach.hidden = false;
            if (stickerBtn) stickerBtn.hidden = true;
        } else {
            if (attach) attach.hidden = true;
            if (stickerBtn) stickerBtn.hidden = false;
        }
    }

    async function toggleSecretMode() {
        if (!activePeerId || !secretPrivateKey) return;
        secretMode = !secretMode;
        updateChatHeader();
        refreshActiveStatus();
        if (pollTimer) clearInterval(pollTimer);
        pollTimer = setInterval(loadMessages, secretMode ? 5000 : 3000);
        if (secretMode) {
            await SecretChat.flushOutbox(window.APHRODITE.meId, activePeerId, secretPrivateKey);
        }
        loadMessages();
    }

    sendBtn.addEventListener('click', sendMessage);
    messageInput.addEventListener('keydown', e => { if (e.key === 'Enter') sendMessage(); });

    async function loadMessages() {
        if (!activePeerId) return;
        if (secretMode && secretPrivateKey) {
            const data = await SecretChat.loadConversation(window.APHRODITE.meId, activePeerId);
            renderSecretMessages(data);
            return;
        }
        const res = await fetch(`/web/chat/${activePeerId}/messages`);
        if (!res.ok) return;
        const data = await res.json();
        renderMessages(data);
    }

    async function renderSecretMessages(list) {
        const meId = window.APHRODITE.meId;
        messages.innerHTML = list.map(m => {
            const mine = m.mine === true || String(m.from) === String(meId);
            const pending = mine && m.delivered === false ? ' <em>(pending)</em>' : '';
            const parsed = SecretChat.parsePayload(m.plaintext || '');
            const body = parsed.kind === 'media'
                ? `<div class="secret-media" data-msg-id="${escapeHtml(m.id)}">🔒 media…</div>`
                : escapeHtml(parsed.text || '');
            return `<div class="bubble secret ${mine ? 'me' : 'other'}">${body}${pending}<div class="meta">${escapeHtml(m.timestamp || '')} 🔒</div></div>`;
        }).join('');
        messages.scrollTop = messages.scrollHeight;

        for (const m of list) {
            const parsed = SecretChat.parsePayload(m.plaintext || '');
            if (parsed.kind !== 'media') continue;
            const slot = messages.querySelector(`.secret-media[data-msg-id="${cssEscape(m.id)}"]`);
            if (!slot) continue;
            try {
                const url = await SecretChat.decryptMediaBlob(parsed);
                const safe = safeUrl(url);
                if (!safe) {
                    slot.textContent = '🔒 media unavailable';
                    continue;
                }
                if (parsed.mime && parsed.mime.startsWith('image/')) {
                    slot.innerHTML = `<img class="inline-photo" src="${safe}" alt="">`;
                } else if (parsed.mime && parsed.mime.startsWith('audio/')) {
                    slot.innerHTML = `<audio class="inline-voice" controls preload="metadata" src="${safe}"></audio>`;
                } else if (parsed.mime && parsed.mime.startsWith('video/')) {
                    slot.innerHTML = `<video class="inline-video" controls preload="metadata" src="${safe}"></video>`;
                } else {
                    slot.innerHTML = `<a href="${safe}" download="${escapeHtml(parsed.name || 'file')}">🔒 ${escapeHtml(parsed.name || 'file')}</a>`;
                }
            } catch (e) {
                slot.textContent = '🔒 media unavailable';
            }
        }
    }

    function renderMessages(list) {
        const meId = window.APHRODITE.meId;
        messages.innerHTML = list.map(m => {
            const fromValue = (m.from && m.from.$oid) || m.from;
            const mine = String(fromValue) === String(meId);
            const fwd = m.forwarded_from
                ? `<div class="forwarded">${window.t('ui.label.forwarded_from')} ${escapeHtml(m.forwarded_from.username || m.forwarded_from.user_id)}</div>`
                : '';
            const actions = mine ? `
                <div class="actions">
                    <button data-action="edit" data-id="${m._id}">${window.t('ui.action.edit')}</button>
                    <button data-action="delete" data-id="${m._id}">${window.t('ui.action.delete')}</button>
                    <button data-action="forward" data-id="${m._id}">${window.t('ui.action.forward')}</button>
                </div>` : `
                <div class="actions">
                    <button data-action="forward" data-id="${m._id}">${window.t('ui.action.forward')}</button>
                </div>`;
            return `<div class="bubble ${mine ? 'me' : 'other'}">${fwd}${renderBody(m.message || '')}<div class="meta">${escapeHtml(m.timestamp || '')}</div>${actions}</div>`;
        }).join('');
        messages.scrollTop = messages.scrollHeight;
    }

    messages.addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn) return;
        const id = btn.dataset.id;
        if (btn.dataset.action === 'delete') {
            await fetch(`/web/chat/message/${id}`, { method: 'DELETE' });
            loadMessages();
        } else if (btn.dataset.action === 'edit') {
            const next = prompt(window.t('ui.action.edit'));
            if (next) {
                const fd = new URLSearchParams({ content: next });
                await fetch(`/web/chat/message/${id}/edit`, { method: 'POST', body: fd });
                loadMessages();
            }
        } else if (btn.dataset.action === 'forward') {
            const target = prompt(window.t('ui.action.forward') + ' → user_id');
            if (target) {
                const fd = new URLSearchParams({ to: target });
                await fetch(`/web/chat/message/${id}/forward`, { method: 'POST', body: fd });
            }
        }
    });

    async function sendMessage() {
        const text = messageInput.value.trim();
        if (!text || !activePeerId) return;
        if (secretMode && secretPrivateKey) {
            try {
                await SecretChat.sendSecretMessage(window.APHRODITE.meId, activePeerId, text, secretPrivateKey);
                messageInput.value = '';
                loadMessages();
            } catch (e) {
            console.error('Secret send failed', e);
        }
            return;
        }
        const fd = new URLSearchParams({ message: text });
        const res = await fetch(`/web/chat/${activePeerId}/send`, { method: 'POST', body: fd });
        if (res.ok) {
            messageInput.value = '';
            loadMessages();
        }
    }

    async function refreshAllStatuses() {
        document.querySelectorAll('.contact-status[data-status-for]').forEach(async el => {
            const uid = el.dataset.statusFor;
            try {
                const r = await fetch(`/web/user/${uid}/status`);
                if (!r.ok) return;
                const s = await r.json();
                el.textContent = window.formatLastSeen(s);
                el.classList.toggle('online', s.is_online === true || s.is_online === 'true');
            } catch (e) {}
        });
    }

    async function refreshActiveStatus() {
        if (!activePeerId) return;
        const el = document.getElementById('activeStatus');
        if (!el) return;
        try {
            const r = await fetch(`/web/user/${activePeerId}/status`);
            if (!r.ok) return;
            const s = await r.json();
            el.textContent = window.formatLastSeen(s);
        } catch (e) {}
    }

    function escapeHtml(s) {
        return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    }

    function safeUrl(raw) {
        return (window.APHRODITE_SAFE_URL && window.APHRODITE_SAFE_URL.safeMediaUrl(raw)) || null;
    }

    // ---- Stickers / custom emoji ----

    let stickerCatalog = [];
    fetch('/web/stickers').then(r => r.json()).then(list => {
        stickerCatalog = Array.isArray(list) ? list : [];
        const picker = document.getElementById('stickerPicker');
        if (picker) {
            picker.innerHTML = stickerCatalog.map(s => {
                const src = safeUrl(s.image_url);
                if (!src) return '';
                return `<img src="${src}" alt="${escapeHtml(s.shortcode)}" data-shortcode="${escapeHtml(s.shortcode)}" title="${escapeHtml(s.shortcode)}">`;
            }).join('');
        }
    });

    const stickerBtn = document.getElementById('stickerBtn');
    const stickerPicker = document.getElementById('stickerPicker');
    if (stickerBtn && stickerPicker) {
        stickerBtn.addEventListener('click', () => stickerPicker.classList.toggle('open'));
        stickerPicker.addEventListener('click', e => {
            const img = e.target.closest('img[data-shortcode]');
            if (!img) return;
            messageInput.value = (messageInput.value + ' ' + img.dataset.shortcode).trim();
            stickerPicker.classList.remove('open');
            messageInput.focus();
        });
    }

    function renderBody(raw) {
        // 1) URL to media uploaded by us → inline player / preview
        if (typeof raw === 'string' && /^https?:\/\/\S+\.(?:webm|ogg|mp3|m4a|mp4|jpg|jpeg|png|gif)(?:\?\S*)?$/i.test(raw.trim())) {
            const url = safeUrl(raw.trim());
            if (!url) return escapeHtml(raw);
            const lower = url.toLowerCase().split('?')[0];
            // Voice note (recorded via MediaRecorder → webm/ogg) → compact bubble
            if (/\.(webm|ogg)$/.test(lower)) {
                return `<audio class="inline-voice" controls preload="metadata" src="${url}"></audio>`;
            }
            // Music file (uploaded mp3/m4a) → Telegram-style track card
            if (/\.(mp3|m4a)$/.test(lower)) {
                return renderMusicCard(url);
            }
            if (/\.mp4$/.test(lower)) {
                return `<video class="inline-video" controls preload="metadata" src="${url}"></video>`;
            }
            return `<img class="inline-photo" src="${url}" alt="">`;
        }
        // 2) Otherwise plain text with sticker shortcodes substituted
        return escapeHtml(raw).replace(/:[a-z0-9_-]{2,32}:/g, code => {
            const found = stickerCatalog.find(s => s.shortcode === code);
            if (!found) return code;
            const src = safeUrl(found.image_url);
            if (!src) return code;
            return `<img class="inline-sticker" src="${src}" alt="${escapeHtml(code)}" title="${escapeHtml(code)}">`;
        });
    }

    function renderMusicCard(url) {
        const filename = decodeURIComponent(url.split('/').pop().split('?')[0]);
        return `<div class="music-card" data-music-src="${url}">
            <button class="music-play" type="button" aria-label="play">▶</button>
            <div class="music-meta">
                <div class="music-title">${escapeHtml(filename)}</div>
                <div class="music-duration" data-music-duration>--:--</div>
            </div>
            <audio preload="metadata" src="${url}"></audio>
        </div>`;
    }

    // Wire play/pause + duration on music cards (delegated, runs on every render)
    messages.addEventListener('click', e => {
        const btn = e.target.closest('.music-card .music-play');
        if (!btn) return;
        const card = btn.closest('.music-card');
        const audio = card.querySelector('audio');
        if (audio.paused) {
            // pause any other currently-playing card first
            messages.querySelectorAll('.music-card audio').forEach(a => { if (a !== audio) { a.pause(); a.currentTime = 0; } });
            messages.querySelectorAll('.music-card .music-play').forEach(b => { if (b !== btn) b.textContent = '▶'; });
            audio.play();
            btn.textContent = '⏸';
        } else {
            audio.pause();
            btn.textContent = '▶';
        }
    });

    messages.addEventListener('loadedmetadata', e => {
        const audio = e.target;
        if (!audio.matches || !audio.matches('.music-card audio')) return;
        const card = audio.closest('.music-card');
        const dur = card.querySelector('[data-music-duration]');
        if (dur && isFinite(audio.duration)) {
            const m = Math.floor(audio.duration / 60);
            const s = Math.floor(audio.duration % 60).toString().padStart(2, '0');
            dur.textContent = `${m}:${s}`;
        }
    }, true);

    messages.addEventListener('ended', e => {
        if (!e.target.matches || !e.target.matches('.music-card audio')) return;
        const btn = e.target.closest('.music-card').querySelector('.music-play');
        if (btn) btn.textContent = '▶';
    }, true);

    // ---- Voice messages (MediaRecorder) ----

    const voiceBtn = document.getElementById('voiceBtn');
    let recorder = null;
    let recorderChunks = [];

    if (voiceBtn) {
        voiceBtn.addEventListener('click', async () => {
            if (!activePeerId) return;
            if (recorder && recorder.state === 'recording') {
                recorder.stop();
                return;
            }
            if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
                alert('MediaRecorder not supported in this browser');
                return;
            }
            try {
                const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
                const mime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
                    ? 'audio/webm;codecs=opus'
                    : (MediaRecorder.isTypeSupported('audio/mp4') ? 'audio/mp4' : '');
                recorder = mime ? new MediaRecorder(stream, { mimeType: mime }) : new MediaRecorder(stream);
                recorderChunks = [];
                recorder.addEventListener('dataavailable', e => { if (e.data.size > 0) recorderChunks.push(e.data); });
                recorder.addEventListener('stop', async () => {
                    voiceBtn.classList.remove('recording');
                    stream.getTracks().forEach(t => t.stop());
                    if (recorderChunks.length === 0) return;
                    const blob = new Blob(recorderChunks, { type: recorder.mimeType || 'audio/webm' });
                    if (secretMode && secretPrivateKey) {
                        try {
                            await SecretChat.sendSecretMedia(
                                window.APHRODITE.meId, activePeerId, blob, secretPrivateKey,
                                { mime: recorder.mimeType || 'audio/webm', name: 'voice.webm' }
                            );
                            loadMessages();
                        } catch (e) {
                            console.error('Secret voice failed', e);
                        }
                        return;
                    }
                    const fd = new FormData();
                    fd.append('audio', blob, 'voice.' + (recorder.mimeType.includes('mp4') ? 'm4a' : 'webm'));
                    const res = await fetch(`/web/chat/${activePeerId}/voice`, { method: 'POST', body: fd });
                    if (res.ok) loadMessages();
                });
                recorder.start();
                voiceBtn.classList.add('recording');
            } catch (e) {
                alert('microphone access denied');
            }
        });
    }

    document.addEventListener('i18n-ready', () => {
        refreshAllStatuses();
        setInterval(refreshAllStatuses, 30000);
    });

    // ---- Telegram-style toast for incoming messages (pushed via WS) ----

    const toastContainer = document.createElement('div');
    toastContainer.className = 'toast-stack';
    document.body.appendChild(toastContainer);
    const unreadByPeer = new Map();
    const beep = createBeep();

    document.addEventListener('aphrodite-new-message', e => {
        const msg = e.detail || {};
        const fromId = msg.from;
        if (!fromId) return;
        if (fromId === activePeerId && !secretMode) {
            loadMessages();
            return;
        }
        bumpUnread(fromId);
        showToast(fromId, msg.preview || '');
        beep();
        if (Notification && Notification.permission === 'granted') {
            new Notification(window.t('ui.notify.new_message'), { body: msg.preview || '' });
        }
    });

    document.addEventListener('aphrodite-secret-message', async e => {
        const msg = e.detail || {};
        const fromId = msg.from;
        const payload = msg.payload;
        if (!fromId || !payload || !secretPrivateKey) return;
        try {
            await SecretChat.decryptIncoming(window.APHRODITE.meId, fromId, payload, secretPrivateKey);
            if (fromId === activePeerId && secretMode) loadMessages();
            else {
                bumpUnread(fromId);
                showToast(fromId, '🔒 ' + (window.t ? window.t('ui.notify.new_message') : 'new secret message'));
                beep();
            }
        } catch (err) {
            console.error('secret decrypt failed', err);
        }
    });

    document.addEventListener('aphrodite-secret-unreachable', e => {
        const msg = e.detail || {};
        if (msg.from === activePeerId && secretMode) {
            showToast(activePeerId, 'Peer offline — message queued locally');
        }
    });

    if (typeof Notification !== 'undefined' && Notification.permission === 'default') {
        Notification.requestPermission().catch(() => {});
    }

    function bumpUnread(peerId) {
        const next = (unreadByPeer.get(peerId) || 0) + 1;
        unreadByPeer.set(peerId, next);
        const li = chatList.querySelector(`.contact[data-user-id="${cssEscape(peerId)}"]`);
        if (!li) return;
        let badge = li.querySelector('.unread-badge');
        if (!badge) {
            badge = document.createElement('span');
            badge.className = 'unread-badge';
            li.querySelector('.contact-meta').appendChild(badge);
        }
        badge.textContent = next;
    }

    chatList.addEventListener('click', e => {
        const li = e.target.closest('.contact');
        if (!li) return;
        const uid = li.dataset.userId;
        unreadByPeer.delete(uid);
        const badge = li.querySelector('.unread-badge');
        if (badge) badge.remove();
    });

    function showToast(fromId, preview) {
        const li = chatList.querySelector(`.contact[data-user-id="${cssEscape(fromId)}"]`);
        const name = li ? li.dataset.username : fromId;
        const toast = document.createElement('div');
        toast.className = 'toast';
        toast.innerHTML = `
            <div class="toast-title">${window.t('ui.notify.new_message')}: ${escapeHtml(name)}</div>
            <div class="toast-body">${escapeHtml(preview)}</div>
        `;
        toast.addEventListener('click', () => {
            if (li) li.click();
            toast.remove();
        });
        toastContainer.appendChild(toast);
        setTimeout(() => toast.classList.add('show'), 20);
        setTimeout(() => { toast.classList.remove('show'); setTimeout(() => toast.remove(), 300); }, 5000);
    }

    function cssEscape(s) {
        return String(s).replace(/(["\\])/g, '\\$1');
    }

    function createBeep() {
        let ctx = null;
        return () => {
            try {
                ctx = ctx || new (window.AudioContext || window.webkitAudioContext)();
                const osc = ctx.createOscillator();
                const gain = ctx.createGain();
                osc.frequency.value = 880;
                gain.gain.value = 0.05;
                osc.connect(gain).connect(ctx.destination);
                osc.start();
                osc.stop(ctx.currentTime + 0.12);
            } catch (e) {}
        };
    }
})();
