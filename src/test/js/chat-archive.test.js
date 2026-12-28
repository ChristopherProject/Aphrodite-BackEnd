const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {webcrypto} = require('node:crypto');

// Exercise the real Web Crypto implementation with small DOM + IndexedDB fixtures.
// Chromium covers the IndexedDB transaction, device replacement and messaging end to end.
function fixture(user, records, stored = new Map(), shared = false, bus = []) {
    const elements = {}, requests = [], downloads = [], revoked = [];
    class BroadcastChannel {
        constructor(name) { this.name = name; bus.push(this); }
        postMessage(data) {
            assert.equal(data, 'imported');
            for (const other of bus) {
                if (other !== this && other.name === this.name) other.onmessage({data});
            }
        }
    }
    const window = Object.assign(new EventTarget(), {crypto:webcrypto, DevicePrivacy:{shared}, nacl:{}, BroadcastChannel});
    const node = () => ({
        dataset:{}, value:'', setAttribute() {}, removeAttribute(name) { delete this[name]; },
        click() { this.clicks = (this.clicks || 0) + 1; }, remove() {},
        append(child) { if (child.id) elements[child.id] = child; }
    });
    const card = node();
    const document = Object.assign(new EventTarget(), {getElementById:() => card, createElement:node, body:node()});
    const context = vm.createContext({
        crypto:webcrypto, window, Event, atob, btoa, TextEncoder, TextDecoder, URLSearchParams, Blob,
        URL:{createObjectURL(blob) { downloads.push(blob); return 'blob:local-' + downloads.length; },
            revokeObjectURL(url) { revoked.push(url); }},
        AbortController, setTimeout() {}, location:{hash:''},
        document,
        indexedDB:{open() {
            const req = {result:{close() {}, transaction() {
                const tx = {objectStore:() => ({
                    get(id) {
                        const row = {result:stored.get(id)};
                        queueMicrotask(() => { row.onsuccess(); tx.oncomplete(); });
                        return row;
                    },
                    put(value,id) { stored.set(id, structuredClone(value)); }
                })};
                return tx;
            }}};
            queueMicrotask(() => req.onsuccess());
            return req;
        }},
        fetch:async (url, opts) => {
            requests.push([url, opts.body]);
            return {ok:true, json:async () => ({items:records, hasMore:false})};
        }
    });
    for (const script of ['secret-chat-crypto.js','chat-archive.js']) {
        vm.runInContext(fs.readFileSync(path.join(__dirname,'../../main/resources/static/js',script),'utf8'), context);
    }
    const lookup = window.ChatArchive(user, (it,en) => en, async row => row);
    return {elements, stored, requests, lookup, revoked, document, window, C:window.SecretChatCrypto,
        async save() {
            await elements.chatExport.onclick();
            return {file:downloads.at(-1), code:elements.chatExportCode.value};
        },
        async restore({file,code}) {
            elements.chatImportCode.value = code;
            elements.chatImportFile.files = [file];
            await elements.chatImport.onclick();
            assert.equal(elements.chatImportCode.value, '');
            return elements.chatTransferStatus.dataset.error === 'false';
        }};
}
const random = () => Buffer.from(webcrypto.getRandomValues(new Uint8Array(32))).toString('base64');

test('download retry keeps the original code and file until the transfer panel closes', async () => {
    const ui = fixture('a', [[random(), random()]]);
    const {chatDownload, chatExportCode, chatKeyPanel} = ui.elements;
    const first = await ui.save();
    assert.equal(chatDownload.clicks, 1);
    chatDownload.click();
    assert.equal(chatDownload.href, 'blob:local-1');
    assert.equal(chatExportCode.value, first.code);
    assert.equal(ui.requests.length, 1);
    await ui.save();
    assert.deepEqual(ui.revoked, ['blob:local-1']);
    chatKeyPanel.open = false;
    chatKeyPanel.ontoggle();
    assert.equal(chatExportCode.value, '');
    assert.equal(chatDownload.hidden, true);
    assert.equal(chatDownload.href, undefined);
    assert.deepEqual(ui.revoked, ['blob:local-1', 'blob:local-2']);
});

test('an import refreshes an older lookup only in tabs for the same account', async () => {
    const pair = [random(), random()], sharedStore = new Map(), bus = [];
    const backup = await fixture('a', [pair]).save();
    const open = user => fixture(user, [], sharedStore, false, bus);
    const chat = open('a'), settings = open('a'), other = open('b');
    const notifications = [];
    chat.document.addEventListener('chat-history-restored', () => notifications.push('a'));
    other.document.addEventListener('chat-history-restored', () => notifications.push('b'));
    assert.equal(await chat.lookup(pair[0]), undefined);
    assert.equal(await settings.restore(backup), true);
    assert.deepEqual(notifications, ['a']);
    assert.equal(await chat.C.exportRawKey(await chat.lookup(pair[0])), pair[1]);
    assert.equal(chat.requests.length, 0);
    assert.equal(settings.requests.length, 0);
    assert.equal(await other.lookup(pair[0]), undefined);
});

test('a chat restored from the browser back cache sees imports from the settings page', async () => {
    const pair = [random(), random()];
    const chat = fixture('a', []);
    assert.equal(await chat.lookup(pair[0]), undefined);
    const settings = fixture('a', [], chat.stored);
    assert.equal(await settings.restore(await fixture('a', [pair]).save()), true);
    chat.window.dispatchEvent(Object.assign(new Event('pageshow'), {persisted:true}));
    assert.equal(await chat.C.exportRawKey(await chat.lookup(pair[0])), pair[1]);
});

test('offline key archives merge on the same account, exclude future records and keep the code off the server', async () => {
    const direct = [random(), random()], group = [random(), random()];
    const a = fixture('a', [direct]);
    const backup = await a.save();
    const contents = await backup.file.text();
    assert.ok(backup.code.length === 44);
    assert.ok(!contents.includes(direct[1]) && !contents.includes(backup.code));
    assert.deepEqual(a.requests, [['/web/chat/window', undefined]]);
    const b = fixture('a', []);
    assert.equal(await b.restore(backup), true);
    assert.equal(await b.C.exportRawKey(await b.lookup(direct[0])), direct[1]);
    assert.equal(await b.lookup(group[0]), undefined);
    assert.equal(await b.restore(await fixture('a',[group]).save()), true);
    const reopened = fixture('a', [], b.stored);
    assert.equal(await reopened.C.exportRawKey(await reopened.lookup(direct[0])), direct[1]);
    assert.equal(await reopened.C.exportRawKey(await reopened.lookup(group[0])), group[1]);
    assert.equal([...b.stored.values()][0].key.extractable, false);
    assert.equal(b.requests.length, 0);
});

test('other accounts, an incorrect recovery code and shared browsers cannot import personal history keys', async () => {
    const backup = await fixture('alice', [[random(),random()]]).save();
    const bob = fixture('bob', []);
    assert.equal(await bob.restore(backup), false);
    assert.equal(bob.stored.size, 0);
    const alice = fixture('alice', []);
    assert.equal(await alice.restore({...backup,code:random()}), false);
    assert.equal(alice.stored.size, 0);
    const guest = fixture('alice', [], new Map(), true);
    assert.equal(guest.lookup, undefined);
    assert.equal(guest.elements.chatExport, undefined);
});
