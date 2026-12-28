// Direct and secret conversations, media, drafts and notifications.
(function () {
    const panel = window.DirectPanel;
    const chatList = document.getElementById('chatList');
    const chatHeader = document.getElementById('chatHeader');
    const messages = document.getElementById('messages');
    const composer = document.getElementById('composer');
    const messageInput = document.getElementById('messageInput');
    const sendBtn = document.getElementById('sendBtn');

    let activePeerId = null;
    const secretToggle = document.getElementById('secretToggle');
    const attach = document.getElementById('secretAttachBtn');
    const chatStatus = document.getElementById('chatStatus');
    const older = document.getElementById('olderMessages');
    const drafts = new Map();
    const pending = new Set();
    let direct = null;
    let connected = false;
    let fallback = null;
    let secretRead = 0;
    let secretMode = false;
    let secretPrivateKey = null;

    secretToggle.disabled = true;
    if (!window.DevicePrivacy?.shared && window.nacl) {
        SecretChat.init(window.APHRODITE.meId).then(({privateKey}) => {
            secretPrivateKey = privateKey;
            secretToggle.disabled = false;
        }).catch(() => { secretToggle.title = window.SecretUI?.words.unavailable || 'Unavailable'; });
    } else secretToggle.title = window.SecretUI?.words.unavailable || 'Unavailable';

    let secretFileTarget = null;
    const secretFileInput = document.createElement('input');
    secretFileInput.type = 'file';
    secretFileInput.hidden = true;
    secretFileInput.accept = 'image/*,audio/*,video/mp4';
    document.body.appendChild(secretFileInput);
    secretFileInput.addEventListener('change', async () => {
        const file = secretFileInput.files && secretFileInput.files[0];
        secretFileInput.value = '';
        const recipient = secretFileTarget;
        secretFileTarget = null;
        if (!file || !secretMode || !recipient || activePeerId !== recipient || !secretPrivateKey) return;
        try {
            await SecretChat.sendSecretMedia(window.APHRODITE.meId, recipient, file, secretPrivateKey);
            if (secretMode && activePeerId === recipient) loadMessages();
        } catch {
            if (secretMode && activePeerId === recipient) showError('ui.direct.uploadFailed');
        }
    });

    chatList.addEventListener('click', e => {
        if (e.target.closest('button[data-call-user]')?.dataset.callUser) return;
        const li = e.target.closest('.contact');
        if (!li) return;
        stopRecording();
        document.querySelectorAll('.contact.active').forEach(n => n.classList.remove('active'));
        li.classList.add('active');
        saveDraft();
        activePeerId = li.dataset.userId;
        window.inbox?.select(li);
        secretMode = false;
        updateChatHeader();
        composer.hidden = false;
        openConversation();
        refreshActiveStatus();
    });

    document.getElementById('backToList').addEventListener('click', () => {
        saveDraft();
        fileVisibility?.disconnect();
        direct?.close();
        direct = null;
        restartRecovery();
        secretRead++;
        activePeerId = null;
        window.SecretUI?.select(null);
        window.Personal?.select(null);
        panel?.select(null, null);
        secretMode = false;
        stopRecording();
        messages.replaceChildren();
        messageInput.value = '';
        chatHeader.hidden = composer.hidden = chatStatus.hidden = true;
        const selected = chatList.querySelector('.active');
        selected?.classList.remove('active');
        selected?.querySelector('.contact-open').focus();
    });

    secretToggle.addEventListener('click', toggleSecretMode);
    attach.addEventListener('click', () => {
        if (!secretMode || !activePeerId || !secretPrivateKey) return;
        secretFileTarget = activePeerId;
        secretFileInput.click();
    });

    function updateChatHeader() {
        chatHeader.hidden = false;
        secretToggle.ariaPressed = String(secretMode);
        document.getElementById('e2eeStatus').hidden = true;
        window.SecretUI?.select(secretMode ? activePeerId : null);
        // The separate secret chat has its own identity and comparison code.
        const details = document.getElementById('e2eeDetails');
        if (details) details.hidden = secretMode;
        attach.hidden = !secretMode;
        stickerBtn.hidden = secretMode;
        setPicker(false);
    }

    async function toggleSecretMode() {
        if (!activePeerId || !secretPrivateKey) return;
        saveDraft();
        stopRecording();
        secretMode = !secretMode;
        updateChatHeader();
        refreshActiveStatus();
        openConversation();
        if (secretMode) {
            await SecretChat.flushOutbox(window.APHRODITE.meId, activePeerId, secretPrivateKey).catch(() => {});
        }
    }

    sendBtn.addEventListener('click', sendMessage);
    messageInput.addEventListener('keydown', e => { if (e.key === 'Enter') sendMessage(); });

    function key() {
        return (secretMode ? 'secret:' : 'direct:') + activePeerId;
    }

    function saveDraft() {
        if (!activePeerId) return;
        if (messageInput.value) drafts.set(key(), messageInput.value);
        else drafts.delete(key());
    }

    function showError(code = 'ui.error.generic') {
        chatStatus.textContent = window.t(code);
        chatStatus.hidden = false;
    }

    function openConversation() {
        fileVisibility?.disconnect();
        direct?.close();
        direct = null;
        secretRead++;
        messages.replaceChildren();
        chatStatus.hidden = true;
        messageInput.value = drafts.get(key()) || '';
        window.AphroditeLocal?.bind(messageInput, key());
        window.Personal?.select(secretMode ? null : activePeerId);
        sendBtn.disabled = pending.has(key());
        if (!secretMode) {
            const peer = activePeerId;
            direct = new window.DirectHistory(peer, messages, older, renderBubble, () => {
                showError();
                scheduleRecovery();
            }, entries => {
                window.inbox?.history(peer, entries);
                displayFiles(entries);
                remember(entries);
                panel?.afterRender();
            });
        }
        panel?.select(activePeerId, direct);
        loadMessages();
        restartRecovery();
    }

    // At most one timer and one in-flight check for the visible conversation.
    // Jitter keeps many reconnecting clients from checking Mongo at once.
    function scheduleRecovery() {
        if (fallback || !direct || document.hidden) return;
        const owner = direct;
        fallback = setTimeout(async () => {
            fallback = null;
            if (document.hidden || owner !== direct) return;
            await owner.verify();
            if (owner === direct) scheduleRecovery();
        }, connected ? 10000 + Math.floor(Math.random() * 2000) : 15000);
    }

    function restartRecovery() {
        clearTimeout(fallback);
        fallback = null;
        scheduleRecovery();
    }

    document.addEventListener('aphrodite-connected', () => {
        connected = true;
        direct?.refresh();
        restartRecovery();
    });
    document.addEventListener('aphrodite-disconnected', () => {
        connected = false;
        scheduleRecovery();
    });
    document.addEventListener('chat-history-restored', () => {
        direct?.refresh();
        panel?.schedule();
    });
    document.addEventListener('visibilitychange', () => {
        restartRecovery();
        if (!document.hidden) loadMessages();
    });
    document.addEventListener('aphrodite-message-changed', e => {
        const msg = e.detail;
        const peer = msg.from === window.APHRODITE.meId ? msg.to : msg.from;
        if (peer === activePeerId && direct && msg.message_id) direct.update(msg.message_id);
        else window.inbox?.invalidate(peer, msg.message_id);
    });

    async function loadMessages() {
        if (!activePeerId) return;
        if (direct) return direct.refresh();
        const read = ++secretRead;
        const data = await SecretChat.loadConversation(window.APHRODITE.meId, activePeerId);
        if (read === secretRead) renderSecretMessages(data);
    }

    document.addEventListener('secret-restored', () => { if (secretMode && activePeerId) loadMessages(); });

    async function renderSecretMessages(list) {
        const follow = messages.scrollHeight - messages.clientHeight - messages.scrollTop < 48;
        const meId = window.APHRODITE.meId;
        messages.innerHTML = list.map(m => {
            const mine = m.mine === true || String(m.from) === String(meId);
            const pending = mine && m.delivered === false ? ' <em>(pending)</em>' : '';
            const parsed = SecretChat.parsePayload(m.plaintext || '');
            const body = parsed.kind === 'media'
                ? `<div class="secret-media" data-msg-id="${escapeHtml(m.id)}">🔒 media…</div>`
                : escapeHtml(parsed.text || '');
            return `<div class="bubble secret ${mine ? 'me' : 'other'}">${body}${pending}<span class="meta" title="${escapeHtml(m.timestamp || '')}">${escapeHtml(window.inbox?.time(m.timestamp) ?? m.timestamp ?? '')}<svg class="icon" aria-hidden="true"><use href="#i-lock"/></svg></span></div>`;
        }).join('');
        if (follow) messages.scrollTop = messages.scrollHeight;
        panel?.afterRender();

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

    function remember(entries) {
        if (!activePeerId || secretMode || !window.AphroditeLocal?.enabled()) return;
        const title = document.getElementById('activeName').textContent;
        window.AphroditeLocal.remember('direct:' + activePeerId, title, entries.slice(-50)
            .filter(({row}) => !row.expires_at && !row.media_url && !row.file && !row.locked)
            .map(({row}) => ({id:row._id, from:row.from === window.APHRODITE.meId ? window.t('ui.videoRoom.you') : title,
                text:row.message, time:row.timestamp})), true);
    }
    document.addEventListener('save-offline', () => { if (direct) remember([...direct.entries.values()]); });

    // Load only visible attachments. Never point a media element at ciphertext or a user-supplied URL.
    const fileVisibility = window.IntersectionObserver && new IntersectionObserver(records => {
        for (const {target, isIntersecting} of records) {
            if (!isIntersecting) continue;
            fileVisibility.unobserve(target);
            loadFile(target);
        }
    }, {root: messages, rootMargin: '200px'});

    function displayFiles(entries) {
        fileVisibility?.disconnect();
        for (const {row, node} of entries) {
            if (!row.file || row.locked) continue;
            const slot = node.querySelector('.encrypted-file');
            if (!slot || slot.dataset.loading) continue;
            if (fileVisibility) fileVisibility.observe(slot);
            else loadFile(slot);
        }
    }

    async function loadFile(slot) {
        const line = slot.closest('.message-line');
        const row = direct?.entries.get(line?.dataset.id)?.row;
        if (!row?.file || !messages.contains(slot) || slot.dataset.loading) return;
        slot.dataset.loading = '1';
        try {
            const url = await window.ChatE2EE.fileURL(row, '/web/chat/document/' + encodeURIComponent(row._id));
            if (!messages.contains(slot) || !url.startsWith('blob:')) return;
            const type = row.file.type; // Allow-listed by the envelope reader.
            const tag = type.startsWith('image/') ? 'img' : type.startsWith('video/') ? 'video'
                : type.startsWith('audio/') ? 'audio' : 'a';
            const media = document.createElement(tag);
            if (tag === 'a') {
                media.className = 'chat-document';
                media.download = row.file.name;
                media.href = url;
                media.textContent = row.file.name + ' · ' + Math.ceil(row.file.size / 1024) + ' KB';
            } else {
                media.className = tag === 'img' ? 'inline-photo' : tag === 'video' ? 'inline-video' : 'inline-voice';
                if (tag === 'img') media.alt = row.file.name;
                else {
                    media.controls = true;
                    media.preload = 'metadata';
                }
                media.src = url;
            }
            slot.replaceWith(media);
        } catch {
            slot.textContent = window.t('ui.error.generic');
            delete slot.dataset.loading;
        }
    }

    function renderBubble(m) {
        const meId = window.APHRODITE.meId;
        const fromValue = (m.from && m.from.$oid) || m.from;
        const mine = String(fromValue) === String(meId);
        const fwd = m.forwarded_from
            ? `<div class="forwarded">${window.t('ui.label.forwarded_from')} ${escapeHtml(m.forwarded_from.username || m.forwarded_from.user_id)}</div>`
            : '';
        const id = escapeHtml(m._id);
        const available = m.expires_at || m.locked ? [] : m.document_size || m.file ? ['reply'] : ['reply', 'forward'];
        if (mine && !m.document_size && !m.file && !m.expires_at && !m.locked) available.push('edit');
        if (!m.locked && !m.expires_at && window.Personal) available.push('bookmark', 'pinMessage');
        available.push(mine ? 'delete' : 'report');
        const buttons = available.map(action =>
            `<button data-action="${action}" data-id="${id}">${window.t('ui.action.' + action)}</button>`).join('');
        const emoji = ['❤️', '👍', '😂', '😮', '😢', '🙏', '🔥', '👏', '👎', '😍', '🎉', '😄'];
        const mineReaction = m.reactions?.[meId];
        const reactions = Object.values(m.reactions || {});
        const reactionButton = mark => `<button data-action="react" data-id="${id}" data-emoji="${mark}"
            aria-pressed="${mineReaction === mark}">${mark}</button>`;
        const summary = emoji.filter(mark => reactions.includes(mark)).map(mark => {
            const count = reactions.filter(item => item === mark).length;
            return reactionButton(mark).replace('</button>', (count > 1 ? ' ' + count : '') + '</button>');
        }).join('');
        const actions = `<div class="actions"><div class="react-picker">${emoji.map(reactionButton).join('')}</div>${buttons}</div>`;
        const parent = m.reply_to;
        const quote = parent ? `<blockquote><svg class="icon" aria-hidden="true"><use href="#i-reply"/></svg>${escapeHtml(parent.message)}</blockquote>` : '';
        const sent = mine ? '<span class="receipt" role="img"><svg class="icon" aria-hidden="true"><use href="#i-check"/></svg><svg class="icon" aria-hidden="true"><use href="#i-check"/></svg></span>' : '';
        const legacy = !m.encrypted && !m.locked ? '<small class="legacy-chat">🔓 pre-E2EE</small> ' : '';
        const time = escapeHtml(window.inbox?.time(m.timestamp) ?? m.timestamp ?? '');
        const body = m.locked ? escapeHtml(m.message)
            : m.file ? `<span class="encrypted-file">🔒 ${escapeHtml(m.file.name)}</span>`
            : m.document_size && !m.encrypted
            ? `<a class="chat-document" download href="/web/chat/document/${encodeURIComponent(m._id)}"><svg class="icon" aria-hidden="true"><use href="#i-attach"/></svg>${escapeHtml(m.message)} · ${Math.ceil(m.document_size / 1024)} KB</a>`
            : renderBody(m.message || '', !m.encrypted);
        const lifetime = m.expires_at
            ? `<small class="chat-expiry"><svg class="icon" aria-hidden="true"><use href="#i-clock"/></svg>${window.t('ui.direct.expires')} ${escapeHtml(new Date(m.expires_at).toLocaleString())}</small>` : '';
        return `<div class="message-line" data-id="${id}" data-peer="${escapeHtml(activePeerId)}"><div class="bubble ${mine ? 'me' : 'other'}">${fwd}${quote}${body}${lifetime}<span class="meta" title="${escapeHtml(m.timestamp || '')} UTC">${legacy}${time}${sent}</span>${summary ? `<div class="reaction-bar">${summary}</div>` : ''}
            <details class="message-menu">
                <summary class="icon-btn" aria-label="${window.t('ui.chat.actions')}"><svg class="icon" aria-hidden="true"><use href="#i-more"/></svg></summary>
                ${actions}
            </details>
        </div></div>`;
    }

    async function submit(url, options) {
        const res = await fetch(url, options);
        if (!res.ok) throw new Error('Chat HTTP ' + res.status);
        const result = await res.json();
        if (result.ok !== true) throw new Error('Chat operation rejected');
        return result;
    }

    messages.addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn || !direct) return;
        const menu = btn.closest('details');
        if (menu) menu.open = false;
        const history = direct;
        const id = btn.dataset.id;
        const url = '/web/chat/message/' + encodeURIComponent(id);
        try {
            if (btn.dataset.action === 'report') {
                const row = history.entries.get(id)?.row;
                if (row?.encrypted && !row.locked && !row.file && !row.expires_at) e.reportText = row.message;
                return;
            }
            if (btn.dataset.action === 'bookmark' || btn.dataset.action === 'pinMessage') {
                await window.Personal.mark(id, btn.dataset.action === 'pinMessage');
            } else if (btn.dataset.action === 'react') {
                return panel.react(id, btn.dataset.emoji);
            } else if (btn.dataset.action === 'reply') {
                return panel.setQuote(history.entries.get(id)?.row);
            } else if (btn.dataset.action === 'delete') {
                await submit(url, { method: 'DELETE' });
                history.update(id);
            } else if (btn.dataset.action === 'edit') {
                const row = history.entries.get(id)?.row;
                const text = await panel.edit(row);
                if (!text || history !== direct) return;
                const content = await window.ChatE2EE.seal('direct', history.peerId,
                    {text, quote: panel.excerpt(row.reply_to)});
                await submit(url + '/edit', { method: 'POST', body: new URLSearchParams({ content }) });
                history.update(id);
            } else if (btn.dataset.action === 'forward') {
                const to = await window.inbox.pickContact();
                const row = history.entries.get(id)?.row;
                if (!to || !row || row.locked || row.file || history !== direct) return;
                const content = await window.ChatE2EE.seal('direct', to, {text: row.message});
                const result = await submit(url + '/forward', { method: 'POST', body: new URLSearchParams({ to, content }) });
                if (to === activePeerId) direct?.update(result.message_id);
            }
        } catch {
            if (history === direct) showError();
        }
    });

    async function sendMessage() {
        const draft = messageInput.value;
        const text = draft.trim();
        const target = key();
        if (!text || !activePeerId || pending.has(target)) return;
        panel?.stopTyping();
        const replyTo = panel?.replyId();
        pending.add(target);
        sendBtn.disabled = true;
        chatStatus.hidden = true;
        try {
            if (secretMode) {
                await SecretChat.sendSecretMessage(window.APHRODITE.meId, activePeerId, text, secretPrivateKey);
                if (target === key()) loadMessages();
            } else if (window.ChatTools) {
                if (!await window.ChatTools.send(activePeerId, text, replyTo, panel?.quoteText())) return;
                if (target === key() && replyTo && panel?.replyId() === replyTo) panel.setQuote(null);
            } else {
                const peer = activePeerId;
                const message = await window.ChatE2EE.seal('direct', peer, {text, quote: panel?.quoteText()});
                const result = await submit('/web/chat/' + encodeURIComponent(peer) + '/send', {
                    method: 'POST', body: new URLSearchParams(replyTo ? { message, replyTo } : { message })
                });
                if (!result.message_id) throw new Error('Missing message id');
                if (target === key()) {
                    direct.update(result.message_id, true);
                    if (replyTo && panel?.replyId() === replyTo) panel.setQuote(null);
                }
                panel?.schedule();
            }
            window.AphroditeLocal?.clear(target, draft);
            if (drafts.get(target) === draft) drafts.delete(target);
            if (target === key() && messageInput.value === draft) messageInput.value = '';
        } catch {
            if (target === key()) showError('ui.chat.send_failed');
        } finally {
            pending.delete(target);
            if (target === key()) sendBtn.disabled = false;
        }
    }

    let statuses;

    function renderStatus(el, userId) {
        if (!el || !statuses) return;
        const status = statuses.get(userId);
        el.textContent = window.formatLastSeen(status);
        el.classList.toggle('online', status?.is_online === true);
    }

    function refreshActiveStatus() {
        if (activePeerId) renderStatus(document.getElementById('activeStatus'), activePeerId);
    }

    function startPresence() {
        const contacts = document.querySelectorAll('.contact-status[data-status-for]');
        if (!contacts.length) return;
        let timer;
        let request;

        async function refresh() {
            if (document.hidden || request) return;
            const current = request = new AbortController();
            try {
                const res = await fetch('/web/user/statuses', { cache: 'no-store', signal: current.signal });
                if (!res.ok) return;
                const data = await res.json();
                if (current.signal.aborted) return;
                statuses = new Map(Object.entries(data));
                contacts.forEach(el => renderStatus(el, el.dataset.statusFor));
                refreshActiveStatus();
                window.inbox?.apply();
            } catch {
                // Leave the last successful snapshot in place until the next refresh.
            } finally {
                if (request === current) {
                    request = null;
                    if (!document.hidden) timer = setTimeout(refresh, 30000);
                }
            }
        }

        document.addEventListener('visibilitychange', () => {
            clearTimeout(timer);
            if (document.hidden) {
                request?.abort();
                request = null;
            } else {
                refresh();
            }
        });
        refresh();
    }

    function escapeHtml(s) {
        return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    }

    function safeUrl(raw) {
        return (window.APHRODITE_SAFE_URL && window.APHRODITE_SAFE_URL.safeMediaUrl(raw)) || null;
    }

    // ---- Stickers / custom emoji ----

    const stickerBtn = document.getElementById('stickerBtn');
    const stickerPicker = document.getElementById('stickerPicker');
    let stickerCatalog = [];
    const emoji = ['😊', '😂', '😍', '🥰', '🥹', '😎', '🙌', '👍', '👏', '🙏', '🤝', '💜', '❤️', '✨', '🔥', '🌊', '☀️', '🚀'];
    stickerPicker.innerHTML = emoji.map(s => `<button type="button" data-emoji="${s}">${s}</button>`).join('');
    fetch('/web/stickers').then(r => r.json()).then(list => {
        stickerCatalog = Array.isArray(list) ? list : [];
        if (!stickerCatalog.length) return;
        stickerPicker.insertAdjacentHTML('beforeend', stickerCatalog.map(s => {
            const src = safeUrl(s.image_url);
            if (!src) return '';
            const code = escapeHtml(s.shortcode);
            return `<button type="button" data-shortcode="${code}"><img src="${escapeHtml(src)}" alt="${code}"></button>`;
        }).join(''));
    }).catch(() => { /* Keep the built-in emoji available offline. */ });

    function setPicker(open) {
        stickerBtn.ariaExpanded = String(open);
        stickerPicker.classList.toggle('open', open);
    }

    stickerBtn.addEventListener('click', () => setPicker(stickerBtn.ariaExpanded !== 'true'));
    stickerPicker.addEventListener('click', e => {
        const button = e.target.closest('button');
        if (!button) return;
        const value = button.dataset.emoji || ' ' + button.dataset.shortcode + ' ';
        messageInput.setRangeText(value, messageInput.selectionStart, messageInput.selectionEnd, 'end');
        setPicker(false);
        messageInput.focus();
    });

    function dismissMenus(target) {
        if (!target || (!stickerBtn.contains(target) && !stickerPicker.contains(target))) setPicker(false);
        document.querySelectorAll('.message-menu[open]').forEach(menu => {
            if (!target || !menu.contains(target)) menu.open = false;
        });
    }

    document.addEventListener('click', e => dismissMenus(e.target));
    document.addEventListener('keydown', e => {
        if (e.key === 'Escape') dismissMenus();
    });
    messages.addEventListener('toggle', e => {
        const menu = e.target;
        if (menu.open && menu.matches('.message-menu')) {
            const box = messages.getBoundingClientRect();
            const top = menu.querySelector('summary').getBoundingClientRect().top;
            const height = menu.querySelector('.actions').offsetHeight;
            menu.classList.toggle('above', top + 32 + height > box.bottom && top - height > box.top);
        }
    }, true);

    function renderBody(raw, legacy) {
        // 1) URL to media uploaded by us → inline player / preview
        if (legacy && typeof raw === 'string' && /^(?:https?:\/\/|\/media\/|\/web\/assets\/)\S+\.(?:webm|ogg|mp3|m4a|mp4|jpg|jpeg|png|gif)(?:\?\S*)?$/i.test(raw.trim())) {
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
    let recordingSession = 0;

    // A draft recording belongs only to the conversation that started it.
    function stopRecording() {
        recordingSession++;
        if (recorder?.state === 'recording') {
            recorder.stop();
            recorder.stream.getTracks().forEach(track => track.stop());
        }
    }

    if (voiceBtn) {
        document.addEventListener('aphrodite-call-start', () => { voiceBtn.disabled = true; });
        document.addEventListener('aphrodite-call-end', () => { voiceBtn.disabled = false; });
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
            const recordingTarget = key();
            const session = ++recordingSession;
            let stream;
            try {
                stream = await navigator.mediaDevices.getUserMedia({ audio: true });
                if (voiceBtn.disabled || session !== recordingSession) {
                    stream.getTracks().forEach(track => track.stop());
                    return;
                }
                const mime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
                    ? 'audio/webm;codecs=opus'
                    : (MediaRecorder.isTypeSupported('audio/mp4') ? 'audio/mp4' : '');
                recorder = mime ? new MediaRecorder(stream, { mimeType: mime }) : new MediaRecorder(stream);
                const recorderChunks = [];
                const recording = recorder;
                recorder.addEventListener('dataavailable', e => { if (e.data.size > 0) recorderChunks.push(e.data); });
                recorder.addEventListener('stop', async () => {
                    if (recording === recorder) voiceBtn.classList.remove('recording');
                    stream.getTracks().forEach(t => t.stop());
                    if (session !== recordingSession || recorderChunks.length === 0 || recordingTarget !== key()) return;
                    const blob = new Blob(recorderChunks, { type: recording.mimeType || 'audio/webm' });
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
                    try {
                        const name = recording.mimeType.includes('mp4') ? 'voice.m4a' : 'voice.webm';
                        await panel.upload(direct, new File([blob], name, {type: blob.type}));
                    } catch {
                        if (recordingTarget === key()) showError('ui.chat.send_failed');
                    }
                });
                recorder.start();
                voiceBtn.classList.add('recording');
            } catch (e) {
                stream?.getTracks().forEach(track => track.stop());
                if (session === recordingSession) alert(window.t('ui.call.micDenied'));
            }
        });
    }

    if (window.aphroditeI18nReady) startPresence();
    else document.addEventListener('i18n-ready', startPresence, { once: true });

    // ---- Telegram-style toast for incoming messages (pushed via SSE) ----

    const toastContainer = document.createElement('div');
    toastContainer.className = 'toast-stack';
    document.body.appendChild(toastContainer);
    const beep = createBeep();

    document.addEventListener('aphrodite-new-message', e => {
        const msg = e.detail || {};
        const fromId = msg.from;
        if (!fromId) return;
        if (fromId === activePeerId && !secretMode) {
            direct?.update(msg.message_id);
            return;
        }
        window.inbox?.preview(fromId, { _id: msg.message_id, message: '🔒', timestamp: msg.timestamp });
        if (panel?.muted(fromId)) return;
        showToast(fromId, '🔒');
        beep();
    });

    document.addEventListener('aphrodite-secret-message', async e => {
        const msg = e.detail || {};
        const fromId = msg.from;
        const payload = msg.payload;
        if (!fromId || !payload || !secretPrivateKey) return;
        try {
            await SecretChat.decryptIncoming(window.APHRODITE.meId, fromId, payload, secretPrivateKey);
            panel?.secretCount(fromId, payload.id);
            if (fromId === activePeerId && secretMode) loadMessages();
            else if (!panel?.muted(fromId)) {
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
