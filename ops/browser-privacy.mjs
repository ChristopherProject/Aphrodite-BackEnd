import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

const browser = await chromium.launch();
try {
    const { alice, bob } = await makePair(browser);
    const page = alice.page;
    await page.setViewportSize({width: 390, height: 844});
    const search = async () => {
        const result = await bob.page.request.get(bob.origin + '/web/search?q=' + encodeURIComponent(alice.username));
        assert.equal(result.status(), 200);
        return result.json();
    };
    const save = async () => {
        const saved = page.waitForResponse(response => response.url().endsWith('/web/settings/privacy')
            && response.request().method() === 'PUT');
        await page.locator('#privacyForm button[type=submit]').click();
        assert.equal((await saved).status(), 204);
    };
    assert.equal((await search())[0].user_id, alice.id);
    await page.goto(alice.origin + '/settings', { waitUntil: 'domcontentloaded' });
    await page.locator('#privacyForm [name=discovery]').selectOption('nobody');
    await page.locator('#privacyForm [name=online]').selectOption('nobody');
    await page.locator('#privacyForm [name=last_seen]').selectOption('everyone');
    await save();
    assert.deepEqual(await search(), []);
    await page.reload({ waitUntil: 'domcontentloaded' });
    const row = page.locator('[data-rule=discovery]');
    assert.equal(await row.locator('[name=discovery]').inputValue(), 'nobody');
    assert.equal(await page.locator('#privacyForm [name=online]').inputValue(), 'nobody');
    assert.equal(await page.locator('#privacyForm [name=last_seen]').inputValue(), 'everyone');
    await row.locator('summary').click();
    await row.locator('select[data-contact]').selectOption('allow');
    await save();
    const [profile] = await search();
    assert.equal(profile.user_id, alice.id);
    assert.equal('phone_number' in profile, false);
    await page.reload({ waitUntil: 'domcontentloaded' });
    await row.locator('summary').click();
    assert.equal(await row.locator('select[data-contact]').inputValue(), 'allow');
    assert.equal(await page.locator('#privacyForm select[name]').count(), 9);
    console.log('PRIVACY_OK mobile two_replicas discovery audience contact_exception persistence online');
} finally { await browser.close(); }
