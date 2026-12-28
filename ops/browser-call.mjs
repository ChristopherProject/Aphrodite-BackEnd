// Disposable, two-node Compose test. The browser handles capture, ICE and RTP.
import assert from 'node:assert/strict';
import { setTimeout as delay } from 'node:timers/promises';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

async function prepare(page) {
    page.setDefaultTimeout(20_000);
    // Keep the browser's real peer connection for getStats() and teardown checks.
    await page.evaluate(() => {
        window.RTCPeerConnection = class extends window.RTCPeerConnection {
            constructor(config) {
                super(config);
                window.testPeer = this;
            }
        };
    });
}

async function receivedMedia(page) {
    await page.locator('.call-overlay.open[data-state="in-call"]').waitFor();
    // Await each asynchronous getStats call explicitly. An unresolved Promise
    // must never satisfy the condition on its own.
    const end = performance.now() + 20000;
    let last;
    do {
        last = await page.evaluate(async () => {
            const peer = window.testPeer;
            const video = document.querySelector('#remoteVideo');
            const tracks = video.srcObject?.getTracks() ?? [];
            const stats = peer ? [...(await peer.getStats()).values()].filter(s => s.type === 'inbound-rtp') : [];
            const audio = stats.find(s => s.kind === 'audio');
            const camera = stats.find(s => s.kind === 'video');
            return {
                state: peer?.connectionState,
                playing: video.videoWidth > 0 && !video.paused,
                live: ['audio', 'video'].every(kind => tracks.some(t =>
                    t.kind === kind && t.readyState === 'live' && !t.muted)),
                audioPackets: audio?.packetsReceived ?? 0,
                videoFrames: camera?.framesDecoded ?? 0
            };
        });
        if (last.state === 'connected' && last.playing && last.live
                && last.audioPackets > 5 && last.videoFrames > 2) return last;
        await delay(150);
    } while (performance.now() < end);
    assert.fail('Timed out waiting for bidirectional media ' + JSON.stringify(last));
}

async function closed(page) {
    await page.waitForFunction(() => window.testPeer?.connectionState === 'closed'
        && !document.querySelector('.call-overlay.open')
        && !document.querySelector('#remoteVideo').srcObject
        && !document.querySelector('#localVideo').srcObject);
}

const browser = await chromium.launch({
    args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream']
});
try {
    const { alice, bob } = await makePair(browser);
    assert.notEqual(alice.page.context(), bob.page.context());
    assert.notEqual(new URL(alice.page.url()).origin, new URL(bob.page.url()).origin);
    const pages = [alice.page, bob.page];
    await Promise.all(pages.map(prepare));
    await alice.page.locator(`#chatList .contact[data-user-id="${bob.id}"]`).hover();
    await alice.page.locator(`#chatList button[data-call-user="${bob.id}"][data-call-mode="video"]`).click();
    await bob.page.locator('.call-overlay[data-state="incoming"] #acceptBtn').click();
    const [caller, receiver] = await Promise.all(pages.map(receivedMedia));
    for (const media of [caller, receiver]) {
        assert.ok(media?.audioPackets > 5 && media?.videoFrames > 2 && media.live && media.playing,
            'Audio packets and decoded video frames required on both sides');
    }
    await alice.page.locator('#hangupBtn').click();
    await Promise.all(pages.map(closed));
    console.log('WEBRTC_OK', JSON.stringify({ caller, receiver, closed: true }));
} finally {
    await browser.close();
}
