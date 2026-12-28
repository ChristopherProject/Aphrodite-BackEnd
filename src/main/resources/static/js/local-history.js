// The service worker caches only the public shell. Users opt in separately on each device.
(() => {
    const prefix = 'aphrodite.read.';
    const week = 7 * 86400000;
    const root = document.getElementById('offlineHistory');
    const me = window.APHRODITE?.meId;
    const read = key => {
        try { return JSON.parse(localStorage.getItem(prefix + key) || 'null'); } catch { return null; }
    };
    function write(key, data) {
        try {
            if (data === null) localStorage.removeItem(prefix + key);
            else localStorage.setItem(prefix + key, JSON.stringify(data));
            return true;
        } catch { return false; }
    }
    function history() {
        const saved = read('history');
        if (!Array.isArray(saved)) return [];
        const fresh = saved.filter(item => item.updated + week > Date.now());
        if (fresh.length !== saved.length) write('history', fresh);
        return fresh;
    }
    function purge() {
        for (const key of ['history','drafts','owner','enabled']) write(key, null);
    }
    if (localStorage.getItem('aphrodite.shared') === '1') {
        purge();
        if (me) window.AphroditeLocal = {
            enabled:() => false, enable:() => false, clear(){}, bind(){}, remember(){}, forget(){}, purge
        };
        return;
    }
    if (root && localStorage.getItem('aphrodite.guard.' + read('owner'))) return;
    if (root) {
        const list = document.createElement('section');
        const entries = history();
        if (!read('enabled') || !entries.length) return;
        root.hidden = false;
        for (const row of entries) {
            const panel = document.createElement('details'), title = document.createElement('summary');
            title.textContent = row.title;
            panel.append(title);
            for (const msg of row.items) {
                const p = document.createElement('p'), meta = document.createElement('small');
                meta.textContent = msg.from + ' · ' + msg.time;
                p.append(meta, document.createTextNode(msg.text));
                panel.append(p);
            }
            list.append(panel);
        }
        root.append(list);
        document.getElementById('forgetLocal').onclick = () => {
            write('history', null); write('enabled', null); root.replaceChildren(); root.hidden = true;
        };
        window.addEventListener('storage', () => location.reload());
        return;
    }
    if (!me) return;
    if (read('owner') !== me) { purge(); write('owner', me); }
    history();
    const owner = () => !window.DevicePrivacy?.shared && read('owner') === me;
    const enabled = () => owner() && !!read('enabled');
    const bindings = new WeakMap();
    function clear(key, expected) {
        if (!owner() || !key) return;
        const drafts = read('drafts') || {};
        if (expected !== undefined && drafts[key] !== expected) return;
        delete drafts[key];
        write('drafts', drafts);
    }
    function bind(input, key) {
        const previous = bindings.get(input);
        if (previous) input.removeEventListener('input', previous);
        if (!key || !owner() || key.startsWith('secret:')) return;
        const draft = read('drafts')?.[key];
        if (draft) input.value = draft;
        const save = () => {
            if (!owner()) return;
            if (!input.value) return clear(key);
            const drafts = read('drafts') || {};
            delete drafts[key];
            drafts[key] = input.value;
            write('drafts', Object.fromEntries(Object.entries(drafts).slice(-100)));
        };
        bindings.set(input, save);
        input.addEventListener('input', save);
    }
    function remember(key, title, rows, replace = false) {
        if (!enabled() || !key || key.startsWith('secret:')) return;
        const list = history();
        const previous = replace ? [] : list.find(entry => entry.key === key)?.items || [];
        const merged = new Map(previous.map(item => [item.id, item]));
        for (const row of rows) {
            if (!row.id || !row.text || row.expires_at) { merged.delete(row.id); continue; }
            merged.set(row.id, {id:row.id, from:String(row.from).slice(0,80), text:String(row.text).slice(0,800), time:row.time});
        }
        const items = [...merged.values()].sort((a,b) => String(a.time).localeCompare(String(b.time)) ||
            String(a.id).localeCompare(String(b.id))).slice(-50);
        const next = list.filter(entry => entry.key !== key);
        if (items.length) next.unshift({key, title, updated:Date.now(), items});
        write('history', next.slice(0,20));
    }
    window.AphroditeLocal = {
        bind, clear, remember, enabled,
        enable(on) {
            if (!owner() || !write('enabled', !!on)) return false;
            if (!on) write('history', null);
            if (on) document.dispatchEvent(new Event('save-offline'));
            return true;
        },
        forget(key) {
            if (!owner()) return;
            clear(key);
            write('history', history().filter(row => row.key !== key));
        },
        purge() { if (owner()) purge(); }
    };
})();
