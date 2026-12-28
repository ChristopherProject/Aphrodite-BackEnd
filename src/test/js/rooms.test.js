const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');
const { setImmediate: settle } = require('node:timers/promises');

const source = readFileSync(join(__dirname, '../../main/resources/static/js/groups.js'), 'utf8');

class Control extends EventTarget {
    dataset = {};
    classList = new Set();
    value = '';
    children = [];
    hidden = true;
    scrollTop = 0;
    scrollHeight = 0;
    clientHeight = 100;
    nodes = {};
    constructor() { super(); this.classList.remove = this.classList.delete; }
    querySelector(selector) { return this.nodes[selector] ??= new Control(); }
    setAttribute(key, value) { this[key] = value; }
    removeAttribute(key) { delete this[key]; }
    append(...items) { this.children.push(...items); }
    replaceChildren(...items) { this.children = items; }
    scrollIntoView() { this.scrolled = true; }
    closest() { return this; }
    remove() { this.removed = true; }
    close() { this.open = false; this.dispatchEvent(new Event('close')); }
    showModal() { this.open = true; }
    focus() {}
    click() { this.dispatchEvent(new Event('click')); }
}

function client(channel, search = '?room=g') {
    const nodes = {};
    const get = id => nodes[id] ??= new Control();
    const opener = new Control();
    opener.dataset = { groupId: 'g', roomOwner: 'alice' };
    get('roomIndex').querySelector('.contact-list').querySelectorAll = () => [opener];
    get('newGroupForm').dataset.isChannel = String(channel);
    const document = Object.assign(new EventTarget(), {
        getElementById: get, documentElement: { lang: 'it' }
    });
    const data = { canWrite: !channel, memberCount: 2, items: [], authors: { alice: 'Alice' } };
    const calls = [], writes = [], sealed = [];
    const people = {
        lookup: () => () => {},
        element: (_tag, cls, text) => Object.assign(new Control(), { className: cls, textContent: text }),
        async request(path, options) {
            calls.push([path, options?.method]);
            if (options?.method === 'POST') writes.push({path, body:options.body});
            if (path.includes('/history')) return { ...data, items: data.items.slice() };
            if (path.endsWith('/members')) return [{ userId:'bob', username:'Bob' }, {userId:'alice', username:'Alice'}];
            if (path.startsWith('/web/groups?')) return [{ group_id: 'g', name: 'Group', member_count: 2, owner_id: 'alice' }];
            return { ok: true };
        }
    };
    const e2ee = {
        async rows(kind, target, items) {
            assert.equal(kind, 'group');
            assert.equal(target, 'g');
            return items.map(row => row.message === 'e2e1:opaque' ? {...row, encrypted:true, message:'Decoded'} : row);
        },
        async seal(kind, target, payload) {
            sealed.push([kind, target, payload.text]);
            return 'e2e1:opaque';
        }
    };
    const window = { AphroditePeople: people, t: key => key, APHRODITE: { meId: 'bob' }, ChatE2EE:e2ee };
    const tasks = new Map();
    function setTimeout(fn, ms) { tasks.set(fn, ms); return fn; }
    async function flush() {
        for (const [fn, ms] of [...tasks]) {
            if (ms > 500) continue;
            tasks.delete(fn);
            fn();
        }
        await settle();
    }
    const change = (room_id, roster = false) => document.dispatchEvent(
        Object.assign(new Event('aphrodite-room-changed'), { detail: { room_id, roster } }));
    vm.runInNewContext(source, {
        document, window, AbortController, URLSearchParams, location: { search }, history: { replaceState() {} },
        setTimeout, clearTimeout: fn => tasks.delete(fn)
    });
    return { data, calls, get, opener, change, flush, e2ee, writes, sealed };
}

const post = { _id: 'p', from: 'alice', message: 'Hello', timestamp: '2026-01-01 10:00:00' };

