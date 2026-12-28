const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '../../main/resources/static/js/call.js'), 'utf8');

const settle = () => new Promise(resolve => setImmediate(resolve));
const offer = { type: 'incoming-offer', from: 'bob', callId: '1', sdp: { type: 'offer', sdp: 'm=audio 9 RTP/SAVPF 111' } };

function loadCall({ capture, deliver, ringSeconds, ...extra } = {}) {
    const nodes = {};
    function element() {
        return Object.assign(new EventTarget(), {
            dataset: {}, classList: { add() {}, remove() {}, contains: () => false },
            querySelector: find, focus() {}, setAttribute(name, value) { this[name] = value; },
            showModal() { this.open = true; }, close() { this.open = false; },
            click() { this.dispatchEvent(new Event('click')); }
        });
    }
    const find = selector => nodes[selector] ??= element();
    const body = Object.assign(element(), {
        appendChild(el) { nodes['.' + el.className] = el; },
        closest: () => ({ dataset: { callUser: 'bob' } })
    });
    const mic = Object.assign(new EventTarget(), {
        kind: 'audio', enabled: true, stopped: false, stop() { this.stopped = true; }
    });
    const stream = { getTracks: () => [mic], getAudioTracks: () => [mic] };
    const requests = [];
    const constraints = [];
    let events, peer;
    class Peer extends EventTarget {
        constructor(config) { super(); peer = this; this.config = config; }
        addTrack(track) { this.track = track; }
        createOffer() { return { type: 'offer' }; }
        createAnswer() { return { type: 'answer' }; }
        setLocalDescription() {}
        setRemoteDescription(description) { this.remoteDescription = description; }
        close() { this.closed = true; }
    }
    vm.runInNewContext(source, {
        window: Object.assign(new EventTarget(), { APHRODITE: { meId: 'alice' }, RTCPeerConnection: Peer }),
        document: Object.assign(new EventTarget(), {
            body, createElement: element, querySelector: find, querySelectorAll: () => [],
            currentScript: { dataset: { ringSeconds } }
        }),
        navigator: { mediaDevices: { getUserMedia(opts) {
            constraints.push(opts);
            return capture ? capture(stream) : stream;
        } } },
        async fetch(url, opts) {
            requests.push(url);
            if (url === '/web/call/ice') return Response.json({ iceServers: [], iceTransportPolicy: 'all' });
            if (url === '/web/call/initiate/bob') return Response.json({ ok: true, call_id: '1' });
            if (url === '/web/signaling/send' && deliver) return deliver(JSON.parse(opts.body));
            return Response.json({ ok: true, delivered: true });
        },
        setTimeout() {}, clearTimeout() {}, setInterval() {}, clearInterval() {},
        EventSource: class extends EventTarget { constructor() { super(); events = this; } },
        RTCPeerConnection: Peer, Event, AbortSignal, ...extra
    });
    function signal(data) {
        events.dispatchEvent(Object.assign(new Event('signal'), { data: JSON.stringify(data) }));
    }
    return { body, find, signal, mic, constraints, requests, get peer() { return peer; } };
}

test('SSE retries jitter, back off to 20 seconds and reset after an open event', async () => {
    const timers = [];
    let stream;
    const math = Object.create(Math);
    loadCall({
        EventSource: class extends EventTarget {
            constructor() { super(); stream = this; }
            close() { this.closed = true; }
        },
        Math: math,
        setTimeout: (callback, delay) => timers.push({ callback, delay })
    });

    function disconnect(random) {
        math.random = () => random;
        const previous = stream;
        previous.onerror();
        previous.onerror();
        assert.ok(previous.closed);
        assert.equal(timers.length, 1);
        const { callback, delay } = timers.shift();
        callback();
        assert.notEqual(previous, stream);
        return delay;
    }

    assert.equal(disconnect(0), 1000);
    assert.equal(disconnect(0.5), 3000);
    assert.equal(disconnect(0.5), 6000);
    assert.equal(disconnect(0.5), 12000);
    assert.equal(disconnect(0.99999), 19999);
    assert.equal(disconnect(0), 10000);
    await stream.onopen();
    assert.equal(disconnect(0.5), 1500);
});

