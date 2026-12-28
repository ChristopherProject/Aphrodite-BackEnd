// One ordered stream of reads per open conversation. A late response cannot
// overwrite a newer edit or render into another conversation.
window.DirectHistory = class DirectHistory {
    constructor(peerId, container, older, renderBubble, onError, onRender) {
        this.peerId = peerId;
        this.base = '/web/chat/' + encodeURIComponent(peerId);
        this.container = container;
        this.older = older;
        this.renderBubble = renderBubble;
        this.onError = onError;
        this.onRender = onRender;
        this.abort = new AbortController();
        this.entries = new Map();
        this.queue = Promise.resolve();
        this.cursor = null;
        this.checkBefore = null;
        this.older.onclick = () => this.loadOlder();
    }

    close() {
        this.abort.abort();
        clearTimeout(this.expiry);
        this.older.onclick = null;
        this.older.hidden = true;
        this.older.disabled = false;
    }

    enqueue(task) {
        this.queue = this.queue.then(() => {
            if (!this.abort.signal.aborted) return task();
        }).catch(error => {
            if (!this.abort.signal.aborted) this.onError(error);
        });
        return this.queue;
    }

    async read(path, allowMissing = false) {
        const res = await fetch(this.base + path, { signal: this.abort.signal, cache: 'no-store' });
        if (allowMissing && res.status === 404) return null;
        if (!res.ok) throw new Error('Chat history HTTP ' + res.status);
        const data = await res.json();
        if (path.startsWith('/revisions')) return data;
        if (path.startsWith('/messages/')) {
            return (await window.ChatE2EE.rows('direct', this.peerId, [data]))[0];
        }
        data.items = await window.ChatE2EE.rows('direct', this.peerId, data.items);
        return data;
    }

    page(cursor, path = '/history') {
        if (!cursor) return this.read(path);
        const query = new URLSearchParams({ before: cursor.timestamp, beforeId: cursor._id });
        return this.read(path + '?' + query);
    }

    // Redis can lose a notification even though this browser's SSE connection is fine.
    // Always check the head and rotate through at most one older, already loaded page.
    verify() {
        return this.enqueue(async () => {
            if (document.hidden) return;
            const head = await this.verifyPage(null);
            if (this.abort.signal.aborted || document.hidden) return;
            const next = this.checkBefore;
            if (!head) this.checkBefore = null;
            else this.checkBefore = await this.verifyPage(next && this.compare(next, head) < 0 ? next : head);
        });
    }

    async verifyPage(before) {
        let page = await this.page(before, '/revisions');
        if (this.abort.signal.aborted || document.hidden) return null;
        const present = new Set(page.items.map(row => row._id));
        const inRange = row => (!before || this.compare(row, before) < 0) &&
            (!page.hasMore || this.compare(row, page.items[0]) >= 0);
        const changed = page.items.some(row => {
            if (!this.older.hidden && this.cursor && this.compare(row, this.cursor) < 0) return false;
            const entry = this.entries.get(row._id);
            return !entry || (entry.row.revision ?? 0) !== (row.revision ?? 0);
        });
        if (changed || [...this.entries.values()].some(({ row }) => inRange(row) && !present.has(row._id))) {
            // Use the range from the full read, since another write may have moved
            // the lower boundary between the projection and this request.
            page = await this.page(before);
            if (this.abort.signal.aborted) return null;
            this.apply(page.items, inRange);
            if (!this.cursor || !page.hasMore || this.compare(page.items[0], this.cursor) <= 0) {
                this.cursor = page.items[0] || before;
                this.older.hidden = !page.hasMore;
            }
        }
        return page.hasMore && this.cursor && this.compare(page.items[0], this.cursor) > 0
            ? page.items[0] : null;
    }

    // Initial load, recovery after a disconnect, or explicit refresh. Reconcile
    // the already loaded range too, including removals missed while offline.
    refresh() {
        return this.enqueue(async () => {
            const boundary = this.cursor;
            // After a long absence, restore the loaded window plus at most one
            // new page. Deeper backlog remains reachable with the older button.
            const maxPages = Math.ceil(this.entries.size / 50) + 1;
            let pages = 0;
            const rows = [];
            let page;
            do {
                page = await this.page(rows[0]);
                pages++;
                if (this.abort.signal.aborted) return;
                rows.unshift(...page.items);
            } while (pages < maxPages && boundary && page.hasMore && page.items.length && this.compare(rows[0], boundary) > 0);
            // A partially overlapping page must not grow the window on every reconnect.
            if (boundary && rows.length > 50) {
                const keep = rows.findIndex(row => this.compare(row, boundary) >= 0);
                if (keep > 0) {
                    rows.splice(0, Math.min(keep, rows.length - 50));
                    page.hasMore = true;
                }
            }
            this.cursor = rows[0] || null;
            this.checkBefore = null;
            this.older.hidden = !page.hasMore;
            this.apply(rows, () => true);
        });
    }

    loadOlder() {
        if (this.older.disabled || this.older.hidden) return;
        this.older.disabled = true;
        return this.enqueue(async () => {
            try {
                if (!this.cursor) return;
                const page = await this.page(this.cursor);
                if (this.abort.signal.aborted) return;
                this.cursor = page.items[0] || this.cursor;
                this.older.hidden = !page.hasMore;
                this.apply(page.items, null, true);
            } finally {
                if (!this.abort.signal.aborted) this.older.disabled = false;
            }
        });
    }

    update(id, onlyIfMissing = false) {
        return this.enqueue(async () => {
            if (onlyIfMissing && this.entries.has(id)) return;
            const row = await this.read('/messages/' + encodeURIComponent(id), true);
            if (this.abort.signal.aborted) return;
            if (!row) {
                this.entries.get(id)?.node.remove();
                this.entries.delete(id);
                this.apply([]);
                return;
            }
            // An edit to a message outside the loaded window must not create
            // a gap between that message and the oldest visible one.
            if (!this.older.hidden && this.cursor && this.compare(row, this.cursor) < 0) return;
            if (!this.cursor || this.compare(row, this.cursor) < 0) this.cursor = row;
            this.apply([row]);
        });
    }

    compare(a, b) {
        if (a.timestamp !== b.timestamp) return a.timestamp < b.timestamp ? -1 : 1;
        return a._id < b._id ? -1 : a._id > b._id ? 1 : 0;
    }

    apply(rows, replace = null, prepend = false) {
        clearTimeout(this.expiry);
        const now = Date.now();
        const expires = row => row.expires_at ? new Date(row.expires_at).getTime() : Infinity;
        rows = rows.filter(row => expires(row) > now);
        let nextExpiry = Infinity;
        for (const [id, entry] of this.entries) {
            if (expires(entry.row) > now) continue;
            entry.node.remove();
            this.entries.delete(id);
        }
        const box = this.container;
        const follow = !prepend && box.scrollHeight - box.clientHeight - box.scrollTop < 48;
        const anchor = prepend && box.firstElementChild;
        const offset = anchor && anchor.getBoundingClientRect().top;
        if (replace) {
            const present = new Set(rows.map(row => row._id));
            for (const [id, entry] of this.entries) {
                if (!replace(entry.row) || present.has(id)) continue;
                entry.node.remove();
                this.entries.delete(id);
            }
        }
        for (const row of rows) {
            const html = this.renderBubble(row);
            const current = this.entries.get(row._id);
            if (current?.html === html) {
                current.row = row;
                continue;
            }
            const template = document.createElement('template');
            template.innerHTML = html;
            const node = template.content.firstElementChild;
            if (current) current.node.replaceWith(node);
            this.entries.set(row._id, { row, node, html });
        }
        // Leave unchanged nodes in place so playing media keeps its state.
        const sorted = [...this.entries.values()].sort((a, b) => this.compare(a.row, b.row));
        let next = null;
        for (let i = sorted.length - 1; i >= 0; i--) {
            const { node } = sorted[i];
            nextExpiry = Math.min(nextExpiry, expires(sorted[i].row));
            if (node.parentNode !== box || node.nextSibling !== next) box.insertBefore(node, next);
            next = node;
        }
        this.onRender?.(sorted);
        if (Number.isFinite(nextExpiry)) {
            this.expiry = setTimeout(() => {
                if (!this.abort.signal.aborted) this.apply([]);
            }, Math.max(0, nextExpiry - Date.now()));
        }
        if (anchor) box.scrollTop += anchor.getBoundingClientRect().top - offset;
        else if (follow) box.scrollTop = box.scrollHeight;
    }
};
