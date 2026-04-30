// auth.js — AJAX-driven login / register / logout flows.
(function () {
    document.querySelectorAll('form[data-ajax]').forEach(form => {
        form.addEventListener('submit', async e => {
            e.preventDefault();
            const errBox = form.querySelector('[data-error]');
            if (errBox) errBox.hidden = true;
            const fd = new URLSearchParams();
            new FormData(form).forEach((v, k) => fd.append(k, v));
            const res = await fetch(form.action, { method: form.method || 'POST', body: fd });
            let json;
            try { json = await res.json(); } catch (e) { json = { ok: false, error: 'network error' }; }
            if (json.ok && json.redirect) {
                window.location.href = json.redirect;
            } else if (errBox) {
                errBox.textContent = json.error || 'error';
                errBox.hidden = false;
            }
        });
    });

    document.querySelectorAll('[data-logout]').forEach(btn => {
        btn.addEventListener('click', async e => {
            e.preventDefault();
            const res = await fetch('/web/logout', { method: 'POST' });
            const json = await res.json().catch(() => ({ redirect: '/login' }));
            window.location.href = json.redirect || '/login';
        });
    });
})();
