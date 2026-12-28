// Two disposable users on separate ports sharing the same two-node test stack.
import {chromium} from 'playwright';
import assert from 'node:assert/strict';
import {makePair} from './test-pair.mjs';

const browser = await chromium.launch({args:['--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream']});
try {
    const {alice, bob} = await makePair(browser);
    const a = alice.page, b = bob.page;
    await b.setViewportSize({width:390,height:844});
    const visible = (p, selector, text) => p.locator(selector).filter({hasText:text}).waitFor();
    const menu = async (p, text, action) => {
        const card = p.locator('#roomMessages .bubble').filter({has:p.locator('.room-text').filter({hasText:text})});
        await card.locator('summary').click();
        await card.locator(action).click();
    };
    await a.goto(alice.origin + '/groups', {waitUntil:'domcontentloaded'});
    await a.locator('#newGroupBtn').click();
    await a.locator('#newGroupForm input[name=name]').fill('Travel plans');
    await a.locator('#newGroupForm [type=submit]').click();
    await visible(a, '#roomTitle', 'Travel plans');
    await a.locator('#roomMembers').click();
    await a.locator('#createInvite').click();
    await a.locator('#inviteQR').waitFor();
    await a.waitForFunction(() => document.getElementById('inviteQR').naturalWidth > 100);
    const link = new URL(await a.locator('#inviteLink').inputValue());
    assert.equal(link.origin, alice.origin);
    assert.ok(link.hash.startsWith('#invite='));
    await a.locator('#roomInviteDialog [data-dismiss]').click();
    // Open the same invitation on the second replica using its own local cookie.
    await b.goto(bob.origin + link.pathname + link.hash, {waitUntil:'domcontentloaded'});
    await visible(b, '#roomJoinName', 'Travel plans');
    await b.locator('#roomJoin').click();
    await visible(b, '#roomTitle', 'Travel plans');
    await b.waitForFunction(() => window.sseOpens > 0);
    const role = a.locator('.roster-row').filter({hasText:bob.username});
    await role.locator('.room-grants').click();
    await a.locator('#roomGrantsDialog [value=pin]').check();
    await a.locator('#roomGrantsDialog [type=submit]').click();
    await a.locator('#roomGrantsDialog').waitFor({state:'hidden'});
    await a.locator('#memberClose').click();
    await a.locator('#roomMention').click();
    await a.locator('#roomMentions button').filter({hasText:bob.username}).click();
    await a.locator('#roomMessage').pressSequentially('Meet at the station');
    await a.locator('#roomComposer button').click();
    await visible(b, '.room-handle', '@' + bob.username);
    await menu(b, 'Meet at the station', '.room-set-pin');
    await visible(a, '#roomPin', 'Meet at the station');
    await menu(b, 'Meet at the station', '.room-reply');
    await b.locator('#roomMessage').fill('Agreed');
    await b.locator('#roomComposer button').click();
    await visible(a, '.room-quote', 'Meet at the station');
    await menu(a, 'Agreed', '.room-emoji button:first-child');
    await visible(b, '.room-reaction', '👍');
    await menu(b, 'Agreed', '.room-edit');
    await b.locator('#roomEditText').fill('See you there');
    await b.locator('#roomEditDialog [type=submit]').click();
    await visible(a, '.room-text', 'See you there');
    console.log('Room QR join, pin delegation, mention, reply, reaction and edit passed');

    await a.locator('#roomPoll').click();
    await a.locator('#pollQuestion').fill('When?');
    await a.locator('#pollOptions').fill('Today\nTomorrow');
    await a.locator('#roomPollDialog [type=submit]').click();
    await b.locator('.room-choice').filter({hasText:'Tomorrow'}).click();
    await visible(a, '.room-choice:nth-child(2) strong', '1');
    await b.locator('.withdraw-vote').click();
    await b.locator('.withdraw-vote').waitFor({state:'detached'});

    const upload = async file => {
        const pick = a.waitForEvent('filechooser');
        await a.locator('#roomAttach').click();
        const response = a.waitForResponse(r => r.url().endsWith('/attachment'));
        await (await pick).setFiles(file);
        assert.equal((await response).status(), 200);
    };
    await upload('src/main/resources/static/images/aphrodite-192.png');
    await b.waitForFunction(() => document.querySelector('img.room-media')?.naturalWidth > 0);
    const bytes = Buffer.from('%PDF-1.4\n%%EOF\n');
    await upload({name:'plan.pdf', mimeType:'application/pdf', buffer:bytes});
    const doc = b.locator('.room-document');
    await doc.waitFor();
    const file = await b.request.get(new URL(await doc.getAttribute('href'),bob.origin).href);
    assert.equal(file.status(),200);
    assert.deepEqual(await file.body(),bytes);
    await a.locator('#roomRecord').click();
    await a.locator('#roomRecord[aria-pressed=true]').waitFor();
    // Collect at least one audio frame from Chromium's synthetic microphone.
    await a.waitForTimeout(900);
    await a.locator('#roomRecord').click();
    const audio = b.locator('audio.room-media');
    await audio.waitFor();
    await audio.evaluate(node => { node.muted = true; return node.play(); });
    await b.waitForFunction(() => document.querySelector('audio.room-media')?.currentTime > 0);
    console.log('ROOMS_OK invite_qr admin_rights pin mention quote reaction edit poll image document recorded_audio');
} finally {
    await browser.close();
}
