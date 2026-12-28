const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

function controls() {
    const nodes = { '[data-use-recovery]': {}, '.code-label': {}, '.factor-hint': {} };
    const field = { value:'', focus() { this.focused = true; } };
    const form = { elements:{otp_code:field}, querySelector:name => nodes[name] };
    const window = { t:key => key };
    vm.runInNewContext(fs.readFileSync('src/main/resources/static/js/factors.js', 'utf8'), {window});
    return { setup: method => window.AphroditeFactors.configure(form, method, 'fallback'),
        field, toggle:nodes['[data-use-recovery]'] };
}

test('recovery input switches back to strict numeric codes on a new challenge', () => {
    const {setup, field, toggle} = controls();
    setup('totp');
    assert.equal(field.maxLength, 6);
    toggle.checked = true;
    toggle.onchange();
    assert.equal(field.inputMode, 'text');
    assert.equal(field.maxLength, 35);
    const valid = new RegExp('^' + field.pattern + '$');
    assert.equal(valid.test('01234567-ABCDEF89-abcdef12-00001111'), true);
    assert.equal(valid.test('01234567-ABCDEF89-abcdef12-0000111X'), false);
    field.value = '01234567-ABCDEF89-abcdef12-00001111';
    setup('email');
    assert.equal(toggle.checked, false);
    assert.equal(field.value, '');
    assert.equal(field.inputMode, 'numeric');
    assert.equal(field.maxLength, 7);
    setup('recovery');
    assert.equal(toggle.checked, true);
    assert.equal(toggle.disabled, true);
});

test('idle activity pulses require visible interaction and coalesce repeated gestures', async () => {
    let now = 100000;
    const calls = [], handlers = {}, device = {locked:false};
    const document = {
        hidden:false, getElementById:() => null,
        addEventListener:(type, fn) => { handlers[type] = fn; }
    };
    vm.runInNewContext(fs.readFileSync('src/main/resources/static/js/session-security.js', 'utf8'), {
        window:{DevicePrivacy:device}, document, URLSearchParams, Date:{now:() => now},
        async fetch(path) { calls.push(path); return {ok:true,headers:new Map()}; }
    });
    handlers.keydown({isTrusted:false});
    document.hidden = true;
    handlers.pointerdown({isTrusted:true});
    document.hidden = false;
    device.locked = true;
    handlers.keydown({isTrusted:true});
    device.locked = false;
    await handlers['aphrodite-connected']();
    assert.deepEqual(calls, []);
    handlers.pointerdown({isTrusted:true});
    handlers.keydown({isTrusted:true});
    assert.deepEqual(calls, ['/web/account/security/active']);
    now += 30500;
    handlers.wheel({isTrusted:true});
    assert.equal(calls.length, 2);
});
