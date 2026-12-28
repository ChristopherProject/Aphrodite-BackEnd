// Full first-contact and group/channel journeys using only the visible app.
// The pair is disposable and receives registration codes in the local Mailpit.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

async function watchDirectory(user, path) {
    await user.page.goto(user.origin + '/' + path, { waitUntil: 'domcontentloaded' });
    await user.page.waitForFunction(() => window.sseOpens > 0);
    await user.page.locator('#roomIndex .list-empty').waitFor();
}

async function leaveRoom(page) {
    await page.locator('#roomMembers').click();
    await page.locator('#roomLeave').click();
    await page.locator('#leaveCancel').click();
    await page.locator('#roomLeave').click();
    await page.locator('#leaveConfirm').click();
    await page.locator('#roomIndex .list-empty').waitFor({ timeout: 5000 });
    assert.equal(await page.locator('#roomCall').isVisible(), false);
}

async function createRoom(owner, peer, path, name) {
    const page = owner.page;
    await page.goto(owner.origin + '/' + path, { waitUntil: 'domcontentloaded' });
    await page.locator('#newGroupBtn').click();
    await page.locator('#newGroupForm input[name=name]').fill(name);
    await page.locator('#newGroupForm button[type=submit]').click();
    await page.locator('#roomTitle').filter({ hasText: name }).waitFor();
    await page.waitForFunction(() => window.sseOpens > 0);
    await invite(page, peer, path);
}

async function invite(page, peer, path) {
    await page.locator('#roomMembers').click();
    await page.locator('#memberName').fill(peer.username);
    await page.locator('#memberFind').click();
    await page.locator('#memberMatch .person-row').filter({ hasText: peer.username }).locator('button').click();
    const row = page.locator('.roster-row').filter({ hasText: peer.username });
    await row.waitFor();
    assert.equal(await row.getAttribute('data-writer'), path === 'groups' ? 'true' : 'false');
    assert.equal(await page.locator('#roomLeave').isVisible(), false);
    await page.locator('#memberClose').click();
}

async function post(page, text) {
    await page.locator('#roomMessage').fill(text);
    await page.locator('#roomComposer button').click();
    await page.locator('#roomMessages .room-text').filter({ hasText: text }).waitFor();
}

