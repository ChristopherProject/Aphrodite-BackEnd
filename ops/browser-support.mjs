// Browser journey with synthetic accounts on the disposable local Compose stack.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

const browser = await chromium.launch();
try {
    const { alice, bob } = await makePair(browser, false, false);
    const page = alice.page;
    await page.setViewportSize({width:390,height:844});
    await page.goto(alice.origin + '/settings', {waitUntil:'domcontentloaded'});
    await page.locator('a[href="/support"]').click();
    const form = page.locator('#supportForm');
    const text = 'Repeat an online board game on Friday';
    await form.locator('select').selectOption('feedback');
    await form.locator('textarea').fill(text);
    const sent = page.waitForResponse(r => r.url().endsWith('/web/support') && r.request().method() === 'POST');
    await form.locator('button').click();
    const created = await sent;
    assert.equal(created.status(),200);
    const {id} = await created.json();
    assert.ok(id);
    const summary = page.locator('#supportList summary');
    await summary.waitFor();
    assert.equal(await form.locator('textarea').inputValue(), '');
    const mine = await page.request.get(alice.origin + '/web/support');
    assert.match(mine.headers()['cache-control'],/no-store/);
    const inbox = (await mine.json()).items;
    assert.equal(inbox.length,1);
    assert.equal(inbox[0].category,'feedback');
    assert.equal(inbox[0].text,undefined);
    assert.deepEqual((await (await bob.page.request.get(bob.origin + '/web/support')).json()).items,[]);
    await summary.click();
    const body = page.locator('#supportList .support-body');
    await body.waitFor();
    assert.equal(await body.textContent(),text);
    const control = key => page.locator('#supportList [data-action="' + key + '"]');
    page.once('dialog', d => d.accept());
    await control('close').click();
    await body.waitFor({state:'detached'});
    await summary.click();
    await body.waitFor();
    assert.equal(await control('close').count(),0);
    page.once('dialog', d => d.accept());
    await control('delete').click();
    await summary.waitFor({state:'detached'});
    assert.deepEqual((await (await page.request.get(alice.origin + '/web/support')).json()).items,[]);
    console.log('SUPPORT_OK submit private_queue details close delete');
} finally { await browser.close(); }
