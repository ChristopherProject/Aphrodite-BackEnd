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

test('one-off reunions work without a weekly series, only for checked-in viewers', () => {
    const {proposals,nextWeek} = require('../../main/resources/static/js/garden-model.js');
    const first = meeting('first',-120,{series:null,attended:true,joined:true});
    const rows = [meeting('other',20),meeting('full',90,{remaining:0,reunionOf:'first'}),
        meeting('cancel',30,{cancelled:true,reunionOf:'first'}),meeting('active',60,{reunionOf:'first'}),
        meeting('past',-90,{reunionOf:'first'})];
    assert.equal(following(rows,first,now),null);
    assert.deepEqual(proposals(rows,first,now).map(row=>row.id),['active','full']);
    for (const change of [{cancelled:true},{joined:false},{attended:false}])
        assert.deepEqual(proposals(rows,{...first,...change},now),[]);
    const old = {...first,start:first.start-21*86400000};
    assert.equal(+nextWeek(old,now),first.start+7*86400000);
});

test('highlights respect filters, availability, check-ins and opt-out without duplicates', () => {
    const {highlights} = require('../../main/resources/static/js/garden-model.js');
    const previous = meeting('past',-110,{joined:true,attended:true,people:[
        {id:'host',attended:true},{id:'reserved',attended:false}]});
    const rows = [meeting('full',1,{remaining:0}),meeting('soon',3),meeting('last',60),
        meeting('gone',4,{cancelled:true}),meeting('me',5,{joined:true}),
        meeting('unknown',120,{hostId:'reserved',remaining:3}),meeting('known',125,{hostId:'host',remaining:2})];
    const ids = (list,on=true) => highlights(list,[previous,...list],'me',now,on).map(item=>item.event.id);
    assert.deepEqual(ids(rows),['soon','last','known']);
    assert.deepEqual(ids(rows,false),['soon','last']);
    assert.deepEqual(ids(rows.slice(5)),['known']);
    assert.deepEqual(ids([rows[1]]),['soon']);
    assert.deepEqual(ids([...rows,meeting('again',400,{reunionOf:'past'})]),['soon','last','again']);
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

test('filter recovery relaxes one condition at a time, keeping waitlists and excluding closed dates', () => {
    const {alternatives} = require('../../main/resources/static/js/garden-model.js');
    const list = [meeting('remote',40),meeting('full',50,{area:'milano',interest:'art',remaining:0}),
        meeting('next',1440,{area:'milano'}),meeting('other',20,{area:'bergamo'}),
        meeting('cancel',30,{area:'milano',interest:'film',cancelled:true}),meeting('old',-90)];
    assert.deepEqual(alternatives(list,'gaming','milano',true,now),[
        {action:'allDates',count:1},{action:'allTopics',count:1},{action:'allAreas',count:2}
    ]);
    assert.deepEqual(alternatives(list,'music','bergamo',false,now),[{action:'allTopics',count:1}]);
    assert.deepEqual(alternatives([list[0]],'books','milano',false,now),[]);
    assert.deepEqual(alternatives([],'books','milano',true,now),[]);
});

test('each selectable topic has an editable draft in every language within event limits', () => {
    for (const lang of ['en','it','ru']) {
        const values = Object.fromEntries(fs.readFileSync(__dirname + '/../../main/resources/i18n/messages_' + lang + '.properties','utf8')
            .split(/\r?\n/).filter(s=>s.startsWith('ui.garden.')).map(s=>s.slice(10).split('=')));
        for (const topic of ['gaming','art','coding','music','film','books','sport','other']) {
            const title = values.draftTitle.replace('{0}',values[topic]);
            assert.ok(title.length > 0 && title.length <= 100 && !title.includes('undefined'));
            const task = values['draftTask.'+topic];
            assert.ok(task.length > 0 && task.length <= 500);
        }
    }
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

test('discovery includes full dates after bookable ones, calendar keeps active watches only', () => {
    const rows = [meeting('full',20,{remaining:0}),meeting('open',60),meeting('held',25,{remaining:0,watching:true}),
        meeting('gone',-80,{remaining:0,watching:true}),meeting('alert',90,{opportunity:true})];
    const ids = calendar => visible(rows,[],'',calendar,now,'',false,true).map(e => e.id);
    assert.deepEqual(ids(false),['alert','open','held','full']);
    assert.deepEqual(ids(true),['held']);
});

test('experience ranks series then topics, excludes unconfirmed, stale and cancelled events and respects opt out', () => {
    const {experience} = require('../../main/resources/static/js/garden-model.js');
    const rows = [meeting('previous',-90,{attended:true,joined:true}),
        meeting('cancel',-80,{interest:'art',series:'x',cancelled:true,attended:true}),
        meeting('skipped',-90,{interest:'music',series:'y',joined:true}),
        meeting('expired',-31*1440,{interest:'books',series:'z',attended:true}),
        meeting('near',20,{interest:'art',series:'x'}),meeting('music',30,{interest:'music',series:'y'}),
        meeting('books',40,{interest:'books',series:'z'}),meeting('game',90,{series:'new'}),meeting('series',120)];
    const ids = on => visible(rows,['art'],'',false,now,'',false,true,on).map(e => e.id);
    assert.deepEqual(ids(true),['series','game','near','music','books']);
    assert.deepEqual(ids(false),['near','music','books','game','series']);
    assert.equal(experience(rows,now)(rows[7]),'similar');
    assert.equal(experience(rows,now)(rows[8]),'sameSeries');
});

test('people met requires both check-ins, deduplicates by most recent meeting and skips closed access', () => {
    const {encounters} = require('../../main/resources/static/js/garden-model.js');
    const common = {joined:true,attended:true,people:[{id:'me',attended:true},{id:'a',attended:true},{id:'b',attended:false}]};
    const rows = [meeting('first',-500,common), meeting('last',-80,common), meeting('gone',-40,{...common,cancelled:true}),
        meeting('left',-30,{...common,joined:false}),meeting('absent',-20,{...common,attended:false}),
        meeting('expired',-32*1440,{...common,people:[{id:'c',attended:true}]})];
    assert.deepEqual(encounters(rows,'me',now).map(r => [r.person.id,r.event.id]),[['a','last']]);
});
