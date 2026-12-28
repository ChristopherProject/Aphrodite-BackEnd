// Two web sessions on different replicas exercise persistent, account-scoped direct chat features.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

process.env.PW_EXPERIMENTAL_SERVICE_WORKER_NETWORK_EVENTS = '1';
const browser = await chromium.launch();
try {
    const {alice, bob} = await makePair(browser);
    const a = alice.page, b = bob.page;
    const open = page => page.locator('#chatList .contact-open').first().click();
    const send = async text => {
        await a.locator('#messageInput').fill(text);
        await a.locator('#sendBtn').click();
    };
    const plan = async (after, lifetime) => {
        await a.locator('#planBtn').click();
        const value = await a.evaluate(seconds => {
            const when = new Date(Date.now() + seconds * 1000);
            return new Date(when.getTime() - when.getTimezoneOffset() * 60000).toISOString().slice(0, 19);
        }, after);
        await a.locator('#sendAt').fill(value);
        await a.locator('#lifetime').selectOption(String(lifetime));
        await a.locator('#planDialog [type=submit]').click();
        await a.locator('#sendPlan').waitFor();
    };
    await a.setViewportSize({width: 390, height: 844});
    await a.locator('#manageFolders').click();
    await a.locator('#folderName').fill('Colleagues');
    await a.locator('#folderMembers input').first().check();
    await a.locator('#folderDialog [type=submit]').click();
    await a.locator('#folderTabs button').waitFor();
    await a.reload({waitUntil:'domcontentloaded'});
    await a.locator('#folderTabs button').filter({hasText:'Colleagues'}).click();
    assert.equal(await b.locator('#folderTabs button').count(), 0);
    await open(a);
    await open(b);

    // Keep the text offline across navigation. Reopen the page once connectivity returns.
    await a.context().setOffline(true);
    await a.waitForFunction(() => !navigator.onLine);
    await send('Recover this draft automatically');
    await a.locator('#pendingTexts .queued-text').waitFor();
    await a.goto('about:blank');
    await a.context().setOffline(false);
    await a.goto(alice.origin + '/chat', {waitUntil:'domcontentloaded'});
    await open(a);
    await b.locator('.bubble.other').filter({hasText:'Recover this draft automatically'}).waitFor();
    await a.locator('.bubble.me').filter({hasText:'Recover this draft automatically'}).waitFor();

    // Simulate the connection breaking after the server already persisted the send.
    const path = '**/web/chat/' + bob.id + '/send';
    const attempts = [];
    await a.route(path, async route => {
        const form = new URLSearchParams(route.request().postData());
        assert.ok(form.get('message')?.startsWith('e2e1:'));
        assert.ok(!form.get('message').includes('Never duplicated'));
        attempts.push(form.get('clientId'));
        if (attempts.length > 1) return route.continue();
        await route.fetch();
        await route.abort('failed');
    });
    const retry = a.waitForResponse(r => r.url().endsWith('/send') && attempts.length > 1);
    await send('Never duplicated');
    assert.equal((await retry).status(), 200);
    await a.unroute(path);
    assert.ok(attempts[0]);
    assert.equal(attempts[0], attempts[1]);
    await b.reload({waitUntil:'domcontentloaded'});
    await open(b);
    await b.locator('.bubble.other').filter({hasText:'Never duplicated'}).waitFor();
    assert.equal(await b.locator('.bubble.other').filter({hasText:'Never duplicated'}).count(), 1);
    console.log('Folder, durable offline outbox and idempotent retry passed');

    await b.locator('#searchEverywhere').click();
    await b.locator('#globalDialog input').fill('never DUPLICATED');
    await b.locator('#globalDialog input').press('Enter');
    await b.locator('#globalMatches button').filter({hasText:'Never duplicated'}).click();
    await b.locator('.message-line.matched').waitFor();
    const bytes = Buffer.from('%PDF-1.4\n%%EOF\n');
    const encryptedDownload = b.waitForResponse(r => r.url().includes('/web/chat/document/'));
    const chooseFile = a.waitForEvent('filechooser');
    await a.locator('#attachBtn').click();
    await (await chooseFile).setFiles({name:'minutes.pdf', mimeType:'application/pdf', buffer:bytes});
    const link = b.locator('a.chat-document').filter({hasText:'minutes.pdf'});
    await link.waitFor();
    const file = await encryptedDownload;
    assert.equal(file.status(), 200);
    assert.match(file.headers()['content-disposition'], /^attachment/);
    assert.match(file.headers()['content-type'], /^application\/octet-stream/);
    assert.equal(file.headers()['x-content-type-options'], 'nosniff');
    assert.notDeepEqual(await file.body(), bytes);
    assert.ok(!file.headers()['content-disposition'].includes('minutes.pdf'));
    assert.match(await link.getAttribute('href'), /^blob:/);
    const download = b.waitForEvent('download');
    await link.click();
    const restored = await download;
    assert.equal(restored.suggestedFilename(), 'minutes.pdf');
    const chunks = [];
    for await (const chunk of await restored.createReadStream()) chunks.push(chunk);
    assert.deepEqual(Buffer.concat(chunks), bytes);
    console.log('Global search jump and attachment-only document download passed');

    await plan(3600, 0);
    await send('Cancelled schedule');
    const cancelled = a.waitForResponse(r => r.request().method() === 'DELETE' && r.url().includes('/scheduled/'));
    await a.locator('.scheduled-text button').click();
    assert.equal((await (await cancelled).json()).ok, true);
    await a.locator('.scheduled-text').waitFor({state:'hidden'});
    await plan(10, 10);
    await send('Scheduled and temporary');
    await a.locator('.scheduled-text').filter({hasText:'Scheduled and temporary'}).waitFor();
    assert.equal(await b.locator('.bubble.other').filter({hasText:'Scheduled and temporary'}).count(), 0);
    await a.goto('about:blank');
    const disappearing = b.locator('.bubble.other').filter({hasText:'Scheduled and temporary'});
    await disappearing.waitFor({timeout:30000});
    await disappearing.locator('.chat-expiry').waitFor();
    await disappearing.waitFor({state:'detached'});
    await b.reload({waitUntil:'domcontentloaded'});
    await open(b);
    await b.locator('a.chat-document').waitFor();
    assert.equal(await disappearing.count(), 0);
    assert.equal(await b.locator('.bubble.other').filter({hasText:'Cancelled schedule'}).count(), 0);
    console.log('EXTRAS_OK folders outbox retry search documents schedule cancel expiry');
} finally {
    await browser.close();
}
