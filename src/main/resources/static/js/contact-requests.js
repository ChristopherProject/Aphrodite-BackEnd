// The SSE event contains no names or IDs. Only the authenticated web API can supply the count.
(() => {
    const link = document.querySelector('.sidebar-nav a[href="/chat"]');
    if (!link) return;
    const label = link.title;
    const write = document.getElementById('newChat');
    const directory = document.getElementById('findContact');
    const count = document.createElement('span');
    count.id = 'contactRequestBadge';
    count.hidden = true;
    link.append(count);
    const shortcut = document.createElement('button');
    shortcut.type = 'button';
    shortcut.id = 'requestShortcut';
    shortcut.setAttribute('aria-live', 'polite');
    shortcut.hidden = true;
    write?.closest('.inbox-title').after(shortcut);
    let total = 0, timer, loading = false, repeat = false;

    function render() {
        const pending = total > 0;
        count.hidden = shortcut.hidden = !pending;
        count.textContent = total > 99 ? '99+' : String(total);
        const description = pending ? window.t('ui.people.pending', total) : '';
        shortcut.textContent = description;
        link.title = pending ? label + ' · ' + description : label;
        link.setAttribute('aria-label', link.title);
    }

    function schedule(delay = 100) {
        clearTimeout(timer);
        if (loading) repeat = true;
        else if (!document.hidden) timer = setTimeout(refresh, delay);
    }

    async function refresh() {
        loading = true;
        try {
            const res = await fetch('/web/friends/requests/count', { cache: 'no-store' });
            if (!res.ok) return;
            const data = await res.json();
            if (repeat || !Number.isInteger(data.count)) return;
            total = data.count;
            render();
            if (directory && !directory.hidden) document.dispatchEvent(new Event('aphrodite-requests-refresh'));
        } catch { /* Retry on reconnect, tab focus or the next reconciliation. */ }
        finally {
            loading = false;
            schedule(repeat ? 100 : 75000 + Math.random() * 10000);
            repeat = false;
        }
    }

    function open() {
        if (!directory || !write) return location.assign('/chat#requests');
        if (getComputedStyle(document.getElementById('chatList')).display === 'none') {
            document.getElementById('backToList')?.click();
        }
        if (directory.hidden) write.click();
        else document.dispatchEvent(new Event('aphrodite-requests-refresh'));
        directory.scrollTop = 0;
    }

    function fromNotification() {
        if (location.hash !== '#requests' || !write) return;
        history.replaceState(history.state, '', location.pathname + location.search);
        open();
    }

    shortcut.addEventListener('click', open);
    count.addEventListener('click', event => {
        event.preventDefault();
        open();
    });
    navigator.serviceWorker?.addEventListener('message', event => {
        if (event.data?.type === 'open-requests') open();
    });
    document.addEventListener('aphrodite-contact-requests', () => schedule());
    document.addEventListener('aphrodite-connected', () => schedule());
    document.addEventListener('visibilitychange', () => schedule());
    document.addEventListener('i18n-ready', render, { once: true });
    window.addEventListener('hashchange', fromNotification);
    fromNotification();
    schedule();
})();
