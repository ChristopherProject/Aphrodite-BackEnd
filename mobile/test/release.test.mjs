import test from 'node:test';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {plan,checkIos,checkAndroid,compareAdapters} from '../release.mjs';

const cli = fileURLToPath(new URL('../release.mjs',import.meta.url));
const fixture = {APHRODITE_HOST:'garden.fixture-regression.it', APHRODITE_VERSION:'1.2.3', APHRODITE_BUILD:'22',
    APHRODITE_TEAM_ID:'A012345678', APHRODITE_BUNDLE_ID:'it.fixture.garden',
    APHRODITE_PROFILE_UUID:'00000000-0000-0000-0000-111111111111'};
const invoke = (...args) => spawnSync(process.execPath,[cli,...args],
    {encoding:'utf8',env:{...fixture,PATH:'',DO_NOT_PRINT:'private-canary'}});

test('preflight performs no build, publication, credential reads or tool invocations',()=>{
    for (const target of ['android','ios']) {
        const {status,stdout,stderr} = invoke(target);
        assert.equal(status,0);
        assert.equal(stdout,'MOBILE_PREFLIGHT_OK '+target+' configuration only\n');
        assert.equal(stderr,'');
    }
    for (const args of [['ios','--upload'],['android','--build'],['invalid']]) {
        const {status,stdout,stderr} = invoke(...args);
        assert.equal(status,1);
        assert.equal(stdout,'');
        for (const value of [...Object.values(fixture),'private-canary']) assert.ok(!stderr.includes(value));
    }
});
test('store target requires a public hostname, explicit version and numeric build',()=>{
    for (const host of ['', 'example.org', 'chat.example.com','aphrodite.invalid','alpha.test','localhost',
        '192.0.2.1','host:443','a.b.it/path','https://host.it','Host.it','a..it','a@b.it','-a.it','a-.it',
        'chat.local','chat.internal', 'a'.repeat(64)+'.it']) {
        assert.throws(()=>plan('android',{...fixture,APHRODITE_HOST:host}),/HOST/);
    }
    for (const version of ['','01.1.1','1.1','1.1.4-dev','0.0.0']) {
        assert.throws(()=>plan('android',{...fixture,APHRODITE_VERSION:version}),/VERSION/);
    }
    for (const build of ['','0','-1','1.3','004','10000']) {
        assert.throws(()=>plan('android',{...fixture,APHRODITE_BUILD:build}),/BUILD/);
    }
    for (const key of ['APHRODITE_TEAM_ID','APHRODITE_PROFILE_UUID','APHRODITE_BUNDLE_ID']) {
        assert.throws(()=>plan('ios',{...fixture,[key]:''}));
    }
});

test('Android checks package, version, host and release mode before returning an AAB',()=>{
    const app = plan('android',fixture);
    const xml='<manifest xmlns:android="urn:android" android:versionCode="22" android:versionName="1.2.3" package="it.adrian.aphrodite"><application/></manifest>';
    const strings = host => Buffer.from([host.length,...Buffer.from(host),0]);
    checkAndroid(app,xml,strings(app.host));
    checkAndroid(app,xml,strings('https://'+app.host));
    for (const host of ['aphrodite.invalid','other.'+app.host]) assert.throws(()=>checkAndroid(app,xml,strings(host)));
    for (const changed of [xml.replace('22','2'),xml.replace('1.2.3','1.2.2'),xml.replace('adrian','other'),
        xml.replace('application','application android:debuggable="true"')])
        assert.throws(()=>checkAndroid(app,changed,strings(app.host)));
});
test('iOS distribution requires the expected host, app-bound domain, identifiers and signed entitlements',()=>{
    const app = plan('ios',fixture);
    const info={AphroditeHost:app.host,WKAppBoundDomains:[app.host],CFBundleIdentifier:app.id,
        CFBundleIcons:{CFBundlePrimaryIcon:{CFBundleIconName:'AppIcon'}},
        CFBundleVersion:app.build,CFBundleShortVersionString:app.version};
    const privacy={NSPrivacyAccessedAPITypes:[{NSPrivacyAccessedAPIType:'NSPrivacyAccessedAPICategoryUserDefaults',
        NSPrivacyAccessedAPITypeReasons:['CA92.1']}]};
    const rights={'aps-environment':'production','com.apple.developer.team-identifier':app.team};
    checkIos(app,info,rights,privacy);
    assert.throws(()=>checkIos(app,info,rights,{}));
    assert.throws(()=>checkIos(app,info,rights,{NSPrivacyAccessedAPITypes:[]}));
    for (const key of Object.keys(info)) assert.throws(()=>checkIos(app,{...info,[key]:''},rights,privacy));
    for (const value of [{'get-task-allow':true},{'aps-environment':'development'},{'com.apple.developer.team-identifier':'other'}])
        assert.throws(()=>checkIos(app,info,{...rights,...value},privacy));
});
test('both adapters must match their tested bytes',()=>{
    const read = name=>readFileSync(new URL('../shared/'+name,import.meta.url));
    compareAdapters(read);
    for (const asset of ['garden.js','alerts.js']) {
        assert.throws(()=>compareAdapters(name=>name===asset? Buffer.alloc(0):read(name)));
    }
});
