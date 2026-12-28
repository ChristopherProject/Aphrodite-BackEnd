// Signed-in pages share account controls and session expiry handling.
(() => {
    const menu = document.querySelector('.account');
    if (menu) {
        const lang = menu.querySelector('.lang-select');
        lang.value = document.documentElement.lang.slice(0, 2);
        lang.addEventListener('change', () => {
            const url = new URL(location.href);
            url.searchParams.set('lang', lang.value);
            location.assign(url);
        });
        document.addEventListener('click', event => {
            if (!menu.contains(event.target)) menu.open = false;
        });
        document.addEventListener('keydown', event => {
            if (event.key === 'Escape' && menu.open) {
                menu.open = false;
                menu.querySelector('summary').focus();
            }
        });
    }

    // Open only databases that already exist. Delete just this account's rows.
    function cleanStore(name, stores, operation) {
        return new Promise(resolve => {
            const request = indexedDB.open(name);
            request.onupgradeneeded = () => request.transaction.abort();
            request.onerror = request.onblocked = () => resolve(false);
            request.onsuccess = () => {
                const db = request.result;
                if (!stores.every(store => db.objectStoreNames.contains(store))) {
                    db.close();
                    resolve(false);
                    return;
                }
                const tx = db.transaction(stores, 'readwrite');
                tx.oncomplete = () => { db.close(); resolve(true); };
                tx.onabort = () => { db.close(); resolve(false); };
                operation(tx);
            };
        });
    }

    async function cleanLocal(owner) {
        for (const key of Object.keys(localStorage)) {
            if (key.startsWith('aphrodite.secret-unread.' + owner + '.')) localStorage.removeItem(key);
        }
        await cleanStore('aphrodite-direct-outbox', ['texts'], tx => {
            const cursor = tx.objectStore('texts').index('owner').openCursor(owner);
            cursor.onsuccess = () => {
                const row = cursor.result;
                if (row) { row.delete(); row.continue(); }
            };
        });
        let shared = false;
        const cleaned = await cleanStore('aphrodite_secret_messages', ['messages', 'outbox'], tx => {
            const cursor = tx.objectStore('messages').openCursor();
            cursor.onsuccess = () => {
                const row = cursor.result;
                if (!row) return;
                if (row.value.from === owner || row.value.to === owner) {
                    tx.objectStore('outbox').delete(row.primaryKey);
                    row.delete();
                } else shared = true;
                row.continue();
            };
        });
        await cleanStore('aphrodite_secret_keys', ['identity'], tx => {
            const identities = tx.objectStore('identity');
            identities.delete('box.' + owner);
            identities.delete('box.chat-v1.' + owner);
            identities.delete('history.chat-v1.' + owner);
            identities.delete('retiring.chat-v1.' + owner);
        });
        for (const key of Object.keys(localStorage)) {
            if (key.startsWith('aphrodite.trust.' + owner + '.') || key.startsWith('aphrodite.chat-pins.' + owner + '.')
                    || key === 'aphrodite.guard.' + owner || key === 'aphrodite.chat-device.' + owner)
                localStorage.removeItem(key);
        }
        if (cleaned && !shared) {
            localStorage.removeItem('aphrodite_secret_backup_version');
            await cleanStore('aphrodite_secret_keys', ['identity'], tx => tx.objectStore('identity').delete('private'));
        }
    }

    let leaving = false, checking = false;
    function forgetMobileConsent() {
        try { localStorage.removeItem('aphrodite.native.owner'); } catch { /* Storage may be disabled. */ }
    }
    function clear() {
        try {
            window.DevicePrivacy?.clear?.();
            window.AphroditeLocal?.purge();
            window.AphroditeRequestAuth?.clearChain();
            sessionStorage.removeItem('aphrodite_refresh_token');
            const owner = window.APHRODITE?.meId;
            sessionStorage.removeItem('aphrodite.tab-chat.' + owner);
            for (const key of Object.keys(sessionStorage)) {
                if (key.startsWith('aphrodite.chat-pins.' + owner + '.')) sessionStorage.removeItem(key);
            }
        } catch { /* Storage may be disabled. */ }
    }
    async function check() {
        if (leaving || checking || document.hidden || !window.APHRODITE?.meId) return;
        checking = true;
        try {
            const response = await fetch('/web/account/current', { cache: 'no-store' });
            if (leaving) return;
            if (response.status === 401) {
                clear();
                location.replace('/login');
            } else if (response.ok && (await response.json()).userId !== window.APHRODITE.meId) {
                clear();
                location.replace('/chat');
            }
        } catch { /* Retry after the network recovers. */ }
        finally { checking = false; }
    }
    window.addEventListener('pageshow', event => { if (event.persisted) check(); });
    document.addEventListener('visibilitychange', check);
    document.addEventListener('aphrodite-disconnected', check);
    window.aphroditeSession = {
        forgetLocal: () => cleanLocal(window.APHRODITE.meId),
        async deleted() {
            leaving = true;
            forgetMobileConsent();
            clear();
            await Promise.race([
                Promise.allSettled([window.aphroditePush?.disconnect(), cleanLocal(window.APHRODITE.meId)]),
                new Promise(resolve => setTimeout(resolve, 4500))
            ]);
        }
    };
    document.querySelectorAll('[data-logout]').forEach(btn => {
        btn.addEventListener('click', async () => {
            if (leaving) return;
            leaving = btn.disabled = true;
            try {
                await window.aphroditePush?.disconnect().catch(() => {});
                const response = await fetch('/web/logout', { method: 'POST' });
                if (!response.ok) throw new Error('Logout failed');
                forgetMobileConsent();
                clear();
                location.replace('/login');
            } catch {
                leaving = btn.disabled = false;
                btn.textContent = window.t('ui.rooms.retry');
            }
        });
    });
})();
