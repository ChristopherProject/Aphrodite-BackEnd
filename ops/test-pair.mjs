// Synthetic users in the loopback-only Compose project. No external email or test-only app routes.
import assert from 'node:assert/strict';
import { randomInt, randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

const mailpit = 'http://127.0.0.1:8025/api/v1';
const first = 'http://127.0.0.1:8080';
const second = 'http://127.0.0.1:8081';
export const balanced = 'http://127.0.0.1:8082';

async function testMail(path) {
    const response = await fetch(mailpit + path, { redirect: 'error', signal: AbortSignal.timeout(5000) });
    assert.equal(response.status, 200, 'Mailpit is unavailable');
    return response.json();
}

async function registrationCode(address) {
    for (let attempt = 0; attempt < 30; attempt++) {
        const { messages } = await testMail('/messages?limit=100');
        const mail = messages.find(m => m.To.some(to => to.Address === address));
        if (mail) {
            const body = await testMail('/message/' + encodeURIComponent(mail.ID));
            const code = /\b[0-9]{7}\b/.exec(body.Text || body.HTML || '');
            if (code) return code[0];
        }
        await delay(250);
    }
    throw new Error('Synthetic registration email did not arrive');
}

export async function account(browser, origin, garden = false) {
    const context = await browser.newContext({ locale: 'en-US' });
    // Do not wait on external fonts or images in the UI when CI is offline.
    await context.route('**/*', route => {
        const url = new URL(route.request().url());
        return url.origin === origin ? route.continue() : route.abort();
    });
    const page = await context.newPage();
    page.setDefaultTimeout(20000);
    page.on('pageerror', error => console.error('Browser error', error.name,
        error.stack?.match(/\/js\/[\w.-]+\.js:\d+/)?.[0] ?? 'during page setup'));
    page.on('response', r => {
        if (r.status() >= 400 && ['document', 'xhr', 'fetch', 'eventsource'].includes(r.request().resourceType())) {
            console.error('UI response', r.status(), new URL(r.url()).pathname.split('/').slice(0, 3).join('/'));
        }
    });
    await page.addInitScript(() => {
        window.sseOpens = 0;
        window.sseCloses = 0;
        document.addEventListener('aphrodite-connected', () => window.sseOpens++);
        document.addEventListener('aphrodite-disconnected', () => window.sseCloses++);
    });
    const username = 'ci' + randomUUID().replaceAll('-', '').slice(0, 12);
    const email = username + '@example.test';
    await page.goto(origin + '/register', { waitUntil: 'domcontentloaded' });
    const form = page.locator('#registerStartForm');
    for (const [name, value] of Object.entries({
        username, email, password: randomUUID(), country_code: '+1',
        number: String(randomInt(1000000000, 10000000000))
    })) await form.locator('[name="' + name + '"]').fill(value);
    await form.locator('select').selectOption('email');
    if (await form.locator('[name=beta_version]').count()) {
        await form.locator('[name=adult]').check();
        await form.locator('[name=terms]').check();
    }
    if (garden) {
        await form.locator('details.garden-signup > summary').click();
        await form.locator('input[name=interests][value=gaming]').check();
    }
    const started = page.waitForResponse(r => r.url().endsWith('/web/register/start'));
    await form.locator('button').click();
    const initiation = await started;
    assert.equal(initiation.status(), 200, 'Registration start status');
    assert.equal((await initiation.json()).ok, true, 'Start synthetic registration');
    const confirm = page.locator('#registerConfirmForm');
    await confirm.waitFor();
    await confirm.locator('[name="otp_code"]').fill(await registrationCode(email));
    const completed = page.waitForResponse(r => r.url().endsWith('/web/register/confirm'));
    await confirm.locator('button').click();
    const confirmation = await completed;
    assert.equal(confirmation.status(), 200, 'Registration confirmation status');
    // React to the actual redirect. The document may already have navigated
    // by the time Playwright tries to read the response body.
    await page.waitForURL(origin + (garden ? '/garden' : '/chat'), { waitUntil: 'domcontentloaded' });
    if (garden) await page.locator('#gardenTune:enabled').waitFor();
    else await ready(page);
    const id = await page.evaluate(() => window.APHRODITE.meId);
    assert.ok(id, 'Missing viewer identity');
    return { page, id, username, origin };
}

async function ready(page) {
    await page.waitForFunction(() => window.sseOpens > 0 && window.AphroditeRequestAuth?.hasChain());
    await page.evaluate(async () => { await window.ChatE2EE.ready(); });
}

async function addContact(user, peer) {
    const ok = await user.page.evaluate(async id => {
        const response = await fetch('/web/friends/add/' + encodeURIComponent(id), { method: 'POST' });
        return response.ok && (await response.json()).ok;
    }, peer.id);
    assert.equal(ok, true, 'Add synthetic contact');
}

export async function makePair(browser, useBalancer = false, addFriends = true) {
    const [alice, bob] = await Promise.all([
        account(browser, useBalancer ? balanced : first),
        account(browser, useBalancer ? balanced : second)
    ]);
    if (!addFriends) return { alice, bob };
    await Promise.all([addContact(alice, bob), addContact(bob, alice)]);
    await Promise.all([alice, bob].map(async user => {
        // Record the stream opened by the normal contact-list refresh. Reopening
        // just to learn its upstream leaves an extra call destination until detach.
        const stream = useBalancer && user.page.waitForResponse(r => r.url().endsWith('/web/events') && r.ok());
        await user.page.reload({ waitUntil: 'domcontentloaded' });
        await ready(user.page);
        if (stream) user.upstream = (await stream).headers()['x-aphrodite-upstream']?.split(', ').at(-1);
        await user.page.locator('#chatList .contact').first().waitFor({ state: 'attached' });
    }));
    return { alice, bob };
}
