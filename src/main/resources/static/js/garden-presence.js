// Explicit plans only. Watching for a free seat never sets this flag.
(() => {
    'use strict';
    const button = document.getElementById('gardenPresenceToggle');
    if (!button) return;
    const contacts = document.getElementById('gardenPresenceList');
    const status = document.getElementById('gardenPresenceStatus');
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
    const t = key => window.t('ui.garden.' + key);
    let known = false, sharing = false, writing = false, timer, version = 0;

    function display(rows) {
        const previous = document.activeElement;
        const focus = contacts.contains(previous) ? previous.href : '';
        contacts.replaceChildren();
        contacts.hidden = !rows.length;
        for (const peer of rows) {
            const item = document.createElement('li');
            const link = document.createElement('a');
            link.textContent = '@' + peer.username;
            link.href = '/chat?peer=' + encodeURIComponent(peer.id);
            link.setAttribute('aria-label', t('chat') + ' @' + peer.username);
            item.append(link);
            contacts.append(item);
        }
        if (focus) {
            const match = Array.from(contacts.querySelectorAll('a')).find(a => a.href === focus);
            (match || button).focus({preventScroll:true});
        }
    }

    async function refresh(change = false) {
        if (writing) return;
        const revision = ++version;
        clearTimeout(timer);
        let delay = 60000;
        const options = {cache:'no-store', redirect:'error'};
        if (change) {
            writing = true;
            button.disabled = true;
            options.method = 'POST';
            options.headers = {'Content-Type':'application/json'};
            options.body = JSON.stringify({enabled:!sharing, zone});
        }
        try {
            const response = await fetch('/web/garden/presence', options);
            if (!response.ok) throw new Error();
            const data = await response.json();
            if (version !== revision) return;
            if (!Array.isArray(data.contacts) || !Number.isFinite(data.expires)) throw new Error();
            known = true;
            sharing = data.expires > 0;
            if (sharing && data.expires > Date.now()) delay = Math.min(delay, data.expires - Date.now() + 200);
            button.textContent = t(sharing ? 'presenceOff' : 'presenceOn');
            button.dataset.sharing = String(sharing);
            status.textContent = sharing ? t('presenceActive') : '';
            display(data.contacts);
        } catch {
            if (version !== revision) return;
            known = false;
            display([]);
            status.textContent = window.t('ui.error.generic');
            button.textContent = t('refresh');
            delete button.dataset.sharing;
        } finally {
            if (version === revision) {
                writing = false;
                button.disabled = false;
                if (!document.hidden) timer = setTimeout(() => refresh(), delay);
            }
        }
    }

    function start() {
        button.onclick = () => refresh(known);
        document.addEventListener('visibilitychange', () => {
            if (document.hidden) {
                clearTimeout(timer);
                display([]);
            } else refresh();
        });
        document.addEventListener('aphrodite-contact-requests', () => {
            if (!document.hidden) refresh();
        });
        window.addEventListener('online', () => refresh());
        window.addEventListener('pageshow', event => { if (event.persisted) refresh(); });
        refresh();
    }
    if (window.aphroditeI18nReady) start();
    else document.addEventListener('i18n-ready', start, {once:true});
})();
