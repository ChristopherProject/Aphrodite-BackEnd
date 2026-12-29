// Group and channel views share one active, paginated conversation.
(() => {
    const { element, button, request, lookup } = window.AphroditePeople;
    const get = id => document.getElementById(id);
    const t = key => window.t(key);
    const me = window.APHRODITE.meId;
    const createDialog = get('newGroupDialog');
    const createForm = get('newGroupForm');
    const channel = createForm.dataset.isChannel === 'true';
    const legacy = {
        it: 'Prima della cifratura end-to-end',
        ru: 'До сквозного шифрования'
    }[document.documentElement.lang.split(/[_-]/)[0]] || 'Before end-to-end encryption';
    const retryRecipients = {
        it: 'Invio rifiutato. Potrebbero essere cambiati i partecipanti o i dispositivi. Vuoi riprovare con i destinatari aggiornati?',
        ru: 'Сообщение отклонено. Участники или устройства могли измениться. Повторить отправку с обновлённым списком получателей?'
    }[document.documentElement.lang.split(/[_-]/)[0]] || 'Send rejected. Members or devices may have changed. Retry with the updated recipients?';
    const index = get('roomIndex');
    const list = index.querySelector('.contact-list');
    const buttons = new Map(Array.from(list.querySelectorAll('.room-open'), btn => [btn.dataset.groupId, btn]));
    const pane = get('roomPane');
    const composer = get('roomComposer');
    const input = get('roomMessage');
    const messages = get('roomMessages');
    const older = get('roomOlder');
    const latest = get('roomLatest');
    const roomCall = get('roomCall');
    const leave = get('roomLeave');
    const transfer = get('roomTransfer');
    const successor = get('roomSuccessor');
    const confirmLeave = get('leaveConfirm');
    const leavePanel = get('leavePanel');
    const retry = get('roomRetry');
    const status = get('roomStatus');
    const members = get('memberDialog');
    const roster = get('roomRoster');
    const memberStatus = get('memberStatus');
    const memberName = get('memberName');
    const drafts = new Map();
    const pending = new Set();
    const dateFormat = new Intl.DateTimeFormat(document.documentElement.lang.replace('_', '-') || 'it',
        { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
    let active, connected = false, directoryTimer, syncing = false, syncAgain = false;

    const tools = window.AphroditeRoomActions?.({
        current: () => active, refresh: room => load(room), liveEnd, showMembers, notice, textBody,
        jump: (room, id) => openRoom(room.opener, id)
    });

    // Local, editable prompts are offered during check-in and the meeting only.
    // Previewing never calls the server or changes the room's existing draft.
    const ice = get('roomIce'), icePanel = get('roomIcePanel');
    let iceTimer;
    function updateIceDraft() {
        if (!ice || icePanel.hidden) return;
        get('roomIceUse').disabled = !!input.value;
        get('roomIceBusy').hidden = !input.value;
    }
    function updateIce() {
        if (!ice) return false;
        clearTimeout(iceTimer);
        const data = active?.opener.dataset;
        const start = Number(data?.meetingStart), end = Number(data?.meetingEnd);
        const now = Date.now(), opens = start - 15 * 60000;
        const eligible = !channel && active?.canWrite && data.meetingCancelled !== 'true'
            && start > 0 && start < end && now < end;
        const boundary = now < opens ? opens : end;
        // Longer waits are handled by the normal directory reconciliation.
        if (eligible && boundary - now <= 86400000) iceTimer = setTimeout(updateIce, boundary - now);
        const key = eligible && now >= opens && data.meetingTopic
            ? 'ui.garden.ice.' + data.meetingTopic + '.' + (active.iceIndex || 0) : '';
        const text = key && t(key);
        ice.hidden = !text || text === key;
        if (ice.hidden) icePanel.hidden = true;
        ice.setAttribute('aria-expanded', String(!icePanel.hidden));
        const preview = get('roomIceText');
        const prompt = icePanel.hidden ? '' : text;
        if (preview.textContent !== prompt) preview.textContent = prompt;
        updateIceDraft();
        return !ice.hidden;
    }
    if (ice) {
        ice.addEventListener('click', () => {
            icePanel.hidden = !icePanel.hidden;
            if (updateIce() && !icePanel.hidden) get('roomIceNext').focus();
        });
        get('roomIceNext').addEventListener('click', () => {
            if (icePanel.hidden || !active) return;
            active.iceIndex = ((active.iceIndex || 0) + 1) % 3;
            updateIce();
        });
        get('roomIceUse').addEventListener('click', () => {
            if (icePanel.hidden || !updateIce() || input.value) return;
            input.value = get('roomIceText').textContent;
            icePanel.hidden = true;
            updateIce();
            input.dispatchEvent(new Event('input', {bubbles:true}));
            input.focus();
        });
        input.addEventListener('input', updateIceDraft);
        document.addEventListener('i18n-ready', updateIce, {once:true});
    }

    get('newGroupBtn').addEventListener('click', () => createDialog.showModal());
    get('newGroupCancel').addEventListener('click', () => createDialog.close());
    createForm.addEventListener('submit', async e => {
        e.preventDefault();
        const submit = createForm.querySelector('button[type=submit]');
        if (submit.disabled || !createForm.elements.namedItem('name').value.trim()) return;
        submit.disabled = true;
        get('newGroupError').textContent = '';
        try {
            const data = await request('/web/groups', { method: 'POST', body: new URLSearchParams(new FormData(createForm)) });
            location.assign(location.pathname + '?room=' + encodeURIComponent(data.group_id));
        } catch {
            get('newGroupError').textContent = t('ui.error.generic');
            submit.disabled = false;
        }
    });

    function notice(key, failed = false) {
        status.dataset.key = key || '';
        status.textContent = key ? t(key) : '';
        status.hidden = !key;
        retry.hidden = !failed;
    }

    document.addEventListener('i18n-ready', () => {
        if (status.dataset.key) status.textContent = t(status.dataset.key);
    }, { once: true });

    function closeRoom(forget = false) {
        if (!active) return;
        clearTimeout(active.timer);
        clearTimeout(active.live);
        active.controller.abort();
        tools?.close();
        if (!forget && input.value) drafts.set(active.id, input.value);
        else drafts.delete(active.id);
        active.opener.setAttribute('aria-pressed', 'false');
        roomCall.hidden = true;
        delete roomCall.dataset.roomId;
        active = null;
        updateIce();
        members.close();
        pane.hidden = true;
        messages.replaceChildren();
        input.value = '';
        get('roomTitle').textContent = get('roomDescription').textContent = '';
    }

    function openRoom(opener, focusId) {
        closeRoom();
        if (get('e2eeStatus')) get('e2eeStatus').hidden = true;
        const id = opener.dataset.groupId;
        active = {
            id, opener, focusId, channel, base: '/web/groups/' + encodeURIComponent(id),
            owner: me === opener.dataset.roomOwner, meeting: !!opener.dataset.meetingStart, club: !!opener.dataset.clubTopic,
            controller: new AbortController(), rows: [], head: [], members: []
        };
        const meeting = get('roomGarden');
        if (meeting && active.club) {
            meeting.hidden = false;
            meeting.textContent = t('ui.garden.clubs');
            meeting.href = '/garden?view=clubs&club=' + encodeURIComponent(id) + '#gardenClubs';
        } else if (meeting) {
            meeting.textContent = t('ui.garden.meetingLink');
            meeting.hidden = !active.meeting || Number(opener.dataset.meetingStart) < Date.now() - 30 * 86400000;
            if (!meeting.hidden) meeting.href = '/garden?event=' + encodeURIComponent(id);
            else meeting.removeAttribute('href');
        }
        opener.setAttribute('aria-pressed', 'true');
        opener.querySelector('.room-dot').hidden = true;
        get('roomTitle').textContent = opener.querySelector('.contact-name').textContent;
        get('roomDescription').textContent = opener.dataset.description;
        get('roomCount').textContent = '';
        get('roomMembers').disabled = true;
        input.value = drafts.get(id) || '';
        window.AphroditeLocal?.bind(input, 'room:' + id);
        composer.querySelector('button').disabled = pending.has(id);
        pane.hidden = false;
        latest.classList.remove('room-unread');
        latest.hidden = older.hidden = composer.hidden = get('roomReadonly').hidden = true;
        notice('ui.feed.loading');
        load(active);
    }

    function removeFromList(id) {
        if (active?.id === id) closeRoom(true);
        drafts.delete(id);
        window.AphroditeLocal?.forget('room:' + id);
        buttons.get(id)?.closest('li').remove();
        buttons.delete(id);
        index.querySelector('.list-empty').hidden = buttons.size > 0;
    }

    function updateDirectory(rows) {
        const remaining = new Set(buttons.keys());
        for (const row of rows) {
            const id = row.group_id;
            remaining.delete(id);
            let opener = buttons.get(id);
            if (!opener) {
                const item = get('roomTemplate').content.firstElementChild.cloneNode(true);
                opener = item.querySelector('.room-open');
                opener.dataset.groupId = id;
                buttons.set(id, opener);
                list.prepend(item);
            }
            opener.dataset.clubTopic = row.club_topic || '';
            opener.dataset.meetingStart = row.meeting_start || '';
            opener.dataset.meetingEnd = row.meeting_end || '';
            opener.dataset.meetingTopic = row.meeting_topic || '';
            opener.dataset.meetingCancelled = String(row.meeting_cancelled === true);
            opener.dataset.description = row.description || '';
            opener.dataset.roomOwner = row.owner_id;
            opener.querySelector('.contact-name').textContent = row.name;
            opener.querySelector('.room-count').textContent = row.member_count;
            if (active?.id === id) {
                updateIce();
                const owner = row.owner_id === me;
                if (active.owner !== owner) {
                    active.owner = owner;
                    if (members.open && !active.saving) {
                        leavePanel.hidden = true;
                        showMembers(active);
                    }
                }
                get('roomTitle').textContent = row.name;
                get('roomDescription').textContent = row.description || '';
                get('roomCount').textContent = opener.querySelector('.contact-sub').textContent;
            }
        }
        for (const id of remaining) removeFromList(id);
        index.querySelector('.list-empty').hidden = buttons.size > 0;
    }

    function scheduleDirectory(delay = 100) {
        clearTimeout(directoryTimer);
        if (syncing) syncAgain = true;
        else if (!document.hidden) directoryTimer = setTimeout(syncDirectory, delay);
    }

    async function syncDirectory() {
        syncing = true;
        try {
            const rows = await request('/web/groups?channel=' + channel);
            if (!syncAgain) updateDirectory(rows);
        } catch { /* Leave the last successful index intact until reconciliation. */ }
        finally {
            syncing = false;
            scheduleDirectory(syncAgain ? 100 : 60000 + Math.random() * 5000);
            syncAgain = false;
        }
    }

    index.addEventListener('click', e => {
        const opener = e.target.closest('.room-open');
        if (opener) openRoom(opener);
    });
    get('roomBack').addEventListener('click', () => {
        const opener = active.opener;
        closeRoom();
        opener.focus();
    });
    function updateAccess(room, page) {
        room.opener.querySelector('.room-count').textContent = page.memberCount;
        get('roomCount').textContent = room.opener.querySelector('.contact-sub').textContent;
        get('roomMembers').disabled = false;
        if (!channel && roomCall.dataset.roomId !== room.id) {
            roomCall.dataset.roomId = room.id;
            roomCall.hidden = false;
        }
        composer.hidden = !page.canWrite;
        if (room.canWrite !== page.canWrite || room.rights?.join() !== page.rights?.join() || room.pin?.id !== page.pin?.id) {
            room.permissionsChanged = true;
        }
        room.canWrite = page.canWrite;
        room.rights = page.rights || [];
        room.pin = page.pin;
        tools?.access(room);
        updateIce();
        get('roomReadonly').hidden = page.canWrite;
    }

    function bubble(row, authors) {
        const mine = row.from === me;
        const node = element('div', 'bubble ' + (mine ? 'me' : 'other'));
        node.dataset.messageId = row._id;
        if (!mine) node.append(element('strong', 'room-author', authors[row.from] || t('ui.people.former')));
        if (tools) tools.decorate(active, row, node);
        else node.append(element('span', 'room-text', row.message));
        if (!channel && !row.encrypted && !row.locked) {
            node.append(element('small', 'room-edited room-legacy', ' · ' + legacy));
        }
        const date = new Date((row.timestamp || '').replace(' ', 'T') + 'Z');
        node.append(element('time', 'meta', Number.isNaN(date.getTime()) ? row.timestamp : dateFormat.format(date)));
        if (!mine) {
            const report = element('button', 'flag-content', t('ui.action.report'));
            report.type = 'button';
            report.dataset.reportKind = 'room';
            report.dataset.reportId = row._id;
            report.dataset.reportContext = active.id;
            if (row.encrypted && !row.locked && !row.file && !row.expires_at)
                report.addEventListener('click', event => { event.reportText = row.message; });
            node.append(report);
        }
        return node;
    }

    function archive(room, page, replace) {
        window.AphroditeLocal?.remember('room:' + room.id, get('roomTitle').textContent,
            page.items.filter(m => !m.locked).map(m => ({
                id: m._id, from: page.authors[m.from] || t('ui.people.former'), text: m.message, time: m.timestamp
            })),
            replace);
    }
    document.addEventListener('save-offline', () => {
        if (active?.latestPage) archive(active, active.latestPage, true);
    });

    function render(room, page, prepend) {
        const scroll = messages.scrollTop;
        const follow = !prepend && messages.scrollHeight - messages.clientHeight - scroll < 48;
        const oldHeight = messages.scrollHeight;
        const previous = new Map(room.rows.map(item => [item.row._id, item]));
        const incoming = page.items.map(row => {
            const item = previous.get(row._id);
            if (item?.row.file && item.row.locked === row.locked &&
                    item.row.revision === row.revision && !room.permissionsChanged) return item;
            return { row, node: bubble(row, page.authors) };
        });
        room.permissionsChanged = false;
        const head = !prepend && !room.focusId;
        if (head) room.latestPage = page;
        archive(room, page, head);
        if (prepend) {
            messages.prepend(...incoming.map(item => item.node));
            room.rows.unshift(...incoming);
            older.hidden = !page.hasMore;
            messages.scrollTop = scroll + messages.scrollHeight - oldHeight;
        } else {
            // Keep existing older pages if the refreshed head overlaps them.
            // A longer absence starts a new window, so there is never a gap.
            const first = page.items[0];
            const ids = new Set(page.items.map(row => row._id));
            const overlap = page.hasMore && room.rows.some(item => ids.has(item.row._id));
            const keep = overlap ? room.rows.filter(({ row }) => row.timestamp < first.timestamp ||
                row.timestamp === first.timestamp && row._id < first._id) : [];
            if (!overlap) older.hidden = !page.hasMore;
            room.rows = keep.concat(incoming);
            room.head = page.items;
            room.initialized = true;
            const nodes = room.rows.map(item => item.node);
            if (tools && previous.size) {
                // Keep media elements attached while chat updates arrive so playback continues.
                const live = new Set(nodes);
                for (const child of [...messages.children]) if (!live.has(child)) child.remove();
                nodes.forEach((node, i) => {
                    if (messages.children[i] !== node) messages.insertBefore(node, messages.children[i] || null);
                });
            } else messages.replaceChildren(...nodes);
            messages.scrollTop = follow ? messages.scrollHeight : scroll;
        }
        notice(room.rows.length ? null : 'ui.rooms.empty');
    }

    async function readPage(room, path, options, revisions = false) {
        const page = await request(path, options);
        if (room.channel || room !== active) return page;
        // A pin can be outside the current page or accompany a revision-only refresh.
        if (!revisions) page.items = await window.ChatE2EE.rows('group', room.id, page.items);
        if (page.pin) {
            const {id, from, text} = page.pin;
            const [pin] = await window.ChatE2EE.rows('group', room.id, [{_id:id, from, message:text}]);
            const label = pin.encrypted || pin.locked ? '' : legacy + ' · ';
            page.pin = {id, text:label + pin.message.slice(0, 180)};
        }
        return page;
    }

    // SSE drives normal updates. The revision-only read catches dropped frames after a bus outage.
    async function load(room, mode = 'head') {
        if (!room || room !== active) return;
        if (room.loading) {
            if (mode === 'head') room.refresh = true;
            return;
        }
        room.loading = true;
        clearTimeout(room.timer);
        older.disabled = latest.disabled = true;
        try {
            const options = { signal: room.controller.signal };
            const path = room.base + '/history';
            if (mode !== 'older' && room.initialized && (mode === 'check' || room.focusId)) {
                const state = await readPage(room, path + '?revisions=true', options, true);
                if (room !== active) return;
                updateAccess(room, state);
                // Keep search results anchored until the reader returns to the live end.
                if (room.focusId && !room.forceFocus) return;
                room.forceFocus = false;
                if (!room.focusId && !room.permissionsChanged && state.items.length === room.head.length && state.items.every((item, i) =>
                    room.head[i]._id === item._id && room.head[i].revision === item.revision)) {
                    if (!retry.hidden) notice(room.rows.length ? null : 'ui.rooms.empty');
                    return;
                }
            }
            const cursor = mode === 'older' && room.rows[0]?.row;
            const query = cursor ? '?' + new URLSearchParams({ before: cursor.timestamp, beforeId: cursor._id })
                : room.focusId ? '?' + new URLSearchParams({ messageId: room.focusId }) : '';
            const page = await readPage(room, path + query, options);
            if (room !== active) return;
            updateAccess(room, page);
            render(room, page, !!cursor);
            if (room.focusId && !cursor) {
                latest.hidden = false;
                const hit = room.rows.find(({ row }) => row._id === room.focusId);
                if (hit) {
                    hit.node.classList.add('room-match');
                    hit.node.scrollIntoView({ block: 'center' });
                } else notice('ui.rooms.missing');
            }
            if (room.follow && !cursor) {
                messages.scrollTop = messages.scrollHeight;
                room.follow = false;
            }
        } catch (error) {
            if (room !== active) return;
            if ([403, 404].includes(error.status)) {
                removeFromList(room.id);
                scheduleDirectory();
            } else notice('ui.error.generic', true);
        } finally {
            room.loading = false;
            if (room === active) {
                older.disabled = latest.disabled = false;
                if (room.refresh) {
                    room.refresh = false;
                    load(room);
                } else if (!document.hidden) {
                    const delay = connected ? 25000 : 6000;
                    room.timer = setTimeout(() => load(room, 'check'), delay + Math.random() * 1500);
                }
            }
        }
    }

    function liveEnd(room) {
        if (room.focusId) {
            room.focusId = null;
            room.rows = [];
            room.initialized = false;
            latest.hidden = true;
        }
        room.follow = true;
        load(room);
    }

    document.addEventListener('aphrodite-room-changed', ({ detail }) => {
        if (!detail?.room_id) return;
        if (detail.roster) scheduleDirectory();
        const room = active;
        if (!room || room.id !== detail.room_id) {
            const opener = buttons.get(detail.room_id);
            if (opener && !detail.roster) {
                opener.querySelector('.room-dot').hidden = false;
                list.prepend(opener.closest('li'));
            }
            return;
        }
        if (room.focusId && !detail.roster) {
            latest.classList.add('room-unread');
            if (tools) room.forceFocus = true;
        }
        if (detail.roster) room.names = null;
        if (detail.roster && members.open && !room.saving) showMembers(room, true);
        if (room.live || (!detail.roster && document.hidden)) return;
        // Coalesce bursts without postponing delivery during an active conversation.
        room.live = setTimeout(() => {
            room.live = null;
            load(room);
        }, 90);
    });

    function reconcile() {
        scheduleDirectory();
        if (!active) return;
        if (document.hidden) clearTimeout(active.timer);
        else {
            load(active, 'check');
            if (members.open && !active.saving) showMembers(active, true);
        }
    }

    document.addEventListener('visibilitychange', reconcile);
    document.addEventListener('chat-history-restored', () => {
        if (channel || !active) return;
        active.forceFocus = !!active.focusId;
        load(active);
    });
    document.addEventListener('aphrodite-connected', () => {
        connected = true;
        reconcile();
    });
    document.addEventListener('aphrodite-disconnected', () => {
        connected = false;
        reconcile();
    });
    older.addEventListener('click', () => load(active, 'older'));
    latest.addEventListener('click', () => liveEnd(active));
    retry.addEventListener('click', () => load(active));
    scheduleDirectory(60000);

    function mentions(text) {
        const handles = new Set();
        for (const match of text.matchAll(/(?<![\p{L}\p{N}_@])@([\p{L}\p{N}_-]{1,64})(?![\p{L}\p{N}_-])/gu)) {
            handles.add(match[1]);
            if (handles.size === 20) break;
        }
        return handles;
    }

    async function textBody(room, draft, reply, previous = '') {
        const text = draft.trim();
        if (!text || text.length > 4096) throw new Error('Invalid message');
        const body = new URLSearchParams();
        if (reply) body.set('replyTo', reply._id);
        if (room.channel) {
            body.set('message', text);
            return body;
        }
        // Keep the original encrypted quote addressed to its original members.
        // Only legacy rows need a local excerpt in the new payload.
        const payload = {text};
        if (reply && !reply.encrypted) payload.quote = reply.message.slice(0, 180);
        const message = await window.ChatE2EE.seal('group', room.id, payload);
        body.set('message', message);
        const handles = mentions(text);
        for (const old of mentions(previous)) handles.delete(old);
        if (handles.size) {
            const roster = await request(room.base + '/members', {signal:room.controller.signal});
            for (const member of roster) {
                if (member.userId !== me && handles.has(member.username)) body.append('mentions', member.userId);
            }
        }
        return body;
    }

    composer.addEventListener('submit', async e => {
        e.preventDefault();
        const room = active;
        const draft = input.value;
        if (!room || composer.hidden || !draft.trim() || pending.has(room.id)) return;
        pending.add(room.id);
        const submit = composer.querySelector('button');
        submit.disabled = true;
        try {
            const reply = room.reply;
            const body = await textBody(room, draft, reply);
            if (room !== active) return;
            try {
                await request(room.base + '/send', {method:'POST', body});
            } catch (error) {
                // A 409 rejects the envelope before persistence. A lost response could
                // mean the message was saved, so never retry other errors implicitly.
                const unchanged = () => room === active && room.canWrite && input.value === draft && room.reply === reply;
                if (room.channel || error.status !== 409 || !unchanged() || !window.confirm(retryRecipients)) throw error;
                const fresh = await textBody(room, draft, reply);
                if (!unchanged()) throw error;
                await request(room.base + '/send', {method:'POST', body:fresh});
            }
            if (drafts.get(room.id) === draft) drafts.delete(room.id);
            if (room.id === active?.id ? input.value === draft : !drafts.has(room.id)) {
                window.AphroditeLocal?.clear('room:' + room.id, draft);
            }
            if (room.id === active?.id) {
                if (input.value === draft) input.value = '';
                updateIceDraft();
                if (active.reply === reply) tools?.clearReply(active);
                liveEnd(active);
                input.focus();
            }
        } catch {
            if (room.id === active?.id) notice('ui.chat.send_failed');
        } finally {
            pending.delete(room.id);
            if (room.id === active?.id) submit.disabled = false;
        }
    });

    const clearSearch = lookup(memberName, get('memberFind'), get('memberMatch'), (row, user) => {
        if (active.members.some(person => person.userId === user.user_id)) {
            row.append(element('span', 'muted', t('ui.rooms.joined')));
        } else {
            row.append(button('ui.rooms.join', 'primary', () => changeMember('members', user.user_id, true)));
        }
    });

    async function changeMember(action, id, add) {
        const room = active;
        if (!room || room.saving) return;
        room.saving = true;
        memberStatus.textContent = '';
        const controls = members.querySelectorAll('button:not(#memberClose)');
        controls.forEach(btn => btn.disabled = true);
        try {
            await request(room.base + '/' + action + '/' + encodeURIComponent(id), {
                method: add ? 'POST' : 'DELETE'
            });
            if (room !== active) return;
            memberName.value = '';
            clearSearch();
            load(room);
            if (members.open) await showMembers(room);
        } catch {
            if (room === active) memberStatus.textContent = t('ui.error.generic');
        } finally {
            room.saving = false;
            controls.forEach(btn => btn.disabled = false);
            get('memberFind').disabled = !memberName.value.trim();
            if (room === active && members.open) updateLeave(room);
        }
    }

    async function showMembers(room, refresh = false) {
        const version = room.memberVersion = (room.memberVersion || 0) + 1;
        if (!refresh) {
            roster.replaceChildren();
            memberStatus.textContent = '';
            get('memberSearch').hidden = get('roomInvites').hidden = leave.hidden = transfer.hidden = get('roomNeedMember').hidden = true;
        }
        try {
            const people = await request(room.base + '/members', { signal: room.controller.signal });
            if (room !== active || version !== room.memberVersion || !members.open) return;
            // The roster can arrive before the directory event promoting this member.
            const owner = people.some(person => person.userId === me && person.owner);
            if (room.owner !== owner) leavePanel.hidden = true;
            room.owner = owner;
            room.rights = people.find(person => person.userId === me)?.rights || [];
            room.members = people;
            updateLeave(room);
            const rows = people.map(person => {
                const row = element('li', 'roster-row');
                row.dataset.writer = String(person.writer);
                const identity = element('div', 'contact-meta');
                const role = person.owner ? 'owner' : person.writer ? 'writer' : 'reader';
                identity.append(element('strong', 'person-name', person.username || t('ui.people.former')),
                    element('span', 'muted contact-sub', (person.rights?.length && !person.owner ?
                        t('ui.roomTools.admin') + ' · ' : '') + t('ui.rooms.' + role)));
                row.append(identity);
                if (!person.owner && (room.owner || !person.rights?.length)) {
                    const actions = element('div', 'roster-actions');
                    if (room.owner || room.rights.includes('writers')) {
                        actions.append(button(person.writer ? 'ui.rooms.revoke' : 'ui.rooms.grant', 'link writer-action',
                            () => changeMember('writers', person.userId, !person.writer)));
                    }
                    if (room.owner || room.rights.includes('members')) {
                        actions.append(button('ui.rooms.remove', 'link remove-member', () => changeMember('members', person.userId, false)));
                    }
                    if (room.owner && tools) actions.append(button('ui.roomTools.grants', 'link room-grants',
                        () => tools.grant(room, person)));
                    row.append(actions);
                }
                return row;
            });
            roster.replaceChildren(...rows);
        } catch {
            if (room === active && version === room.memberVersion) memberStatus.textContent = t('ui.error.generic');
        }
    }

    function eligible(person) {
        return person.userId !== me && !person.owner && person.username;
    }

    function updateLeave(room) {
        const choices = room.owner ? room.members.filter(eligible) : [];
        if (room.owner && !choices.length) leavePanel.hidden = true;
        leave.hidden = room.owner || !leavePanel.hidden;
        transfer.hidden = !room.owner || !leavePanel.hidden;
        transfer.disabled = !choices.length || !!room.saving;
        get('roomNeedMember').hidden = !room.owner || !!choices.length;
        get('memberSearch').hidden = room.meeting || room.club || !(room.owner || room.rights.includes('invite')) || !leavePanel.hidden;
        get('roomInvites').hidden = get('memberSearch').hidden;
        roster.hidden = !leavePanel.hidden;
        get('transferPanel').hidden = get('transferLabel').hidden = !room.owner;
        get('leaveLabel').hidden = room.owner;
        if (room.owner && !leavePanel.hidden) {
            const previous = successor.value;
            const empty = element('option', '', t('ui.rooms.chooseMember'));
            empty.value = '';
            successor.replaceChildren(empty, ...choices.map(person => {
                const option = element('option', '', person.username);
                option.value = person.userId;
                return option;
            }));
            successor.value = choices.some(person => person.userId === previous) ? previous : '';
        } else successor.replaceChildren();
        confirmLeave.disabled = !!room.saving || (room.owner && !successor.value);
    }

    function beginLeave() {
        if (!active || active.saving) return;
        memberStatus.textContent = '';
        successor.value = '';
        leavePanel.hidden = false;
        updateLeave(active);
        (active.owner ? successor : get('leaveCancel')).focus();
    }
    leave.addEventListener('click', beginLeave);
    transfer.addEventListener('click', beginLeave);
    successor.addEventListener('change', () => {
        confirmLeave.disabled = !successor.value || !!active?.saving;
    });
    get('leaveCancel').addEventListener('click', () => {
        leavePanel.hidden = true;
        updateLeave(active);
        (active.owner ? transfer : leave).focus();
    });
    confirmLeave.addEventListener('click', async () => {
        const room = active;
        if (!room || room.saving || leavePanel.hidden) return;
        const next = successor.value;
        if (room.owner && !room.members.some(person => eligible(person) && person.userId === next)) return;
        const query = room.owner ? '?successor=' + encodeURIComponent(next) : '';
        room.saving = true;
        confirmLeave.disabled = successor.disabled = get('leaveCancel').disabled = true;
        try {
            await request(room.base + '/membership' + query, { method: 'DELETE' });
            removeFromList(room.id);
            scheduleDirectory();
        } catch {
            if (room === active && members.open) {
                memberStatus.textContent = t('ui.error.generic');
                await showMembers(room, true);
            }
            scheduleDirectory();
        } finally {
            room.saving = false;
            successor.disabled = get('leaveCancel').disabled = false;
            if (room === active && members.open) updateLeave(room);
        }
    });
    get('roomMembers').addEventListener('click', () => {
        leavePanel.hidden = leave.hidden = true;
        members.showModal();
        showMembers(active);
    });
    members.addEventListener('close', () => {
        memberName.value = '';
        clearSearch();
        roster.replaceChildren();
    });
    get('memberClose').addEventListener('click', () => members.close());

    const params = new URLSearchParams(location.search);
    const roomId = params.get('room');
    if (roomId) {
        const opener = buttons.get(roomId);
        if (opener) openRoom(opener, params.get('messageId'));
        history.replaceState(history.state, '', location.pathname);
    }
})();
