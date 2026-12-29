const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const script = fs.readFileSync(require.resolve('../../main/resources/static/js/garden-stats.js'), 'utf8');
const sample = {enrolled:20, opened7:20, answered7:16, closed7:20, missed7:4,
    mature:20, eligible30:16, both:14, closed30:20, missed30:2, mutual:4};

function render(data, lang = 'en') {
    const window = {t:key => key.replace('ui.garden.', '')};
    const document = {documentElement:{lang}, createElement:tag => ({tag})};
    vm.runInNewContext(script, {window, document});
    const rows = {};
    window.renderGardenStats({
        replaceChildren() {},
        append(label, value) {
            assert.equal(label.tag, 'dt');
            assert.equal(value.tag, 'dd');
            rows[label.textContent] = value.textContent;
        }
    }, data);
    return rows;
}

test('empty cohorts and upcoming questions show no misleading percentages', () => {
    assert.deepEqual(render({enrolled:0}), {enrolled:'0', statsStatus:'statsEmpty'});
    const rows = render({...sample, opened7:0, closed7:0, answered7:0, missed7:0,
        mature:0, eligible30:0, both:0, closed30:0, missed30:0, mutual:0});
    assert.equal(rows.statsAnswered7, 'statsWaiting');
    assert.equal(rows.bothWaves, 'statsWaiting');
    assert.equal(rows.mutual, 'statsWaiting');
});

test('coverage and reciprocal contacts use everyone enrolled, including nonrespondents', () => {
    const rows = render(sample);
    assert.equal(rows.statsStatus, 'statsClosed');
    assert.equal(rows.statsAnswered7, '16/20 · 80%');
    assert.equal(rows.bothWaves, '14/20 · 70%');
    assert.equal(rows.mutual, '4/20 · 20%');
    assert.equal(rows.statsMissed7, '4');
    assert.equal(rows.statsMissed30, '2');
});

test('a participant with an open second window keeps results provisional even after day 30', () => {
    const rows = render({enrolled:3, opened7:3, answered7:2, closed7:3, missed7:1,
        mature:3, eligible30:2, both:1, closed30:2, missed30:0, mutual:0}, 'it_IT');
    assert.equal(rows.statsStatus, 'statsProvisional');
    assert.equal(rows.bothWaves, '1/3 · 33,3%');
    assert.equal(rows.mutual, '0/3 · 0%');
    assert.equal(rows.statsClosed30, '2');
    assert.equal(rows.statsMissed30, '0');
});

test('original totals remain readable before the server update', () => {
    assert.deepEqual(render({enrolled:5, mature:4, both:3, mutual:2}), {
        enrolled:'5', mature:'4', bothWaves:'3/5 · 60%', mutual:'2/5 · 40%'
    });
});
