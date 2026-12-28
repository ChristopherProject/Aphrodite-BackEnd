const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '../../main/resources/static/js/inbox.js'), 'utf8');

function client() {
    const button = filter => Object.assign(new EventTarget(), {
        dataset: { filter }, setAttribute(key, value) { this[key] = String(value); }
    });
    const filters = ['all', 'unread', 'online', 'archived'].map(button);
    const contacts = ['Alice', 'Bob'].map(username => ({
        dataset: { username, userId: username.toLowerCase() },
        '.contact-preview': { dataset: {} }, '.contact-time': {},
        querySelector(key) { return this[key] || null; }
    }));
    const nodes = {
        chatList: {
            querySelectorAll: selector => selector === '.contact' ? contacts : filters,
            classList: { toggle() {} }
        },
        contactSearch: Object.assign(new EventTarget(), { value: '', focus() {} }),
        newChat: button(), noContacts: {}
    };
    const document = Object.assign(new EventTarget(), {
        documentElement: { lang: 'en_GB' }, getElementById: id => nodes[id]
    });
    const window = { t: key => ({ 'ui.chat.today': 'Today', 'ui.chat.media': 'Media' })[key] };
    class FixedDate extends Date {
        constructor(value = '2026-01-21T12:00:00') { super(value); }
    }
    vm.runInNewContext(source, { window, document, Date: FixedDate });
    return { ...nodes, document, filters, contacts, inbox: window.inbox };
}

test('search intersects unread and live presence filters, composing resets both', () => {
    const { inbox, filters, contacts, contactSearch, noContacts, newChat, document } = client();
    const [alice, bob] = contacts;
    alice['.unread-badge'] = {};
    bob['.contact-status.online'] = {};
    contactSearch.value = '  LIC  ';
    contactSearch.dispatchEvent(new Event('input'));
    assert.deepEqual(contacts.filter(c => !c.hidden), [alice]);
    filters[2].dispatchEvent(new Event('click'));
    assert.equal(noContacts.hidden, false);
    alice['.contact-status.online'] = {};
    inbox.apply();
    assert.equal(noContacts.hidden, true);
    filters[1].dispatchEvent(new Event('click'));
    delete alice['.unread-badge'];
    inbox.apply();
    assert.equal(noContacts.hidden, false);
    newChat.dispatchEvent(new Event('click'));
    assert.equal(contactSearch.value, '');
    assert.equal(contacts.every(c => !c.hidden), true);
    assert.deepEqual(filters.map(b => b['aria-pressed']), ['true', 'false', 'false', 'false']);
    document.dispatchEvent(Object.assign(new Event('keydown'), { key: 'Escape' }));
    assert.equal(newChat['aria-pressed'], 'false');
});

test('archived contacts have their own filter but can still be found in New chat', () => {
    const { inbox, filters, contacts, newChat } = client();
    const [alice, bob] = contacts;
    alice.dataset.archived = 'true';
    alice['.unread-badge'] = {};
    inbox.apply();
    assert.equal(alice.hidden, true);
    filters[1].dispatchEvent(new Event('click'));
    assert.equal(alice.hidden, true);
    filters[3].dispatchEvent(new Event('click'));
    assert.equal(alice.hidden, false);
    assert.equal(bob.hidden, true);
    newChat.dispatchEvent(new Event('click'));
    assert.equal(contacts.every(item => !item.hidden), true);
});

test('only the current preview can be invalidated, revealing the existing presence label', () => {
    const { inbox, contacts: [alice] } = client();
    const preview = alice['.contact-preview'];
    const status = alice['.contact-status'] = { textContent: 'Online' };
    inbox.preview('alice', { _id: '1', message: 'Hello' });
    assert.equal(preview.textContent, 'Hello');
    inbox.preview('alice', { _id: '2', message: 'https://example.test/clip.webm?x=1', timestamp: '2026-01-15 12:00:00' });
    inbox.invalidate('alice', '1');
    assert.equal(preview.textContent, 'Media');
    assert.ok(alice['.contact-time'].textContent);
    inbox.invalidate('alice', '2');
    assert.equal(preview.textContent, '');
    assert.equal(preview.dataset.messageId, '');
    assert.equal(alice['.contact-time'].textContent, '');
    assert.equal(status.textContent, 'Online');
});

test('UTC history uses local midnight and moves the day label when a row is deleted', () => {
    const { inbox, contacts: [alice] } = client();
    // Convert local times to the wire format, also when the runner is outside UTC.
    const entry = (message, local) => ({
        node: { dataset: {} },
        row: { message, timestamp: new Date(local).toISOString().slice(0, 19).replace('T', ' ') }
    });
    const a = entry('First', '2026-01-20T23:59:00');
    const b = entry('Second', '2026-01-21T00:01:00');
    const c = entry('Third', '2026-01-21T00:05:00');
    inbox.history('alice', [a, b, c]);
    assert.deepEqual([a, b, c].map(e => e.node.dataset.day), ['20 Jan', 'Today', undefined]);
    assert.equal(inbox.time(c.row.timestamp), '00:05');
    assert.equal(alice['.contact-time'].textContent, '00:05');
    assert.equal(alice['.contact-preview'].textContent, 'Third');
    inbox.history('alice', [a, c]);
    assert.equal(c.node.dataset.day, 'Today');
    inbox.history('alice', []);
    assert.equal(alice['.contact-preview'].textContent, '');
});

test('a folder scopes contacts and regular filters exit that view', () => {
    const { inbox, filters, contacts: [alice, bob] } = client();
    inbox.chooseFilter('personal', new Set(['alice']));
    assert.equal(alice.hidden, false);
    assert.equal(bob.hidden, true);
    filters[0].dispatchEvent(new Event('click'));
    assert.equal(bob.hidden, false);
    inbox.preview('bob', { _id: 'id', expires_at: new Date(0).toISOString(), message: 'old' });
    assert.equal(bob['.contact-preview'].textContent, '');
});
