const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {webcrypto} = require('node:crypto');

function personal(owner) {
    const calls = [], imported = [];
    const window = {APHRODITE:{meId:owner}};
    const context = vm.createContext({
        crypto:webcrypto, window, atob, btoa, TextEncoder, TextDecoder, Event,
        document:{dispatchEvent(){}},
        SecretChatStore:{
            exportAllMessages:async () => [{plaintext:'A private test message'}],
            importMessages:async rows => imported.push(...rows)
        },
        fetch:async (url, opts) => {
            calls.push([url, opts]);
            return {ok:true, json:async () => ({ok:true})};
        }
    });
    for (const script of ['secret-chat-crypto.js','secret-chat-backup.js']) {
        vm.runInContext(fs.readFileSync(path.join(__dirname,'../../main/resources/static/js',script),'utf8'), context);
    }
    return {backup:window.SecretChatBackup, calls, imported};
}

test('personal snapshot generation is local and restoration only merges into its original account', async () => {
    const alice = personal('alice'), bob = personal('bob');
    const key = await alice.backup.generate();
    assert.equal(alice.calls.length,0);
    await alice.backup.save(key,0);
    const [[path,request]] = alice.calls;
    assert.equal(path, '/web/secret-chat/backup');
    assert.equal(request.method, 'PUT');
    assert.ok(!request.body.includes(key) && !request.body.includes('A private test message'));
    const snapshot = {...JSON.parse(request.body),ok:true};
    assert.equal(snapshot.format,2);
    assert.equal(snapshot.expected,0);
    await assert.rejects(bob.backup.restore(key,snapshot));
    assert.equal(bob.imported.length,0);
    await alice.backup.restore(key,snapshot);
    assert.equal(alice.imported[0].plaintext,'A private test message');
    assert.equal(alice.calls.length,1);
});

test('a different snapshot key or mismatched version leaves local history untouched', async () => {
    const {backup,calls,imported} = personal('one');
    const key = await backup.generate();
    await backup.save(key,15);
    const row = {...JSON.parse(calls[0][1].body), ok:true};
    assert.equal(row.expected,15);
    await assert.rejects(backup.restore(await backup.generate(), row));
    await assert.rejects(backup.restore(key, {...row, version:row.version+1}));
    assert.equal(imported.length,0);
    assert.equal(calls.length,1);
});