async function submit(ui, text) {
    ui.get('roomMessage').value = text;
    ui.get('roomComposer').dispatchEvent(new Event('submit'));
    await settle();
}

test('group sends sealed text and mention IDs, opening the result on the device', async () => {
    const ui = client(false);
    await settle();
    const text = '@Alice @Alice and @Bob, good morning!';
    ui.data.items.push({...post, message:'e2e1:opaque'});
    await submit(ui, text);
    assert.deepEqual(ui.sealed, [['group', 'g', text]]);
    assert.equal(ui.writes.length, 1);
    assert.equal(ui.writes[0].path, '/web/groups/g/send');
    assert.deepEqual([...ui.writes[0].body], [['message','e2e1:opaque'],['mentions','alice']]);
    assert.equal(ui.get('roomMessages').children[0].children[1].textContent, 'Decoded');
    assert.ok(!ui.get('roomMessages').children[0].children.some(c => c.className.includes('room-legacy')));
});

test('a missing recipient key leaves the draft in place and never posts plaintext', async () => {
    const ui = client(false);
    await settle();
    ui.e2ee.seal = async () => { throw new Error('Keys unavailable'); };
    await submit(ui, 'Keep this on the device');
    assert.equal(ui.writes.length, 0);
    assert.equal(ui.get('roomMessage').value, 'Keep this on the device');
    assert.equal(ui.get('roomStatus').dataset.key, 'ui.chat.send_failed');
});

test('broadcast channels retain their existing sender and never invoke group encryption', async () => {
    const ui = client(true);
    await settle();
    ui.data.canWrite = true;
    ui.change('g', true);
    await ui.flush();
    await submit(ui, 'Announcement');
    assert.deepEqual(ui.sealed, []);
    assert.deepEqual([...ui.writes[0].body], [['message','Announcement']]);
});

test('only active group events load history, coalescing bursts and dropping call state on leave', async () => {
    const ui = client(false);
    await settle();
    assert.equal(ui.get('roomCall').dataset.roomId, 'g');
    ui.data.items.push(post);
    ui.change('another');
    await ui.flush();
    assert.equal(ui.calls.length, 1);
    for (let i = 0; i < 10; i++) ui.change('g');
    await ui.flush();
    assert.equal(ui.calls.length, 2);
    const received = ui.get('roomMessages').children[0];
    assert.equal(received.dataset.messageId, 'p');
    assert.ok(received.children.some(c => c.textContent.includes('Prima della cifratura end-to-end')));
    assert.equal(received.children.at(-1).dataset.reportContext, 'g');
    ui.get('roomMembers').click();
    await settle();
    assert.equal(ui.get('roomLeave').hidden, false);
    ui.get('roomLeave').click();
    ui.get('leaveConfirm').click();
    await settle();
    assert.deepEqual(ui.calls.at(-1), ['/web/groups/g/membership', 'DELETE']);
    assert.equal(ui.get('roomPane').hidden, true);
    assert.equal(ui.get('roomCall').dataset.roomId, undefined);
    assert.equal(ui.opener.removed, true);
});

test('channels update read-only access live and retain search position until returning to latest', async () => {
    const ui = client(true, '?room=g&messageId=p');
    await settle();
    assert.equal(ui.calls[0][0], '/web/groups/g/history?messageId=p');
    assert.equal(ui.get('roomCall').hidden, true);
    assert.equal(ui.get('roomComposer').hidden, true);
    assert.equal(ui.get('roomLatest').hidden, false);
    ui.data.canWrite = true;
    ui.data.items.push(post);
    ui.change('g', true);
    await ui.flush();
    assert.equal(ui.get('roomComposer').hidden, false);
    assert.equal(ui.get('roomMessages').children.length, 0);
    ui.get('roomLatest').click();
    await settle();
    assert.equal(ui.get('roomMessages').children.length, 1);
    assert.equal(ui.get('roomLatest').hidden, true);
});
