import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';

const origin = 'https://garden.example.invalid';
const adapter = readFileSync(new URL('../shared/alerts.js', import.meta.url), 'utf8');

function coldStart(success = true) {
    const requests = [], redirects = [], cleared = [];
    const storage = new Map([['aphrodite.native.owner', 'alice']]);
    const page = {
        location:{origin, protocol:'https:', pathname:'/login', replace:path => redirects.push(path)},
        document:{getElementById:() => ({hidden:false}), querySelector:() => null},
        window:{DevicePrivacy:{shared:false}},
        navigator:{locks:{request(name, task) {
            assert.equal(name, 'aphrodite-refresh');
            return task();
        }}},
        localStorage:{getItem:key => storage.get(key)},
        sessionStorage:{removeItem:key => cleared.push(key)},
        AbortSignal,
        async fetch(path, options) {
            requests.push({path, ...options});
            return Response.json({ok:success});
        }
    };
    const send = runInNewContext(adapter, page);
    const run = (action, id = '123', until = Date.now()+30000) => send(origin, action, 'voip', id, until, 'audio');
    return {requests, redirects, cleared, storage, page, run};
}

test('an explicit answer or decline resumes an opted-in browser once before waiting for a signed offer', async () => {
    for (const action of ['answer', 'decline']) {
        const {page, requests, redirects, cleared, run} = coldStart();
        assert.equal(await run('state'), 'web');
        assert.equal(requests.length, 0);
        await Promise.all([run(action),run(action)]);
        assert.equal(requests.length, 1);
        assert.equal(requests[0].path, '/web/auth/refresh');
        assert.equal(requests[0].method, 'POST');
        assert.equal(requests[0].credentials, 'same-origin');
        assert.equal(requests[0].redirect, 'error');
        assert.deepEqual(redirects, ['/chat']);
        assert.deepEqual(cleared, ['aphrodite_chain']);
        page.window.APHRODITE = {meId:'another'};
        assert.equal(await run(action), 'other');
        assert.equal(requests.length, 1);
    }
});

test('failed refresh leaves manual sign-in available and stops after one attempt', async () => {
    const {requests, redirects, cleared, run} = coldStart(false);
    await run('answer');
    await run('answer');
    assert.equal(requests.length, 1);
    assert.deepEqual(redirects, []);
    assert.deepEqual(cleared, []);
});

test('expired, shared, signed-out or busy devices do not attempt a call refresh', async () => {
    const {page, requests, storage, run} = coldStart();
    assert.equal(await run('answer','../other'), 'error');
    assert.equal(await run('answer','123',Date.now()-1), 'expired');
    page.window.DevicePrivacy.shared = true;
    await run('answer');
    page.window.DevicePrivacy.shared = false;
    page.document.querySelector = () => ({});
    await run('answer');
    page.document.querySelector = () => null;
    storage.clear();
    await run('answer');
    assert.equal(requests.length, 0);
});
