const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = name => readFileSync(join(__dirname, '../../main/resources/static/js', name), 'utf8');
const settle = () => new Promise(resolve => setImmediate(resolve));
const row = id => ({ _id: String(id), from: 'bob', message: 'text ' + id, timestamp: '2026-12-23 09:00:00' });

// Keep the DOM stub small. Each bubble has a fixed height and an identity so
// these tests catch full re-renders, duplicated rows and scroll jumps.
function client(respond) {
    const elements = {};
    const events = {};
    const requests = [];
    const timers = new Set();
    function element(id) {
        return {
            value: '', dataset: {}, hidden: true, classList: { add() {}, remove() {}, toggle() {} },
            addEventListener(type, fn) { (events[id + ':' + type] ??= []).push(fn); },
            appendChild() {}, querySelector() { return null; },
            children: [], scrollTop: 0, clientHeight: 100,
            get scrollHeight() { return this.children.length * 20; },
            get firstElementChild() { return this.children[0]; },
            replaceChildren() { this.children = []; this.scrollTop = 0; },
            insertBefore(node, next) {
                node.remove();
                this.children.splice(next ? this.children.indexOf(next) : this.children.length, 0, node);
                node.parentNode = this;
            },
            set innerHTML(html) {
                if (id !== 'template') return;
                const node = {
                    html,
                    get nextSibling() {
                        const siblings = this.parentNode.children;
                        return siblings[siblings.indexOf(this) + 1] || null;
                    },
                    getBoundingClientRect() {
                        return { top: this.parentNode.children.indexOf(this) * 20 - this.parentNode.scrollTop };
                    },
                    remove() {
                        if (!this.parentNode) return;
                        const siblings = this.parentNode.children;
                        siblings.splice(siblings.indexOf(this), 1);
                        this.parentNode = null;
                    },
                    replaceWith(next) { this.parentNode.insertBefore(next, this); this.remove(); }
                };
                this.content = { firstElementChild: node };
            }
        };
    }
    const document = Object.assign(element('document'), {
        hidden: false, body: element('body'), createElement: element, querySelectorAll: () => [],
        getElementById: id => elements[id] ??= element(id)
    });
    const window = { APHRODITE: { meId: 'alice' }, t: key => key, formatLastSeen: () => 'now' };
    window.ChatE2EE = {
        rows: async (_kind, _peer, rows) => rows,
        seal: async (_kind, peer) => 'e2e1:sealed-for-' + peer
    };
    const ctx = vm.createContext({
        document, window, AbortController, URLSearchParams, console,
        SecretChat: { init: async () => ({}) },
        setTimeout: fn => { timers.add(fn); return fn; }, clearTimeout: fn => timers.delete(fn),
        setInterval() { throw new Error('Unexpected recurring chat poll'); },
        async fetch(url, opts) {
            if (url === '/web/stickers') return Response.json([]);
            if (url.endsWith('/status')) return Response.json({});
            requests.push(url);
            return respond(url, opts);
        }
    });
    for (const file of ['chat-history.js', 'chat.js']) vm.runInContext(source(file), ctx);
    function fire(name, event) { return Promise.all(events[name].map(fn => fn(event))); }
    function select(userId) {
        const contact = Object.assign(element('contact'), { dataset: { userId, username: userId } });
        return fire('chatList:click', { target: { closest: () => contact } });
    }
    fire('document:aphrodite-connected');
    function tick() {
        assert.equal(timers.size, 1);
        const [run] = timers;
        timers.delete(run);
        return run();
    }
    return { ...elements, window, document, requests, timers, tick, select, fire, send: () => fire('sendBtn:click') };
}

test('an import refreshes an open direct conversation without discarding the draft', async () => {
    let text = 'Unavailable';
    const ui = client(() => Response.json({items:[{...row(1), message:text}], hasMore:false}));
    await ui.select('bob');
    await settle();
    assert.match(ui.messages.firstElementChild.html, /Unavailable/);
    ui.messageInput.value = 'in progress';
    text = 'History restored';
    await ui.fire('document:chat-history-restored');
    await settle();
    assert.match(ui.messages.firstElementChild.html, /History restored/);
    assert.equal(ui.messageInput.value, 'in progress');
});

