// Full first-contact and group/channel journeys using only the visible app.
// The pair is disposable and receives registration codes in the local Mailpit.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

async function openRoom(user, path, name) {
    await user.page.goto(user.origin + '/' + path, { waitUntil: 'domcontentloaded' });
    await user.page.locator('.room-open').filter({ hasText: name }).click();
}

async function createRoom(owner, peer, path, name) {
    const page = owner.page;
    await page.goto(owner.origin + '/' + path, { waitUntil: 'domcontentloaded' });
    await page.locator('#newGroupBtn').click();
    await page.locator('#newGroupForm input[name=name]').fill(name);
    await page.locator('#newGroupForm button[type=submit]').click();
    await page.locator('#roomTitle').filter({ hasText: name }).waitFor();
    await page.locator('#roomMembers').click();
    await page.locator('#memberName').fill(peer.username);
    await page.locator('#memberFind').click();
    await page.locator('#memberMatch .person-row').filter({ hasText: peer.username }).locator('button').click();
    const row = page.locator('.roster-row').filter({ hasText: peer.username });
    await row.waitFor();
    assert.equal(await row.getAttribute('data-writer'), path === 'groups' ? 'true' : 'false');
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
    await a.locator('#newChat').click();
    await a.locator('#contactSearch').fill(bob.username);
    await a.locator('#findUserBtn').click();
    await a.locator('#findContact .person-result .person-row').filter({ hasText: bob.username }).locator('button').click();
    await a.locator('#activeName').filter({ hasText: bob.username }).waitFor();
    await b.locator('#newChat').click();
    await b.locator('.person-requests .person-row').filter({ hasText: alice.username }).locator('.primary').click();
    await b.locator('#activeName').filter({ hasText: alice.username }).waitFor();
    await Promise.all([a, b].map(page => page.waitForFunction(() => window.sseOpens > 0)));
    await a.locator('#messageInput').fill('first message');
    await a.locator('#sendBtn').click();
    await b.locator('#messages .bubble').filter({ hasText: 'first message' }).waitFor();
    await b.locator('#messages .bubble .message-menu summary').first().click();
    await b.locator('#messages [data-action=forward]').first().click();
    await b.locator('#recipientDialog .recipient').filter({ hasText: alice.username }).click();
    await a.locator('#messages .bubble.other').filter({ hasText: 'first message' }).waitFor();

    await createRoom(alice, bob, 'groups', 'Shared test group');
    await openRoom(bob, 'groups', 'Shared test group');
    await post(b, 'member post');
    await a.locator('#roomMessages .room-text').filter({ hasText: 'member post' }).waitFor();
    await b.locator('#roomBack').click();
    await b.locator('.room-open').waitFor();
    await createRoom(alice, bob, 'channels', 'Shared test channel');
    await post(a, 'owner announcement');
    await openRoom(bob, 'channels', 'Shared test channel');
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
    await b.goto(bob.origin + '/channels', { waitUntil: 'domcontentloaded' });
    await b.locator('#roomIndex .list-empty').waitFor();
    console.log('SOCIAL_OK mutual_contact forward group_chat channel_roles mobile members');
} finally {
    await browser.close();
}
