import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import { makePair } from './test-pair.mjs';
import { withStopped } from './ci-stack.mjs';

const browser = await chromium.launch();
try {
    const { alice, bob } = await makePair(browser);
    const page = bob.page;
    const history = page.waitForResponse(r => r.url().endsWith('/history') && r.ok());
    await page.locator('#chatList .contact-name').click();
    await history;
    const stream = () => page.evaluate(() => [window.sseOpens, window.sseCloses, document.hidden]);
    assert.deepEqual(await stream(), [1, 0, false]);
    let checks = 0;
    page.on('response', r => {
        if (new URL(r.url()).pathname.endsWith('/revisions') && r.ok()) checks++;
    });

    const write = async (path, data) => {
        const response = await alice.page.evaluate(async ({ path, data, peer }) => {
            if (data) {
                const field = data.message ? 'message' : 'content';
                data[field] = await window.ChatE2EE.seal('direct', peer, {text: data[field]});
            }
            const res = await fetch('/web/chat/' + path, data
                ? { method: 'POST', body: new URLSearchParams(data) }
                : { method: 'DELETE' });
            return res.json();
        }, { path, data, peer:bob.id });
        assert.equal(response.ok, true, 'Persisted chat mutation');
        return response.message_id;
    };
    const elapsed = [];
    async function measure(action, text, state) {
        const start = performance.now();
        const value = await action();
        await page.locator('#messages .bubble').filter({ hasText: text }).waitFor({ state, timeout: 30000 });
        elapsed.push(Math.round(performance.now() - start));
        return value;
    }
    await withStopped('redis', async () => {
        const id = await measure(() => write(encodeURIComponent(bob.id) + '/send', { message: 'during interruption' }),
            'during interruption', 'visible');
        assert.ok(id);
        const message = 'message/' + encodeURIComponent(id);
        await measure(() => write(message + '/edit', { content: 'updated during interruption' }),
            'updated during interruption', 'visible');
        await measure(() => write(message), 'updated during interruption', 'detached');
        assert.deepEqual(await stream(), [1, 0, false], 'SSE stayed connected throughout');
        assert.ok(checks >= 3, 'Expected revision reads for all three changes');
    });
    console.log('RECOVERY_OK send_ms=%d edit_ms=%d delete_ms=%d checks=%d sse_reconnects=0', ...elapsed, checks);
} finally {
    await browser.close();
}
