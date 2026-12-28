// Listen only for interaction in a visible page. Background polling, token
// rotation and incoming traffic do not renew the server's idle deadline.
(() => {
    const get = id => document.getElementById(id);
    const t = (key, ...args) => window.t('ui.sec.' + key, ...args);
    const date = ms => new Date(ms).toLocaleString(document.documentElement.lang.replace('_', '-'));
    const controls = get('linkedDevices');
    let last = 0, ticket = 0, banner, clearTimer;

    async function request(path, fields) {
        const response = await fetch('/web/account/security/' + path, {
            method: fields ? 'POST' : 'GET', cache: 'no-store',
            body: fields ? new URLSearchParams(fields) : undefined
        });
        if (!response.ok) throw Object.assign(new Error('Request rejected'), { status: response.status });
        return response.headers.get('content-type')?.includes('json') ? response.json() : null;
    }
    function interact(event) {
        const now = Date.now();
        if (!event.isTrusted || document.hidden || window.DevicePrivacy?.locked || now - last < 30000) return;
        last = now;
        request('active', {}).catch(error => {
            if (error.status === 401) document.dispatchEvent(new Event('aphrodite-disconnected'));
            else last = 0;
        });
    }
    for (const type of ['pointerdown', 'keydown', 'wheel']) {
        document.addEventListener(type, interact, {capture:true, passive:true});
    }

    function display(output, message = '', error = false) {
        output.dataset.error = String(error);
        output.textContent = message;
    }
    function el(tag, text) {
        const node = document.createElement(tag);
        node.textContent = text;
        return node;
    }
    function alertSignIn(row) {
        banner?.remove();
        if (!row) return;
        banner = document.createElement('aside');
        banner.id = 'signInNotice';
        banner.setAttribute('role', 'status');
        const link = el('a', t('alert', row.device, date(row.at)));
        link.href = '/settings#signInHistory';
        const dismiss = el('button', '×');
        dismiss.type = 'button';
        dismiss.setAttribute('aria-label', t('dismiss'));
        dismiss.onclick = async () => {
            try {
                await request('seen', {through:row.at});
                await history();
            } catch { dismiss.textContent = '↻'; }
        };
        banner.append(link, dismiss);
        document.body.append(banner);
    }
    async function history() {
        if (document.hidden || !window.aphroditeI18nReady) return;
        const id = ++ticket;
        try {
            const rows = await request('history');
            if (id !== ticket) return;
            alertSignIn(rows.find(row => row.unread));
            if (!controls) return;
            get('signIns').replaceChildren(...rows.map(row => {
                const li = el('li', row.device);
                if (row.current) li.append(el('strong', window.t('ui.account.current')));
                li.append(el('small', date(row.at)));
                return li;
            }));
            if (!rows.length) get('signIns').append(el('li', t('empty')));
        } catch {
            if (controls) get('signIns').replaceChildren(el('li', window.t('ui.error.generic')));
        }
    }
    for (const type of ['i18n-ready','aphrodite-connected','visibilitychange']) {
        document.addEventListener(type, history);
    }
    document.addEventListener('aphrodite-login-change', () => {
        history();
        if (controls) window.AphroditeDeviceList?.refresh();
    });
    history();

    if (!controls) return;
    const rename = get('renameDevice'), policy = get('sessionPolicy');
    function displayDevices() {
        const rows = window.AphroditeDeviceList?.devices;
        if (!rows) return;
        const select = rename.elements.id;
        const previous = select.value;
        const current = rows.find(row => row.current);
        select.replaceChildren(...rows.map(row => {
            const option = el('option', (row.alias || row.label) + ' · ' + (row.current
                ? window.t('ui.account.current') : date(row.created * 1000)));
            option.value = row.id;
            return option;
        }));
        select.value = rows.some(row => row.id === previous) ? previous : current?.id ?? '';
        select.onchange = () => { rename.elements.alias.value = rows.find(row => row.id === select.value)?.alias || ''; };
        select.onchange();
        get('endOthers').querySelector('[type=submit]').disabled = rows.length < 2;
        if (!current) return;
        policy.elements.idle.value = current.idle;
        policy.elements.lifetime.value = current.lifetime;
    }
    displayDevices();
    document.addEventListener('devices-loaded', displayDevices);

    function submit(form, endpoint, done) {
        const button = form.querySelector('[type=submit]'), status = form.querySelector('output');
        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (button.disabled) return;
            button.disabled = true;
            const data = new FormData(form);
            if (form.elements.password) form.elements.password.value = '';
            if (form.elements.otp_code) form.elements.otp_code.value = '';
            display(status);
            try {
                const result = await request(endpoint, data);
                display(status, window.t('ui.account.saved'));
                await done(result, status);
            } catch (e) {
                const key = e.status === 429 ? 'ui.account.wait' : e.status === 403 ? 'ui.account.badPassword'
                    : endpoint === 'policy' && e.status === 400 ? 'ui.sec.invalidLimits'
                    : endpoint === 'codes/confirm' && e.status === 401 ? 'ui.account.badCode' : 'ui.error.generic';
                display(status, window.t(key), true);
            } finally {
                button.disabled = form.id === 'endOthers' && window.AphroditeDeviceList?.devices?.length < 2;
            }
        });
    }
    const refresh = () => window.AphroditeDeviceList.refresh();
    submit(rename, 'rename', refresh);
    submit(policy, 'policy', refresh);
    submit(get('endOthers'), 'revoke-others', async ({count}, output) => {
        display(output, t('ended', count));
        get('revokeProof').hidden = true;
        await refresh();
    });
    submit(get('clearSignIns'), 'clear', history);

    if (!get('backupCodes')) return;
    const begin = get('beginCodes'), verify = get('confirmCodes'), show = get('showCodes');
    const values = get('recoveryValues');
    async function remaining() {
        try {
            const data = await request('codes');
            get('codesLeft').textContent = t('remaining', data.remaining);
        } catch { get('codesLeft').textContent = window.t('ui.error.generic'); }
    }
    if (window.aphroditeI18nReady) remaining();
    else document.addEventListener('i18n-ready', remaining, {once:true});

    function reset() {
        clearTimeout(clearTimer);
        values.textContent = '';
        show.hidden = verify.hidden = true;
        begin.hidden = false;
        for (const form of [begin, verify]) {
            form.reset();
            display(form.querySelector('output'));
        }
    }
    submit(begin, 'codes/start', result => {
        begin.hidden = true;
        verify.hidden = false;
        window.AphroditeFactors.configure(verify, result.channel, 'ui.account.confirmFactor');
        verify.elements.challenge_id.value = result.challenge_id;
        verify.elements.otp_code.focus();
    });
    submit(verify, 'codes/confirm', result => {
        reset();
        begin.hidden = true;
        show.hidden = false;
        values.textContent = result.codes.join('\n');
        values.focus();
        clearTimer = setTimeout(reset, 120000);
        remaining();
    });
    verify.querySelector('[type=button]').onclick = reset;
    show.querySelector('button').onclick = reset;
    window.addEventListener('pagehide', reset);
})();
