// Presentation for the server-rendered friends list. Reuse presence, direct
// history and events already delivered to this tab, without per-contact reads.
window.inbox = (() => {
    const list = document.getElementById('chatList');
    const contacts = new Map(Array.from(list.querySelectorAll('.contact'), item => [item.dataset.userId, item]));
    const search = document.getElementById('contactSearch');
    const filters = list.querySelectorAll('[data-filter]');
    const write = document.getElementById('newChat');
    const directory = window.AphroditePeople?.directory(document.getElementById('findContact'), search, contacts);
    let filter = 'all';
    let folder = null;
    const deadlines = new Map();
    let composing = false;

    function apply() {
        const query = search.value.trim().toLocaleLowerCase();
        let visible = 0;
        for (const item of contacts.values()) {
            const archived = item.dataset.archived === 'true';
            const matches = composing || (folder ? folder.has(item.dataset.userId) : filter === 'archived' ? archived : !archived && (
                filter === 'all' || (filter === 'unread'
                    ? item.querySelector('.unread-badge')
                    : item.querySelector('.contact-status.online'))));
            item.hidden = !matches || !item.dataset.username.toLocaleLowerCase().includes(query);
            if (!item.hidden) visible++;
        }
        document.getElementById('noContacts').hidden = composing || visible > 0;
    }

    function chooseFilter(value, members = null) {
        folder = members;
        list.querySelectorAll('[data-folder]').forEach(btn =>
            btn.setAttribute('aria-pressed', btn.dataset.folder === value));
        filter = value;
        filters.forEach(btn => btn.setAttribute('aria-pressed', btn.dataset.filter === value));
        apply();
    }

    function compose(value) {
        composing = value;
        list.classList.toggle('composing', value);
        write.setAttribute('aria-pressed', value);
        search.value = '';
        directory?.(value);
        chooseFilter('all');
        if (value) search.focus();
    }

    search.addEventListener('input', apply);
    filters.forEach(btn => btn.addEventListener('click', () => chooseFilter(btn.dataset.filter)));
    write.addEventListener('click', () => compose(!composing));
    document.addEventListener('keydown', e => {
        if (composing && e.key === 'Escape') compose(false);
    });
    apply();

    const locale = document.documentElement.lang.replace('_', '-') || 'it';
    const dateLabel = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short' });
    const clock = new Intl.DateTimeFormat(locale, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });

    function parse(timestamp) {
        // The direct-message API stores UTC without an explicit time zone.
        if (!timestamp) return null;
        const iso = /^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d$/.test(timestamp)
            ? timestamp.replace(' ', 'T') + 'Z' : timestamp;
        const value = new Date(iso);
        return Number.isNaN(value.getTime()) ? null : value;
    }

    function time(timestamp) {
        const date = parse(timestamp);
        return date ? clock.format(date) : timestamp || '';
    }

    function preview(peer, row) {
        const item = contacts.get(peer);
        if (!item) return;
        if (deadlines.has(peer)) clearTimeout(deadlines.get(peer));
        deadlines.delete(peer);
        if (row?.expires_at) {
            const remaining = new Date(row.expires_at).getTime() - Date.now();
            if (remaining <= 0) row = null;
            else deadlines.set(peer, setTimeout(() => {
                invalidate(peer, row._id);
                window.DirectPanel?.schedule(peer);
            }, remaining));
        }
        const line = item.querySelector('.contact-preview');
        const text = row?.message || '';
        line.textContent = /^(?:https?:\/\/|\/media\/)\S+\.(webm|ogg|mp3|m4a|mp4|jpe?g|png|gif)(\?\S*)?$/i.test(text)
            ? window.t('ui.chat.media') : text.slice(0, 100);
        line.dataset.messageId = row?._id || '';
        const date = parse(row?.timestamp);
        item.querySelector('.contact-time').textContent = date
            ? date.toDateString() === new Date().toDateString() ? clock.format(date) : dateLabel.format(date)
            : '';
    }

    function invalidate(peer, id) {
        if (contacts.get(peer)?.querySelector('.contact-preview').dataset.messageId === id) preview(peer, null);
    }

    function history(peer, entries) {
        preview(peer, entries.at(-1)?.row);
        let last = '';
        const today = new Date().toDateString();
        for (const { row, node } of entries) {
            const day = parse(row.timestamp);
            const key = day?.toDateString();
            if (key && key !== last) {
                node.dataset.day = key === today ? window.t('ui.chat.today') : dateLabel.format(day);
            } else if (node.dataset.day) delete node.dataset.day;
            last = key;
        }
    }

    function select(item) {
        if (composing) compose(false);
        if (item.dataset.archived === 'true' && filter !== 'archived') chooseFilter('archived');
        const portrait = item.querySelector('.avatar-wrap').firstElementChild.cloneNode(true);
        document.getElementById('activeAvatar').replaceChildren(portrait);
        document.getElementById('activeName').textContent = item.dataset.username;
        document.getElementById('activeStatus').textContent = '';
        document.getElementById('audioCall').dataset.callUser = item.dataset.userId;
        document.getElementById('videoCall').dataset.callUser = item.dataset.userId;
        search.blur();
    }

    document.addEventListener('DOMContentLoaded', () => {
        const url = new URL(location.href);
        const peer = url.searchParams.get('peer');
        if (!peer || !contacts.has(peer)) return;
        const showNotice = url.searchParams.get('requested') === '1';
        url.searchParams.delete('peer');
        url.searchParams.delete('requested');
        window.history.replaceState(window.history.state, '', url);
        contacts.get(peer).querySelector('.contact-open').click();
        if (showNotice) {
            const notice = document.createElement('p');
            notice.className = 'request-notice';
            notice.setAttribute('role', 'status');
            const translate = () => { notice.textContent = window.t('ui.people.sent'); };
            if (window.aphroditeI18nReady) translate();
            else document.addEventListener('i18n-ready', translate, { once: true });
            document.getElementById('chatHeader').after(notice);
            setTimeout(() => notice.remove(), 6000);
            list.addEventListener('click', () => notice.remove(), { once: true });
        }
    }, { once: true });

    const pickContact = () => window.AphroditePeople.pickContact(contacts);
    return { select, history, time, preview, invalidate, apply, pickContact, chooseFilter };
})();
