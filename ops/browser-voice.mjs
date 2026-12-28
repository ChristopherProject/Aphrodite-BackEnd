// Disposable two-node stack. Replace only microphone input, keeping the real
// browser peer connection, app signaling, audio codec and remote playback.
import assert from 'node:assert/strict';
import { setTimeout as delay } from 'node:timers/promises';
import { chromium } from 'playwright';
import { makePair } from './test-pair.mjs';

const overlay = '.call-overlay.open[data-mode="audio"]';
const expectRelay = process.env.APHRODITE_TEST_EXPECT_RELAY === 'true';
const mobile = { width: 390, height: 844 };
const draft = 'Unsent draft for the mobile caller';

async function fitsMobile(page, selector) {
    const item = page.locator(selector);
    await item.waitFor();
    const box = await item.boundingBox();
    assert.ok(box && box.x >= -1 && box.x + box.width <= mobile.width + 1,
        selector + ' must fit the mobile viewport');
}

async function dialFromChat(page, peerId) {
    await page.setViewportSize(mobile);
    const search = page.locator('#contactSearch');
    const contact = page.locator('#chatList .contact[data-user-id="' + peerId + '"] .contact-name');
    const input = page.locator('#messageInput');
    await contact.waitFor();
    await fitsMobile(page, '#chatList');
    await search.fill('definitely-no-such-contact');
    await contact.waitFor({ state: 'hidden' });
    await search.clear();
    await contact.click();
    await input.fill(draft);
    await page.locator('#backToList').click();
    await contact.waitFor();
    await contact.click();
    await fitsMobile(page, '#chatPane');
    assert.equal(await input.inputValue(), draft, 'Reopening a chat must preserve its draft');
    const dial = '#chatHeader button[data-call-user="' + peerId + '"][data-call-mode="audio"]';
    await fitsMobile(page, dial);
    await page.locator(dial).click();
}

async function prepare(page, frequency) {
    await page.evaluate(hz => {
        const test = window.voiceTest = { hz, captures: [], tracks: [] };
        window.RTCPeerConnection = class extends window.RTCPeerConnection {
            constructor(config) {
                super(config);
                test.peer = this;
            }
        };
        navigator.mediaDevices.getUserMedia = async constraints => {
            test.captures.push({ audio: !!constraints.audio, video: !!constraints.video });
            if (!constraints.audio || constraints.video) throw new Error('Voice call requested unexpected devices');
            const context = test.context ??= new AudioContext();
            await context.resume();
            const source = context.createOscillator();
            source.frequency.value = hz;
            const gain = context.createGain();
            gain.gain.value = 0.2;
            const microphone = context.createMediaStreamDestination();
            source.connect(gain).connect(microphone);
            source.start();
            test.tracks.push(...microphone.stream.getTracks());
            return microphone.stream;
        };
    }, frequency);
}

async function sample(page, expectedHz) {
    return page.evaluate(async hz => {
        const { peer, context } = window.voiceTest;
        const audio = document.querySelector('#remoteAudio');
        const stream = audio?.srcObject;
        if (peer?.connectionState !== 'connected' || !stream || !context) return null;
        if (window.voiceTest.stream !== stream) {
            const analyser = context.createAnalyser();
            analyser.fftSize = 2048;
            analyser.smoothingTimeConstant = 0;
            const sink = context.createGain();
            sink.gain.value = 0;
            context.createMediaStreamSource(stream).connect(analyser).connect(sink).connect(context.destination);
            Object.assign(window.voiceTest, { stream, analyser });
        }
        const analyser = window.voiceTest.analyser;
        const bins = new Float32Array(analyser.frequencyBinCount);
        analyser.getFloatFrequencyData(bins);
        const level = frequency => {
            const center = Math.round(frequency * analyser.fftSize / context.sampleRate);
            return Math.round(Math.max(-120, ...bins.slice(center - 2, center + 3)));
        };
        const stats = await peer.getStats();
        const transport = [...stats.values()].find(s => s.type === 'transport');
        const pair = stats.get(transport?.selectedCandidatePairId);
        return {
            playing: context.state === 'running' && !audio.paused && !audio.muted && audio.volume > 0,
            audioOnly: stream.getAudioTracks().length === 1 && !stream.getVideoTracks().length
                && peer.getSenders().every(sender => sender.track?.kind !== 'video'),
            relay: stats.get(pair?.localCandidateId)?.candidateType === 'relay',
            receivedHz: hz, remoteDb: level(hz), localDb: level(window.voiceTest.hz),
            peakDb: Math.round(Math.max(-120, ...bins))
        };
    }, expectedHz);
}

