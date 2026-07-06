// call.js — WebRTC peer-to-peer audio/video + SSE/HTTP signaling (no WebSocket).
(function () {
    if (!window.APHRODITE || !window.APHRODITE.meId) return;

    const ICE_SERVERS = [{ urls: 'stun:stun.l.google.com:19302' }];

    let eventSource = null;
    let pc = null;
    let localStream = null;
    let activeCallId = null;
    let activePeerId = null;
    let pendingCandidates = [];
    let isCaller = false;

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

    // ---- Signaling (SSE in, signed HTTP POST out) ----

    function connectSignaling() {
        if (eventSource) {
            try { eventSource.close(); } catch (_) {}
        }
        eventSource = new EventSource('/web/events');
        eventSource.addEventListener('signal', e => {
            try { handleSignalingMessage(JSON.parse(e.data)); } catch (err) { console.warn('bad signal', err); }
        });
        eventSource.onopen = async () => {
            console.log('signaling: SSE connected');
            try {
                if (window.AphroditeRequestAuth && !AphroditeRequestAuth.hasChain()) {
                    await AphroditeRequestAuth.ensureChain();
                }
            } catch (err) {
                console.warn('signaling: chain bootstrap failed', err);
            }
        };
        eventSource.onerror = () => {
            console.log('signaling: SSE disconnected, reconnecting in 3s');
            try { eventSource.close(); } catch (_) {}
            eventSource = null;
            setTimeout(connectSignaling, 3000);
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
                onRemoteHangup();
                break;
            case 'peer-unreachable':
                if (msg.secret) {
                    document.dispatchEvent(new CustomEvent('aphrodite-secret-unreachable', { detail: msg }));
                } else if (activeCallId) {
                    alert('Peer non raggiungibile (offline)');
                    cleanup();
                }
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
        try {
            const initRes = await fetch(`/web/call/initiate/${calleeId}`, { method: 'POST' });
            const initJson = await initRes.json();
            if (!initJson.ok) { alert(initJson.error || 'cannot initiate'); return; }
            activeCallId = initJson.call_id;
            activePeerId = calleeId;
            isCaller = true;
            await prepareLocalMedia();
            createPeerConnection();
            localStream.getTracks().forEach(t => pc.addTrack(t, localStream));
            const offer = await pc.createOffer();
            await pc.setLocalDescription(offer);
            await send({ type: 'incoming-offer', to: calleeId, callId: activeCallId, sdp: offer });
            showOverlay('outgoing', calleeId);
        } catch (e) {
            console.error(e);
            alert('errore durante la chiamata: ' + e.message);
            cleanup();
        }
    }

    async function onAnswer(msg) {
        if (!pc) return;
        await pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
        await flushCandidates();
        showOverlay('in-call', msg.from);
    }

    // ---- Incoming call ----

    let pendingOffer = null;

    async function onIncomingOffer(msg) {
        pendingOffer = msg;
        activeCallId = msg.callId;
        activePeerId = msg.from;
        isCaller = false;
        showOverlay('incoming', msg.from);
    }

    async function acceptIncomingCall() {
        if (!pendingOffer) return;
        try {
            await fetch(`/web/call/${activeCallId}/answer?accept=true`, { method: 'POST' });
            await prepareLocalMedia();
            createPeerConnection();
            localStream.getTracks().forEach(t => pc.addTrack(t, localStream));
            await pc.setRemoteDescription(new RTCSessionDescription(pendingOffer.sdp));
            const answer = await pc.createAnswer();
            await pc.setLocalDescription(answer);
            await send({ type: 'answer', to: activePeerId, callId: activeCallId, sdp: answer });
            await flushCandidates();
            showOverlay('in-call', activePeerId);
            pendingOffer = null;
        } catch (e) {
            console.error(e);
            alert('errore durante la risposta: ' + e.message);
            cleanup();
        }
    }

    async function rejectIncomingCall() {
        if (!pendingOffer) return;
        await fetch(`/web/call/${activeCallId}/answer?accept=false`, { method: 'POST' });
        await send({ type: 'hangup', to: activePeerId, callId: activeCallId });
        pendingOffer = null;
        cleanup();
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

    function createPeerConnection() {
        pc = new RTCPeerConnection({ iceServers: ICE_SERVERS });
        pc.addEventListener('icecandidate', e => {
            if (e.candidate && activePeerId) {
                send({ type: 'ice-candidate', to: activePeerId, callId: activeCallId, candidate: e.candidate })
                    .catch(err => console.warn('ice send failed', err));
            }
        });
        pc.addEventListener('track', e => {
            if (remoteVideo.srcObject !== e.streams[0]) {
                remoteVideo.srcObject = e.streams[0];
            }
        });
        pc.addEventListener('connectionstatechange', () => {
            if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') {
                console.warn('rtc state:', pc.connectionState);
            }
        });
    }

    async function prepareLocalMedia() {
        if (localStream) return;
        localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
        localVideo.srcObject = localStream;
    }

    function onRemoteHangup() {
        cleanup();
    }

    async function hangup() {
        if (activeCallId) {
            await send({ type: 'hangup', to: activePeerId, callId: activeCallId });
            try { await fetch(`/web/call/${activeCallId}/end`, { method: 'POST' }); } catch (e) {}
        }
        cleanup();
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
