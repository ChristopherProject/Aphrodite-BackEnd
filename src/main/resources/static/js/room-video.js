// A bounded WebRTC mesh. A participant only joins after tapping the room video button.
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
        control('mic','mic') + control('camera','video') + control('resume','audio') + control('end','close') + '</footer>';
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

    function drop(call, id) {
        const link = call.links.get(id);
        if (!link) return;
        call.links.delete(id);
        clearTimeout(link.deadline);
        link.pc.close();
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
        call.events?.close();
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
        for (const track of call.stream.getTracks()) pc.addTrack(track, call.stream);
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
            count.textContent = (peers.length + 1) + ' / 6';
            status.textContent = peers.length ? '' : label('waiting');
            call.names = new Map(peers.map(p => [p.session, p.name]));
            for (const [id, link] of call.links) {
                if (!call.names.has(id) && link.created <= started) drop(call, id);
            }
            for (const { session: id, name } of peers) {
                const existing = call.links.get(id);
                if (existing) existing.caption.textContent = name;
                else if (call.session < id) {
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
    trigger.addEventListener('click', async () => {
        const room = trigger.dataset.roomId;
        if (current || !room || document.querySelector('.call-overlay.open')) return;
        const call = current = { room, base:route(room), links:new Map(), names:new Map() };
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
            const local = tile(label('you'), true);
            local.video.srcObject = stream;
            play(local.video);
            button('mic').disabled = button('camera').disabled = false;
            call.ice = await request('/web/call/ice');
            if (call !== current) return;
            call.session = (await request(call.base + '/join', new URLSearchParams())).session;
            if (call !== current) return release(call);
            call.limit = setTimeout(() => { if (current === call) leave('lost'); }, 20000);
            const source = call.events = new EventSource(call.base + '/events?session=' + encodeURIComponent(call.session));
            source.addEventListener('signal', e => {
                if (call !== current) return;
                const event = JSON.parse(e.data);
                if (event.type === 'connected') {
                    clearInterval(call.clock);
                    pulse(call);
                    call.clock = setInterval(() => pulse(call), 4000);
                } else receive(call, event);
            });
        } catch (e) {
            if (call === current) leave(e.code === 429 ? 'full' : !call.stream ? 'denied' : 'failed');
        }
    });
})();
