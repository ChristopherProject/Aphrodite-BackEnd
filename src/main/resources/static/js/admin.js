// admin.js — ban/unban actions for the admin panel via AJAX.
(function () {
    document.getElementById('adminBody').addEventListener('click', async e => {
        const btn = e.target.closest('button[data-action]');
        if (!btn) return;
        const userId = btn.dataset.userId;
        const path = btn.dataset.action === 'ban' ? `/web/admin/ban/${userId}` : `/web/admin/unban/${userId}`;
        const res = await fetch(path, { method: 'POST' });
        if (res.ok) location.reload();
    });
})();
