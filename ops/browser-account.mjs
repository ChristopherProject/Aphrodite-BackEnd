// One disposable synthetic account, isolated Chromium profiles, two local
// replicas. The only email reader is the test stack's loopback Mailpit instance.
import assert from 'node:assert/strict';
import { randomInt, randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { setTimeout as delay } from 'node:timers/promises';
import { chromium } from 'playwright';

const first = 'http://127.0.0.1:8080';
const second = 'http://127.0.0.1:8081';
const username = 'ci' + randomUUID().replaceAll('-', '').slice(0, 12);
const email = username + '@example.test';
const password = randomUUID();
const replacement = randomUUID();
const received = new Set();

async function mail(path) {
    const response = await fetch('http://127.0.0.1:8025/api/v1' + path,
        { signal: AbortSignal.timeout(5000), redirect: 'error' });
    assert.ok(response.ok, 'Local test inbox unavailable');
    return response.json();
}

async function code() {
    for (let attempt = 0; attempt < 50; attempt++) {
        const { messages } = await mail('/messages?limit=100');
        const next = messages.find(m => !received.has(m.ID) && m.To.some(to => to.Address === email));
        if (next) {
            const body = await mail('/message/' + encodeURIComponent(next.ID));
            const match = /\b[0-9]{7}\b/.exec(body.Text || body.HTML || '');
            if (match) {
                received.add(next.ID);
                return match[0];
            }
        }
        await delay(250);
    }
    throw new Error('Test verification email did not arrive');
}

async function form(page, selector, fields) {
    const form = page.locator(selector);
    for (const [field, value] of Object.entries(fields)) {
        await form.locator('[name="' + field + '"]').fill(value);
    }
    await form.locator('button[type=submit]').click();
}

async function profile(browser) {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.setDefaultTimeout(20000);
    await page.route('**/*', route => {
        const origin = new URL(route.request().url()).origin;
        return [first, second].includes(origin) ? route.continue() : route.abort();
    });
    return page;
}

async function toggle(page, enable) {
    const state = page.locator('#twofactorForm input[name=enabled]');
    assert.equal(await state.inputValue(), String(enable));
    await form(page, '#twofactorForm', { password });
    await page.locator('#factorCode').waitFor();
    await form(page, '#factorCode', { otp_code: await code() });
    await page.locator('#twofactorForm input[name=enabled][value=' + !enable + ']').waitFor({ state: 'attached' });
    await page.locator('#sessionList [data-current=true]').waitFor();
}

// A pristine browser makes it possible to assert that the shared session
// never creates a persistent outbox. Only inspect the fixture's own flags.
async function sharedBrowser(browser) {
    const page = await profile(browser);
    await page.goto(second + '/login', { waitUntil: 'domcontentloaded' });
    await page.locator('#sharedLogin').check();
    await form(page, '#loginForm', { username, password: replacement });
    await page.waitForURL(second + '/chat', { waitUntil: 'domcontentloaded' });
    const flags = (await page.context().cookies(second))
        .filter(({name}) => ['aphrodite_session', 'aphrodite_refresh'].includes(name))
        .map(({name, expires, httpOnly}) => [name, expires, httpOnly]).sort();
    assert.deepEqual(flags, [['aphrodite_refresh', -1, true], ['aphrodite_session', -1, true]]);
    assert.equal(await page.locator('#keepOffline').isDisabled(), true);
    const state = await page.evaluate(async () => {
        const owner = window.APHRODITE.meId;
        const local = window.AphroditeLocal;
        const input = document.createElement('textarea');
        local.enable(true);
        local.bind(input, 'fixture');
        input.value = 'Synthetic draft';
        input.dispatchEvent(new Event('input'));
        local.remember('fixture', 'Test', [{id:'test', from:owner, text:'Synthetic preview', time:'1'}]);
        // Use the real store selector and a local transport stub. No message is sent.
        const queue = new window.DirectOutbox(owner, () => {}, undefined, async () => ({ok:false}));
        await queue.put('fixture', 'Synthetic pending text', null, {});
        return {
            shared:window.DevicePrivacy.shared, offline:local.enabled(), queued:(await queue.list()).length,
            persistent:['owner','enabled','drafts','history'].some(key => localStorage.getItem('aphrodite.read.' + key) !== null),
            database:(await indexedDB.databases()).some(db => db.name === 'aphrodite-direct-outbox')
        };
    });
    assert.deepEqual(state, {shared:true, offline:false, queued:1, persistent:false, database:false});
    await page.reload({waitUntil:'domcontentloaded'});
    assert.equal(await page.evaluate(async () => {
        const queue = new window.DirectOutbox(window.APHRODITE.meId, () => {});
        return window.DevicePrivacy.shared && !(await queue.list()).length && !window.AphroditeLocal.enabled();
    }), true);
    console.log('SHARED_BROWSER_OK session_cookies no_snapshots no_drafts memory_outbox reload');
    return page;
}

const browser = await chromium.launch();
try {
    const a = await profile(browser);
    const b = await profile(browser);
    await a.goto(first + '/register', { waitUntil: 'domcontentloaded' });
    await form(a, '#registerStartForm', {
        username, email, password, country_code: '+1', number: String(randomInt(1000000000, 10000000000))
    });
    await a.locator('#registerConfirmForm').waitFor();
    await form(a, '#registerConfirmForm', { otp_code: await code() });
    await a.waitForURL(first + '/chat', { waitUntil: 'domcontentloaded' });
    await a.goto(first + '/settings', { waitUntil: 'domcontentloaded' });
    await toggle(a, true);
    await form(a, '#renameDevice', { alias:'Home tablet' });
    await a.locator('#sessionList strong').filter({ hasText:'Home tablet' }).waitFor();
    await a.locator('#sessionPolicy [name=idle]').selectOption('900');
    await a.locator('#sessionPolicy [name=lifetime]').selectOption('86400');
    await form(a, '#sessionPolicy', { password });
    await a.locator('#sessionPolicy output[data-error=false]').waitFor();
    const [device] = await (await a.request.get(first + '/web/account/sessions')).json();
    assert.equal(device.idle, 900);
    assert.equal(device.lifetime, 86400);
    await form(a, '#beginCodes', { password });
    await a.locator('#confirmCodes').waitFor();
    await form(a, '#confirmCodes', { otp_code:await code() });
    await a.locator('#showCodes').waitFor();
    const backup = (await a.locator('#recoveryValues').textContent()).split('\n');
    assert.equal(new Set(backup).size, 8);
    await a.locator('#showCodes button').click();
    assert.equal(await a.locator('#recoveryValues').textContent(), '');

    await b.goto(second + '/login', { waitUntil: 'domcontentloaded' });
    await form(b, '#loginForm', { username, password });
    await b.locator('#login2faForm').waitFor();
    await form(b, '#login2faForm', { otp_code: await code() });
    await b.waitForURL(second + '/chat', { waitUntil: 'domcontentloaded' });
    await a.locator('#signInNotice button').click();
    await a.locator('#signInNotice').waitFor({ state:'detached' });
    assert.equal(await a.locator('#signIns li').count(), 2);
    await a.locator('#refreshSessions').click();
    await a.locator('#sessionList [data-current=false] button').click();
    await a.locator('#sessionList [data-current=false]').waitFor({ state: 'detached' });
    assert.equal((await b.request.get(second + '/web/account/sessions')).status(), 401,
        'Revocation must immediately invalidate access on the other replica');
    assert.equal((await (await b.request.post(second + '/web/auth/refresh')).json()).ok, false);

    await b.goto(second + '/login', { waitUntil:'domcontentloaded' });
    await form(b, '#loginForm', { username, password });
    await b.locator('#login2faForm [data-use-recovery]').check();
    await code(); // Consume the test inbox entry, not the normal login code.
    await form(b, '#login2faForm', { otp_code:backup[0] });
    await b.waitForURL(second + '/chat', { waitUntil:'domcontentloaded' });
    assert.equal((await (await b.request.get(second + '/web/account/security/codes')).json()).remaining, 7);
    await a.locator('#signInNotice button').click();
    await a.locator('#signInNotice').waitFor({ state:'detached' });
    await form(a, '#endOthers', { password });
    await a.locator('#endOthers output[data-error=false]').waitFor();
    assert.equal((await b.request.get(second + '/web/account/sessions')).status(), 401);
    await form(a, '#clearSignIns', { password });
    await a.locator('#clearSignIns output[data-error=false]').waitFor();
    assert.equal((await (await a.request.get(first + '/web/account/security/history')).json()).length, 0);
    console.log('SESSION_SECURITY_OK label limits login_notice history recovery_codes end_others');
    await toggle(a, false);

    await a.locator('details:has(#exportForm) summary').click();
    const download = a.waitForEvent('download');
    await form(a, '#exportForm', { password });
    const archive = JSON.parse(await readFile(await (await download).path(), 'utf8'));
    assert.equal(archive.profile.username, username);
    assert.ok(Array.isArray(archive.messages));
    assert.doesNotMatch(JSON.stringify(archive), /hash_password|otp_code|family_id|backup_key|chain_key/i);

    await b.goto(second + '/login', { waitUntil: 'domcontentloaded' });
    await b.locator('#forgotPassword').click();
    await form(b, '#recoveryForm', { username, email });
    await b.locator('#resetForm').waitFor();
    await form(b, '#resetForm', { otp_code: await code(), new_password: replacement });
    await b.locator('#loginForm').waitFor();
    assert.equal((await a.request.get(first + '/web/account/sessions')).status(), 401);
    const shared = await sharedBrowser(browser);
    await shared.goto(second + '/settings', { waitUntil: 'domcontentloaded' });
    await shared.locator('details.erase-account summary').click();
    await form(shared, '#deleteForm', { confirmation: username, password: replacement });
    await shared.waitForURL(second + '/login', { waitUntil: 'domcontentloaded' });
    assert.equal((await shared.request.get(second + '/web/account/current')).status(), 401);
    await form(shared, '#loginForm', { username, password: replacement });
    await shared.locator('#loginStatus.error').waitFor();
    console.log('ACCOUNT_OK otp_login enable_disable sessions revoke export recovery delete');
} finally {
    await browser.close();
}
