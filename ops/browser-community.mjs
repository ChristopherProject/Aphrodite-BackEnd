// Three real browser contexts over the disposable two-replica Compose stack.
// All reports target in-test content. No external moderation services are used.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { account, makePair } from './test-pair.mjs';

const browser = await chromium.launch({ args: [
    '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'
] });
const prepare = async (user, path) => {
    await user.page.goto(user.origin + path, { waitUntil: 'domcontentloaded' });
    await user.page.waitForFunction(() => window.sseOpens > 0 && window.aphroditeI18nReady);
};
async function submitReport(page, trigger) {
    await page.locator(trigger).click();
    const modal = page.locator('#reportDialog');
    await modal.locator('select').selectOption('spam');
    await modal.locator('textarea').fill('Synthetic test case');
    const sent = page.waitForResponse(r => r.url().endsWith('/web/reports'));
    await modal.locator('button[type=submit]').click();
    assert.equal((await sent).status(), 200);
    await modal.locator('form > button').click();
}

try {
    const { alice, bob } = await makePair(browser);
    const carol = await account(browser, alice.origin);
    const a = alice.page, b = bob.page;
    await b.setViewportSize({ width:390, height:844 });
    await prepare(alice, '/feed');
    await a.locator('#newStory').click();
    await a.locator('#storyCompose input').setInputFiles('src/main/resources/static/images/aphrodite-192.png');
    await a.locator('#storyCompose textarea').fill('24 hour test');
    await a.locator('#storyCompose [type=submit]').click();
    await a.locator('#storyList button').waitFor();
    await prepare(bob, '/feed');
    await b.locator('#storyList button').click();
    await b.waitForFunction(() => document.querySelector('#storyMedia img')?.naturalWidth > 0);
    assert.equal(await b.locator('#storyCaption').textContent(), '24 hour test');
    const visible = await (await b.request.get(bob.origin + '/web/stories')).json();
    assert.equal(visible.items[0].expires - visible.items[0].created, 86400);
    const stranger = await (await carol.page.request.get(carol.origin + '/web/stories')).json();
    assert.equal(stranger.items.length, 0);
    await submitReport(b, '#flagStory');
    await b.locator('#closeStory').click();
    await a.locator('#storyList button').click();
    a.once('dialog', d => d.accept());
    await a.locator('#deleteStory').click();
    await a.locator('#storyList button').waitFor({ state:'detached' });
    assert.equal((await (await b.request.get(bob.origin + '/web/stories')).json()).items.length, 0);
    await prepare(bob, '/profile/' + alice.id);
    await submitReport(b, '[data-report-kind=user]');
    console.log('STORIES_OK 24h mutual_visibility author_removal user_report story_report');

    await prepare(alice, '/groups');
    await a.locator('#newGroupBtn').click();
    await a.locator('#newGroupForm input[name=name]').fill('Three peers');
    await a.locator('#newGroupForm button[type=submit]').click();
    await a.locator('#roomTitle').filter({hasText:'Three peers'}).waitFor();
    await a.locator('#roomCall').waitFor();
    const room = await a.locator('#roomCall').getAttribute('data-room-id');
    assert.ok(room);
    await a.locator('#roomMembers').click();
    for (const user of [bob, carol]) {
        await a.locator('#memberName').fill(user.username);
        await a.locator('#memberFind').click();
        await a.locator('#memberMatch .person-row').filter({hasText:user.username}).locator('button').click();
        await a.locator('.roster-row').filter({hasText:user.username}).waitFor();
    }
    await a.locator('#memberClose').click();
    const users = [alice, bob, carol];
    await Promise.all(users.map(user => prepare(user, '/groups?room=' + room)));
    await Promise.all(users.map(user => user.page.locator('#roomCall').click()));
    await Promise.all(users.map(user => user.page.waitForFunction(() => {
        const videos = Array.from(document.querySelectorAll('.room-video .remote video'));
        return videos.length === 2 && videos.every(v => v.videoWidth > 0 && !v.paused
            && v.srcObject?.getAudioTracks().some(track => track.readyState === 'live' && !track.muted));
    }, null, {timeout: 42000})));
    for (const kind of ['mic','camera']) {
        await b.locator('[data-video=' + kind + ']').click();
        const off = await b.locator('.room-video .self video').evaluate((node, kind) =>
            node.srcObject.getTracks().some(t => t.kind === kind && !t.enabled), kind === 'mic' ? 'audio' : 'video');
        assert.equal(off, true);
        await b.locator('[data-video=' + kind + ']').click();
    }
    await carol.page.locator('[data-video=end]').click();
    await a.waitForFunction(() => document.querySelectorAll('.room-video .remote').length === 1);
    await Promise.all([a,b].map(page => page.locator('[data-video=end]').click()));
    console.log('GROUP_VIDEO_OK members=3 directed_streams=6 replicas=2 audio video mute camera leave');
} finally {
    await browser.close();
}
