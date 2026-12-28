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
} finally {
    await browser.close();
}
