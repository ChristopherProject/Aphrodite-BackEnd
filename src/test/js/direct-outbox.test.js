const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');

function browser(seal, fetch) {
    const timers = new Set(), rows = new Map(), navigator = { onLine: false }, window = {};
    window.ChatE2EE = { seal };
    vm.runInNewContext(readFileSync(join(__dirname, '../../main/resources/static/js/direct-outbox.js'), 'utf8'), {
        window, navigator, crypto, URLSearchParams, AbortController, fetch,
        setTimeout: fn => { timers.add(fn); return fn; }, clearTimeout: fn => timers.delete(fn)
    });
    const store = {
        list: async () => [...rows.values()],
        put: async item => rows.set(item.clientId, item),
        remove: async id => rows.delete(id)
    };
    return {rows, timers, navigator, queue: (owner, send) => new window.DirectOutbox(owner, () => {}, store, send)};
}

test('default delivery seals an offline quote on transmission and refreshes the audience once on conflict', async () => {
    let sealed = 0;
    const sent = [];
    const env = browser(async (kind, peer, data) => {
        assert.equal(kind, 'direct');
        assert.equal(peer, 'bob');
        assert.equal(data.text, 'A private draft');
        assert.equal(data.quote, 'Quoted excerpt');
        return 'e2e1:fixture-' + ++sealed;
    }, async (url, {body}) => {
        assert.equal(url, '/web/chat/bob/send');
        sent.push(Object.fromEntries(body));
        if (sent.length === 1) return new Response(null, {status:409});
        return Response.json({ok:true, message_id:'m1'});
    });
    await env.queue('alice').put('bob', 'A private draft', 'm0', {ttlSeconds:30}, 'Quoted excerpt');
    assert.equal(sealed, 0);
    env.navigator.onLine = true;
    await env.queue('alice').drain();
    assert.equal(sent.length, 2);
    assert.equal(sent[0].clientId, sent[1].clientId);
    assert.equal(sent[0].replyTo, 'm0');
    assert.deepEqual(sent.map(row => row.message), ['e2e1:fixture-1','e2e1:fixture-2']);
    assert.doesNotMatch(JSON.stringify(sent), /private draft|Quoted excerpt/);
    assert.equal(env.rows.size, 0);
});

test('a recipient without a device leaves the draft recoverable and never sends its body', async () => {
    let posts = 0;
    const env = browser(async () => { throw Object.assign(new Error('No device'), {permanent:true}); },
        async () => posts++);
    const queue = env.queue('alice');
    await queue.put('bob', 'Waiting');
    env.navigator.onLine = true;
    await queue.drain();
    assert.equal(posts, 0);
    const [item] = await queue.list();
    assert.equal(item.message, 'Waiting');
    assert.equal(item.failed, true);
    assert.equal(item.reason, 'No device');
    assert.equal(env.timers.size, 0);
});

test('reloading and losing a response keep the same owner, peer, schedule, quote and request ID', async () => {
    const env = browser();
    const attempts = [];
    const submit = async item => {
        attempts.push(item);
        if (attempts.length === 1) throw Error('connection lost after server insert');
        return {ok: true, status: 'scheduled'};
    };
    await env.queue('alice', submit).put('bob', 'offline', 'parent', {sendAt: 12345, ttlSeconds: 30});
    assert.equal(env.rows.size, 1);
    assert.equal(attempts.length, 0);
    env.navigator.onLine = true;
    await env.queue('eve', submit).drain();
    assert.equal(attempts.length, 0);
    await env.queue('alice', submit).drain();
    assert.equal(env.timers.size, 1);
    assert.equal(env.rows.size, 1);
    await [...env.timers][0]();
    assert.equal(env.rows.size, 0);
    assert.equal(env.timers.size, 0);
    assert.equal(attempts.length, 2);
    assert.equal(attempts[0].clientId, attempts[1].clientId);
    assert.equal(attempts[1].peer, 'bob');
    assert.equal(attempts[1].replyTo, 'parent');
    assert.equal(attempts[1].sendAt, 12345);
    assert.equal(attempts[1].ttlSeconds, 30);
});

test('permanent denials stay recoverable without blocking subsequent texts', async () => {
    const env = browser();
    const sent = [];
    const queue = env.queue('alice', async item => {
        sent.push(item.message);
        return item.peer === 'blocked' ? {ok: false} : {ok: true, message_id: 'm1'};
    });
    await queue.put('blocked', 'one');
    await queue.put('bob', 'two');
    env.navigator.onLine = true;
    await queue.drain();
    await queue.drain();
    assert.deepEqual(sent, ['one', 'two']);
    const [remaining] = await queue.list();
    assert.equal(remaining.failed, true);
    await queue.discard(remaining.clientId);
    assert.equal(env.rows.size, 0);
    assert.equal(env.timers.size, 0);
});