test('early ICE candidates wait for the offer and each preceding delivery', async () => {
    const frames = [];
    const pending = [];
    const { body } = loadCall({
        RTCPeerConnection: class extends EventTarget {
            addTrack() {}
            createOffer() { return { type: 'offer' }; }
            setLocalDescription() {
                for (const candidate of ['first', 'second']) {
                    this.dispatchEvent(Object.assign(new Event('icecandidate'), { candidate }));
                }
            }
        },
        deliver(frame) {
            frames.push(frame.candidate ?? frame.type);
            return new Promise(resolve => pending.push(() => resolve(Response.json({ ok: true, delivered: true }))));
        }
    });
    body.click();
    for (const expected of ['incoming-offer', 'first', 'second']) {
        await settle();
        assert.deepEqual(frames, [expected]);
        frames.shift();
        pending.shift()();
    }
});

test('a remote privacy preference forces TURN before creating either peer connection', async () => {
    for (const incoming of [false, true]) {
        const user = loadCall({async fetch(url) {
            if (url === '/web/call/ice') return Response.json({iceServers: [
                {urls: ['stun:stun.example.test']}, {urls: ['turn:relay.example.test'], username: 'ephemeral'}
            ], iceTransportPolicy: 'all'});
            return Response.json({ok: true, call_id: '1', relayOnly: true, delivered: true});
        }});
        if (incoming) {
            user.signal(offer);
            user.find('#acceptBtn').click();
        } else user.body.click();
        await settle();
        assert.equal(user.peer.config.iceTransportPolicy, 'relay');
        assert.equal(user.peer.config.iceServers.length, 1);
        assert.equal(user.peer.config.iceServers[0].username, 'ephemeral');
        assert.equal(user.peer.config.iceServers[0].urls[0], 'turn:relay.example.test');
    }
});

test('TURN-only never silently opens a direct connection when the relay is missing', async () => {
    const user = loadCall({async fetch(url) {
        if (url === '/web/call/ice') return Response.json({iceServers: [{urls: ['stun:stun.example.test']}]});
        return Response.json({ok: true, call_id: '1', relayOnly: true});
    }});
    user.body.click();
    await settle();
    assert.equal(user.peer, undefined);
    assert.ok(user.mic.stopped);
});

test('a voice call sends only the mic, toggles mute and ignores unrelated hangups', async () => {
    const user = loadCall();
    const { find, signal, mic, constraints } = user;
    user.body.click();
    await settle();
    assert.equal(constraints.length, 1);
    assert.equal(constraints[0].video, false);
    assert.ok(constraints[0].audio);
    assert.equal(user.peer.track, mic);
    assert.ok(!user.requests.includes('/web/call/1/heartbeat'));
    signal({ type: 'answer', callId: '1', from: 'bob', sdp: { type: 'answer', sdp: 'm=audio 9 RTP/SAVPF 111' } });
    await settle();
    assert.ok(user.requests.includes('/web/call/1/heartbeat'));
    user.peer.connectionState = 'connected';
    user.peer.dispatchEvent(new Event('connectionstatechange'));
    const mute = find('#muteBtn');
    assert.equal(mute.hidden, false);
    mute.click();
    assert.equal(mic.enabled, false);
    assert.equal(mute['aria-pressed'], 'true');
    mute.click();
    assert.equal(mic.enabled, true);
    signal({ type: 'hangup', from: 'bob', callId: 'old' });
    signal({ type: 'hangup', from: 'carol', callId: '1' });
    assert.equal(mic.stopped, false);
    signal({ type: 'hangup', from: 'bob', callId: '1' });
    assert.ok(mic.stopped && user.peer.closed);
    assert.equal(find('.call-overlay').dataset.state, undefined);
});

