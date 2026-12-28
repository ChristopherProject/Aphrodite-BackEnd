(() => {
    const get = id => document.getElementById(id);
    const dialog = get('personalDialog'), tabs = dialog.querySelectorAll('[data-space]');
    const items = get('personalItems'), note = get('personalNote'), more = get('moreSaved');
    const status = get('personalStatus'), readAll = get('readAll'), badge = get('activityBadge');
    const t = key => window.t('ui.personal.' + key);
    let list = [], space, next, active, pin, version = 0, loading = 0, revision = 0, timer;
    function failure() { status.textContent = window.t('ui.error.generic'); }
    async function request(url, data) {
        const res = await fetch('/web/personal/' + url, data ? {method:'POST', body:new URLSearchParams(data)} : {cache:'no-store'});
        if (!res.ok) throw new Error('Personal data unavailable');
        return data ? null : res.json();
    }
    function button(text, onClick) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.textContent = text;
        btn.onclick = onClick;
        return btn;
    }
    function showChat(row) {
        dialog.close();
        const peer = [...document.querySelectorAll('#chatList .contact')].find(el => el.dataset.userId === row.peer);
        if (!peer || !window.inbox) return location.assign('/chat?peer=' + encodeURIComponent(row.peer));
        get('contactSearch').value = '';
        window.inbox.chooseFilter('all');
        peer.querySelector('.contact-open').click();
        window.DirectPanel.jump({_id:row.id, timestamp:row.timestamp}, true);
    }
    async function seen(ids) {
        if (!ids.length) return;
        await request('seen', {ids:ids.join(',')});
        await load();
    }
    function drawActivity() {
        const unread = list.filter(row => !row.seen).length;
        readAll.hidden = !unread;
        items.replaceChildren();
        for (const row of list) {
            const link = document.createElement('a'), label = document.createElement('strong');
            link.dataset.unread = String(!row.seen);
            label.textContent = row.name;
            link.append(label, document.createTextNode(t(row.kind) + ' · ' + new Date(row.time).toLocaleString()));
            link.href = row.kind === 'ring' ? '/chat#calls' : row.kind === 'contact' ? '/chat#requests'
                : ['garden','gardenCancelled','gardenAvailable'].includes(row.kind) ? '/garden?event=' + encodeURIComponent(row.room)
                : row.room ? (row.channel ? '/channels?' : '/groups?') + new URLSearchParams({room:row.room,messageId:row.message})
                : '/chat?peer=' + encodeURIComponent(row.user);
            link.onclick = async event => {
                if (row.seen || event.ctrlKey || event.metaKey) return;
                event.preventDefault();
                try { await request('seen', {ids:row.id}); } catch { /* Navigation still works. */ }
                dialog.close();
                location.assign(link.href);
            };
            items.append(link);
        }
        status.textContent = list.length ? '' : t('empty');
    }
    async function load() {
        const token = ++loading;
        try {
            const rows = await request('activity');
            if (token !== loading) return;
            list = rows;
            const count = rows.filter(row => !row.seen).length;
            badge.textContent = count > 99 ? '99+' : count;
            badge.hidden = !count;
            if (dialog.open && space === 'activity') drawActivity();
        } catch { if (dialog.open && space === 'activity') failure(); }
    }
    async function resolve(item) {
        if (!item?.peer || !item.text?.startsWith('e2e1:')) return item;
        // The sidebar also appears on pages without the chat client.
        if (!window.ChatE2EE) return {...item, text:'🔒'};
        const [row] = await window.ChatE2EE.rows('direct', item.peer, [{
            _id:item.id, message:item.text, from:item.from,
            to:item.from === item.peer ? window.APHRODITE.meId : item.peer
        }]);
        return {...item, text:row.message};
    }
    async function saved(append = false) {
        const token = ++version;
        more.hidden = true;
        try {
            const data = await request('saved' + (append && next ? '?before=' + encodeURIComponent(next) : ''));
            const rows = await Promise.all(data.items.map(resolve));
            if (space !== 'saved' || token !== version) return;
            if (!append) items.replaceChildren();
            for (const row of rows) {
                const card = document.createElement('article');
                const body = document.createElement(row.peer ? 'button' : 'p');
                if (row.peer) body.onclick = () => showChat(row);
                const label = document.createElement('strong');
                label.textContent = (row.name || t('mine')) + ' · ' + new Date(row.timestamp.replace(' ', 'T') + 'Z').toLocaleString();
                body.append(label, document.createTextNode(row.text || t('attachment')));
                const remove = button('×', async () => {
                    try {
                        await request('saved/' + encodeURIComponent(row.id), {enabled:false});
                        card.remove();
                        if (!items.childElementCount) saved();
                    } catch { failure(); }
                });
                remove.setAttribute('aria-label', window.t('ui.action.delete'));
                card.append(body, remove);
                items.append(card);
            }
            next = data.next;
            more.hidden = !next;
            status.textContent = !items.childElementCount && !next ? t('empty') : '';
        } catch { if (version === token) failure(); }
    }
    function choose(name) {
        space = name;
        version++;
        items.replaceChildren();
        status.textContent = '';
        more.hidden = readAll.hidden = true;
        tabs.forEach(btn => btn.setAttribute('aria-pressed', btn.dataset.space === name));
        note.hidden = name !== 'saved';
        get('personalOffline').hidden = name !== 'offline';
        if (name === 'activity') { drawActivity(); load(); }
        if (name === 'saved') saved();
        if (name === 'offline') get('keepOffline').checked = window.AphroditeLocal.enabled();
    }

    function open(name) { if (!dialog.open) dialog.showModal(); choose(name); }
    tabs.forEach(btn => btn.onclick = () => choose(btn.dataset.space));
    get('personalClose').onclick = () => dialog.close();
    get('openActivity').onclick = () => open('activity');
    more.onclick = () => saved(true);
    if (window.DevicePrivacy?.shared) {
        get('keepOffline').disabled = true;
        get('personalOffline').querySelector('p').textContent = window.DevicePrivacy.notice;
    }
    get('keepOffline').onchange = e => {
        if (!window.AphroditeLocal.enable(e.target.checked)) { e.target.checked = false; failure(); }
        else status.textContent = t(e.target.checked ? 'on' : 'off');
    };
    readAll.onclick = () => seen(list.filter(row => !row.seen).map(row => row.id)).catch(failure);
    note.onsubmit = async event => {
        event.preventDefault();
        const field = note.querySelector('textarea'), btn = note.querySelector('button');
        const text = field.value.trim();
        if (!text || btn.disabled) return;
        btn.disabled = true;
        try {
            await request('notes', {text});
            if (field.value.trim() === text) field.value = '';
            if (space === 'saved') saved();
        } catch { failure(); }
        finally { btn.disabled = false; }
    };

    async function refreshPin() {
        const bar = get('directPin'), token = ++revision;
        if (!bar || !active) return;
        try {
            const rows = await request('pin/' + encodeURIComponent(active));
            const head = await resolve(rows[0]);
            if (token !== revision) return;
            pin = head;
            bar.hidden = !pin;
            if (pin) get('jumpPin').textContent = t('pinned') + ' · ' + (pin.text || t('attachment'));
        } catch { if (token === revision) bar.hidden = true; }
    }
    const select = peer => {
        active = peer;
        revision++;
        pin = null;
        get('directPin').hidden = true;
        refreshPin();
    };
    async function mark(id, shared) {
        await request((shared ? 'pin/' : 'saved/') + encodeURIComponent(id), {enabled:true});
        if (shared) await refreshPin();
        else open('saved');
    }
    window.Personal = {select, mark};
    function sync() {
        clearTimeout(timer);
        timer = setTimeout(() => {
            if (document.hidden) return;
            load();
            refreshPin();
        }, 200);
    }
    document.addEventListener('DOMContentLoaded', () => {
        if (get('openSaved')) {
            get('openSaved').onclick = () => open('saved');
            get('jumpPin').onclick = () => {
                if (pin) window.DirectPanel.jump({_id:pin.id, timestamp:pin.timestamp}, true);
            };
            get('unpinMessage').onclick = async () => {
                if (!pin) return;
                try { await request('pin/' + encodeURIComponent(pin.id), {enabled:false}); }
                finally { refreshPin(); }
            };
        }
        sync();
    });
    for (const event of ['aphrodite-activity','aphrodite-connected','visibilitychange']) document.addEventListener(event, sync);
    document.addEventListener('chat-history-restored', () => {
        refreshPin();
        if (dialog.open && space === 'saved') saved();
    });
    document.addEventListener('aphrodite-message-changed', e => {
        if (pin && pin.id === e.detail.message_id) refreshPin();
        if (dialog.open && space === 'saved') saved();
    });
})();
