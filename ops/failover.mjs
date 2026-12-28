import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import { makePair } from './test-pair.mjs';
import { withStopped } from './ci-stack.mjs';

async function nodeAt(port) {
    const res = await fetch('http://127.0.0.1:' + port + '/login', { redirect: 'error' });
    assert.equal(res.status, 200);
    await res.body.cancel();
    const upstream = res.headers.get('x-aphrodite-upstream');
    assert.ok(upstream);
    return upstream;
}

async function send(from, to, message) {
    return from.page.evaluate(async ({ id, message }) => {
        const response = await fetch('/web/chat/' + encodeURIComponent(id) + '/send', {
            method: 'POST', body: new URLSearchParams({ message: await window.ChatE2EE.seal('direct', id, {text:message}) })
        });
        return response.ok && (await response.json()).ok;
    }, { id: to.id, message });
}

const browser = await chromium.launch({ args: [
    '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'
] });
try {
    const { alice, bob } = await makePair(browser, true);
    const page = bob.page;
    // Identify the exact replica holding this stream through the CI-only Nginx header.
    const current = bob.upstream;
    const primary = await nodeAt(8080);
    const secondary = await nodeAt(8081);
    assert.ok(current === primary || current === secondary, 'Identify serving node');
    await page.waitForFunction(() => window.sseOpens === 1 && window.AphroditeRequestAuth?.hasChain());
    await page.evaluate(async () => { await window.ChatE2EE.ready(); });
    await page.locator('#chatList .contact-name').click();
    assert.ok(await send(alice, bob, 'before failover'));
    const bubble = text => page.locator('#messages .bubble').filter({ hasText: text });
    await bubble('before failover').waitFor();
    await alice.page.locator('#chatList .contact-name').click();
    // Both clients must have opened the right peer and processed traffic before dialing.
    await alice.page.locator('#messages .bubble').filter({ hasText: 'before failover' }).waitFor();
    assert.ok(await send(bob, alice, 'ready to call'));
    await alice.page.locator('#messages .bubble').filter({ hasText: 'ready to call' }).waitFor();
    await alice.page.locator(`#chatHeader [data-call-mode=audio][data-call-user="${bob.id}"]`).click();
    await alice.page.locator('.call-overlay[data-state=outgoing]').waitFor();
    await page.locator('.call-overlay[data-state=incoming] #acceptBtn').click();
    for (const p of [alice.page, page]) {
        await p.locator('.call-overlay[data-state=in-call]').waitFor();
        await p.waitForFunction(() => document.getElementById('remoteAudio').currentTime > 0);
        await p.evaluate(() => { window.audioBefore = document.getElementById('remoteAudio').srcObject; });
    }
    const began = performance.now();
    const recovered = page.waitForResponse(r => r.url().includes('/web/events?resumeCall=') && r.ok(), { timeout: 60000 });
    await withStopped(current === primary ? 'app' : 'app2', async () => {
        const replacement = (await recovered).headers()['x-aphrodite-upstream']?.split(', ').at(-1);
        assert.equal(replacement, current === primary ? secondary : primary);
        await page.waitForFunction(() => window.sseOpens >= 2 && window.sseCloses > 0);
        const elapsed = Math.round(performance.now() - began);
        await Promise.all([alice.page, page].map(p => p.waitForFunction(() => {
            const audio = document.getElementById('remoteAudio');
            return audio.srcObject === window.audioBefore && !audio.paused
                && !!document.querySelector('.call-overlay[data-state=in-call]')
                && audio.srcObject.getAudioTracks().some(t => t.readyState === 'live' && !t.muted);
        })));
        // Hangup sent by the peer must reach the rebound SSE route, not a 20s heartbeat.
        await alice.page.locator('#hangupBtn').click();
        await page.locator('.call-overlay').waitFor({state:'hidden',timeout:7000});
        console.log('CALL_FAILOVER_OK retained_audio=true rebound_hangup=true');
        assert.ok(await send(alice, bob, 'on surviving replica'));
        await bubble('on surviving replica').waitFor();
        assert.equal(await bubble('before failover').count(), 1);
        assert.equal(await bubble('on surviving replica').count(), 1);
        console.log('FAILOVER_OK reconnect_ms=%d originals=1 new_messages=1', elapsed);
    });
    // Do not start a second outage while Docker DNS or Nginx still excludes the restored replica.
    await Promise.all([alice.page.context().close(),bob.page.context().close()]);
    const available = new Set();
    for (let i = 0; i < 30 && available.size < 2; i++) {
        const node = await nodeAt(8082);
        available.add(node.split(', ').at(-1));
        if (available.size < 2) await new Promise(resolve => setTimeout(resolve, 500));
    }
    assert.ok(available.has(primary) && available.has(secondary), 'Both replicas rejoined the balanced pool');
} finally {
    await browser.close();
}