test('rejecting an offer and declining a second caller while busy never open the mic', async () => {
    const { signal, find, requests, constraints } = loadCall();
    signal(offer);
    signal({ ...offer, from: 'carol', callId: '2' });
    assert.equal(find('.call-overlay').dataset.state, 'incoming');
    assert.equal(find('.call-overlay').dataset.mode, 'audio');
    find('#rejectBtn').click();
    await settle();
    assert.deepEqual(requests, ['/web/call/2/answer?accept=false', '/web/call/1/answer?accept=false']);
    assert.deepEqual(constraints, []);
});

test('an unanswered offer uses the server ringing deadline and leaves the microphone closed', async () => {
    const timers = [];
    const user = loadCall({ ringSeconds: '95', setTimeout: (callback, delay) => timers.push({ callback, delay }) });
    user.signal(offer);
    assert.equal(timers[0].delay, 95000);
    timers[0].callback();
    await settle();
    assert.equal(user.find('.call-overlay').open, false);
    assert.deepEqual(user.requests, ['/web/call/1/end?pendingOnly=true']);
    assert.deepEqual(user.constraints, []);
});

test('dismissing the incoming dialog declines without accessing the microphone', async () => {
    const { signal, find, requests, constraints } = loadCall();
    signal(offer);
    const overlay = find('.call-overlay');
    assert.equal(overlay.open, true);
    overlay.dispatchEvent(new Event('cancel'));
    await settle();
    assert.equal(overlay.open, false);
    assert.deepEqual(requests, ['/web/call/1/answer?accept=false']);
    assert.deepEqual(constraints, []);
});

test('late microphone permission after cancellation stops capture and never dials', async () => {
    let grant;
    const user = loadCall({ capture: stream => new Promise(resolve => { grant = () => resolve(stream); }) });
    user.body.click();
    user.find('#hangupBtn').click();
    grant();
    await settle();
    assert.ok(user.mic.stopped);
    assert.deepEqual(user.requests, []);
});

test('recording a voice note blocks dialing and rejects incoming calls', async () => {
    const user = loadCall();
    user.find('#voiceBtn').classList.contains = name => name === 'recording';
    user.body.click();
    user.signal(offer);
    await settle();
    assert.deepEqual(user.constraints, []);
    assert.deepEqual(user.requests, ['/web/call/1/answer?accept=false']);
});

test('blocked autoplay offers a retry on the remote audio and hangup detaches it', async () => {
    const user = loadCall();
    user.body.click();
    await settle();
    const output = user.find('#remoteAudio');
    const resume = user.find('#resumeAudioBtn');
    const stream = {};
    output.play = async () => { throw new Error('Autoplay blocked'); };
    user.peer.dispatchEvent(Object.assign(new Event('track'), { track: { kind: 'audio' }, streams: [stream] }));
    await settle();
    assert.equal(output.srcObject, stream);
    assert.equal(resume.hidden, false);
    output.play = async () => {};
    resume.click();
    await settle();
    assert.equal(resume.hidden, true);
    user.find('#hangupBtn').click();
    assert.equal(output.srcObject, null);
    assert.equal(user.requests.at(-1), '/web/call/1/end');
});

test('denied permission after accepting an offer ends the call and reports the error', async () => {
    const user = loadCall({ capture: async () => { throw new Error('Permission denied'); } });
    user.signal(offer);
    user.find('#acceptBtn').click();
    await settle();
    assert.equal(user.constraints[0].video, false);
    assert.deepEqual(user.requests, ['/web/call/1/end?pendingOnly=true']);
    assert.equal(user.find('.call-notice').hidden, false);
    assert.equal(user.find('.call-overlay').dataset.state, undefined);
});

