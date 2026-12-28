const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const src = name => fs.readFileSync(path.join(__dirname, '../../main/resources/static', name), 'utf8');

function worker(windows = []) {
    const listeners = {};
    const notices = [], opened = [], cached = [];
    const self = {
        location: { origin: 'https://app.example.org' },
        addEventListener(type, cb) { listeners[type] = cb; },
        registration: { showNotification: async (name, data) => notices.push({ name, ...data }) },
        clients: { matchAll: async () => windows, openWindow: async url => opened.push(url) }
    };
    const caches = { open: async () => ({ addAll: async urls => cached.push(...urls) }) };
    vm.runInNewContext(src('sw.js'), { self, URL, caches });
    async function fire(type, props = {}) {
        let pending;
        listeners[type]({ ...props, waitUntil(task) { pending = task; } });
        await pending;
    }
    const push = payload => fire('push', { data: { json: () => payload } });
    const click = data => fire('notificationclick', { notification: { data, close() {} } });
    return { notices, opened, cached, fire, push, click };
}

test('push notices contain generic localized labels and open only internal chat links', async () => {
    const sw = worker();
    await sw.push({ kind: 'message', peer: 'alice', lang: 'it', message: 'private' });
    assert.equal(sw.notices[0].body, 'Nuovo messaggio');
    assert.equal(JSON.stringify(sw.notices[0]).includes('private'), false);
    await sw.click(sw.notices[0].data);
    await sw.push({ kind: 'call', lang: 'en' });
    assert.equal(sw.notices[1].body, 'Incoming call');
    await sw.click(sw.notices[1].data);
    await sw.click({ target: 'https://example.net/chat' });
    await sw.click({ target: '/settings' });
    assert.deepEqual(sw.opened, ['https://app.example.org/chat?peer=alice', 'https://app.example.org/chat#calls']);
});

test('sign-in notifications are generic and open only the fixed device history page', async () => {
    const sw = worker();
    await sw.push({kind:'login',lang:'en',peer:'private',device:'private'});
    assert.equal(sw.notices[0].body, 'New sign-in to your account');
    assert.equal(JSON.stringify(sw.notices[0]).includes('private'), false);
    await sw.click(sw.notices[0].data);
    await sw.click({target:'https://example.net/settings#signInHistory'});
    assert.deepEqual(sw.opened, ['https://app.example.org/settings#signInHistory']);
});

test('a notification focuses the existing chat and selects the right peer', async () => {
    const events = [];
    const sw = worker([{ url: 'https://app.example.org/chat',
        focus: async () => events.push('focus'), postMessage: m => events.push(m.type, m.peer) }]);
    await sw.push({ kind: 'message', peer: 'abc' });
    await sw.click(sw.notices[0].data);
    assert.deepEqual(events, ['focus', 'open-peer', 'abc']);
    assert.deepEqual(sw.opened, []);
});

test('install caches only the public offline reader and brand icon', async () => {
    const sw = worker();
    await sw.fire('install');
    assert.deepEqual(sw.cached, ['/offline.html', '/images/aphrodite-192.png', '/js/local-history.js']);
    for (const pathname of ['/web/chat/inbox', '/web/events', '/media/image.png']) {
        await sw.fire('fetch', { request: { url: 'https://app.example.org' + pathname, method: 'GET', mode: 'cors' },
            respondWith: () => assert.fail('API and private media should pass through') });
    }
});

test('subscribing requires a click and disconnect unregisters the current device', async () => {
    const events = [], requests = [], values = new Map();
    const device = { endpoint: 'https://example.org/device', unsubscribe: async () => { events.push('off'); return true; } };
    const serviceWorker = { register: async () => {}, addEventListener() {},
        ready: Promise.resolve({ getNotifications: async () => [], pushManager: {
            getSubscription: async () => null, subscribe: async () => { events.push('on'); return device; }
        } }) };
    let click;
    const toggle = { addEventListener: (type, cb) => { click = cb; } };
    const document = { documentElement: { lang: 'it' }, addEventListener() {},
        getElementById: id => id === 'pushToggle' ? toggle : id === 'pushStatus' ? {} : null };
    const Notification = { requestPermission: async () => { events.push('permission'); return 'granted'; } };
    const window = { isSecureContext: true, Notification, APHRODITE: { meId: 'owner' }, aphroditeI18nReady: true, t: v => v };
    const localStorage = { setItem: (k, v) => values.set(k, v), removeItem: k => values.delete(k) };
    const fetch = async url => { requests.push(url); return { ok: true, json: async () => ({ key: 'AQ' }) }; };
    vm.runInNewContext(src('js/pwa.js'), { window, document, navigator: { serviceWorker }, localStorage,
        fetch, Notification, atob, URLSearchParams, AbortSignal });
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(events, []);
    assert.deepEqual(requests, ['/web/push/key']);
    await click();
    assert.deepEqual(events, ['permission', 'on']);
    assert.equal(window.aphroditePush.enabled, true);
    assert.equal(values.get('aphrodite.push.owner'), 'owner');
    await window.aphroditePush.disconnect();
    assert.deepEqual(events, ['permission', 'on', 'off']);
    assert.equal(window.aphroditePush.enabled, false);
    assert.equal(values.size, 0);
    assert.deepEqual(requests.slice(1), ['/web/push/subscribe?lang=it', '/web/push/unsubscribe']);
});
