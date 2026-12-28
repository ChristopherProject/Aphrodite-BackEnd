import assert from 'node:assert/strict';
import {chromium} from 'playwright';
import {makePair} from './test-pair.mjs';

process.env.PW_EXPERIMENTAL_SERVICE_WORKER_NETWORK_EVENTS = '1';
const browser = await chromium.launch();
try {
    const {alice, bob} = await makePair(browser);
    const a = alice.page, b = bob.page;
    await b.setViewportSize({width:390,height:844});
    const open = page => page.locator('#chatList .contact-open').first().click();
    const send = async (page, text) => {
        await page.locator('#messageInput').fill(text);
        await page.locator('#sendBtn').click();
    };
    const text = 'Shared pinned reminder';
    await open(a);
    await a.locator('#messageInput').fill('Draft survives reload');
    await a.reload({waitUntil:'domcontentloaded'});
    await open(a);
    assert.equal(await a.locator('#messageInput').inputValue(), 'Draft survives reload');
    await send(a, text);
    await b.locator('#activityBadge').waitFor();
    await b.locator('#openActivity').click();
    await b.locator('#personalItems a').filter({hasText:alice.username}).first().waitFor();
    await b.locator('#personalItems a[href*="peer="]').waitFor();
    await b.locator('#readAll').click();
    await b.locator('#activityBadge').waitFor({state:'hidden'});
    await b.locator('#personalClose').click();
    await open(b);
    const bubble = b.locator('.bubble.other').filter({hasText:text});
    await bubble.locator('summary').click();
    await bubble.locator('[data-action=pinMessage]').click();
    await a.locator('#jumpPin').filter({hasText:text}).waitFor();
    await a.locator('#unpinMessage').click();
    await b.locator('#directPin').waitFor({state:'hidden'});
    await bubble.locator('summary').click();
    await bubble.locator('[data-action=bookmark]').click();
    await b.locator('#personalItems article').filter({hasText:text}).waitFor();
    await b.locator('#personalNote textarea').fill('Personal note');
    await b.locator('#personalNote button').click();
    await b.locator('#personalItems article').filter({hasText:'Personal note'}).waitFor();
    assert.equal((await (await a.request.get(alice.origin + '/web/personal/saved')).json()).items.length, 0);
    await b.locator('[data-space=offline]').click();
    await b.locator('#keepOffline').check();
    await b.locator('#personalClose').click();
    console.log('Private saved messages, drafts, notification center and shared pin passed');
    for (const page of [a,b]) {
        await page.locator('#secretToggle').click();
        await page.locator('#secretToggle[aria-pressed=true]').waitFor();
    }
    await send(a, 'Private across replicas');
    await b.locator('.bubble.other.secret').filter({hasText:'Private across replicas'}).waitFor();
    console.log('SECRET_OK two_replicas one_recipient');
    await b.waitForFunction(() => !!navigator.serviceWorker?.controller);
    await b.context().setOffline(true);
    await b.reload({waitUntil:'domcontentloaded'});
    await b.locator('#offlineHistory summary').click();
    await b.locator('#offlineHistory p').filter({hasText:text}).waitFor();
    assert.equal(await b.locator('#offlineHistory').getByText('Private across replicas').count(), 0);
    await b.locator('#forgetLocal').click();
    assert.equal(await b.locator('#offlineHistory').isVisible(), false);
    await b.context().setOffline(false);
    console.log('PERSONAL_OK offline_reader forget saved notes pins activity drafts');
} finally { await browser.close(); }
