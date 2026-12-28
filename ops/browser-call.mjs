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
        // Provide a deterministic local presentation instead of selecting
        // an actual desktop in CI. The sender and receiver remain real.
        navigator.mediaDevices.getDisplayMedia = async () => {
            const canvas = document.createElement('canvas');
            canvas.width = 320;
            canvas.height = 180;
            const context = canvas.getContext('2d');
            const stream = canvas.captureStream(12);
            window.presentation = stream.getVideoTracks()[0];
            const paint = setInterval(() => {
                if (window.presentation.readyState === 'ended') return clearInterval(paint);
                context.fillStyle = '#172ac8';
                context.fillRect(0, 0, canvas.width, canvas.height);
                context.fillStyle = 'white';
                context.fillText(String(performance.now()), 12, 24);
            }, 80);
            return stream;
        };
    });
}

async function presentation(sender, receiver) {
    await sender.evaluate(() => {
        window.camera = window.testPeer.getSenders().find(s => s.track?.kind === 'video').track;
    });
    await sender.locator('#shareScreenBtn').click();
    await sender.waitForFunction(() => window.presentation && !window.camera.enabled
        && window.testPeer.getSenders().some(s => s.track === window.presentation));
    await receiver.waitForFunction(() => {
        const video = document.querySelector('#remoteVideo');
        if (!video.videoWidth) return false;
        const context = document.createElement('canvas').getContext('2d');
        context.drawImage(video, 0, 0, 1, 1);
        const [r, g, b] = context.getImageData(0, 0, 1, 1).data;
        return r < 65 && g < 95 && b > 155;
    });
    await sender.locator('#shareScreenBtn').click();
    await sender.waitForFunction(() => window.presentation.readyState === 'ended' && window.camera.enabled
        && window.testPeer.getSenders().some(s => s.track === window.camera));
    await sender.locator('#callDevicesBtn').click();
    await sender.locator('#callCamera').waitFor();
    await sender.locator('#callMic').waitFor();
    await sender.locator('#callDevicesBtn').click();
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
    // Calls must still arrive while viewing a non-chat page.
    await bob.page.goto(bob.origin + '/settings', { waitUntil: 'domcontentloaded' });
    await bob.page.waitForFunction(() => window.sseOpens > 0 && window.AphroditeRequestAuth?.hasChain());
    await Promise.all(pages.map(prepare));
    await alice.page.locator(`#chatList .contact[data-user-id="${bob.id}"]`).hover();
    await alice.page.locator(`#chatList button[data-call-user="${bob.id}"][data-call-mode="video"]`).click();
    await bob.page.locator('.call-overlay[data-state="incoming"] #acceptBtn').click();
    const [caller, receiver] = await Promise.all(pages.map(receivedMedia));
    for (const media of [caller, receiver]) {
        assert.ok(media?.audioPackets > 5 && media?.videoFrames > 2 && media.live && media.playing,
            'Audio packets and decoded video frames required on both sides');
    }
    await presentation(alice.page, bob.page);
    await alice.page.locator('#hangupBtn').click();
    await Promise.all(pages.map(closed));
    await bob.page.locator('#callHistoryBtn').click();
    await bob.page.locator('.call-history li strong').filter({ hasText: alice.username }).waitFor();
    assert.equal(await bob.page.locator('.call-history li.is-missed').count(), 0);

    // Leave the site entirely before the first offer. Reopen the link that
    // a system notification would target, without contacting a push provider.
    await bob.page.goto('about:blank');
    const firstOffer = alice.page.waitForResponse(r => r.url().endsWith('/web/signaling/send'));
    await alice.page.locator('#chatList .contact').hover();
    await alice.page.locator('#chatList [data-call-mode=audio]').click();
    assert.equal((await (await firstOffer).json()).ok, true);
    await bob.page.goto(bob.origin + '/chat#calls', { waitUntil: 'domcontentloaded' });
    await bob.page.locator('.call-overlay[data-state="incoming"] #acceptBtn').waitFor();
    assert.equal(await bob.page.locator('.call-history').isVisible(), false);
    await alice.page.locator('#hangupBtn').click();
    await bob.page.locator('.call-overlay.open').waitFor({ state: 'hidden' });
    await bob.page.locator('#callHistoryBtn').click();
    await bob.page.locator('.history-filters button').last().click();
    const missed = bob.page.locator('.call-history li.is-missed').filter({ hasText: alice.username });
    await missed.waitFor();
    assert.equal(await bob.page.locator('.call-history li').count(), 1);
    await missed.locator('button').first().click();
    await alice.page.locator('.call-overlay[data-state="incoming"] #rejectBtn').click();
    await Promise.all(pages.map(page => page.locator('.call-overlay.open').waitFor({ state: 'hidden' })));
    console.log('WEBRTC_OK', JSON.stringify({ caller, receiver, presentation: true, settings: true,
        history: true, closed: true, lateJoin: true, missed: true, redial: true }));
} finally {
    await browser.close();
}
