// Run after ops/browser-libs.sh so this test exercises the same TweetNaCl build as the WAR.
const assert = require('node:assert/strict');
const {test} = require('node:test');
const {webcrypto} = require('node:crypto');
const fs = require('node:fs');
const vm = require('node:vm');
const chat = require('../../docs/protocols/v1/vectors/chat.json');
const scripts = __dirname + '/../../src/main/resources/static/js/';
const nacl = require(scripts + 'nacl-fast.min.js');
const {alice, bob, code, message, payload} = chat.box;

async function device(owner, peer) {
    const storage = new Map();
    let stored;
    const window = {APHRODITE: {meId: owner.id}};
    const context = vm.createContext({
        window, TextEncoder, TextDecoder, Uint8Array, atob, btoa, crypto: webcrypto,
        // A fixed nonce belongs only to this public known-answer sample.
        nacl: {...nacl, randomBytes: () => Buffer.from(payload.iv, 'base64')},
        localStorage: {getItem: k => storage.get(k), setItem: (k, v) => storage.set(k, v)},
        SecretChatStore: {async saveMessage(me, other, row) { stored = row; }},
        async fetch(url) {
            const account = url.endsWith('/me') ? owner : peer;
            assert.equal(url, '/web/secret-chat/keys/' + (account === owner ? 'me' : peer.id));
            return {ok: true, json: async () => ({ok: true, user_id: account.id, public_key: account.publicKey})};
        }
    });
    for (const name of ['secret-chat-crypto.js', 'secret-identity.js', 'secret-chat.js']) {
        vm.runInContext(fs.readFileSync(scripts + name, 'utf8'), context, {filename: name});
    }
    // Substitute an in-memory identity for IndexedDB, keeping the real directory logic.
    window.SecretChatCrypto.identity = async () =>
        nacl.box.keyPair.fromSecretKey(Buffer.from(owner.testBytes, 'base64'));
    const {privateKey} = await window.SecretIdentity.init(owner.id);
    const state = await window.SecretIdentity.checked(peer.id);
    assert.equal(state.code, code);
    assert.equal(state.status, 'compare');
    return {window, privateKey, peerKey: state.publicKey, stored: () => stored};
}

test('v1 both identities agree on the code and exchange the libsodium box v2 sample', async () => {
    assert.equal(chat.version, 1);
    const sender = await device(alice, bob);
    const reader = await device(bob, alice);
    const sealed = sender.window.SecretChatCrypto.seal(sender.privateKey, sender.peerKey, message);
    assert.deepEqual({id: message.id, v: 2, ...sealed}, payload);
    await reader.window.SecretChat.decryptIncoming(bob.id, alice.id, payload, reader.privateKey);
    assert.deepEqual({...reader.stored()}, {...message, mine: false});
});
