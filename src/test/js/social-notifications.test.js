const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = path => readFileSync(join(__dirname, '../../main/resources/static', path), 'utf8');

function client() {
    const link = { title: 'Chat', append(child) { this.badge = child; }, setAttribute() {} };
    const directory = { hidden: true };
    const write = {
        closest() { return this; },
        after(button) { this.shortcut = button; },
        click() { directory.hidden = false; }
    };
    const document = Object.assign(new EventTarget(), {
        querySelector: () => link, hidden: false,
        getElementById: name => ({ newChat: write, findContact: directory })[name],
        createElement: () => Object.assign(new EventTarget(), { setAttribute() {} })
    });
    const window = Object.assign(new EventTarget(), { t: (_, count) => 'Requests (' + count + ')' });
    const navigator = { serviceWorker: new EventTarget() };
    let timer, count = 0, requests = 0;
    async function fetch(url) {
        assert.equal(url, '/web/friends/requests/count');
        requests++;
        return { ok: true, json: async () => ({ count }) };
    }
    vm.runInNewContext(source('js/contact-requests.js'), {
        document, window, navigator, fetch, location: { hash: '' }, Event,
        getComputedStyle: () => ({ display: 'flex' }),
        setTimeout: fn => timer = fn, clearTimeout: () => { timer = null; }
    });
    return {
        link, write, directory, document, navigator,
        refresh(value) { count = value; return timer?.(); },
        requests: () => requests
    };
}

test('contact events coalesce and refresh the count from the server, including after a hidden tab resumes', async () => {
    const ui = client();
    await ui.refresh(0);
    assert.equal(ui.link.badge.hidden, true);
    for (let i = 0; i < 10; i++) ui.document.dispatchEvent(new Event('aphrodite-contact-requests'));
    await ui.refresh(3);
    assert.equal(ui.requests(), 2);
    assert.equal(ui.link.badge.textContent, '3');
    assert.equal(ui.write.shortcut.textContent, 'Requests (3)');
    ui.write.shortcut.dispatchEvent(new Event('click'));
    assert.equal(ui.directory.hidden, false);
    ui.document.hidden = true;
    ui.document.dispatchEvent(new Event('visibilitychange'));
    ui.document.dispatchEvent(new Event('aphrodite-contact-requests'));
    await ui.refresh(0);
    assert.equal(ui.requests(), 2);
    ui.document.hidden = false;
    ui.document.dispatchEvent(new Event('visibilitychange'));
    await ui.refresh(0);
    assert.equal(ui.requests(), 3);
    assert.equal(ui.write.shortcut.hidden, true);
    assert.equal(ui.link.title, 'Chat');
});

test('contact push links open the request panel without embedding an identity or a message', async () => {
    const listeners = {};
    let notification, message, opened, tabs = [];
    const self = {
        location: { origin: 'https://app.test' },
        addEventListener(type, fn) { listeners[type] = fn; },
        registration: { async showNotification(_, data) { notification = data; } },
        clients: { matchAll: async () => tabs, async openWindow(url) { opened = url; } }
    };
    vm.runInNewContext(source('sw.js'), { self, URL });
    let pending;
    const waitUntil = promise => { pending = promise; };
    listeners.push({ waitUntil, data: { json: () => ({ kind: 'request', lang: 'it', peer: 'private' }) } });
    await pending;
    assert.equal(notification.body, 'Nuova richiesta di contatto');
    assert.equal(notification.tag, 'requests');
    assert.equal(JSON.stringify(notification).includes('private'), false);
    listeners.notificationclick({ waitUntil, notification: { ...notification, close() {} } });
    await pending;
    assert.equal(opened, 'https://app.test/chat#requests');
    tabs = [{ url: 'https://app.test/chat', async focus() {}, postMessage(data) { message = data; } }];
    listeners.notificationclick({ waitUntil, notification: { ...notification, close() {} } });
    await pending;
    assert.equal(message.type, 'open-requests');
    const ui = client();
    ui.navigator.serviceWorker.dispatchEvent(Object.assign(new Event('message'), { data: message }));
    assert.equal(ui.directory.hidden, false);
});
