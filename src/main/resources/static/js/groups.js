// Group and channel views share one active, paginated conversation.
(() => {
    const { element, button, request, lookup } = window.AphroditePeople;
    const get = id => document.getElementById(id);
    const t = key => window.t(key);
    const me = window.APHRODITE.meId;
    const createDialog = get('newGroupDialog');
    const createForm = get('newGroupForm');
    const index = get('roomIndex');
    const pane = get('roomPane');
    const composer = get('roomComposer');
    const input = get('roomMessage');
    const messages = get('roomMessages');
    const older = get('roomOlder');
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
    let active;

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

    function closeRoom() {
        if (!active) return;
        clearTimeout(active.timer);
        active.controller.abort();
        if (input.value) drafts.set(active.id, input.value);
        else drafts.delete(active.id);
        active.opener.setAttribute('aria-pressed', 'false');
        active = null;
        members.close();
        pane.hidden = true;
        messages.replaceChildren();
    }

    function openRoom(opener) {
        closeRoom();
        const id = opener.dataset.groupId;
        active = {
            id, opener, base: '/web/groups/' + encodeURIComponent(id),
            owner: me === opener.dataset.roomOwner,
            controller: new AbortController(), rows: [], head: [], members: []
        };
        opener.setAttribute('aria-pressed', 'true');
        get('roomTitle').textContent = opener.querySelector('.contact-name').textContent;
        get('roomDescription').textContent = opener.dataset.description;
        get('roomCount').textContent = '';
        get('roomMembers').disabled = true;
        input.value = drafts.get(id) || '';
        composer.querySelector('button').disabled = pending.has(id);
        pane.hidden = false;
        older.hidden = composer.hidden = get('roomReadonly').hidden = true;
        notice('ui.feed.loading');
        load(active);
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
        composer.hidden = !page.canWrite;
        get('roomReadonly').hidden = page.canWrite;
    }

    function bubble(row, authors) {
        const mine = row.from === me;
        const node = element('div', 'bubble ' + (mine ? 'me' : 'other'));
        node.dataset.messageId = row._id;
        if (!mine) node.append(element('strong', 'room-author', authors[row.from] || t('ui.people.former')));
        node.append(element('span', 'room-text', row.message));
        const date = new Date((row.timestamp || '').replace(' ', 'T') + 'Z');
        node.append(element('time', 'meta', Number.isNaN(date.getTime()) ? row.timestamp : dateFormat.format(date)));
        return node;
    }

    function render(room, page, prepend) {
        const scroll = messages.scrollTop;
        const follow = !prepend && messages.scrollHeight - messages.clientHeight - scroll < 48;
        const oldHeight = messages.scrollHeight;
        const incoming = page.items.map(row => ({ row, node: bubble(row, page.authors) }));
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
            messages.replaceChildren(...room.rows.map(item => item.node));
            messages.scrollTop = follow ? messages.scrollHeight : scroll;
        }
        notice(room.rows.length ? null : 'ui.rooms.empty');
    }

    // One projection-only poll for the visible conversation. Sending during
    // an older-page request schedules a head refresh after that request.
    async function load(room, mode = 'head') {
        if (!room || room !== active || room.revoked) return;
        if (room.loading) {
            if (mode === 'head') room.refresh = true;
            return;
        }
        room.loading = true;
        clearTimeout(room.timer);
        older.disabled = true;
        try {
            const options = { signal: room.controller.signal };
            const path = room.base + '/history';
            if (mode === 'check' && room.initialized) {
                const state = await request(path + '?revisions=true', options);
                if (room !== active) return;
                updateAccess(room, state);
                if (state.items.length === room.head.length && state.items.every((item, i) =>
                    room.head[i]._id === item._id && room.head[i].revision === item.revision)) {
                    if (!retry.hidden) notice(room.rows.length ? null : 'ui.rooms.empty');
                    return;
                }
            }
            const cursor = mode === 'older' && room.rows[0]?.row;
            const query = cursor ? '?' + new URLSearchParams({ before: cursor.timestamp, beforeId: cursor._id }) : '';
            const page = await request(path + query, options);
            if (room !== active) return;
            updateAccess(room, page);
            render(room, page, !!cursor);
        } catch (error) {
            if (room !== active) return;
            if ([403, 404].includes(error.status)) {
                room.revoked = true;
                room.controller.abort();
                room.rows = room.head = room.members = [];
                messages.replaceChildren();
                get('roomDescription').textContent = get('roomCount').textContent = '';
                members.close();
                composer.hidden = older.hidden = get('roomReadonly').hidden = true;
                get('roomMembers').disabled = true;
                notice('ui.rooms.unavailable');
            } else notice('ui.error.generic', true);
        } finally {
            room.loading = false;
            if (room === active && !room.revoked) {
                older.disabled = false;
                if (room.refresh) {
                    room.refresh = false;
                    load(room);
                } else if (!document.hidden) {
                    room.timer = setTimeout(() => load(room, 'check'), 6000 + Math.random() * 1500);
                }
            }
        }
    }

    document.addEventListener('visibilitychange', () => {
        if (!active) return;
        if (document.hidden) clearTimeout(active.timer);
        else load(active);
    });
    document.addEventListener('aphrodite-connected', () => load(active, 'check'));
    older.addEventListener('click', () => load(active, 'older'));
    retry.addEventListener('click', () => load(active));

    composer.addEventListener('submit', async e => {
        e.preventDefault();
        const room = active;
        const draft = input.value;
        if (!room || composer.hidden || !draft.trim() || pending.has(room.id)) return;
        pending.add(room.id);
        const submit = composer.querySelector('button');
        submit.disabled = true;
        try {
            await request(room.base + '/send', {
                method: 'POST', body: new URLSearchParams({ message: draft.trim() })
            });
            if (drafts.get(room.id) === draft) drafts.delete(room.id);
            if (room.id === active?.id) {
                if (input.value === draft) input.value = '';
                load(active);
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
        if (!room?.owner || room.saving || room.revoked) return;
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
        }
    }

    async function showMembers(room) {
        const version = room.memberVersion = (room.memberVersion || 0) + 1;
        roster.replaceChildren();
        memberStatus.textContent = '';
        get('memberSearch').hidden = true;
        try {
            const people = await request(room.base + '/members', { signal: room.controller.signal });
            if (room !== active || version !== room.memberVersion || !members.open) return;
            room.members = people;
            get('memberSearch').hidden = !room.owner;
            const rows = people.map(person => {
                const row = element('li', 'roster-row');
                row.dataset.writer = String(person.writer);
                const identity = element('div', 'contact-meta');
                const role = person.owner ? 'owner' : person.writer ? 'writer' : 'reader';
                identity.append(element('strong', 'person-name', person.username || t('ui.people.former')),
                    element('span', 'muted contact-sub', t('ui.rooms.' + role)));
                row.append(identity);
                if (room.owner && !person.owner) {
                    const actions = element('div', 'roster-actions');
                    actions.append(button(person.writer ? 'ui.rooms.revoke' : 'ui.rooms.grant', 'link writer-action',
                        () => changeMember('writers', person.userId, !person.writer)),
                    button('ui.rooms.remove', 'link remove-member', () => changeMember('members', person.userId, false)));
                    row.append(actions);
                }
                return row;
            });
            roster.replaceChildren(...rows);
        } catch {
            if (room === active && version === room.memberVersion) memberStatus.textContent = t('ui.error.generic');
        }
    }

    get('roomMembers').addEventListener('click', () => {
        members.showModal();
        showMembers(active);
    });
    members.addEventListener('close', () => {
        memberName.value = '';
        clearSearch();
        roster.replaceChildren();
    });
    get('memberClose').addEventListener('click', () => members.close());

    const roomId = new URLSearchParams(location.search).get('room');
    if (roomId) {
        const opener = Array.from(index.querySelectorAll('.room-open')).find(btn => btn.dataset.groupId === roomId);
        if (opener) openRoom(opener);
        history.replaceState(history.state, '', location.pathname);
    }
})();
