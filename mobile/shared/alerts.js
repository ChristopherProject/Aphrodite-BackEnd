// Runs only in the authenticated document, using its request-signing hooks.
(async function alerts(origin, action, provider, value, expires, mode) {
    if (location.origin !== origin || location.protocol !== 'https:') return 'web';
    const owner = window.APHRODITE?.meId;
    if (!owner || !window.DevicePrivacy) return 'web';
    const key = 'aphrodite.native.owner';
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
        if (!['fcm','apns','voip'].includes(provider)) return 'error';
        if (action === 'unsubscribe') {
            return (await request('/unsubscribe', {provider})).ok === true ? 'done' : 'error';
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
        if (['answer','decline'].includes(action) &&
            (!Number.isFinite(expires) || expires <= Date.now())) return 'expired';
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
