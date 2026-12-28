// Shared room controls for a bounded mesh and optional LiveKit SFU. No capture before opt-in.
(() => {
    const trigger = document.getElementById('roomCall');
    if (!trigger) return;
    const label = key => window.t('ui.videoRoom.' + key);
    const route = id => '/web/room-video/' + encodeURIComponent(id);
    const dialog = document.createElement('dialog');
    dialog.className = 'room-video';
    dialog.setAttribute('aria-labelledby', 'roomVideoTitle');
    const control = (key, icon) => '<button type="button" data-video="' + key + '"><svg class="icon" aria-hidden="true"><use href="#i-' +
        icon + '"/></svg><span></span></button>';
    dialog.innerHTML = '<header><h2 id="roomVideoTitle"></h2><span></span></header>' +
        '<section class="video-grid"></section><p role="status"></p><footer>' +
        control('mic','mic') + control('camera','video') + '<button type="button" data-video="screen"><svg class="icon" aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="2" y="3" width="20" height="14" rx="3"/><path d="M12 17v4M7 21h10M12 14V7m-4 4 4-4 4 4"/></svg><span></span></button>' + control('resume','audio') + control('end','close') + '</footer>';
    document.body.append(dialog);
    const grid = dialog.querySelector('.video-grid');
    const status = dialog.querySelector('p');
    const count = dialog.querySelector('header span');
    const button = name => dialog.querySelector('[data-video="' + name + '"]');
    const warning = document.createElement('p');
    warning.className = 'video-warning';
    warning.setAttribute('role','alert');
    warning.hidden = true;
    document.body.append(warning);
    let current, warningTimer;
    window.AphroditeRoomVideo = { active: () => !!current };

    async function request(url, body) {
        const res = await fetch(url, {
            method: body ? 'POST' : 'GET', cache: 'no-store', signal: AbortSignal.timeout(9000),
            headers: typeof body === 'string' ? { 'Content-Type': 'application/json' } : {},
            body
        });
        if (!res.ok) throw Object.assign(new Error('Room video request failed'), { code: res.status });
        return res.json();
    }

    async function refreshCount() {
        const room = trigger.dataset.roomId;
        if (document.hidden || !room || trigger.hidden || current) return;
        try {
            const data = await request(route(room));
            if (room === trigger.dataset.roomId) trigger.dataset.live = data.count || '';
        } catch { delete trigger.dataset.live; }
    }
    const observer = new MutationObserver(() => {
        if (current && (trigger.hidden || current.room !== trigger.dataset.roomId)) leave();
        refreshCount();
    });
    observer.observe(trigger, { attributes: true, attributeFilter: ['hidden','data-room-id'] });
    setInterval(refreshCount, 15000);
    document.addEventListener('visibilitychange', refreshCount);
    refreshCount();

    function tile(name, local = false) {
        const figure = document.createElement('figure');
        const video = document.createElement('video');
        const caption = document.createElement('figcaption');
        video.playsInline = video.autoplay = true;
        video.muted = local;
        figure.className = local ? 'self' : 'remote';
        caption.textContent = name;
        if (!local) {
            figure.tabIndex = 0;
            figure.setAttribute('role','button');
            figure.setAttribute('aria-label', label('expand'));
            const expand = () => {
                if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
                else if (video.requestFullscreen) video.requestFullscreen().catch(() => {});
                else video.webkitEnterFullscreen?.();
            };
            figure.addEventListener('click', expand);
            figure.addEventListener('keydown', e => {
                if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); expand(); }
            });
        }
        figure.append(video, caption);
        grid.append(figure);
        return { figure, video, caption };
    }
    function play(video) {
        video.play().catch(() => { if (video.isConnected) button('resume').hidden = false; });
    }
    button('resume').onclick = () => {
        button('resume').hidden = true;
        grid.querySelectorAll('video').forEach(play);
    };
    for (const [key, kind] of [['mic', 'audio'], ['camera', 'video']]) {
        button(key).onclick = () => {
            const stream = current?.stream;
            if (!stream) return;
            const on = button(key).getAttribute('aria-pressed') !== 'true';
            for (const track of stream.getTracks()) if (track.kind === kind) track.enabled = on;
            button(key).setAttribute('aria-pressed', String(on));
        };
    }

    // Send a single video track per peer. Switching to a presentation never
    // enables a previously disabled camera or captures the desktop's audio.
    async function switchVideo(call, track) {
        call.outgoing = track;
        if (call.sfu) await call.publication.track.replaceTrack(track, true);
        else await Promise.all([...call.links.values()].map(async link => {
            try { await link.sender.replaceTrack(track); }
            catch (error) { if (link.pc.connectionState !== 'closed') throw error; }
        }));
    }
    function sharing(call, on) {
        call.preview.figure.classList.toggle('presenting', on);
        call.preview.video.srcObject = on ? new MediaStream([call.display]) : call.stream;
        play(call.preview.video);
        button('camera').disabled = on;
        button('screen').querySelector('span').textContent = label(on ? 'stopShare' : 'screen');
        button('screen').setAttribute('aria-pressed', String(on));
    }
    async function restoreCamera(call) {
        if (current !== call || !call.display) return;
        const saved = call.display;
        call.display = null;
        saved.stop();
        button('screen').disabled = true;
        const camera = call.stream.getVideoTracks()[0];
        try {
            await switchVideo(call, camera);
            if (current !== call) return;
            camera.enabled = button('camera').getAttribute('aria-pressed') === 'true';
            sharing(call, false);
        } catch { if (current === call) leave('failed'); }
        finally { if (current === call) button('screen').disabled = false; }
    }
    button('screen').onclick = async () => {
        const call = current;
        if (!call?.stream) return;
        if (call.display) return restoreCamera(call);
        button('screen').disabled = true;
        try {
            const stream = await navigator.mediaDevices.getDisplayMedia({video: {
                width: {ideal: 1280}, height: {ideal: 720}, frameRate: {ideal: 15}
            }, audio: false});
            if (current !== call) return stream.getTracks().forEach(track => track.stop());
            const display = call.display = stream.getVideoTracks()[0];
            call.stream.getVideoTracks()[0].enabled = false;
            button('camera').disabled = true;
            await switchVideo(call, display);
            if (call !== current) return;
            if (display.readyState === 'ended') return restoreCamera(call);
            display.addEventListener('ended', () => restoreCamera(call), {once:true});
            sharing(call, true);
        } catch (error) {
            if (current !== call) return;
            if (call.display) await restoreCamera(call);
            if (error.name !== 'NotAllowedError') status.textContent = label('shareError');
        } finally { if (current === call) button('screen').disabled = false; }
    };

    function drop(call, id) {
        const link = call.links.get(id);
        if (!link) return;
        call.links.delete(id);
        clearTimeout(link.deadline);
        link.pc?.close();
        link.video.srcObject = null;
        link.figure.remove();
    }
    function release(call) {
        if (!call.session) return;
        fetch(call.base + '/leave', { method:'POST', keepalive:true,
            body:new URLSearchParams({session:call.session}) }).then(refreshCount).catch(() => {});
    }
    function leave(error) {
        const call = current;
        if (!call) return;
        current = null;
        clearInterval(call.clock);
        clearTimeout(call.limit);
        clearTimeout(call.retry);
        call.events?.close();
        call.roomClient?.disconnect().catch(() => {});
        call.display?.stop();
        call.stream?.getTracks().forEach(track => track.stop());
        for (const id of call.links.keys()) drop(call, id);
        release(call);
        grid.replaceChildren();
        dialog.close();
        trigger.disabled = false;
        if (error) {
            warning.hidden = false;
            warning.textContent = label(error);
            clearTimeout(warningTimer);
            warningTimer = setTimeout(() => { warning.hidden = true; }, 5500);
        }
    }
    button('end').onclick = () => leave();
    dialog.addEventListener('cancel', e => { e.preventDefault(); leave(); });
    window.addEventListener('pagehide', () => leave());

    function peer(call, id) {
        const pc = new RTCPeerConnection(call.ice);
        const link = { pc, created: Date.now(), ...tile(call.names.get(id) || label('joining')) };
        call.links.set(id, link);
        const remove = () => { if (call.links.get(id) === link) drop(call, id); };
        link.deadline = setTimeout(remove, 23000);
        pc.addTrack(call.stream.getAudioTracks()[0], call.stream);
        link.sender = pc.addTrack(call.outgoing, call.stream);
        pc.ontrack = event => {
            if (call.links.get(id) !== link) return;
            link.video.srcObject = event.streams[0];
            play(link.video);
        };
        pc.onconnectionstatechange = () => {
            if (pc.connectionState === 'failed') remove();
            if (pc.connectionState === 'connected') {
                clearTimeout(link.deadline);
                link.figure.dataset.connected = 'true';
            }
        };
        return link;
    }

    // One description per direction includes gathered ICE candidates. In this small
    // mesh the lexicographically first seat always initiates, avoiding offer glare.
    async function send(call, id, link) {
        const pc = link.pc;
        await pc.setLocalDescription();
        if (pc.iceGatheringState !== 'complete') await new Promise(resolve => {
            const timer = setTimeout(done, 5500);
            function done() {
                clearTimeout(timer);
                pc.removeEventListener('icegatheringstatechange', check);
                resolve();
            }
            function check() { if (pc.iceGatheringState === 'complete') done(); }
            pc.addEventListener('icegatheringstatechange', check);
            check();
        });
        if (current !== call || call.links.get(id) !== link) return;
        const { type, sdp } = pc.localDescription;
        const result = await request(call.base + '/signal', JSON.stringify({session:call.session, to:id, type, sdp}));
        if (!result.delivered) throw new Error('Unreachable');
    }
    async function receive(call, event) {
        if (call !== current || event.callId !== call.room || event.to !== call.session) return;
        const id = event.from;
        let link = call.links.get(id);
        try {
            if (event.type === 'incoming-offer' && id < call.session) {
                drop(call, id);
                link = peer(call, id);
                await link.pc.setRemoteDescription(event.sdp);
                await send(call, id, link);
            } else if (event.type === 'answer' && link?.pc.signalingState === 'have-local-offer') {
                await link.pc.setRemoteDescription(event.sdp);
            }
        } catch { if (link === call.links.get(id)) drop(call, id); }
    }

    async function pulse(call) {
        if (call.busy || current !== call) return;
        call.busy = true;
        const started = Date.now();
        try {
            const peers = await request(call.base + '/pulse', new URLSearchParams({ session: call.session }));
            if (call !== current) return;
            clearTimeout(call.limit);
            call.limit = setTimeout(() => { if (current === call) leave('lost'); }, 24000);
            count.textContent = (peers.length + 1) + ' / ' + call.capacity;
            status.textContent = call.reconnecting ? label('reconnecting') : peers.length ? '' : label('waiting');
            call.names = new Map(peers.map(p => [p.session, p.name]));
            for (const [id, link] of call.links) {
                if (!call.sfu && !call.names.has(id) && link.created <= started) drop(call, id);
            }
            for (const { session: id, name } of peers) {
                const existing = call.links.get(id);
                if (existing) existing.caption.textContent = name;
                else if (!call.sfu && !call.reconnecting && call.session < id) {
                    const link = peer(call, id);
                    send(call, id, link).catch(() => { if (call.links.get(id) === link) drop(call, id); });
                }
            }
        } catch (e) {
            if (call !== current) return;
            if ([401,403,404].includes(e.code)) leave('lost');
            else status.textContent = label('joining');
        } finally { call.busy = false; }
    }
    function streamEvents(call) {
        if (current !== call) return;
        const source = call.events = new EventSource(call.base + '/events?session=' + encodeURIComponent(call.session));
        source.addEventListener('signal', e => {
            if (call !== current || source !== call.events) return;
            const event = JSON.parse(e.data);
            if (event.type === 'connected') {
                call.backoff = 1000;
                call.reconnecting = false;
                pulse(call);
                if (!call.clock) call.clock = setInterval(() => pulse(call), 4000);
            } else receive(call, event);
        });
        source.onerror = () => {
            if (call !== current || source !== call.events) return;
            source.close();
            call.events = null;
            call.reconnecting = true;
            status.textContent = label('reconnecting');
            // Keep the seat and any live WebRTC streams during a rolling restart.
            call.retry = setTimeout(() => streamEvents(call), call.backoff + Math.random() * 400);
            call.backoff = Math.min(6000, call.backoff * 2);
        };
    }

    async function connectSfu(call, service) {
        if (!window.LivekitClient) await new Promise((resolve, reject) => {
            const script = document.createElement('script');
            script.src = '/js/livekit-client.umd.js';
            script.onload = resolve;
            script.onerror = reject;
            document.head.append(script);
        });
        if (current !== call) return;
        const { Room, RoomEvent, Track } = window.LivekitClient;
        const room = call.roomClient = new Room({adaptiveStream: false, dynacast: false});
        const remote = (track, publication, participant) => {
            if (current !== call) return;
            const id = participant.identity;
            let link = call.links.get(id);
            if (!link) {
                link = {...tile(call.names.get(id) || label('joining')), stream: new MediaStream()};
                call.links.set(id, link);
                link.video.srcObject = link.stream;
            }
            const media = track.mediaStreamTrack;
            for (const previous of link.stream.getTracks()) {
                if (previous.kind === media.kind) link.stream.removeTrack(previous);
            }
            link.stream.addTrack(media);
            play(link.video);
        };
        room.on(RoomEvent.TrackSubscribed, remote);
        room.on(RoomEvent.TrackUnsubscribed, (track, publication, participant) => {
            const link = call.links.get(participant.identity);
            if (link) link.stream.removeTrack(track.mediaStreamTrack);
        });
        room.on(RoomEvent.ParticipantDisconnected, peer => drop(call, peer.identity));
        room.on(RoomEvent.Reconnecting, () => {
            call.reconnecting = true;
            if (current === call) status.textContent = label('reconnecting');
        });
        room.on(RoomEvent.Reconnected, () => { call.reconnecting = false; pulse(call); });
        room.on(RoomEvent.Disconnected, () => { if (current === call) leave('lost'); });
        await room.connect(service.url, service.token, {autoSubscribe: true});
        if (current !== call) return room.disconnect();
        const user = room.localParticipant;
        await user.publishTrack(call.stream.getAudioTracks()[0], {source: Track.Source.Microphone});
        if (current !== call) return room.disconnect();
        call.publication = await user.publishTrack(call.outgoing, {source: Track.Source.Camera, simulcast:false});
        if (current !== call) return room.disconnect();
        button('screen').disabled = false;
    }

    trigger.addEventListener('click', async () => {
        const room = trigger.dataset.roomId;
        if (current || !room || document.querySelector('.call-overlay.open')) return;
        const call = current = { room, base:route(room), links:new Map(), names:new Map(), backoff:1000 };
        button('screen').hidden = !navigator.mediaDevices?.getDisplayMedia;
        button('screen').disabled = true;
        button('screen').removeAttribute('aria-pressed');
        delete dialog.dataset.transport;
        warning.hidden = true;
        trigger.disabled = true;
        dialog.querySelector('h2').textContent = document.getElementById('roomTitle').textContent;
        for (const el of dialog.querySelectorAll('button')) el.querySelector('span').textContent = label(el.dataset.video);
        for (const key of ['mic','camera']) {
            button(key).setAttribute('aria-pressed', 'true');
            button(key).disabled = true;
        }
        button('resume').hidden = true;
        status.textContent = label('joining');
        count.textContent = '';
        dialog.showModal();
        try {
            const stream = await navigator.mediaDevices.getUserMedia({ audio:true,
                video:{ width:{ideal:480}, height:{ideal:360}, frameRate:{ideal:15,max:24} } });
            if (call !== current) return stream.getTracks().forEach(t => t.stop());
            call.stream = stream;
            call.outgoing = stream.getVideoTracks()[0];
            const local = call.preview = tile(label('you'), true);
            local.video.srcObject = stream;
            play(local.video);
            button('mic').disabled = button('camera').disabled = false;
            const joined = await request(call.base + '/join', new URLSearchParams());
            call.session = joined.session;
            call.capacity = joined.capacity;
            if (call !== current) return release(call);
            call.limit = setTimeout(() => { if (current === call) leave('lost'); }, 20000);
            call.sfu = !!joined.sfu;
            dialog.dataset.transport = call.sfu ? 'sfu' : 'mesh';
            if (call.sfu) {
                pulse(call);
                call.clock = setInterval(() => pulse(call), 4000);
                await connectSfu(call, joined.sfu);
            } else {
                call.ice = await request('/web/call/ice');
                if (call !== current) return;
                button('screen').disabled = false;
                streamEvents(call);
            }
        } catch (e) {
            if (call === current) leave(e.code === 429 ? 'full' : !call.stream ? 'denied' : 'failed');
        }
    });
})();
