const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '../../main/resources/static/js/call.js'), 'utf8');

function loadCall(extra) {
    const body = Object.assign(new EventTarget(), { appendChild() {} });
    vm.runInNewContext(source, {
        window: Object.assign(new EventTarget(), { APHRODITE: { meId: 'alice' } }),
        document: Object.assign(new EventTarget(), {
            body,
            createElement: () => ({
                querySelector: () => new EventTarget(), classList: { add() {}, remove() {} }, dataset: {}
            })
        }),
        EventSource: EventTarget, Event, ...extra
    });
    return body;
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
    const body = loadCall({
        navigator: { mediaDevices: { getUserMedia: async () => ({ getTracks: () => [] }) } },
        RTCPeerConnection: class extends EventTarget {
            createOffer() { return { type: 'offer' }; }
            setLocalDescription() {
                for (const candidate of ['first', 'second']) {
                    this.dispatchEvent(Object.assign(new Event('icecandidate'), { candidate }));
                }
            }
        },
        fetch: async (url, options) => {
            if (url === '/web/call/initiate/bob') return Response.json({ ok: true, call_id: '1' });
            const frame = JSON.parse(options.body);
            frames.push(frame.candidate ?? frame.type);
            return new Promise(resolve => pending.push(() => resolve(Response.json({ ok: true, delivered: true }))));
        }
    });
    body.closest = () => ({ dataset: { callUser: 'bob' } });
    body.dispatchEvent(new Event('click'));
    for (const expected of ['incoming-offer', 'first', 'second']) {
        await new Promise(resolve => setImmediate(resolve));
        assert.deepEqual(frames, [expected]);
        frames.shift();
        pending.shift()();
    }
});
