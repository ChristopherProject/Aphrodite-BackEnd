// Scheduled and pending messages never appear in the received history.
window.ChatTools = (() => {
    const byId = id => document.getElementById(id);
    const t = key => window.t('ui.direct.' + key);
    const me = window.APHRODITE.meId;
    const contacts = new Map(Array.from(document.querySelectorAll('#chatList .contact'), el => [el.dataset.userId, el]));
    const tray = byId('pendingTexts');
    const plans = new Map();
    const planner = byId('planDialog');
    const dateField = byId('sendAt');
    const lifetime = byId('lifetime');
    const planButton = byId('planBtn');
    const planLabel = byId('sendPlan');
    const date = value => new Date(value).toLocaleString(document.documentElement.lang.replace('_', '-') || 'it');
    const route = id => '/web/chat/' + encodeURIComponent(id);
    let active;
    let history;
    let scheduled = [];
    let snapshot = 0;
    let refreshTimer;
    let nextDue;
    let renderCount = 0;

    function issue(key = 'failed') {
        byId('chatStatus').textContent = t(key);
        byId('chatStatus').hidden = false;
    }
    function button(text, fn) {
        const node = document.createElement('button');
        node.type = 'button';
        node.className = 'link';
        node.textContent = text;
        node.addEventListener('click', fn);
        return node;
    }
    document.querySelectorAll('.chat-dialog [data-close]').forEach(node =>
        node.addEventListener('click', () => node.closest('dialog').close()));

    function displayPlan() {
        const plan = plans.get(active);
        planButton.hidden = !history;
        planLabel.hidden = !history || !plan;
        planButton.setAttribute('aria-pressed', !planLabel.hidden);
        if (!plan || !history) return;
        const details = [];
        if (plan.sendAt) details.push(t('scheduled') + ' · ' + date(plan.sendAt));
        if (plan.ttlSeconds) {
            const option = [...lifetime.options].find(opt => Number(opt.value) === plan.ttlSeconds);
            details.push(t('expire') + ' · ' + option.textContent);
        }
        planLabel.textContent = details.join('  /  ');
    }
    function openPlanner() {
        if (!history) return;
        const plan = plans.get(active);
        dateField.value = plan?.local || '';
        dateField.setCustomValidity('');
        lifetime.value = String(plan?.ttlSeconds || 0);
        planner.showModal();
    }
    planButton.addEventListener('click', openPlanner);
    planLabel.addEventListener('click', openPlanner);
    dateField.addEventListener('input', () => dateField.setCustomValidity(''));
    planner.querySelector('form').addEventListener('reset', () => {
        plans.delete(active);
        displayPlan();
        planner.close();
    });
    planner.querySelector('form').addEventListener('submit', event => {
        event.preventDefault();
        const local = dateField.value;
        const sendAt = local ? new Date(local).getTime() : null;
        const ttlSeconds = Number(lifetime.value);
        if (local && (!Number.isFinite(sendAt) || sendAt <= Date.now() || sendAt > Date.now() + 365 * 86400000)) {
            dateField.setCustomValidity(t('past'));
            dateField.reportValidity();
            return;
        }
        if (sendAt || ttlSeconds) plans.set(active, { local, sendAt, ttlSeconds });
        else plans.delete(active);
        displayPlan();
        planner.close();
        byId('messageInput').focus();
    });

    const channel = window.BroadcastChannel ? new BroadcastChannel('direct-delivery-' + me) : null;
    const queue = new window.DirectOutbox(me, (item, result) => {
        if (result?.message_id) {
            if (item.peer === active) history?.update(result.message_id, true);
            window.DirectPanel.schedule(item.peer);
        }
        if (result?.status === 'scheduled') refresh();
        channel?.postMessage({refresh: result?.status === 'scheduled'});
        renderTray();
    });
    channel?.addEventListener('message', ({data}) => {
        renderTray();
        if (data.refresh) refresh();
    });

    async function send(peer, text, replyTo, quote) {
        const plan = plans.get(peer);
        if (plan?.sendAt && plan.sendAt <= Date.now()) {
            issue('past');
            openPlanner();
            return false;
        }
        await queue.put(peer, text, replyTo, plan, quote);
        if (plans.get(peer) === plan) plans.delete(peer);
        displayPlan();
        return true;
    }

    async function cancel(item) {
        const id = active;
        try {
            const res = await fetch(route(id) + '/scheduled/' + encodeURIComponent(item.clientId), {method: 'DELETE'});
            if (!res.ok || !(await res.json()).ok) throw new Error('Already processed');
            channel?.postMessage({refresh: true});
        } catch { if (id === active) issue(); }
        refresh();
    }
    async function renderTray() {
        const token = ++renderCount;
        const local = await queue.list().catch(() => []);
        if (token !== renderCount) return;
        const view = document.createDocumentFragment();
        if (history) {
            for (const item of local.filter(item => item.peer === active)) {
                if (scheduled.some(entry => entry.clientId === item.clientId)) continue;
                const line = document.createElement('div');
                line.className = item.failed ? 'delivery-error' : 'queued-text';
                const title = document.createElement('span');
                title.textContent = (item.reason || t(item.failed ? 'rejected' : 'waiting')) + ' · ' + item.message;
                line.append(title);
                if (item.failed) {
                    line.append(button(t('recover'), async () => {
                        const field = byId('messageInput');
                        if (field.value) return field.focus();
                        field.value = item.message;
                        field.focus();
                        await queue.discard(item.clientId);
                    }));
                } else line.append(button(t('retry'), () => queue.drain()));
                if (item.failed || !navigator.onLine) {
                    line.append(button(window.t('ui.action.delete'), () => queue.discard(item.clientId)));
                }
                view.append(line);
            }
            for (const item of scheduled) {
                const line = document.createElement('div');
                line.className = 'scheduled-text';
                const title = document.createElement('span');
                const label = item.status === 'failed' ? t('rejected') : item.status === 'sending' ? t('sending') : t('scheduled');
                title.textContent = [label, date(item.sendAt), item.message].filter(Boolean).join(' · ');
                line.append(title);
                if (item.status !== 'sending') {
                    line.append(button(window.t(item.status === 'failed' ? 'ui.action.delete' : 'ui.action.cancel'), () => cancel(item)));
                }
                view.append(line);
            }
        }
        tray.replaceChildren(view);
        tray.hidden = !tray.childElementCount;
        for (const [peer, el] of contacts) {
            el.classList.toggle('has-queue', local.some(item => item.peer === peer));
        }
    }

    function refresh() {
        clearTimeout(refreshTimer);
        refreshTimer = setTimeout(loadScheduled, 80);
    }
    async function loadScheduled() {
        if (!history || !navigator.onLine || document.hidden) return;
        const token = ++snapshot;
        try {
            const peer = active;
            const res = await fetch(route(peer) + '/scheduled', {cache: 'no-store'});
            if (!res.ok) return;
            const rows = await window.ChatE2EE.rows('direct', peer, (await res.json())
                .map(item => ({...item, from: me, to: peer})));
            if (token !== snapshot) return;
            scheduled = rows;
            renderTray();
            clearTimeout(nextDue);
            const first = rows.find(row => row.status !== 'failed');
            if (first) nextDue = setTimeout(refresh, Math.min(2147483647, Math.max(3000, first.sendAt - Date.now() + 2000)));
        } catch { /* Reconcile after the next reconnect. */ }
    }
    function select(id, owner) {
        active = id;
        history = owner;
        scheduled = [];
        snapshot++;
        clearTimeout(nextDue);
        tray.hidden = true;
        tray.replaceChildren();
        displayPlan();
        renderTray();
        if (history) refresh();
    }
    function resume() {
        queue.drain();
        refresh();
        loadFolders();
    }
    window.addEventListener('online', resume);
    window.addEventListener('offline', renderTray);
    document.addEventListener('aphrodite-message-changed', ({detail}) => {
        if (scheduled.length && detail.from === me && detail.to === active) refresh();
    });
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) resume();
    });

    // Folder definitions live on the account. The selected filter belongs to the current view.
    const tabs = byId('folderTabs');
    const folderDialog = byId('folderDialog');
    const picker = byId('folderPicker');
    const name = byId('folderName');
    const members = byId('folderMembers');
    const remove = byId('deleteFolder');
    const feedback = folderDialog.querySelector('[role=alert]');
    let state = null;
    let editing;
    let version = 0;
    async function loadFolders() {
        const token = ++version;
        try {
            const response = await fetch('/web/chat/folders', {cache: 'no-store'});
            if (!response.ok) return;
            const data = await response.json();
            if (version === token) renderFolders(data);
        } catch { /* Preserve existing filters offline. */ }
    }
    function renderFolders(data) {
        const selected = tabs.querySelector('[aria-pressed=true]')?.dataset.folder;
        state = data;
        tabs.replaceChildren();
        tabs.hidden = !data.folders.length;
        for (const folder of data.folders) {
            const tab = button(folder.name, () => {
                if (tab.getAttribute('aria-pressed') === 'true') window.inbox.chooseFilter('all');
                else window.inbox.chooseFilter(folder.id, new Set(folder.peers));
            });
            tab.className = 'folder-tab';
            tab.dataset.folder = folder.id;
            tab.setAttribute('aria-pressed', false);
            tabs.append(tab);
        }
        if (selected) {
            const current = state.folders.find(f => f.id === selected);
            if (current) window.inbox.chooseFilter(current.id, new Set(current.peers));
            else window.inbox.chooseFilter('all');
        }
    }
    function editFolder() {
        const current = editing.folders.find(f => f.id === picker.value);
        remove.hidden = !current;
        name.value = current?.name || '';
        const selected = new Set(current?.peers || []);
        members.replaceChildren();
        for (const [peer, el] of contacts) {
            const label = document.createElement('label');
            const checkbox = document.createElement('input');
            checkbox.type = 'checkbox';
            checkbox.value = peer;
            checkbox.checked = selected.has(peer);
            label.append(checkbox, el.dataset.username);
            members.append(label);
        }
    }
    function startEditing() {
        editing = state;
        picker.replaceChildren(new Option(t('newFolder'), ''));
        for (const folder of editing.folders) picker.add(new Option(folder.name, folder.id));
        picker.value = tabs.querySelector('[aria-pressed=true]')?.dataset.folder || '';
        editFolder();
    }
    picker.addEventListener('change', editFolder);
    byId('manageFolders').addEventListener('click', async () => {
        if (!state) await loadFolders();
        if (!state) return;
        feedback.textContent = '';
        startEditing();
        folderDialog.showModal();
        name.focus();
    });
    async function save(deleting = false) {
        const id = picker.value || crypto.randomUUID();
        const folders = editing.folders.filter(folder => folder.id !== id);
        if (!deleting) {
            if (!name.value.trim()) return name.focus();
            const peers = [...members.querySelectorAll('input:checked')].map(node => node.value);
            folders.push({id, name: name.value.trim(), peers});
        }
        const actions = folderDialog.querySelectorAll('button');
        actions.forEach(node => node.disabled = true);
        try {
            const res = await fetch('/web/chat/folders', {
                method: 'PUT', headers: {'Content-Type':'application/json'},
                body: JSON.stringify({revision: editing.revision, folders})
            });
            if (res.status === 409) {
                await loadFolders();
                startEditing();
                feedback.textContent = t('conflict');
                return;
            }
            if (!res.ok) throw new Error('Rejected');
            version++;
            renderFolders(await res.json());
            folderDialog.close();
        } catch { feedback.textContent = t('failed'); }
        finally { actions.forEach(node => node.disabled = false); }
    }
    folderDialog.querySelector('form').addEventListener('submit', event => { event.preventDefault(); save(); });
    remove.addEventListener('click', () => save(true));
    document.addEventListener('aphrodite-chat-state', ({detail}) => {
        if (detail.from === me && detail.to === me) loadFolders();
    });

    const global = byId('globalDialog');
    const query = global.querySelector('input');
    const matches = byId('globalMatches');
    const more = byId('globalMore');
    let searchRequest;
    let cursor;
    function clearResults() {
        searchRequest?.abort();
        matches.replaceChildren();
        more.hidden = true;
        cursor = null;
    }
    byId('searchEverywhere').addEventListener('click', () => {
        query.value = '';
        global.showModal();
        query.focus();
    });
    function openMatch(row) {
        global.close();
        if (row.group_id) {
            const args = new URLSearchParams({room: row.group_id, messageId: row._id});
            location.assign((row.channel ? '/channels?' : '/groups?') + args);
            return;
        }
        const peer = contacts.get(row.peerId);
        if (!peer) return;
        byId('contactSearch').value = '';
        window.inbox.chooseFilter('all');
        peer.querySelector('.contact-open').click();
        window.DirectPanel.jump(row, true);
    }
    async function search(append) {
        const q = query.value.trim();
        if (!q) return;
        if (!append) clearResults();
        if (!matches.childElementCount) matches.replaceChildren();
        const request = searchRequest = new AbortController();
        more.hidden = true;
        try {
            const res = await fetch('/web/chat/window?' + new URLSearchParams(cursor || {}),
                {cache: 'no-store', signal: request.signal});
            if (!res.ok) throw new Error('Search failed');
            const page = await res.json();
            const rows = await Promise.all(page.items.map(async row => {
                if (row.channel) return row;
                return (await window.ChatE2EE.rows(row.group_id ? 'group' : 'direct',
                    row.group_id || row.peerId, [row]))[0];
            }));
            if (request.signal.aborted) return;
            const term = q.toLocaleLowerCase();
            for (const row of rows) {
                if (row.locked || !row.message?.toLocaleLowerCase().includes(term)) continue;
                const hit = button('', () => openMatch(row));
                const title = document.createElement('strong');
                title.textContent = row.title + ' · ' + window.inbox.time(row.timestamp);
                const body = document.createElement('span');
                body.textContent = row.message;
                hit.append(title, body);
                matches.append(hit);
                if (row.expires_at) setTimeout(() => hit.remove(), Math.max(0, new Date(row.expires_at).getTime() - Date.now()));
            }
            cursor = page.hasMore ? {before: page.before, beforeId: page.beforeId} : null;
            more.hidden = !cursor;
            if (!matches.childElementCount) matches.textContent = t(cursor ? 'nextPage' : 'noHits');
        } catch {
            if (!request.signal.aborted) matches.textContent = t('failed');
        }
    }
    global.addEventListener('close', clearResults);
    query.addEventListener('input', clearResults);
    global.querySelector('form').addEventListener('submit', event => { event.preventDefault(); search(false); });
    more.addEventListener('click', () => search(true));

    resume();
    renderTray();
    return { select, send };
})();
