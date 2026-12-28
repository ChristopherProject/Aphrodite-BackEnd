const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '../../main/resources/static/js/call-devices.js'), 'utf8');
const settle = () => new Promise(resolve => setImmediate(resolve));
function track(kind) {
    return Object.assign(new EventTarget(), {
        enabled: true, kind, readyState: 'live',
        stop() { this.readyState = 'ended'; },
        getSettings() { return { deviceId: this.kind }; }
    });
}
function stream(...tracks) {
    return {
        getTracks: () => tracks,
        getVideoTracks: () => tracks.filter(t => t.kind === 'video'),
        addTrack(t) { tracks.push(t); },
        removeTrack(t) { tracks.splice(tracks.indexOf(t), 1); }
    };
}

function fixture({ video = true, display, capture } = {}) {
    const nodes = {};
    function element() {
        return Object.assign(new EventTarget(), {
            hidden: true, dataset: {}, parentElement: { querySelector: () => ({}) },
            querySelector: key => nodes[key] ??= element(),
            setAttribute(key, value) { this[key] = value; }, replaceChildren(...options) { this.options = options; },
            click() { this.dispatchEvent(new Event('click')); },
            select(value) { this.value = value; this.dispatchEvent(new Event('change')); }
        });
    }
    const overlay = element();
    const mic = track('audio'), camera = video ? track('video') : null, screen = track('video');
    const microphone = track('audio'), secondCamera = track('video');
    const mediaDevices = {
        getDisplayMedia: () => display ? display(screen) : stream(screen),
        getUserMedia: opts => capture ? capture(opts) : stream(opts.audio ? microphone : secondCamera),
        enumerateDevices: () => ['audioinput', 'videoinput', 'audiooutput'].map(kind => ({ kind, deviceId: kind }))
    };
    const sender = previous => ({ track: previous, async replaceTrack(next) { this.track = next; } });
    const call = {
        mode: video ? 'video' : 'audio', state: 'in-call',
        stream: video ? stream(mic, camera) : stream(mic),
        senders: { video: sender(camera), audio: sender(mic) },
        output: { setSinkId(value) { this.sinkId = value; } }
    };
    let active = call;
    const window = {};
    vm.runInNewContext(source, { window, navigator: { mediaDevices }, document: { createElement: element } });
    const ui = window.CallDevices(overlay, name => name, () => active);
    ui.render(call);
    return {
        call, nodes, overlay, mic, camera, screen, microphone, secondCamera,
        close() { active = null; ui.close(call); }
    };
}

test('sharing replaces only video, then restores the camera or null on browser stop', async () => {
    for (const video of [true, false]) {
        const { nodes, call, screen, mic, camera, overlay } = fixture({ video });
        nodes['#shareScreenBtn'].click();
        await settle();
        assert.equal(call.senders.video.track, screen);
        assert.equal(call.senders.audio.track, mic);
        if (video) assert.equal(camera.enabled, false);
        assert.equal(overlay.dataset.sharing, 'true');
        screen.stop();
        screen.dispatchEvent(new Event('ended'));
        await settle();
        assert.equal(call.senders.video.track, camera);
        if (video) assert.equal(camera.enabled, true);
        assert.equal(overlay.dataset.sharing, undefined);
    }
});

test('late display permission or a failed replacement releases capture and preserves camera', async () => {
    let grant;
    const late = fixture({ display: screen => new Promise(resolve => { grant = () => resolve(stream(screen)); }) });
    late.nodes['#shareScreenBtn'].click();
    late.close();
    grant();
    await settle();
    assert.equal(late.screen.readyState, 'ended');
    assert.equal(late.call.senders.video.track, late.camera);

    const other = fixture();
    other.call.senders.video.replaceTrack = () => Promise.reject(new Error('unsupported'));
    other.nodes['#shareScreenBtn'].click();
    await settle();
    assert.equal(other.screen.readyState, 'ended');
    assert.equal(other.call.senders.video.track, other.camera);
    assert.equal(other.camera.enabled, true);
});

test('microphone mute survives replacement and camera, output and teardown work independently', async () => {
    const { call, nodes, mic, microphone, secondCamera, camera, screen, close } = fixture();
    call.muted = true;
    nodes['#callDevicesBtn'].click();
    await settle();
    nodes['#callMic'].select('audioinput');
    await settle();
    assert.equal(mic.readyState, 'ended');
    assert.equal(call.senders.audio.track, microphone);
    assert.equal(microphone.enabled, false);
    nodes['#callCamera'].select('videoinput');
    await settle();
    assert.equal(camera.readyState, 'ended');
    assert.equal(call.senders.video.track, secondCamera);
    nodes['#callSpeaker'].select('audiooutput');
    await settle();
    assert.equal(call.output.sinkId, 'audiooutput');
    nodes['#shareScreenBtn'].click();
    await settle();
    close();
    assert.equal(screen.readyState, 'ended');
});
