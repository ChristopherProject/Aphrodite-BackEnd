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

const dictionary = lang => new Map(readFileSync(join(__dirname, '../../main/resources/i18n/messages_' + lang + '.properties'), 'utf8')
    .split(/\r?\n/).filter(line => line.startsWith('ui.garden.ice')).map(line => line.split('=')));
const iceLabels = dictionary('it');
function client(channel, search = '?room=g', meeting = {}, clock = Date) {
    const nodes = {};
    const get = id => nodes[id] ??= new Control();
    const opener = new Control();
    opener.dataset = { groupId: 'g', roomOwner: 'alice', meetingStart:meeting.meeting_start,
        meetingEnd:meeting.meeting_end, meetingTopic:meeting.meeting_topic, meetingCancelled:String(!!meeting.meeting_cancelled) };
    get('roomIndex').querySelector('.contact-list').querySelectorAll = () => [opener];
    get('newGroupForm').dataset.isChannel = String(channel);
    const document = Object.assign(new EventTarget(), {
        getElementById: get, documentElement: { lang: 'it' }
    });
    const data = { canWrite: !channel, memberCount: 2, items: [], authors: { alice: 'Alice' } };
    const calls = [], writes = [], sealed = [], failures = [], prompts = [];
    const people = {
        lookup: () => () => {},
        element: (_tag, cls, text) => Object.assign(new Control(), { className: cls, textContent: text }),
        async request(path, options) {
            calls.push([path, options?.method]);
            if (options?.method === 'POST') {
                writes.push({path, body:options.body});
                if (failures.length) throw failures.shift();
            }
            if (path.includes('/history')) return { ...data, items: data.items.slice() };
            if (path.endsWith('/members')) return [{ userId:'bob', username:'Bob' }, {userId:'alice', username:'Alice'}];
            if (path.startsWith('/web/groups?')) return [{ group_id: 'g', name: 'Group', member_count: 2, owner_id: 'alice', ...meeting }];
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
    const window = { AphroditePeople: people, t: key => iceLabels.get(key) || key, APHRODITE: { meId: 'bob' }, ChatE2EE:e2ee,
        confirm(text) { prompts.push(text); return data.agree; } };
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
        document, window, Event, Date:clock, AbortController, URLSearchParams, location: { search }, history: { replaceState() {} },
        setTimeout, clearTimeout: fn => tasks.delete(fn)
    });
    return { data, calls, get, opener, change, flush, e2ee, writes, sealed, document, failures, prompts };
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

test('a recipient returning during submission allows one approved retry with freshly sealed content', async () => {
    const ui = client(false);
    await settle();
    ui.data.agree = true;
    let generation = 0;
    ui.e2ee.seal = async () => 'e2e1:roster-' + ++generation;
    ui.failures.push({status:409});
    await submit(ui, '@Alice hello');
    assert.equal(ui.prompts.length, 1);
    assert.deepEqual(ui.writes.map(w => w.body.get('message')), ['e2e1:roster-1', 'e2e1:roster-2']);
    assert.deepEqual(ui.writes[1].body.getAll('mentions'), ['alice']);
    assert.equal(ui.get('roomMessage').value, '');

    ui.failures.push({status:409}, {status:409});
    await submit(ui, 'still typing');
    assert.equal(ui.writes.length, 4);
    assert.equal(ui.prompts.length, 2);
    assert.equal(ui.get('roomMessage').value, 'still typing');
});

test('a declined retry or an ambiguous delivery error preserves the draft without a second send', async () => {
    const ui = client(false);
    await settle();
    ui.failures.push({status:409}, new Error('network interrupted'));
    await submit(ui, 'declined');
    assert.equal(ui.writes.length, 1);
    assert.equal(ui.get('roomMessage').value, 'declined');
    ui.data.agree = true;
    await submit(ui, 'interrupted');
    assert.equal(ui.prompts.length, 1);
    assert.equal(ui.writes.length, 2);
    assert.equal(ui.get('roomMessage').value, 'interrupted');
});

test('an archive import refreshes an anchored group message without losing the draft', async () => {
    const ui = client(false, '?room=g&messageId=p');
    await settle();
    ui.get('roomMessage').value = 'keep this';
    ui.data.items.push({...post, message:'e2e1:opaque'});
    ui.document.dispatchEvent(new Event('chat-history-restored'));
    await settle();
    assert.equal(ui.calls.at(-1)[0], '/web/groups/g/history?messageId=p');
    assert.equal(ui.get('roomMessages').children[0].children[1].textContent, 'Decoded');
    assert.equal(ui.get('roomMessage').value, 'keep this');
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

test('Garden icebreakers cover all topics in every locale', () => {
    for (const locale of ['it','en','ru']) {
        const labels = dictionary(locale);
        for (const topic of ['gaming','art','coding','music','film','books','sport','other']) {
            const prompts = [0,1,2].map(n => labels.get('ui.garden.ice.' + topic + '.' + n));
            assert.ok(prompts.every(prompt => prompt?.trim().length > 0));
            assert.equal(new Set(prompts).size, 3);
        }
    }
});

test('meeting prompts cycle locally and only fill empty drafts on request', async () => {
    const meeting = {meeting_start:Date.now(), meeting_end:Date.now()+60000, meeting_topic:'gaming'};
    const ui = client(false, '?room=g', meeting);
    await settle();
    const draft = ui.get('roomMessage'), preview = ui.get('roomIceText');
    let changes = 0;
    draft.addEventListener('input', () => changes++);
    draft.value = 'Already writing';
    ui.get('roomIce').click();
    assert.equal(ui.get('roomIcePanel').hidden, false);
    assert.equal(ui.get('roomIceUse').disabled, true);
    ui.get('roomIceUse').click();
    assert.equal(draft.value,'Already writing');
    for (const i of [0,1,2]) {
        assert.equal(preview.textContent, iceLabels.get('ui.garden.ice.gaming.' + i));
        ui.get('roomIceNext').click();
    }
    assert.equal(preview.textContent, iceLabels.get('ui.garden.ice.gaming.0'));
    assert.equal(changes,0);
    draft.value = '';
    draft.dispatchEvent(new Event('input'));
    assert.equal(ui.get('roomIceUse').disabled, false);
    const chosen = preview.textContent;
    ui.get('roomIceUse').click();
    assert.equal(ui.get('roomIcePanel').hidden, true);
    assert.equal(changes,2);
    assert.equal(draft.value, chosen);
    assert.equal(ui.calls.length,1);
    assert.deepEqual(ui.writes,[]);
    assert.deepEqual(ui.sealed,[]);
    await submit(ui, chosen + ' 🎮');
    assert.deepEqual(ui.sealed,[['group','g',chosen + ' 🎮']]);
    assert.deepEqual([...ui.writes[0].body],[['message','e2e1:opaque']]);
});

test('icebreakers follow the 15 minute check-in boundary, expiration, membership and cancellation', async () => {
    const start = Date.now(), end = start + 900000;
    let now = start - 900100;
    class Clock extends Date { static now() { return now; } }
    const meeting = {meeting_start:start, meeting_end:end, meeting_topic:'art'};
    const ui = client(false, '?room=g', meeting, Clock);
    await settle();
    const toggle = ui.get('roomIce');
    assert.equal(toggle.hidden, true);
    now += 100;
    await ui.flush();
    assert.equal(toggle.hidden, false);
    toggle.click();
    assert.equal(ui.get('roomIceText').textContent,iceLabels.get('ui.garden.ice.art.0'));
    now = end;
    ui.get('roomIceUse').click();
    assert.equal(toggle.hidden, true);
    assert.equal(ui.get('roomMessage').value,'');
    assert.equal(ui.get('roomIcePanel').hidden, true);

    const room = client(false,'?room=g',meeting);
    await settle();
    room.get('roomIce').click();
    room.data.canWrite = false;
    room.change('g');
    await room.flush();
    assert.equal(room.get('roomIce').hidden,true);
    assert.equal(room.get('roomIcePanel').hidden,true);
    room.data.canWrite = true;
    room.change('g');
    await room.flush();
    assert.equal(room.get('roomIce').hidden,false);
    meeting.meeting_cancelled = true;
    room.change('g',true);
    await room.flush();
    assert.equal(room.get('roomIce').hidden,true);
    for (const other of [client(false), client(true,'?room=g',{...meeting,meeting_cancelled:false})]) {
        other.data.canWrite = true;
        other.change('g');
        await other.flush();
        assert.equal(other.get('roomIce').hidden,true);
    }
});
