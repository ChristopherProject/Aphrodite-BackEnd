// Disposable, two-node Compose test. The browser handles capture, ICE and RTP.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

async function prepare(page) {
    page.setDefaultTimeout(20_000);
    // Neither STUN nor TURN is needed on a single runner. Keep a reference to
    // the browser's real peer connection for getStats() and teardown checks.
    await page.evaluate(() => {
        window.RTCPeerConnection = class extends window.RTCPeerConnection {
            constructor(config) {
                super({ ...config, iceServers: [] });
                window.testPeer = this;
            }
        };
    });
}

async function receivedMedia(page) {
    await page.locator('.call-overlay.open[data-state="in-call"]').waitFor();
    const handle = await page.waitForFunction(async () => {
        const peer = window.testPeer;
        const video = document.querySelector('#remoteVideo');
        if (peer?.connectionState !== 'connected' || !video.videoWidth || video.paused) return false;
        const tracks = video.srcObject?.getTracks() ?? [];
        if (!['audio', 'video'].every(kind => tracks.some(t =>
            t.kind === kind && t.readyState === 'live' && !t.muted))) return false;
        const stats = [...(await peer.getStats()).values()].filter(s => s.type === 'inbound-rtp');
        const audio = stats.find(s => s.kind === 'audio');
        const camera = stats.find(s => s.kind === 'video');
        if (!(audio?.packetsReceived > 5 && camera?.framesDecoded > 2)) return false;
        return { audioPackets: audio.packetsReceived, videoFrames: camera.framesDecoded };
    }, null, { polling: 150 });
    return handle.jsonValue();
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
    await alice.page.locator(`#chatList button[data-call-user="${bob.id}"]`).click();
    await bob.page.locator('.call-overlay[data-state="incoming"] #acceptBtn').click();
    const [caller, receiver] = await Promise.all(pages.map(receivedMedia));
    await alice.page.locator('#hangupBtn').click();
    await Promise.all(pages.map(closed));
    console.log('WEBRTC_OK', JSON.stringify({ caller, receiver, closed: true }));
} finally {
    await browser.close();
}
