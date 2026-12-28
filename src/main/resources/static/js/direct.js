// Inbox synchronization is separate from DirectHistory. An event invalidates a
// snapshot, it is never counted as a second message on reconnect or another tab.
window.DirectPanel = (() => {
    const me = window.APHRODITE.meId;
    const byId = id => document.getElementById(id);
    const tr = key => window.t('ui.direct.' + key);
    const messages = byId('messages');
    const input = byId('messageInput');
    const menu = byId('peerMenu');
    const prefs = { pinned: ['pin', 'unpin'], muted: ['mute', 'unmute'], archived: ['archive', 'restore'] };
    const contacts = new Map(Array.from(document.querySelectorAll('#chatList .contact'), el => [el.dataset.userId, el]));
    const states = new Map();
    const seen = new Map();
    const unreadKey = 'aphrodite.secret-unread.' + me + '.';
    let peer = null;
    let history = null;
    let quote = null;
    let pending = false;
    let queued;
    let refreshTimer;
    let readTimer;
    let typingTimer;
    let lastInput = 0;
    let typingPeer;
    const typing = new Map();

    function issue(key = 'failed') {
        byId('chatStatus').textContent = tr(key);
        byId('chatStatus').hidden = false;
    }
    const route = id => '/web/chat/' + encodeURIComponent(id);
    async function post(url, data) {
        const body = data instanceof FormData ? data : new URLSearchParams(data);
        const res = await fetch(url, { method: 'POST', body });
        if (!res.ok) throw new Error('Chat operation failed');
        const result = await res.json();
        if (!result.ok) throw new Error('Chat operation rejected');
        return result;
    }

    // Only opaque identifiers for local secret unread state, never message text.
    const ephemeral = new Map();
    function secretIds(id) {
        try { return JSON.parse(localStorage.getItem(unreadKey + id) || '[]'); }
        catch { return ephemeral.get(id) || []; }
    }
    function secretCount(id, messageId) {
        const ids = messageId ? [...new Set([...secretIds(id), messageId])] : [];
        ephemeral.set(id, ids);
        try {
            if (ids.length) localStorage.setItem(unreadKey + id, JSON.stringify(ids));
            else localStorage.removeItem(unreadKey + id);
        } catch { /* The current tab still maintains unread state. */ }
        badge(id);
        window.inbox.apply();
    }
    function badge(id) {
        const item = contacts.get(id);
        if (!item) return;
        const secret = secretIds(id).length;
        const total = (states.get(id)?.unread || 0) + secret;
        let pill = item.querySelector('.unread-badge');
        if (total && !pill) {
            pill = document.createElement('span');
            pill.className = 'unread-badge';
            item.querySelector('.contact-meta').append(pill);
        }
        if (total) {
            pill.textContent = total > 99 ? '99+' : String(total);
            pill.title = secret ? window.t('ui.chat.secret') + ' · ' + secret : window.t('ui.chat.unread');
        } else pill?.remove();
        if (peer === id) byId('secretToggle').classList.toggle('has-unread', secret > 0);
    }
    window.addEventListener('storage', e => {
        if (e.key?.startsWith(unreadKey)) {
            badge(e.key.slice(unreadKey.length));
            window.inbox.apply();
        }
    });

    function covers(cursor, row) {
        return cursor && (cursor.timestamp > row.timestamp ||
            (cursor.timestamp === row.timestamp && cursor._id >= row._id));
    }
    function receipts() {
        if (!history) return;
        const state = states.get(peer);
        for (const { row, node } of history.entries.values()) {
            const icon = node.querySelector('.receipt');
            if (!icon) continue;
            const key = covers(state?.read, row) ? 'read' : covers(state?.delivered, row) ? 'delivered' : 'sent';
            if (icon.dataset.state !== key) {
                icon.dataset.state = key;
                icon.title = tr(key);
                icon.setAttribute('aria-label', icon.title);
            }
        }
    }

    function readVisible() {
        clearTimeout(readTimer);
        if (!peer || document.hidden || !messages.getClientRects().length ||
            messages.scrollHeight - messages.clientHeight - messages.scrollTop > 48) return;
        const id = peer;
        if (!history) {
            if (secretIds(id).length && messages.childElementCount) secretCount(id, null);
            return;
        }
        const state = states.get(id);
        const latest = state?.incoming;
        if (!latest || !history.entries.has(latest._id) || covers(state.myRead, latest) ||
            seen.get(id) === latest._id) return;
        seen.set(id, latest._id);
        post(route(id) + '/receipt', {messageId: latest._id, read: true})
            .then(() => schedule(id)).catch(() => seen.delete(id));
    }
    function afterRender() {
        receipts();
        clearTimeout(readTimer);
        readTimer = setTimeout(readVisible, 180);
    }
    messages.addEventListener('scroll', () => {
        clearTimeout(readTimer);
        readTimer = setTimeout(readVisible, 150);
    }, { passive: true });

    function sortContacts() {
        const ranked = [...contacts].sort(([a], [b]) => {
            const left = states.get(a), right = states.get(b);
            return Number(!!right?.pinned) - Number(!!left?.pinned)
                || (right?.last?.timestamp || '').localeCompare(left?.last?.timestamp || '');
        });
        const list = byId('chatList').querySelector('.contact-list');
        let next = list.firstElementChild;
        for (const [, item] of ranked) {
            if (item !== next) list.insertBefore(item, next);
            next = item.nextElementSibling;
        }
    }

    async function refresh() {
        if (pending || document.hidden || queued === undefined) return;
        const id = queued;
        queued = undefined;
        pending = true;
        try {
            const res = await fetch('/web/chat/inbox' + (id ? '?peerId=' + encodeURIComponent(id) : ''), { cache: 'no-store' });
            if (!res.ok) return;
            const snapshot = await res.json();
            await Promise.all(Object.entries(snapshot).map(async ([uid, state]) => {
                if (state.last) [state.last] = await window.ChatE2EE.rows('direct', uid, [state.last]);
            }));
            const deliveries = [];
            for (const [uid, item] of contacts) {
                if (id && uid !== id) continue;
                const current = snapshot[uid] || {};
                states.set(uid, current);
                item.dataset.archived = String(!!current.archived);
                item.dataset.pinned = String(!!current.pinned);
                item.dataset.muted = String(!!current.muted);
                window.inbox.preview(uid, current.last);
                badge(uid);
                if (current.incoming && !covers(current.myDelivered, current.incoming)) {
                    deliveries.push([uid, current.incoming._id]);
                }
            }
            sortContacts();
            window.inbox.apply();
            controls();
            afterRender();
            for (let i = 0; i < deliveries.length; i += 250) {
                const batch = JSON.stringify(Object.fromEntries(deliveries.slice(i, i + 250)));
                await post('/web/chat/delivered', {batch});
            }
        } catch { /* Recover on reconnect, tab activation or the visibility-aware check. */ }
        finally {
            pending = false;
            if (queued !== undefined) schedule(queued);
        }
    }
    function schedule(id = null) {
        queued = queued === undefined || queued === id ? id : null;
        if (pending || refreshTimer || document.hidden) return;
        refreshTimer = setTimeout(() => { refreshTimer = null; refresh(); }, 140);
    }
    for (const event of ['chat-state', 'new-message', 'message-changed']) {
        document.addEventListener('aphrodite-' + event, ({detail}) => {
            const id = detail.from === me ? detail.to : detail.from;
            schedule(id === me ? null : id);
        });
    }
    document.addEventListener('aphrodite-connected', () => schedule());
    document.addEventListener('visibilitychange', () => {
        if (document.hidden) stopTyping();
        else schedule();
    });
    if (window.aphroditeI18nReady) schedule();
    else document.addEventListener('i18n-ready', () => schedule(), {once: true});
    setInterval(() => { if (!document.hidden && contacts.size) schedule(); }, 60000);

    function controls() {
        if (!peer) return;
        const current = states.get(peer) || {};
        for (const btn of menu.querySelectorAll('[data-pref]')) {
            const key = btn.dataset.pref;
            btn.querySelector('span').textContent = tr(prefs[key][current[key] ? 1 : 0]);
            btn.setAttribute('aria-pressed', !!current[key]);
        }
    }
    menu.addEventListener('click', async event => {
        const btn = event.target.closest('[data-pref]');
        if (!btn || !peer) return;
        const id = peer, key = btn.dataset.pref;
        menu.open = false;
        try {
            await post(route(id) + '/preferences', { [key]: !states.get(id)?.[key] });
            schedule(id);
            if (key === 'archived' && peer === id) byId('backToList').click();
        } catch { if (id === peer) issue(); }
    });
    document.addEventListener('click', event => { if (!menu.contains(event.target)) menu.open = false; });
    document.addEventListener('keydown', event => {
        if (event.key === 'Escape') {
            menu.open = false;
            closeSearch();
        }
    });

    function stopTyping() {
        clearTimeout(typingTimer);
        if (typingPeer) post(route(typingPeer) + '/typing', {typing: false}).catch(() => {});
        typingPeer = null;
    }
    input.addEventListener('input', () => {
        if (!peer || !history || !input.value.trim()) return stopTyping();
        const now = Date.now();
        if (!typingPeer || now - lastInput >= 2500) {
            typingPeer = peer;
            lastInput = now;
            post(route(peer) + '/typing', {typing: true}).catch(() => {});
        }
        clearTimeout(typingTimer);
        typingTimer = setTimeout(stopTyping, 3000);
    });
    input.addEventListener('blur', stopTyping);
    function showTyping() {
        const label = byId('activeTyping');
        label.textContent = tr('typing');
        label.hidden = !history || !typing.has(peer);
        byId('activeStatus').hidden = !label.hidden;
    }
    document.addEventListener('aphrodite-chat-typing', ({detail: event}) => {
        const id = event.from;
        if (!contacts.has(id)) return;
        clearTimeout(typing.get(id));
        function clear() {
            typing.delete(id);
            contacts.get(id).classList.remove('typing');
            showTyping();
        }
        if (!event.typing) return clear();
        typing.set(id, setTimeout(clear, 5000));
        contacts.get(id).classList.add('typing');
        showTyping();
    });

    const draft = byId('quoteDraft');
    function setQuote(row) {
        quote = row;
        draft.hidden = !row;
        draft.querySelector('span').textContent = row ? row.message.slice(0, 140) : '';
        if (row) input.focus();
    }
    function excerpt(row) {
        if (!row?.message || row.locked) return undefined;
        const chars = Array.from(row.message);
        return chars.slice(0, 180).join('') + (chars.length > 180 ? '…' : '');
    }
    byId('cancelQuote').addEventListener('click', () => setQuote(null));
    const editor = byId('editDialog');
    editor.querySelector('button[type=button]').addEventListener('click', () => editor.close('cancel'));
    function edit(row) {
        if (!row) return null;
        const field = editor.querySelector('textarea');
        field.value = row.message;
        editor.returnValue = '';
        editor.showModal();
        field.focus();
        return new Promise(resolve => editor.addEventListener('close', () =>
            resolve(editor.returnValue === 'save' ? field.value.trim() : null), { once: true }));
    }

    async function react(id, emoji) {
        const owner = history;
        const row = owner?.entries.get(id)?.row;
        if (!row) return;
        const value = row.reactions?.[me] === emoji ? '' : emoji;
        try {
            await post(route(peer) + '/messages/' + encodeURIComponent(id) + '/reaction', {emoji: value});
            await owner.update(id);
        } catch { if (owner === history) issue(); }
    }

    const picker = byId('attachment');
    const attach = byId('attachBtn');
    let destination;
    attach.addEventListener('click', () => {
        if (!history) return;
        destination = history;
        picker.click();
    });
    picker.addEventListener('change', async () => {
        const file = picker.files[0];
        picker.value = '';
        const owner = destination;
        if (!owner || history !== owner || !file) return;
        if (/\.(pdf|zip|txt|csv)$/i.test(file.name) && file.size > 8 * 1024 * 1024) return issue('documentSize');
        if (file.size > 49 * 1024 * 1024 || !file.size) return issue('fileSize');
        attach.disabled = true;
        byId('chatStatus').hidden = true;
        try {
            await upload(owner, file);
        } catch { if (owner === history) issue('uploadFailed'); }
        finally { attach.disabled = false; }
    });

    async function upload(owner, file) {
        const sealed = await window.ChatE2EE.sealFile('direct', owner.peerId, file);
        const body = new FormData();
        body.append('file', sealed.file, 'file.bin');
        body.append('message', sealed.message);
        const result = await post(route(owner.peerId) + '/attachment', body);
        await owner.update(result.message_id, true);
        schedule();
    }

    const panel = byId('messageSearch');
    const results = byId('matches');
    const more = byId('moreMatches');
    const search = panel.querySelector('input');
    let searchRequest;
    let cursor;
    function closeSearch() {
        searchRequest?.abort();
        panel.hidden = true;
        results.replaceChildren();
        search.value = '';
        cursor = null;
        more.hidden = true;
    }
    byId('findMessages').addEventListener('click', () => {
        menu.open = false;
        panel.hidden = false;
        search.focus();
    });
    byId('closeSearch').addEventListener('click', closeSearch);

    function highlight(node) {
        closeSearch();
        node.scrollIntoView({ block: 'center' });
        node.classList.add('matched');
        setTimeout(() => node.classList.remove('matched'), 2600);
    }
    async function jump(row, external = false) {
        const owner = history;
        if (!owner) return;
        await owner.queue;
        // Fetch earlier pages sequentially so the message timeline has no gaps.
        while (!owner.entries.has(row._id) && owner === history && !owner.older.hidden &&
                (external || !panel.hidden) && !owner.older.disabled && owner.cursor && owner.compare(row, owner.cursor) < 0) {
            const before = owner.cursor;
            await owner.loadOlder();
            if (owner.cursor === before) break;
        }
        if (owner !== history || !external && panel.hidden) return;
        const item = owner.entries.get(row._id);
        if (item) highlight(item.node);
        else issue('gone');
    }
    function hit(text, callback, expiresAt) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.textContent = text;
        btn.addEventListener('click', callback);
        results.append(btn);
        if (expiresAt) setTimeout(() => btn.remove(), Math.max(0, new Date(expiresAt).getTime() - Date.now()));
    }
    async function find(extend) {
        const q = search.value.trim();
        if (!q) return;
        searchRequest?.abort();
        const request = searchRequest = new AbortController();
        more.hidden = true;
        if (!extend) {
            cursor = null;
            results.replaceChildren();
        }
        try {
            if (history) {
                const id = peer;
                const args = new URLSearchParams(cursor || {});
                const res = await fetch(route(id) + '/history?' + args, { cache: 'no-store', signal: request.signal });
                if (!res.ok) throw new Error('Search failed');
                const page = await res.json();
                const rows = await window.ChatE2EE.rows('direct', id, page.items);
                if (request.signal.aborted) return;
                const term = q.toLocaleLowerCase();
                for (const row of rows.reverse()) {
                    if (row.locked || !row.message?.toLocaleLowerCase().includes(term)) continue;
                    hit(window.inbox.time(row.timestamp) + ' · ' + row.message, () => jump(row), row.expires_at);
                }
                const oldest = rows.at(-1);
                cursor = page.hasMore && oldest ? { before: oldest.timestamp, beforeId: oldest._id } : null;
                more.hidden = !cursor;
            } else {
                // Secret conversation queries stay on this device.
                for (const node of messages.querySelectorAll('.bubble.secret')) {
                    const content = node.firstChild?.textContent || '';
                    if (content.toLocaleLowerCase().includes(q.toLocaleLowerCase())) hit(content, () => highlight(node));
                }
            }
            if (!results.childElementCount) results.textContent = tr(cursor ? 'nextPage' : 'noHits');
        } catch {
            if (!request.signal.aborted) results.textContent = tr('failed');
        }
    }
    search.addEventListener('input', () => {
        searchRequest?.abort();
        cursor = null;
        results.replaceChildren();
        more.hidden = true;
    });
    panel.querySelector('form').addEventListener('submit', event => { event.preventDefault(); find(false); });
    more.addEventListener('click', () => {
        if (!results.childElementCount) results.replaceChildren();
        find(true);
    });

    function select(id, direct) {
        stopTyping();
        closeSearch();
        menu.open = false;
        peer = id;
        history = direct;
        setQuote(null);
        showTyping();
        attach.hidden = !history;
        window.ChatTools?.select(peer, history);
        if (peer) {
            badge(peer);
            controls();
            schedule(peer);
        }
    }

    return {
        select, edit, react, afterRender, stopTyping, setQuote, schedule, secretCount, jump,
        upload, excerpt, replyId: () => quote?._id, quoteText: () => excerpt(quote),
        muted: id => !!states.get(id)?.muted
    };
})();
