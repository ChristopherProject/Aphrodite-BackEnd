// Local synthetic enrollment and Chromium's virtual authenticator. No personal devices or provider calls.
import { TOTP } from 'otpauth';
import assert from 'node:assert/strict';
import { randomInt, randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { chromium } from 'playwright';

const first = 'http://localhost:8080';
const second = 'http://127.0.0.1:8081';
const username = 'ci' + randomUUID().replaceAll('-', '').slice(0, 12);
const email = username + '@example.test';
const password = randomUUID();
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

async function logout(page) {
    await page.evaluate(async () => {
        if (!(await fetch('/web/logout', {method:'POST'})).ok) throw new Error('Sign-out failed');
    });
    await page.goto(first + '/login', { waitUntil: 'domcontentloaded' });
}

const browser = await chromium.launch();
try {
    const a = await profile(browser);
    const cdp = await a.context().newCDPSession(a);
    await cdp.send('WebAuthn.enable');
    await cdp.send('WebAuthn.addVirtualAuthenticator', {options: {
        protocol:'ctap2', transport:'internal', hasResidentKey:true, hasUserVerification:true,
        isUserVerified:true, automaticPresenceSimulation:true
    }});
    a.on('response', r => {
        if (r.status() >= 400 && new URL(r.url()).pathname.includes('passkey')) {
            console.error('Virtual authenticator test', r.status(), new URL(r.url()).pathname);
        }
    });
    await a.goto(first + '/register', { waitUntil: 'domcontentloaded' });
    await form(a, '#registerStartForm', {
        username, email, password, country_code: '+1', number: String(randomInt(1000000000, 10000000000))
    });
    await a.locator('#registerConfirmForm').waitFor();
    await form(a, '#registerConfirmForm', { otp_code: await code() });
    await a.waitForURL(first + '/chat', { waitUntil: 'domcontentloaded' });
    await a.goto(first + '/settings', { waitUntil: 'domcontentloaded' });
    await form(a, '#addPasskey', {label:'CI authenticator', password});
    await a.locator('#passkeyList strong').filter({hasText:'CI authenticator'}).waitFor();
    const device = a.locator('#deviceSettings');
    const lockSettings = device.locator('details').filter({has:a.locator('#lockPin')});
    await lockSettings.locator('summary').click();
    await a.locator('#lockPin').fill('284659');
    await a.locator('#lockRepeat').fill('284659');
    await a.locator('#saveGuard').click();
    const screen = a.locator('#screenGuard[open]');
    await screen.waitFor();
    await screen.locator('input').fill('125478');
    await screen.locator('button[type=submit]').click();
    await screen.locator('output:not(:empty)').waitFor();
    await screen.locator('input').fill('284659');
    await screen.locator('button[type=submit]').click();
    await screen.waitFor({state:'hidden'});
    await lockSettings.locator('summary').click();
    await a.locator('#lockNow').click();
    await a.locator('#guardPasskey').click();
    await screen.waitFor({state:'hidden'});
    await a.locator('#disableGuard').click();
    await a.locator('#deviceSettings').locator('details').filter({has:a.locator('#keepTexts')}).locator('summary').click();
    await a.locator('#saveRetention:enabled').waitFor();
    await a.locator('#keepTexts').selectOption('7');
    await a.locator('#keepEvents').selectOption('1');
    const changed = a.waitForResponse(r => r.url().endsWith('/web/account/retention') && r.request().method()==='POST');
    await a.locator('#saveRetention').click();
    assert.ok((await changed).ok());
    assert.deepEqual(await a.evaluate(async () => (await fetch('/web/account/retention')).json()), {texts:7,events:1});
    console.log('LOCK_OK pin passkey server_retention');
    await logout(a);
    await a.locator('#loginPasskey').click();
    await a.waitForURL(first + '/chat', { waitUntil: 'domcontentloaded' });
    console.log('PASSKEY_OK local_virtual_authenticator enrollment passwordless_sign_in');

    await a.goto(first + '/settings', { waitUntil: 'domcontentloaded' });
    await a.locator('#twofactorForm select').selectOption('totp');
    await form(a, '#twofactorForm', {password});
    await a.locator('#totpSecret').waitFor();
    await a.waitForFunction(() => document.getElementById('totpImage').naturalWidth > 0);
    const app = new TOTP({algorithm:'SHA1', digits:6, period:30, secret:await a.locator('#totpSecret').textContent()});
    const remaining = 30000 - Date.now() % 30000;
    if (remaining < 3000) await delay(remaining + 50);
    const previous = app.generate({ timestamp:Date.now() - 30000 });
    await form(a, '#factorCode', {otp_code:previous});
    await a.locator('#twofactorForm input[name=enabled][value=false]').waitFor({state:'attached'});
    await logout(a);
    await a.locator('#loginPasskey').click();
    await a.locator('#login2faForm').waitFor();
    assert.equal(await a.locator('#login2faForm input[name=otp_code]').getAttribute('maxlength'), '6');
    await form(a, '#login2faForm', {otp_code:previous});
    await a.locator('#loginStatus.error').waitFor();
    await form(a, '#login2faForm', {otp_code:app.generate()});
    await a.waitForURL(first + '/chat', {waitUntil:'domcontentloaded'});

    // A second replica verifies the same authenticator, including the last accepted time step.
    const b = await profile(browser);
    await b.goto(second + '/login', {waitUntil:'domcontentloaded'});
    await form(b, '#loginForm', {username,password});
    await b.locator('#login2faForm').waitFor();
    const next = app.generate({timestamp:Date.now() + 30000});
    await form(b, '#login2faForm', {otp_code:next});
    await b.waitForURL(second + '/chat', {waitUntil:'domcontentloaded'});
    await a.goto(first + '/settings', {waitUntil:'domcontentloaded'});
    await a.locator('#passkeyList button').click();
    await form(a, '#removePasskey', {password});
    await a.locator('#passkeyList li').waitFor({state:'detached'});
    await form(a, '#twofactorForm', {password});
    await a.locator('#factorCode').waitFor();
    assert.equal(await a.locator('#totpSetup').isVisible(), false);
    await form(a, '#factorCode', {otp_code:next});
    await a.locator('#factorCode output[data-error=true]').waitFor();
    await delay(30050 - Date.now() % 30000);
    await form(a, '#factorCode', {otp_code:app.generate({ timestamp: Date.now() + 30000 })});
    await a.locator('#twofactorForm input[name=enabled][value=true]').waitFor({state:'attached'});
    console.log('FACTORS_OK TOTP setup single_use two_replicas disable passkey_with_second_step passkey_removal');
} finally {
    await browser.close();
}
