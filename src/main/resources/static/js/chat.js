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

    chatList.addEventListener('click', e => {
        const li = e.target.closest('.contact');
        if (!li) return;
        document.querySelectorAll('.contact.active').forEach(n => n.classList.remove('active'));
        li.classList.add('active');
        activePeerId = li.dataset.userId;
        activePeerName = li.dataset.username;
        chatHeader.innerHTML = `<span>${escapeHtml(activePeerName)}</span><span class="contact-status" id="activeStatus"></span>`;
        composer.hidden = false;
        loadMessages();
        refreshActiveStatus();
        if (pollTimer) clearInterval(pollTimer);
        pollTimer = setInterval(loadMessages, 3000);
    });

    sendBtn.addEventListener('click', sendMessage);
    messageInput.addEventListener('keydown', e => { if (e.key === 'Enter') sendMessage(); });

    async function loadMessages() {
        if (!activePeerId) return;
        const res = await fetch(`/web/chat/${activePeerId}/messages`);
        if (!res.ok) return;
        const data = await res.json();
        renderMessages(data);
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

    // ---- Stickers / custom emoji ----

    let stickerCatalog = [];
    fetch('/web/stickers').then(r => r.json()).then(list => {
        stickerCatalog = Array.isArray(list) ? list : [];
        const picker = document.getElementById('stickerPicker');
        if (picker) {
            picker.innerHTML = stickerCatalog.map(s =>
                `<img src="${s.image_url}" alt="${s.shortcode}" data-shortcode="${s.shortcode}" title="${s.shortcode}">`
            ).join('');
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
        return escapeHtml(raw).replace(/:[a-z0-9_-]{2,32}:/g, code => {
            const found = stickerCatalog.find(s => s.shortcode === code);
            if (!found) return code;
            return `<img class="inline-sticker" src="${found.image_url}" alt="${code}" title="${code}">`;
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
        if (fromId === activePeerId) {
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
