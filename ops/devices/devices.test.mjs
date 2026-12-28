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

test('native, Garden and group checks require fresh A/B reports on the same build', () => {
    const [a,b,c] = ['A','B','C'].map(report);
    delete b.checks.nativePush;
    delete a.checks.nativeCall;
    delete b.checks.nativeExpiry;
    delete a.checks.waiting;
    delete b.checks.tonight;
    delete a.checks.meetAgain;
    delete b.checks.groupConsent;
    assert.deepEqual(compare([a,b,c]).gaps, ['A/nativeCall/pending','A/waiting/pending','A/meetAgain/pending',
        'B/nativePush/pending','B/nativeExpiry/pending','B/tonight/pending','B/groupConsent/pending']);
    assert.throws(() => compare([a,b,{...c,revision:'a'.repeat(40)}]));
    assert.throws(() => normalize({...a,revision:'not a revision'}));
});

test('release check joins revision, single-host measurements, phone results and private review references', () => {
    const dir = mkdtempSync(join(tmpdir(),'aphrodite-release-'));
    const revision = 'a'.repeat(40);
    const summary = [
        'STAGING_REVISION ' + revision,
        'VPS_RECOVERY_OK garden gridfs keyring login elapsed_ms=54000',
        'VPS_OK prod tls keyring mongo_authenticated gridfs turn_listener no_redis no_s3 offline_import backup restore',
        'GARDEN_SINGLE_OK users=3 jvms=1 journey_ms=6112',
        'STACK_LOAD users=12 lanes=24 replicas=1 count=720 p50_ms=112.2 p95_ms=300.0 p99_ms=400.0 writes=120 rps=80.0',
        'GARDEN_BOOKINGS users=12 accepted=5 solo=2 conflicts=6 released=5 count=11 p50_ms=20.0 p95_ms=25.0 p99_ms=25.0',
        'STAGING_COMPLETE'
    ].join('\n');
    const review = {revision,maxRehearsalMs:54000,maxP95Ms:300,independentReview:'CR-12',moderatorReview:'MOD-22',
        capacityReview:'OPS-15',staticKeyLimitsAccepted:true,cleanupConfirmed:true};
    const phones = ['A','B','C'].map(role => ({...report(role),revision}));
    const run = (log, ratings, devices = phones, notice) => {
        const paths = [log, ratings, ...devices].map((value, i) => {
            const path = join(dir,String(i));
            writeFileSync(path, i === 0 ? value : JSON.stringify(value));
            return path;
        });
        if (notice !== undefined) {
            const file = join(dir,'notice.json');
            writeFileSync(file,JSON.stringify(notice));
            paths.unshift('--public',file);
        }
        return spawnSync(process.execPath,[fileURLToPath(new URL('../single/release.mjs',import.meta.url)),...paths],{encoding:'utf8'});
    };
    try {
        const pass = run(summary,review);
        assert.equal(pass.status,0);
        assert.deepEqual(JSON.parse(pass.stdout),{complete:true,gaps:[]});
        const notice = {managed:true,mode:'paused',operator:'Fixture',version:'R1',contact:'support@localhost.local',
            basis:'Fixture',recipients:'Fixture',retention:'Fixture'};
        const signed = {...review,noticeReview:'POL-1',staffCoverage:'OP-1',alertDelivery:'OP-2',rollbackRehearsal:'OP-3',
            offHostRecovery:'OP-4',newcomerTrial:'UX-1',meetingSupply:'OP-5',signedBuilds:'APP-1',noticeVersion:'R1',
            week:{hosts:2,free:6,solo:2,expectedGuests:6}};
        assert.equal(run(summary,signed,phones,notice).status,0);
        const missing = run(summary,{...signed,noticeVersion:'R2',week:{...signed.week,free:5},staffCoverage:null},phones,notice);
        assert.equal(missing.status,1);
        assert.deepEqual(JSON.parse(missing.stdout).gaps,['public/staffCoverage','public/notice','public/week']);
        assert.equal(run(summary,signed,phones,{...notice,contact:'test@example.test'}).status,1);
        assert.equal(run(summary,review,phones,notice).status,1);
        const incomplete = run(summary.replace('conflicts=6','conflicts=5').replace('STAGING_COMPLETE',''),{
            ...review,revision:'b'.repeat(40),maxP95Ms:299,maxRehearsalMs:53999,independentReview:null,
            moderatorReview:null,capacityReview:'invalid',staticKeyLimitsAccepted:false,cleanupConfirmed:false});
        assert.equal(incomplete.status,1);
        assert.deepEqual(JSON.parse(incomplete.stdout).gaps, ['staging/incomplete','build/mismatch','staging/recovery',
            'staging/load','staging/bookings','review/independentReview','review/capacityReview','review/moderatorReview',
            'review/staticKeyLimitsAccepted','review/cleanupConfirmed']);
        assert.deepEqual(JSON.parse(run(summary.replace('replicas=1','replicas=2'),review).stdout).gaps,['staging/load']);
        assert.deepEqual(JSON.parse(run(summary,review,['A','B','C'].map(report)).stdout).gaps,['build/mismatch']);
        phones[0].checks.nativeCall = {status:'fail'};
        const failed = run(summary,review);
        assert.equal(failed.status,1);
        assert.deepEqual(JSON.parse(failed.stdout).gaps,['A/nativeCall/fail']);
        assert.ok(!failed.stdout.includes(pair) && !failed.stdout.includes('CR-12'));
        assert.equal(run(summary,review,[phones[0],phones[0],phones[2]]).status,2);
    } finally { rmSync(dir,{recursive:true,force:true}); }
});
