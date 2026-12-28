const {test} = require('node:test');
const assert = require('node:assert/strict');
const {webcrypto} = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const signing = require('../../../docs/protocols/v1/vectors/signing.json');
const chat = require('../../../docs/protocols/v1/vectors/chat.json');

function runClient(context, ...names) {
    const sandbox = vm.createContext({atob, btoa, TextDecoder, TextEncoder, URL, ...context});
    for (const name of names) {
        const filename = path.resolve(__dirname, '../../main/resources/static/js', name);
        vm.runInContext(fs.readFileSync(filename, 'utf8'), sandbox, {filename});
    }
    return sandbox.window;
}

// Only the clock, randomness, storage and transport are test doubles.
test('v1 browser signs the exact HTTP and signaling vectors through reload and re-bootstrap', async () => {
    assert.equal(signing.version, 1);
    assert.equal(signing.sessions.length, 2);
    const memory = new Map();
    const sessionStorage = {
        getItem: key => memory.get(key) ?? null,
        setItem: (key, value) => memory.set(key, value),
        removeItem: key => memory.delete(key)
    };
    let stamp;
    const load = () => runClient({
        window: {location: {origin: 'https://fixture.invalid'}},
        sessionStorage,
        Date: {now: () => Number(stamp.timestamp) * 1000},
        crypto: {
            subtle: webcrypto.subtle,
            getRandomValues(bytes) {
                assert.equal(bytes.length, 16);
                bytes.set(Buffer.from(stamp.nonce, 'hex'));
                return bytes;
            }
        },
        fetch: async (url, options) => ({status: 200, url, options})
    }, 'request-auth.js').AphroditeRequestAuth;

    let client = load();
    let http = 0, signals = 0, reloads = 0;
    for (const {bootstrap, steps} of signing.sessions) {
        await client.initChain(bootstrap);
        for (const step of steps) {
            stamp = step.auth;
            if (step.reload) {
                client = load();
                assert.equal(client.hasChain(), true);
                reloads++;
            }
            if (step.kind === 'http') {
                const {url, options} = await client.signedFetch(step.url, {
                    method: step.method, body: step.body || undefined
                });
                assert.equal(url, step.url);
                assert.equal(options.body ?? '', step.body);
                assert.deepEqual({...options.headers}, {
                    'X-Chain-Key-Id': stamp.keyId,
                    'X-Chain-Index': stamp.index,
                    'X-Chain-Timestamp': stamp.timestamp,
                    'X-Chain-Nonce': stamp.nonce,
                    'X-Chain-Signature': stamp.signature
                });
                http++;
            } else {
                assert.equal(step.kind, 'signal');
                const input = JSON.parse(step.body);
                const frame = await client.signSignalingEnvelope(input);
                const {_auth, ...payload} = frame;
                assert.equal(JSON.stringify(payload), step.body);
                assert.deepEqual({..._auth}, stamp);
                signals++;
            }
        }
    }
    assert.deepEqual([http, signals, reloads], [6, 5, 3]);
    client.clearChain();
    assert.equal(load().hasChain(), false);
});

test('v1 reader restores the reference media bytes and the complete format 2 snapshot', async () => {
    assert.equal(chat.version, 1);
    const {attachment, backup} = chat;
    let imported, event;
    const browser = runClient({
        window: {APHRODITE: {meId: backup.contents.owner}},
        crypto: webcrypto, Event,
        document: {dispatchEvent(e) { event = e.type; }},
        SecretChatStore: {async importMessages(rows) { imported = rows; }}
    }, 'secret-chat-crypto.js', 'secret-chat-backup.js');
    const crypto = browser.SecretChatCrypto;
    const media = await crypto.decryptBinary(await crypto.importRawKey(attachment.key),
        attachment.iv, attachment.ciphertext);
    assert.equal(Buffer.from(media).toString('base64'), attachment.plaintext);
    await browser.SecretChatBackup.restore(backup.key, {
        ok: true, format: backup.format, version: backup.contents.version,
        iv: backup.iv, ciphertext: backup.ciphertext
    });
    assert.deepEqual(JSON.parse(JSON.stringify(imported)), backup.contents.messages);
    assert.equal(event, 'secret-restored');
});
