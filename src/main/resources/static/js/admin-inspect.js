// admin-inspect.js — ghost mode: load conversations + update restrictions.
(function () {
    const friends = document.querySelector('.inspect-friends');
    const messages = document.getElementById('ghostMessages');
    const convoTitle = document.getElementById('convoTitle');
    const restrictForm = document.getElementById('restrictForm');

    if (friends) {
        friends.addEventListener('click', async e => {
            const li = e.target.closest('.contact');
            if (!li) return;
            const peerId = li.dataset.peerId;
            const res = await fetch(`/web/admin/inspect/${window.GHOST_TARGET}/conversation/${peerId}`);
            if (!res.ok) return;
            const list = await res.json();
            convoTitle.style.display = 'block';
            convoTitle.textContent = `→ ${peerId}`;
            messages.innerHTML = list.map(m => {
                const fromValue = (m.from && m.from.$oid) || m.from;
                const fwd = m.forwarded_from
                    ? `<div class="forwarded">${escapeHtml(m.forwarded_from.username || m.forwarded_from.user_id)}</div>`
                    : '';
                const mine = String(fromValue) === String(window.GHOST_TARGET);
                return `<div class="bubble ${mine ? 'me' : 'other'}">${fwd}${escapeHtml(m.message || '')}<div class="meta">${escapeHtml(m.timestamp || '')}</div></div>`;
            }).join('');
        });
    }

    if (restrictForm) {
        restrictForm.addEventListener('submit', async e => {
            e.preventDefault();
            const fd = new URLSearchParams();
            new FormData(restrictForm).forEach((v, k) => fd.append(k, v));
            const res = await fetch(`/web/admin/restrict/${window.GHOST_TARGET}`, { method: 'POST', body: fd });
            if (res.ok) location.reload();
        });
    }

    function escapeHtml(s) {
        return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    }
})();
