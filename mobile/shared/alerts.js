// Phone actions run inside the configured site. Cookies and signing keys stay in the web view.
(async function alerts(origin, action, provider, value, expires, mode) {
    if (location.origin !== origin || location.protocol !== 'https:') return 'web';
    const owner = window.APHRODITE?.meId;
    const key = 'aphrodite.native.owner';
    if (!window.DevicePrivacy) return 'web';
    if (!['fcm','apns','voip'].includes(provider)) return 'error';
    if (action === 'answer' || action === 'decline') {
        if (typeof value !== 'string' || !/^[\w-]{1,128}$/.test(value) || !['audio','video'].includes(mode)) return 'error';
        if (!Number.isFinite(expires) || expires <= Date.now() || expires > Date.now() + 300000) return 'expired';
        // A cold launch after the short access-cookie lifetime opens /login.
        // Only a user action can resume an opted-in personal device. Use the
        // ordinary refresh endpoint once and recheck the account on /chat.
        if (!owner && location.pathname === '/login') {
            try {
                const expected = localStorage.getItem(key);
                const permitted = () => expected && expected === localStorage.getItem(key)
                    && !window.DevicePrivacy.shared && localStorage.getItem('aphrodite.shared') !== '1'
                    && location.pathname === '/login' && expires > Date.now()
                    && document.getElementById('loginForm')?.hidden === false
                    && !document.querySelector('#loginForm input:not([type=hidden]):valid, #loginForm button:disabled');
                if (!permitted() || window.__aphroditeNativeResume) return 'web';
                window.__aphroditeNativeResume = true;
                const resume = async () => {
                    if (!permitted()) return;
                    const response = await fetch('/web/auth/refresh', {
                        method:'POST', cache:'no-store', credentials:'same-origin', redirect:'error',
                        signal:AbortSignal.timeout(6000)
                    });
                    if (response.ok && (await response.json()).ok === true && permitted()) {
                        sessionStorage.removeItem('aphrodite_chain');
                        location.replace('/chat');
                    }
                };
                if (navigator.locks) await navigator.locks.request('aphrodite-refresh', resume);
                else await resume();
            } catch { /* Leave manual sign-in available. */ }
            return 'web';
        }
    }
    if (!owner) return 'web';
    const allowed = () => window.APHRODITE?.meId === owner &&
        window.DevicePrivacy.locked === false && !window.DevicePrivacy.shared;
    const request = async (path, body) => {
        const response = await fetch('/web/push/native' + path, {
            method:body ? 'POST' : 'GET', cache:'no-store', credentials:'same-origin', redirect:'error',
            headers:body ? {'Content-Type':'application/json'} : {},
            body:body ? JSON.stringify(body) : undefined, signal:AbortSignal.timeout(10000)
        });
        if (!response.ok) throw new Error();
        return response.json();
    };
    try {
        if (action === 'unsubscribe' || action === 'invalidate') {
            // An invalidated provider token can be replaced while the user
            // remains opted in. Explicit opt-out also revokes local consent.
            if (action === 'unsubscribe') localStorage.removeItem(key);
            const device = action === 'invalidate' ? {provider,token:value} : {provider};
            return (await request('/unsubscribe', device)).ok === true ? 'done' : 'error';
        }
        if (action === 'prepare') {
            if (!allowed()) return 'web';
            const providers = await request('');
            if (providers[provider] !== true) return 'unavailable';
            if (!allowed()) return 'web';
            // Token refresh after an account switch requires a new opt-in.
            localStorage.setItem(key, String(owner));
            return 'ready';
        }
        if (localStorage.getItem(key) !== String(owner) || window.DevicePrivacy.shared) return 'other';
        if (action === 'subscribe') {
            if (!allowed() || !value) return 'web';
            const language = document.documentElement.lang.slice(0, 2);
            const lang = ['it','en','ru'].includes(language) ? language : 'it';
            const result = await request('/subscribe', {provider, token:value, lang});
            return result.ok === true && allowed() ? 'done' : 'error';
        }
        if (!/^[\w-]{1,128}$/.test(value) ||
            !['state','answer','decline','end','mute','unmute'].includes(action)) return 'error';
        if (['answer','unmute'].includes(action) && !allowed()) return 'web';
        const result = window.APHRODITE_SIGNALING?.nativeCall?.(action, value, mode);
        if (action === 'decline' && (!result || result === 'waiting')) {
            // CallKit may report rejection before the first signed offer.
            const reply = await fetch('/web/call/' + value + '/answer?accept=false', {
                method:'POST', cache:'no-store', credentials:'same-origin', redirect:'error',
                signal:AbortSignal.timeout(8000)
            });
            return reply.ok && (await reply.json()).ok ? 'done' : 'ended';
        }
        return result || 'waiting';
    } catch { return 'error'; }
})
