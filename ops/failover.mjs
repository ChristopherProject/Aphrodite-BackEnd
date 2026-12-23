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
            method: 'POST', body: new URLSearchParams({ message })
        });
        return response.ok && (await response.json()).ok;
    }, { id: to.id, message });
}

const browser = await chromium.launch();
try {
    const { alice, bob } = await makePair(browser, true);
    const page = bob.page;
    // Identify the exact replica holding this stream through the CI-only Nginx header.
    const streaming = page.waitForResponse(r => r.url().endsWith('/web/events') && r.ok());
    await page.reload({ waitUntil: 'domcontentloaded' });
    const current = (await streaming).headers()['x-aphrodite-upstream'];
    const primary = await nodeAt(8080);
    const secondary = await nodeAt(8081);
    assert.ok(current === primary || current === secondary, 'Identify serving node');
    await page.waitForFunction(() => window.sseOpens === 1);
    await page.locator('#chatList .contact-name').click();
    assert.ok(await send(alice, bob, 'before failover'));
    const bubble = text => page.locator('#messages .bubble').filter({ hasText: text });
    await bubble('before failover').waitFor();
    const began = performance.now();
    const recovered = page.waitForResponse(r => r.url().endsWith('/web/events') && r.ok(), { timeout: 60000 });
    await withStopped(current === primary ? 'app' : 'app2', async () => {
        const replacement = (await recovered).headers()['x-aphrodite-upstream']?.split(', ').at(-1);
        assert.equal(replacement, current === primary ? secondary : primary);
        await page.waitForFunction(() => window.sseOpens >= 2 && window.sseCloses > 0);
        const elapsed = Math.round(performance.now() - began);
        assert.ok(await send(alice, bob, 'on surviving replica'));
        await bubble('on surviving replica').waitFor();
        assert.equal(await bubble('before failover').count(), 1);
        assert.equal(await bubble('on surviving replica').count(), 1);
        console.log('FAILOVER_OK reconnect_ms=%d originals=1 new_messages=1', elapsed);
    });
} finally {
    await browser.close();
}