test('SSE reads one changed row, preserves scroll and handles edits and deletes', async () => {
    const items = Array.from({ length: 50 }, (_, i) => row(100 + i));
    let change = row(150);
    const ui = client(url => url.endsWith('/history') ? Response.json({ items, hasMore: true })
        : change ? Response.json(change) : new Response(null, { status: 404 }));
    await ui.select('bob');
    await settle();
    const box = ui.messages;
    assert.equal(box.children.length, 50);
    box.scrollTop = 100;
    const original = box.firstElementChild;
    const detail = { from: 'bob', to: 'alice', message_id: '150' };
    await ui.fire('document:aphrodite-new-message', { detail });
    await settle();
    assert.deepEqual(ui.requests, ['/web/chat/bob/history', '/web/chat/bob/messages/150']);
    assert.equal(box.children.length, 51);
    assert.equal(box.scrollTop, 100);
    change.message = 'edited';
    await ui.fire('document:aphrodite-message-changed', { detail });
    await settle();
    assert.match(box.children.at(-1).html, /edited/);
    change = null;
    await ui.fire('document:aphrodite-message-changed', { detail });
    await settle();
    assert.equal(box.children.length, 50);
    assert.equal(box.firstElementChild, original);
    assert.equal(ui.timers.size, 1, 'a single revision check stays armed while connected');
});

test('older page uses both cursor fields and keeps its anchor, reconnect reconciles a deletion', async () => {
    let first = [row(3), row(4)];
    const ui = client(url => Response.json(url.includes('?')
        ? { items: [row(1), row(2)], hasMore: false } : { items: first, hasMore: true }));
    await ui.select('bob');
    await settle();
    ui.messages.scrollTop = 0;
    await ui.olderMessages.onclick();
    const query = new URL(ui.requests[1], 'https://example.test').searchParams;
    assert.equal(query.get('before'), row(3).timestamp);
    assert.equal(query.get('beforeId'), '3');
    assert.equal(ui.messages.scrollTop, 40);
    assert.equal(ui.messages.children.length, 4);
    assert.equal(ui.olderMessages.hidden, true);
    await ui.fire('document:aphrodite-disconnected');
    assert.equal(ui.timers.size, 1);
    first = [row(4)];
    await ui.fire('document:aphrodite-connected');
    await settle();
    assert.equal(ui.timers.size, 1, 'reconnection replaces the fallback timer');
    assert.equal(ui.messages.children.length, 3);
    assert.match(ui.messages.children.at(-1).html, /text 4/);
});

test('failed sends preserve drafts and late success never clears a new draft', async () => {
    let resolveSend;
    const ui = client(url => url.endsWith('/send') ? new Promise(resolve => { resolveSend = resolve; })
        : url.endsWith('/history') ? Response.json({ items: [], hasMore: false }) : Response.json(row(1)));
    await ui.select('bob');
    await settle();
    ui.messageInput.value = 'draft';
    const failed = ui.send();
    await settle();
    resolveSend(Response.json({ ok: false }));
    await failed;
    assert.equal(ui.messageInput.value, 'draft');
    assert.equal(ui.chatStatus.hidden, false);
    const success = ui.send();
    await settle();
    await ui.send();
    ui.messageInput.value = 'next';
    resolveSend(Response.json({ ok: true, message_id: '1' }));
    await success;
    assert.equal(ui.requests.filter(url => url.endsWith('/send')).length, 2);
    assert.equal(ui.messageInput.value, 'next');
    await ui.select('other');
    assert.equal(ui.messageInput.value, '');
    await ui.select('bob');
    assert.equal(ui.messageInput.value, 'next');
});

test('a late response from the previous peer cannot overwrite the active chat', async () => {
    let release;
    const ui = client(url => url.includes('/bob/') ? new Promise(resolve => { release = resolve; })
        : Response.json({ items: [row(2)], hasMore: false }));
    await ui.select('bob');
    await ui.select('other');
    await settle();
    release(Response.json({ items: [row(1)], hasMore: false }));
    await settle();
    assert.equal(ui.messages.children.length, 1);
    assert.match(ui.messages.firstElementChild.html, /text 2/);
});