test('a late answer in another tab cannot tear down the winner', async () => {
    const calls = [];
    const user = loadCall({ async fetch(url) {
        calls.push(url);
        if (url === '/web/call/ice') return Response.json({ iceServers: [] });
        return Response.json({ ok: false });
    } });
    user.signal(offer);
    user.find('#acceptBtn').click();
    await settle();
    assert.deepEqual(calls, ['/web/call/ice', '/web/call/1/answer?accept=true']);
    assert.equal(user.find('.call-overlay').open, false);
    assert.ok(user.mic.stopped);
});

test('a dormant presentation slot never requests the camera on a voice call', async () => {
    const user = loadCall();
    user.signal({ ...offer, mode: 'audio', sdp: { type: 'offer', sdp: 'm=audio 9 RTP/SAVPF 111\r\nm=video 9 RTP/SAVPF 96' } });
    user.find('#acceptBtn').click();
    await settle();
    assert.equal(user.find('.call-overlay').dataset.mode, 'audio');
    assert.equal(user.constraints[0].video, false);
});

test('after an offline offer the caller reannounces for a browser woken by push, until answer', async () => {
    const frames = [];
    const timers = [];
    const user = loadCall({
        setTimeout: (callback, delay) => timers.push({ callback, delay }),
        deliver(frame) {
            frames.push(frame.type);
            return Response.json({ ok: true, delivered: false, event: { type: 'peer-unreachable' } });
        }
    });
    user.body.click();
    await settle();
    assert.equal(user.find('.call-overlay').dataset.state, 'outgoing');
    timers.find(t => t.delay === 3500).callback();
    await settle();
    assert.deepEqual(frames, ['incoming-offer', 'incoming-offer']);
    user.signal({ type: 'answer', callId: '1', from: 'bob', sdp: { type: 'answer', sdp: '' } });
    await settle();
    timers.find(t => t.delay === 4500).callback();
    await settle();
    assert.equal(frames.length, 2);
});

test('phone controls only answer the matching unlocked offer and preserve mute and end', async () => {
    const window = Object.assign(new EventTarget(), {
        APHRODITE:{meId:'alice'}, DevicePrivacy:{locked:true}, RTCPeerConnection:true
    });
    const user = loadCall({window});
    const control = window.APHRODITE_SIGNALING.nativeCall;
    assert.equal(control('answer','1','audio'), 'waiting');
    user.signal(offer);
    assert.equal(control('answer','1','audio'), 'web');
    window.DevicePrivacy.locked = false;
    assert.equal(control('answer','2','audio'), 'waiting');
    assert.equal(control('answer','1','video'), 'manual');
    assert.equal(user.constraints.length, 0);
    assert.equal(control('answer','1','audio'), 'preparing');
    await settle();
    assert.equal(user.constraints.length, 1);
    assert.ok(user.requests.includes('/web/call/1/answer?accept=true'));
    assert.equal(control('mute','1'), 'done');
    assert.equal(control('mute','1'), 'done');
    assert.equal(user.mic.enabled, false);
    assert.equal(control('unmute','1'), 'done');
    assert.equal(user.mic.enabled, true);
    assert.equal(control('end','1'), 'done');
    assert.equal(user.mic.stopped, true);
});

test('a cold-start ring cannot cover the unlock dialog and only a live call reappears', () => {
    for (const cancelled of [false, true]) {
        const window = Object.assign(new EventTarget(), {
            APHRODITE:{meId:'alice'}, DevicePrivacy:{locked:true}, RTCPeerConnection:true
        });
        const user = loadCall({window});
        const dialog = user.find('.call-overlay');
        user.signal(offer);
        assert.ok(!dialog.open);
        user.find('#acceptBtn').click();
        assert.equal(user.constraints.length, 0);
        if (cancelled) user.signal({type:'hangup', callId:'1', from:'bob'});
        window.DevicePrivacy.locked = false;
        user.find('#screenGuard').dispatchEvent(new Event('close'));
        assert.equal(!!dialog.open, !cancelled);
        assert.equal(user.constraints.length, 0);
    }
});
