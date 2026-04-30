// settings.js — privacy + 2FA form submission via AJAX.
(function () {
    function wire(formId, url, beforeSend) {
        const form = document.getElementById(formId);
        if (!form) return;
        form.addEventListener('submit', async e => {
            e.preventDefault();
            const fd = new URLSearchParams();
            new FormData(form).forEach((v, k) => fd.append(k, v));
            if (beforeSend) beforeSend(form, fd);
            const res = await fetch(url, { method: 'POST', body: fd });
            if (res.ok) {
                const btn = form.querySelector('button[type="submit"]');
                const old = btn.textContent;
                btn.textContent = '✓';
                setTimeout(() => { btn.textContent = old; }, 1500);
            }
        });
    }
    wire('privacyForm', '/web/settings/privacy', null);
    wire('twofactorForm', '/web/settings/2fa', (form, fd) => {
        // Unchecked checkbox is omitted from FormData → make the false explicit
        if (!form.querySelector('input[name="enabled"]').checked) fd.set('enabled', 'false');
    });
})();
