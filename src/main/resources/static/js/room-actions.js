// Optional controls for the shared group and channel view. Keep every async operation
// bound to the conversation that was active when the user started the operation.
window.AphroditeRoomActions = ({current, refresh, liveEnd, showMembers, notice, jump, textBody}) => {
    const {element, request, button} = window.AphroditePeople;
    const get = id => document.getElementById(id);
    const t = key => window.t('ui.roomTools.' + key);
    const me = window.APHRODITE.meId;
    const field = get('roomMessage'), suggestions = get('roomMentions');
    const pin = get('roomPin'), response = get('roomReply');
    const editor = get('roomEditDialog'), poll = get('roomPollDialog'), grants = get('roomGrantsDialog');
    const inviteDialog = get('roomInviteDialog');
    const json = body => ({ method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify(body) });
    const post = data => ({ method:'POST', body:new URLSearchParams(data) });
    const path = id => '/messages/' + encodeURIComponent(id);
    const actions = (key, cls, click) => button('ui.roomTools.' + key, 'link ' + cls, click);
    const fail = room => { if (room && room === current()) notice('ui.roomTools.failed'); };
    const modal = (dialog, send) => {
        dialog.querySelector('[role=alert]').textContent = '';
        dialog.querySelector('form').onsubmit = async event => {
            event.preventDefault();
            const btn = dialog.querySelector('[type=submit]');
            if (btn.disabled) return;
            btn.disabled = true;
            try {
                await send();
                dialog.close();
            } catch { dialog.querySelector('[role=alert]').textContent = t('failed'); }
            finally { btn.disabled = false; }
        };
        dialog.showModal();
    };
    document.querySelectorAll('.room-modal [data-dismiss]').forEach(node => {
        node.onclick = () => node.closest('dialog').close();
    });

    async function change(room, row, action, values) {
        try {
            await request(room.base + path(row._id) + '/' + action, post(values));
            if (room !== current()) return;
            // Editing a message on a historical page must also refresh that page.
            if (!room.head.some(item => item._id === row._id)) jump(room, row._id);
            else {
                room.forceFocus = true;
                refresh(room);
            }
        } catch { fail(room); }
    }

    function clearReply(room) {
        if (room) room.reply = null;
        response.hidden = true;
        if (!field.value) suggestions.hidden = true;
        response.querySelector('span').textContent = '';
    }
    get('roomCancelReply').onclick = () => clearReply(current());

    function reply(room, row) {
        room.reply = row;
        response.hidden = false;
        response.querySelector('span').textContent = window.t('ui.action.reply') + ' · ' + row.message;
        field.focus();
    }

    function edit(room, row) {
        const input = get('roomEditText');
        input.value = row.message;
        modal(editor, async () => {
            const body = await textBody(room, input.value, null, row.message);
            if (room !== current()) return;
            await request(room.base + path(row._id) + '/edit', {method:'POST', body});
            if (room !== current()) return;
            if (!room.head.some(item => item._id === row._id)) jump(room, row._id);
            else { room.forceFocus = true; refresh(room); }
        });
        input.focus();
    }

    get('roomPoll').onclick = () => {
        const room = current();
        if (!room?.canWrite) return;
        poll.querySelector('form').reset();
        modal(poll, async () => {
            const options = get('pollOptions').value.split('\n').map(s => s.trim()).filter(Boolean);
            const text = get('pollQuestion').value.trim();
            if (!text || options.length < 2 || options.length > 8 || new Set(options).size !== options.length ||
                    options.some(option => option.length > 100)) throw new Error('Invalid poll');
            const body = room.channel ? {question:text, options} : {
                question:await window.ChatE2EE.seal('group', room.id, {text, options}),
                options:options.map((_, i) => String(i))
            };
            if (room !== current()) return;
            await request(room.base + '/polls', json(body));
            if (room === current()) liveEnd(room);
        });
    };

    function ballot(room, row) {
        const {choices, counts, mine} = row.poll;
        const box = element('div', 'room-ballot');
        choices.forEach((text, i) => {
            const item = element('button', 'room-choice');
            item.type = 'button';
            item.setAttribute('aria-pressed', String(mine === i));
            item.append(element('span', '', text), element('strong', '', String(counts[i])));
            item.onclick = () => change(room, row, 'vote', {choice: i === mine ? -1 : i});
            box.append(item);
        });
        box.append(element('small', '', t('votes') + ' · ' + counts.reduce((a,b) => a + b, 0)));
        if (Number.isInteger(mine)) box.append(actions('withdraw', 'withdraw-vote', () => change(room, row, 'vote', {choice:-1})));
        return box;
    }

    function attachment(row, src) {
        const mime = row.file.type.split(';')[0];
        const type = ['image/jpeg', 'image/png'].includes(mime) ? 'image' : mime === 'video/mp4' ? 'video'
            : ['audio/mp4', 'audio/mpeg', 'audio/webm', 'audio/ogg'].includes(mime) ? 'audio' : null;
        if (!type) {
            const doc = element('a', 'room-document', (row.file.name || row.message) + ' · ' + Math.ceil(row.file.size / 1024) + ' KB');
            doc.download = row.file.name || '';
            doc.href = src;
            return doc;
        }
        const media = element(type === 'image' ? 'img' : type, 'room-media');
        if (type === 'image') {
            media.alt = row.message;
            media.loading = 'lazy';
        } else {
            media.controls = true;
            media.playsInline = true;
            media.preload = 'none';
        }
        media.src = src;
        return media;
    }

    function file(room, row) {
        const src = room.base + '/attachment/' + encodeURIComponent(row._id);
        if (!row.encrypted) return attachment(row, src);
        const slot = element('span', 'room-loading', window.t('ui.feed.loading'));
        const load = async () => {
            try {
                const url = await window.ChatE2EE.fileURL(row, src);
                if (room === current() && slot.isConnected) slot.replaceWith(attachment(row, url));
            } catch {
                slot.textContent = t('failed');
            }
        };
        // Avoid downloading a page of large files when only one is on screen.
        if (window.IntersectionObserver) {
            room.files ||= new IntersectionObserver(entries => {
                for (const {target, isIntersecting} of entries) if (isIntersecting) {
                    room.files.unobserve(target);
                    target.loadAttachment();
                }
            }, {root:get('roomMessages'), rootMargin:'500px'});
            slot.loadAttachment = load;
            room.files.observe(slot);
        } else load();
        return slot;
    }

    function decorate(room, row, node) {
        if (row.locked) {
            node.append(element('span', 'room-text', row.message));
            return;
        }
        if (row.quote) {
            const quote = element('button', 'room-quote', row.quote.text);
            quote.type = 'button';
            quote.onclick = () => jump(room, row.quote.id);
            node.append(quote);
        }
        if (row.file) node.append(file(room, row));
        else {
            const text = element('span', 'room-text');
            const parts = row.message.split(/(?<![\p{L}\p{N}_@])(@[\p{L}\p{N}_-]{1,64})(?![\p{L}\p{N}_-])/u);
            parts.forEach((part, i) => text.append(i % 2 ? element('strong','room-handle',part) : part));
            node.append(text);
        }
        if (row.poll) node.append(ballot(room, row));
        if (row.edited_at) node.append(element('small', 'room-edited', ' · ' + t('edited')));
        const menu = element('details', 'room-message-menu');
        const toggle = element('summary', '', '•••');
        toggle.setAttribute('aria-label', t('menu'));
        menu.append(toggle);
        const tray = element('div', 'room-actions');
        const reactions = element('div', 'room-emoji');
        for (const emoji of ['👍','❤️','😂','😮','😢','🎉']) {
            const react = element('button', '', emoji);
            react.type = 'button';
            react.setAttribute('aria-pressed', String(row.reaction === emoji));
            react.onclick = () => change(room, row, 'react', {emoji: row.reaction === emoji ? '' : emoji});
            reactions.append(react);
        }
        tray.append(reactions);
        if (room.canWrite) {
            tray.append(button('ui.action.reply', 'link room-reply', () => reply(room, row)));
            if (row.from === me && !row.file && !row.poll) {
                tray.append(button('ui.action.edit', 'link room-edit', () => edit(room, row)));
            }
        }
        if (room.rights.includes('pin')) {
            const enabled = row._id !== room.pin?.id;
            tray.append(actions(enabled ? 'pin' : 'unpin', 'room-set-pin',
                () => change(room, row, 'pin', {enabled})));
        }
        tray.addEventListener('click', event => { if (event.target.closest('button')) menu.open = false; });
        menu.append(tray);
        node.append(menu);
        for (const [emoji, count] of Object.entries(row.reactions || {})) {
            const react = element('button', 'room-reaction', emoji + ' ' + count);
            react.type = 'button';
            react.setAttribute('aria-pressed', String(row.reaction === emoji));
            react.onclick = () => change(room, row, 'react', {emoji: row.reaction === emoji ? '' : emoji});
            node.append(react);
        }
    }

    let pendingFile;
    const attach = get('roomAttach');
    const chooser = get('roomFile');
    attach.onclick = () => {
        pendingFile = current();
        chooser.value = '';
        chooser.click();
    };
    chooser.onchange = () => upload(pendingFile, chooser.files[0]);

    async function upload(room, file) {
        if (!room || current() !== room || !room.canWrite || !file) return;
        const form = new FormData();
        attach.disabled = true;
        try {
            if (room.channel) form.append('file', file);
            else {
                const limit = /\.(pdf|zip|csv|txt)$/i.test(file.name) ? 8 : 49;
                if (!file.size || file.size > limit * 1024 * 1024) throw new Error('Invalid file size');
                const sealed = await window.ChatE2EE.sealFile('group', room.id, file);
                form.append('file', sealed.file, 'file.bin');
                form.append('message', sealed.message);
            }
            if (room !== current()) return;
            await request(room.base + '/attachment', {method:'POST', body:form});
            if (room === current()) liveEnd(room);
        } catch { fail(room); }
        finally { attach.disabled = false; }
    }

    const record = get('roomRecord'), cancel = get('roomCancelVoice');
    let voice;
    function finish(send = false) {
        if (!voice) return;
        const session = voice;
        voice = null;
        clearTimeout(session.timer);
        session.send = send;
        if (session.recorder?.state === 'recording') session.recorder.stop();
        session.stream?.getTracks().forEach(track => track.stop());
        cancel.hidden = true;
        record.setAttribute('aria-pressed','false');
        record.setAttribute('aria-label', window.t('ui.action.voice'));
        record.querySelector('span').textContent = '';
    }

    cancel.onclick = () => finish();
    window.addEventListener('pagehide', () => finish());
    record.onclick = async () => {
        if (voice) return finish(true);
        const room = current();
        if (!room?.canWrite) return;
        const session = voice = {room};
        try {
            const stream = await navigator.mediaDevices.getUserMedia({audio:true});
            if (session !== voice) return stream.getTracks().forEach(track => track.stop());
            session.stream = stream;
            const mimeType = ['audio/webm','audio/ogg','audio/mp4'].find(v => MediaRecorder.isTypeSupported(v));
            if (!mimeType) throw new Error('Unsupported codec');
            const recorder = session.recorder = new MediaRecorder(stream, {mimeType});
            const parts = [];
            recorder.ondataavailable = e => { if (e.data.size) parts.push(e.data); };
            recorder.onstop = () => {
                if (voice === session) finish();
                if (session.send && parts.length && room === current()) {
                    upload(room, new File(parts, 'voice.' + mimeType.split('/')[1], {type:mimeType}));
                }
            };
            recorder.onerror = () => { if (voice === session) { finish(); fail(room); } };
            recorder.start();
            session.timer = setTimeout(() => {
                if (voice === session) {
                    finish();
                    notice('ui.roomTools.failed');
                }
            }, 300000);
            cancel.hidden = false;
            record.setAttribute('aria-pressed','true');
            record.setAttribute('aria-label',t('stop'));
            record.querySelector('span').textContent = t('stop');
        } catch { if (voice === session) { finish(); fail(room); } }
    };

    let mentionVersion = 0;
    async function mention() {
        const token = ++mentionVersion;
        const room = current();
        const match = field.value.slice(0,field.selectionStart).match(/(?:^|\s)@([\p{L}\p{N}_-]*)$/u);
        suggestions.hidden = true;
        if (!room?.canWrite || !match) return;
        try {
            if (!room.names) {
                room.fetchMembers ||= request(room.base + '/members').finally(() => room.fetchMembers = null);
                room.names = await room.fetchMembers;
            }
            if (token !== mentionVersion || room !== current()) return;
            const users = room.names.filter(p => p.userId !== me && p.username?.toLowerCase().startsWith(match[1].toLowerCase()));
            suggestions.replaceChildren();
            for (const person of users.slice(0, 7)) {
                const item = element('button', 'link', '@' + person.username);
                item.type = 'button';
                item.onclick = () => {
                    field.setRangeText('@' + person.username + ' ', field.selectionStart - match[1].length - 1, field.selectionStart, 'end');
                    field.dispatchEvent(new Event('input'));
                    field.focus();
                };
                suggestions.append(item);
            }
            suggestions.hidden = !suggestions.childElementCount;
        } catch { fail(room); }
    }
    field.addEventListener('input', mention);
    get('roomMention').onclick = () => {
        field.focus();
        const left = field.value.slice(0,field.selectionStart);
        field.setRangeText(left && !/\s$/.test(left) ? ' @' : '@', field.selectionStart, field.selectionEnd, 'end');
        field.dispatchEvent(new Event('input'));
    };

    function grant(room, person) {
        get('roomGrantsLabel').querySelector('span').textContent = person.username;
        const options = [...grants.querySelectorAll('input')];
        for (const option of options) option.checked = person.rights.includes(option.value);
        modal(grants, async () => {
            await request(room.base + '/permissions/' + encodeURIComponent(person.userId),
                json(options.filter(node => node.checked).map(node => node.value)));
            if (room === current()) await showMembers(room, true);
        });
    }

    async function invite(revoke) {
        const room = current();
        const status = get('memberStatus');
        if (!room) return;
        get('createInvite').disabled = get('revokeInvite').disabled = true;
        try {
            const data = await request(room.base + '/invite', {method:revoke ? 'DELETE' : 'POST'});
            if (room !== current() || !get('memberDialog').open) return;
            status.textContent = revoke ? t('revoked') : '';
            if (revoke) return;
            get('inviteQR').src = data.qr;
            get('inviteLink').value = data.link;
            get('copyInvite').textContent = t('copy');
            inviteDialog.showModal();
        } catch { if (room === current()) status.textContent = t('failed'); }
        finally { get('createInvite').disabled = get('revokeInvite').disabled = false; }
    }
    get('createInvite').onclick = () => invite(false);
    get('revokeInvite').onclick = () => invite(true);
    get('copyInvite').onclick = async () => {
        const link = get('inviteLink');
        try { await navigator.clipboard.writeText(link.value); get('copyInvite').textContent = t('copied'); }
        catch { link.focus(); link.select(); }
    };
    inviteDialog.addEventListener('close', () => {
        get('inviteQR').removeAttribute('src');
        get('inviteLink').value = '';
    });

    async function join(room, token) {
        const modal = get('roomJoinDialog'), title = get('roomJoinName'), accept = get('roomJoin');
        const route = '/web/groups/' + room + '/invite/open';
        modal.showModal();
        async function open(join) {
            accept.disabled = true;
            try {
                const info = await request(route, post({token, join}));
                if (!modal.open) return;
                if (info.member) {
                    const page = info.channel ? '/channels' : '/groups';
                    location.replace(page + '?room=' + encodeURIComponent(room));
                } else {
                    title.textContent = info.name;
                    accept.disabled = false;
                }
            } catch { title.textContent = t('expired'); }
        }
        accept.onclick = () => open(true);
        await open(false);
    }
    const invitation = /^#invite=([a-zA-Z0-9_-]+)\.([a-zA-Z0-9_-]{43})$/.exec(location.hash);
    if (invitation) {
        history.replaceState(history.state, '', location.pathname);
        Promise.resolve(window.aphroditeI18nReady).then(() => join(invitation[1], invitation[2]));
    }

    function access(room) {
        get('roomTools').hidden = !room.canWrite;
        if (!room.canWrite) { finish(); clearReply(room); }
        pin.hidden = !room.pin;
        pin.textContent = room.pin ? t('pinned') + ' · ' + room.pin.text : '';
        pin.onclick = room.pin ? () => jump(room, room.pin.id) : null;
    }
    function close() {
        finish();
        current()?.files?.disconnect();
        pendingFile = null;
        mentionVersion++;
        clearReply(current());
        pin.hidden = suggestions.hidden = get('roomTools').hidden = true;
        for (const dialog of [editor, poll, grants, inviteDialog]) dialog.close();
    }
    return {decorate, grant, access, close, clearReply};
};
