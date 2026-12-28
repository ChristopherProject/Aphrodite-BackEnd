// call.js — WebRTC peer-to-peer audio/video + SSE/HTTP signaling (no WebSocket).
(function () {
    if (!window.APHRODITE || !window.APHRODITE.meId) return;

    const RING_SECONDS = Number(document.currentScript?.dataset.ringSeconds) || 60;
    const INITIAL_RETRY_MS = 2000;
    const MAX_RETRY_MS = 20000;

    let eventSource = null;
    let retryWindow = INITIAL_RETRY_MS;
    let active = null;
    let noticeTimer;
    const fallback = {
        "audio": "Chiamata vocale",
        "video": "Videochiamata",
        "preparing": "Preparazione…",
        "outgoing": "Sto chiamando…",
        "incoming": "Chiamata in arrivo",
        "connecting": "Connessione…",
        "reconnecting": "Riconnessione…",
        "in-call": "In chiamata",
        "accept": "Rispondi",
        "reject": "Rifiuta",
        "end": "Riaggancia",
        "mute": "Disattiva microfono",
        "unmute": "Riattiva microfono",
        "play": "Attiva ascolto",
        "timeout": "Tempo di attesa scaduto.",
        "recording": "Termina prima la registrazione del messaggio vocale.",
        "unavailable": "Contatto occupato o non raggiungibile.",
        "unsupported": "Apri la chat tramite HTTPS con un browser compatibile con WebRTC.",
        "micDenied": "Microfono non disponibile. Controlla i permessi del browser.",
        "devicesDenied": "Microfono o fotocamera non disponibili. Verifica i permessi o prova una chiamata vocale.",
        "failed": "Connessione interrotta. Riprova a chiamare."
    };
    const notice = document.createElement('div');
    notice.className = 'call-notice';
    notice.hidden = true;
    notice.setAttribute('role', 'alert');
    document.body.appendChild(notice);

    const overlay = buildOverlay();
    document.body.appendChild(overlay);
    const portrait = overlay.querySelector('.call-portrait img');
    portrait.addEventListener('error', () => { portrait.hidden = true; });
    const localVideo = overlay.querySelector('#localVideo');
    const remoteVideo = overlay.querySelector('#remoteVideo');
    const remoteAudio = overlay.querySelector('#remoteAudio');
    const muteBtn = overlay.querySelector('#muteBtn');
    const resumeBtn = overlay.querySelector('#resumeAudioBtn');
    const acceptBtn = overlay.querySelector('#acceptBtn');
    const rejectBtn = overlay.querySelector('#rejectBtn');
    const hangupBtn = overlay.querySelector('#hangupBtn');

    connectSignaling();
    wireContactButtons();

    acceptBtn.addEventListener('click', acceptIncomingCall);
    rejectBtn.addEventListener('click', rejectIncomingCall);
    hangupBtn.addEventListener('click', hangup);
    muteBtn.addEventListener('click', toggleMute);
    resumeBtn.addEventListener('click', () => { if (active) playRemote(active); });
    overlay.addEventListener('cancel', e => {
        e.preventDefault();
        if (active?.state === 'incoming') rejectIncomingCall();
        else hangup();
    });
    window.addEventListener('pagehide', hangup);
    document.addEventListener('i18n-ready', () => { if (active) renderLabels(active); });

    // ---- Signaling (SSE in, signed HTTP POST out) ----

    function connectSignaling() {
        const source = new EventSource('/web/events');
        eventSource = source;
        source.addEventListener('signal', e => {
            try { handleSignalingMessage(JSON.parse(e.data)).catch(() => console.warn('Signal handling failed')); } catch (err) { console.warn('bad signal', err); }
        });
        source.onopen = async () => {
            if (source !== eventSource) return;
            retryWindow = INITIAL_RETRY_MS;
            console.log('signaling: SSE connected');
            document.dispatchEvent(new Event('aphrodite-connected'));
            try {
                if (window.AphroditeRequestAuth && !AphroditeRequestAuth.hasChain()) {
                    await AphroditeRequestAuth.ensureChain();
                }
            } catch (err) {
                console.warn('signaling: chain bootstrap failed', err);
            }
        };
        source.onerror = () => {
            if (source !== eventSource) return;
            source.close();
            eventSource = null;
            // Spread reconnects after a node drains, even when every tab failed together.
            const delay = Math.floor(retryWindow * (1 + Math.random()) / 2);
            retryWindow = Math.min(MAX_RETRY_MS, retryWindow * 2);
            setTimeout(connectSignaling, delay);
            document.dispatchEvent(new Event('aphrodite-disconnected'));
        };
    }

    async function handleSignalingMessage(msg) {
        if (msg.type === 'connected') return;
        switch (msg.type) {
            case 'signal-error':
            case 'ws-error':
                console.warn('signaling auth error:', msg.reason);
                if (window.AphroditeRequestAuth) {
                    try { await AphroditeRequestAuth.rotateChainViaWebRefresh(); } catch (_) {}
                }
                break;
            case 'incoming-offer':
                await onIncomingOffer(msg);
                break;
            case 'answer':
                await onAnswer(msg);
                break;
            case 'ice-candidate':
                await onIceCandidate(msg);
                break;
            case 'hangup':
                if (matches(active, msg)) cleanup(active);
                break;
            case 'peer-unreachable':
                if (msg.secret) {
                    document.dispatchEvent(new CustomEvent('aphrodite-secret-unreachable', { detail: msg }));
                }
                break;
            case 'message-changed':
                document.dispatchEvent(new CustomEvent('aphrodite-message-changed', { detail: msg }));
                break;
            case 'new-message':
                document.dispatchEvent(new CustomEvent('aphrodite-new-message', { detail: msg }));
                break;
            case 'secret-message':
                document.dispatchEvent(new CustomEvent('aphrodite-secret-message', { detail: msg }));
                break;
        }
    }

    async function send(payload) {
        try {
            let frame = payload;
            if (window.AphroditeRequestAuth) {
                if (!AphroditeRequestAuth.hasChain()) await AphroditeRequestAuth.ensureChain();
                frame = await AphroditeRequestAuth.signSignalingEnvelope(payload);
            }
            const res = await fetch('/web/signaling/send', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(frame), signal: AbortSignal.timeout(12000)
            });
            const json = await res.json();
            if (!json.ok) {
                console.warn('signaling send rejected:', json.error);
                if (window.AphroditeRequestAuth) {
                    try { await AphroditeRequestAuth.rotateChainViaWebRefresh(); } catch (_) {}
                }
                return false;
            }
            if (!json.delivered && json.event) {
                await handleSignalingMessage(json.event);
                return false;
            }
            return !!json.delivered;
        } catch (e) {
            console.warn('signaling send failed', e);
            return false;
        }
    }

    window.APHRODITE_SIGNALING = { send };

    // Each callback closes over one call. Late permissions, ICE and replies
    // must not reopen an ended call or attach to a new one.
    function begin(peerId, mode, id = null, offer = null) {
        const call = { peerId, mode, id, offer, candidates: [], muted: false, state: '' };
        active = call;
        call.output = mode === 'audio' ? remoteAudio : remoteVideo;
        call.previousFocus = document.activeElement;
        document.dispatchEvent(new Event('aphrodite-call-start'));
        // Avoid accepting an incoming call with a keystroke meant for the chat.
        overlay.showModal();
        show(call, offer ? 'incoming' : 'preparing');
        armDeadline(call, offer ? RING_SECONDS * 1000 : 60000);
        return call;
    }

    function armDeadline(call, ms) {
        clearTimeout(call.deadline);
        call.deadline = setTimeout(() => fail(call, 'timeout'), ms);
    }

    async function post(url, keepalive = false) {
        const response = await fetch(url, { method: 'POST', keepalive, signal: AbortSignal.timeout(12000) });
        if (!response.ok) throw new Error('call HTTP ' + response.status);
        return response.json();
    }

    async function acquire(call) {
        if (!navigator.mediaDevices?.getUserMedia || !window.RTCPeerConnection) {
            fail(call, 'unsupported');
            return false;
        }
        let stream;
        try {
            stream = await navigator.mediaDevices.getUserMedia({
                audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
                video: call.mode === 'video'
            });
        } catch (_) {
            fail(call, call.mode === 'audio' ? 'micDenied' : 'devicesDenied');
            return false;
        }
        if (active !== call) {
            stream.getTracks().forEach(track => track.stop());
            return false;
        }
        call.stream = stream;
        if (!stream.getAudioTracks().length) {
            fail(call, 'micDenied');
            return false;
        }
        for (const track of stream.getAudioTracks()) {
            track.addEventListener('ended', () => fail(call, 'micDenied'));
        }
        if (call.mode === 'video') localVideo.srcObject = stream;
        const response = await fetch('/web/call/ice', { cache: 'no-store', signal: AbortSignal.timeout(10000) });
        if (!response.ok) throw new Error('Could not load ICE configuration');
        call.config = await response.json();
        if (!Array.isArray(call.config.iceServers)) throw new Error('Missing ICE configuration');
        return active === call;
    }

    function recordingNote() {
        return document.querySelector('#voiceBtn')?.classList.contains('recording');
    }

    async function startCall(peerId, mode) {
        if (active) return;
        if (recordingNote()) return notify('recording');
        const call = begin(peerId, mode);
        try {
            if (!await acquire(call)) return;
            const data = await post('/web/call/initiate/' + encodeURIComponent(peerId));
            if (!data.ok || !data.call_id) return fail(call, 'unavailable');
            call.id = data.call_id;
            if (active !== call) return endRemote(call);
            armDeadline(call, (data.ring_seconds || RING_SECONDS) * 1000);
            show(call, 'outgoing');
            await connectMedia(call);
        } catch (_) {
            fail(call, 'failed');
        }
    }

    function onIncomingOffer(msg) {
        if (!msg.callId || !msg.from || msg.sdp?.type !== 'offer' || typeof msg.sdp.sdp !== 'string') return;
        if (active || recordingNote()) {
            if (active?.id !== msg.callId) post('/web/call/' + encodeURIComponent(msg.callId) + '/answer?accept=false').catch(() => {});
            return;
        }
        // SDP describes the actual media offered, including by older video clients.
        const video = /^m=video [1-9]\d*(?:\/\d+)? /m.test(msg.sdp.sdp);
        begin(msg.from, video ? 'video' : 'audio', msg.callId, msg);
    }

    async function acceptIncomingCall() {
        const call = active;
        if (call?.state !== 'incoming') return;
        show(call, 'preparing');
        try {
            if (!await acquire(call)) return;
            const result = await post('/web/call/' + encodeURIComponent(call.id) + '/answer?accept=true');
            if (active !== call) return;
            if (!result.ok) return fail(call, 'unavailable');
            await connectMedia(call);
        } catch (_) {
            fail(call, 'failed');
        }
    }

    async function rejectIncomingCall() {
        const call = active;
        if (call?.state !== 'incoming') return;
        cleanup(call);
        try {
            const result = await post('/web/call/' + encodeURIComponent(call.id) + '/answer?accept=false');
            if (!result.ok) await endRemote(call);
        } catch (_) {
            await endRemote(call);
        }
    }

    function matches(call, msg) {
        return !!call && call.id === msg.callId && call.peerId === msg.from;
    }

    async function onAnswer(msg) {
        const call = active;
        if (!matches(call, msg) || !call.pc || call.offer || call.state !== 'outgoing') return;
        connecting(call);
        try {
            await call.pc.setRemoteDescription(msg.sdp);
            await flushCandidates(call);
        } catch (_) {
            fail(call, 'failed');
        }
    }

    async function onIceCandidate(msg) {
        const call = active;
        if (!matches(call, msg) || !msg.candidate) return;
        call.candidates.push(msg.candidate);
        await flushCandidates(call);
    }

    async function flushCandidates(call) {
        if (!call.pc?.remoteDescription || call.flushing) return;
        call.flushing = true;
        try {
            while (active === call && call.candidates.length) {
                try { await call.pc.addIceCandidate(call.candidates.shift()); }
                catch (_) { console.warn('ICE candidate could not be applied'); }
            }
        } finally {
            call.flushing = false;
        }
    }

    function connecting(call) {
        show(call, 'connecting');
        armDeadline(call, 30000);
        // Start the lease at answer time, even if ICE never finishes connecting.
        heartbeat(call);
    }

    async function playRemote(call) {
        if (active !== call || !call.output.srcObject) return;
        try {
            await call.output.play();
            if (active === call) resumeBtn.hidden = true;
        } catch (_) {
            if (active === call) resumeBtn.hidden = false;
        }
    }

    async function connectMedia(call) {
        const connection = call.pc = new RTCPeerConnection(call.config);
        const { id: callId, peerId: to } = call;
        if (call.offer) connecting(call);

        // Signal the description first, then drain ICE in order. The signed
        // signaling channel never carries microphone samples or video frames.
        const gathered = [];
        let announced = false;
        let draining = false;
        async function sendCandidates() {
            if (!announced || draining) return;
            draining = true;
            try {
                while (gathered.length && active === call) {
                    await send({ type: 'ice-candidate', to, callId, candidate: gathered.shift() });
                }
            } finally {
                draining = false;
            }
        }
        connection.addEventListener('icecandidate', e => {
            if (e.candidate && active === call) {
                gathered.push(e.candidate);
                sendCandidates();
            }
        });
        connection.addEventListener('track', e => {
            if (active !== call) return;
            if (call.mode === 'audio' && e.track.kind !== 'audio') return;
            const stream = e.streams[0] || call.output.srcObject || new MediaStream();
            if (!e.streams.length) stream.addTrack(e.track);
            if (call.output.srcObject !== stream) call.output.srcObject = stream;
            playRemote(call);
        });
        connection.addEventListener('connectionstatechange', () => {
            if (active !== call) return;
            if (connection.connectionState === 'connected') {
                clearTimeout(call.deadline);
                show(call, 'in-call');
                if (!call.started) {
                    call.started = Date.now();
                    call.clock = setInterval(() => renderDuration(call), 1000);
                    renderDuration(call);
                }
            } else if (connection.connectionState === 'disconnected') {
                show(call, 'reconnecting');
                armDeadline(call, 15000);
            } else if (connection.connectionState === 'failed') {
                fail(call, 'failed');
            }
        });
        call.stream.getTracks().forEach(track => connection.addTrack(track, call.stream));
        if (call.offer) {
            await connection.setRemoteDescription(call.offer.sdp);
            await flushCandidates(call);
        }
        if (active !== call) return;
        const sdp = call.offer ? await connection.createAnswer() : await connection.createOffer();
        if (active !== call) return;
        await connection.setLocalDescription(sdp);
        if (active !== call) return;
        const type = call.offer ? 'answer' : 'incoming-offer';
        if (!await send({ type, to, callId, sdp })) {
            fail(call, 'unavailable');
            return;
        }
        announced = true;
        sendCandidates();
    }

    async function heartbeat(call) {
        try {
            const result = await post('/web/call/' + encodeURIComponent(call.id) + '/heartbeat');
            if (result.ok === false && active === call) return cleanup(call);
        } catch (_) {
            // A transient signaling interruption need not stop an active media stream.
        }
        if (active === call) call.heartbeat = setTimeout(() => heartbeat(call), 20000);
    }

    function toggleMute() {
        if (!active?.stream) return;
        active.muted = !active.muted;
        for (const track of active.stream.getAudioTracks()) track.enabled = !active.muted;
        renderLabels(active);
    }

    async function endRemote(call) {
        if (!call.id) return;
        try { await post('/web/call/' + encodeURIComponent(call.id) + '/end', true); }
        catch (_) { console.warn('Call termination could not be signaled'); }
    }

    function hangup() {
        const call = active;
        if (!call) return;
        cleanup(call);
        return endRemote(call);
    }

    function cleanup(call) {
        if (active !== call) return;
        active = null;
        clearInterval(call.clock);
        clearTimeout(call.deadline);
        clearTimeout(call.heartbeat);
        call.pc?.close();
        call.stream?.getTracks().forEach(track => track.stop());
        remoteAudio.srcObject = null;
        remoteVideo.srcObject = null;
        localVideo.srcObject = null;
        resumeBtn.hidden = true;
        overlay.close();
        overlay.classList.remove('open');
        delete overlay.dataset.state;
        delete overlay.dataset.mode;
        overlay.querySelector('.call-duration').textContent = '';
        document.dispatchEvent(new Event('aphrodite-call-end'));
        call.previousFocus?.focus();
    }

    function fail(call, reason) {
        if (active !== call) return;
        hangup();
        notify(reason);
    }

    function label(name) {
        const key = 'ui.call.' + name;
        const translated = window.t?.(key);
        return translated && translated !== key ? translated : fallback[name];
    }

    function notify(reason) {
        notice.textContent = label(reason);
        notice.hidden = false;
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => { notice.hidden = true; }, 6000);
    }

    function renderDuration(call) {
        if (active !== call) return;
        const seconds = Math.max(0, Math.floor((Date.now() - call.started) / 1000));
        overlay.querySelector('.call-duration').textContent =
            String(Math.floor(seconds / 60)).padStart(2, '0') + ':' + String(seconds % 60).padStart(2, '0');
    }

    function renderLabels(call) {
        overlay.querySelector('.call-kind').textContent = label(call.mode);
        overlay.querySelector('.call-state').textContent = label(call.state);
        acceptBtn.querySelector('.call-caption').textContent = label('accept');
        rejectBtn.querySelector('.call-caption').textContent = label('reject');
        hangupBtn.querySelector('.call-caption').textContent = label('end');
        resumeBtn.querySelector('.call-caption').textContent = label('play');
        muteBtn.querySelector('.call-caption').textContent = label(call.muted ? 'unmute' : 'mute');
        muteBtn.setAttribute('aria-pressed', String(call.muted));
    }

    function show(call, state) {
        if (active !== call) return;
        notice.hidden = true;
        const first = !call.state;
        call.state = state;
        overlay.dataset.mode = call.mode;
        overlay.dataset.state = state;
        overlay.classList.add('open');
        if (first) {
            const contact = [...document.querySelectorAll('#chatList .contact')]
                .find(item => item.dataset.userId === call.peerId);
            const name = contact?.dataset.username || call.peerId;
            overlay.querySelector('.call-title').textContent = name;
            overlay.querySelector('.call-monogram').textContent = Array.from(name)[0].toUpperCase();
            const image = contact?.querySelector('img.avatar, .avatar img');
            const src = image?.currentSrc || image?.getAttribute('src');
            portrait.hidden = !src || src.endsWith('/default-avatar.svg');
            if (!portrait.hidden) portrait.src = src;
        }
        renderLabels(call);
        acceptBtn.hidden = rejectBtn.hidden = state !== 'incoming';
        hangupBtn.hidden = state === 'incoming';
        muteBtn.hidden = state !== 'in-call' && state !== 'reconnecting';
        if (first || document.activeElement === acceptBtn) {
            (state === 'incoming' ? overlay.querySelector('.call-card') : hangupBtn).focus();
        }
    }

    function buildOverlay() {
        const el = document.createElement('dialog');
        el.className = 'call-overlay';
        el.setAttribute('aria-labelledby', 'callType callName');
        el.setAttribute('aria-describedby', 'callStatus');
        const receiver = '<path d="M5 3h2.5a1 1 0 0 1 1 .8l1 4.1-2.1 2.1a15 15 0 0 0 6.6 6.6l2.1-2.1 4.1 1a1 1 0 0 1 .8 1V19a2 2 0 0 1-2 2C10.2 21 3 13.8 3 5a2 2 0 0 1 2-2Z"/>';
        const mic = '<path class="mic-on" d="M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0ZM5 11v1a7 7 0 0 0 14 0v-1"/><path class="mic-off" d="M3 3l18 18M9 9v3a3 3 0 0 0 5 2M9 5a3 3 0 0 1 6 0v5M5 11v1a7 7 0 0 0 11.6 5.3M19 11v1l-.25 1.8"/><path d="M12 19v3M9 22h6"/>';
        const speaker = '<path d="M3 9h4l5-4v14l-5-4H3ZM16 8a6 6 0 0 1 0 8M19 5a10 10 0 0 1 0 14"/>';
        const control = (id, icon) => `
            <button type="button" id="${id}" hidden>
                <span class="call-icon" aria-hidden="true"><svg viewBox="0 0 24 24">${icon}</svg></span>
                <span class="call-caption"></span>
            </button>`;
        el.innerHTML = `
            <section class="call-card" tabindex="-1" autofocus>
                <div class="call-kind" id="callType"></div>
                <div class="call-portrait" aria-hidden="true">
                    <span class="call-monogram"></span>
                    <img alt="" hidden>
                </div>
                <div class="call-title" id="callName"></div>
                <div class="call-info">
                    <span class="call-state" id="callStatus" role="status"></span>
                    <span class="call-duration" role="timer"></span>
                </div>
                <audio id="remoteAudio" autoplay></audio>
                <div class="video-grid">
                    <video id="remoteVideo" autoplay playsinline></video>
                    <video id="localVideo" autoplay playsinline muted></video>
                </div>
                <div class="call-actions">
                    ${control('resumeAudioBtn', speaker)}
                    ${control('acceptBtn', receiver)}
                    ${control('rejectBtn', receiver)}
                    ${control('muteBtn', mic)}
                    ${control('hangupBtn', receiver)}
                </div>
            </section>
        `;
        return el;
    }

    function wireContactButtons() {
        document.body.addEventListener('click', e => {
            const btn = e.target.closest('button[data-call-user]');
            if (btn) startCall(btn.dataset.callUser, btn.dataset.callMode === 'video' ? 'video' : 'audio');
        });
    }
})();
