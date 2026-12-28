import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createCode, result, normalize, compare, readLocal, steps, observations, required} from './public/workflow.mjs';
import {loopback, counters} from './public/loopback.mjs';
import {webcrypto} from 'node:crypto';
import {spawnSync} from 'node:child_process';
import {mkdtempSync, writeFileSync, rmSync, readFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';

const pair = createCode(webcrypto);
const report = role => normalize({schema:1, pair, role, system:role === 'B' ? 'iOS' : 'Android',
    checks:Object.fromEntries(steps.map(([step]) => [step, {status:'pass',seconds:3,relayConfirmed:true,
        ...Object.fromEntries(Object.keys(observations[step] || {}).map(name => [name,true])),
        audioPackets:50,videoFrames:19,released:true,privateData:'omit'}]))});

test('export excludes free text, unknown values and other device details', () => {
    const sample = report('A');
    sample.device = 'omit';
    sample.checks.capture.raw = 'omit';
    sample.checks.handoff.comments = 'omit';
    assert.doesNotMatch(JSON.stringify(normalize(sample)),/omit/);
    assert.throws(() => normalize({...sample, pair:'not a code'}));
    assert.deepEqual(result('capture','fail',{reason:'omit'}), {status:'fail',reason:'media'});
    assert.throws(() => result('turn','pass',{}));
    assert.throws(() => result('handoff','pass',{seconds:301}));
    assert.throws(() => result('capture','pass',{audioPackets:1,videoFrames:1}));
});

test('expired, malformed and stale records do not restore', () => {
    const data = report('A');
    const local = JSON.stringify({expiry:100,data});
    assert.deepEqual(readLocal(local,99), data);
    assert.equal(readLocal(local,100),null);
    assert.equal(readLocal('broken'),null);
    assert.equal(readLocal(JSON.stringify({data,expiry:999999999}),0),null);
});

test('garden, consent and history outcomes require both observations and never contain personal material', () => {
    for (const [step, fields] of Object.entries(observations)) {
        const [first, second] = Object.keys(fields);
        const proof = {[first]:true, [second]:true};
        assert.throws(() => result(step, 'pass', {[first]:true}));
        assert.throws(() => result(step, 'pass', {...proof, [second]:'yes'}));
        assert.deepEqual(result(step, 'pass', {...proof, code:'omit', excerpt:'omit', participant:'omit'}),
            {status:'pass',...proof});
        assert.deepEqual(result(step, 'pending', proof), {status:'pending'});
        assert.deepEqual(result(step, 'fail', proof), {status:'fail'});
    }
});

test('previous device exports require fresh Garden checks and role C can leave transfers pending', () => {
    const [a,b,c] = ['A','B','C'].map(report);
    for (const field of Object.keys(observations)) delete c.checks[field];
    assert.deepEqual(required('C').map(([key]) => key), ['capture','group','garden','gardenReturn']);
    assert.deepEqual(compare([a,b,c]).gaps, ['C/garden/pending','C/gardenReturn/pending']);
    c.checks.garden = a.checks.garden;
    c.checks.gardenReturn = a.checks.gardenReturn;
    assert.equal(compare([a,b,c]).complete,true);
    delete b.checks.consent;
    a.checks.transfer = {status:'fail'};
    assert.deepEqual(compare([a,b,c]).gaps, ['A/transfer/fail','B/consent/pending']);
});

test('a complete set requires two systems, three roles, one run and all required outcomes', () => {
    const [a,b,c] = ['A','B','C'].map(report);
    c.checks.handoff = {status:'pending'};
    assert.equal(compare([a,b,c]).complete,true);
    assert.equal(compare([a,b]).complete,false);
    assert.throws(() => compare([a,a]));
    assert.throws(() => compare([a,{...b,pair:'ABCDEFGZ' === pair ? 'ABCDEFGA':'ABCDEFGZ'}]));
    assert.deepEqual(compare([a,{...b,system:'Android'},c]).gaps,['iOS/missing']);
    assert.deepEqual(compare([a,{...b,system:'Android'},{...c,system:'iOS'}]).gaps,['iOS/missing']);
    b.checks.push = {status:'fail'};
    assert.deepEqual(compare([a,b,c]).gaps,['B/push/fail']);
});

test('offline CLI reports gaps without printing the pair code', () => {
    const dir = mkdtempSync(join(tmpdir(),'aphrodite-check-'));
    try {
        const inputs = ['A','B','C'].map(role => {
            const path = join(dir,role+'.json');
            writeFileSync(path,JSON.stringify(report(role)));
            return path;
        });
        const cli = paths => spawnSync(process.execPath,[fileURLToPath(new URL('./compare.mjs',import.meta.url)),...paths],{encoding:'utf8'});
        assert.equal(cli(inputs).status,0);
        const incomplete = cli(inputs.slice(0,2));
        assert.equal(incomplete.status,1);
        assert.equal(incomplete.stdout.includes(pair),false);
        assert.equal(cli([inputs[0],inputs[0]]).status,2);
    } finally { rmSync(dir,{recursive:true,force:true}); }
});

const samples = [
    {type:'inbound-rtp',kind:'audio',packetsReceived:15},
    {type:'inbound-rtp',mediaType:'video',framesDecoded:4},
    {type:'local-candidate',address:'omit'},
    {type:'outbound-rtp',kind:'audio',packetsReceived:80}
];
test('loopback reads inbound counters and releases both peers and capture', async () => {
    assert.deepEqual(counters(samples),{audioPackets:15,videoFrames:4});
    const track = {stop(){this.readyState='ended';}};
    let closed = 0;
    class Peer {
        constructor(opts){assert.deepEqual(opts.iceServers,[]);}
        async setLocalDescription(){this.localDescription={};}
        async setRemoteDescription(description){this.remoteDescription=description;}
        addTrack(){}
        async getStats(){return samples;}
        close(){closed++;}
    }
    const host = {isSecureContext:true,RTCPeerConnection:Peer,
        navigator:{mediaDevices:{getUserMedia:async()=>({getTracks:()=>[track]})}}};
    const value = await loopback(new AbortController().signal,host);
    assert.deepEqual(value,{status:'pass',audioPackets:15,videoFrames:4,released:true});
    assert.equal(closed,2);
    assert.equal(track.readyState,'ended');
});

test('permission prompts resolving after cancellation release tracks immediately', async () => {
    let finish, stopped = false;
    const host = {isSecureContext:true, RTCPeerConnection:class {},
        navigator:{mediaDevices:{getUserMedia:()=>new Promise(resolve=>finish=resolve)}}};
    const controller = new AbortController();
    const checking = loopback(controller.signal, host);
    controller.abort();
    assert.equal((await checking).reason,'cancelled');
    finish({getTracks:()=>[{stop(){stopped=true;}}]});
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(stopped,true);
});

test('page uses local assets and has no reporting network calls', () => {
    const read = path => readFileSync(new URL('./public/'+path,import.meta.url),'utf8');
    assert.match(read('index.html'),/connect-src 'none'/);
    for(const file of ['check.mjs','workflow.mjs','loopback.mjs']) {
        assert.doesNotMatch(read(file), /\b(fetch|sendBeacon|XMLHttpRequest|WebSocket|EventSource|cookie|userAgent)\b/);
    }
})
