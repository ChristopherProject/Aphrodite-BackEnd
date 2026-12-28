const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

function loginPage(fetch) {
    class Element {
        constructor() { this.handlers = {}; this.value = ''; }
        addEventListener(type, handler) { this.handlers[type] = handler; }
        focus() {}
        emit(type) { return this.handlers[type]({preventDefault() {}}); }
    }
    const ids = { loginStatus: new Element(), loginOptions: new Element(), forgotPassword: new Element() };
    const back = new Element();
    for (const [id, names] of Object.entries({
        loginForm: ['username', 'password'],
        login2faForm: ['challenge_id', 'otp_code'],
        recoveryForm: ['username', 'channel', 'email'],
        resetForm: ['username', 'otp_code', 'new_password']
    })) {
        const node = ids[id] = new Element();
        node.hidden = id !== 'loginForm';
        node.elements = Object.fromEntries(names.map(name => [name, new Element()]));
        const submit = new Element();
        node.querySelector = query => query.includes('submit') ? submit : node.elements[names[0]];
        node.querySelectorAll = () => names.filter(k => !['email', 'channel', 'username'].includes(k))
            .map(k => node.elements[k]);
    }
    const location = { replace(url) { this.url = url; } };
    vm.runInNewContext(fs.readFileSync('src/main/resources/static/js/login.js', 'utf8'), {
        document: {
            getElementById: id => ids[id], addEventListener() {},
            querySelectorAll: () => [back], querySelector: () => new Element()
        },
        window: { t: key => key },
        FormData: class extends Map {
            constructor(form) { super(Object.entries(form.elements).map(([k, field]) => [k, field.value])); }
        },
        fetch, location, sessionStorage: {removeItem() {}}, AbortController, URLSearchParams
    });
    return { ...ids, location, back };
}

const response = data => ({ok: true, status: 200, json: async () => data});
test('password login opens a one-time challenge before entering the application', async () => {
    const requests = [];
    const p = loginPage(async (path, {body}) => {
        requests.push([path, [...body.keys()]]);
        return response(requests.length === 1 ? {ok: true, two_factor: true, challenge_id: 'challenge'} : {ok: true});
    });
    p.loginForm.elements.password.value = 'test';
    await p.loginForm.emit('submit');
    assert.equal(p.login2faForm.hidden, false);
    assert.equal(p.loginForm.elements.password.value, '');
    assert.equal(p.location.url, undefined);
    assert.equal(p.login2faForm.elements.challenge_id.value, 'challenge');
    await p.login2faForm.emit('submit');
    assert.deepEqual(requests[1], ['/web/login/2fa', ['challenge_id', 'otp_code']]);
    assert.equal(p.location.url, '/chat');
});

test('recovery uses the public endpoints and returns to sign in without automatic login', async () => {
    const calls = [];
    const p = loginPage(async (url, request) => {
        calls.push([url, JSON.parse(request.body)]);
        return response({success: 'ok'});
    });
    p.loginForm.elements.username.value = 'Alice';
    p.forgotPassword.emit('click');
    await p.recoveryForm.emit('submit');
    assert.equal(p.resetForm.hidden, false);
    assert.equal(p.resetForm.elements.username.value, 'Alice');
    await p.resetForm.emit('submit');
    assert.equal(p.loginForm.hidden, false);
    assert.equal(p.location.url, undefined);
    assert.equal(calls[0][0], '/api/requestOTP');
    assert.equal(calls[1][0], '/api/resetPassword');
    assert.equal(calls[1][1].username, 'Alice');
    assert.equal(p.loginStatus.textContent, 'ui.account.changed');
});

test('cancelling recovery ignores a late response from the previous form', async () => {
    let finish;
    const p = loginPage(() => new Promise(resolve => { finish = resolve; }));
    p.forgotPassword.emit('click');
    const pending = p.recoveryForm.emit('submit');
    p.back.emit('click');
    finish(response({success: 'ok'}));
    await pending;
    assert.equal(p.loginForm.hidden, false);
    assert.equal(p.resetForm.hidden, true);
});
