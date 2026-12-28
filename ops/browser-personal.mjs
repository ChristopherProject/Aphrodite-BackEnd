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
    for (const page of [a,b]) {
        await page.locator('#safetyCheck').click();
        await page.locator('#safetyCode').waitFor();
    }
    assert.equal(await a.locator('#safetyCode').textContent(), await b.locator('#safetyCode').textContent());
    const image = await b.locator('#safetyQr').getAttribute('src');
    await a.locator('#readSafetyQr').setInputFiles({name:'qr.gif', mimeType:'image/gif',
        buffer:Buffer.from(image.split(',')[1], 'base64')});
    await a.locator('#safetyCheck[data-status="verified"]').waitFor();
    await b.locator('#confirmIdentity').click();
    await b.locator('#safetyCheck[data-status="verified"]').waitFor();
    await a.locator('#safetyCheck').click();
    await a.locator('#generateRecovery').click();
    const key = await a.locator('#snapshotKey').textContent();
    await a.locator('#snapshotSaved').check();
    const sent = a.waitForResponse(r => r.url().endsWith('/web/secret-chat/backup') && r.request().method()==='PUT');
    await a.locator('#createSnapshot').click();
    const snapshot = await sent;
    assert.ok(snapshot.ok());
    const data = snapshot.request().postData();
    assert.ok(!data.includes(key) && !data.includes('Private across replicas'));
    await a.locator('#secretPanel output:not(:empty)').waitFor();
    await a.locator('#secretPanel .close-device').click();
    await a.locator('#safetyCheck').click();
    await a.locator('#restoreKey').fill(key);
    await a.locator('#restoreSnapshot').click();
    await a.locator('#secretPanel output:not(:empty)').waitFor();
    assert.equal(await a.locator('#restoreKey').count(), 0, 'restored encrypted local history');
    await a.locator('#secretPanel .close-device').click();
    await a.locator('#safetyCheck').click();
    a.once('dialog', d => d.accept());
    const removed = a.waitForResponse(r => r.request().method() === 'DELETE' && r.url().includes('secret-chat/backup'));
    await a.locator('#removeSnapshot').click();
    assert.ok((await removed).ok());
    await a.locator('#secretPanel .close-device').click();
    // Simulate enrollment on a second disposable browser for the same synthetic owner.
    await a.evaluate(async () => {
        const next = nacl.box.keyPair();
        await fetch('/web/secret-chat/keys', {method:'POST', headers:{'Content-Type':'application/json'},
            body:JSON.stringify({publicKey:'box1:' + SecretChatCrypto.bytesToBase64(next.publicKey)})});
    });
    await send(b, 'Hold for identity check');
    await b.locator('#safetyCheck[data-status="changed"]').waitFor();
    assert.equal(await b.locator('#messageInput').inputValue(), 'Hold for identity check');
    console.log('TRUST_OK qr_scan manual_compare key_change encrypted_snapshot restore delete');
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
