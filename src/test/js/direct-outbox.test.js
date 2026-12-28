const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');

function browser() {
    const timers = new Set(), rows = new Map(), navigator = { onLine: false }, window = {};
    vm.runInNewContext(readFileSync(join(__dirname, '../../main/resources/static/js/direct-outbox.js'), 'utf8'), {
        window, navigator, crypto,
        setTimeout: fn => { timers.add(fn); return fn; }, clearTimeout: fn => timers.delete(fn)
    });
    const store = {
        list: async () => [...rows.values()],
        put: async item => rows.set(item.clientId, item),
        remove: async id => rows.delete(id)
    };
    return {rows, timers, navigator, queue: (owner, send) => new window.DirectOutbox(owner, () => {}, store, send)};
}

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
