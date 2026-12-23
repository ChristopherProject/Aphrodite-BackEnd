// call.js — WebRTC peer-to-peer audio/video + SSE/HTTP signaling (no WebSocket).
(function () {
    if (!window.APHRODITE || !window.APHRODITE.meId) return;

    const ICE_SERVERS = [{ urls: 'stun:stun.l.google.com:19302' }];
    const INITIAL_RETRY_MS = 2000;
    const MAX_RETRY_MS = 20000;

    let eventSource = null;
    let retryWindow = INITIAL_RETRY_MS;
    let pc = null;
    let localStream = null;
    let activeCallId = null;
    let activePeerId = null;
    let pendingCandidates = [];
    let starting = false;

    const overlay = buildOverlay();
    document.body.appendChild(overlay);
    const localVideo = overlay.querySelector('#localVideo');
    const remoteVideo = overlay.querySelector('#remoteVideo');
    const overlayTitle = overlay.querySelector('.call-title');
    const acceptBtn = overlay.querySelector('#acceptBtn');
    const rejectBtn = overlay.querySelector('#rejectBtn');
    const hangupBtn = overlay.querySelector('#hangupBtn');

    connectSignaling();
    wireContactButtons();

    acceptBtn.addEventListener('click', acceptIncomingCall);
    rejectBtn.addEventListener('click', rejectIncomingCall);
    hangupBtn.addEventListener('click', hangup);
    window.addEventListener('pagehide', () => {
        if (activeCallId) hangup();
    });

    // ---- Signaling (SSE in, signed HTTP POST out) ----

    function connectSignaling() {
        const source = new EventSource('/web/events');
        eventSource = source;
        source.addEventListener('signal', e => {
            try { handleSignalingMessage(JSON.parse(e.data)); } catch (err) { console.warn('bad signal', err); }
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
                if (msg.callId === activeCallId && msg.from === activePeerId) cleanup();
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
                body: JSON.stringify(frame)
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

    // ---- Outgoing call ----

    async function startCall(calleeId) {
        if (starting || activeCallId) return;
        starting = true;
        let callId;
        try {
            const initRes = await fetch(`/web/call/initiate/${calleeId}`, { method: 'POST' });
            const initJson = await initRes.json();
            if (!initJson.ok) { alert(initJson.error || 'cannot initiate'); return; }
            callId = initJson.call_id;
            activeCallId = callId;
            activePeerId = calleeId;
            await connectMedia(callId, calleeId);
        } catch (e) {
            if (callId && activeCallId !== callId) return;
            if (callId) await hangup();
            console.error(e);
            alert('errore durante la chiamata: ' + e.message);
        } finally {
            starting = false;
        }
    }

    async function onAnswer(msg) {
        if (!pc || msg.callId !== activeCallId || msg.from !== activePeerId) return;
        try {
            await pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
            if (msg.callId !== activeCallId) return;
            await flushCandidates();
            if (msg.callId === activeCallId) showOverlay('in-call', msg.from);
        } catch (e) {
            if (msg.callId === activeCallId) await hangup();
            console.warn('call answer failed', e);
        }
    }

    // ---- Incoming call ----

    let pendingOffer = null;

    async function onIncomingOffer(msg) {
        pendingOffer = msg;
        activeCallId = msg.callId;
        activePeerId = msg.from;
        showOverlay('incoming', msg.from);
    }

    async function acceptIncomingCall() {
        if (!pendingOffer) return;
        const offer = pendingOffer;
        const { callId, from } = offer;
        pendingOffer = null;
        try {
            const response = await fetch(`/web/call/${callId}/answer?accept=true`, { method: 'POST' });
            const result = await response.json();
            if (callId !== activeCallId) return;
            if (!result.ok) { cleanup(); return; }
            await connectMedia(callId, from, offer);
        } catch (e) {
            if (activeCallId !== callId) return;
            await hangup();
            console.error(e);
            alert('errore durante la risposta: ' + e.message);
        }
    }

    async function rejectIncomingCall() {
        if (!pendingOffer) return;
        const callId = activeCallId;
        pendingOffer = null;
        try {
            const response = await fetch(`/web/call/${callId}/answer?accept=false`, { method: 'POST' });
            if (!response.ok) throw new Error('Rifiuto chiamata fallito');
            if (activeCallId === callId) cleanup();
        } catch (e) {
            console.warn(e);
            if (activeCallId === callId) await hangup();
        }
    }

    // ---- ICE handling ----

    async function onIceCandidate(msg) {
        if (!msg.candidate) return;
        if (!pc || !pc.remoteDescription) {
            pendingCandidates.push(msg.candidate);
            return;
        }
        try { await pc.addIceCandidate(new RTCIceCandidate(msg.candidate)); }
        catch (e) { console.warn('ice add failed', e); }
    }

    async function flushCandidates() {
        for (const c of pendingCandidates) {
            try { await pc.addIceCandidate(new RTCIceCandidate(c)); }
            catch (e) { console.warn('ice add failed', e); }
        }
        pendingCandidates = [];
    }

    // ---- WebRTC plumbing ----

    async function connectMedia(callId, peerId, incomingOffer) {
        const stream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
        if (activeCallId !== callId) {
            stream.getTracks().forEach(t => t.stop());
            return;
        }
        localStream = stream;
        localVideo.srcObject = stream;
        const connection = new RTCPeerConnection({ iceServers: ICE_SERVERS });
        pc = connection;
        // ICE gathering starts during setLocalDescription. Relay the description
        // first, then drain the candidates in order without overlapping sends.
        const gathered = [];
        let announced = false;
        let draining = false;
        async function sendCandidates() {
            if (!announced || draining) return;
            draining = true;
            try {
                while (gathered.length && pc === connection && activeCallId === callId) {
                    await send({ type: 'ice-candidate', to: peerId, callId, candidate: gathered.shift() });
                }
            } finally {
                draining = false;
            }
        }
        connection.addEventListener('icecandidate', e => {
            if (e.candidate && activeCallId === callId) {
                gathered.push(e.candidate);
                sendCandidates();
            }
        });
        connection.addEventListener('track', e => {
            if (activeCallId === callId && remoteVideo.srcObject !== e.streams[0]) {
                remoteVideo.srcObject = e.streams[0];
            }
        });
        connection.addEventListener('connectionstatechange', () => {
            if (connection.connectionState === 'failed' && activeCallId === callId) hangup();
        });
        stream.getTracks().forEach(t => connection.addTrack(t, stream));
        if (incomingOffer) {
            await connection.setRemoteDescription(new RTCSessionDescription(incomingOffer.sdp));
        }
        const sdp = incomingOffer ? await connection.createAnswer() : await connection.createOffer();
        await connection.setLocalDescription(sdp);
        if (activeCallId !== callId) return;
        const type = incomingOffer ? 'answer' : 'incoming-offer';
        if (!await send({ type, to: peerId, callId, sdp })) {
            throw new Error('Impossibile raggiungere il contatto');
        }
        if (activeCallId !== callId) return;
        announced = true;
        sendCandidates();
        if (incomingOffer) {
            await flushCandidates();
            if (activeCallId === callId) showOverlay('in-call', peerId);
        } else if (!connection.remoteDescription) {
            showOverlay('outgoing', peerId);
        }
    }

    async function hangup() {
        const callId = activeCallId;
        cleanup();
        // The server notifies the other participant after closing the call.
        if (!callId) return;
        try {
            const response = await fetch(`/web/call/${callId}/end`, { method: 'POST', keepalive: true });
            if (!response.ok) console.warn('call end failed', response.status);
        } catch (e) { console.warn('call end failed', e); }
    }

    function cleanup() {
        if (pc) { try { pc.close(); } catch (e) {} pc = null; }
        if (localStream) { localStream.getTracks().forEach(t => t.stop()); localStream = null; }
        remoteVideo.srcObject = null;
        localVideo.srcObject = null;
        activeCallId = null;
        activePeerId = null;
        pendingCandidates = [];
        pendingOffer = null;
        hideOverlay();
    }

    // ---- UI ----

    function showOverlay(state, peerId) {
        overlay.classList.add('open');
        overlay.dataset.state = state;
        if (state === 'incoming') overlayTitle.textContent = `Chiamata in arrivo da ${peerId}`;
        else if (state === 'outgoing') overlayTitle.textContent = `Chiamata in corso → ${peerId}`;
        else overlayTitle.textContent = `In chiamata con ${peerId}`;
    }

    function hideOverlay() {
        overlay.classList.remove('open');
        delete overlay.dataset.state;
    }

    function buildOverlay() {
        const el = document.createElement('div');
        el.className = 'call-overlay';
        el.innerHTML = `
            <div class="call-card">
                <div class="call-title"></div>
                <div class="video-grid">
                    <video id="remoteVideo" autoplay playsinline></video>
                    <video id="localVideo" autoplay playsinline muted></video>
                </div>
                <div class="call-actions">
                    <button id="acceptBtn" class="primary">Accetta</button>
                    <button id="rejectBtn" class="danger">Rifiuta</button>
                    <button id="hangupBtn" class="danger">Riaggancia</button>
                </div>
            </div>
        `;
        return el;
    }

    function wireContactButtons() {
        document.body.addEventListener('click', e => {
            const btn = e.target.closest('button[data-call-user]');
            if (!btn) return;
            startCall(btn.dataset.callUser);
        });
    }
})();
