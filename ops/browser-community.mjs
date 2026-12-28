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
async function presentation(sender, recipients) {
    // Capture only a generated canvas inside each disposable run.
    await sender.evaluate(() => {
        const video = document.querySelector('.room-video .self video');
        window.capturedCamera = video.srcObject.getVideoTracks()[0];
        navigator.mediaDevices.getDisplayMedia = async () => {
            const canvas = document.createElement('canvas');
            canvas.width = 480;
            canvas.height = 360;
            const ctx = canvas.getContext('2d');
            const stream = canvas.captureStream(12);
            const screen = window.sharedDisplay = stream.getVideoTracks()[0];
            const paint = setInterval(() => {
                if (screen.readyState === 'ended') return clearInterval(paint);
                ctx.fillStyle = '#172ac8';
                ctx.fillRect(0,0,480,360);
                ctx.fillStyle = 'white';
                ctx.fillText(String(performance.now()),12,24);
            }, 80);
            return stream;
        };
    });
    const button = sender.locator('[data-video=screen]');
    await button.click();
    await sender.waitForFunction(() => window.sharedDisplay && !window.capturedCamera.enabled);
    await Promise.all(recipients.map(page => page.waitForFunction(() =>
        [...document.querySelectorAll('.room-video .remote video')].some(video => {
            if (!video.videoWidth) return false;
            const ctx = document.createElement('canvas').getContext('2d');
            ctx.drawImage(video,0,0,1,1);
            const [r,g,b] = ctx.getImageData(0,0,1,1).data;
            return r < 65 && g < 95 && b > 155;
        }))));
    await button.click();
    await sender.waitForFunction(() => window.sharedDisplay.readyState === 'ended'
        && window.capturedCamera.enabled && window.capturedCamera.readyState === 'live');
}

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
    const expectSfu = process.env.APHRODITE_TEST_SFU === 'true';
    if (!expectSfu) {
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
        const protectedPath = visible.items[0].url;
        assert.match(protectedPath, /^\/web\/stories\/[^/]+\/media$/);
        assert.equal((await carol.page.request.get(carol.origin + protectedPath)).status(), 404);
        await b.locator('#storyReply input').fill('Great photo');
        const replySent = b.waitForRequest(r => r.method() === 'POST' && r.url().endsWith('/reply'));
        await b.locator('#storyReply button').click();
        const fields = new URLSearchParams((await replySent).postData());
        assert.deepEqual([...fields.keys()].sort(), ['clientId', 'message']);
        assert.match(fields.get('message'), /^e2e1:/);
        assert.doesNotMatch(fields.get('message'), /Great photo|📸/);
        await b.waitForFunction(() => document.querySelector('#storyReply input').value === '');
        await submitReport(b, '#flagStory');
        await b.locator('#closeStory').click();
        await a.locator('#storyList button').click();
        await a.locator('#storyViews summary').click();
        await a.locator('#storyViews p').filter({hasText:bob.username}).waitFor();
        a.once('dialog', d => d.accept());
        await a.locator('#deleteStory').click();
        await a.locator('#storyList button').waitFor({ state:'detached' });
        assert.equal((await (await b.request.get(bob.origin + '/web/stories')).json()).items.length, 0);
        assert.equal((await b.request.get(bob.origin + protectedPath)).status(), 404);
        await prepare(alice, '/chat');
        await a.locator('#chatList .contact-open').first().click();
        await a.locator('.bubble.other').filter({hasText:'↪ 📸 Great photo'}).waitFor();
        await prepare(bob, '/profile/' + alice.id);
        await submitReport(b, '[data-report-kind=user]');
        console.log('STORIES_OK 24h mutual_visibility encrypted_reply author_removal user_report story_report');

    }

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
    if (expectSfu) {
        for (const user of users) {
            await user.page.route('http://127.0.0.1:7880/**', route => route.continue());
        }
    }
    await Promise.all(users.map(user => user.page.locator('#roomCall').click()));
    const transport = expectSfu ? 'sfu' : 'mesh';
    await Promise.all(users.map(user =>
        user.page.locator('.room-video[data-transport=' + transport + ']').waitFor()));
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
    await presentation(a, [b, carol.page]);
    await carol.page.locator('[data-video=end]').click();
    await a.waitForFunction(() => document.querySelectorAll('.room-video .remote').length === 1);
    await Promise.all([a,b].map(page => page.locator('[data-video=end]').click()));
    console.log('GROUP_VIDEO_OK members=3 directed_streams=6 replicas=2 audio video mute camera leave screen', transport);
} finally {
    await browser.close();
}
