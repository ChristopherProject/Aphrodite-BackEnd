// groups.js — list groups + create new group/channel via AJAX.
(function () {
    const dlg = document.getElementById('newGroupDialog');
    const form = document.getElementById('newGroupForm');
    const openBtn = document.getElementById('newGroupBtn');
    const cancelBtn = document.getElementById('newGroupCancel');

    if (openBtn) openBtn.addEventListener('click', () => dlg.showModal());
    if (cancelBtn) cancelBtn.addEventListener('click', () => dlg.close());

    if (form) form.addEventListener('submit', async e => {
        e.preventDefault();
        const fd = new URLSearchParams();
        new FormData(form).forEach((v, k) => fd.append(k, v));
        const res = await fetch('/web/groups', { method: 'POST', body: fd });
        if (res.ok) {
            dlg.close();
            location.reload();
        }
    });
})();
