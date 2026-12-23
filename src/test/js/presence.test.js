const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = name => readFileSync(join(__dirname, '../../main/resources/static/js', name), 'utf8');
const settle = () => new Promise(resolve => setImmediate(resolve));

test('200 contacts and the active header share a single, visibility-aware presence refresh', async () => {
    const element = () => Object.assign(new EventTarget(), {
        dataset: {}, classList: { add() {}, toggle() {} },
        appendChild() {}, replaceChildren() {}, querySelector() { return null; }
    });
    const contacts = Array.from({ length: 200 }, (_, id) => Object.assign(element(), {
        dataset: { statusFor: String(id) }
    }));
    const nodes = {};
    const document = Object.assign(new EventTarget(), {
        cookie: '', hidden: false, body: element(), createElement: element,
        getElementById: id => nodes[id] ??= element(),
        querySelectorAll: selector => selector.includes('data-status-for') ? contacts : []
    });
    const calls = [];
    const timers = new Map();
    const window = {
        APHRODITE: { meId: 'me' },
        DirectHistory: class { refresh() {} close() {} verify() {} }
    };
    const context = vm.createContext({
        document, window, Event, AbortController, console,
        SecretChat: { init: async () => ({}) },
        setTimeout(fn, delay) { timers.set(fn, delay); return fn; },
        clearTimeout(fn) { timers.delete(fn); },
        async fetch(url, options) {
            if (url.startsWith('/web/i18n/')) return Response.json({ 'ui.time.now': 'Online', 'ui.time.private': 'Hidden' });
            if (url === '/web/stickers') return Response.json([]);
            return new Promise(resolve => calls.push({ url, signal: options.signal, resolve }));
        }
    });
    vm.runInContext(source('i18n.js'), context);
    await settle(); // A cached i18n bundle can arrive before chat.js is evaluated.
    vm.runInContext(source('chat.js'), context);
    document.dispatchEvent(new Event('aphrodite-connected'));
    assert.deepEqual(calls.map(c => c.url), ['/web/user/statuses']);
    assert.equal(timers.size, 0);
    calls[0].resolve(Response.json({ 0: { is_online: true }, 1: { is_online: false, last_seen: 'private' } }));
    await settle();
    assert.equal(contacts[0].textContent, 'Online');
    assert.equal(contacts[1].textContent, 'Hidden');
    assert.equal(contacts[2].textContent, '');
    assert.deepEqual([...timers.values()], [30000]);

    nodes.chatList.closest = () => Object.assign(element(), { dataset: { userId: '1', username: 'Alice' } });
    nodes.chatList.dispatchEvent(new Event('click'));
    assert.equal(nodes.activeStatus.textContent, 'Hidden');
    assert.equal(calls.length, 1);

    const presenceTimers = () => [...timers.keys()].filter(fn => timers.get(fn) === 30000);
    const [tick] = presenceTimers();
    timers.delete(tick);
    tick();
    assert.equal(presenceTimers().length, 0, 'next refresh waits for the current one');
    document.hidden = true;
    document.dispatchEvent(new Event('visibilitychange'));
    assert.equal(calls[1].signal.aborted, true);
    assert.equal(timers.size, 0);
    document.hidden = false;
    document.dispatchEvent(new Event('visibilitychange'));
    assert.equal(calls.length, 3);
    calls[2].resolve(Response.json({ 1: { is_online: true } }));
    await settle();
    calls[1].resolve(Response.json({}));
    await settle();
    assert.equal(contacts[1].textContent, 'Online');
    assert.equal(nodes.activeStatus.textContent, 'Online');
    assert.equal(presenceTimers().length, 1);
    assert.equal(timers.size, 2, 'one presence refresh and one active chat revision check');
});
