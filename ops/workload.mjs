// A fixed, bounded mix on the isolated stack. All reads and writes go through the public UI routes.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair, balanced } from './test-pair.mjs';

const single = process.argv[2] === '--single-jvm';
const pairCount = 6;
const lanesPerUser = 2;
const requestsPerLane = 30;

async function traffic({ page, origin }, peer, lane) {
    if (single) assert.ok(['http://127.0.0.1:8080', 'http://127.0.0.1:8081'].includes(origin));
    else assert.equal(origin, balanced);
    return page.evaluate(async ({ id, lane, count, single }) => {
        const base = '/web/chat/' + encodeURIComponent(id);
        const actions = ['send', 'history', 'contacts', 'presence', 'feed', 'revisions'];
        const paths = [base + '/send', base + '/history', '/web/friends', '/web/user/statuses',
            '/web/feed/page?limit=10', base + '/revisions'];
        const samples = [];
        for (let n = 0; n < count; n++) {
            const i = (n + lane) % paths.length;
            const start = performance.now();
            const r = await fetch(paths[i], {
                redirect: 'error', cache: 'no-store', signal: AbortSignal.timeout(10000),
                ...(i === 0 ? { method: 'POST', body: new URLSearchParams({
                    message: await window.ChatE2EE.seal('direct', id, {text:'sample-' + lane + '-' + n})
                }) } : {})
            });
            if (!r.ok) throw new Error(actions[i] + ' HTTP ' + r.status);
            const result = await r.json();
            const valid = [
                () => result.ok && result.message_id,
                () => Array.isArray(result.items),
                () => result.some(item => item.user_id === id),
                () => Object.hasOwn(result, id),
                () => Array.isArray(result.items),
                () => Array.isArray(result.items)
            ];
            if (!valid[i]()) throw new Error('Bad ' + actions[i] + ' result');
            const upstream = single ? 'local' : r.headers.get('X-Aphrodite-Upstream')?.split(', ').at(-1);
            if (!upstream) throw new Error('Missing local load balancer metadata');
            samples.push({ op: actions[i], ms: performance.now() - start, upstream, sent: result.message_id });
        }
        return samples;
    }, { id: peer.id, lane, count: requestsPerLane, single });
}

function summarize(samples) {
    const times = samples.map(s => s.ms).sort((a, b) => a - b);
    const percentile = n => times[Math.ceil(n * times.length) - 1].toFixed(1);
    return 'count=' + times.length + ' p50_ms=' + percentile(0.5) + ' p95_ms=' + percentile(0.95)
        + ' p99_ms=' + percentile(0.99);
}

// Exercise the actual Garden controller on the disposable single-JVM stack.
// The same twelve synthetic people share one event. Three ordinary guests and
// two solo guests can join the host, irrespective of HTTP completion order.
async function bookings(users) {
    const [host, ...guests] = users;
    for (const user of users) assert.ok(['http://127.0.0.1:8080', 'http://127.0.0.1:8081'].includes(user.origin));
    const api = async (user, path, body) => user.page.evaluate(async ({ path, body }) => {
        const start = performance.now();
        const response = await fetch('/web/garden' + path, {
            redirect:'error', cache:'no-store', signal:AbortSignal.timeout(10000),
            ...(body === undefined ? {} : {method:'POST', headers:{'Content-Type':'application/json'},
                body:JSON.stringify(body)})
        });
        const data = await response.json();
        return {status:response.status, data, ms:performance.now()-start};
    }, {path, body});
    const created = await api(host, '/events', {title:'Garden booking check',task:'Reserve a seat',
        interest:'gaming',area:'online',start:Date.now()+600000,zone:'Europe/Rome',
        duration:30,capacity:6,soloSeats:2,micOptional:true,weeks:1});
    assert.equal(created.status,200);
    const id = created.data.id;
    assert.ok(id);
    const path = '/events/' + encodeURIComponent(id);
    const attempts = await Promise.all(guests.map((user, i) => api(user,path+'/join',{solo:i < 2})));
    const winners = guests.filter((_,i) => attempts[i].status === 200 && attempts[i].data.ok);
    assert.equal(winners.length,5);
    assert.ok(winners.includes(guests[0]) && winners.includes(guests[1]));
    assert.equal(attempts.filter(result => result.status === 409).length,6);
    const read = async () => {
        const result = await api(host,'');
        assert.equal(result.status,200);
        return result.data.events.find(event => event.id === id);
    };
    const full = await read();
    assert.equal(full.remaining,0);
    assert.equal(full.soloRemaining,0);
    assert.deepEqual(full.people.map(peer => peer.id).sort(),[host,...winners].map(user => user.id).sort());
    const releases = await Promise.all(winners.map(user => api(user,path+'/leave',{})));
    assert.ok(releases.every(result => result.status === 200 && result.data.ok));
    const free = await read();
    assert.equal(free.remaining,5);
    assert.equal(free.soloRemaining,2);
    assert.equal((await api(host,path+'/cancel',{})).status,200);
    console.log('GARDEN_BOOKINGS users=12 accepted=5 solo=2 conflicts=6 released=5 %s',summarize(attempts));
}

const browser = await chromium.launch();
try {
    const pairs = [];
    for (let i = 0; i < pairCount; i++) pairs.push(await makePair(browser, !single));
    const start = performance.now();
    const results = await Promise.all(pairs.map(async ({ alice, bob }) => {
        const lanes = Array.from({ length: lanesPerUser }, (_, i) => i);
        const responses = await Promise.all(lanes.flatMap(i => [traffic(alice, bob, i), traffic(bob, alice, i)]));
        return responses.flat();
    }));
    const elapsed = (performance.now() - start) / 1000;
    const all = results.flat();
    assert.equal(all.length, pairCount * 2 * lanesPerUser * requestsPerLane);
    assert.equal(new Set(all.map(s => s.upstream)).size, single ? 1 : 2, 'Unexpected number of application replicas');
    for (const [index, { alice, bob }] of pairs.entries()) {
        const ids = results[index].filter(s => s.op === 'send').map(s => s.sent);
        assert.equal(new Set(ids).size, lanesPerUser * 2 * requestsPerLane / 6);
        for (const [viewer, peer] of [[alice, bob], [bob, alice]]) {
            const actual = await viewer.page.evaluate(async id => {
                const r = await fetch('/web/chat/' + encodeURIComponent(id) + '/history', { cache: 'no-store' });
                return (await r.json()).items.map(m => m._id);
            }, peer.id);
            assert.deepEqual(actual.sort(), [...ids].sort(), 'All acknowledged messages visible on both sides');
        }
    }
    console.log('STACK_LOAD users=%d lanes=%d replicas=%d %s writes=%d rps=%s',
        pairs.length * 2, pairs.length * 2 * lanesPerUser, single ? 1 : 2, summarize(all),
        all.filter(s => s.op === 'send').length, (all.length / elapsed).toFixed(1));
    for (const name of new Set(all.map(s => s.op))) {
        console.log('STACK_OP %s %s', name, summarize(all.filter(s => s.op === name)));
    }
    if (single) await bookings(pairs.flatMap(({alice,bob}) => [alice,bob]));
} finally {
    await browser.close();
}
