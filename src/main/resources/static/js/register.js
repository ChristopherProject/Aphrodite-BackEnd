// register.js — two-step OTP registration: start → confirm.
(function () {
    const startForm = document.getElementById('registerStartForm');
    const confirmForm = document.getElementById('registerConfirmForm');
    const errBox = document.querySelector('[data-error]');

    function showError(msg) {
        errBox.textContent = msg || 'error';
        errBox.hidden = false;
    }
    function clearError() { errBox.hidden = true; }

    startForm.addEventListener('submit', async e => {
        e.preventDefault();
        clearError();
        const fd = new URLSearchParams();
        new FormData(startForm).forEach((v, k) => fd.append(k, v));
        if (fd.has('interests')) fd.set('interests', fd.getAll('interests').join(','));
        const res = await fetch('/web/register/start', { method: 'POST', body: fd });
        const json = await res.json().catch(() => ({ ok: false, error: 'network error' }));
        if (json.ok) {
            confirmForm.querySelector('input[name="challenge_id"]').value = json.challenge_id;
            startForm.hidden = true;
            confirmForm.hidden = false;
        } else {
            showError(json.error);
        }
    });

    confirmForm.addEventListener('submit', async e => {
        e.preventDefault();
        clearError();
        const fd = new URLSearchParams();
        new FormData(confirmForm).forEach((v, k) => fd.append(k, v));
        const res = await fetch('/web/register/confirm', { method: 'POST', body: fd });
        const json = await res.json().catch(() => ({ ok: false, error: 'network error' }));
        if (json.ok && json.redirect) {
            window.location.href = json.redirect;
        } else {
            showError(json.error);
        }
    });
})();
