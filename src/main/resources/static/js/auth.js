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

    const menu = document.querySelector('.account');
    if (menu) {
        const lang = menu.querySelector('.lang-select');
        lang.value = document.documentElement.lang.slice(0, 2);
        lang.addEventListener('change', () => {
            const url = new URL(location.href);
            url.searchParams.set('lang', lang.value);
            location.assign(url);
        });
        document.addEventListener('click', event => {
            if (!menu.contains(event.target)) menu.open = false;
        });
        document.addEventListener('keydown', event => {
            if (event.key === 'Escape' && menu.open) {
                menu.open = false;
                menu.querySelector('summary').focus();
            }
        });
    }

    document.querySelectorAll('[data-logout]').forEach(btn => {
        btn.addEventListener('click', async e => {
            e.preventDefault();
            await window.aphroditePush?.disconnect().catch(() => {});
            const res = await fetch('/web/logout', { method: 'POST' });
            const json = await res.json().catch(() => ({ redirect: '/login' }));
            window.location.href = json.redirect || '/login';
        });
    });
})();
