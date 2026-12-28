(() => {
    const get = id => document.getElementById(id);
    const list = get('storyList');
    const composer = get('storyCompose');
    const form = composer.querySelector('form');
    const preview = form.querySelector('.story-preview');
    const issue = form.querySelector('[role=status]');
    const viewer = get('storyViewer');
    const t = (key, ...params) => window.t('ui.story.' + key, ...params);
    const me = window.APHRODITE.meId;
    let items = [], current, pending, previewUrl, offset = 0;
    const now = () => Math.floor((Date.now() + offset) / 1000);

    function media(url, type, text) {
        const video = type.startsWith('video/');
        const node = document.createElement(video ? 'video' : 'img');
        node.src = window.APHRODITE_SAFE_URL.safeMediaUrl(url) || '';
        if (video) {
            node.controls = node.playsInline = true;
            node.preload = 'metadata';
        } else node.alt = text;
        return node;
    }
    function clearPreview() {
        preview.replaceChildren();
        if (previewUrl) URL.revokeObjectURL(previewUrl);
        previewUrl = null;
    }
    function isSupported(file) {
        return file && file.size > 0 && file.size <= 49 * 1024 * 1024 &&
            ['image/jpeg','image/png','video/mp4'].includes(file.type);
    }
    get('newStory').onclick = () => {
        issue.textContent = '';
        composer.showModal();
    };
    form.querySelector('button[type=button]').onclick = () => composer.close();
    composer.addEventListener('close', () => { clearPreview(); form.reset(); });
    form.elements.media.onchange = () => {
        clearPreview();
        const file = form.elements.media.files[0];
        issue.textContent = isSupported(file) ? '' : t('failed');
        if (!isSupported(file)) return;
        previewUrl = URL.createObjectURL(file);
        preview.append(media(previewUrl, file.type, file.name));
    };
    form.onsubmit = async e => {
        e.preventDefault();
        if (!isSupported(form.elements.media.files[0])) {
            issue.textContent = t('failed');
            return;
        }
        const submit = form.querySelector('button[type=submit]');
        submit.disabled = true;
        try {
            const response = await fetch('/web/stories', { method:'POST', body:new FormData(form) });
            if (!response.ok || !(await response.json()).id) throw new Error();
            composer.close();
            await refresh();
            list.scrollLeft = 0;
        } catch { issue.textContent = t('failed'); }
        finally { submit.disabled = false; }
    };

    function draw() {
        const owners = new Map();
        for (const item of items) {
            if (!owners.has(item.authorId)) owners.set(item.authorId, []);
            owners.get(item.authorId).push(item);
        }
        list.replaceChildren();
        for (const [id, slides] of [...owners].sort(([a],[b]) => Number(b === me) - Number(a === me))) {
            const entry = document.createElement('button');
            entry.type = 'button';
            entry.className = 'story-person';
            entry.dataset.author = id;
            const slide = slides[0];
            const portrait = document.createElement('img');
            portrait.src = window.APHRODITE_SAFE_URL.safeMediaUrl(slide.avatar) || '/images/default-avatar.svg';
            portrait.alt = '';
            const title = document.createElement('span');
            title.textContent = id === me ? t('own') : slide.username;
            entry.append(portrait, title);
            entry.onclick = () => show(slide.id);
            list.append(entry);
        }
        if (current && !items.some(i => i.id === current)) viewer.close();
    }
    function updateClock() {
        const item = items.find(row => row.id === current);
        if (!item) return;
        const minutes = Math.ceil((item.expires - now()) / 60);
        get('storyTime').textContent = t('left', minutes >= 60 ? Math.ceil(minutes / 60) + ' h' : minutes + ' min');
    }
    const reply = get('storyReply'), field = reply.querySelector('input'), views = get('storyViews');
    const result = get('replyStatus');
    const api = id => '/web/stories/' + encodeURIComponent(id);
    let requestId;
    reply.onsubmit = async event => {
        event.preventDefault();
        const id = current, message = field.value.trim();
        const peer = items.find(row => row.id === id)?.authorId;
        if (!id || !peer || peer === me || !message || message.length > 2000) return;
        const btn = reply.querySelector('button');
        const clientId = requestId ||= crypto.randomUUID();
        btn.disabled = true;
        try {
            const sealed = await window.ChatE2EE.seal('direct', peer, {text: '↪ 📸 ' + message});
            if (id !== current || requestId !== clientId) return;
            const response = await fetch(api(id) + '/reply', {method:'POST',
                body: new URLSearchParams({clientId, message:sealed})});
            if (!response.ok || !(await response.json()).ok) throw new Error();
            if (id === current && requestId === clientId) {
                if (field.value.trim() === message) field.value = '';
                requestId = null;
                result.textContent = t('replied');
            }
        } catch (error) {
            if (id === current && requestId === clientId)
                result.textContent = error.permanent ? error.message : window.t('ui.error.generic');
        }
        finally { btn.disabled = false; }
    };
    field.oninput = () => { requestId = null; result.textContent = ''; };
    async function audience(id) {
        try {
            const res = await fetch(api(id) + '/viewers', {cache:'no-store'});
            if (!res.ok) return;
            const names = await res.json();
            if (id !== current) return;
            views.querySelector('span').textContent = names.length;
            views.querySelector('p').textContent = names.join(', ');
        } catch { /* Refresh the list on the next open. */ }
    }
    views.ontoggle = () => { if (views.open && current) audience(current); };
    function show(id) {
        const item = items.find(row => row.id === id);
        if (!item || item.expires <= now()) return refresh();
        current = id;
        const own = item.authorId === me;
        get('storyOwner').textContent = item.username;
        get('storyCaption').textContent = item.caption;
        field.value = result.textContent = '';
        requestId = null;
        views.open = false;
        views.querySelector('p').textContent = views.querySelector('span').textContent = '';
        views.hidden = !own;
        reply.hidden = own;
        const node = media(item.url, item.type, item.caption || item.username);
        if (own) audience(id);
        else {
            const seen = () => {
                if (current === id) fetch(api(id) + '/seen', {method:'POST'}).catch(() => {});
            };
            node.addEventListener(node.tagName === 'VIDEO' ? 'loadedmetadata' : 'load', seen, {once:true});
        }
        get('storyMedia').replaceChildren(node);
        get('deleteStory').hidden = !own;
        get('flagStory').hidden = own;
        get('flagStory').dataset.reportId = id;
        get('prevStory').disabled = get('nextStory').disabled = items.length < 2;
        updateClock();
        if (!viewer.open) viewer.showModal();
    }
    function move(step) {
        const index = items.findIndex(row => row.id === current);
        if (index >= 0) show(items[(index + step + items.length) % items.length].id);
    }
    get('prevStory').onclick = () => move(-1);
    get('nextStory').onclick = () => move(1);
    viewer.addEventListener('keydown', e => {
        if (['INPUT','VIDEO'].includes(e.target.tagName)) return;
        if (e.key === 'ArrowLeft') move(-1);
        if (e.key === 'ArrowRight') move(1);
    });
    get('closeStory').onclick = () => viewer.close();
    viewer.addEventListener('close', () => { current = null; get('storyMedia').replaceChildren(); });
    get('deleteStory').onclick = async () => {
        if (!current || !confirm(t('confirm'))) return;
        const id = current;
        try {
            const res = await fetch('/web/stories/' + encodeURIComponent(id), { method:'DELETE' });
            if (!res.ok) throw new Error();
            if (current === id) viewer.close();
            await refresh();
        } catch { get('storyTime').textContent = window.t('ui.error.generic'); }
    };

    async function refresh() {
        pending?.abort();
        const ticket = pending = new AbortController();
        try {
            const res = await fetch('/web/stories', { cache:'no-store', signal:ticket.signal });
            if (!res.ok) throw new Error();
            const data = await res.json();
            if (ticket.signal.aborted) return;
            offset = data.now * 1000 - Date.now();
            items = data.items;
            draw();
        } catch {
            if (ticket.signal.aborted || items.length) return;
            const retry = document.createElement('button');
            retry.className = 'link';
            retry.textContent = t('retry');
            retry.onclick = refresh;
            list.replaceChildren(retry);
        }
    }
    function expire() {
        const next = items.filter(item => item.expires > now());
        if (next.length !== items.length) { items = next; draw(); }
        updateClock();
    }
    setInterval(expire, 1000);
    setInterval(() => { if (!document.hidden) refresh(); }, 60000);
    document.addEventListener('visibilitychange', () => { if (!document.hidden) { expire(); refresh(); } });
    if (window.aphroditeI18nReady) refresh();
    else document.addEventListener('i18n-ready', refresh, {once:true});
})();
