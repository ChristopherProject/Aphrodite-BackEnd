// feed.js — Instagram/Twitter-style timeline with cursor-based lazy loading.
(function () {
    const feed = document.getElementById('feed');
    const sentinel = document.getElementById('feedSentinel');
    const composeBtn = document.getElementById('composeBtn');
    const composeDialog = document.getElementById('composeDialog');
    const composeForm = document.getElementById('composeForm');
    const composeCancel = document.getElementById('composeCancel');

    let cursor = null;
    let exhausted = false;
    let loading = false;

    const observer = new IntersectionObserver(async entries => {
        for (const e of entries) {
            if (e.isIntersecting && !exhausted && !loading) {
                await loadPage();
            }
        }
    }, { rootMargin: '120px' });
    observer.observe(sentinel);

    async function loadPage() {
        loading = true;
        const url = cursor ? `/web/feed/page?${cursor}` : '/web/feed/page';
        const res = await fetch(url);
        if (!res.ok) { loading = false; return; }
        const data = await res.json();
        if (!data.items || data.items.length === 0) {
            if (feed.children.length === 0) feed.innerHTML = `<div class="muted">${window.t('ui.feed.empty')}</div>`;
            sentinel.textContent = window.t('ui.feed.end');
            exhausted = true;
        } else {
            for (const post of data.items) feed.appendChild(renderCard(post));
            if (data.nextCursor == null) {
                sentinel.textContent = window.t('ui.feed.end');
                exhausted = true;
            } else {
                cursor = new URLSearchParams({ cursor: data.nextCursor });
                if (data.nextCursorId != null) cursor.set('cursorId', data.nextCursorId);
            }
        }
        loading = false;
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
                <button data-action="comment">💬 <span data-comment-count>${post.comment_count}</span></button>
                <button data-action="repost" title="${window.t('ui.action.repost')}">🔁</button>
            </div>
        `;
        return card;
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
            const text = prompt(window.t('ui.action.comment'));
            if (text) {
                const fd = new URLSearchParams({ text });
                const res = await fetch(`/web/feed/${postId}/comment`, { method: 'POST', body: fd });
                if (res.ok && (await res.json()).comment_id) {
                    const counter = btn.querySelector('[data-comment-count]');
                    counter.textContent = Number(counter.textContent) + 1;
                }
            }
        } else if (btn.dataset.action === 'repost') {
            const res = await fetch(`/web/feed/${postId}/repost`, { method: 'POST' });
            if (res.ok && (await res.json()).ok) {
                feed.innerHTML = '';
                cursor = null;
                exhausted = false;
                loadPage();
            }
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
            feed.innerHTML = '';
            cursor = null;
            exhausted = false;
            loadPage();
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
