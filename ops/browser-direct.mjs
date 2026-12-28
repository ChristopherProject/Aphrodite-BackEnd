// Two disposable accounts on separate replicas. All actions go through the UI.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

const browser = await chromium.launch();
try {
    const {alice, bob} = await makePair(browser);
    const a = alice.page, b = bob.page;
    const visible = (p, selector) => p.locator(selector).first().waitFor({timeout: 15000});
    const open = p => p.locator('#chatList .contact-name').click();
    const send = async (p, text) => {
        await p.locator('#messageInput').fill(text);
        await p.locator('#sendBtn').click();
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
    await open(b);
    await visible(a, '.receipt[data-state=read]');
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
    await b.locator('#messageSearch input').fill('sunset');
    await b.locator('#messageSearch input').press('Enter');
    await b.locator('#matches button').filter({hasText:'Aegean sunset'}).click();
    await visible(b, '.message-line.matched');
    const chooser = a.waitForEvent('filechooser');
    await a.locator('#attachBtn').click();
    await (await chooser).setFiles('src/main/resources/static/images/aphrodite-192.png');
    await b.waitForFunction(() => document.querySelector('.inline-photo')?.naturalWidth > 0);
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
    await a.goto(alice.origin + '/settings', {waitUntil:'domcontentloaded'});
    await a.locator('#themeChoice').selectOption('dark');
    await a.locator('#wallChoice').selectOption('iris');
    await a.goto(alice.origin + '/chat', {waitUntil:'domcontentloaded'});
    await visible(a, 'html[data-theme=dark][data-wall=iris]');
    await a.waitForFunction(() => !!navigator.serviceWorker?.controller);
    const manifest = await a.request.get(alice.origin + '/manifest.webmanifest');
    assert.equal((await manifest.json()).display, 'standalone');
    await a.context().setOffline(true);
    await a.reload({waitUntil:'domcontentloaded'});
    await a.getByText('Riprova', {exact:true}).waitFor();
    console.log('DIRECT_OK delivery read unread typing quote reaction search upload pin mute archive theme pwa offline');
} finally {
    await browser.close();
}
