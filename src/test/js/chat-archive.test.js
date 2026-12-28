const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {webcrypto} = require('node:crypto');

// Exercise the real Web Crypto implementation with small DOM + IndexedDB fixtures.
// Chromium covers the IndexedDB transaction, device replacement and messaging end to end.
function fixture(user, records, stored = new Map(), shared = false) {
    const elements = {}, requests = [], downloads = [];
    const window = {crypto:webcrypto, DevicePrivacy:{shared}, nacl:{}, addEventListener() {}};
    const node = () => ({
        dataset:{}, value:'', setAttribute() {}, click() {}, remove() {},
        append(child) { if (child.id) elements[child.id] = child; }
    });
    const card = node();
    const context = vm.createContext({
        crypto:webcrypto, window, atob, btoa, TextEncoder, TextDecoder, URLSearchParams, Blob,
        URL:{createObjectURL(blob) { downloads.push(blob); return 'blob:local'; }},
        AbortController, setTimeout() {}, location:{hash:''},
        document:{getElementById:() => card, createElement:node, body:node()},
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
    return {elements, stored, requests, lookup, C:window.SecretChatCrypto,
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