test('a missing encryption provider never falls back to sending a readable message', async () => {
    const ui = client(() => Response.json({items:[], hasMore:false}));
    await ui.select('bob');
    await settle();
    delete ui.window.ChatE2EE;
    ui.messageInput.value = 'Keep this draft';
    await ui.send();
    assert.equal(ui.messageInput.value, 'Keep this draft');
    assert.equal(ui.requests.some(url => url.endsWith('/send')), false);
    assert.equal(ui.chatStatus.hidden, false);
});

test('history and SSE updates open envelopes on the device without auto-loading encrypted text URLs', async () => {
    const initial = {...row(1), message:'e2e1:one'};
    const update = {...row(1), message:'e2e1:two', revision:1};
    const ui = client(url => Response.json(url.endsWith('/history') ? {items:[initial], hasMore:false} : update));
    const opened = [];
    ui.window.ChatE2EE.rows = async (kind, peer, rows) => {
        opened.push([kind, peer, rows[0].message]);
        return rows.map(item => ({...item, encrypted:true, message:'https://fixture.invalid/photo.jpg'}));
    };
    await ui.select('bob');
    await settle();
    await ui.fire('document:aphrodite-message-changed', {detail:{from:'bob', to:'alice', message_id:'1'}});
    await settle();
    assert.deepEqual(opened, [['direct','bob','e2e1:one'], ['direct','bob','e2e1:two']]);
    assert.match(ui.messages.firstElementChild.html, /fixture.invalid\/photo.jpg/);
    assert.doesNotMatch(ui.messages.firstElementChild.html, /<img|e2e1:|pre-E2EE/);
});

test('a live SSE stream can miss inserts, edits and deletes without requiring a reconnect', async () => {
    let items = [row(1)];
    const ui = client(url => {
        if (url.endsWith('/revisions')) {
            return Response.json({ items: items.map(({ _id, revision, timestamp }) => ({ _id, revision, timestamp })), hasMore: false });
        }
        return Response.json({ items, hasMore: false });
    });
    await ui.select('bob');
    await settle();
    await ui.tick();
    assert.deepEqual(ui.requests, ['/web/chat/bob/history', '/web/chat/bob/revisions']);
    items.push(row(2));
    await ui.tick();
    assert.equal(ui.messages.children.length, 2);
    items[0] = { ...row(1), revision: 1, message: 'corrected' };
    await ui.tick();
    assert.match(ui.messages.firstElementChild.html, /corrected/);
    items[0].revision = 2; // E.g. a reply which leaves the rendered bubble identical.
    await ui.tick();
    items = [items[0]];
    await ui.tick();
    assert.equal(ui.messages.children.length, 1);
    await ui.tick();
    assert.equal(ui.requests.at(-1), '/web/chat/bob/revisions');
    assert.equal(ui.requests.filter(url => url.endsWith('/history')).length, 5);
    items = [];
    await ui.tick();
    assert.equal(ui.messages.children.length, 0);
});

test('only a divergent older page reloads, preserving the newest bubble', async () => {
    const head = Array.from({ length: 50 }, (_, i) => row(150 + i));
    let previous = [row(149)];
    const ui = client(url => {
        const cursor = new URL(url, 'https://example.test').searchParams.get('beforeId');
        return Response.json(cursor ? { items: previous, hasMore: false } : { items: head, hasMore: true });
    });
    await ui.select('bob');
    await settle();
    await ui.olderMessages.onclick();
    const latest = ui.messages.children.at(-1);
    previous = [{ ...row(149), revision: 2, message: 'older edit' }];
    await ui.tick();
    assert.match(ui.messages.firstElementChild.html, /older edit/);
    assert.equal(ui.messages.children.at(-1), latest);
    assert.equal(ui.requests.filter(url => url.endsWith('/history')).length, 1);
    assert.match(ui.requests.at(-1), /history\?.*beforeId=150/);
    previous = [];
    await ui.tick();
    assert.equal(ui.messages.children.length, 50);
});