async function listen(page, frequency, silent = false) {
    const deadline = performance.now() + 15000;
    let last;
    let consecutive = 0;
    do {
        const resume = page.locator('#resumeAudioBtn');
        if (await resume.isVisible()) await resume.click();
        last = await sample(page, frequency);
        // Check the peer's distinct frequency, ruling out local loopback.
        // During mute the entire spectrum must fall quiet on the receiving side.
        const matches = last?.playing && last.audioOnly && (!expectRelay || last.relay)
            && (silent ? last.peakDb < -60 : last.remoteDb > -45 && last.remoteDb > last.localDb + 15);
        consecutive = matches ? consecutive + 1 : 0;
        if (consecutive >= 3) return last;
        await delay(100);
    } while (performance.now() < deadline);
    assert.fail('Expected ' + (silent ? 'silence' : 'remote audio') + ' at receiver ' + JSON.stringify(last));
}

async function released(page) {
    await page.waitForFunction(() => {
        const { peer, tracks } = window.voiceTest;
        return peer?.connectionState === 'closed' && tracks.length > 0
            && tracks.every(t => t.readyState === 'ended')
            && !document.querySelector('.call-overlay.open')
            && !document.querySelector('#remoteAudio').srcObject;
    });
    const captures = await page.evaluate(async () => {
        await window.voiceTest.context.close();
        return window.voiceTest.captures;
    });
    assert.ok(captures.length && captures.every(c => c.audio && !c.video), 'Only microphone capture is allowed');
}

const browser = await chromium.launch();
try {
    const { alice, bob } = await makePair(browser);
    assert.notEqual(alice.page.context(), bob.page.context());
    assert.notEqual(alice.origin, bob.origin);
    const a = alice.page;
    const b = bob.page;
    const callerHz = 613;
    const calleeHz = 1039;
    await Promise.all([prepare(a, callerHz), prepare(b, calleeHz)]);
    await dialFromChat(a, bob.id);
    const answer = b.locator(overlay + '[data-state="incoming"] #acceptBtn');
    await answer.waitFor();
    assert.equal(await b.evaluate(() => window.voiceTest.captures.length), 0, 'No capture before acceptance');
    await answer.click();
    await Promise.all([a, b].map(p => p.locator(overlay + '[data-state="in-call"]').waitFor()));
    await fitsMobile(a, overlay + ' .call-card');
    await fitsMobile(a, '#muteBtn');
    await fitsMobile(a, '#hangupBtn');
    const [caller, callee] = await Promise.all([listen(a, calleeHz), listen(b, callerHz)]);
    await a.locator('#muteBtn').click();
    const [muted] = await Promise.all([listen(b, callerHz, true), listen(a, calleeHz)]);
    await a.locator('#muteBtn').click();
    const resumed = await listen(b, callerHz);
    await b.locator('#hangupBtn').click();
    await Promise.all([released(a), released(b)]);
    assert.equal(await a.locator('#messageInput').inputValue(), draft, 'Hanging up must preserve the draft');
    console.log('VOICE_OK', JSON.stringify({
        mobile, caller, callee, mutedPeakDb: muted.peakDb, resumedDb: resumed.remoteDb, released: true
    }));
} finally {
    await browser.close();
}
