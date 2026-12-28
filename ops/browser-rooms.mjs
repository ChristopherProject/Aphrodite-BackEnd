// Two disposable users on separate ports sharing the same two-node test stack.
import {chromium} from 'playwright';
import assert from 'node:assert/strict';
import {makePair} from './test-pair.mjs';

const browser = await chromium.launch({args:['--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream']});
try {
    const {alice, bob} = await makePair(browser);
    const a = alice.page, b = bob.page;
    const writes = [];
    for (const page of [a, b]) page.on('request', request => {
        const path = new URL(request.url()).pathname;
        if (request.method() === 'POST' && /^\/web\/groups\/[^/]+\/(?:send|messages\/[^/]+\/edit|polls)$/.test(path)) {
            const body = request.postData();
            writes.push(path.endsWith('/polls') ? JSON.parse(body) : Object.fromEntries(new URLSearchParams(body)));
        }
    });
    await b.setViewportSize({width:390,height:844});
    const visible = (p, selector, text) => p.locator(selector).filter({hasText:text}).waitFor();
    const recipients = wire => [...new Set(JSON.parse(wire.slice('e2e1:'.length)).slots.map(slot => slot.user))].sort();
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
    await a.locator('#roomMessage').fill('Before the invitation');
    await a.locator('#roomComposer button').click();
    await visible(a, '.room-text', 'Before the invitation');
    assert.deepEqual(recipients(writes.shift().message), [alice.id]);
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
    const codes = await Promise.all([a, b].map(async page => {
        await page.locator('#e2eeDetails').click();
        await page.locator('#e2eeDialog').waitFor();
        const code = await page.locator('#e2eeDialog output').textContent();
        await page.locator('#e2eeDialog button').click();
        return code;
    }));
    assert.match(codes[0], /^[A-F0-9]{8}( [A-F0-9]{8}){7}$/);
    assert.equal(codes[1], codes[0]);
    await a.locator('#roomMention').click();
    await a.locator('#roomMentions button').filter({hasText:bob.username}).click();
    await a.locator('#roomMessage').pressSequentially('Meet at the station');
    await a.locator('#roomComposer button').click();
    await visible(b, '.room-handle', '@' + bob.username);
    assert.match(writes[0].message, /^e2e1:/);
    assert.deepEqual(recipients(writes[0].message), [alice.id, bob.id].sort());
    assert.equal(await b.locator('#roomMessages').getByText('Before the invitation').count(), 0);
    assert.equal(writes[0].mentions, bob.id);
    assert.ok(!JSON.stringify(writes[0]).includes('Meet at the station'));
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
    assert.match(writes[1].message, /^e2e1:/);
    assert.match(writes[2].message, /^e2e1:/);
    assert.doesNotMatch(JSON.stringify(writes.slice(1)), /Agreed|See you there|Meet at the station/);
    console.log('Room QR join, pin delegation, mention, reply, reaction and edit passed');

    await a.locator('#roomPoll').click();
    await a.locator('#pollQuestion').fill('When?');
    await a.locator('#pollOptions').fill('Today\nTomorrow');
    await a.locator('#roomPollDialog [type=submit]').click();
    await b.locator('.room-choice').filter({hasText:'Tomorrow'}).click();
    await visible(a, '.room-choice:nth-child(2) strong', '1');
    await b.locator('.withdraw-vote').click();
    await b.locator('.withdraw-vote').waitFor({state:'detached'});
    assert.match(writes[3].question, /^e2e1:/);
    assert.deepEqual(writes[3].options, ['0','1']);
    assert.doesNotMatch(JSON.stringify(writes[3]), /When\?|Today|Tomorrow/);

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
    assert.match(await doc.getAttribute('href'), /^blob:/);
    const saved = b.waitForEvent('download');
    await doc.click();
    const download = await saved;
    assert.equal(download.suggestedFilename(), 'plan.pdf');
    const chunks = [];
    for await (const chunk of await download.createReadStream()) chunks.push(chunk);
    assert.deepEqual(Buffer.concat(chunks), bytes);
    const base = bob.origin + '/web/groups/' + await b.locator('#roomCall').getAttribute('data-room-id');
    const history = await (await b.request.get(base + '/history')).json();
    assert.ok(history.items.length >= 6);
    assert.ok(history.items.every(row => row.message.startsWith('e2e1:')));
    assert.match(history.pin.text, /^e2e1:/);
    assert.match(history.items.find(row => row.quote).quote.text, /^e2e1:/);
    assert.doesNotMatch(JSON.stringify(history), /Before the invitation|Meet at the station|See you there|Tomorrow|plan\.pdf/);
    const docId = await doc.evaluate(el => el.closest('[data-message-id]').dataset.messageId);
    const stored = await b.request.get(base + '/attachment/' + encodeURIComponent(docId));
    assert.equal(stored.status(), 200);
    assert.doesNotMatch(stored.headers()['content-disposition'], /plan\.pdf/);
    assert.equal((await stored.body()).length, bytes.length + 16);
    await a.locator('#roomRecord').click();
    await a.locator('#roomRecord[aria-pressed=true]').waitFor();
    // Collect at least one audio frame from Chromium's synthetic microphone.
    await a.waitForTimeout(900);
    await a.locator('#roomRecord').click();
    const audio = b.locator('audio.room-media');
    await audio.waitFor();
    await audio.evaluate(node => { node.muted = true; return node.play(); });
    await b.waitForFunction(() => document.querySelector('audio.room-media')?.currentTime > 0);
    await b.locator('#roomMembers').click();
    await b.locator('#roomLeave').click();
    await b.locator('#leaveConfirm').click();
    await a.locator('#roomCount').filter({hasText:'1'}).waitFor();
    await a.locator('#roomMessage').fill('After departure');
    await a.locator('#roomComposer button').click();
    await visible(a, '.room-text', 'After departure');
    assert.deepEqual(recipients(writes.at(-1).message), [alice.id]);
    console.log('ROOMS_OK invite_qr admin_rights pin mention quote reaction edit poll image document recorded_audio e2ee join_and_leave');
} finally {
    await browser.close();
}
