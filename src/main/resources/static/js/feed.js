// feed.js — Instagram/Twitter-style timeline with cursor-based lazy loading.
(function () {
    const feed = document.getElementById('feed');
    const viewport = document.getElementById('feedViewport');
    const sentinel = document.getElementById('feedSentinel');
    const commentThread = document.getElementById('commentThread');
    const composeBtn = document.getElementById('composeBtn');
    const composeDialog = document.getElementById('composeDialog');
    const composeForm = document.getElementById('composeForm');
    const composeCancel = document.getElementById('composeCancel');

    let cursor = null;
    let activePage;

    const observer = new IntersectionObserver(entries => {
        if (entries.some(e => e.isIntersecting)) loadPage();
    }, { root: viewport, rootMargin: '120px' });
    observer.observe(sentinel);

    function reloadFeed() {
        activePage?.abort();
        activePage = null;
        cursor = null;
        feed.replaceChildren();
        viewport.scrollTop = 0;
        loadPage();
    }

    async function loadPage() {
        if (activePage) return;
        observer.unobserve(sentinel);
        const request = activePage = new AbortController();
        sentinel.textContent = window.t('ui.feed.loading');
        try {
            const url = cursor ? `/web/feed/page?${cursor}` : '/web/feed/page';
            const res = await fetch(url, { signal: request.signal });
            if (!res.ok) throw new Error();
            const data = await res.json();
            if (request.signal.aborted) return;
            for (const post of data.items) feed.appendChild(renderCard(post));
            if (!data.items.length || data.nextCursor == null) {
                sentinel.textContent = window.t(feed.children.length ? 'ui.feed.end' : 'ui.feed.empty');
            } else {
                cursor = new URLSearchParams({ cursor: data.nextCursor });
                if (data.nextCursorId != null) cursor.set('cursorId', data.nextCursorId);
                observer.observe(sentinel);
            }
        } catch (error) {
            if (request.signal.aborted) return;
            const retry = document.createElement('button');
            retry.className = 'link';
            retry.textContent = window.t('ui.feed.retry');
            retry.addEventListener('click', loadPage);
            sentinel.replaceChildren(window.t('ui.error.generic'), ' ', retry);
        } finally {
            if (activePage === request) activePage = null;
        }
    }

    function renderCard(post) {
        const card = document.createElement('article');
        card.className = 'post-card';
        card.dataset.postId = post.post_id;
        const repostBanner = post.reposted_from
            ? `<div class="repost-banner">🔁 <strong>${escapeHtml(post.author_username || post.author_id)}</strong> ${window.t('ui.label.reposted')}</div>`
            : '';
        const head = post.reposted_from || post;
        const mediaHtml = head.media_url ? renderPostMedia(head.media_url, head.media_type) : '';
        const avatarSrc = safeUrl(head.author_profile_pic) || '/images/default-avatar.svg';
        card.innerHTML = `
            ${repostBanner}
            <div class="post-head">
                <img class="avatar" src="${avatarSrc}" alt="">
                <div>
                    <div><strong>${escapeHtml(head.author_username || head.author_id)}</strong></div>
                    <div class="muted" style="font-size:12px;">${formatTs(post.created_at)}</div>
                </div>
            </div>
            <div class="post-content">${escapeHtml(head.content || '')}</div>
            ${mediaHtml}
            <div class="post-actions">
                <button data-action="like" class="${post.liked_by_me ? 'liked' : ''}">♥ <span data-like-count>${post.like_count}</span></button>
                <button data-action="comment" aria-expanded="false" title="${window.t('ui.feed.comments')}">💬 <span data-comment-count>${post.comment_count}</span></button>
                <button data-action="repost" title="${window.t('ui.action.repost')}">🔁</button>
            </div>
        `;
        if (post.author_id !== window.APHRODITE.meId) {
            card.querySelector('.post-actions').append(reportButton('post', post.post_id));
        }
        if (head.author_id && head.author_id !== window.APHRODITE.meId) {
            const profile = document.createElement('a');
            profile.className = 'link';
            profile.href = '/profile/' + encodeURIComponent(head.author_id);
            const strong = card.querySelector('.post-head strong');
            strong.replaceWith(profile);
            profile.append(strong);
        }
        return card;
    }

    function reportButton(kind, id) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'flag-content';
        button.dataset.reportKind = kind;
        button.dataset.reportId = id;
        button.textContent = window.t('ui.action.report');
        return button;
    }

    function renderComment(comment) {
        const row = document.createElement('li');
        const author = document.createElement('strong');
        author.textContent = comment.author_username || comment.author_id;
        const date = document.createElement('time');
        date.className = 'muted';
        date.textContent = formatTs(comment.created_at);
        const body = document.createElement('p');
        body.textContent = comment.content;
        row.append(author, date, body);
        if (comment.author_id !== window.APHRODITE.meId) row.append(reportButton('comment', comment.comment_id));
        return row;
    }

    function toggleComments(card, button) {
        const panel = card.querySelector('.post-comments');
        if (panel) {
            panel.hidden = !panel.hidden;
            button.setAttribute('aria-expanded', String(!panel.hidden));
            return;
        }
        card.append(commentThread.content.cloneNode(true));
        button.setAttribute('aria-expanded', 'true');
        const thread = card.querySelector('.post-comments');
        const form = thread.querySelector('form');
        const counter = button.querySelector('[data-comment-count]');
        const list = thread.querySelector('ol');
        const status = thread.querySelector('[role="status"]');
        const more = thread.querySelector('.link');
        const input = form.elements.text;
        const send = form.querySelector('button');
        const url = `/web/feed/${encodeURIComponent(card.dataset.postId)}`;
        let before = null;

        async function update(text) {
            if (send.disabled) return;
            more.disabled = send.disabled = true;
            input.readOnly = Boolean(text);
            status.textContent = window.t('ui.feed.loading');
            try {
                if (text) {
                    const posted = await fetch(url + '/comment', { method: 'POST', body: new URLSearchParams({ text }) });
                    if (!posted.ok || !(await posted.json()).comment_id) throw new Error();
                    input.value = '';
                    counter.textContent = Number(counter.textContent) + 1;
                    before = null;
                }
                const res = await fetch(url + '/comments' + (before == null ? '' : `?before=${before}`));
                if (!res.ok) throw new Error();
                const data = await res.json();
                if (before == null) list.replaceChildren();
                list.append(...data.items.map(renderComment));
                counter.textContent = data.total;
                before = data.nextBefore;
                more.hidden = before == null;
                more.textContent = window.t('ui.feed.older_comments');
                status.textContent = data.total ? '' : window.t('ui.feed.no_comments');
            } catch {
                status.textContent = window.t('ui.error.generic');
                if (!input.readOnly || !input.value) {
                    more.hidden = false;
                    more.textContent = window.t('ui.feed.retry');
                }
            } finally {
                input.readOnly = more.disabled = send.disabled = false;
            }
        }
        form.addEventListener('submit', event => {
            event.preventDefault();
            if (input.value.trim()) update(input.value.trim());
        });
        more.addEventListener('click', () => update());
        update();
    }

    feed.addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn) return;
        const card = btn.closest('.post-card');
        const postId = card.dataset.postId;
        if (btn.dataset.action === 'like') {
            const liked = btn.classList.contains('liked');
            const method = liked ? 'DELETE' : 'POST';
            btn.disabled = true;
            try {
                const res = await fetch(`/web/feed/${postId}/like`, { method });
                if (res.ok && (await res.json()).ok) {
                    btn.classList.toggle('liked', !liked);
                    const counter = btn.querySelector('[data-like-count]');
                    counter.textContent = Number(counter.textContent) + (liked ? -1 : 1);
                }
            } finally {
                btn.disabled = false;
            }
        } else if (btn.dataset.action === 'comment') {
            toggleComments(card, btn);
        } else if (btn.dataset.action === 'repost') {
            const res = await fetch(`/web/feed/${postId}/repost`, { method: 'POST' });
            if (res.ok && (await res.json()).ok) reloadFeed();
        }
    });

    composeBtn.addEventListener('click', () => composeDialog.showModal());
    composeCancel.addEventListener('click', () => composeDialog.close());
    composeForm.addEventListener('submit', async e => {
        e.preventDefault();
        const fd = new FormData(composeForm);
        const res = await fetch('/web/feed/post', { method: 'POST', body: fd });
        if (res.ok) {
            composeForm.reset();
            composeDialog.close();
            reloadFeed();
        }
    });

    function formatTs(epoch) {
        if (!epoch) return '';
        const date = new Date(Number(epoch) * 1000);
        return date.toLocaleString();
    }

    function escapeHtml(s) {
        return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    }

    function safeUrl(raw) {
        if (raw && raw.startsWith('/')) return raw;
        return (window.APHRODITE_SAFE_URL && window.APHRODITE_SAFE_URL.safeMediaUrl(raw)) || null;
    }

    function renderPostMedia(url, mediaType) {
        const safe = safeUrl(url);
        if (!safe) return '';
        if (mediaType && mediaType.startsWith('video')) {
            return `<video controls class="post-media" src="${safe}"></video>`;
        }
        return `<img class="post-media" src="${safe}" alt="">`;
    }
})();
