(() => {
    const byId = id => document.getElementById(id);
    const login = byId('loginForm'), second = byId('login2faForm');
    const recovery = byId('recoveryForm'), reset = byId('resetForm');
    const status = byId('loginStatus');
    let active = login;
    let message, pending;

    function announce(key, error = true) {
        message = key;
        status.hidden = !key;
        status.className = error ? 'error' : 'muted';
        status.textContent = key ? window.t(key) : '';
    }
    document.addEventListener('i18n-ready', () => {
        if (message) status.textContent = window.t(message);
        title();
    });

    function title() {
        document.querySelector('.auth-card h1').textContent =
            window.t(active === recovery || active === reset ? 'ui.account.reset' : 'ui.login.title');
    }

    function show(form) {
        pending?.abort();
        active.hidden = true;
        active.querySelectorAll('input[type=password],input[name=otp_code],input[type=hidden]')
            .forEach(field => { field.value = ''; });
        active = form;
        form.hidden = false;
        byId('loginOptions').hidden = form !== login;
        announce();
        title();
        form.querySelector('input:not([type=hidden])').focus();
    }
    byId('forgotPassword').addEventListener('click', () => {
        recovery.elements.username.value = login.elements.username.value;
        show(recovery);
    });
    document.querySelectorAll('[data-back]').forEach(btn => btn.addEventListener('click', () => show(login)));
    recovery.elements.channel.addEventListener('change', () => {
        const email = recovery.elements.email;
        email.disabled = email.parentElement.hidden = recovery.elements.channel.value === 'sms';
    });

    function submit(form, endpoint, json, error, done) {
        form.addEventListener('submit', async event => {
            event.preventDefault();
            const btn = form.querySelector('[type=submit]');
            if (form !== active || btn.disabled) return;
            btn.disabled = true;
            announce();
            const request = pending = new AbortController();
            const fields = new FormData(form);
            try {
                const response = await fetch(endpoint, {
                    method: 'POST', signal: request.signal, cache: 'no-store',
                    headers: json ? { 'Content-Type': 'application/json' } : {},
                    body: json ? JSON.stringify(Object.fromEntries(fields)) : new URLSearchParams(fields)
                });
                const data = await response.json();
                if (request.signal.aborted) return;
                if (response.status === 429) return announce('ui.account.wait');
                if (!response.ok || !(json ? data.success : data.ok)) return announce(error);
                done(data, fields);
            } catch {
                if (!request.signal.aborted) announce('ui.error.generic');
            } finally { btn.disabled = false; }
        });
    }

    function signedIn(data) {
        try { sessionStorage.removeItem('aphrodite_chain'); } catch { /* private mode */ }
        location.replace(/^#invite=[a-zA-Z0-9_-]+\.[a-zA-Z0-9_-]{43}$/.test(location.hash)
            ? '/groups' + location.hash : data.redirect === '/garden' ? '/garden' : '/chat');
    }
    function complete(data) {
        if (!data.two_factor) return signedIn(data);
        window.AphroditeFactors?.configure(second, data.channel, 'ui.twofactor.code_sent');
        show(second);
        second.elements.challenge_id.value = data.challenge_id;
    }
    const passkey = byId('loginPasskey');
    if (passkey && window.AphroditeFactors.supported(passkey)) {
        passkey.hidden = false;
        passkey.addEventListener('click', async () => {
            if (active !== login || login.querySelector('[type=submit]').disabled) return;
            passkey.disabled = login.querySelector('[type=submit]').disabled = true;
            const controller = pending = new AbortController();
            async function send(path, fields) {
                const response = await fetch('/web/login/passkey/' + path, { method: 'POST',
                    body: new URLSearchParams(fields), signal: controller.signal, cache: 'no-store' });
                if (!response.ok) throw new Error('Passkey failed');
                return response.json();
            }
            try {
                announce();
                const options = await send('start', {});
                const credential = await window.AphroditeFactors.perform(options, false, controller.signal);
                const result = await send('finish', { credential });
                if (controller.signal.aborted) return;
                if (!result.ok) throw new Error('Passkey failed');
                complete(result);
            } catch {
                if (!controller.signal.aborted) announce('ui.factors.failed');
            } finally { passkey.disabled = login.querySelector('[type=submit]').disabled = false; }
        });
    }
    submit(login, '/web/login', false, 'ui.error.invalid_credentials', complete);
    submit(second, '/web/login/2fa', false, 'ui.account.badCode', signedIn);
    submit(recovery, '/api/requestOTP', true, 'ui.error.generic', (_, fields) => {
        show(reset);
        reset.elements.username.value = fields.get('username');
    });
    submit(reset, '/api/resetPassword', true, 'ui.account.badCode', (_, fields) => {
        show(login);
        login.elements.username.value = fields.get('username');
        login.elements.password.focus();
        announce('ui.account.changed', false);
    });
})();
