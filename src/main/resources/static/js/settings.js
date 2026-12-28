(() => {
    const byId = id => document.getElementById(id);
    const t = (key, ...args) => window.t('ui.account.' + key, ...args);
    const when = seconds => new Date(seconds * 1000).toLocaleString(document.documentElement.lang.replace('_', '-'));
    const devices = byId('sessionList');
    const refresh = byId('refreshSessions');
    const sessionStatus = byId('sessionStatus');

    function notice(output, message = '', error = false) {
        output.dataset.error = String(error);
        output.textContent = message;
    }
    function failure(e) {
        if (e.status === 403) return t('badPassword');
        if (e.status === 429) return t('wait');
        return window.t('ui.error.generic');
    }
    async function request(url, data, file = false) {
        const response = await fetch(url, {
            method: data ? 'POST' : 'GET', cache: 'no-store',
            body: data ? new URLSearchParams(data) : undefined
        });
        if (!response.ok) throw Object.assign(new Error('Request failed'), { status: response.status });
        if (file) return response.blob();
        const result = await response.json();
        if (result.ok === false) throw new Error('Rejected');
        return result;
    }

    function submit(id, url, done, failed = failure) {
        const form = byId(id);
        if (!form) return;
        const btn = form.querySelector('button[type=submit]');
        const output = form.querySelector('output');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (btn.disabled) return;
            btn.disabled = true;
            notice(output, window.t('ui.feed.loading'));
            const body = new FormData(form);
            if (form.elements.password) form.elements.password.value = '';
            try {
                const result = await request(url, body, id === 'exportForm');
                notice(output);
                await done(result, output);
            } catch (e) {
                notice(output, failed(e), true);
            } finally { btn.disabled = false; }
        });
    }
    submit('privacyForm', '/web/settings/privacy', (_, output) => notice(output, t('saved')));
    const factor = byId('twofactorForm');
    const verify = byId('factorCode');
    submit('twofactorForm', '/web/settings/2fa', result => {
        factor.hidden = true;
        verify.hidden = false;
        verify.elements.challenge_id.value = result.challenge_id;
        verify.elements.otp_code.focus();
    });
    verify?.querySelector('button[type=button]').addEventListener('click', () => {
        if (verify.querySelector('[type=submit]').disabled) return;
        verify.hidden = true;
        verify.reset();
        notice(verify.querySelector('output'));
        factor.hidden = false;
        factor.elements.password.focus();
    });
    submit('factorCode', '/web/settings/2fa/confirm', () => location.reload(),
        e => e.status === 401 ? t('badCode') : failure(e));

    function element(tag, text) {
        const node = document.createElement(tag);
        node.textContent = text;
        return node;
    }
    function row(device) {
        const li = document.createElement('li');
        li.dataset.current = String(device.current);
        const info = document.createElement('div');
        if (device.current) info.append(element('small', t('current')));
        info.append(element('strong', device.label), element('small', t('started', when(device.created))));
        if (device.refreshed > device.created) info.append(element('small', t('refreshed', when(device.refreshed))));
        li.append(info);
        if (!device.current) {
            const revoke = element('button', t('revoke'));
            revoke.type = 'button';
            revoke.className = 'link';
            revoke.addEventListener('click', async () => {
                revoke.disabled = true;
                try {
                    await request('/web/account/sessions/revoke', { id: device.id });
                    li.remove();
                    notice(sessionStatus, t('revoked'));
                } catch (e) {
                    notice(sessionStatus, failure(e), true);
                } finally { revoke.disabled = false; }
            });
            li.append(revoke);
        }
        return li;
    }
    async function loadSessions() {
        if (refresh.disabled) return;
        refresh.disabled = true;
        notice(sessionStatus, window.t('ui.feed.loading'));
        try {
            const list = await request('/web/account/sessions');
            devices.replaceChildren(...list.map(row));
            notice(sessionStatus);
        } catch (e) {
            notice(sessionStatus, failure(e), true);
        } finally { refresh.disabled = false; }
    }
    refresh.addEventListener('click', loadSessions);
    if (window.aphroditeI18nReady) loadSessions();
    else document.addEventListener('i18n-ready', loadSessions, { once: true });

    submit('exportForm', '/web/account/export', file => {
        const link = document.createElement('a');
        link.href = URL.createObjectURL(file);
        link.download = 'aphrodite-account.json';
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(link.href), 60000);
    });
    submit('deleteForm', '/web/account/delete', async () => {
        await window.aphroditeSession.deleted();
        location.replace('/login');
    }, e => e.status === 400 ? t('badName') : failure(e));
})();