const browser = await chromium.launch();
try {
    const { alice, bob } = await makePair(browser, false, false);
    const a = alice.page;
    const b = bob.page;
    await b.setViewportSize({ width: 390, height: 844 });
    assert.equal(await a.locator('#chatList .contact').count(), 0);
    await b.evaluate(() => document.addEventListener('aphrodite-contact-requests', () => window.contactEvent = true));
    await a.locator('#newChat').click();
    await a.locator('#contactSearch').fill(bob.username);
    await a.locator('#findUserBtn').click();
    await a.locator('#findContact .person-result .person-row').filter({ hasText: bob.username }).locator('button').click();
    await a.locator('#activeName').filter({ hasText: bob.username }).waitFor();
    await b.waitForFunction(() => window.contactEvent, null, { timeout: 5000 });
    await b.locator('#requestShortcut').waitFor({ timeout: 5000 });
    assert.equal(await b.locator('#contactRequestBadge').textContent(), '1');
    await b.locator('#requestShortcut').click();
    await b.locator('.person-requests .person-row').filter({ hasText: alice.username }).locator('.primary').click();
    await b.locator('#activeName').filter({ hasText: alice.username }).waitFor();
    await Promise.all([a, b].map(page => page.waitForFunction(() => window.sseOpens > 0)));
    await a.locator('#messageInput').fill('first message');
    await a.locator('#sendBtn').click();
    await b.locator('#messages .bubble').filter({ hasText: 'first message' }).waitFor();
    await b.locator('#messages .bubble .message-menu summary').first().click();
    await b.locator('#messages [data-action=forward]').first().click();
    const forwarding = b.waitForRequest(r => r.url().endsWith('/forward'));
    await b.locator('#recipientDialog .recipient').filter({ hasText: alice.username }).click();
    const forwarded = new URLSearchParams((await forwarding).postData()).get('content');
    assert.ok(forwarded?.startsWith('e2e1:') && !forwarded.includes('first message'));
    await a.locator('#messages .bubble.other').filter({ hasText: 'first message' }).waitFor();

    await watchDirectory(bob, 'groups');
    await createRoom(alice, bob, 'groups', 'Shared test group');
    await b.locator('.room-open').filter({ hasText: 'Shared test group' }).click({ timeout: 5000 });
    await b.locator('#roomCall').waitFor();
    await a.evaluate(() => document.addEventListener('aphrodite-room-changed', e => {
        if (!e.detail.roster) window.postFrame = e.detail;
    }));
    await post(b, 'member post');
    await a.waitForFunction(() => !!window.postFrame, null, { timeout: 5000 });
    await a.locator('#roomMessages .room-text').filter({ hasText: 'member post' }).waitFor({ timeout: 5000 });
    const room = await b.locator('#roomCall').getAttribute('data-room-id');
    const message = await b.locator('#roomMessages .bubble').first().getAttribute('data-message-id');
    assert.deepEqual(await a.evaluate(() => Object.keys(window.postFrame).sort()), ['room_id', 'roster', 'type']);
    await b.locator('#roomBack').click();
    await b.locator('.room-open').waitFor();
    await b.goto(bob.origin + '/chat', { waitUntil:'domcontentloaded' });
    await b.locator('#searchEverywhere').click();
    await b.locator('#globalDialog input').fill('member post');
    const scan = b.waitForRequest(r => r.url().includes('/web/chat/window'));
    await b.locator('#globalDialog input').press('Enter');
    assert.equal(new URL((await scan).url()).searchParams.has('q'), false);
    const jump = b.waitForRequest(r => r.isNavigationRequest() && r.url().includes('/groups?'));
    await b.locator('#globalMatches button').filter({hasText:'member post'}).click();
    assert.equal((await jump).url(), bob.origin + '/groups?' + new URLSearchParams({ room, messageId: message }));
    await b.locator('.room-match').filter({ hasText: 'member post' }).waitFor();
    await b.locator('#roomLatest').click();
    await leaveRoom(b);
    await a.locator('#roomCount').filter({ hasText: '1' }).waitFor({ timeout: 5000 });
    await watchDirectory(bob, 'channels');
    await createRoom(alice, bob, 'channels', 'Shared test channel');
    await b.locator('.room-open').filter({ hasText: 'Shared test channel' }).click({ timeout: 5000 });
    await b.locator('#roomReadonly').waitFor();
    assert.equal(await b.locator('#roomCall').isVisible(), false);
    await post(a, 'owner announcement');
    await b.locator('#roomReadonly').waitFor();
    assert.equal(await b.locator('#roomComposer').isVisible(), false);
    await b.locator('#roomMessages .room-text').filter({ hasText: 'owner announcement' }).waitFor();

    await a.locator('#roomMembers').click();
    const member = a.locator('.roster-row').filter({ hasText: bob.username });
    await member.locator('.writer-action').click();
    await a.locator('.roster-row[data-writer=true]').filter({ hasText: bob.username }).waitFor();
    await post(b, 'invited writer');
    await member.locator('.writer-action').click();
    await a.locator('.roster-row[data-writer=false]').filter({ hasText: bob.username }).waitFor();
    await b.locator('#roomReadonly').waitFor();
    await member.locator('.remove-member').click();
    await member.waitFor({ state: 'detached' });
    await a.locator('#memberClose').click();
    await b.locator('#roomIndex .list-empty').waitFor({ timeout: 5000 });
    await invite(a, bob, 'channels');
    await b.locator('.room-open').filter({ hasText: 'Shared test channel' }).click({ timeout: 5000 });
    await leaveRoom(b);
    await a.locator('#roomCount').filter({ hasText: '1' }).waitFor({ timeout: 5000 });
    // The owner must actively choose a replacement. A former reader inherits posting
    // rights and management controls without reloading the other replica.
    await invite(a, bob, 'channels');
    await b.locator('.room-open').filter({ hasText: 'Shared test channel' }).click({ timeout: 5000 });
    await b.locator('#roomReadonly').waitFor();
    await b.locator('#roomMembers').click();
    await b.locator('#roomLeave').waitFor();
    await a.locator('#roomMembers').click();
    await a.locator('#roomTransfer').click();
    assert.equal(await a.locator('#leaveConfirm').isDisabled(), true);
    await a.locator('#roomSuccessor').selectOption({ label: bob.username });
    await a.locator('#leaveCancel').click();
    await a.locator('#roomTransfer').click();
    assert.equal(await a.locator('#leaveConfirm').isDisabled(), true);
    await a.locator('#roomSuccessor').selectOption({ label: bob.username });
    await a.locator('#leaveConfirm').click();
    await a.locator('#roomIndex .list-empty').waitFor({ timeout: 5000 });
    await b.locator('#memberSearch').waitFor({ timeout: 5000 });
    assert.equal(await b.locator('#roomLeave').isVisible(), false);
    await b.locator('#memberClose').click();
    await post(b, 'new owner announcement');
    console.log('SOCIAL_OK contact_sse mutual_contact forward group_sse room_search channel_roles mobile leave ownership_transfer');
} finally {
    await browser.close();
}
