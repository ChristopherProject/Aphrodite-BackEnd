import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createContext, runInContext} from 'node:vm';

const source = readFileSync(new URL('../shared/garden.js', import.meta.url), 'utf8');
const site = 'https://garden.example.invalid';
const now = Date.parse('2026-12-28T20:00:00Z');
const minute = 60_000;
const meeting = {
    id:'room-0', title:'Disegniamo un mostro', task:'Dai un nome al personaggio.',
    hostId:'a', host:'Leo', interest:'art', duration:30, start:now + 5*minute,
    micOptional:true, remaining:1, people:[{username:'Other person'}]
};
function page(items = [meeting]) {
    const requests = [];
    const payload = {
        interests:['art'], events:items, survey:{day:7, people:['Private answer'], answered:false}
    };
    const window = {APHRODITE:{meId:'b'}, DevicePrivacy:{locked:false}};
    const context = createContext({
        window, location:new URL(site), document:{querySelector:() => null},
        Date:class Clock extends Date { static now() { return now; } }, AbortSignal,
        async fetch(path, options) {
            requests.push({path, ...options});
            return {ok:true, json:async () => options.method === 'GET' ? payload : {ok:true}};
        }
    });
    const call = runInContext(source, context);
    const run = async (action = 'list', id = 'room-0', enabled = false, view) =>
        JSON.parse(await call(site, action, id, enabled, view));
    return {window, context, requests, run, payload};
}

test('discovery exposes the card, with no participant list or survey choices', async () => {
    const {requests,run} = page();
    const response = await run();
    const [card] = response.events;
    assert.equal(response.status, 'ok');
    assert.equal(response.checkIn, true);
    assert.equal(requests[0].path, '/web/garden');
    assert.equal(requests[0].cache, 'no-store');
    assert.equal(requests[0].credentials, 'same-origin');
    assert.equal(requests[0].redirect, 'error');
    assert.equal(card.title, meeting.title);
    assert.equal(card.status, 'Ultimo posto');
    assert.match(card.label, /Tra i tuoi interessi/);
    assert.equal(card.canBook, true);
    assert.equal(card.canAttend, false);
    assert.doesNotMatch(JSON.stringify(response), /Private answer|Other person/);
});

test('one-off suggestions use common check-ins without returning rosters to native views', async () => {
    const {run,payload} = page([
        {...meeting,id:'prior',start:now-120*minute,joined:true,attended:true,
            people:[{id:'a',attended:true,username:'private'},{id:'z',attended:false}]},
        {...meeting,id:'proposal',reunionOf:'prior',start:now+50*minute},
        {...meeting,id:'host',start:now+42*minute},
        {...meeting,id:'other',hostId:'z',start:now+41*minute}
    ]);
    const top = await run('list','',false,'explore');
    assert.deepEqual(top.events.map(e=>e.id),['proposal','host','other']);
    assert.match(top.events[0].label,/Di nuovo insieme/);
    assert.match(top.events[1].label,/Conosci chi organizza/);
    assert.doesNotMatch(JSON.stringify(top),/private|prior|reunionOf/);
    assert.match((await run('list','',false,'calendar')).events[0].details,/Rifacciamolo/);
    payload.suggestions = false;
    assert.doesNotMatch(JSON.stringify(await run()),/Di nuovo insieme|Conosci chi organizza/);
});

test('agenda puts the next meeting first and closes past or cancelled meetings', async () => {
    const {run} = page([
        {...meeting, id:'past', joined:true, start:now - 65*minute},
        {...meeting, id:'upcoming', joined:true, start:now + 20*minute},
        {...meeting, id:'cancelled', joined:true, cancelled:true},
        {...meeting, id:'live', joined:true, start:now - minute},
        {...meeting, id:'full', remaining:0}
    ]);
    const {events} = await run();
    assert.equal(events[0].id, 'live');
    assert.equal(events[0].canAttend, true);
    assert.equal(events[1].canBook, false);
    assert.equal(events[2].id, 'upcoming');
    assert.equal(events[2].canAttend, false);
    assert.deepEqual(events.slice(3).map(e => e.id), ['cancelled','past']);
    assert.ok(events.slice(3).every(e => !e.active && !e.canAttend && !e.canBook));
});

