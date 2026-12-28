// Only the disposable single-JVM test profile provides these synthetic policy values.
import assert from 'node:assert/strict';
import {chromium} from 'playwright';

const origin = 'http://127.0.0.1:8080';
const browser = await chromium.launch();
try {
    const page = await browser.newPage({viewport:{width:360,height:800}});
    page.setDefaultTimeout(15000);
    await page.route('**/*',r => new URL(r.request().url()).origin === origin ? r.continue() : r.abort());
    const notice = await (await page.request.get(origin + '/web/beta')).json();
    assert.equal(notice.mode,'public');
    assert.equal(notice.version,'rehearsal-1');
    for (const lang of ['it','en','ru']) {
        await page.goto(origin+'/beta?lang='+lang,{waitUntil:'domcontentloaded'});
        await page.locator('#privacy').waitFor();
        const body = await page.locator('main').innerText();
        assert.ok(body.includes(notice.operator));
        assert.doesNotMatch(body,/ui\.beta\./);
        assert.equal(await page.locator('main operator').count(),0);
        assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth <= innerWidth), true);
    }
    await page.goto(origin+'/delete-account',{waitUntil:'domcontentloaded'});
    await page.locator('#delete a[href^="mailto:"]').waitFor();
    await page.goto(origin+'/register',{waitUntil:'domcontentloaded'});
    const form = page.locator('#registerStartForm');
    assert.equal(await form.locator('[name=beta_version]').inputValue(),notice.version);
    assert.equal(await form.locator('[name=channel] option[value=sms]').count(),0);
    for (const key of ['adult','terms']) {
        const input = form.locator('[name='+key+']');
        assert.equal(await input.isChecked(),false);
        assert.equal(await input.evaluate(el=>el.validity.valueMissing),true);
    }
    const result = await page.evaluate(async () => {
        const data = new URLSearchParams(new FormData(document.getElementById('registerStartForm')));
        const response = await fetch('/web/register/start',{method:'POST',body:data});
        return response.json();
    });
    assert.equal(result.ok,false);
    assert.match(result.error,/adult eligibility/);
    console.log('BETA_OK localized_notices deletion_path registration_declarations');
} finally { await browser.close(); }
