// Regular texts only. Each IndexedDB entry is durable before the first request.
// A retry, an overlapping tab, or a lost HTTP response always uses the same ID.
window.DirectOutbox = (() => {
    function browserStore(owner) {
        if (window.DevicePrivacy?.shared) {
            const queue = new Map();
            return {
                list:async () => [...queue.values()],
                put:async item => queue.set(item.clientId, item),
                remove:async id => queue.delete(id)
            };
        }
        const ready = new Promise((resolve, reject) => {
            const request = indexedDB.open('aphrodite-direct-outbox', 1);
            request.onupgradeneeded = () => {
                const db = request.result;
                db.createObjectStore('texts', {keyPath: 'clientId'}).createIndex('owner', 'owner');
            };
            request.onsuccess = () => resolve(request.result);
            request.onerror = () => reject(request.error);
        });
        async function run(mode, operation) {
            const db = await ready;
            return new Promise((resolve, reject) => {
                const tx = db.transaction('texts', mode);
                const result = operation(tx.objectStore('texts'));
                tx.oncomplete = () => resolve(result.result);
                tx.onabort = () => reject(tx.error);
            });
        }
        return {
            list: () => run('readonly', store => store.index('owner').getAll(owner)),
            put: item => run('readwrite', store => store.put(item)),
            remove: id => run('readwrite', store => store.delete(id))
        };
    }

    async function transmit(item, retry = true) {
        // The local queue can be created offline, before the recipient has a known device.
        // Always resolve current recipients before transmitting, including pre-upgrade drafts.
        if (!window.ChatE2EE?.seal) return {ok:false};
        let message;
        try {
            message = await window.ChatE2EE.seal('direct', item.peer, {text: item.message, quote: item.quote});
        } catch (error) {
            if (error.permanent) return {ok: false, reason: error.message};
            throw error;
        }
        const body = new URLSearchParams({owner: item.owner, clientId: item.clientId, message});
        if (item.ttlSeconds) body.set('ttlSeconds', item.ttlSeconds);
        if (item.sendAt) body.set('sendAt', item.sendAt);
        if (item.replyTo) body.set('replyTo', item.replyTo);
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 20000);
        try {
            const res = await fetch('/web/chat/' + encodeURIComponent(item.peer) + '/send', {
                method: 'POST', signal: controller.signal, body
            });
            if (res.ok) return await res.json();
            if (res.status === 409 && retry) return transmit(item, false);
            if (res.status >= 500 || [401, 408, 429].includes(res.status)) throw new Error('Try later');
            return { ok: false };
        } finally { clearTimeout(timer); }
    }

    return class DirectOutbox {
        constructor(owner, changed, storage = browserStore(owner), send = transmit) {
            this.owner = owner;
            this.changed = changed;
            this.store = storage;
            this.send = send;
            this.delay = 1500;
        }
        async put(peer, message, replyTo, plan, quote) {
            const item = { owner: this.owner, peer, message, replyTo, quote, ...plan,
                clientId: crypto.randomUUID(), created: Date.now() };
            await this.store.put(item);
            this.changed();
            this.drain();
        }
        async discard(id) {
            await this.store.remove(id);
            this.changed();
            this.drain();
        }
        async list() {
            return (await this.store.list()).filter(item => item.owner === this.owner)
                .sort((a, b) => a.created - b.created);
        }
        async drain() {
            clearTimeout(this.timer);
            if (this.busy) { this.again = true; return; }
            if (!navigator.onLine) return;
            this.busy = true;
            const flush = async () => {
                for (const item of await this.list()) {
                    if (item.failed) continue;
                    // The server retains delivery IDs for 90 days. Never replay a stale queue past that window.
                    const result = Date.now() - item.created > 30 * 86400000
                        ? { ok: false } : await this.send(item);
                    if (result.status === 'sending') throw new Error('Still processing');
                    if (!result.ok) {
                        await this.store.put({...item, failed: true, reason: result.reason});
                    } else {
                        if (!result.message_id && result.status !== 'scheduled') throw new Error('Missing receipt');
                        await this.store.remove(item.clientId);
                        this.delay = 1500;
                    }
                    this.changed(item, result);
                }
            };
            try {
                if (navigator.locks) await navigator.locks.request('aphrodite-outbox-' + this.owner, flush);
                else await flush();
            } catch {
                this.timer = setTimeout(() => this.drain(), this.delay);
                this.delay = Math.min(60000, this.delay * 2);
            } finally {
                this.busy = false;
                if (this.again) {
                    this.again = false;
                    this.drain();
                }
            }
        }
    };
})();
