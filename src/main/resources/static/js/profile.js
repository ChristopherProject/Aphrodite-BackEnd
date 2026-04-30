// profile.js — biography update, photo upload, friend / enemy management.
(function () {
    const bioForm = document.getElementById('bioForm');
    if (bioForm) {
        bioForm.addEventListener('submit', async e => {
            e.preventDefault();
            const fd = new URLSearchParams({ biography: bioForm.querySelector('textarea[name="biography"]').value });
            const res = await fetch('/web/profile/biography', { method: 'POST', body: fd });
            if (res.ok) location.reload();
        });
    }
    const photoForm = document.getElementById('photoForm');
    if (photoForm) {
        photoForm.addEventListener('submit', async e => {
            e.preventDefault();
            const fd = new FormData(photoForm);
            const res = await fetch('/web/profile/photo', { method: 'POST', body: fd });
            if (res.ok) location.reload();
        });
    }
    document.body.addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn) return;
        const userId = btn.dataset.userId;
        if (!userId) return;
        const action = btn.dataset.action;
        let url;
        if (action === 'add-friend') url = `/web/friends/add/${userId}`;
        else if (action === 'remove-friend') url = `/web/friends/remove/${userId}`;
        else if (action === 'add-enemy') url = `/web/enemies/add/${userId}`;
        else if (action === 'remove-enemy') url = `/web/enemies/remove/${userId}`;
        if (url) {
            const res = await fetch(url, { method: 'POST' });
            if (res.ok) location.reload();
        }
    });
})();
