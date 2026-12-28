import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';

const origin = 'https://garden.example.invalid';
const adapter = readFileSync(new URL('../shared/alerts.js', import.meta.url), 'utf8');

function page() {
    const requests = [], calls = [], storage = new Map();
    const context = {
        location:new URL(origin), document:{documentElement:{lang:'it'}}, AbortSignal,
        window:{APHRODITE:{meId:'alice'}, DevicePrivacy:{locked:false, shared:false},
            APHRODITE_SIGNALING:{nativeCall(...args) { calls.push(args); return 'waiting'; }}},
        localStorage:{setItem:(k,v) => storage.set(k,v), getItem:k => storage.get(k), removeItem:k => storage.delete(k)},
        async fetch(path, options) {
            requests.push({path, ...options});
            return Response.json(options.method === 'GET' ? {apns:true, voip:true, fcm:true} : {ok:true});
        }
    };
    const send = runInNewContext(adapter, context);
    return {context, requests, calls, run:(...args) => send(origin, ...args)};
}

test('alerts require a private, unlocked account and explicit approval on the configured site', async () => {
    const {context,run,requests} = page();
    assert.equal(await run('subscribe','fcm','placeholder'), 'other');
    context.window.DevicePrivacy.locked = true;
    assert.equal(await run('prepare','fcm'), 'web');
    context.window.DevicePrivacy.locked = false;
    context.window.DevicePrivacy.shared = true;
    assert.equal(await run('prepare','apns'), 'web');
    context.window.DevicePrivacy.shared = false;
    context.location = new URL('https://elsewhere.invalid');
    assert.equal(await run('prepare','apns'), 'web');
    assert.equal(requests.length, 0);
});

test('registration and token rotation stay bound to the consenting account', async () => {
    for (const provider of ['apns', 'voip', 'fcm']) {
        const {context,run,requests} = page();
        assert.equal(await run('prepare',provider), 'ready');
        assert.equal(await run('subscribe',provider,'new'), 'done');
        assert.equal(await run('subscribe',provider,'rotated'), 'done');
        context.window.APHRODITE.meId = 'bob';
        assert.equal(await run('subscribe',provider,'private'), 'other');
        assert.equal(requests.length, 3);
        assert.equal(requests[2].path, '/web/push/native/subscribe');
        assert.equal(requests[2].credentials, 'same-origin');
        assert.equal(requests[2].redirect, 'error');
        assert.deepEqual(JSON.parse(requests[2].body), {provider,token:'rotated',lang:'it'});
        context.window.APHRODITE.meId = 'alice';
        assert.equal(await run('unsubscribe',provider), 'done');
        assert.equal(requests[3].path, '/web/push/native/unsubscribe');
        assert.deepEqual(JSON.parse(requests[3].body), {provider});
        assert.equal(await run('subscribe',provider,'disabled'), 'other');
    }
});

test('unavailable providers and account changes during registration never authorize refresh', async () => {
    const {context,run} = page();
    context.fetch = async () => Response.json({fcm:false});
    assert.equal(await run('prepare','fcm'), 'unavailable');
    context.fetch = async () => {
        context.window.APHRODITE.meId = 'bob';
        return Response.json({fcm:true});
    };
    assert.equal(await run('prepare','fcm'), 'web');
    assert.equal(await run('subscribe','fcm','placeholder'), 'other');
});

test('expired or mismatched calls never reach media, early decline only rejects a pending ring', async () => {
    const {context,run,calls,requests} = page();
    await run('prepare','apns');
    const future = Date.now() + 30000;
    assert.equal(await run('answer','voip','call-1',Date.now()-1,'audio'), 'expired');
    assert.equal(await run('answer','voip','../call',future,'audio'), 'error');
    context.window.DevicePrivacy.locked = true;
    assert.equal(await run('answer','voip','call-1',future,'audio'), 'web');
    context.window.DevicePrivacy.locked = false;
    assert.equal(calls.length, 0);
    assert.equal(await run('answer','voip','call-1',future,'audio'), 'waiting');
    assert.deepEqual(calls, [['answer','call-1','audio']]);
    assert.equal(requests.length, 1);
    assert.equal(await run('decline','voip','call-1',future,'audio'), 'done');
    assert.equal(requests[1].method, 'POST');
    assert.equal(requests[1].path, '/web/call/call-1/answer?accept=false');
});

test('PushKit invalidation does not silently withdraw ordinary APNs consent', async () => {
    const {run,requests} = page();
    await run('prepare','apns');
    assert.equal(await run('invalidate','voip','old'), 'done');
    assert.equal(requests[1].path, '/web/push/native/unsubscribe');
    assert.deepEqual(JSON.parse(requests[1].body), {provider:'voip',token:'old'});
    assert.equal(await run('subscribe','apns','next'), 'done');
});
