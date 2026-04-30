// login.js — password login + optional 2FA second step (AJAX).
(function () {
    const loginForm = document.getElementById('loginForm');
    const twoFaForm = document.getElementById('login2faForm');
    const errBox = document.querySelector('[data-error]');

    function showError(m) { errBox.textContent = m || 'error'; errBox.hidden = false; }
    function clearError() { errBox.hidden = true; }

    loginForm.addEventListener('submit', async e => {
        e.preventDefault();
        clearError();
        const fd = new URLSearchParams();
        new FormData(loginForm).forEach((v, k) => fd.append(k, v));
        const res = await fetch('/web/login', { method: 'POST', body: fd });
        const json = await res.json().catch(() => ({ ok: false, error: 'network error' }));
        if (json.ok && json.two_factor) {
            twoFaForm.querySelector('input[name="challenge_id"]').value = json.challenge_id;
            loginForm.hidden = true;
            twoFaForm.hidden = false;
        } else if (json.ok && json.redirect) {
            window.location.href = json.redirect;
        } else {
            showError(json.error);
        }
    });

    twoFaForm.addEventListener('submit', async e => {
        e.preventDefault();
        clearError();
        const fd = new URLSearchParams();
        new FormData(twoFaForm).forEach((v, k) => fd.append(k, v));
        const res = await fetch('/web/login/2fa', { method: 'POST', body: fd });
        const json = await res.json().catch(() => ({ ok: false, error: 'network error' }));
        if (json.ok && json.redirect) {
            window.location.href = json.redirect;
        } else {
            showError(json.error);
        }
    });
})();