test('Explore prioritizes open check-ins and interests, and places full dates last', async () => {
    const {run} = page([
        {...meeting, id:'early', interest:'film', start:now + 30*minute},
        {...meeting, id:'art', start:now + 35*minute},
        {...meeting, id:'live', interest:'other', start:now - 2*minute},
        {...meeting, id:'unavailable', remaining:0},
        {...meeting, id:'already', remaining:0, joined:true},
        {...meeting, id:'past', start:now - 40*minute, joined:true},
        {...meeting, id:'cancelled', joined:true, cancelled:true}
    ]);
    const explore = await run('list', '', false, 'explore');
    assert.deepEqual(explore.events.map(e => e.id), ['live','already','art','early','unavailable']);
    const calendar = await run('list', '', false, 'calendar');
    assert.deepEqual(calendar.events.map(e => e.id), ['already','cancelled','past']);
});

test('a completed date can reserve the next available one independently of contact requests', async () => {
    const series = {...meeting, series:'art-lab'};
    const {run,requests} = page([
        {...series, id:'first', start:now - 30*minute, joined:true, attended:true,
            people:[{id:'a', username:'Private name', attended:true}]},
        {...series, id:'cancelled', cancelled:true},
        {...series, id:'full', remaining:0},
        {...series, id:'elsewhere', series:'other-lab'},
        {...series, id:'later', start:now + 4*60*minute},
        {...series, id:'next', start:now + 3*60*minute, onlySolo:true, soloRemaining:1, area:'bergamo'}
    ]);
    const {events} = await run('list', '', false, 'calendar');
    assert.equal(events.length, 1);
    const [card] = events;
    assert.match(card.details, /richieste di contatto/);
    assert.match(card.next, /Bergamo/);
    assert.deepEqual(card.booking, {id:'next', soloAvailable:true, onlySolo:true});
    assert.equal(card.calendar, null);
    assert.doesNotMatch(JSON.stringify(card), /Private name/);
    await run('joinSolo', card.booking.id, false, 'calendar');
    assert.deepEqual(requests.map(r => r.method + ' ' + r.path),
        ['GET /web/garden', 'POST /web/garden/events/next/join', 'GET /web/garden']);
    assert.deepEqual(JSON.parse(requests[1].body), {solo:true});
});

test('repeat dates already in the calendar have no duplicate booking action', async () => {
    const {run} = page([
        {...meeting, id:'done', series:'s', joined:true, start:now - 35*minute},
        {...meeting, id:'booked', series:'s', joined:true, remaining:0, area:'milano'},
        {...meeting, id:'available', series:'s', start:now + 90*minute, remaining:3, soloRemaining:1}
    ]);
    const {events:[booked, available, done]} = await run();
    assert.match(done.next, /Già in agenda/);
    assert.equal(done.booking, null);
    assert.equal(available.calendar, null);
    assert.deepEqual(available.booking, {id:'available', soloAvailable:true, onlySolo:false});
    assert.match(available.timing, /Online/);
    assert.deepEqual(booked.calendar, {area:'Milano', start:meeting.start, end:meeting.start + 30*minute});
});

test('seat and reminder changes reload the server state, check-in opens the assigned room', async () => {
    const {run,requests} = page();
    for (const action of ['join', 'reminder', 'leave']) {
        await run(action, 'room-0', true);
        const first = requests.shift();
        assert.equal(first.method, 'POST');
        assert.equal(first.path, '/web/garden/events/room-0/' + action);
        if (action === 'reminder') assert.deepEqual(JSON.parse(first.body), {enabled:true});
        else assert.equal(first.body, undefined);
        assert.equal(requests.shift().method, 'GET');
    }
    assert.deepEqual(await run('attend'), {status:'room',roomId:'room-0'});
    assert.equal(requests.length, 1);
});

test('locked pages and navigation outside the authorized document return to Web', async () => {
    const {run,context,window,requests} = page();
    window.DevicePrivacy.locked = true;
    assert.equal((await run()).status, 'web');
    window.DevicePrivacy.locked = false;
    context.location = new URL('https://outside.example.invalid');
    assert.equal((await run('join')).status, 'web');
    assert.equal(requests.length, 0);
});

