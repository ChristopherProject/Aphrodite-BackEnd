const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const script = fs.readFileSync(require('node:path').join(__dirname, '../../main/resources/static/js/local-history.js'), 'utf8');

function device() {
    const store = new Map();
    const localStorage = {
        setItem:(id, value) => store.set(id,value), getItem:id => store.get(id), removeItem:id => store.delete(id)
    };
    function start(meId) {
        const window = {APHRODITE:{meId}};
        const document = {getElementById:() => null, dispatchEvent:() => {}};
        vm.runInNewContext(script, {window, document, localStorage, Event});
        return window.AphroditeLocal;
    }
    return {start, store, history:() => JSON.parse(store.get('aphrodite.read.history') || '[]')};
}
function field() {
    return {value:'', addEventListener(type, cb) { this[type] = cb; }, removeEventListener(type) { delete this[type]; }};
}

test('draft binding survives reload, never persists secret text and isolates sign-in changes', () => {
    const {start, store} = device();
    const local = start('A'), input = field();
    local.bind(input, 'direct:B');
    input.value = 'unposted draft';
    input.input();
    local.bind(input, 'secret:B');
    input.value = 'sensitive';
    assert.equal(input.input, undefined);
    const restored = field();
    start('A').bind(restored, 'direct:B');
    assert.equal(restored.value, 'unposted draft');
    assert.doesNotMatch([...store.values()].join(), /sensitive/);
    const other = start('B');
    const fresh = field();
    other.bind(fresh, 'direct:B');
    assert.equal(fresh.value, '');
    restored.input();
    assert.doesNotMatch([...store.values()].join(), /unposted/);
    other.purge();
    assert.equal(store.size, 0);
});

test('offline snapshots require consent, honor limits, and exclude secret and temporary messages', () => {
    const {start, store, history} = device();
    const local = start('A');
    const row = {time:'2026', text:'sample', id:'1', from:'B'};
    local.remember('direct:B', 'B', [row]);
    assert.deepEqual(history(), []);
    local.enable(true);
    for (let i=0;i<25;i++) local.remember('room:' + i, String(i),
        Array.from({length:80}, (_,j) => ({...row, id:String(j)})));
    assert.equal(history().length,20);
    assert.equal(history()[0].items.length,50);
    local.remember('secret:B', 'B', [{...row,text:'never'}]);
    local.remember('direct:B','B',[{...row,expires_at:'soon',text:'temporary'}]);
    assert.doesNotMatch([...store.values()].join(), /never|temporary/);
    local.forget('room:24');
    assert.equal(history().length,19);
    local.enable(false);
    assert.deepEqual(history(), []);
});
