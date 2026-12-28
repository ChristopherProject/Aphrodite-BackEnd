// Two disposable accounts on separate replicas. All actions go through the UI.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

// In Playwright 1.56 the service worker has its own network session.
// Apply setOffline to both the page and its worker.
process.env.PW_EXPERIMENTAL_SERVICE_WORKER_NETWORK_EVENTS = '1';
const browser = await chromium.launch();
try {
    const {alice, bob} = await makePair(browser);
    const a = alice.page, b = bob.page;
    const visible = (p, selector) => p.locator(selector).first().waitFor({timeout: 15000});
    const open = p => p.locator('#chatList .contact-name').click();
    const send = async (p, text) => {
        await p.locator('#messageInput').fill(text);
        const request = p.waitForRequest(r => r.url().endsWith('/send') && r.url().includes('/web/chat/'));
        await p.locator('#sendBtn').click();
        const form = new URLSearchParams((await request).postData());
        assert.ok(form.get('message')?.startsWith('e2e1:'));
        assert.ok(!form.get('message').includes(text));
        assert.ok(!form.has('quote'));
        await p.locator('.bubble.me').filter({hasText: text}).waitFor();
    };
    const menu = async (p, selector) => {
        await p.locator('#peerMenu summary').click();
        await p.locator(selector).click();
    };
    await b.setViewportSize({width: 390, height: 844});
    await open(a);
    await send(a, 'Aegean sunset');
    await visible(a, '.receipt[data-state=delivered]');
    await visible(b, '.unread-badge');
    await b.reload({waitUntil:'domcontentloaded'});
    await visible(b, '.unread-badge');
    const history = b.waitForResponse(r => r.url().endsWith('/history') && r.url().includes('/web/chat/'));
    await open(b);
    const stored = await (await history).json();
    assert.ok(stored.items[0].message.startsWith('e2e1:'));
    assert.ok(!JSON.stringify(stored).includes('Aegean sunset'));
    await visible(a, '.receipt[data-state=read]');
    const codes = await Promise.all([a,b].map(async page => {
        await page.locator('#e2eeDetails').click();
        await page.locator('#e2eeDialog').waitFor();
        const code = await page.locator('#e2eeDialog output').textContent();
        await page.locator('#e2eeDialog button').click();
        return code;
    }));
    assert.ok(codes[0] === codes[1] && codes[0].replaceAll(' ', '').length === 64);
    console.log('Direct chat delivered and read across replicas after reload');
    await b.locator('#messageInput').fill('draft');
    await visible(a, '#activeTyping');
    await b.locator('.bubble.other summary').click();
    await b.locator('.bubble.other [data-action=reply]').click();
    await send(b, 'Beautiful view');
    await a.locator('.bubble.other blockquote').filter({hasText: 'Aegean sunset'}).waitFor();
    await a.locator('.bubble.other summary').click();
    await a.locator('.bubble.other [data-emoji="👍"]').click();
    await visible(b, '.reaction-bar [data-emoji="👍"]');
    await menu(b, '#findMessages');
    let remoteQuery = false;
    const watchSearch = r => { if (r.url().includes('sunset')) remoteQuery = true; };
    b.on('request', watchSearch);
    await b.locator('#messageSearch input').fill('sunset');
    await b.locator('#messageSearch input').press('Enter');
    await b.locator('#matches button').filter({hasText:'Aegean sunset'}).click();
    await visible(b, '.message-line.matched');
    b.off('request', watchSearch);
    assert.equal(remoteQuery, false, 'search term stays in the browser');
    await a.locator('.bubble.me summary').click();
    await a.locator('.bubble.me [data-action=edit]').click();
    const edited = a.waitForRequest(r => r.url().endsWith('/edit'));
    await a.locator('#editDialog textarea').fill('Evening on the Aegean');
    await a.locator('#editDialog [value=save]').click();
    const update = new URLSearchParams((await edited).postData()).get('content');
    assert.ok(update?.startsWith('e2e1:') && !update.includes('Evening on the Aegean'));
    await b.locator('.bubble.other').filter({hasText:'Evening on the Aegean'}).waitFor();
    console.log('Typing, quoted replies, reactions, local search and encrypted edits verified');
    const chooser = a.waitForEvent('filechooser');
    await a.locator('#attachBtn').click();
    const uploaded = a.waitForResponse(r => r.url().endsWith('/attachment'));
    await (await chooser).setFiles('src/main/resources/static/images/aphrodite-192.png');
    assert.equal((await uploaded).status(), 200, 'Attachment upload status');
    await visible(b, '.inline-photo');
    await b.waitForFunction(() => document.querySelector('.inline-photo')?.naturalWidth > 0);
    assert.match(await b.locator('.inline-photo').getAttribute('src'), /^blob:/);
    console.log('Recipient decoded the uploaded photo');
    for (const key of ['pinned', 'muted', 'archived']) {
        await menu(a, '[data-pref=' + key + ']');
        await a.locator('.contact[data-' + key + '=true]').waitFor({state: 'attached'});
    }
    await a.reload({waitUntil:'domcontentloaded'});
    await a.locator('[data-filter=archived]').click();
    await visible(a, '.contact[data-pinned=true][data-muted=true][data-archived=true]');
    await open(a);
    await menu(a, '[data-pref=archived]');
    await a.locator('[data-filter=all]').click();
    await visible(a, '.contact[data-archived=false]');
    console.log('Pinning, muting, archiving and restoring verified');
    await a.goto(alice.origin + '/settings', {waitUntil:'domcontentloaded'});
    await a.locator('#themeChoice').selectOption('dark');
    await a.locator('#wallChoice').selectOption('iris');
    await a.goto(alice.origin + '/chat', {waitUntil:'domcontentloaded'});
    await visible(a, 'html[data-theme=dark][data-wall=iris]');
    console.log('Theme and wallpaper persisted');
    await a.waitForFunction(() => !!navigator.serviceWorker?.controller);
    const manifest = await a.request.get(alice.origin + '/manifest.webmanifest');
    assert.equal((await manifest.json()).display, 'standalone');
    const cachedPaths = await a.evaluate(async () => {
        const versions = (await caches.keys()).filter(name => /^aphrodite-offline-v\d+$/.test(name));
        if (versions.length !== 1) throw new Error('Expected one active offline cache');
        const cache = await caches.open(versions[0]);
        return (await cache.keys()).map(request => new URL(request.url).pathname).sort();
    });
    assert.deepEqual(cachedPaths, ['/images/aphrodite-192.png', '/js/local-history.js', '/offline.html']);
    await a.context().setOffline(true);
    const offline = await a.reload({waitUntil:'domcontentloaded'});
    assert.equal(offline.fromServiceWorker(), true, 'Worker must handle the offline navigation');
    await a.getByText('Riprova', {exact:true}).waitFor();
    await a.context().setOffline(false);
    await a.getByText('Riprova', {exact:true}).click();
    await visible(a, '#chatList .contact-name');

    // Export historical message keys from one disposable browser. The backup must
    // never enroll its identity on another device or follow messages into the future.
    const settings = async user => {
        await user.page.goto(user.origin + '/settings#chatKeyTransfer', {waitUntil:'domcontentloaded'});
        await user.page.locator('#chatExport').waitFor();
    };
    await settings(alice);
    const saved = a.waitForEvent('download');
    await a.locator('#chatExport').click();
    const download = await saved;
    const chunks = [];
    for await (const chunk of await download.createReadStream()) chunks.push(chunk);
    const buffer = Buffer.concat(chunks);
    const code = await a.locator('#chatExportCode').inputValue();
    assert.ok(code.length === 44 && !buffer.includes(code));
    assert.ok(!buffer.includes('Evening on the Aegean'));
    assert.deepEqual(Object.keys(JSON.parse(buffer.toString())).sort(), ['ciphertext', 'format', 'iv']);
    const restore = async (page, success) => {
        await page.locator('#chatImportFile').setInputFiles({name:download.suggestedFilename(),
            mimeType:'application/json', buffer});
        await page.locator('#chatImportCode').fill(code);
        await page.locator('#chatImport').click();
        await page.waitForFunction(() => !document.getElementById('chatImport').disabled);
        assert.equal(await page.locator('#chatTransferStatus').getAttribute('data-error'), String(!success));
    };
    await settings(bob);
    await restore(b, false);
    // Interrupt a personal-device rotation after publication. A reload must
    // finish the same transition, keeping already delivered text and files.
    async function replace(page, succeeds) {
        const publication = page.waitForRequest(r => r.url().endsWith('/web/chat-keys') && r.method() === 'POST');
        page.once('dialog', d => d.accept());
        await page.locator('#chatRotate').click();
        const body = (await publication).postDataJSON();
        assert.deepEqual(Object.keys(body),['publicKey']);
        await page.locator('#chatRotate:enabled').waitFor();
        assert.equal(await page.locator('#chatTransferStatus').getAttribute('data-error'),String(!succeeds));
        return body.publicKey;
    }
    await a.route('**/web/chat/window',route => route.fulfill({status:503}),{times:1});
    const replacement = await replace(a,false);
    await settings(alice);
    assert.equal(await replace(a,true),replacement);
    await a.goto(alice.origin + '/chat',{waitUntil:'domcontentloaded'});
    await a.evaluate(async () => { await window.ChatE2EE.ready(); });
    await open(a);
    await a.locator('.bubble.me').filter({hasText:'Evening on the Aegean'}).waitFor();
    await a.waitForFunction(() => document.querySelector('.inline-photo')?.naturalWidth > 0);
    console.log('ROTATE_OK personal_key resume_after_interruption archive_text_and_file');
    await a.evaluate(() => window.aphroditeSession.forgetLocal());
    const reopen = async () => {
        await a.goto(alice.origin + '/chat', {waitUntil:'domcontentloaded'});
        await a.evaluate(async () => { await window.ChatE2EE.ready(); });
        await open(a);
        await visible(a, '.bubble.me');
    };
    await reopen();
    const first = a.locator('.bubble.me').filter({hasText:'Evening on the Aegean'});
    assert.equal(await first.count(), 0);
    await settings(alice);
    await restore(a, true);
    await reopen();
    await first.waitFor();
    await a.waitForFunction(() => document.querySelector('.inline-photo')?.naturalWidth > 0);
    console.log('HISTORY_OK encrypted_export owner_binding new_device text_and_file');
    console.log('DIRECT_OK delivery read unread typing quote reaction search upload pin mute archive theme pwa offline');
} finally {
    await browser.close();
}
