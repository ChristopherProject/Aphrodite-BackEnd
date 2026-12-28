const {test} = require('node:test');
const assert = require('node:assert/strict');
const {webcrypto} = require('node:crypto');
const {resolveObjectURL} = require('node:buffer');
const vm = require('node:vm');
const fs = require('node:fs');
const scripts = __dirname + '/../../src/main/resources/static/js/';
const nacl = require(scripts + 'nacl-fast.min.js');

function device(meId, directory) {
    const pair = nacl.box.keyPair();
    const window = {APHRODITE: {meId}, crypto: webcrypto, nacl, addEventListener() {},
        confirm(text) { return directory.confirm(text); }};
    const storage = new Map();
    const sandbox = vm.createContext({
        window, nacl, crypto: webcrypto, atob, btoa, TextEncoder, TextDecoder, URL, Uint8Array, Blob,
        document: {documentElement: {lang: 'en'}, getElementById() { return null; }},
        location: {origin: 'https://fixture.invalid'},
        localStorage: {getItem: k => storage.get(k), setItem: (k,v) => storage.set(k,v)},
        async fetch(url, opts) {
            if (url === '/web/chat-keys') {
                const body = JSON.parse(opts.body);
                assert.deepEqual(body, {publicKey: Buffer.from(pair.publicKey).toString('base64')});
                directory.keys.push({user: meId, key: body.publicKey});
                return {ok:true, json:async () => ({ok:true})};
            }
            if (url === '/file') return {ok:true, arrayBuffer: () => directory.bytes.arrayBuffer()};
            if (!directory.available) return {ok:false, status:409};
            return {ok:true, headers:{get:() => String(directory.absent || 0)},
                json:async () => directory.keys.filter(d => directory.members.includes(d.user))};
        }
    });
    vm.runInContext(fs.readFileSync(scripts + 'secret-chat-crypto.js', 'utf8'), sandbox);
    window.SecretChatCrypto.identity = async () => pair;
    vm.runInContext(fs.readFileSync(scripts + 'chat-e2ee.js', 'utf8'), sandbox);
    return window.ChatE2EE;
}

test('direct text, author copy, second device, file and local legacy reads', async () => {
    const directory = {keys:[], members:['a', 'b'], available:true};
    const a = device('a', directory), b = device('b', directory), second = device('b', directory);
    await Promise.all([a.ready(), b.ready(), second.ready()]);
    const text = 'Città こんにちは 🌍';
    const message = await a.seal('direct', 'b', {text});
    assert.ok(message.startsWith('e2e1:') && !message.includes(text));
    const row = {from:'a', message};
    for (const [client, peer] of [[a, 'b'], [b, 'a'], [second, 'a']]) {
        const [opened, previous] = await client.rows('direct', peer, [row, {message:'old'}]);
        assert.equal(opened.message, text);
        assert.equal(opened.encrypted, true);
        assert.equal(previous.encrypted, false);
        assert.equal(previous.message, 'old');
    }
    const original = new File(['secret contents'], 'summary.txt', {type:'text/plain'});
    const sealed = await b.sealFile('direct', 'a', original);
    directory.bytes = sealed.file;
    assert.ok(!sealed.message.includes(original.name));
    assert.notEqual(await sealed.file.text(), await original.text());
    const [file] = await a.rows('direct', 'b', [{from:'b', message:sealed.message}]);
    assert.equal(file.file.name, original.name);
    const url = await a.fileURL(file, '/file');
    assert.equal(await resolveObjectURL(url).text(), await original.text());
    URL.revokeObjectURL(url);
    directory.available = false;
    await assert.rejects(a.seal('direct', 'b', {text}), {permanent:true});
});

test('group membership at send determines which devices can read each record', async () => {
    const directory = {keys:[], members:['a', 'b'], available:true};
    const a = device('a', directory), b = device('b', directory), c = device('c', directory);
    await Promise.all([a.ready(), b.ready(), c.ready()]);
    const send = async text => ({from:'a', message:await a.seal('group', 'r', {text})});
    const old = await send('before');
    directory.members.push('c');
    const both = await send('during');
    directory.members = ['a', 'c'];
    const after = await send('after');
    const read = client => client.rows('group', 'r', [old, both, after]);
    const [first, second, third] = await read(c);
    assert.ok(first.locked);
    assert.equal(second.message, 'during');
    assert.equal(third.message, 'after');
    const former = await read(b);
    assert.equal(former[0].message, 'before');
    assert.ok(former[2].locked);
});

test('dormant members are counted, require an explicit choice and never receive past keys', async () => {
    let accepted = false, prompts = 0;
    const directory = {keys:[], members:['a','b','c'], available:true, absent:1,
        confirm(text) { prompts++; assert.match(text, /without a registered device: 1/); return accepted; }};
    const a = device('a', directory), b = device('b', directory);
    await Promise.all([a.ready(), b.ready()]);
    const send = async () => ({from:'a', message:await a.seal('group', 'r', {text:'ready'})});
    await assert.rejects(send(), {permanent:true});
    accepted = true;
    const sent = await send();
    assert.equal((await b.rows('group', 'r', [sent]))[0].message, 'ready');
    await send();
    assert.equal(prompts, 2);
    const c = device('c', directory);
    await c.ready();
    directory.absent = 0;
    const [before, after] = await c.rows('group', 'r', [sent, await send()]);
    assert.ok(before.locked);
    assert.equal(after.message, 'ready');
});
