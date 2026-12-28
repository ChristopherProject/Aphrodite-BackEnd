// Paginated, participant-only history. All labels, names and media URLs
// are resolved independently of the direct-chat view.
window.CallHistory = function (label, dial) {
    const trigger = document.querySelector('#callHistoryBtn');
    const dialog = document.createElement('dialog');
    dialog.className = 'call-history';
    dialog.setAttribute('aria-labelledby', 'callHistoryTitle');
    dialog.innerHTML = `
        <header><h2 id="callHistoryTitle"></h2><button class="history-close" type="button">×</button></header>
        <div class="history-filters">
            <button type="button" aria-pressed="true"></button>
            <button type="button" aria-pressed="false"></button>
        </div>
        <ol></ol>
        <p role="status"></p>
        <button type="button" class="history-more" hidden></button>`;
    document.body.appendChild(dialog);
    const list = dialog.querySelector('ol');
    const note = dialog.querySelector('p');
    const close = dialog.querySelector('.history-close');
    const more = dialog.querySelector('.history-more');
    const [all, missed] = dialog.querySelectorAll('.history-filters button');
    const dates = new Intl.DateTimeFormat(document.documentElement.lang.replace('_', '-') || 'it', {
        dateStyle: 'medium', timeStyle: 'short'
    });
    let cursor = null;
    let missedOnly = false;
    let pending = null;

    function captions() {
        dialog.querySelector('h2').textContent = label('history');
        close.setAttribute('aria-label', label('close'));
        all.textContent = label('all');
        missed.textContent = label('missed');
        more.textContent = label('older');
    }
    document.addEventListener('i18n-ready', captions);
    captions();

    function imageUrl(url) {
        return window.APHRODITE_SAFE_URL?.safeMediaUrl(url);
    }

    async function identify(call, apply) {
        if (!call.id) return;
        try {
            const response = await fetch('/web/call/' + encodeURIComponent(call.id) + '/status', { cache: 'no-store' });
            if (!response.ok) return;
            const data = await response.json();
            if (data.call_id === call.id) apply({ username: data.username, avatar: imageUrl(data.avatar) });
        } catch (_) { /* Keep the peer ID visible if the profile is unavailable. */ }
    }

    function redial(item, mode) {
        const button = document.createElement('button');
        button.type = 'button';
        button.innerHTML = `<svg class="icon" aria-hidden="true"><use href="#i-${mode}"/></svg>`;
        button.title = label(mode) + ' · ' + (item.username || item.peerId);
        button.setAttribute('aria-label', button.title);
        button.addEventListener('click', () => {
            dialog.close();
            dial(item.peerId, mode, item);
        });
        return button;
    }

    function append(item) {
        const row = document.createElement('li');
        row.innerHTML = '<span class="history-avatar"></span><div><strong></strong><span></span><time></time></div>';
        const name = item.username || item.peerId;
        const avatar = row.querySelector('.history-avatar');
        avatar.textContent = Array.from(name)[0].toUpperCase();
        const url = imageUrl(item.avatar);
        if (url) {
            const img = document.createElement('img');
            img.alt = '';
            img.addEventListener('error', () => img.remove());
            img.src = url;
            avatar.appendChild(img);
        }
        row.querySelector('strong').textContent = name;
        const parts = [label(item.incoming ? 'inbound' : 'outbound')];
        if (item.mode) parts.push(label(item.mode));
        if (item.missed) {
            parts[0] = label('missedOne');
            row.className = 'is-missed';
        } else if (item.status !== 'ended') {
            parts.push(label('status.' + item.status));
        }
        row.querySelector('div span').textContent = parts.join(' · ');
        const when = new Date(String(item.createdAt).replace(' ', 'T') + 'Z');
        if (Number.isFinite(when.getTime())) row.querySelector('time').textContent = dates.format(when);
        row.append(redial(item, 'audio'), redial(item, 'video'));
        list.appendChild(row);
    }

    async function load(appendPage = false) {
        pending?.abort();
        const controller = pending = new AbortController();
        more.hidden = true;
        if (!appendPage) {
            list.replaceChildren();
            cursor = null;
        }
        all.setAttribute('aria-pressed', String(!missedOnly));
        missed.setAttribute('aria-pressed', String(missedOnly));
        note.textContent = label('loading');
        const query = new URLSearchParams({ missed: String(missedOnly) });
        if (cursor) {
            query.set('before', cursor.createdAt);
            query.set('beforeId', cursor.id);
        }
        try {
            const response = await fetch('/web/call/history?' + query, {
                cache: 'no-store', signal: controller.signal
            });
            if (!response.ok) throw new Error('call history unavailable');
            const data = await response.json();
            if (controller.signal.aborted) return;
            data.items.forEach(append);
            cursor = data.items.at(-1);
            note.textContent = list.childElementCount ? '' : label('empty');
            more.hidden = !data.hasMore || !cursor?.createdAt;
            if (trigger) delete trigger.dataset.missed;
        } catch (_) {
            if (controller.signal.aborted) return;
            note.textContent = label('historyFailed');
            more.hidden = false;
            more.textContent = label('retry');
        }
    }

    function open(onlyMissed = false) {
        if (document.querySelector('.call-overlay.open')) return;
        missedOnly = onlyMissed;
        if (!dialog.open) dialog.showModal();
        more.textContent = label('older');
        load();
    }
    trigger?.addEventListener('click', () => open());
    close.addEventListener('click', () => dialog.close());
    all.addEventListener('click', () => open());
    missed.addEventListener('click', () => open(true));
    more.addEventListener('click', () => {
        more.textContent = label('older');
        load(!!cursor);
    });
    dialog.addEventListener('close', () => {
        pending?.abort();
        if (location.hash === '#calls') window.history.replaceState(null, '', location.pathname + location.search);
    });
    document.addEventListener('aphrodite-call-start', () => {
        if (dialog.open) dialog.close();
    });
    const fromLink = () => { if (location.hash === '#calls') open(); };
    window.addEventListener('hashchange', fromLink);
    if (window.aphroditeI18nReady) fromLink();
    else document.addEventListener('i18n-ready', fromLink, { once: true });
    return { identify, missed() { if (trigger) trigger.dataset.missed = 'true'; } };
};