test('dismiss late responses on account change and handle stale availability', async () => {
    const {run,context,window} = page();
    context.fetch = async () => ({status:409,ok:false});
    assert.equal((await run('join')).status, 'update');
    context.fetch = async () => ({status:401,ok:false});
    assert.equal((await run()).status, 'login');
    context.fetch = async () => {
        window.APHRODITE.meId = 'c';
        return {ok:true,json:async () => ({events:[meeting]})};
    };
    assert.deepEqual(await run(), {status:'web'});
});

test('private availability covers all areas using the device zone and can stop a filtered watch', async () => {
    const {requests,run,payload} = page([]);
    payload.tonight = {solo:true, topic:'art', area:'milano', expires:now + 180*minute};
    const updated = await run('tonightSolo', '', true, 'explore');
    assert.match(updated.tonight, /Arte · Milano · Vengo da solo/);
    assert.deepEqual(updated.events, []);
    assert.equal(requests[0].path, '/web/garden/tonight');
    assert.deepEqual(JSON.parse(requests[0].body), {enabled:true,solo:true,area:'',topic:'',
        zone:Intl.DateTimeFormat().resolvedOptions().timeZone});
    payload.tonight = null;
    assert.equal((await run('tonight', '', false)).tonight, null);
    assert.equal(JSON.parse(requests[2].body).enabled, false);
});

test('full dates support opt-in and withdrawal, solo-only vacancies allow a regular watch', async () => {
    const {requests,run,payload} = page([
        {...meeting, id:'full', remaining:0},
        {...meeting, id:'solo', onlySolo:true, remaining:1}
    ]);
    const result = await run('list', '', false, 'explore');
    const [solo,full] = result.events;
    assert.equal(solo.wait.onlySolo, true);
    assert.equal(solo.booking.onlySolo, true);
    assert.equal(full.booking, null);
    assert.equal(full.wait.watching, false);
    await run('waitSolo', 'full', true);
    assert.equal(requests[1].path, '/web/garden/events/full/waitlist');
    assert.deepEqual(JSON.parse(requests[1].body), {enabled:true, solo:true});
    payload.events[0].watching = true;
    payload.events[0].watchSolo = true;
    const agenda = await run('list', '', false, 'calendar');
    assert.equal(agenda.events.length, 1);
    assert.deepEqual(agenda.events[0].wait, {watching:true, solo:true, onlySolo:false});
    await run('waitlist', 'full', false);
    assert.deepEqual(JSON.parse(requests[4].body), {enabled:false,solo:false});
    assert.equal((await run('waitlist','../room',true)).status,'update');
    assert.ok(!requests.some(r => r.path.endsWith('/join')));
});

test('recent check-ins rank a returning group before similar interests and respect opt-out', async () => {
    const {run,payload} = page([
        {...meeting, id:'past', start:now-120*minute, joined:true, attended:true,series:'drawing'},
        {...meeting, id:'cancelled', interest:'film', start:now-120*minute, attended:true,cancelled:true},
        {...meeting, id:'old', interest:'music', start:now-31*86400000, attended:true},
        {...meeting, id:'art', start:now+30*minute},
        {...meeting, id:'group', start:now+40*minute, series:'drawing', reliability:{confirmed:3,dates:4}},
        {...meeting, id:'film', start:now+21*minute,interest:'film'},
        {...meeting, id:'music', start:now+20*minute,interest:'music'}
    ]);
    payload.interests = [];
    const result = await run('list', '', false, 'explore');
    assert.deepEqual(result.events.map(e => e.id), ['group','art','music','film']);
    assert.match(result.events[0].label, /stesso gruppo/);
    assert.match(result.events[0].reliability, /3 incontri su 4/);
    assert.match(result.events[1].label, /Simile/);
    assert.equal(result.events[1].reliability, null);
    payload.suggestions = false;
    const plain = await run('list', '', false, 'explore');
    assert.deepEqual(plain.events.map(e => e.id), ['music','film','art','group']);
    assert.doesNotMatch(JSON.stringify(plain), /stesso gruppo|Simile/);
});
