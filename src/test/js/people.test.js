const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');
const { setImmediate: settle } = require('node:timers/promises');

const source = readFileSync(join(__dirname, '../../main/resources/static/js/people.js'), 'utf8');

class Control extends EventTarget {
    value = '';
    children = [];
    setAttribute() {}
    append(...items) { this.children.push(...items); }
    replaceChildren(...items) { this.children = items; }
    get childElementCount() { return this.children.length; }
    remove() { this.removed = true; }
    showModal() { this.open = true; }
    close() { this.open = false; this.dispatchEvent(new Event('close')); }
    click() { this.dispatchEvent(new Event('click')); }
    typeText(value) { this.value = value; this.dispatchEvent(new Event('input')); }
}

function client() {
    const window = { t: key => key };
    const document = { body: new Control(), createElement: () => new Control() };
    const pending = [];
    const fetch = (path, options) => new Promise(resolve => {
        pending.push({ path, signal: options.signal,
            respond: users => resolve({ ok: true, json: async () => users }) });
    });
    vm.runInNewContext(source, { window, document, fetch, AbortController, URLSearchParams });
    return { ...window.AphroditePeople, pending, document };
}

test('directory only submits explicit searches and discards stale results', async () => {
    const { lookup, pending } = client();
    const search = new Control(), find = new Control(), result = new Control();
    const matches = [];
    const clear = lookup(search, find, result, (_, user) => matches.push(user.username));
    search.typeText('  A & B ');
    assert.equal(pending.length, 0);
    find.click();
    assert.equal(pending[0].path, '/web/search?q=A+%26+B');
    assert.equal(find.disabled, true);
    search.typeText('C');
    assert.equal(pending[0].signal.aborted, true);
    search.dispatchEvent(Object.assign(new Event('keydown'), { key: 'Enter' }));
    pending[1].respond([{ username: 'C' }]);
    pending[0].respond([{ username: 'A & B' }]);
    await settle();
    assert.deepEqual(matches, ['C']);
    assert.equal(result.children[0].children[1].textContent, 'C');
    assert.equal(find.disabled, false);
    clear();
    assert.equal(result.children.length, 0);
});

test('forwarding can be cancelled or filtered to a single contact without entering an ID', async () => {
    const { pickContact, document } = client();
    const contacts = new Map(['Alice', 'Bob'].map(username => [username.toLowerCase(), {
        dataset: { username }, querySelector: () => ({ firstElementChild: { cloneNode: () => new Control() } })
    }]));
    const cancelled = pickContact(contacts);
    const dialog = document.body.children.at(-1);
    assert.equal(dialog.open, true);
    dialog.close();
    assert.equal(await cancelled, null);
    assert.equal(dialog.removed, true);
    const forward = pickContact(contacts);
    const [, search, recipients] = document.body.children.at(-1).children;
    assert.equal(recipients.childElementCount, 2);
    search.typeText(' bO ');
    assert.equal(recipients.childElementCount, 1);
    assert.equal(recipients.children[0].children[1].textContent, 'Bob');
    recipients.children[0].click();
    assert.equal(await forward, 'bob');
});
