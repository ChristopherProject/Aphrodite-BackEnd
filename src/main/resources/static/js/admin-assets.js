// admin-assets.js — admin uploads/deletes stickers + system icon overrides.
(function () {
    const stickerForm = document.getElementById('stickerForm');
    if (stickerForm) stickerForm.addEventListener('submit', async e => {
        e.preventDefault();
        const fd = new FormData(stickerForm);
        const res = await fetch('/web/admin/stickers', { method: 'POST', body: fd });
        if (res.ok) location.reload();
    });

    document.querySelectorAll('.icon-form').forEach(f => {
        f.addEventListener('submit', async e => {
            e.preventDefault();
            const key = f.dataset.key;
            const fd = new FormData(f);
            const res = await fetch(`/web/admin/system-icons/${key}`, { method: 'POST', body: fd });
            if (res.ok) location.reload();
        });
    });

    document.body.addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn) return;
        if (btn.dataset.action === 'delete-sticker') {
            const id = btn.dataset.id;
            const res = await fetch(`/web/admin/stickers/${id}`, { method: 'DELETE' });
            if (res.ok) location.reload();
        } else if (btn.dataset.action === 'clear-icon') {
            const key = btn.dataset.key;
            const res = await fetch(`/web/admin/system-icons/${key}`, { method: 'DELETE' });
            if (res.ok) location.reload();
        }
    });
})();
