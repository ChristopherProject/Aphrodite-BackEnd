// One ordered stream of reads per open conversation. A late response cannot
// overwrite a newer edit or render into another conversation.
window.DirectHistory = class DirectHistory {
    constructor(peerId, container, older, renderBubble, onError) {
        this.base = '/web/chat/' + encodeURIComponent(peerId);
        this.container = container;
        this.older = older;
        this.renderBubble = renderBubble;
        this.onError = onError;
        this.abort = new AbortController();
        this.entries = new Map();
        this.queue = Promise.resolve();
        this.cursor = null;
        this.older.onclick = () => this.loadOlder();
    }

    close() {
        this.abort.abort();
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
        return res.json();
    }

    page(cursor) {
        if (!cursor) return this.read('/history');
        const query = new URLSearchParams({ before: cursor.timestamp, beforeId: cursor._id });
        return this.read('/history?' + query);
    }

    // Initial load, recovery after a disconnect, or explicit refresh. Reconcile
    // the already loaded range too, including removals missed while offline.
    refresh() {
        return this.enqueue(async () => {
            const boundary = this.cursor;
            const rows = [];
            let page;
            do {
                page = await this.page(rows[0]);
                if (this.abort.signal.aborted) return;
                rows.unshift(...page.items);
            } while (boundary && page.hasMore && page.items.length && this.compare(rows[0], boundary) > 0);
            // A partially overlapping page must not grow the window on every reconnect.
            if (boundary && rows.length > 50) {
                const keep = rows.findIndex(row => this.compare(row, boundary) >= 0);
                if (keep > 0) {
                    rows.splice(0, Math.min(keep, rows.length - 50));
                    page.hasMore = true;
                }
            }
            this.cursor = rows[0] || null;
            this.older.hidden = !page.hasMore;
            this.apply(rows, true);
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
                this.apply(page.items, false, true);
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
                return;
            }
            // An edit to a message outside the loaded window must not create
            // a gap between that message and the oldest visible one.
            if (!this.older.hidden && this.cursor && this.compare(row, this.cursor) < 0) return;
            this.apply([row]);
        });
    }

    compare(a, b) {
        if (a.timestamp !== b.timestamp) return a.timestamp < b.timestamp ? -1 : 1;
        return a._id < b._id ? -1 : a._id > b._id ? 1 : 0;
    }

    apply(rows, replace = false, prepend = false) {
        const box = this.container;
        const follow = !prepend && box.scrollHeight - box.clientHeight - box.scrollTop < 48;
        const anchor = prepend && box.firstElementChild;
        const offset = anchor && anchor.getBoundingClientRect().top;
        if (replace) {
            const present = new Set(rows.map(row => row._id));
            for (const [id, entry] of this.entries) {
                if (present.has(id)) continue;
                entry.node.remove();
                this.entries.delete(id);
            }
        }
        for (const row of rows) {
            const html = this.renderBubble(row);
            const current = this.entries.get(row._id);
            if (current?.html === html) continue;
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
            if (node.parentNode !== box || node.nextSibling !== next) box.insertBefore(node, next);
            next = node;
        }
        if (anchor) box.scrollTop += anchor.getBoundingClientRect().top - offset;
        else if (follow) box.scrollTop = box.scrollHeight;
    }
};
