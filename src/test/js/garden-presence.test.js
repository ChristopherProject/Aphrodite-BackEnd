const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

function run(name, elements, fetch) {
    const script = fs.readFileSync(require.resolve('../../main/resources/static/js/' + name + '.js'), 'utf8');
    const window = {APHRODITE:{meId:'me'}, confirm:()=>true, aphroditeI18nReady:true, t:key=>key, addEventListener() {}};
    const document = {getElementById:key=>elements[key], createElement:()=>node(),
        body:{addEventListener() {}}, addEventListener() {}};
    class FormData {
        constructor(form) {
            assert.equal(form.querySelector('fieldset').disabled, false);
            return Object.entries(form.elements).map(([field,input])=>[field,input.value]);
        }
    }
    vm.runInNewContext(script, {window, document, fetch, FormData, setTimeout() {}, clearTimeout() {}});
    return new Promise(resolve => setImmediate(resolve));
}

function node() {
    return {children:[], dataset:{}, setAttribute() {}, contains:()=>false, append(...items) {this.children.push(...items);},
        replaceChildren() {this.children = [];}, get childElementCount() {return this.children.length;}};
}

test('availability is never enabled on read, can be withdrawn, and retry is read-only', async () => {
    const button = node(), list = node(), calls = [];
    let fail = false, enabled = false;
    await run('garden-presence', {
        gardenPresenceToggle:button, gardenPresenceList:list, gardenPresenceStatus:node()
    }, async (url, options) => {
        assert.equal(url, '/web/garden/presence');
        const body = options.body && JSON.parse(options.body);
        calls.push(body ? body.enabled : 'get');
        if (fail) return {ok:false};
        if (body) enabled = body.enabled;
        return {ok:true, json:async () => ({expires:enabled ? Date.now()+60000 : 0,
            contacts:[{id:'one',username:'Alice'}]})};
    });
    assert.deepEqual(calls, ['get']);
    assert.equal(button.dataset.sharing, 'false');
    assert.equal(list.children[0].children[0].href, '/chat?peer=one');
    await button.onclick();
    assert.equal(button.dataset.sharing, 'true');
    await button.onclick();
    assert.equal(button.dataset.sharing, 'false');
    fail = true;
    await button.onclick();
    assert.ok(list.hidden);
    fail = false;
    await button.onclick();
    assert.deepEqual(calls, ['get',true,false,true,'get']);
    assert.equal(button.dataset.sharing, 'false');
});

test('only answered profile prompts appear, rendered as plain text', async () => {
    const card = node(), intent = node();
    intent.dataset.peer = 'peer';
    await run('profile', {gardenCard:card, gardenIntent:intent}, async url => ({
        ok:true, json:async () => url === '/web/garden/card/peer'
            ? {making:'<b>Pixel art</b>', learning:'', ask:'', audience:''} : {intent:'friends'}
    }));
    assert.equal(card.hidden, false);
    assert.deepEqual(card.children.map(n => n.textContent), ['ui.garden.cardMaking','<b>Pixel art</b>']);
    assert.equal(intent.textContent, 'ui.garden.friends');
});

test('editing a personal card saves only explicit answers and clearing it resets visibility', async () => {
    const card = node(), form = node(), fields = node(), status = node(), clear = node();
    form.elements = {making:node(), learning:node(), ask:node(), audience:node()};
    form.querySelector = selector => selector === 'fieldset' ? fields : status;
    const empty = {making:'', learning:'', ask:'', audience:'friends'}, writes = [];
    await run('profile', {
        gardenCard:card, gardenIntent:node(), gardenCardForm:form, gardenCardClear:clear, gardenCardRetry:node()
    }, async (url, options) => {
        if (url === '/web/garden/profile/me') return {ok:true, json:async () => ({})};
        if (url === '/web/garden/card/me') return {ok:true, json:async () => empty};
        assert.equal(url, '/web/garden/card');
        assert.equal(options.method, 'POST');
        writes.push(JSON.parse(options.body));
        return {ok:true, json:async () => writes.at(-1)};
    });
    assert.equal(writes.length, 0);
    assert.equal(form.elements.audience.value, 'friends');
    form.elements.learning.value = 'Painting';
    form.elements.audience.value = 'everyone';
    form.onsubmit({preventDefault() {}});
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(writes, [{...empty, learning:'Painting', audience:'everyone'}]);
    assert.equal(card.children[1].textContent, 'Painting');
    clear.onclick();
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(writes[1], empty);
    assert.equal(form.elements.audience.value, 'friends');
    assert.equal(card.hidden, true);
});
