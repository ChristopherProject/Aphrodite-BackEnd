// Call-scoped media controls. A chooser may remain open across a hangup;
// never attach its result to a later call or drop an existing working track.
window.CallDevices = function (overlay, label, activeCall) {
    const media = navigator.mediaDevices;
    const tools = overlay.querySelector('.call-tools');
    const share = overlay.querySelector('#shareScreenBtn');
    const devices = overlay.querySelector('#callDevicesBtn');
    const panel = overlay.querySelector('#callDevices');
    const error = overlay.querySelector('.call-device-error');
    const preview = overlay.querySelector('#localVideo');
    const mic = overlay.querySelector('#callMic');
    const camera = overlay.querySelector('#callCamera');
    const speaker = overlay.querySelector('#callSpeaker');
    let revision = 0;

    function render(call) {
        const connected = call.state === 'in-call' || call.state === 'reconnecting';
        tools.hidden = !connected;
        if (!connected) return;
        share.hidden = !media?.getDisplayMedia || !call.senders.video?.replaceTrack;
        devices.hidden = !media?.enumerateDevices;
        share.setAttribute('aria-pressed', String(!!call.display));
        share.querySelector('span').textContent = label(call.display ? 'stopShare' : 'share');
        devices.querySelector('span').textContent = label('devices');
        share.disabled = mic.disabled = speaker.disabled = !!call.switching;
        camera.disabled = !!call.switching || !!call.display;
    }

    function showOptions(select, name, rows, current) {
        select.parentElement.hidden = rows.length === 0;
        select.parentElement.querySelector('span').textContent = label(name);
        select.replaceChildren(...rows.map((entry, index) => {
            const option = document.createElement('option');
            option.value = entry.deviceId;
            option.textContent = entry.label || label(name) + ' ' + (index + 1);
            option.selected = entry.deviceId === current;
            return option;
        }));
    }

    async function listDevices() {
        const call = activeCall();
        if (!call || panel.hidden) return;
        const id = ++revision;
        try {
            const rows = await media.enumerateDevices();
            if (call !== activeCall() || id !== revision) return;
            const inputs = kind => rows.filter(d => d.kind === kind && d.deviceId);
            const current = kind => call.senders[kind]?.track?.getSettings().deviceId;
            showOptions(mic, 'microphone', inputs('audioinput'), current('audio'));
            showOptions(camera, 'camera', call.mode === 'video' ? inputs('videoinput') : [], current('video'));
            const outputs = call.output.setSinkId ? inputs('audiooutput') : [];
            if (outputs.length && !outputs.some(d => d.deviceId === 'default')) {
                outputs.unshift({ deviceId: '', label: label('systemAudio') });
            }
            showOptions(speaker, 'speaker', outputs, call.output.sinkId || 'default');
            if (!outputs.length && !error.textContent) error.textContent = label('systemAudio');
        } catch (_) {
            if (call === activeCall()) error.textContent = label('deviceFailed');
        }
    }

    devices.addEventListener('click', () => {
        panel.hidden = !panel.hidden;
        devices.setAttribute('aria-expanded', String(!panel.hidden));
        error.textContent = '';
        listDevices();
    });
    media?.addEventListener?.('devicechange', listDevices);

    async function change(operation) {
        const call = activeCall();
        if (!call || call.switching || !call.stream) return;
        call.switching = true;
        error.textContent = '';
        render(call);
        try {
            await operation(call);
        } catch (_) {
            if (call === activeCall()) error.textContent = label('deviceFailed');
        } finally {
            call.switching = false;
            if (call === activeCall()) {
                render(call);
                listDevices();
                if (call.display?.readyState === 'ended') change(stopSharing);
            }
        }
    }

    speaker.addEventListener('change', () => change(call => call.output.setSinkId(speaker.value)));
    mic.addEventListener('change', () => change(call => switchInput(call, 'audio', mic.value)));
    camera.addEventListener('change', () => change(call => switchInput(call, 'video', camera.value)));

    async function switchInput(call, kind, id) {
        if (kind === 'video' && call.display) return;
        const sender = call.senders[kind];
        const old = sender.track;
        const request = deviceId => media.getUserMedia({
            audio: kind === 'audio' && { deviceId: { exact: deviceId }, echoCancellation: true, noiseSuppression: true },
            video: kind === 'video' && { deviceId: { exact: deviceId } }
        });
        let capture;
        try {
            capture = await request(id);
        } catch (reason) {
            // Some mobile cameras cannot be opened concurrently. Retry only
            // this case, falling back to the original lens on failure.
            if (kind !== 'video' || !old || reason.name !== 'NotReadableError' || activeCall() !== call) throw reason;
            const previous = old.getSettings().deviceId;
            old.stop();
            try { capture = await request(id); }
            catch (e) {
                if (!previous || activeCall() !== call) throw e;
                capture = await request(previous);
                if (activeCall() === call) error.textContent = label('deviceFailed');
            }
        }
        let installed = false;
        try {
            if (activeCall() !== call) return;
            const track = capture.getTracks().find(t => t.kind === kind);
            track.enabled = kind !== 'audio' || !call.muted;
            await sender.replaceTrack(track);
            if (activeCall() !== call) return;
            // A mute click during replaceTrack must win over the prior state.
            if (kind === 'audio') track.enabled = !call.muted;
            if (old) call.stream.removeTrack(old);
            call.stream.addTrack(track);
            installed = true;
            old?.stop();
            track.addEventListener('ended', () => {
                if (call === activeCall() && sender.track === track) error.textContent = label('deviceFailed');
            });
        } finally {
            if (!installed) capture.getTracks().forEach(t => t.stop());
        }
    }

    async function startSharing(call) {
        const display = await media.getDisplayMedia({ video: true, audio: false });
        const track = display.getVideoTracks()[0];
        try {
            if (activeCall() !== call || !track) return;
            await call.senders.video.replaceTrack(track);
            if (activeCall() !== call) return;
            call.display = track;
            call.stream.getVideoTracks().forEach(t => { t.enabled = false; });
            preview.srcObject = display;
            overlay.dataset.sharing = 'true';
            track.addEventListener('ended', () => {
                if (activeCall() === call && call.display === track) change(stopSharing);
            });
        } finally {
            if (!track || call.display !== track) display.getTracks().forEach(t => t.stop());
        }
    }

    async function stopSharing(call) {
        const cameraTrack = call.stream.getVideoTracks()[0] || null;
        // Stop capture immediately, even if the sender subsequently fails.
        call.display.stop();
        call.display = null;
        delete overlay.dataset.sharing;
        if (cameraTrack) cameraTrack.enabled = true;
        preview.srcObject = cameraTrack ? call.stream : null;
        await call.senders.video.replaceTrack(cameraTrack);
    }

    share.addEventListener('click', () => change(call => call.display ? stopSharing(call) : startSharing(call)));

    function close(call) {
        revision++;
        call.display?.stop();
        delete overlay.dataset.sharing;
        panel.hidden = tools.hidden = true;
        devices.setAttribute('aria-expanded', 'false');
        error.textContent = '';
        for (const select of [mic, camera, speaker]) {
            select.replaceChildren();
            select.parentElement.hidden = true;
        }
    }

    return { render, close };
};
