const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {when, visible, following, localStamp, calendarFile} = require('../../main/resources/static/js/garden-model.js');

const now = +new Date(2027, 0, 15, 17, 0);
const minute = 60000;
const meeting = (id, offset, extra) => ({id, start:now + offset * minute, duration:45,
    remaining:1, interest:'gaming', series:'room', ...extra});

test('check-in starts 15 minutes before and closes at the end, including for a cancelled slot', () => {
    const row = meeting('a', 15);
    assert.equal(when(row, now - 1), 'upcoming');
    assert.equal(when(row, now), 'opening');
    assert.equal(when(row, row.start), 'live');
    assert.equal(when(row, row.start + 45 * minute), 'ended');
    assert.equal(when({...row, cancelled:true}, now), 'cancelled');
});

test('Explore prioritizes open rooms and interests while calendar keeps past bookings and cancellations', () => {
    const rows = [meeting('other', 24), meeting('interest', 61, {interest:'art'}),
        meeting('live', -8), meeting('tomorrow', 1440, {interest:'art'}), meeting('over', -90, {joined:true}),
        meeting('full', 22, {remaining:0}), meeting('mine', 41, {remaining:0, joined:true}),
        meeting('cancel', 30, {cancelled:true, joined:true})];
    const ids = (calendar, topic = '') => visible(rows, ['art'], topic, calendar, now).map(e => e.id);
    assert.deepEqual(ids(false), ['live','interest','other','mine','tomorrow']);
    assert.deepEqual(ids(false, 'art'), ['interest','tomorrow']);
    assert.deepEqual(ids(true), ['mine','cancel','over']);
    assert.equal(rows[0].id, 'other');
});

test('a follow-up uses the next reachable meeting in the same series, never an unrelated group', () => {
    const first = meeting('first', -300);
    const list = [meeting('other', 30, {series:'not-ours'}), meeting('old', -100),
        meeting('gone', 60, {cancelled:true}), meeting('full', 90, {remaining:0}),
        meeting('later', 250), meeting('ours', 180, {joined:true,remaining:0})];
    assert.equal(following(list, first, now).id, 'ours');
    assert.equal(following(list, {...first,series:null}, now), null);
    assert.equal(following(list, list[4], now), null);
});

test('area and today are independent filters and never hide booked dates from the calendar', () => {
    const list = [meeting('remote',40),meeting('local',50,{area:'milano'}),
        meeting('next',1440,{area:'milano',joined:true}),meeting('other',20,{area:'bergamo'})];
    const ids = (area,today,calendar=false) => visible(list,[], '',calendar,now,area,today).map(e => e.id);
    assert.deepEqual(ids('online',true),['remote']);
    assert.deepEqual(ids('milano',true),['local']);
    assert.deepEqual(ids('milano',false),['local','next']);
    assert.deepEqual(ids('bergamo',true,true),['next']);
    const live = meeting('late',-8,{start:+new Date(2027,0,14,23,55)});
    assert.equal(visible([live],[], '',false,+new Date(2027,0,15,0,2),'',true).length,1);
    const file = area => calendarFile({...list[1],area},'https://example.test/garden',now);
    assert.ok(file('milano').includes('LOCATION:Milano\r\n'));
    assert.ok(!file('street').includes('LOCATION:'));
});

test('local form time round trips and calendar downloads preserve times, multiline text and characters', () => {
    const start = +new Date('2027-01-21T20:45:00Z');
    assert.equal(+new Date(localStamp(new Date(start))), start);
    const row = meeting('abc', 10, {start, title:'Prova, poi disegna',task:'Prova; scrivi\n' + '🎨'.repeat(30)});
    const file = calendarFile(row, 'https://garden.example/garden?event=abc', now);
    assert.match(file, /DTSTART:20270121T204500Z\r\nDTEND:20270121T213000Z/);
    assert.ok(file.includes('SUMMARY:Prova\\, poi disegna'));
    for (const line of file.split('\r\n')) assert.ok(Buffer.byteLength(line) <= 75);
    assert.ok(file.replace(/\r\n /g, '').includes('DESCRIPTION:Prova\\; scrivi\\n' + '🎨'.repeat(30)));
});

test('Open Garden resources cover the same labels across all supported languages', () => {
    const labels = ['en','it','ru'].map(lang =>
        fs.readFileSync(__dirname + '/../../main/resources/i18n/messages_' + lang + '.properties','utf8')
            .split(/\r?\n/).filter(s => s.startsWith('ui.garden.')).map(s => {
                const [key,value] = s.split('=');
                assert.ok(value.trim());
                return key;
            }).sort());
    assert.ok(labels[0].includes('ui.garden.explore'));
    assert.equal(new Set(labels[0]).size, labels[0].length);
    assert.deepEqual(labels[0], labels[1]);
    assert.deepEqual(labels[1], labels[2]);
});
