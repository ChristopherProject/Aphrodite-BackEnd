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
    const factor = byId('twofactorForm');
    const verify = byId('factorCode');
    function hideSeed() {
        byId('totpSetup').hidden = true;
        byId('totpImage').removeAttribute('src');
        byId('totpSecret').textContent = '';
    }
    function closeFactor() {
        if (!verify) return;
        hideSeed();
        verify.hidden = true;
        verify.reset();
        notice(verify.querySelector('output'));
        factor.hidden = false;
    }
    window.addEventListener('pagehide', closeFactor);
    submit('twofactorForm', '/web/settings/2fa', result => {
        window.AphroditeFactors.configure(verify, result.channel, 'ui.account.confirmFactor');
        hideSeed();
        if (result.setup?.secret) {
            byId('totpImage').src = result.setup.qr;
            byId('totpSecret').textContent = result.setup.secret;
            byId('totpSetup').hidden = false;
        }
        factor.hidden = true;
        verify.hidden = false;
        verify.elements.challenge_id.value = result.challenge_id;
        verify.elements.otp_code.focus();
    });
    verify?.querySelector('button[type=button]').addEventListener('click', () => {
        if (verify.querySelector('[type=submit]').disabled) return;
        closeFactor();
        factor.elements.password.focus();
    });
    submit('factorCode', '/web/settings/2fa/confirm', () => { hideSeed(); location.reload(); },
        e => e.status === 401 ? t('badCode') : failure(e));

    function element(tag, text) {
        const node = document.createElement(tag);
        node.textContent = text;
        return node;
    }
    const add = byId('addPasskey');
    const remove = byId('removePasskey');
    const keyStatus = byId('passkeyStatus');
    const keyList = byId('passkeyList');
    const keysPath = '/web/account/passkeys';
    const keysLabel = key => window.t('ui.factors.' + key);
    const supported = window.AphroditeFactors.supported(byId('passkeyCard'));

    function resetPasskey() {
        remove.reset();
        remove.hidden = true;
        add.hidden = !supported;
        notice(remove.querySelector('output'));
    }
    function keyRow(key) {
        const li = element('li', '');
        const info = element('div', '');
        info.append(element('strong', key.label), element('small', when(key.created)));
        if (key.lastUsed) info.append(element('small', keysLabel('last') + ' · ' + when(key.lastUsed)));
        const revoke = element('button', keysLabel('remove'));
        revoke.type = 'button';
        revoke.className = 'link';
        revoke.addEventListener('click', () => {
            add.reset();
            resetPasskey();
            add.hidden = true;
            remove.hidden = false;
            remove.elements.id.value = key.id;
            byId('removeLabel').textContent = key.label;
            remove.elements.password.focus();
        });
        li.append(info, revoke);
        return li;
    }
    async function listKeys() {
        if (!supported) byId('passkeyHint').textContent = keysLabel('unavailable');
        try {
            const keys = await request(keysPath);
            keyList.replaceChildren(...keys.map(keyRow));
            notice(keyStatus);
        } catch (e) { notice(keyStatus, failure(e), true); }
    }
    resetPasskey();
    remove.querySelector('button[type=button]').addEventListener('click', resetPasskey);
    submit('removePasskey', keysPath + '/remove', async () => {
        resetPasskey();
        await listKeys();
    });
    submit('addPasskey', keysPath + '/start', async (options, output) => {
        const credential = await window.AphroditeFactors.perform(options, true);
        await request(keysPath + '/finish', {challenge: options.challenge, credential});
        add.reset();
        notice(output, keysLabel('added'));
        await listKeys();
    }, e => e.status === 403 || e.status === 429 ? failure(e) : keysLabel('failed'));
    if (window.aphroditeI18nReady) listKeys();
    else document.addEventListener('i18n-ready', listKeys, { once: true });

    function row(device) {
        const li = document.createElement('li');
        li.dataset.current = String(device.current);
        const info = document.createElement('div');
        if (device.current) info.append(element('small', t('current')));
        info.append(element('strong', device.alias || device.label));
        if (device.alias) info.append(element('small', device.label));
        info.append(element('small', t('started', when(device.created))));
        info.append(element('small', window.t('ui.sec.active', when(device.activeAt))));
        info.append(element('small', window.t('ui.sec.expires', when(device.expires))));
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
                    await loadSessions();
                    notice(sessionStatus, t('revoked'));
                } catch (e) {
                    if (e.status !== 403) return notice(sessionStatus, failure(e), true);
                    const proof = byId('revokeProof');
                    proof.reset();
                    proof.elements.id.value = device.id;
                    byId('revokeLabel').textContent = device.alias || device.label;
                    proof.hidden = false;
                    proof.elements.password.focus();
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
            window.AphroditeDeviceList.devices = list;
            document.dispatchEvent(new Event('devices-loaded'));
            notice(sessionStatus);
        } catch (e) {
            notice(sessionStatus, failure(e), true);
        } finally { refresh.disabled = false; }
    }
    refresh.addEventListener('click', loadSessions);
    window.AphroditeDeviceList = { refresh: loadSessions };
    const proof = byId('revokeProof');
    function hideProof() {
        proof.reset();
        proof.hidden = true;
        notice(proof.querySelector('output'));
    }
    proof.querySelector('button[type=button]').addEventListener('click', hideProof);
    submit('revokeProof', '/web/account/sessions/revoke', async () => {
        hideProof();
        await loadSessions();
        notice(sessionStatus, t('revoked'));
    });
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
