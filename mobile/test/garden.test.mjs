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
    const run = async (action = 'list', id = 'room-0', enabled = false) =>
        JSON.parse(await call(site, action, id, enabled));
    return {window, context, requests, run};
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