test('revision checks await completion, pause in background and cancel on conversation change', async () => {
    let release, signal;
    const ui = client((url, opts) => {
        if (url.includes('/bob/revisions')) {
            signal = opts.signal;
            return new Promise(resolve => { release = resolve; });
        }
        return Response.json({ items: [], hasMore: false });
    });
    await ui.select('bob');
    await settle();
    const pending = ui.tick();
    await settle();
    assert.equal(ui.timers.size, 0);
    await ui.select('other');
    assert.equal(signal.aborted, true);
    release(Response.json({ items: [row(1)], hasMore: false }));
    await pending;
    assert.equal(ui.timers.size, 1);
    assert.equal(ui.requests.filter(url => url === '/web/chat/bob/history').length, 1);
    ui.document.hidden = true;
    await ui.fire('document:visibilitychange');
    assert.equal(ui.timers.size, 0);
    ui.document.hidden = false;
    await ui.fire('document:visibilitychange');
    await settle();
    await ui.tick();
    assert.equal(ui.requests.at(-1), '/web/chat/other/revisions');
});

test('a long disconnect does not eagerly read the whole backlog', async () => {
    let last = 149;
    const ui = client(url => {
        const before = new URL(url, 'https://example.test').searchParams.get('beforeId');
        const end = before ? Number(before) - 1 : last;
        const items = Array.from({ length: 50 }, (_, i) => row(end - 49 + i));
        return Response.json({ items, hasMore: end > 149 });
    });
    await ui.select('bob');
    await settle();
    last = 999;
    await ui.fire('document:aphrodite-connected');
    await settle();
    assert.equal(ui.requests.length, 3, 'initial page and two recovery pages');
    assert.equal(ui.messages.children.length, 100);
    assert.equal(ui.olderMessages.hidden, false);
    await ui.olderMessages.onclick();
    assert.match(ui.messages.firstElementChild.html, /text 850/);
});

test('quoted replies and reaction counts survive a full history render', async () => {
    const message = {
        ...row(2),
        reply_to: { ...row(1), message: 'A <quiet> day' },
        reactions: { alice: '👍', bob: '👍' }
    };
    const ui = client(() => Response.json({ items: [message], hasMore: false }));
    await ui.select('bob');
    await settle();
    assert.equal(ui.messages.children.length, 1);
    const html = ui.messages.children[0].html;
    assert.match(html, /<blockquote>.*A &lt;quiet&gt; day<\/blockquote>/);
    assert.match(html, /class="reaction-bar"[\s\S]*?aria-pressed="true">👍 2<\/button>/);
});

test('expired messages disappear locally and closing a chat cancels expiry timers', async () => {
    const first = { ...row(1), expires_at: new Date(0).toISOString() };
    const second = { ...row(2), expires_at: new Date(Date.now() + 2000).toISOString() };
    const ui = client(() => Response.json({ items: [first, second], hasMore: false }));
    await ui.select('bob');
    await settle();
    assert.equal(ui.messages.children.length, 1);
    assert.match(ui.messages.children[0].html, /chat-expiry/);
    assert.doesNotMatch(ui.messages.children[0].html, /data-action="(reply|forward)"/);
    await ui.fire('backToList:click');
    assert.equal(ui.timers.size, 0);
    assert.equal(ui.messages.children.length, 0);
});

test('a document links only to an authenticated download and escapes its display name', async () => {
    const item = { ...row(4), message: 'notes <b>.pdf', document_size: 4 };
    const ui = client(() => Response.json({ items: [item], hasMore: false }));
    await ui.select('bob');
    await settle();
    const html = ui.messages.children[0].html;
    assert.match(html, /download href="\/web\/chat\/document\/4"/);
    assert.match(html, /notes &lt;b&gt;.pdf/);
    assert.match(html, /pre-E2EE/);
    assert.doesNotMatch(html, /data-action="forward"/);
});
